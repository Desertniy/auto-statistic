package com.autostatistic.support

import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/**
 * Экземпляр приложения в отдельном JVM-процессе (classpath и JDK — как у тестов) на заданном контейнере, с теми же
 * аргументами, что и [AppRunner.run]. Нужен для одновременного запуска нескольких экземпляров: в одной JVM они делят
 * статическое состояние (Logback `LoggerContext` и др.) и гоняются за него, а отдельные процессы — как в эксплуатации —
 * делят только БД.
 *
 * Жизненный цикл: [launch] → [awaitReady] → [go] → [awaitExit]; [close] убивает процесс, если он ещё жив.
 */
class SeparateJvmApp private constructor(
    private val process: Process,
) : AutoCloseable {
    // Вывод процесса (stdout + stderr) пишет поток-читатель, читает тест — потокобезопасная очередь.
    private val output = ConcurrentLinkedQueue<String>()
    private val ready = CountDownLatch(1)

    private val reader =
        Thread {
            process.inputStream.bufferedReader().forEachLine { line ->
                output += line
                if (line == SeparateJvmAppMain.READY) ready.countDown()
            }
        }.apply {
            isDaemon = true
            start()
        }

    /** `true`, если JVM загрузилась и ждёт сигнала старта. */
    fun awaitReady(timeout: Duration): Boolean = ready.await(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)

    /** Сигнал старта: дочерний процесс запускает приложение. */
    fun go() {
        process.outputStream.bufferedWriter().apply {
            newLine()
            flush()
        }
    }

    /** Ждёт завершения; `exitCode == null` — не завершился за [timeout]. */
    fun awaitExit(timeout: Duration): Outcome {
        val exited = process.waitFor(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        // Процесс завершился — дочитываем вывод до конца потока, иначе последние строки (STARTED) могут не успеть попасть.
        if (exited) reader.join(TimeUnit.SECONDS.toMillis(READER_DRAIN_SECONDS))
        return Outcome(exitCode = if (exited) process.exitValue() else null, output = output.toList())
    }

    override fun close() {
        if (process.isAlive) process.destroyForcibly().waitFor(1, TimeUnit.MINUTES)
    }

    data class Outcome(
        val exitCode: Int?,
        val output: List<String>,
    ) {
        val started: Boolean get() = exitCode == 0 && SeparateJvmAppMain.STARTED in output

        /** Хвост вывода — для сообщения об ошибке. */
        fun tail(lines: Int = 80): String = output.takeLast(lines).joinToString(System.lineSeparator())
    }

    companion object {
        private const val READER_DRAIN_SECONDS = 10L

        fun launch(
            container: PostgreSQLContainer,
            vararg args: String,
        ): SeparateJvmApp {
            val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
            // Classpath — через @argfile: на Windows командная строка ограничена 32K символов.
            val argFile = Files.createTempFile("separate-jvm-app", ".args").also { it.toFile().deleteOnExit() }
            Files.write(
                argFile,
                listOf("-cp", System.getProperty("java.class.path"), SeparateJvmAppMain::class.java.name)
                    .map(::quoteForArgFile),
            )
            val process =
                ProcessBuilder(listOf(java, "@$argFile") + AppRunner.arguments(container, args))
                    .redirectErrorStream(true)
                    .start()
            return SeparateJvmApp(process)
        }

        // В @argfile строка в кавычках, обратный слеш экранируется.
        private fun quoteForArgFile(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
