package com.autostatistic.audit.application

import com.autostatistic.audit.infrastructure.AuditProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Instant

@Service
class SecurityAuditRetention(
    private val repository: SecurityAuditRepository,
    private val properties: AuditProperties,
) {
    fun purgeExpired(now: Instant): Int =
        repository.deleteOlderThan(now - properties.retention).also {
            logger.info("Expired security audit events removed: count={}", it)
        }

    private companion object {
        val logger = LoggerFactory.getLogger(SecurityAuditRetention::class.java)
    }
}
