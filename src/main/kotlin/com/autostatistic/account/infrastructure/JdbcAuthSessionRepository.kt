package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.AuthSessionRepository
import com.autostatistic.account.domain.AuthSession
import com.autostatistic.account.domain.AuthenticatedUser
import com.autostatistic.account.domain.SessionId
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.TokenHash
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcAuthSessionRepository(
    private val jdbc: JdbcClient,
) : AuthSessionRepository {
    override fun insert(session: AuthSession) {
        jdbc
            .sql(
                """
                INSERT INTO auth_session (id, user_id, token_hash, created_at)
                VALUES (:id, :userId, :tokenHash, :createdAt)
                """.trimIndent(),
            ).param("id", session.id.value)
            .param("userId", session.userId.value)
            .param("tokenHash", session.tokenHash.value)
            .param("createdAt", session.createdAt.atOffset(ZoneOffset.UTC))
            .update()
    }

    override fun findActiveByHash(hash: TokenHash): AuthenticatedUser? =
        jdbc
            .sql("SELECT id, user_id FROM auth_session WHERE token_hash = :hash AND revoked_at IS NULL")
            .param("hash", hash.value)
            .query { row, _ ->
                AuthenticatedUser(
                    UserId(row.getObject("user_id", UUID::class.java)),
                    SessionId(row.getObject("id", UUID::class.java)),
                )
            }.optional()
            .orElse(null)

    override fun revoke(
        id: SessionId,
        at: Instant,
    ) {
        jdbc
            .sql("UPDATE auth_session SET revoked_at = :at WHERE id = :id AND revoked_at IS NULL")
            .param("at", at.atOffset(ZoneOffset.UTC))
            .param("id", id.value)
            .update()
    }
}
