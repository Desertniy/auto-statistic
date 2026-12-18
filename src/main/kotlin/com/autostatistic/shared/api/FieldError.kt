package com.autostatistic.shared.api

import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED

/** Ошибка одного поля запроса — элемент `errors[]` ответа `validation-failed` (ADR-0008). */
@Schema(name = "FieldError", description = "Ошибка поля запроса")
data class FieldError(
    @field:Schema(requiredMode = REQUIRED, description = "Имя поля запроса", example = "email")
    val field: String,
    @field:Schema(requiredMode = REQUIRED, description = "Машинный код ошибки поля", example = "INVALID_FORMAT")
    val code: String,
    @field:Schema(
        requiredMode = REQUIRED,
        description = "Сообщение для пользователя",
        example = "Некорректный формат email",
    )
    val message: String,
)
