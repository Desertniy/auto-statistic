package com.autostatistic.shared.infrastructure

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource

class DatasourceConfigurationTest :
    FunSpec({
        test("main configuration takes datasource connection parameters only from the environment") {
            val sources = YamlPropertySourceLoader().load("application", ClassPathResource("application.yaml"))

            fun property(name: String): String? = sources.firstNotNullOfOrNull { it.getProperty(name) }?.toString()

            property("spring.datasource.url") shouldBe "\${DB_URL}"
            property("spring.datasource.username") shouldBe "\${DB_USERNAME}"
            property("spring.datasource.password") shouldBe "\${DB_PASSWORD}"
        }
    })
