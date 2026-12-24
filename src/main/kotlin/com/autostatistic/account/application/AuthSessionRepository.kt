package com.autostatistic.account.application

import com.autostatistic.account.domain.AuthSession
import com.autostatistic.account.domain.SessionId
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.TokenHash
import java.time.Instant

enum class SessionTokenKind {
    ACCESS,
    REFRESH,
}

data class SessionToken(
    val sessionId: SessionId,
    val accessExpiresAt: Instant?,
    val consumedAt: Instant?,
)

interface AuthSessionRepository {
    fun insert(session: AuthSession)

    fun addCredentials(
        id: SessionId,
        accessHash: TokenHash,
        accessExpiresAt: Instant,
        refreshHash: TokenHash,
    )

    fun findToken(
        hash: TokenHash,
        kind: SessionTokenKind,
    ): SessionToken?

    fun lock(id: SessionId): AuthSession?

    fun touch(
        id: SessionId,
        at: Instant,
    )

    fun consumeRefresh(
        hash: TokenHash,
        at: Instant,
    )

    fun revoke(
        id: SessionId,
        at: Instant,
    )

    fun revokeForUser(
        userId: UserId,
        at: Instant,
        except: SessionId? = null,
    ): List<SessionId>
}
