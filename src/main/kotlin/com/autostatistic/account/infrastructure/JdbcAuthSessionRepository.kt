package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.AuthSessionRepository
import com.autostatistic.account.application.SessionToken
import com.autostatistic.account.application.SessionTokenKind
import com.autostatistic.account.domain.AuthSession
import com.autostatistic.account.domain.SessionId
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.TokenHash
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.OffsetDateTime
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
                INSERT INTO auth_session (id, user_id, created_at, last_activity_at, absolute_expires_at)
                VALUES (:id, :userId, :createdAt, :activityAt, :absoluteExpiresAt)
                """.trimIndent(),
            ).param("id", session.id.value)
            .param("userId", session.userId.value)
            .param("createdAt", session.createdAt.utc())
            .param("activityAt", session.lastActivityAt.utc())
            .param("absoluteExpiresAt", session.absoluteExpiresAt.utc())
            .update()
    }

    override fun addCredentials(
        id: SessionId,
        accessHash: TokenHash,
        accessExpiresAt: Instant,
        refreshHash: TokenHash,
    ) {
        jdbc
            .sql(
                """
                INSERT INTO auth_session_token (token_hash, session_id, kind, access_expires_at)
                VALUES (:accessHash, :id, 'ACCESS', :accessExpiresAt), (:refreshHash, :id, 'REFRESH', NULL)
                """.trimIndent(),
            ).param("accessHash", accessHash.value)
            .param("id", id.value)
            .param("accessExpiresAt", accessExpiresAt.utc())
            .param("refreshHash", refreshHash.value)
            .update()
    }

    override fun findToken(
        hash: TokenHash,
        kind: SessionTokenKind,
    ): SessionToken? =
        jdbc
            .sql(
                """
                SELECT session_id, access_expires_at, consumed_at
                FROM auth_session_token WHERE token_hash = :hash AND kind = :kind
                """.trimIndent(),
            ).param("hash", hash.value)
            .param("kind", kind.name)
            .query { row, _ ->
                SessionToken(
                    SessionId(row.getObject("session_id", UUID::class.java)),
                    row.instant("access_expires_at"),
                    row.instant("consumed_at"),
                )
            }.optional()
            .orElse(null)

    override fun lock(id: SessionId): AuthSession? =
        jdbc
            .sql(
                """
                SELECT id, user_id, created_at, last_activity_at, absolute_expires_at, revoked_at
                FROM auth_session WHERE id = :id FOR UPDATE
                """.trimIndent(),
            ).param("id", id.value)
            .query { row, _ ->
                AuthSession(
                    id,
                    UserId(row.getObject("user_id", UUID::class.java)),
                    checkNotNull(row.instant("created_at")),
                    checkNotNull(row.instant("last_activity_at")),
                    checkNotNull(row.instant("absolute_expires_at")),
                    row.instant("revoked_at"),
                )
            }.optional()
            .orElse(null)

    override fun touch(
        id: SessionId,
        at: Instant,
    ) {
        jdbc
            .sql("UPDATE auth_session SET last_activity_at = GREATEST(last_activity_at, :at) WHERE id = :id")
            .param("at", at.utc())
            .param("id", id.value)
            .update()
    }

    override fun consumeRefresh(
        hash: TokenHash,
        at: Instant,
    ) {
        jdbc
            .sql("UPDATE auth_session_token SET consumed_at = :at WHERE token_hash = :hash")
            .param("at", at.utc())
            .param("hash", hash.value)
            .update()
    }

    override fun revoke(
        id: SessionId,
        at: Instant,
    ) {
        jdbc
            .sql("UPDATE auth_session SET revoked_at = :at WHERE id = :id AND revoked_at IS NULL")
            .param("at", at.utc())
            .param("id", id.value)
            .update()
    }

    override fun revokeForUser(
        userId: UserId,
        at: Instant,
        except: SessionId?,
    ): List<SessionId> =
        jdbc
            .sql(
                """
                UPDATE auth_session SET revoked_at = :at
                WHERE user_id = :userId AND revoked_at IS NULL
                    AND id IS DISTINCT FROM CAST(:except AS uuid)
                RETURNING id
                """.trimIndent(),
            ).param("userId", userId.value)
            .param("at", at.utc())
            .param("except", except?.value)
            .query { row, _ -> SessionId(row.getObject("id", UUID::class.java)) }
            .list()

    private fun Instant.utc(): OffsetDateTime = atOffset(ZoneOffset.UTC)

    private fun ResultSet.instant(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()
}
