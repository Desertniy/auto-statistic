package com.autostatistic.shared.api

import arrow.core.NonEmptyList
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import java.net.URI

/**
 * Единственное место, где создаётся ProblemDetail проекта (ADR-0008): `type = urn:auto-statistic:problem:<code>`,
 * `title`, `status`, `detail` (рус.) и расширение `code`. `instance` (путь запроса) проставляет Spring MVC, когда
 * ProblemDetail возвращается из контроллера.
 */
object ApiProblems {
    private const val TYPE_PREFIX = "urn:auto-statistic:problem:"

    fun unauthenticated(): ProblemDetail =
        problem(HttpStatus.UNAUTHORIZED, "unauthenticated", "Требуется вход", "Войдите, чтобы продолжить")

    fun validation(errors: NonEmptyList<FieldError>): ProblemDetail =
        problem(HttpStatus.BAD_REQUEST, "validation-failed", "Некорректные данные", "Проверьте поля запроса").apply {
            setProperty("errors", errors.toList())
        }

    fun problem(
        status: HttpStatus,
        code: String,
        title: String,
        detail: String,
    ): ProblemDetail =
        ProblemDetail.forStatusAndDetail(status, detail).apply {
            type = URI.create(TYPE_PREFIX + code)
            this.title = title
            setProperty("code", code)
        }
}
