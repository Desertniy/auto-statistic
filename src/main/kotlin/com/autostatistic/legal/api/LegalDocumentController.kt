package com.autostatistic.legal.api

import com.autostatistic.legal.application.LegalDocumentQueries
import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentError
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.shared.api.ApiProblems
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

/** Публичные документы (FR-SES-3): текущие версии политики и согласия и любая опубликованная версия по id. */
@RestController
@RequestMapping("/api/v1/legal-documents")
class LegalDocumentController(
    private val queries: LegalDocumentQueries,
) {
    @GetMapping("/current")
    fun current(): CurrentLegalDocumentsResponse =
        queries.current().let { current ->
            CurrentLegalDocumentsResponse(listOf(current.privacyPolicy, current.consent).map { it.toResponse() })
        }

    @GetMapping("/{versionId}")
    fun byId(
        @PathVariable versionId: String,
    ): ResponseEntity<*> =
        queries.byId(versionId).fold(
            { error -> error.toProblem() },
            { document -> ResponseEntity.ok(document.toResponse()) },
        )

    private fun LegalDocumentError.toProblem(): ResponseEntity<*> =
        when (this) {
            is LegalDocumentError.NotFound -> {
                ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    ApiProblems.problem(
                        HttpStatus.NOT_FOUND,
                        code = "legal-document-not-found",
                        title = "Документ не найден",
                        detail = "Версия документа не найдена",
                    ),
                )
            }
        }
}

data class LegalDocumentResponse(
    val type: LegalDocumentType,
    val versionId: String,
    val effectiveFrom: LocalDate,
    val text: String,
    val stub: Boolean,
)

data class CurrentLegalDocumentsResponse(
    val documents: List<LegalDocumentResponse>,
)

private fun LegalDocument.toResponse(): LegalDocumentResponse =
    LegalDocumentResponse(
        type = type,
        versionId = id.value,
        effectiveFrom = effectiveFrom,
        text = content,
        stub = stub,
    )
