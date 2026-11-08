package com.autostatistic.legal.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.LocalDate

class PlanSyncTest :
    FunSpec({
        val policy = document("privacy-policy-stub-1", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
        val consent = document("personal-data-consent-stub-1", LegalDocumentType.PERSONAL_DATA_CONSENT, "2026-01-01")
        val policy2 = document("privacy-policy-2", LegalDocumentType.PRIVACY_POLICY, "2026-06-01", stub = false)

        context("publishing") {
            test("inserts every configured version into an empty store") {
                val plan = planSync(emptyList(), listOf(policy, consent).map { it.toDefinition() })

                plan.toInsert shouldContainExactly listOf(policy, consent)
                plan.conflicts.shouldBeEmpty()
            }

            test("skips versions identical to the published ones and inserts only the new one") {
                val plan = planSync(listOf(policy, consent), listOf(policy, consent, policy2).map { it.toDefinition() })

                plan.toInsert shouldContainExactly listOf(policy2)
                plan.conflicts.shouldBeEmpty()
            }

            test("keeps published versions that are no longer configured (insert-only)") {
                val plan = planSync(listOf(policy, consent), listOf(consent.toDefinition()))

                plan.toInsert.shouldBeEmpty()
                plan.conflicts.shouldBeEmpty()
            }
        }

        context("changing a published version") {
            test("reports a content change and does not insert it") {
                val changed = policy.copy(content = "new text").toDefinition()

                val plan = planSync(listOf(policy, consent), listOf(changed, consent.toDefinition()))

                plan.toInsert.shouldBeEmpty()
                plan.conflicts shouldContainExactly
                    listOf(SyncConflict.ChangedPublishedVersion(policy.id, listOf(LegalDocumentField.CONTENT)))
            }

            test("lists every changed field") {
                val changed =
                    LegalDocumentDefinition(
                        id = policy.id.value,
                        type = LegalDocumentType.PERSONAL_DATA_CONSENT,
                        effectiveFrom = LocalDate.parse("2026-02-01"),
                        content = "other",
                        stub = false,
                    )

                val plan = planSync(listOf(policy), listOf(changed))

                plan.conflicts shouldContainExactly
                    listOf(
                        SyncConflict.ChangedPublishedVersion(
                            policy.id,
                            listOf(
                                LegalDocumentField.TYPE,
                                LegalDocumentField.EFFECTIVE_FROM,
                                LegalDocumentField.CONTENT,
                                LegalDocumentField.STUB,
                            ),
                        ),
                    )
            }
        }

        context("effective date collisions") {
            test("rejects a new id on a date already taken by a published version of the same type") {
                val sameDate = document("privacy-policy-other", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")

                val plan = planSync(listOf(policy), listOf(policy, sameDate).map { it.toDefinition() })

                plan.toInsert.shouldBeEmpty()
                plan.conflicts shouldContainExactly
                    listOf(
                        SyncConflict.DuplicateEffectiveDate(
                            sameDate.id,
                            LegalDocumentType.PRIVACY_POLICY,
                            LocalDate.parse("2026-01-01"),
                        ),
                    )
            }

            test("rejects the second of two new versions of the same type and date in the configuration") {
                val first = document("privacy-policy-a", LegalDocumentType.PRIVACY_POLICY, "2026-06-01")
                val second = document("privacy-policy-b", LegalDocumentType.PRIVACY_POLICY, "2026-06-01")

                val plan = planSync(emptyList(), listOf(first, second).map { it.toDefinition() })

                plan.toInsert shouldContainExactly listOf(first)
                plan.conflicts shouldContainExactly
                    listOf(
                        SyncConflict.DuplicateEffectiveDate(
                            second.id,
                            LegalDocumentType.PRIVACY_POLICY,
                            LocalDate.parse("2026-06-01"),
                        ),
                    )
            }

            test("allows the same date for different document types") {
                val plan = planSync(listOf(policy), listOf(policy, consent).map { it.toDefinition() })

                plan.toInsert shouldContainExactly listOf(consent)
                plan.conflicts.shouldBeEmpty()
            }
        }

        context("invalid definitions") {
            test("rejects a definition with an id outside the format") {
                val invalid = policy2.toDefinition().copy(id = "Privacy Policy 2")

                val plan = planSync(emptyList(), listOf(policy.toDefinition(), invalid))

                plan.toInsert shouldContainExactly listOf(policy)
                val conflict = plan.conflicts.single().shouldBeInstanceOf<SyncConflict.InvalidDefinition>()
                conflict.index shouldBe 1
                conflict.reason shouldContain "Privacy Policy 2"
            }

            test("rejects a definition with blank text") {
                val blank = policy2.toDefinition().copy(content = " \n\t")

                val plan = planSync(emptyList(), listOf(blank))

                plan.toInsert.shouldBeEmpty()
                val conflict = plan.conflicts.single().shouldBeInstanceOf<SyncConflict.InvalidDefinition>()
                conflict.index shouldBe 0
                conflict.reason shouldContain "empty text"
            }

            test("rejects repeated definitions of one id and processes only the first") {
                val repeated = policy2.copy(content = "another text", effectiveFrom = LocalDate.parse("2026-07-01"))

                val plan = planSync(emptyList(), listOf(policy2, repeated).map { it.toDefinition() })

                plan.toInsert shouldContainExactly listOf(policy2)
                val conflict = plan.conflicts.single().shouldBeInstanceOf<SyncConflict.InvalidDefinition>()
                conflict.index shouldBe 1
                conflict.reason shouldContain "duplicate id 'privacy-policy-2'"
            }

            test("rejects an identical repeated definition of a published id without reporting a change") {
                val plan = planSync(listOf(policy), listOf(policy, policy).map { it.toDefinition() })

                plan.toInsert.shouldBeEmpty()
                plan.conflicts shouldHaveSize 1
                plan.conflicts
                    .single()
                    .shouldBeInstanceOf<SyncConflict.InvalidDefinition>()
                    .index shouldBe 1
            }
        }
    })
