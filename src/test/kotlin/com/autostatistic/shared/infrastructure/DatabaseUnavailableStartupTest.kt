package com.autostatistic.shared.infrastructure

import com.autostatistic.AutoStatisticApplication
import com.autostatistic.support.LogCapture
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.flywaydb.core.api.FlywayException
import org.springframework.boot.SpringApplication
import java.net.ConnectException
import java.net.ServerSocket
import java.sql.SQLException
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

class DatabaseUnavailableStartupTest :
    FunSpec({
        test("startup fails fast with a connection error and does not reveal the database password")
            .config(timeout = 30.seconds) {
                // given: на порту никто не слушает (порт заняли и сразу освободили), пароль — уникальный маркер
                val closedPort = ServerSocket(0).use { it.localPort }
                val passwordMarker = "pw-marker-${UUID.randomUUID()}"

                // when
                val (captured, elapsed) =
                    measureTimedValue {
                        LogCapture.capture {
                            SpringApplication
                                .run(
                                    AutoStatisticApplication::class.java,
                                    "--spring.profiles.active=test",
                                    "--server.port=0",
                                    "--spring.datasource.url=jdbc:postgresql://127.0.0.1:$closedPort/x",
                                    "--spring.datasource.username=x",
                                    "--spring.datasource.password=$passwordMarker",
                                ).close()
                        }
                    }

                // then: старт завершился ошибкой подключения, без зависания
                val failure = captured.result.exceptionOrNull().shouldNotBeNull()
                val chain = generateSequence(failure) { it.cause }.toList()
                chain.any { it is ConnectException || it is SQLException || it is FlywayException } shouldBe true
                elapsed shouldBeLessThan 30.seconds

                // then: пароль не раскрыт ни в цепочке исключений, ни в логах
                chain.forEach { it.message.orEmpty() shouldNotContain passwordMarker }
                captured.lines.shouldNotBeEmpty()
                captured.text shouldNotContain passwordMarker
            }
    })
