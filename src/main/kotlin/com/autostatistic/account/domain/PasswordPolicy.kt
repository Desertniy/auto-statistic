package com.autostatistic.account.domain

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import com.autostatistic.shared.domain.EmailAddress

@JvmInline
value class RawPassword(
    val value: String,
) {
    override fun toString(): String = "RawPassword(***)"
}

@JvmInline
value class PasswordHash(
    val value: String,
) {
    override fun toString(): String = "PasswordHash(***)"
}

@JvmInline
value class ValidPassword private constructor(
    val value: String,
) {
    override fun toString(): String = "ValidPassword(***)"

    companion object {
        internal fun validate(
            raw: RawPassword,
            email: EmailAddress?,
            common: CommonPasswords,
        ): Either<PasswordViolation, ValidPassword> =
            either {
                val length = raw.value.codePointCount(0, raw.value.length)
                ensure(length >= PasswordPolicy.MIN) { PasswordViolation.TooShort }
                ensure(length <= PasswordPolicy.MAX) { PasswordViolation.TooLong }
                ensure(
                    email == null || !raw.value.equals(email.value, ignoreCase = true),
                ) { PasswordViolation.EqualsEmail }
                ensure(!common.contains(raw)) { PasswordViolation.Common }
                ValidPassword(raw.value)
            }
    }
}

object PasswordPolicy {
    const val MIN = 12
    const val MAX = 128

    fun validate(
        raw: RawPassword,
        email: EmailAddress?,
        common: CommonPasswords,
    ): Either<PasswordViolation, ValidPassword> = ValidPassword.validate(raw, email, common)
}

sealed interface PasswordViolation {
    data object TooShort : PasswordViolation

    data object TooLong : PasswordViolation

    data object EqualsEmail : PasswordViolation

    data object Common : PasswordViolation
}

fun interface CommonPasswords {
    fun contains(candidate: RawPassword): Boolean
}

interface PasswordHasher {
    fun hash(password: ValidPassword): PasswordHash

    fun matches(
        password: RawPassword,
        hash: PasswordHash,
    ): Boolean

    fun matchesDummy(password: RawPassword)
}
