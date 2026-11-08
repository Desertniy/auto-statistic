package com.autostatistic.shared.infrastructure

import com.autostatistic.support.AppRunner
import com.autostatistic.support.PostgresContainers
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.OffsetDateTime

// Перезапускает приложение на одной БД — поэтому собственный контейнер (ADR-0007).
class DatabaseMigrationTest :
    FunSpec({
        val container = PostgresContainers.newContainer()

        beforeSpec { container.start() }
        afterSpec { container.stop() }

        fun ConfigurableApplicationContext.jdbc(): JdbcClient = getBean(JdbcClient::class.java)

        fun JdbcClient.historyRowCount(): Long =
            sql("SELECT count(*) FROM flyway_schema_history").query(Long::class.java).single()

        fun JdbcClient.baselineInstalledOn(): OffsetDateTime =
            sql("SELECT installed_on FROM flyway_schema_history WHERE script = 'V001__baseline.sql'")
                .query { rs, _ -> rs.getObject("installed_on", OffsetDateTime::class.java) }
                .single()

        test("schema is created on first start and kept with data on restart") {
            // given: пустая БД; when: первый запуск
            val (historyRows, installedOn) =
                AppRunner.run(container).use { context ->
                    val jdbc = context.jdbc()

                    // then: baseline-миграция применена автоматически
                    jdbc
                        .sql("SELECT success FROM flyway_schema_history WHERE script = 'V001__baseline.sql'")
                        .query(Boolean::class.java)
                        .list() shouldContainExactly listOf(true)

                    jdbc.sql("CREATE TABLE migration_probe (id integer PRIMARY KEY)").update()
                    jdbc.sql("INSERT INTO migration_probe (id) VALUES (:id)").param("id", 1).update()

                    jdbc.historyRowCount() to jdbc.baselineInstalledOn()
                }

            // when: повторный запуск на той же БД
            AppRunner.run(container).use { context ->
                val jdbc = context.jdbc()

                // then: схема не пересоздана, данные на месте
                jdbc.historyRowCount() shouldBe historyRows
                jdbc.baselineInstalledOn() shouldBe installedOn
                jdbc
                    .sql("SELECT id FROM migration_probe")
                    .query(Int::class.java)
                    .list() shouldContainExactly listOf(1)
            }
        }
    })
