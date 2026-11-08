package com.autostatistic.shared.domain

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import java.util.Locale

/**
 * Email-адрес в нормализованном виде (`trim` + нижний регистр). Формат прагматичный, только ASCII: одна `@`,
 * локальная часть 1–64 символа без ведущей, замыкающей и двойной точки, домен — минимум две метки `[A-Za-z0-9-]`
 * длиной 1–63 без `-` по краям; адрес целиком — не длиннее [MAX_LENGTH] символов.
 */
@JvmInline
value class EmailAddress private constructor(
    val value: String,
) {
    override fun toString(): String = value

    companion object {
        const val MAX_LENGTH = 254
        private const val MAX_LOCAL_PART_LENGTH = 64

        private const val ATOM = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+"
        private const val LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
        private val FORMAT = Regex("^($ATOM(?:\\.$ATOM)*)@($LABEL(?:\\.$LABEL)+)$")

        fun parse(raw: String): Either<EmailAddressError, EmailAddress> =
            either {
                val trimmed = raw.trim()
                ensure(trimmed.isNotEmpty()) { EmailAddressError.Blank }
                ensure(trimmed.length <= MAX_LENGTH) { EmailAddressError.TooLong }
                val localPart = FORMAT.matchEntire(trimmed)?.groupValues?.get(1)
                ensure(localPart != null && localPart.length <= MAX_LOCAL_PART_LENGTH) {
                    EmailAddressError.InvalidFormat
                }
                EmailAddress(trimmed.lowercase(Locale.ROOT))
            }
    }
}

sealed interface EmailAddressError {
    data object Blank : EmailAddressError

    data object TooLong : EmailAddressError

    data object InvalidFormat : EmailAddressError
}
