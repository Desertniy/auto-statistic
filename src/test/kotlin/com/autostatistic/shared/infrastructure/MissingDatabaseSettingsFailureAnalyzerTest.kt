package com.autostatistic.shared.infrastructure

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.springframework.mock.env.MockEnvironment

class MissingDatabaseSettingsFailureAnalyzerTest :
    FunSpec({
        val failure = IllegalArgumentException("'url' must start with \"jdbc\"")

        fun environment(vararg properties: Pair<String, String>): MockEnvironment =
            properties.fold(MockEnvironment()) { env, (name, value) -> env.withProperty(name, value) }

        test("reports every missing DB variable when connection placeholders are unresolved") {
            // given: application.yaml без окружения — значения остались плейсхолдерами
            val env =
                environment(
                    "spring.datasource.url" to "\${DB_URL}",
                    "spring.datasource.username" to "\${DB_USERNAME}",
                    "spring.datasource.password" to "\${DB_PASSWORD}",
                )

            // when
            val analysis = MissingDatabaseSettingsFailureAnalyzer(env).analyze(failure)

            // then
            analysis.shouldNotBeNull()
            analysis.description shouldContain "DB_URL, DB_USERNAME, DB_PASSWORD"
            analysis.action shouldContain "DB_URL"
        }

        test("reports only the variables that are missing and never the configured password") {
            // given: задан пароль, не задан URL
            val env =
                environment(
                    "spring.datasource.url" to "\${DB_URL}",
                    "spring.datasource.username" to "app",
                    "spring.datasource.password" to "secret-marker",
                )

            // when
            val analysis = MissingDatabaseSettingsFailureAnalyzer(env).analyze(failure)

            // then
            analysis.shouldNotBeNull()
            analysis.description shouldContain "DB_URL"
            analysis.description shouldNotContain "DB_USERNAME"
            analysis.description shouldNotContain "DB_PASSWORD"
            (analysis.description + analysis.action) shouldNotContain "secret-marker"
        }

        test("treats absent connection properties as missing") {
            MissingDatabaseSettingsFailureAnalyzer.missingDatabaseVariables { null } shouldBe
                listOf("DB_URL", "DB_USERNAME", "DB_PASSWORD")
        }

        test("does not analyse failures when all connection parameters are set") {
            // given
            val env =
                environment(
                    "spring.datasource.url" to "jdbc:postgresql://db:5432/app",
                    "spring.datasource.username" to "app",
                    "spring.datasource.password" to "secret",
                )

            // when / then: ошибка не про параметры подключения — отдаём её другим анализаторам
            MissingDatabaseSettingsFailureAnalyzer(env).analyze(failure).shouldBeNull()
        }

        test("does not analyse failures when DB placeholders resolve from the environment variables") {
            // given: как в эксплуатации — свойства ссылаются на DB_*, а переменные заданы
            val env =
                environment(
                    "spring.datasource.url" to "\${DB_URL}",
                    "spring.datasource.username" to "\${DB_USERNAME}",
                    "spring.datasource.password" to "\${DB_PASSWORD}",
                    "DB_URL" to "jdbc:postgresql://db:5432/app",
                    "DB_USERNAME" to "app",
                    "DB_PASSWORD" to "secret",
                )

            // when / then
            MissingDatabaseSettingsFailureAnalyzer(env).analyze(failure).shouldBeNull()
        }
    })
