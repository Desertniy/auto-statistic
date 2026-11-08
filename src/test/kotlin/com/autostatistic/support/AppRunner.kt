package com.autostatistic.support

import com.autostatistic.AutoStatisticApplication
import org.springframework.boot.SpringApplication
import org.springframework.context.ConfigurableApplicationContext
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * Запуск приложения целиком на заданном (запущенном) контейнере — для сценариев «запуск → остановка → повторный запуск».
 * Профиль `test`, случайный порт, подключение к БД контейнера; дополнительные аргументы — в конце (переопределяют).
 */
object AppRunner {
    fun run(
        container: PostgreSQLContainer,
        vararg args: String,
    ): ConfigurableApplicationContext =
        SpringApplication.run(
            AutoStatisticApplication::class.java,
            "--spring.profiles.active=test",
            "--server.port=0",
            "--spring.datasource.url=${container.jdbcUrl}",
            "--spring.datasource.username=${container.username}",
            "--spring.datasource.password=${container.password}",
            *args,
        )
}
