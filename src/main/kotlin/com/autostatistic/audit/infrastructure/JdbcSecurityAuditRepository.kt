package com.autostatistic.audit.infrastructure

import com.autostatistic.audit.application.SecurityAuditRepository
import com.autostatistic.audit.domain.SecurityAuditEvent
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcSecurityAuditRepository(
    private val jdbc: JdbcClient,
) : SecurityAuditRepository {
    override fun insert(event: SecurityAuditEvent) {
        jdbc
            .sql(
                """
                INSERT INTO security_audit_event
                    (id, occurred_at, event_type, outcome, user_id, subject_email, ip, user_agent, revoked_session_count)
                VALUES
                    (:id, :occurredAt, :eventType, :outcome, :userId, :subjectEmail,
                     CAST(:ip AS inet), :userAgent, :revokedCount)
                """.trimIndent(),
            ).param("id", UUID.randomUUID())
            .param("occurredAt", event.occurredAt.atOffset(ZoneOffset.UTC))
            .param("eventType", event.type.name)
            .param("outcome", event.outcome.name)
            .param("userId", event.userId)
            .param("subjectEmail", event.subjectEmail)
            .param("ip", event.request.ip.value)
            .param("userAgent", event.request.userAgent?.value)
            .param("revokedCount", event.revokedSessionCount)
            .update()
    }

    override fun deleteOlderThan(threshold: Instant): Int =
        jdbc
            .sql("DELETE FROM security_audit_event WHERE occurred_at < :threshold")
            .param("threshold", threshold.atOffset(ZoneOffset.UTC))
            .update()
}
