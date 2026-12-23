package com.autostatistic.account.api

import com.autostatistic.account.domain.AuthAttemptDenial
import com.autostatistic.shared.api.ApiProblems
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.examples.Example
import io.swagger.v3.oas.models.headers.Header
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.IntegerSchema
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.media.StringSchema
import io.swagger.v3.oas.models.responses.ApiResponse
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import java.math.BigDecimal

internal fun AuthAttemptDenial.response(): ResponseEntity<ProblemDetail> =
    when (this) {
        is AuthAttemptDenial.Limited -> {
            ResponseEntity
                .status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, retryAfterSeconds().toString())
                .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .contentType(APPLICATION_PROBLEM_JSON)
                .body(ApiProblems.problem(HttpStatus.TOO_MANY_REQUESTS, LIMITED, LIMITED_TITLE, LIMITED_DETAIL))
        }

        AuthAttemptDenial.Unavailable -> {
            ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(APPLICATION_PROBLEM_JSON)
                .body(
                    ApiProblems.problem(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE, UNAVAILABLE_TITLE, LIMITED_DETAIL),
                )
        }
    }

@Component
class AuthAttemptResponses : OpenApiCustomizer {
    override fun customise(openApi: OpenAPI) {
        for (operation in operationPaths) {
            val path = "/api/v1/auth/$operation"
            val responses =
                openApi.paths
                    ?.get(path)
                    ?.post
                    ?.responses ?: continue
            responses.addApiResponse("429", limited(path))
            val unavailable =
                responses.computeIfAbsent("503") {
                    ApiResponse().description(UNAVAILABLE_TITLE).content(problemContent())
                }
            checkNotNull(unavailable.content[APPLICATION_PROBLEM_JSON_VALUE]).addExamples(
                UNAVAILABLE,
                problemExample(path, HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE, UNAVAILABLE_TITLE),
            )
        }
    }

    private fun limited(path: String): ApiResponse =
        ApiResponse()
            .description(LIMITED_TITLE)
            .content(
                problemContent().apply {
                    checkNotNull(this[APPLICATION_PROBLEM_JSON_VALUE]).addExamples(
                        LIMITED,
                        problemExample(path, HttpStatus.TOO_MANY_REQUESTS, LIMITED, LIMITED_TITLE),
                    )
                },
            ).addHeaderObject(
                HttpHeaders.RETRY_AFTER,
                Header()
                    .required(true)
                    .description("Число секунд до следующей попытки")
                    .schema(IntegerSchema().minimum(BigDecimal.ONE)),
            ).addHeaderObject(
                HttpHeaders.CACHE_CONTROL,
                Header().required(true).schema(StringSchema().example(NO_STORE)),
            )

    private fun problemContent(): Content =
        Content().addMediaType(
            APPLICATION_PROBLEM_JSON_VALUE,
            MediaType().schema(Schema<Any>().`$ref`("#/components/schemas/ProblemDetail")),
        )

    private fun problemExample(
        path: String,
        status: HttpStatus,
        code: String,
        title: String,
    ): Example =
        Example().value(
            mapOf(
                "type" to "urn:auto-statistic:problem:$code",
                "status" to status.value(),
                "code" to code,
                "title" to title,
                "detail" to LIMITED_DETAIL,
                "instance" to path,
            ),
        )

    private val operationPaths =
        listOf("login", "register", "email-confirmation/resend", "forgot-password", "change-password")
}

private const val LIMITED = "too-many-attempts"
private const val LIMITED_TITLE = "Слишком много попыток"
private const val LIMITED_DETAIL = "Повторите позже."
private const val UNAVAILABLE = "auth-attempt-check-unavailable"
private const val UNAVAILABLE_TITLE = "Запрос временно недоступен"
private const val NO_STORE = "no-store"
