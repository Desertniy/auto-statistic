package com.autostatistic.legal.domain

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import java.time.LocalDate

/** Версия документа, как её описал оператор в конфигурации (ещё не разобранная: id — сырая строка). */
data class LegalDocumentDefinition(
    val id: String,
    val type: LegalDocumentType,
    val effectiveFrom: LocalDate,
    val content: String,
    val stub: Boolean,
)

/** Поле опубликованной версии; [label] — имя в сообщениях оператору. */
enum class LegalDocumentField(
    val label: String,
) {
    TYPE("type"),
    EFFECTIVE_FROM("effectiveFrom"),
    CONTENT("content"),
    STUB("stub"),
}

sealed interface SyncConflict {
    /** Опубликованную версию пытаются изменить, сохранив её id; изменение не применяется. */
    data class ChangedPublishedVersion(
        val id: LegalDocumentVersionId,
        val changedFields: List<LegalDocumentField>,
    ) : SyncConflict

    /** Новая версия претендует на дату, на которую у типа уже есть версия (в БД или раньше в конфигурации). */
    data class DuplicateEffectiveDate(
        val id: LegalDocumentVersionId,
        val type: LegalDocumentType,
        val effectiveFrom: LocalDate,
    ) : SyncConflict

    /** Определение с позицией [index] в конфигурации нельзя опубликовать. */
    data class InvalidDefinition(
        val index: Int,
        val reason: String,
    ) : SyncConflict
}

/** Что вставить и о чём сообщить оператору. Совпадающая с сохранённой версия — ни вставка, ни конфликт. */
data class SyncPlan(
    val toInsert: List<LegalDocument>,
    val conflicts: List<SyncConflict>,
)

/**
 * План синхронизации конфигурации с сохранёнными версиями (только добавление, опубликованное неизменяемо).
 * Определения рассматриваются по порядку; из нескольких определений с одним id в работу берётся первое,
 * остальные — [SyncConflict.InvalidDefinition].
 */
fun planSync(
    stored: List<LegalDocument>,
    configured: List<LegalDocumentDefinition>,
): SyncPlan {
    val storedById = stored.associateBy { it.id }
    val empty = Accumulator(SyncPlan(emptyList(), emptyList()), firstIndexById = emptyMap())
    return configured
        .foldIndexed(empty) { index, acc, definition ->
            acc.step(index, definition.toDocument(index, acc.firstIndexById), storedById, stored)
        }.plan
}

private data class Accumulator(
    val plan: SyncPlan,
    val firstIndexById: Map<LegalDocumentVersionId, Int>,
)

private fun Accumulator.step(
    index: Int,
    parsed: Either<SyncConflict.InvalidDefinition, LegalDocument>,
    storedById: Map<LegalDocumentVersionId, LegalDocument>,
    stored: List<LegalDocument>,
): Accumulator =
    parsed.fold(
        { invalid -> copy(plan = plan.withConflict(invalid)) },
        { document ->
            Accumulator(
                plan = plan.with(document, storedById[document.id], stored),
                firstIndexById = firstIndexById + (document.id to index),
            )
        },
    )

private fun LegalDocumentDefinition.toDocument(
    index: Int,
    firstIndexById: Map<LegalDocumentVersionId, Int>,
): Either<SyncConflict.InvalidDefinition, LegalDocument> =
    either {
        val versionId =
            LegalDocumentVersionId
                .parse(id)
                .mapLeft { SyncConflict.InvalidDefinition(index, "invalid id '${it.raw}'") }
                .bind()
        ensure(content.isNotBlank()) { SyncConflict.InvalidDefinition(index, "empty text of '$id'") }
        val first = firstIndexById[versionId]
        ensure(first == null) { SyncConflict.InvalidDefinition(index, "duplicate id '$id' (first defined at $first)") }
        LegalDocument(versionId, type, effectiveFrom, content, stub)
    }

private fun SyncPlan.with(
    document: LegalDocument,
    published: LegalDocument?,
    stored: List<LegalDocument>,
): SyncPlan =
    when {
        published != null -> {
            changedFields(published, document)
                .takeIf { it.isNotEmpty() }
                ?.let { withConflict(SyncConflict.ChangedPublishedVersion(document.id, it)) }
                ?: this
        }

        (stored + toInsert).any { it.type == document.type && it.effectiveFrom == document.effectiveFrom } -> {
            withConflict(SyncConflict.DuplicateEffectiveDate(document.id, document.type, document.effectiveFrom))
        }

        else -> {
            copy(toInsert = toInsert + document)
        }
    }

private fun SyncPlan.withConflict(conflict: SyncConflict): SyncPlan = copy(conflicts = conflicts + conflict)

private fun changedFields(
    published: LegalDocument,
    configured: LegalDocument,
): List<LegalDocumentField> =
    listOfNotNull(
        LegalDocumentField.TYPE.takeIf { published.type != configured.type },
        LegalDocumentField.EFFECTIVE_FROM.takeIf { published.effectiveFrom != configured.effectiveFrom },
        LegalDocumentField.CONTENT.takeIf { published.content != configured.content },
        LegalDocumentField.STUB.takeIf { published.stub != configured.stub },
    )
