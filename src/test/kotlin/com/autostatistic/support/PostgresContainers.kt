package com.autostatistic.support

import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * Собственные (не общие) контейнеры PostgreSQL для тестов, меняющих глобальное состояние БД (ADR-0007):
 * остановка БД, перезапуск приложения, добавление глобальных данных. Обычные тесты используют общий контейнер
 * из `jdbc:tc:` URL профиля `test`.
 */
object PostgresContainers {
    private const val IMAGE = "postgres:18-alpine"

    /** Новый, ещё не запущенный контейнер; жизненным циклом управляет вызывающий (или Spring для `@ServiceConnection`). */
    fun newContainer(): PostgreSQLContainer = PostgreSQLContainer(IMAGE)
}
