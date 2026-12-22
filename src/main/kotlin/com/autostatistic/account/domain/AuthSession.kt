package com.autostatistic.account.domain

import java.time.Instant
import java.util.UUID

@JvmInline
value class SessionId(
    val value: UUID,
)

data class AuthSession(
    val id: SessionId,
    val userId: UserId,
    val createdAt: Instant,
    val lastActivityAt: Instant,
    val absoluteExpiresAt: Instant,
    val revokedAt: Instant? = null,
)

data class AuthenticatedUser(
    val userId: UserId,
    val sessionId: SessionId,
)

sealed interface LoginFailure {
    data class AttemptDenied(
        val denial: AuthAttemptDenial,
    ) : LoginFailure

    data class UnknownEmail(
        val enteredEmail: String,
    ) : LoginFailure

    data class WrongPassword(
        val userId: UserId,
    ) : LoginFailure

    data class EmailNotConfirmed(
        val userId: UserId,
    ) : LoginFailure
}
