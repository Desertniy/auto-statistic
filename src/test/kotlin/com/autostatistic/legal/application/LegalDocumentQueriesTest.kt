package com.autostatistic.legal.application

import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentError
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.LegalDocumentVersionId
import com.autostatistic.legal.domain.currentOf
import com.autostatistic.legal.domain.document
import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withTests
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class LegalDocumentQueriesTest :
    FunSpec({
        val policy1 = document("privacy-policy-stub-1", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
        val policy2 = document("privacy-policy-2", LegalDocumentType.PRIVACY_POLICY, "2026-06-01", stub = false)
        val consent = document("personal-data-consent-stub-1", LegalDocumentType.PERSONAL_DATA_CONSENT, "2026-01-01")

        fun queriesAt(
            instant: String,
            repository: LegalDocumentRepository = FakeLegalDocumentRepository(listOf(policy1, policy2, consent)),
        ) = LegalDocumentQueries(repository, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC))

        context("current() uses the Moscow date (UTC+3), not the UTC date") {
            test("a version effective tomorrow by UTC is current once Moscow midnight has passed") {
                // 2026-05-31 21:00 UTC = 2026-06-01 00:00 по Москве — первая секунда московских суток
                val current = queriesAt("2026-05-31T21:00:00Z").current()

                current.privacyPolicy shouldBe policy2
                current.consent shouldBe consent
            }

            test("a version effective today by Moscow is current late in the Moscow evening") {
                // 2026-06-01 20:59:59 UTC = 2026-06-01 23:59:59 по Москве
                queriesAt("2026-06-01T20:59:59Z").current().privacyPolicy shouldBe policy2
            }

            test("the previous version is still current one second before Moscow midnight") {
                // 2026-05-31 20:59:59 UTC = 2026-05-31 23:59:59 по Москве
                val current = queriesAt("2026-05-31T20:59:59Z").current()

                current.privacyPolicy shouldBe policy1
                current.consent shouldBe consent
            }
        }

        test("current() fails loudly when a type has no version in effect (startup invariant broken)") {
            val repository = FakeLegalDocumentRepository(listOf(policy2, consent))

            val error = shouldThrow<IllegalStateException> { queriesAt("2026-05-31T20:59:59Z", repository).current() }

            error.message shouldContain "No current PRIVACY_POLICY version on 2026-05-31"
        }

        context("byId()") {
            test("returns a published version, including a non-current one") {
                queriesAt("2026-11-08T12:00:00Z").byId("privacy-policy-stub-1").shouldBeRight() shouldBe policy1
            }

            test("returns NotFound with the raw id for an unknown well-formed id") {
                queriesAt("2026-11-08T12:00:00Z").byId("privacy-policy-404").shouldBeLeft() shouldBe
                    LegalDocumentError.NotFound("privacy-policy-404")
            }
        }

        context("byId() returns NotFound for a malformed id without querying the store") {
            withTests("Privacy-Policy-Stub-1", "../etc/passwd", "a" + "b".repeat(64), "privacy policy") { raw ->
                val repository = FakeLegalDocumentRepository(listOf(policy1, policy2, consent))

                queriesAt("2026-11-08T12:00:00Z", repository).byId(raw).shouldBeLeft() shouldBe
                    LegalDocumentError.NotFound(raw)
                repository.findByIdCalls.shouldBeEmpty()
            }
        }
    })

/** Фейковый порт только для чтения; запоминает запросы по id. */
private class FakeLegalDocumentRepository(
    private val documents: List<LegalDocument>,
) : LegalDocumentRepository {
    private val calls = mutableListOf<LegalDocumentVersionId>()

    val findByIdCalls: List<LegalDocumentVersionId> get() = calls.toList()

    override fun findAll(): List<LegalDocument> = documents

    override fun findById(id: LegalDocumentVersionId): LegalDocument? {
        calls += id
        return documents.find { it.id == id }
    }

    override fun findCurrent(
        type: LegalDocumentType,
        today: LocalDate,
    ): LegalDocument? = currentOf(documents, type, today)

    override fun insertIfAbsent(
        document: LegalDocument,
        publishedAt: Instant,
    ): Boolean = error("read-only fake")
}
