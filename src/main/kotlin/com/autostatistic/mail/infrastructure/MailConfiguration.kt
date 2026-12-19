package com.autostatistic.mail.infrastructure

import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import org.springframework.mail.javamail.JavaMailSender

/**
 * Выбор реализации `EmailSender` по `app.mail.mode` (ADR-0011): `stub` — [StubEmailSender] (он же [CapturedEmails]),
 * `smtp` (умолчание, в т.ч. пустое значение) — [SmtpEmailSender], которому нужен `JavaMailSender` Spring Boot (создаётся
 * при `spring.mail.host`). Режим разбирается [MailModeCondition] так же, как в [AppMailProperties].
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AppMailProperties::class)
class MailConfiguration {
    @Bean
    @Conditional(OnStubMailMode::class)
    fun stubEmailSender(): StubEmailSender = StubEmailSender()

    @Bean
    @Conditional(OnSmtpMailMode::class)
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
