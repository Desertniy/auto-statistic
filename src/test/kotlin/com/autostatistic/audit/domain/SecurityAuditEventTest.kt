package com.autostatistic.audit.domain

import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.RequestContext
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.util.UUID

class SecurityAuditEventTest :
    FunSpec({
        val request = RequestContext(IpAddress("127.0.0.1"), null)
        val now = Instant.parse("2026-12-19T12:00:00Z")

        test("keeps the user and request metadata for a known subject") {
            val userId = UUID.randomUUID()
            val event = SecurityAuditEvent.registered(userId, request, now)
            event.type shouldBe SecurityEventType.REGISTRATION
            event.outcome shouldBe SecurityEventOutcome.SUCCESS
            event.userId shouldBe userId
            event.subjectEmail shouldBe null
            event.request shouldBe request
            event.occurredAt shouldBe now
        }

        test("records the successful bulk revocation count without a subject email") {
            val userId = UUID.randomUUID()
            val event = SecurityAuditEvent.loggedOutAll(userId, 3, request, now)
            event.type shouldBe SecurityEventType.LOGOUT_ALL
            event.outcome shouldBe SecurityEventOutcome.SUCCESS
            event.revokedSessionCount shouldBe 3
            event.subjectEmail shouldBe null
            shouldThrow<IllegalArgumentException> { SecurityAuditEvent.loggedOutAll(userId, 0, request, now) }
        }

        test("keeps up to 254 Unicode characters from an unknown login subject") {
            val expected = "a".repeat(253) + "📨"
            val event = SecurityAuditEvent.loginUnknownEmail("  ${expected}remaining  ", request, now)
            event.type shouldBe SecurityEventType.LOGIN
            event.outcome shouldBe SecurityEventOutcome.UNKNOWN_EMAIL
            event.userId shouldBe null
            event.subjectEmail shouldBe expected
        }

        test("replaces NULs so PostgreSQL can store malformed login input") {
            val event = SecurityAuditEvent.loginUnknownEmail("a\u0000b", request, now)
            event.subjectEmail shouldBe "a\uFFFDb"
        }
    })
