package com.autostatistic.shared.api

import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED
import java.net.URI

/**
 * Схема OpenAPI ошибки API (ADR-0008, ADR-0013). Не создаётся в коде, только схема OpenAPI: ответы строит [ApiProblems]
 * (или Spring MVC для стандартных ошибок, например синтаксически битого JSON).
 */
@Schema(name = "ProblemDetail", description = "Ошибка API в формате RFC 7807")
class ProblemDetailSchema(
    @field:Schema(
        requiredMode = REQUIRED,
        description = "urn:auto-statistic:problem:<code>; about:blank — стандартная ошибка Spring",
        example = "urn:auto-statistic:problem:legal-document-not-found",
    )
    val type: URI,
    @field:Schema(requiredMode = REQUIRED, description = "Краткое имя проблемы", example = "Документ не найден")
    val title: String,
    @field:Schema(requiredMode = REQUIRED, description = "HTTP-статус", example = "404")
    val status: Int,
    @field:Schema(
        requiredMode = NOT_REQUIRED,
        description = "Сообщение для пользователя",
        example = "Версия документа не найдена",
    )
    val detail: String?,
    @field:Schema(
        requiredMode = NOT_REQUIRED,
        description = "Путь запроса",
        example = "/api/v1/legal-documents/unknown-1",
    )
    val instance: URI?,
    @field:Schema(
        requiredMode = NOT_REQUIRED,
        description = "Машинный код ошибки (= <code> из type); нет у стандартных ошибок Spring",
        example = "legal-document-not-found",
    )
    val code: String?,
)

/** Схема OpenAPI ошибки валидации полей (`validation-failed`). Не создаётся в коде, только схема OpenAPI. */
@Schema(
    name = "ValidationProblemDetail",
    description = "Ошибка валидации: все ошибки полей запроса сразу",
    allOf = [ProblemDetailSchema::class],
)
class ValidationProblemDetailSchema(
    @field:Schema(requiredMode = REQUIRED, description = "Всегда validation-failed", example = "validation-failed")
    val code: String,
    @field:ArraySchema(
        schema = Schema(implementation = FieldError::class),
        arraySchema = Schema(requiredMode = REQUIRED, description = "Ошибки полей"),
        minItems = 1,
    )
    val errors: List<FieldError>,
)
