package com.autostatistic.audit.infrastructure

import com.autostatistic.audit.application.SecurityAuditRetention
import com.autostatistic.shared.domain.BusinessTime
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class SecurityAuditRetentionJob(
    private val retention: SecurityAuditRetention,
    private val clock: Clock,
) {
    @Scheduled(cron = "\${app.audit.purge-cron}", zone = BusinessTime.ZONE_ID)
    fun purgeExpired() {
        retention.purgeExpired(clock.instant())
    }
}

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class AuditSchedulingConfiguration
