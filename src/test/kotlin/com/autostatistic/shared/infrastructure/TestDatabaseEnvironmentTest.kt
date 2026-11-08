package com.autostatistic.shared.infrastructure

import com.autostatistic.support.PostgresContainers
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File

// AC-5: тесты работают с PostgreSQL той же мажорной версии и того же образа, что и локальная/эксплуатационная БД.
@SpringBootTest
@ApplyExtension(SpringExtension::class)
class TestDatabaseEnvironmentTest(
    jdbc: JdbcClient,
) : FunSpec({
        test("tests use PostgreSQL 18 with schema created by Flyway") {
            val versionNum =
                jdbc
                    .sql("SELECT current_setting('server_version_num')::int")
                    .query(Int::class.java)
                    .single()

            versionNum / 10_000 shouldBe 18
            jdbc
                .sql("SELECT count(*) FROM flyway_schema_history WHERE success")
                .query(Long::class.java)
                .single() shouldBe
                jdbc
                    .sql("SELECT count(*) FROM flyway_schema_history")
                    .query(Long::class.java)
                    .single()
        }

        test("compose, shared test profile and dedicated containers use the same PostgreSQL image") {
            val image = PostgresContainers.newContainer().dockerImageName

            image shouldBe "postgres:18-alpine"
            File("compose.yaml").readText() shouldContain "image: $image"
            File("src/test/resources/application-test.yaml").readText() shouldContain "jdbc:tc:postgresql:18-alpine:"
        }
    })
