package com.autostatistic.support

import com.autostatistic.AutoStatisticApplication
import org.springframework.boot.SpringApplication
import org.springframework.boot.context.logging.LoggingApplicationListener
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
        SpringApplication(AutoStatisticApplication::class.java).run(*arguments(container, args))

    /**
     * Как [run], но для одновременного запуска нескольких экземпляров в одной JVM: без [LoggingApplicationListener].
     * Logback один на JVM, и параллельная переинициализация логирования из двух `SpringApplication.run` гоняется
     * за общий `LoggerContext` («Unable to find Spring Environment in logger context»). Логирование остаётся таким,
     * каким его инициализировали предыдущие запуски.
     */
    fun runConcurrently(
        container: PostgreSQLContainer,
        vararg args: String,
    ): ConfigurableApplicationContext =
        SpringApplication(AutoStatisticApplication::class.java)
            .apply { setListeners(listeners.filterNot { it is LoggingApplicationListener }) }
            .run(*arguments(container, args))

    private fun arguments(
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
