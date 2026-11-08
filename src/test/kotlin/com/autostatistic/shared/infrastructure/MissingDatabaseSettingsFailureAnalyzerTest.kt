package com.autostatistic.shared.infrastructure

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.springframework.beans.factory.BeanCreationException
import org.springframework.mock.env.MockEnvironment
import java.sql.SQLException

class MissingDatabaseSettingsFailureAnalyzerTest :
    FunSpec({
        // Как в реальном старте: бин dataSource не создаётся из-за неразрешённого URL.
        val failure =
            BeanCreationException(
                "dataSource",
                "Failed to instantiate",
                IllegalArgumentException("'url' must start with \"jdbc\""),
            )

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

        context("scope: only DataSource failures are analysed") {
            val unresolved =
                environment(
                    "spring.datasource.url" to "\${DB_URL}",
                    "spring.datasource.username" to "\${DB_USERNAME}",
                    "spring.datasource.password" to "\${DB_PASSWORD}",
                )

            test("does not replace an unrelated startup failure even when DB variables are missing") {
                // given: упал другой бин раньше DataSource
                val unrelated =
                    BeanCreationException("legalDocumentStartupSync", "boom", IllegalStateException("bad config"))

                // when / then: исходная причина остаётся другим анализаторам
                MissingDatabaseSettingsFailureAnalyzer(unresolved).analyze(unrelated).shouldBeNull()
            }

            test("analyses a connection failure (SQLException with SQLState 08001 in the cause chain)") {
                // given: URL задан, пароль — нет; подключение не удалось
                val connectionFailure =
                    BeanCreationException(
                        "flywayInitializer",
                        "boom",
                        RuntimeException(SQLException("refused", "08001")),
                    )

                // when / then
                MissingDatabaseSettingsFailureAnalyzer(unresolved).analyze(connectionFailure).shouldNotBeNull()
            }

            test("analyses an authentication failure (SQLState 28P01)") {
                val authFailure =
                    BeanCreationException(
                        "flywayInitializer",
                        "boom",
                        SQLException("password authentication failed", "28P01"),
                    )

                MissingDatabaseSettingsFailureAnalyzer(unresolved).analyze(authFailure).shouldNotBeNull()
            }

            test("does not replace an unrelated SQL failure (SQLState 42601) even when DB_PASSWORD is missing") {
                // given: сервер пускает без пароля (trust), но при старте падает миграция Flyway с синтаксической ошибкой
                val onlyPasswordMissing =
                    environment(
                        "spring.datasource.url" to "jdbc:postgresql://db:5432/app",
                        "spring.datasource.username" to "app",
                        "spring.datasource.password" to "\${DB_PASSWORD}",
                    )
                val migrationFailure =
                    BeanCreationException(
                        "flywayInitializer",
                        "Migration V002 failed",
                        RuntimeException(SQLException("syntax error at or near \"CREAT\"", "42601")),
                    )

                // when / then: исходная ошибка миграции остаётся другим анализаторам
                MissingDatabaseSettingsFailureAnalyzer(onlyPasswordMissing).analyze(migrationFailure).shouldBeNull()
            }

            test("recognises DataSource failures by bean name or connection SQLState anywhere in the chain") {
                MissingDatabaseSettingsFailureAnalyzer.isDataSourceFailure(RuntimeException(failure)).shouldBeTrue()
                MissingDatabaseSettingsFailureAnalyzer.isDataSourceFailure(SQLException("x", "08006")).shouldBeTrue()
                MissingDatabaseSettingsFailureAnalyzer.isDataSourceFailure(SQLException("x", "28000")).shouldBeTrue()
                MissingDatabaseSettingsFailureAnalyzer.isDataSourceFailure(SQLException("x", "42601")).shouldBeFalse()
                MissingDatabaseSettingsFailureAnalyzer.isDataSourceFailure(SQLException("x")).shouldBeFalse()
                MissingDatabaseSettingsFailureAnalyzer.isDataSourceFailure(IllegalStateException("x")).shouldBeFalse()
            }
        }
    })
