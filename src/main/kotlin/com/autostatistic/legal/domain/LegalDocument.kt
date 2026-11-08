package com.autostatistic.legal.domain

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import java.time.LocalDate

enum class LegalDocumentType {
    PRIVACY_POLICY,
    PERSONAL_DATA_CONSENT,
}

/** Идентификатор версии документа, назначенный оператором: `^[a-z0-9][a-z0-9.-]{0,63}$`. */
@JvmInline
value class LegalDocumentVersionId private constructor(
    val value: String,
) {
    override fun toString(): String = value

    companion object {
        private val FORMAT = Regex("^[a-z0-9][a-z0-9.-]{0,63}$")

        fun parse(raw: String): Either<InvalidVersionId, LegalDocumentVersionId> =
            either {
                ensure(FORMAT.matches(raw)) { InvalidVersionId(raw) }
                LegalDocumentVersionId(raw)
            }
    }
}

data class InvalidVersionId(
    val raw: String,
)

/** Опубликованная (или готовая к публикации) версия документа. Опубликованная версия неизменяема. */
data class LegalDocument(
    val id: LegalDocumentVersionId,
    val type: LegalDocumentType,
    val effectiveFrom: LocalDate,
    val content: String,
    val stub: Boolean,
)

sealed interface LegalDocumentError {
    /** Версии нет или идентификатор синтаксически неверен — для клиента это одно и то же. */
    data class NotFound(
        val id: String,
    ) : LegalDocumentError
}

/** Текущая версия типа на дату [today]: с максимальной `effectiveFrom ≤ today`; версии из будущего не текущие. */
fun currentOf(
    documents: List<LegalDocument>,
    type: LegalDocumentType,
    today: LocalDate,
): LegalDocument? =
    documents
        .filter { it.type == type && it.effectiveFrom <= today }
        .maxByOrNull { it.effectiveFrom }
