package com.autostatistic.legal.domain

import io.kotest.assertions.arrow.core.shouldBeRight
import java.time.LocalDate

/** Тестовые конструкторы доменных объектов `legal`. */
fun versionId(raw: String): LegalDocumentVersionId = LegalDocumentVersionId.parse(raw).shouldBeRight()

fun document(
    id: String,
    type: LegalDocumentType,
    effectiveFrom: String,
    content: String = "text of $id",
    stub: Boolean = true,
): LegalDocument = LegalDocument(versionId(id), type, LocalDate.parse(effectiveFrom), content, stub)

fun LegalDocument.toDefinition(): LegalDocumentDefinition =
    LegalDocumentDefinition(id.value, type, effectiveFrom, content, stub)
