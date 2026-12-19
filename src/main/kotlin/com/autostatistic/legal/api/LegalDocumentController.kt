package com.autostatistic.legal.api

import com.autostatistic.legal.application.LegalDocumentQueries
import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentError
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.shared.api.ApiProblems
import com.autostatistic.shared.api.ProblemDetailSchema
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON_VALUE
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

/** Публичные документы (FR-SES-3): текущие версии политики и согласия и любая опубликованная версия по id. */
@RestController
@RequestMapping("/api/v1/legal-documents")
@Tag(name = "legal-documents", description = "Политика конфиденциальности и согласие на обработку ПДн")
class LegalDocumentController(
    private val queries: LegalDocumentQueries,
) {
    @GetMapping("/current")
    @Operation(operationId = "getCurrentLegalDocuments", summary = "Текущие версии политики и согласия")
    @ApiResponse(responseCode = "200", description = "Текущие документы")
    fun current(): CurrentLegalDocumentsResponse =
        queries.current().let { current ->
            CurrentLegalDocumentsResponse(listOf(current.privacyPolicy, current.consent).map { it.toResponse() })
        }

    @GetMapping("/{versionId}")
    @Operation(operationId = "getLegalDocumentVersion", summary = "Опубликованная версия документа")
    @ApiResponse(
        responseCode = "200",
        description = "Документ найден",
        content = [
            Content(
                mediaType = APPLICATION_JSON_VALUE,
                schema = Schema(implementation = LegalDocumentResponse::class),
            ),
        ],
    )
    @ApiResponse(
        responseCode = "404",
        description = "Документ не найден",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = ProblemDetailSchema::class),
                examples = [
                    ExampleObject(
                        name = "legal-document-not-found",
                        value = LegalApiExamples.LEGAL_DOCUMENT_NOT_FOUND,
                    ),
                ],
            ),
        ],
    )
    fun byId(
        @Parameter(description = "Идентификатор опубликованной версии", example = LegalApiExamples.VERSION_ID)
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
    @field:Schema(example = LegalApiExamples.VERSION_ID)
    val versionId: String,
    @field:Schema(example = "2026-01-01")
    val effectiveFrom: LocalDate,
    @field:Schema(example = "Текст опубликованного документа")
    val text: String,
    @field:Schema(example = "true")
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
