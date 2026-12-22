package com.autostatistic.account.domain

import com.autostatistic.shared.domain.TokenHash
import java.time.Duration
import java.time.Instant

data class PasswordResetToken(
    val userId: UserId,
    val hash: TokenHash,
    val expiresAt: Instant,
) {
    fun isExpired(at: Instant): Boolean = at >= expiresAt

    companion object {
        fun issue(
            userId: UserId,
            hash: TokenHash,
            at: Instant,
        ): PasswordResetToken = PasswordResetToken(userId, hash, at + Duration.ofHours(1))
    }
}
