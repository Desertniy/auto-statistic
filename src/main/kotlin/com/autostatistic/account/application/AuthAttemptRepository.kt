package com.autostatistic.account.application

import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.account.domain.LoginAttemptState
import com.autostatistic.account.domain.QuotaState
import com.autostatistic.account.domain.QuotaSubject
import com.autostatistic.account.domain.RequestQuota
import com.autostatistic.shared.domain.EmailAddress
import java.time.Instant

interface AuthAttemptRepository {
    fun lockQuota(
        operation: AuthOperation,
        subject: QuotaSubject,
    ): QuotaState

    fun saveQuota(
        operation: AuthOperation,
        subject: QuotaSubject,
        state: QuotaState,
    )

    fun lockLogin(email: EmailAddress): LoginAttemptState

    fun saveLogin(
        email: EmailAddress,
        state: LoginAttemptState,
        now: Instant,
    )
}

fun interface AuthQuotaPolicy {
    fun quota(
        operation: AuthOperation,
        subject: QuotaSubject,
    ): RequestQuota
}

class AuthAttemptStorageException(
    cause: Throwable? = null,
) : RuntimeException(cause)
