package com.autostatistic.legal.domain

import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withTests
import io.kotest.matchers.shouldBe

class LegalDocumentVersionIdTest :
    FunSpec({
        context("accepts operator ids of the allowed format") {
            withTests("privacy-policy-stub-1", "a", "0", "consent-2026.06", "a" + "b".repeat(63)) { raw ->
                LegalDocumentVersionId.parse(raw).shouldBeRight().value shouldBe raw
            }
        }

        context("rejects ids outside the format") {
            // Пустая строка — отдельным тестом: Kotest не допускает пустое имя data-теста.
            test("empty id") {
                LegalDocumentVersionId.parse("").shouldBeLeft() shouldBe InvalidVersionId("")
            }

            withTests(
                "Privacy-policy",
                "-policy",
                ".policy",
                "policy_1",
                "policy 1",
                "политика",
                "../etc",
                "a" + "b".repeat(64),
            ) { raw ->
                LegalDocumentVersionId.parse(raw).shouldBeLeft() shouldBe InvalidVersionId(raw)
            }
        }
    })
