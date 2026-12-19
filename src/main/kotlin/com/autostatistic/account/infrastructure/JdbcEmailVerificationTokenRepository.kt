package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.EmailVerificationTokenRepository
import com.autostatistic.account.domain.EmailVerificationToken
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.TokenHash
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcEmailVerificationTokenRepository(
    private val jdbc: JdbcClient,
) : EmailVerificationTokenRepository {
    override fun insert(token: EmailVerificationToken) {
        jdbc
            .sql(
                """
                INSERT INTO email_verification_token (id, user_id, token_hash, created_at, expires_at, used_at, revoked_at)
                VALUES (:id, :userId, :tokenHash, :createdAt, :expiresAt, :usedAt, :revokedAt)
                """.trimIndent(),
            ).param("id", token.id)
            .param("userId", token.userId.value)
            .param("tokenHash", token.tokenHash.value)
            .param("createdAt", token.createdAt.atOffset(ZoneOffset.UTC))
            .param("expiresAt", token.expiresAt.atOffset(ZoneOffset.UTC))
            .param("usedAt", token.usedAt?.atOffset(ZoneOffset.UTC))
            .param("revokedAt", token.revokedAt?.atOffset(ZoneOffset.UTC))
            .update()
    }

    override fun findByHashForUpdate(hash: TokenHash): EmailVerificationToken? =
        jdbc
            .sql(
                """
                SELECT id, user_id, token_hash, created_at, expires_at, used_at, revoked_at
                FROM email_verification_token WHERE token_hash = :hash FOR UPDATE
                """.trimIndent(),
            ).param("hash", hash.value)
            .query { result, _ ->
                EmailVerificationToken(
                    id = result.getObject("id", UUID::class.java),
                    userId = UserId(result.getObject("user_id", UUID::class.java)),
                    tokenHash = TokenHash(result.getString("token_hash")),
                    createdAt = result.getObject("created_at", OffsetDateTime::class.java).toInstant(),
                    expiresAt = result.getObject("expires_at", OffsetDateTime::class.java).toInstant(),
                    usedAt = result.getObject("used_at", OffsetDateTime::class.java)?.toInstant(),
                    revokedAt = result.getObject("revoked_at", OffsetDateTime::class.java)?.toInstant(),
                )
            }.optional()
            .orElse(null)

    override fun markUsed(
        id: UUID,
        at: Instant,
    ) {
        jdbc
            .sql("UPDATE email_verification_token SET used_at = :at WHERE id = :id")
            .param("id", id)
            .param("at", at.atOffset(ZoneOffset.UTC))
            .update()
    }

    override fun revokeActive(
        userId: UserId,
        at: Instant,
    ) {
        jdbc
            .sql(
                """
                UPDATE email_verification_token SET revoked_at = :at
                WHERE user_id = :userId AND used_at IS NULL AND revoked_at IS NULL
                """.trimIndent(),
            ).param("userId", userId.value)
            .param("at", at.atOffset(ZoneOffset.UTC))
            .update()
    }
}
