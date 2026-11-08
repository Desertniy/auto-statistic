package com.autostatistic.legal

import com.autostatistic.support.PostgresContainers
import com.autostatistic.support.SeparateJvmApp
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import kotlin.time.Duration.Companion.minutes

private const val V2_CONFIG = "--spring.config.additional-location=classpath:legal-versioning/v2.yaml"

// Два экземпляра на одной пустой БД (миграции + публикация версий) — собственный контейнер (ADR-0007).
// Экземпляры — отдельные JVM-процессы, как в эксплуатации: в одной JVM они гонялись бы за общее статическое
// состояние Logback (LoggingApplicationListener, LogbackMetrics → LoggerContext), а не за БД.
class LegalDocumentConcurrentStartupTest :
    FunSpec({
        val container = PostgresContainers.newContainer()

        beforeSpec { container.start() }
        afterSpec { container.stop() }

        test("two instances starting at the same time both start and publish each version exactly once") {
            // given: оба процесса загрузили JVM и ждут сигнала, чтобы стартовать Spring одновременно
            // Список заполняется внутри try: если второй launch бросит, первый процесс всё равно будет закрыт.
            val instances = mutableListOf<SeparateJvmApp>()
            try {
                repeat(2) { instances += SeparateJvmApp.launch(container, V2_CONFIG) }
                instances.forEach { instance -> instance.awaitReady(1.minutes) shouldBe true }

                // when
                instances.forEach { it.go() }
                val outcomes = instances.map { it.awaitExit(3.minutes) }

                // then: оба запущены, каждая версия опубликована один раз
                outcomes.forEach { outcome ->
                    withClue("exit=${outcome.exitCode}, output tail:\n${outcome.tail()}") {
                        outcome.started shouldBe true
                    }
                }
                JdbcClient
                    .create(DriverManagerDataSource(container.jdbcUrl, container.username, container.password))
                    .sql("SELECT id FROM legal_document_version ORDER BY id")
                    .query(String::class.java)
                    .list() shouldContainExactly
                    listOf("personal-data-consent-stub-1", "privacy-policy-2", "privacy-policy-stub-1")
            } finally {
                instances.forEach { it.close() }
            }
        }
    })
