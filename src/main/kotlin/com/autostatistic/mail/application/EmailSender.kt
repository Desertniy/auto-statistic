package com.autostatistic.mail.application

import arrow.core.Either
import com.autostatistic.shared.domain.EmailAddress

/** Код типа письма для логов (`"email-confirmation"` и т.п.); задаётся модулем-отправителем. */
@JvmInline
value class EmailKind(
    val code: String,
) {
    override fun toString(): String = code
}

/**
 * Текстовое письмо (`text/plain; charset=UTF-8`) на русском языке. Тема и тело могут содержать ссылки с токенами,
 * поэтому в [toString] их нет (NFR-SEC-3).
 */
data class EmailMessage(
    val to: EmailAddress,
    val kind: EmailKind,
    val subject: String,
    val body: String,
) {
    override fun toString(): String = "EmailMessage(to=$to, kind=$kind)"
}

/** Письмо не доставлено почтовому сервису; подробности — в логе отправителя. */
data object EmailDeliveryFailed

/**
 * Порт отправки писем (ADR-0011). Вызывается после коммита транзакции use case; `Left` логируется вызывающим и не меняет
 * ответ пользователю.
 */
fun interface EmailSender {
    fun send(message: EmailMessage): Either<EmailDeliveryFailed, Unit>
}
