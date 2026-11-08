package com.autostatistic.shared.infrastructure

import org.springframework.beans.factory.BeanCreationException
import org.springframework.boot.diagnostics.FailureAnalysis
import org.springframework.boot.diagnostics.FailureAnalyzer
import org.springframework.core.Ordered
import org.springframework.core.env.Environment
import java.sql.SQLException

/**
 * Понятная диагностика старта без параметров подключения к БД (эксплуатационная конфигурация без умолчаний, ADR-0007).
 *
 * Если `spring.datasource.url/username/password` остались неразрешёнными плейсхолдерами `${DB_*}` и старт упал на
 * DataSource (не создался бин `dataSource` или не удалось подключиться — `SQLException` с SQLState `08*`/`28*`
 * в цепочке причин), отчёт содержит список незаданных переменных окружения вместо малопонятного
 * `'url' must start with "jdbc"`. Посторонние ошибки старта (в т.ч. прочие ошибки SQL — сбой миграции Flyway)
 * не подменяются — их разбирают другие анализаторы.
 * Значения свойств в отчёт не попадают (только имена переменных) — пароль не раскрывается.
 *
 * Регистрируется в `META-INF/spring.factories` (не бин); [Environment] передаёт Spring Boot.
 */
class MissingDatabaseSettingsFailureAnalyzer(
    private val environment: Environment,
) : FailureAnalyzer,
    Ordered {
    override fun analyze(failure: Throwable): FailureAnalysis? =
        failure
            .takeIf(::isDataSourceFailure)
            ?.let { missingDatabaseVariables(::resolvedProperty) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { analysisFor(it, failure) }

    override fun getOrder(): Int = Ordered.HIGHEST_PRECEDENCE

    // Неразрешимый плейсхолдер `getProperty` сообщает IllegalArgumentException (PlaceholderResolutionException) —
    // для анализа это то же, что «не задано».
    private fun resolvedProperty(name: String): String? =
        try {
            environment.getProperty(name)
        } catch (_: IllegalArgumentException) {
            null
        }

    companion object {
        private const val DATA_SOURCE_BEAN = "dataSource"

        /** Ограничение глубины обхода цепочки причин (защита от циклических `cause`). */
        private const val MAX_CAUSE_DEPTH = 64

        /** Свойство подключения → переменная окружения, из которой оно берётся в `application.yaml`. */
        private val DATABASE_VARIABLES =
            listOf(
                "spring.datasource.url" to "DB_URL",
                "spring.datasource.username" to "DB_USERNAME",
                "spring.datasource.password" to "DB_PASSWORD",
            )

        /**
         * SQLState классов «нет соединения» (`08…`, например `08001`) и «ошибка авторизации» (`28…`, например `28P01` —
         * неверный пароль). Прочие ошибки SQL (сбой миграции, синтаксис) — не про параметры подключения.
         */
        private val CONNECTION_SQL_STATE_CLASSES = listOf("08", "28")

        /** Сбой создания бина `dataSource` или подключения/аутентификации к БД где-либо в цепочке причин. */
        internal fun isDataSourceFailure(failure: Throwable): Boolean =
            generateSequence(failure) { it.cause }
                .take(MAX_CAUSE_DEPTH)
                .any { (it is BeanCreationException && it.beanName == DATA_SOURCE_BEAN) || it.isConnectionSqlFailure() }

        private fun Throwable.isConnectionSqlFailure(): Boolean =
            this is SQLException && CONNECTION_SQL_STATE_CLASSES.any { sqlState?.startsWith(it) == true }

        /** Переменные, чьи свойства не заданы или остались неразрешённым плейсхолдером. */
        internal fun missingDatabaseVariables(property: (String) -> String?): List<String> =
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
