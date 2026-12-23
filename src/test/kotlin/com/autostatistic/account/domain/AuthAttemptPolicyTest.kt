package com.autostatistic.account.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class AuthAttemptPolicyTest :
    FunSpec({
        val start = Instant.parse("2026-03-01T00:00:00Z")
        val clear = LoginAttemptState(emptyList(), null, 0)
        val window = Duration.ofMinutes(15)

        fun failFive(
            initial: LoginAttemptState,
            time: Instant,
        ): LoginAttemptState = (1..5).fold(initial) { state, _ -> state.recordFailure(time) }

        test("evicts an attempt at the exact edge of the rolling window") {
            val first = clear.recordFailure(start)
            val later = start + window
            val four = (1..4).fold(first) { state, _ -> state.recordFailure(later) }
            four.remaining(later) shouldBe null
            four.failures shouldBe List(4) { later }
            four.recordFailure(later).remaining(later) shouldBe window
        }

        test("escalates to a finite cap and forgets the level after its deadline") {
            val durations = listOf(15L, 30L, 60L, 120L, 120L).map(Duration::ofMinutes)
            val last =
                durations.fold(start to clear) { (time, prior), duration ->
                    val current = failFive(prior, time)
                    current.remaining(time) shouldBe duration
                    current.remaining(time + duration) shouldBe null
                    time + duration to current
                }
            val fresh = last.first + Duration.ofHours(24)
            failFive(last.second, fresh).remaining(fresh) shouldBe window
        }

        test("denied requests cannot move a quota deadline and the new window is inclusive") {
            val quota = RequestQuota(2, window)
            val full = QuotaState(2, start + window)
            full.consume(start, quota) shouldBe null
            full.consume(start + window, quota) shouldBe QuotaState(1, start + window + window)
            AuthAttemptDenial.Limited(Duration.ofMillis(1001)).retryAfterSeconds() shouldBe 2L
            AuthAttemptDenial.Limited(Duration.ofMillis(1)).retryAfterSeconds() shouldBe 1L
        }
    })
