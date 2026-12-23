package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.AuthAttemptRepository
import com.autostatistic.account.application.AuthAttemptStorageException
import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.account.domain.LoginAttemptState
import com.autostatistic.account.domain.QuotaState
import com.autostatistic.account.domain.QuotaSubject
import com.autostatistic.shared.domain.EmailAddress
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

@Repository
class JdbcAuthAttemptRepository(
    private val jdbc: JdbcClient,
    private val properties: AuthAttemptProperties,
) : AuthAttemptRepository {
    override fun lockQuota(
        operation: AuthOperation,
        subject: QuotaSubject,
    ): QuotaState {
        val params = quotaKey(operation, subject)
        return acquire(
            params,
            """
            INSERT INTO auth_request_quota (operation, scope, subject, used, expires_at)
            VALUES (:operation, :scope, :subject, 0, '-infinity')
            ON CONFLICT (operation, scope, subject) DO NOTHING
            """.trimIndent(),
            "SELECT used, expires_at FROM auth_request_quota WHERE $QUOTA_KEY FOR UPDATE",
        ) { row -> QuotaState(row.getInt("used"), checkNotNull(row.instant("expires_at"))) }
    }

    override fun saveQuota(
        operation: AuthOperation,
        subject: QuotaSubject,
        state: QuotaState,
    ) {
        storage {
            jdbc
                .sql("UPDATE auth_request_quota SET used = :used, expires_at = :expires WHERE $QUOTA_KEY")
                .params(quotaKey(operation, subject))
                .param("used", state.used)
                .param("expires", state.expiresAt.utc())
                .update()
        }
    }

    override fun lockLogin(email: EmailAddress): LoginAttemptState =
        acquire(
            mapOf("email" to email.value),
            """
            INSERT INTO auth_login_attempt (email, failed_at, block_level, expires_at)
            VALUES (:email, '{}', 0, '-infinity')
            ON CONFLICT (email) DO NOTHING
            """.trimIndent(),
            """
            SELECT failed_at, blocked_until, block_level
            FROM auth_login_attempt WHERE email = :email FOR UPDATE
            """.trimIndent(),
            ::loginState,
        )

    override fun saveLogin(
        email: EmailAddress,
        state: LoginAttemptState,
        now: Instant,
    ) {
        storage {
            jdbc
                .sql(
                    """
                    UPDATE auth_login_attempt SET failed_at = CAST(:failures AS timestamptz[]),
                        blocked_until = :blocked, block_level = :level, expires_at = :expires
                    WHERE email = :email
                    """.trimIndent(),
                ).param("email", email.value)
                .param("failures", state.failures.joinToString(",", "{", "}"))
                .param("blocked", state.blockedUntil?.utc())
                .param("level", state.level)
                .param("expires", state.expiresAt(now).utc())
                .update()
        }
    }

    private fun <T : Any> acquire(
        params: Map<String, String>,
        insert: String,
        select: String,
        read: (ResultSet) -> T,
    ): T =
        storage {
            val deadline = System.nanoTime() + properties.lockTimeout.toNanos()
            val originalTimeout = jdbc.sql("SELECT current_setting('lock_timeout')").query(String::class.java).single()
            var row: T? = null
            while (row == null) {
                setTimeoutBefore(deadline)
                jdbc.sql(insert).params(params).update()
                setTimeoutBefore(deadline)
                row =
                    jdbc
                        .sql(select)
                        .params(params)
                        .query { rs, _ -> read(rs) }
                        .optional()
                        .orElse(null)
            }
            setTimeout(originalTimeout)
            row
        }

    private fun setTimeoutBefore(deadline: Long) {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) throw AuthAttemptStorageException()
        setTimeout(maxOf(1, TimeUnit.NANOSECONDS.toMillis(remaining)).toString())
    }

    private fun setTimeout(timeout: String) {
        jdbc
            .sql("SELECT set_config('lock_timeout', :timeout, true)")
            .param("timeout", timeout)
            .query(String::class.java)
            .single()
    }

    private fun quotaKey(
        operation: AuthOperation,
        subject: QuotaSubject,
    ): Map<String, String> {
        val (scope, value) =
            when (subject) {
                is QuotaSubject.Source -> "IP" to subject.ip.value
                is QuotaSubject.Account -> "EMAIL" to subject.email.value
            }
        return mapOf("operation" to operation.name, "scope" to scope, "subject" to value)
    }

    private fun loginState(row: ResultSet): LoginAttemptState {
        val failures = row.getArray("failed_at")
        val instants =
            try {
                (failures.array as Array<*>).map { (it as Timestamp).toInstant() }
            } finally {
                failures.free()
            }
        return LoginAttemptState(instants, row.instant("blocked_until"), row.getInt("block_level"))
    }

    private companion object {
        const val QUOTA_KEY = "operation = :operation AND scope = :scope AND subject = :subject"
    }
}

private fun ResultSet.instant(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()

internal fun Instant.utc(): OffsetDateTime = atOffset(ZoneOffset.UTC)

private inline fun <T> storage(block: () -> T): T =
    try {
        block()
    } catch (failure: DataAccessException) {
        throw AuthAttemptStorageException(failure)
    }
