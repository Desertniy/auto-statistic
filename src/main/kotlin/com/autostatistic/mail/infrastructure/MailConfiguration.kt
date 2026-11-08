package com.autostatistic.mail.infrastructure

import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.mail.javamail.JavaMailSender

/**
 * Выбор реализации `EmailSender` по `app.mail.mode` (ADR-0011): `stub` — [StubEmailSender] (он же [CapturedEmails]),
 * `smtp` (умолчание) — [SmtpEmailSender], которому нужен `JavaMailSender` Spring Boot (создаётся при `spring.mail.host`).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AppMailProperties::class)
class MailConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "app.mail", name = ["mode"], havingValue = "stub")
    fun stubEmailSender(): StubEmailSender = StubEmailSender()

    @Bean
    @ConditionalOnProperty(prefix = "app.mail", name = ["mode"], havingValue = "smtp", matchIfMissing = true)
    fun smtpEmailSender(
        mailSender: ObjectProvider<JavaMailSender>,
        properties: AppMailProperties,
    ): SmtpEmailSender =
        SmtpEmailSender(
            mailSender =
                mailSender.getIfAvailable() ?: error("app.mail.mode=smtp requires spring.mail.host (SPRING_MAIL_HOST)"),
            from = properties.sender ?: error("app.mail.from-address (APP_MAIL_FROM_ADDRESS) must be a valid email"),
            fromName = properties.fromName,
        )
}
