package com.autostatistic.mail.infrastructure

import com.autostatistic.shared.domain.EmailAddress
import org.springframework.boot.context.properties.ConfigurationProperties

enum class MailMode {
    /** Письма перехватываются в памяти ([StubEmailSender]) — локальная разработка и тесты. */
    STUB,

    /** Письма уходят через SMTP ([SmtpEmailSender]) — эксплуатация (умолчание). */
    SMTP,
    ;

    companion object {
        /** Режим, если `app.mail.mode` не задан или пуст: один для свойства и для выбора бина ([MailModeCondition]). */
        val DEFAULT: MailMode = SMTP
    }
}

/**
 * Параметры писем (`app.mail.*`). Имя отличается от `MailProperties` Spring Boot (`spring.mail.*` — транспорт SMTP).
 * В режиме [MailMode.SMTP] адрес отправителя обязателен и должен быть валидным email, иначе старт падает (ADR-0011, п. 5).
 */
@ConfigurationProperties("app.mail")
data class AppMailProperties(
    val mode: MailMode = MailMode.DEFAULT,
    val fromAddress: String? = null,
    val fromName: String = "auto-statistic",
) {
    /** Разобранный адрес отправителя; `null`, если не задан или невалиден (допустимо только в режиме заглушки). */
    val sender: EmailAddress? = fromAddress?.let { EmailAddress.parse(it).getOrNull() }

    init {
        require(mode != MailMode.SMTP || sender != null) {
            "app.mail.from-address (APP_MAIL_FROM_ADDRESS) must be a valid email when app.mail.mode=smtp"
        }
    }
}
