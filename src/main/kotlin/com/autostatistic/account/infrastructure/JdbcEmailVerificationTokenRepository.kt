package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.EmailVerificationTokenRepository
import com.autostatistic.account.domain.EmailVerificationToken
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.ZoneOffset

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
}
