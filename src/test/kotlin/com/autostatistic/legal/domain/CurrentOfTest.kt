package com.autostatistic.legal.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.LocalDate

class CurrentOfTest :
    FunSpec({
        val today = LocalDate.of(2026, 11, 8)

        test("picks the latest version that is already in effect") {
            val older = document("privacy-1", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
            val newer = document("privacy-2", LegalDocumentType.PRIVACY_POLICY, "2026-06-01")

            currentOf(listOf(newer, older), LegalDocumentType.PRIVACY_POLICY, today) shouldBe newer
        }

        test("does not treat a future version as current") {
            val current = document("privacy-1", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
            val future = document("privacy-2", LegalDocumentType.PRIVACY_POLICY, "2026-11-09")

            currentOf(listOf(current, future), LegalDocumentType.PRIVACY_POLICY, today) shouldBe current
        }

        test("treats a version effective today as current") {
            val todays = document("privacy-2", LegalDocumentType.PRIVACY_POLICY, "2026-11-08")

            currentOf(listOf(todays), LegalDocumentType.PRIVACY_POLICY, today) shouldBe todays
        }

        test("ignores versions of the other document type") {
            val consent = document("consent-1", LegalDocumentType.PERSONAL_DATA_CONSENT, "2026-01-01")

            currentOf(listOf(consent), LegalDocumentType.PRIVACY_POLICY, today).shouldBeNull()
        }

        test("returns null when only future versions exist") {
            val future = document("privacy-1", LegalDocumentType.PRIVACY_POLICY, "2027-01-01")

            currentOf(listOf(future), LegalDocumentType.PRIVACY_POLICY, today).shouldBeNull()
        }
    })
