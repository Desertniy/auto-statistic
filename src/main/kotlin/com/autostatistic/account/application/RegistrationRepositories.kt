package com.autostatistic.account.application

import arrow.core.Either
import com.autostatistic.account.domain.Consent
import com.autostatistic.account.domain.EmailVerificationToken
import com.autostatistic.account.domain.PasswordHash
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.TokenHash
import java.time.Instant
import java.util.UUID

data object EmailTaken

interface UserRepository {
    fun findByEmail(email: EmailAddress): User?

    fun findById(id: UserId): User?

    fun lockById(id: UserId): Boolean

    fun insert(user: User): Either<EmailTaken, Unit>

    fun updatePasswordHash(
        userId: UserId,
        hash: PasswordHash,
    )

    fun findByEmailForUpdate(email: EmailAddress): User?

    fun lockByVerificationToken(hash: TokenHash): Boolean

    fun confirmEmail(
        userId: UserId,
        at: Instant,
    )
}

fun interface ConsentRepository {
    fun insert(consent: Consent)
}

interface EmailVerificationTokenRepository {
    fun insert(token: EmailVerificationToken)

    fun findByHashForUpdate(hash: TokenHash): EmailVerificationToken?

    fun markUsed(
        id: UUID,
        at: Instant,
    )

    fun revokeActive(
        userId: UserId,
        at: Instant,
    )
}
