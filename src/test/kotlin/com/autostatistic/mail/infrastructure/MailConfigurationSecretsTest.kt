package com.autostatistic.mail.infrastructure

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.FileSystemResource
import java.io.File

// AC-1: параметры почты и ссылок задаются окружением, секретов почтового сервиса в репозитории нет.
class MailConfigurationSecretsTest :
    FunSpec({
        // Исходники main-ресурсов, а не classpath: не зависит от output-каталога сборки (Gradle или IDE).
        // Рабочий каталог тестов — корень проекта (Gradle и IntelliJ по умолчанию).
        val mainConfigs =
            File("src/main/resources")
                .listFiles { file -> file.name.startsWith("application") && file.name.endsWith(".yaml") }
                .orEmpty()
                .map(::FileSystemResource)

        fun propertiesOf(name: String): (String) -> Any? {
            val resource = mainConfigs.single { it.filename == name }
            val sources = YamlPropertySourceLoader().load(name, resource)
            return { key -> sources.firstNotNullOfOrNull { it.getProperty(key) } }
        }

        test("no main configuration file contains SMTP host or credentials") {
            mainConfigs.shouldNotBeEmpty()

            mainConfigs.forEach { resource ->
                val property = propertiesOf(resource.filename.orEmpty())
                listOf("spring.mail.host", "spring.mail.username", "spring.mail.password").forEach { key ->
                    property(key).shouldBeNull()
                }
            }
        }

        test("main application.yaml has no default sender address and web base URL (environment only)") {
            val property = propertiesOf("application.yaml")

            property("app.mail.from-address").shouldBeNull()
            property("app.web.base-url").shouldBeNull()
            property("app.mail.mode").toString() shouldBe "smtp"
            property("app.mail.from-name").toString() shouldBe "auto-statistic"
        }

        test("SMTP timeouts are configured and the mail health indicator is disabled") {
            val property = propertiesOf("application.yaml")

            listOf("connectiontimeout", "timeout", "writetimeout").forEach { name ->
                property("spring.mail.properties.mail.smtp.$name").toString() shouldBe "5000"
            }
            property("management.health.mail.enabled").toString() shouldBe "false"
        }
    })
