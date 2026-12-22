package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.AuthQuotaPolicy
import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.account.domain.QuotaSubject
import com.autostatistic.account.domain.RequestQuota
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

private const val DEFAULT_LOCK_SECONDS = 5L
private const val DEFAULT_WINDOW_MINUTES = 15L

private val DEFAULT_COUNTS =
    mapOf(
        AuthOperation.LOGIN to (60 to 30),
        AuthOperation.REGISTER to (20 to 5),
        AuthOperation.RESEND_CONFIRMATION to (20 to 3),
        AuthOperation.FORGOT_PASSWORD to (20 to 3),
        AuthOperation.CHANGE_PASSWORD to (30 to 10),
    )

@ConfigurationProperties("app.auth.attempt-limits")
data class AuthAttemptProperties(
    val login: Quotas = Quotas(),
    val register: Quotas = Quotas(),
    val resendConfirmation: Quotas = Quotas(),
    val forgotPassword: Quotas = Quotas(),
    val changePassword: Quotas = Quotas(),
    val lockTimeout: Duration = Duration.ofSeconds(DEFAULT_LOCK_SECONDS),
) : AuthQuotaPolicy {
    init {
        require(lockTimeout.toMillis() in 1..Int.MAX_VALUE)
    }

    override fun quota(
        operation: AuthOperation,
        subject: QuotaSubject,
    ): RequestQuota {
        val (ipDefault, emailDefault) = DEFAULT_COUNTS.getValue(operation)
        val overrides =
            when (operation) {
                AuthOperation.LOGIN -> login
                AuthOperation.REGISTER -> register
                AuthOperation.RESEND_CONFIRMATION -> resendConfirmation
                AuthOperation.FORGOT_PASSWORD -> forgotPassword
                AuthOperation.CHANGE_PASSWORD -> changePassword
            }
        return when (subject) {
            is QuotaSubject.Source -> overrides.ip.withDefault(ipDefault)
            is QuotaSubject.Account -> overrides.email.withDefault(emailDefault)
        }
    }

    data class Quotas(
        val ip: QuotaOverride = QuotaOverride(),
        val email: QuotaOverride = QuotaOverride(),
    )

    data class QuotaOverride(
        val count: Int? = null,
        val window: Duration = Duration.ofMinutes(DEFAULT_WINDOW_MINUTES),
    ) {
        init {
            require((count == null || count > 0) && window.toMillis() > 0)
        }

        fun withDefault(default: Int) = RequestQuota(count ?: default, window)
    }
}
