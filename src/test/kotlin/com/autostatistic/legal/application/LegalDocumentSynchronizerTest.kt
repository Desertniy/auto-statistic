package com.autostatistic.legal.application

import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.LegalDocumentVersionId
import com.autostatistic.legal.domain.currentOf
import com.autostatistic.legal.domain.document
import com.autostatistic.legal.domain.toDefinition
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class LegalDocumentSynchronizerTest :
    FunSpec({
        // 2026-05-31 21:30 UTC = 2026-06-01 00:30 по Москве: «сегодня» считается по московской дате.
        val clock = Clock.fixed(Instant.parse("2026-05-31T21:30:00Z"), ZoneOffset.UTC)
        val policy = document("privacy-policy-stub-1", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
        val consent = document("personal-data-consent-stub-1", LegalDocumentType.PERSONAL_DATA_CONSENT, "2026-01-01")

        test("publishes new versions with the current instant") {
            val repository = InMemoryLegalDocumentRepository()

            LegalDocumentSynchronizer(repository, clock).synchronize(listOf(policy, consent).map { it.toDefinition() })

            repository.published shouldContainExactly
                listOf(policy to Instant.now(clock), consent to Instant.now(clock))
        }

        test("keeps the published text and starts when a published version is changed") {
            val repository = InMemoryLegalDocumentRepository(listOf(policy, consent))

            LegalDocumentSynchronizer(repository, clock)
                .synchronize(listOf(policy.copy(content = "changed"), consent).map { it.toDefinition() })

            repository.findAll() shouldContainExactly listOf(policy, consent)
        }

        test("treats a version effective on the Moscow date as current even before UTC midnight") {
            val future = document("privacy-policy-2", LegalDocumentType.PRIVACY_POLICY, "2026-06-01")
            val repository = InMemoryLegalDocumentRepository()

            LegalDocumentSynchronizer(repository, clock)
                .synchronize(listOf(future, consent).map { it.toDefinition() })

            repository.findCurrent(LegalDocumentType.PRIVACY_POLICY, LocalDate.parse("2026-06-01")) shouldBe future
        }

        test("fails startup when a document type has no version in effect") {
            val future = document("privacy-policy-2", LegalDocumentType.PRIVACY_POLICY, "2026-06-02")
            val repository = InMemoryLegalDocumentRepository()

            val error =
                shouldThrow<IllegalStateException> {
                    LegalDocumentSynchronizer(repository, clock)
                        .synchronize(listOf(future, consent).map { it.toDefinition() })
                }

            error.message shouldContain "No current PRIVACY_POLICY version"
        }
    })

/** In-memory порт: вставка только при свободных id и паре (тип, дата), как `ON CONFLICT DO NOTHING`. */
private class InMemoryLegalDocumentRepository(
    initial: List<LegalDocument> = emptyList(),
) : LegalDocumentRepository {
    private val rows = initial.map { it to Instant.EPOCH }.toMutableList()

    val published: List<Pair<LegalDocument, Instant>> get() = rows.filter { it.second != Instant.EPOCH }

    override fun findAll(): List<LegalDocument> = rows.map { it.first }

    override fun findById(id: LegalDocumentVersionId): LegalDocument? = findAll().find { it.id == id }

    override fun findCurrent(
        type: LegalDocumentType,
        today: LocalDate,
    ): LegalDocument? = currentOf(findAll(), type, today)

    override fun insertIfAbsent(
        document: LegalDocument,
        publishedAt: Instant,
    ): Boolean =
        findAll()
            .none { it.id == document.id || (it.type == document.type && it.effectiveFrom == document.effectiveFrom) }
            .also { free -> if (free) rows += document to publishedAt }
}
