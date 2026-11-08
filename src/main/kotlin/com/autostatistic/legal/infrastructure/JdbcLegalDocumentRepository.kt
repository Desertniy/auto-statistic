package com.autostatistic.legal.infrastructure

import com.autostatistic.legal.application.LegalDocumentRepository
import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.LegalDocumentVersionId
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class JdbcLegalDocumentRepository(
    private val jdbc: JdbcClient,
) : LegalDocumentRepository {
    override fun findAll(): List<LegalDocument> =
        jdbc
            .sql("$SELECT ORDER BY type, effective_from")
            .query { rs, _ -> rs.toLegalDocument() }
            .list()

    override fun findById(id: LegalDocumentVersionId): LegalDocument? =
        jdbc
            .sql("$SELECT WHERE id = :id")
            .param("id", id.value)
            .query { rs, _ -> rs.toLegalDocument() }
            .optional()
            .orElse(null)

    override fun findCurrent(
        type: LegalDocumentType,
        today: LocalDate,
    ): LegalDocument? =
        jdbc
            .sql("$SELECT WHERE type = :type AND effective_from <= :today ORDER BY effective_from DESC LIMIT 1")
            .param("type", type.name)
            .param("today", today)
            .query { rs, _ -> rs.toLegalDocument() }
            .optional()
            .orElse(null)

    // Цель конфликта не указана намеренно: и PK (id), и UNIQUE (type, effective_from) при одновременном старте двух
    // экземпляров означают «версию уже опубликовал сосед». Конфликты конфигурации отсекает planSync до вставки.
    override fun insertIfAbsent(
        document: LegalDocument,
        publishedAt: Instant,
    ): Boolean =
        jdbc
            .sql(
                """
                INSERT INTO legal_document_version (id, type, effective_from, content, stub, published_at)
                VALUES (:id, :type, :effectiveFrom, :content, :stub, :publishedAt)
                ON CONFLICT DO NOTHING
                """.trimIndent(),
            ).param("id", document.id.value)
            .param("type", document.type.name)
            .param("effectiveFrom", document.effectiveFrom)
            .param("content", document.content)
            .param("stub", document.stub)
            .param("publishedAt", OffsetDateTime.ofInstant(publishedAt, ZoneOffset.UTC))
            .update() == 1

    private fun ResultSet.toLegalDocument(): LegalDocument {
        val rawId = getString("id")
        return LegalDocument(
            // Формат id в БД гарантирует CHECK legal_document_version_id_format — нарушение здесь инвариант, не бизнес-ошибка.
            id =
                checkNotNull(LegalDocumentVersionId.parse(rawId).getOrNull()) {
                    "Stored legal document version id '$rawId' is invalid"
                },
            type = LegalDocumentType.valueOf(getString("type")),
            effectiveFrom = getObject("effective_from", LocalDate::class.java),
            content = getString("content"),
            stub = getBoolean("stub"),
        )
    }

    private companion object {
        const val SELECT = "SELECT id, type, effective_from, content, stub FROM legal_document_version"
    }
}
