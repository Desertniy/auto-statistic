package com.autostatistic.legal.application

import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.LegalDocumentVersionId
import java.time.Instant
import java.time.LocalDate

/** Хранилище опубликованных версий документов: только чтение и добавление (версии неизменяемы). */
interface LegalDocumentRepository {
    fun findAll(): List<LegalDocument>

    fun findById(id: LegalDocumentVersionId): LegalDocument?

    /** Версия типа с максимальной `effectiveFrom ≤ today`. */
    fun findCurrent(
        type: LegalDocumentType,
        today: LocalDate,
    ): LegalDocument?

    /** `true` — версия вставлена; `false` — id или пара (тип, дата) уже заняты (например, соседним экземпляром). */
    fun insertIfAbsent(
        document: LegalDocument,
        publishedAt: Instant,
    ): Boolean
}
