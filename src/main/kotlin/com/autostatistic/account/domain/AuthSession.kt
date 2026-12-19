package com.autostatistic.account.domain

import com.autostatistic.shared.domain.TokenHash
import java.time.Instant
import java.util.UUID

@JvmInline
value class SessionId(
    val value: UUID,
)

data class AuthSession(
    val id: SessionId,
    val userId: UserId,
    val tokenHash: TokenHash,
    val createdAt: Instant,
)

data class AuthenticatedUser(
    val userId: UserId,
    val sessionId: SessionId,
)

sealed interface LoginFailure {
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
