package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.PasswordResetTokenRepository
import com.autostatistic.account.domain.PasswordResetToken
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.TokenHash
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcPasswordResetTokenRepository(
    private val jdbc: JdbcClient,
) : PasswordResetTokenRepository {
    override fun replace(token: PasswordResetToken) {
        jdbc
            .sql(
                """
                INSERT INTO password_reset_token (user_id, token_hash, expires_at)
                VALUES (:user_id, :hash, :expires_at)
                ON CONFLICT (user_id) DO UPDATE
                    SET token_hash = EXCLUDED.token_hash, expires_at = EXCLUDED.expires_at
                """.trimIndent(),
            ).param("user_id", token.userId.value)
            .param("hash", token.hash.value)
            .param("expires_at", OffsetDateTime.ofInstant(token.expiresAt, ZoneOffset.UTC))
            .update()
    }

    override fun findByHash(hash: TokenHash): PasswordResetToken? =
        jdbc
            .sql("SELECT user_id, expires_at FROM password_reset_token WHERE token_hash = :hash")
            .param("hash", hash.value)
            .query { row, _ ->
                PasswordResetToken(
                    UserId(row.getObject("user_id", UUID::class.java)),
                    hash,
                    row.getObject("expires_at", OffsetDateTime::class.java).toInstant(),
                )
            }.optional()
            .orElse(null)

    override fun delete(
        userId: UserId,
        hash: TokenHash,
    ) {
        check(
            jdbc
                .sql("DELETE FROM password_reset_token WHERE user_id = :user_id AND token_hash = :hash")
                .param("user_id", userId.value)
                .param("hash", hash.value)
                .update() == 1,
        )
    }
}
