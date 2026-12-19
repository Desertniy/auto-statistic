package com.autostatistic.audit.application

import com.autostatistic.audit.domain.SecurityAuditEvent
import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.support.LogCapture
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.springframework.dao.DataAccessResourceFailureException
import java.time.Instant

class SecurityAuditLogTest :
    FunSpec({
        test("records the exception class without exposing exception content or failing the operation") {
            val audit = SecurityAuditLog(UnavailableAuditRepository())
            val request = RequestContext(IpAddress("127.0.0.1"), null)
            val logged = LogCapture.capture { audit.loginUnknownEmail("unknown@example.com", request, Instant.EPOCH) }

            logged.result.getOrThrow()
            logged.text shouldContain
                "Security audit write failed: type=LOGIN, outcome=UNKNOWN_EMAIL, error=DataAccessResourceFailureException"
            logged.text shouldNotContain "unknown@example.com"
            logged.text shouldNotContain AUDIT_STORAGE_FAILURE
        }
    })

internal const val AUDIT_STORAGE_FAILURE = "private database diagnostic"

internal class UnavailableAuditRepository : SecurityAuditRepository {
    override fun insert(event: SecurityAuditEvent): Unit =
        throw DataAccessResourceFailureException(AUDIT_STORAGE_FAILURE)

    override fun deleteOlderThan(threshold: Instant): Int = 0
}
