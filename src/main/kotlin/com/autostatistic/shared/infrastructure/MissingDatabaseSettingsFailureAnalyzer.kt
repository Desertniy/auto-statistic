package com.autostatistic.shared.infrastructure

import org.springframework.boot.diagnostics.FailureAnalysis
import org.springframework.boot.diagnostics.FailureAnalyzer
import org.springframework.core.Ordered
import org.springframework.core.env.Environment

/**
 * Понятная диагностика старта без параметров подключения к БД (эксплуатационная конфигурация без умолчаний, ADR-0007).
 *
 * Если `spring.datasource.url/username/password` остались неразрешёнными плейсхолдерами `${DB_*}`, любая ошибка старта
 * сопровождается списком незаданных переменных окружения вместо малопонятного `'url' must start with "jdbc"`.
 * Значения свойств в отчёт не попадают (только имена переменных) — пароль не раскрывается.
 *
 * Регистрируется в `META-INF/spring.factories` (не бин); [Environment] передаёт Spring Boot.
 */
class MissingDatabaseSettingsFailureAnalyzer(
    private val environment: Environment,
) : FailureAnalyzer,
    Ordered {
    override fun analyze(failure: Throwable): FailureAnalysis? =
        missingDatabaseVariables(::resolvedProperty)
            .takeIf { it.isNotEmpty() }
            ?.let { analysisFor(it, failure) }

    override fun getOrder(): Int = Ordered.HIGHEST_PRECEDENCE

    // Неразрешимый плейсхолдер `getProperty` сообщает исключением — для анализа это то же, что «не задано».
    private fun resolvedProperty(name: String): String? = runCatching { environment.getProperty(name) }.getOrNull()

    companion object {
        /** Свойство подключения → переменная окружения, из которой оно берётся в `application.yaml`. */
        private val DATABASE_VARIABLES =
            listOf(
                "spring.datasource.url" to "DB_URL",
                "spring.datasource.username" to "DB_USERNAME",
                "spring.datasource.password" to "DB_PASSWORD",
            )

        /** Переменные, чьи свойства не заданы или остались неразрешённым плейсхолдером. */
        fun missingDatabaseVariables(property: (String) -> String?): List<String> =
            DATABASE_VARIABLES
                .filter { (name, _) -> property(name).isUnresolved() }
                .map { (_, variable) -> variable }

        private fun String?.isUnresolved(): Boolean = this == null || contains("\${")

        private fun analysisFor(
            variables: List<String>,
            failure: Throwable,
        ): FailureAnalysis =
            FailureAnalysis(
                "Не заданы параметры подключения к БД: переменные окружения ${variables.joinToString()} " +
                    "(умолчаний в эксплуатационной конфигурации нет).",
                "Задайте переменные окружения DB_URL (например, jdbc:postgresql://db-host:5432/auto_statistic), " +
                    "DB_USERNAME и DB_PASSWORD или запустите приложение с профилем local (см. README.md).",
                failure,
            )
    }
}
