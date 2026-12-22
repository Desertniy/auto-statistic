package com.autostatistic.account.application

import com.autostatistic.mail.application.EmailKind
import com.autostatistic.mail.application.EmailMessage
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.shared.infrastructure.WebLinks
import org.springframework.stereotype.Component

@Component
class AccountEmails(
    private val webLinks: WebLinks,
    private val properties: AccountProperties,
) {
    fun confirmation(
        to: EmailAddress,
        token: SecretToken,
    ): EmailMessage {
        val link = webLinks.link(properties.emailConfirmation.linkPath, mapOf("token" to token.value))
        val expirationMessage =
            if (properties.emailConfirmation.tokenTtl == defaultConfirmationTokenTtl) {
                "Срок действия ссылки — 24 часа."
            } else {
                "Перейдите по ссылке до окончания срока её действия."
            }
        return EmailMessage(
            to,
            EmailKind("email-confirmation"),
            "Подтвердите email в auto-statistic",
            "Подтвердите email по ссылке: $link\n$expirationMessage",
        )
    }

    fun passwordReset(
        to: EmailAddress,
        token: SecretToken,
    ): EmailMessage {
        val link = webLinks.link("/reset-password", fragment = "token" to token.value)
        return EmailMessage(
            to,
            EmailKind("password-reset"),
            "Восстановление пароля в Auto Statistics",
            "Установите новый пароль по ссылке: $link\nСрок действия ссылки — 1 час.",
        )
    }

    fun passwordChanged(to: EmailAddress): EmailMessage =
        EmailMessage(
            to,
            EmailKind("password-changed"),
            "Пароль в Auto Statistics изменён",
            "Пароль вашего аккаунта изменён. Если вы его не меняли, воспользуйтесь восстановлением пароля.",
        )

    fun registrationAttempt(to: EmailAddress): EmailMessage =
        EmailMessage(
            to,
            EmailKind("registration-attempt"),
            "Попытка регистрации с вашим email",
            "Кто-то пытался зарегистрироваться в auto-statistic с этим адресом. Если это были вы — " +
                "просто войдите. Если нет — ничего делать не нужно, ваш аккаунт в безопасности.",
        )
}
