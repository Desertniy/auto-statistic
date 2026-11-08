package com.autostatistic.support

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory
import org.springframework.boot.logging.LoggingInitializationContext
import org.springframework.boot.logging.LoggingSystem
import org.springframework.core.env.StandardEnvironment

/**
 * Перехват логов на время блока: Logback `ListAppender` на корневом логгере.
 * Используется для проверки, что секреты (пароли, токены) не попадают в логи.
 */
object LogCapture {
    /**
     * Исход блока (успех или исключение) и строки логов, записанные за время его выполнения:
     * отформатированные сообщения и текст исключений (со стеком и причинами).
     */
    data class Captured<T>(
        val result: Result<T>,
        val lines: List<String>,
    ) {
        val text: String get() = lines.joinToString("\n")
    }

    fun <T> capture(block: () -> T): Captured<T> {
        ensureSpringLoggingInitialized()
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val root = context.getLogger(Logger.ROOT_LOGGER_NAME)
        val appender =
            ListAppender<ILoggingEvent>().apply {
                this.context = context
                start()
            }
        root.addAppender(appender)
        try {
            val result = runCatching(block)
            // ListAppender пишет в ArrayList из чужих потоков (Hikari, Tomcat); doAppend синхронизирован на аппендере.
            val events = synchronized(appender) { appender.list.toList() }
            return Captured(result, events.map(::format))
        } finally {
            root.detachAppender(appender)
            appender.stop()
        }
    }

    private fun format(event: ILoggingEvent): String =
        listOfNotNull(event.formattedMessage, event.throwableProxy?.let(ThrowableProxyUtil::asString))
            .joinToString("\n")

    /**
     * Первая инициализация логирования Spring Boot сбрасывает Logback (`LoggerContext.reset()`) и отцепляет
     * подключённые аппендеры. Инициализируем заранее: если она уже выполнена, вызовы ничего не делают, и запуск
     * приложения внутри блока аппендер не отцепит.
     *
     * Ограничение: в свежей JVM инициализация выполняется с пустым `StandardEnvironment`, и `SpringApplication.run`
     * внутри блока логирование уже не переинициализирует — `logging.config` и паттерны из `application*.yaml`
     * в перехвате не применяются (уровни применяются). Если появятся маскирующие паттерны или свой конфиг Logback,
     * проверку маскирования нужно делать с учётом этого расхождения с эксплуатацией.
     */
    private fun ensureSpringLoggingInitialized() {
        val loggingSystem = LoggingSystem.get(LogCapture::class.java.classLoader)
        loggingSystem.beforeInitialize()
        loggingSystem.initialize(LoggingInitializationContext(StandardEnvironment()), null, null)
    }
}
