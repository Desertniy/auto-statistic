package com.autostatistic.account.domain

import com.autostatistic.shared.domain.TokenHash
import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import java.util.UUID

class EmailVerificationTokenTest :
    FunSpec({
        val now = Instant.parse("2026-12-19T12:00:00Z")
        val expiresAt = now + Duration.ofDays(1)
        val token =
            EmailVerificationToken(UUID.randomUUID(), UserId(UUID.randomUUID()), TokenHash("fixture"), now, expiresAt)

        test("consumes a fresh token just before expiry") {
            val consumedAt = expiresAt.minusSeconds(1)
            token.consume(consumedAt).shouldBeRight().usedAt shouldBe consumedAt
            token.usedAt shouldBe null
        }

        test("rejects a token at expiry and later") {
            val expected = ConfirmationError.Expired(token.userId)
            token.consume(expiresAt).shouldBeLeft(expected)
            token.consume(expiresAt.plusSeconds(1)).shouldBeLeft(expected)
        }

        test("rejects used and revoked tokens even after they expire") {
            val expected = ConfirmationError.AlreadyUsedOrRevoked(token.userId)
            token.copy(usedAt = now).consume(expiresAt).shouldBeLeft(expected)
            token.copy(revokedAt = now).consume(now).shouldBeLeft(expected)
        }
    })
