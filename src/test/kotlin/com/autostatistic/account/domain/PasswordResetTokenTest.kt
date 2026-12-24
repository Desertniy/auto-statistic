package com.autostatistic.account.domain

import com.autostatistic.shared.domain.TokenHash
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.util.UUID

class PasswordResetTokenTest :
    FunSpec({
        test("expires at the one-hour boundary") {
            val issuedAt = Instant.parse("2026-01-01T12:00:00Z")
            val token = PasswordResetToken.issue(UserId(UUID.randomUUID()), TokenHash("fixture"), issuedAt)

            token.expiresAt shouldBe Instant.parse("2026-01-01T13:00:00Z")
            token.isExpired(token.expiresAt.minusNanos(1)) shouldBe false
            token.isExpired(token.expiresAt) shouldBe true
            token.isExpired(token.expiresAt.plusNanos(1)) shouldBe true
        }
    })
