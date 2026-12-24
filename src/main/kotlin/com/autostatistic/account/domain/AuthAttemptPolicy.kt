package com.autostatistic.account.domain

import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.IpAddress
import java.time.Duration
import java.time.Instant

enum class AuthOperation {
    LOGIN,
    REGISTER,
    RESEND_CONFIRMATION,
    FORGOT_PASSWORD,
    CHANGE_PASSWORD,
}

sealed interface QuotaSubject {
    data class Source(
        val ip: IpAddress,
    ) : QuotaSubject

    data class Account(
        val email: EmailAddress,
    ) : QuotaSubject
}

data class RequestQuota(
    val count: Int,
    val window: Duration,
) {
    init {
        require(count > 0 && window.toMillis() > 0)
    }
}

data class QuotaState(
    val used: Int,
    val expiresAt: Instant,
) {
    fun consume(
        now: Instant,
        quota: RequestQuota,
    ): QuotaState? =
        when {
            now >= expiresAt -> QuotaState(1, now.plus(quota.window))
            used < quota.count -> copy(used = used + 1)
            else -> null
        }
}

sealed interface AuthAttemptDenial {
    data class Limited(
        val remaining: Duration,
    ) : AuthAttemptDenial {
        fun retryAfterSeconds(): Long = maxOf(1, remaining.seconds + if (remaining.nano == 0) 0 else 1)
    }

    data object Unavailable : AuthAttemptDenial
}

data class LoginAttemptState(
    val failures: List<Instant>,
    val blockedUntil: Instant?,
    val level: Int,
) {
    fun remaining(now: Instant): Duration? = blockedUntil?.takeIf { it > now }?.let { Duration.between(now, it) }

    fun recordFailure(now: Instant): LoginAttemptState {
        val current = prune(now)
        val failures = current.failures + now
        if (failures.size < FAILURE_LIMIT) return current.copy(failures = failures)
        val nextLevel = minOf(current.level + 1, BLOCK_MINUTES.size)
        return LoginAttemptState(emptyList(), now.plus(Duration.ofMinutes(BLOCK_MINUTES[nextLevel - 1])), nextLevel)
    }

    fun prune(now: Instant): LoginAttemptState {
        val activeHistory = blockedUntil?.takeIf { it.plus(HISTORY) > now }
        return LoginAttemptState(
            failures.filter { it > now.minus(FAILURE_WINDOW) },
            activeHistory,
            if (activeHistory == null) 0 else level,
        )
    }

    fun expiresAt(now: Instant): Instant =
        maxOf(failures.lastOrNull()?.plus(FAILURE_WINDOW) ?: now, blockedUntil?.plus(HISTORY) ?: now)

    companion object {
        private const val FAILURE_LIMIT = 5
        private val BLOCK_MINUTES = listOf(15L, 30L, 60L, 120L)
        private val FAILURE_WINDOW = Duration.ofMinutes(15)
        private val HISTORY = Duration.ofHours(24)
    }
}
