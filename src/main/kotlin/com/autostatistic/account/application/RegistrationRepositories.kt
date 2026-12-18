package com.autostatistic.account.application

import arrow.core.Either
import com.autostatistic.account.domain.Consent
import com.autostatistic.account.domain.EmailVerificationToken
import com.autostatistic.account.domain.User
import com.autostatistic.shared.domain.EmailAddress

data object EmailTaken

interface UserRepository {
    fun findByEmail(email: EmailAddress): User?

    fun insert(user: User): Either<EmailTaken, Unit>
}

fun interface ConsentRepository {
    fun insert(consent: Consent)
}

fun interface EmailVerificationTokenRepository {
    fun insert(token: EmailVerificationToken)
}
