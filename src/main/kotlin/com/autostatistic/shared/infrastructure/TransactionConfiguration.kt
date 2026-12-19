package com.autostatistic.shared.infrastructure

import com.autostatistic.shared.application.TransactionRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.support.TransactionTemplate

@Configuration(proxyBeanMethods = false)
class TransactionConfiguration {
    @Bean
    fun transactionRunner(transactionTemplate: TransactionTemplate): TransactionRunner =
        TransactionRunner(transactionTemplate)
}
