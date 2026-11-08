package com.autostatistic.shared.infrastructure

import com.autostatistic.AutoStatisticApplication
import com.autostatistic.support.PostgresContainers
import com.autostatistic.support.ProductionMailSettings
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.springframework.boot.SpringApplication
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.jdbc.core.simple.JdbcClient
import kotlin.time.Duration.Companion.seconds

// AC-4: подключение эксплуатационной конфигурации — из окружения; паролей эксплуатации в конфигурации нет.
class ProductionDatasourceConfigurationTest :
    FunSpec({
        test("application without profile connects using DB_URL, DB_USERNAME and DB_PASSWORD")
            .config(timeout = 120.seconds) {
                // given: собственная БД; параметры — только как DB_* (тот же механизм разрешения, что у переменных окружения)
                val container = PostgresContainers.newContainer()
                container.start()
                try {
                    // when: старт без профиля test (эксплуатационная конфигурация application.yaml)
                    SpringApplication
                        .run(
                            AutoStatisticApplication::class.java,
                            "--spring.profiles.active=default",
                            "--server.port=0",
                            *ProductionMailSettings.args,
                            "--DB_URL=${container.jdbcUrl}",
                            "--DB_USERNAME=${container.username}",
                            "--DB_PASSWORD=${container.password}",
                        ).use { context ->
                            // then: приложение подключено к указанной БД
                            context.environment.getProperty("spring.datasource.url") shouldBe container.jdbcUrl
                            context
                                .getBean(JdbcClient::class.java)
                                .sql("SELECT current_user")
                                .query(String::class.java)
                                .single() shouldBe container.username
                        }
                } finally {
                    container.stop()
                }
            }

        test("main configuration files contain no datasource password except the local development profile") {
            // given: все конфигурационные файлы приложения из src/main/resources
            val resources =
                PathMatchingResourcePatternResolver()
                    .getResources("classpath*:application*.yaml")
                    .filter { it.url.toString().contains("/main/") }
            resources.shouldNotBeEmpty()

            resources.forEach { resource ->
                val sources = YamlPropertySourceLoader().load(resource.filename.orEmpty(), resource)

                fun property(name: String): String? = sources.firstNotNullOfOrNull { it.getProperty(name) }?.toString()

                val password = property("spring.datasource.password") ?: return@forEach
                if (resource.filename == "application-local.yaml") {
                    // локальная БД из compose.yaml — не эксплуатационная
                    property("spring.datasource.url").orEmpty() shouldStartWith "jdbc:postgresql://localhost:"
                } else {
                    password shouldBe "\${DB_PASSWORD}"
                }
            }
        }
    })
