package com.autostatistic.support

import com.autostatistic.AutoStatisticApplication
import org.springframework.boot.SpringApplication
import kotlin.system.exitProcess

/**
 * Точка входа дочернего JVM-процесса [SeparateJvmApp]. Сообщает [READY], когда JVM и классы загружены, ждёт строку
 * в stdin (сигнал старта — чтобы несколько процессов стартовали Spring одновременно), запускает приложение, сообщает
 * [STARTED], закрывает контекст и завершается: код 0 — запуск успешен, 1 — запуск упал (стек в stderr).
 */
object SeparateJvmAppMain {
    const val READY = "SEPARATE_JVM_APP_READY"
    const val STARTED = "SEPARATE_JVM_APP_STARTED"

    @JvmStatic
    fun main(args: Array<String>) {
        System.out.println(READY)
        readlnOrNull()
        val application = SpringApplication(AutoStatisticApplication::class.java)
        val exitCode =
            runCatching { application.run(*args).use { System.out.println(STARTED) } }
                .fold(
                    onSuccess = { 0 },
                    onFailure = { error ->
                        System.err.println(error.stackTraceToString())
                        1
                    },
                )
        // Явный выход с кодом результата, не дожидаясь оставшихся не-daemon потоков.
        exitProcess(exitCode)
    }
}
