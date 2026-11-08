package com.autostatistic.shared.infrastructure

import com.autostatistic.AutoStatisticApplication
import com.autostatistic.support.LogCapture
import com.autostatistic.support.PostgresContainers
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.flywaydb.core.api.FlywayException
import org.springframework.boot.SpringApplication
import java.net.InetAddress
import java.net.ServerSocket
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

// Негативные сценарии старта (AC-3) сверх «закрытого порта» из DatabaseUnavailableStartupTest.
class DatabaseStartupFailureTest :
    FunSpec({
        fun start(vararg args: String): LogCapture.Captured<Unit> =
            LogCapture.capture {
                SpringApplication
                    .run(AutoStatisticApplication::class.java, "--server.port=0", *args)
                    .close()
            }

        fun Throwable.chain(): List<Throwable> = generateSequence(this) { it.cause }.toList()

        fun newPasswordMarker(): String = "pw-marker-${UUID.randomUUID()}"

        test("startup fails with an authentication error and does not reveal the wrong password")
            .config(timeout = 120.seconds) {
                // given: БД доступна, но пароль неверный (уникальный маркер)
                val container = PostgresContainers.newContainer()
                container.start()
                try {
                    val passwordMarker = newPasswordMarker()

                    // when
                    val captured =
                        start(
                            "--spring.profiles.active=test",
                            "--spring.datasource.url=${container.jdbcUrl}",
                            "--spring.datasource.username=${container.username}",
                            "--spring.datasource.password=$passwordMarker",
                        )

                    // then: понятная ошибка аутентификации, пароль не раскрыт
                    val chain =
                        captured.result
                            .exceptionOrNull()
                            .shouldNotBeNull()
                            .chain()
                    chain.any { it is SQLException || it is FlywayException } shouldBe true
                    chain.joinToString("\n") { it.message.orEmpty() } shouldContain "password authentication failed"
                    chain.forEach { it.message.orEmpty() shouldNotContain passwordMarker }
                    captured.lines.shouldNotBeEmpty()
                    captured.text shouldNotContain passwordMarker
                } finally {
                    container.stop()
                }
            }

        test("startup against a database host that accepts connections but never responds fails without hanging")
            .config(timeout = 60.seconds) {
                // given: «зависший» сервер БД — TCP-соединение принимается (backlog ядра), ответа на протокол нет
                ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { blackHole ->
                    val startup =
                        CompletableFuture.supplyAsync {
                            runCatching {
                                SpringApplication
                                    .run(
                                        AutoStatisticApplication::class.java,
                                        "--server.port=0",
                                        "--spring.profiles.active=test",
                                        "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${blackHole.localPort}/x",
                                        "--spring.datasource.username=x",
                                        "--spring.datasource.password=x",
                                    ).close()
                            }
                        }

                    // when: ждём не дольше разумного предела (Hikari connection-timeout 5 с + запас)
                    val outcome = runCatching { startup.get(STARTUP_LIMIT_SECONDS, TimeUnit.SECONDS) }

                    // then: старт завершился (ошибкой), а не завис в ожидании ответа сервера
                    outcome.exceptionOrNull().shouldBeNull()
                    val chain =
                        outcome
                            .getOrNull()
                            .shouldNotBeNull()
                            .exceptionOrNull()
                            .shouldNotBeNull()
                            .chain()
                    // ошибка подключения драйвера (loginTimeout), а не посторонний сбой
                    chain.any { it is SQLException || it is FlywayException } shouldBe true
                }
            }

        test("startup without connection parameters in the environment fails fast with a datasource url error")
            .config(timeout = 30.seconds, enabled = System.getenv("DB_URL") == null) {
                // given: эксплуатационная конфигурация (без профиля test), DB_* не заданы — умолчаний нет (AC-4)

                // when
                val (captured, elapsed) = measureTimedValue { start("--spring.profiles.active=default") }

                // then: старт падает сразу, на конфигурации DataSource (не подключается к «чему-то по умолчанию»)
                val chain =
                    captured.result
                        .exceptionOrNull()
                        .shouldNotBeNull()
                        .chain()
                chain.last().message.orEmpty() shouldContain "'url' must start with \"jdbc\""
                elapsed shouldBeLessThan 20.seconds
                // и в логе — понятная диагностика с именами незаданных переменных (З-1)
                captured.text shouldContain "Не заданы параметры подключения к БД"
                captured.text shouldContain "DB_URL, DB_USERNAME, DB_PASSWORD"
            }
    })

private const val STARTUP_LIMIT_SECONDS = 20L
