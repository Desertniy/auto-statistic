package com.autostatistic.account.domain

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import com.autostatistic.legal.domain.LegalDocumentVersionId
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.TokenHash
import java.time.Instant
import java.util.UUID

@JvmInline
value class UserId(
    val value: UUID,
)

@JvmInline
value class DisplayName private constructor(
    val value: String,
) {
    companion object {
        private const val MAX_LENGTH = 100

        fun parse(raw: String?): Either<DisplayNameError, DisplayName?> =
            either {
                val name = raw?.trim()?.takeIf(String::isNotEmpty)
                name?.let {
                    ensure(it.codePointCount(0, it.length) <= MAX_LENGTH) { DisplayNameError.TooLong }
                    DisplayName(it)
                }
            }
    }
}

sealed interface DisplayNameError {
    data object TooLong : DisplayNameError
}

data class User(
    val id: UserId,
    val email: EmailAddress,
    val displayName: DisplayName?,
    val passwordHash: PasswordHash,
    val emailConfirmedAt: Instant?,
    val createdAt: Instant,
) {
    val isEmailConfirmed: Boolean get() = emailConfirmedAt != null
}

data class Consent(
    val userId: UserId,
    val privacyPolicyVersion: LegalDocumentVersionId,
    val consentVersion: LegalDocumentVersionId,
    val givenAt: Instant,
    val ip: IpAddress,
)

data class EmailVerificationToken(
    val id: UUID,
    val userId: UserId,
    val tokenHash: TokenHash,
    val createdAt: Instant,
    val expiresAt: Instant,
    val usedAt: Instant? = null,
    val revokedAt: Instant? = null,
) {
    fun consume(now: Instant): Either<ConfirmationError, EmailVerificationToken> =
        either {
            ensure(usedAt == null && revokedAt == null) { ConfirmationError.AlreadyUsedOrRevoked(userId) }
            ensure(now < expiresAt) { ConfirmationError.Expired(userId) }
            copy(usedAt = now)
        }
}

sealed interface RegistrationOutcome {
    data class Registered(
        val userId: UserId,
    ) : RegistrationOutcome

    data class EmailAlreadyRegistered(
        val existingUserId: UserId,
    ) : RegistrationOutcome
}
