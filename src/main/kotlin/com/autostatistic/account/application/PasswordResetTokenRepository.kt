package com.autostatistic.account.application

import com.autostatistic.account.domain.PasswordResetToken
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.TokenHash

interface PasswordResetTokenRepository {
    fun replace(token: PasswordResetToken)

    fun findByHash(hash: TokenHash): PasswordResetToken?

    fun delete(
        userId: UserId,
        hash: TokenHash,
    )
}
