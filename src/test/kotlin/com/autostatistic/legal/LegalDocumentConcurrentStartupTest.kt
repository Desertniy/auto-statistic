package com.autostatistic.legal

import com.autostatistic.support.AppRunner
import com.autostatistic.support.PostgresContainers
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val V2_CONFIG = "--spring.config.additional-location=classpath:legal-versioning/v2.yaml"

// Два экземпляра на одной пустой БД (миграции + публикация версий) — собственный контейнер (ADR-0007).
class LegalDocumentConcurrentStartupTest :
    FunSpec({
        val container = PostgresContainers.newContainer()

        beforeSpec { container.start() }
        afterSpec { container.stop() }

        test("two instances starting at the same time both start and publish each version exactly once") {
            // given: оба экземпляра стартуют одновременно с одним и тем же набором версий
            val start = CountDownLatch(1)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val launches =
                    List(2) {
                        executor.submit<ConfigurableApplicationContext> {
                            start.await()
                            AppRunner.runConcurrently(container, V2_CONFIG)
                        }
                    }

                // when
                start.countDown()
                val outcomes = launches.map { runCatching { it.get(3, TimeUnit.MINUTES) } }
                val apps = outcomes.mapNotNull { it.getOrNull() }

                // then: оба запущены, каждая версия опубликована один раз
                try {
                    outcomes.forEach { it.getOrThrow() }
                    apps shouldHaveSize 2
                    apps
                        .first()
                        .getBean(JdbcClient::class.java)
                        .sql("SELECT id FROM legal_document_version ORDER BY id")
                        .query(String::class.java)
                        .list() shouldContainExactly
                        listOf("personal-data-consent-stub-1", "privacy-policy-2", "privacy-policy-stub-1")
                } finally {
                    apps.forEach { it.close() }
                }
            } finally {
                executor.shutdownNow()
            }
        }
    })
