package com.autostatistic.account.application

import com.autostatistic.account.domain.AuthSession
import com.autostatistic.account.domain.AuthenticatedUser
import com.autostatistic.account.domain.SessionId
import com.autostatistic.shared.domain.TokenHash
import java.time.Instant

interface AuthSessionRepository {
    fun insert(session: AuthSession)

    fun findActiveByHash(hash: TokenHash): AuthenticatedUser?

    fun revoke(
        id: SessionId,
        at: Instant,
    )
}
