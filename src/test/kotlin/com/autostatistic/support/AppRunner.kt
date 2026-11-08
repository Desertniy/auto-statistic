package com.autostatistic.support

import com.autostatistic.AutoStatisticApplication
import org.springframework.boot.SpringApplication
import org.springframework.context.ConfigurableApplicationContext
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * Запуск приложения целиком на заданном (запущенном) контейнере — для сценариев «запуск → остановка → повторный запуск».
 * Профиль `test`, случайный порт, подключение к БД контейнера; дополнительные аргументы — в конце (переопределяют).
 * Одновременный запуск нескольких экземпляров — только [SeparateJvmApp] (отдельные процессы).
 */
object AppRunner {
    fun run(
        container: PostgreSQLContainer,
        vararg args: String,
    ): ConfigurableApplicationContext =
        SpringApplication(AutoStatisticApplication::class.java).run(*arguments(container, args))

    /** Аргументы командной строки приложения: профиль `test`, случайный порт, БД контейнера, затем [args]. */
    fun arguments(
        container: PostgreSQLContainer,
        args: Array<out String>,
    ): Array<String> =
        arrayOf(
            "--spring.profiles.active=test",
            "--server.port=0",
            "--spring.datasource.url=${container.jdbcUrl}",
            "--spring.datasource.username=${container.username}",
            "--spring.datasource.password=${container.password}",
            *args,
        )
}
