package com.autostatistic.support

import java.util.UUID

/** Уникальные тестовые данные: изоляция тестов на общей БД без очистки таблиц (ADR-0007). */
object TestData {
    fun uniqueEmail(): String = "u-${UUID.randomUUID()}@example.com"
}
