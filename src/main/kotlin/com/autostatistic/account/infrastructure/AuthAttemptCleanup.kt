package com.autostatistic.account.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class AuthAttemptCleanup(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    @Scheduled(fixedDelay = 300_000)
    fun removeExpired() {
        val now = clock.instant().utc()
        jdbc
            .sql(
                """
                DELETE FROM auth_request_quota WHERE ctid IN (
                    SELECT ctid FROM auth_request_quota WHERE expires_at <= :now
                    ORDER BY expires_at LIMIT 1000 FOR UPDATE SKIP LOCKED
                )
                """.trimIndent(),
            ).param("now", now)
            .update()
        jdbc
            .sql(
                """
                DELETE FROM auth_login_attempt WHERE ctid IN (
                    SELECT ctid FROM auth_login_attempt WHERE expires_at <= :now
                    ORDER BY expires_at LIMIT 1000 FOR UPDATE SKIP LOCKED
                )
                """.trimIndent(),
            ).param("now", now)
            .update()
    }
}
