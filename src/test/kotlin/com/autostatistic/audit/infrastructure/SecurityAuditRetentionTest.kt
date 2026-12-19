package com.autostatistic.audit.infrastructure

import com.autostatistic.audit.application.SecurityAuditRepository
import com.autostatistic.audit.domain.SecurityAuditEvent
import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.support.DedicatedPostgresConfiguration
import com.autostatistic.support.MutableClock
import com.autostatistic.support.TestClockConfiguration
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.config.CronTask
import org.springframework.scheduling.config.ScheduledTaskHolder
import java.time.Duration
import java.time.OffsetDateTime

@SpringBootTest(properties = ["app.audit.purge-cron=0 12 4 * * *"])
@Import(DedicatedPostgresConfiguration::class, TestClockConfiguration::class)
@ApplyExtension(SpringExtension::class)
class SecurityAuditRetentionTest(
    repository: SecurityAuditRepository,
    retentionJob: SecurityAuditRetentionJob,
    clock: MutableClock,
    jdbc: JdbcClient,
    taskHolder: ScheduledTaskHolder,
    properties: AuditProperties,
) : FunSpec({
        test("the configured daily audit purge is scheduled") {
            taskHolder.scheduledTasks
                .map { it.task }
                .filterIsInstance<CronTask>()
                .map { it.expression } shouldBe listOf(properties.purgeCron)
        }

        test("the purge deletes rows strictly older than retention and is safe to repeat") {
            val now = clock.instant()
            val threshold = now - Duration.ofDays(365)
            val request = RequestContext(IpAddress("127.0.0.1"), null)
            val fresh = now - Duration.ofDays(364)
            listOf(now - Duration.ofDays(366), threshold.minusSeconds(1), threshold, fresh).forEach {
                repository.insert(SecurityAuditEvent.confirmationInvalidToken(request, it))
            }

            repeat(2) { retentionJob.purgeExpired() }

            jdbc
                .sql("SELECT occurred_at FROM security_audit_event ORDER BY occurred_at")
                .query(OffsetDateTime::class.java)
                .list()
                .map { it.shouldNotBeNull().toInstant() } shouldBe listOf(threshold, fresh)
        }
    })
