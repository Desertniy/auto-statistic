package com.autostatistic.legal.infrastructure

import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.document
import com.autostatistic.legal.domain.versionId
import com.autostatistic.support.DedicatedPostgresConfiguration
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

// Добавляет версии документов (глобальное состояние) — поэтому собственный контейнер (ADR-0007).
@SpringBootTest
@Import(DedicatedPostgresConfiguration::class)
@ApplyExtension(SpringExtension::class)
class JdbcLegalDocumentRepositoryTest(
    repository: JdbcLegalDocumentRepository,
    jdbc: JdbcClient,
) : FunSpec({
        val publishedAt = Instant.parse("2026-11-08T10:15:30.123456Z")

        test("inserts a version once and reads it back by id with every field") {
            val doc = document("repo-policy-2030", LegalDocumentType.PRIVACY_POLICY, "2030-01-01", stub = false)

            repository.insertIfAbsent(doc, publishedAt).shouldBeTrue()
            repository.insertIfAbsent(doc.copy(content = "other"), publishedAt).shouldBeFalse()

            repository.findById(doc.id) shouldBe doc
            repository.findAll() shouldContain doc
            jdbc
                .sql("SELECT published_at FROM legal_document_version WHERE id = :id")
                .param("id", doc.id.value)
                .query { rs, _ -> rs.getObject("published_at", OffsetDateTime::class.java) }
                .single()
                .toInstant() shouldBe publishedAt
        }

        test("does not insert a second version of the same type on an occupied date") {
            val first = document("repo-consent-2031-a", LegalDocumentType.PERSONAL_DATA_CONSENT, "2031-01-01")
            val second = document("repo-consent-2031-b", LegalDocumentType.PERSONAL_DATA_CONSENT, "2031-01-01")

            repository.insertIfAbsent(first, publishedAt).shouldBeTrue()
            repository.insertIfAbsent(second, publishedAt).shouldBeFalse()

            repository.findById(second.id).shouldBeNull()
        }

        test("returns null for an unknown id") {
            repository.findById(versionId("repo-unknown")).shouldBeNull()
        }

        test("finds the latest version in effect and ignores future ones") {
            val past = document("repo-policy-2040", LegalDocumentType.PRIVACY_POLICY, "2040-01-01")
            val latest = document("repo-policy-2040-06", LegalDocumentType.PRIVACY_POLICY, "2040-06-01")
            val future = document("repo-policy-2041", LegalDocumentType.PRIVACY_POLICY, "2041-01-01")
            listOf(past, latest, future).forEach { repository.insertIfAbsent(it, publishedAt) }

            repository.findCurrent(LegalDocumentType.PRIVACY_POLICY, LocalDate.parse("2040-12-31")) shouldBe latest
            repository.findCurrent(LegalDocumentType.PRIVACY_POLICY, LocalDate.parse("2040-06-01")) shouldBe latest
            repository.findCurrent(LegalDocumentType.PRIVACY_POLICY, LocalDate.parse("2040-05-31")) shouldBe past
        }

        context("published versions are immutable at the database level (trigger)") {
            val doc = document("repo-immutable", LegalDocumentType.PRIVACY_POLICY, "2050-01-01")

            beforeTest { repository.insertIfAbsent(doc, publishedAt) }

            test("direct UPDATE is rejected") {
                val error =
                    shouldThrow<DataAccessException> {
                        jdbc
                            .sql("UPDATE legal_document_version SET content = :content WHERE id = :id")
                            .param("content", "changed")
                            .param("id", doc.id.value)
                            .update()
                    }
                error.message.orEmpty() shouldContain "legal_document_version is immutable"
                repository.findById(doc.id) shouldBe doc
            }

            test("direct DELETE is rejected") {
                val error =
                    shouldThrow<DataAccessException> {
                        jdbc
                            .sql("DELETE FROM legal_document_version WHERE id = :id")
                            .param("id", doc.id.value)
                            .update()
                    }
                error.message.orEmpty() shouldContain "legal_document_version is immutable"
                repository.findById(doc.id) shouldBe doc
            }

            test("TRUNCATE is rejected") {
                shouldThrow<DataAccessException> { jdbc.sql("TRUNCATE legal_document_version").update() }
                repository.findById(doc.id) shouldBe doc
            }
        }
    })
