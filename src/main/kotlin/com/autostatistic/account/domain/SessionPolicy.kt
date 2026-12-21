package com.autostatistic.account.domain

import java.time.Duration
import java.time.Instant

enum class SessionExpiry {
    IDLE_TIMEOUT,
    ABSOLUTE_TIMEOUT,
}

data class SessionPolicy(
    val idleTimeout: Duration,
    val absoluteTimeout: Duration,
    val accessTokenTtl: Duration,
) {
    init {
        require(accessTokenTtl > Duration.ZERO && accessTokenTtl < idleTimeout && idleTimeout <= absoluteTimeout) {
            "Session durations must satisfy 0 < access-token-ttl < idle-timeout <= absolute-timeout"
        }
    }

    fun expiry(
        session: AuthSession,
        at: Instant,
    ): SessionExpiry? =
        when {
            at >= session.absoluteExpiresAt -> SessionExpiry.ABSOLUTE_TIMEOUT
            at >= session.lastActivityAt.plus(idleTimeout) -> SessionExpiry.IDLE_TIMEOUT
            else -> null
        }

    fun accessExpiresAt(
        at: Instant,
        session: AuthSession,
    ): Instant = minOf(at.plus(accessTokenTtl), session.absoluteExpiresAt)
}
