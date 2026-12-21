package com.autostatistic.account.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import java.util.UUID

class SessionPolicyTest :
    FunSpec({
        val start = Instant.parse("2026-12-21T12:00:00Z")
        val idle = Duration.ofDays(30)
        val absolute = Duration.ofDays(90)
        val access = Duration.ofMinutes(15)
        val policy = SessionPolicy(idle, absolute, access)
        val session =
            AuthSession(SessionId(UUID.randomUUID()), UserId(UUID.randomUUID()), start, start, start.plus(absolute))

        test("idle deadline is inclusive") {
            policy.expiry(session, start.plus(idle).minusNanos(1)) shouldBe null
            policy.expiry(session, start.plus(idle)) shouldBe SessionExpiry.IDLE_TIMEOUT
        }

        test("absolute deadline takes precedence and caps access lifetime") {
            val deadline = session.absoluteExpiresAt
            val at = deadline.minusSeconds(1)
            policy.expiry(session.copy(lastActivityAt = at), at) shouldBe null
            policy.expiry(session, deadline) shouldBe SessionExpiry.ABSOLUTE_TIMEOUT
            policy.accessExpiresAt(at, session) shouldBe deadline
        }

        test("rejects nonpositive or incorrectly ordered durations") {
            shouldThrow<IllegalArgumentException> { SessionPolicy(idle, absolute, Duration.ZERO) }
            shouldThrow<IllegalArgumentException> { SessionPolicy(idle, absolute, idle) }
            shouldThrow<IllegalArgumentException> { SessionPolicy(absolute, idle, access) }
        }
    })
