package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.PasswordRecoveryDispatcher
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskRejectedException
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.ThreadPoolExecutor

@Configuration(proxyBeanMethods = false)
class PasswordRecoveryConfiguration {
    @Bean(defaultCandidate = false)
    fun passwordRecoveryExecutor(): ThreadPoolTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            corePoolSize = 1
            maxPoolSize = 1
            queueCapacity = QUEUE_CAPACITY
            setThreadNamePrefix("password-recovery-")
            setRejectedExecutionHandler(ThreadPoolExecutor.AbortPolicy())
            setStrictEarlyShutdown(true)
        }

    @Bean
    fun passwordRecoveryDispatcher(
        @Qualifier("passwordRecoveryExecutor")
        executor: ThreadPoolTaskExecutor,
    ): PasswordRecoveryDispatcher = PasswordRecoveryDispatcher { task -> dispatch(executor, task) }

    @Suppress("TooGenericExceptionCaught")
    private fun dispatch(
        executor: ThreadPoolTaskExecutor,
        task: Runnable,
    ): Boolean =
        try {
            executor.execute {
                try {
                    task.run()
                } catch (exception: Exception) {
                    logger.error("Password recovery job failed: error={}", exception.javaClass.simpleName)
                }
            }
            true
        } catch (_: TaskRejectedException) {
            logger.warn("Password recovery job rejected")
            false
        }

    private companion object {
        const val QUEUE_CAPACITY = 64
        val logger = LoggerFactory.getLogger(PasswordRecoveryConfiguration::class.java)
    }
}
