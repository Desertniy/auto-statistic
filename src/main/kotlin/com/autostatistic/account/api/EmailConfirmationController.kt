package com.autostatistic.account.api

import arrow.core.nonEmptyListOf
import com.autostatistic.account.api.AccountApiExamples.BAD_EMAIL_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.BAD_EMAIL_FORMAT
import com.autostatistic.account.api.AccountApiExamples.CONFIRMED
import com.autostatistic.account.api.AccountApiExamples.CONFIRM_MALFORMED_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.CONFIRM_PATH
import com.autostatistic.account.api.AccountApiExamples.EMAIL_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.EXPIRED_DETAIL
import com.autostatistic.account.api.AccountApiExamples.EXPIRED_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.EXPIRED_TITLE
import com.autostatistic.account.api.AccountApiExamples.INVALID_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.INVALID_TITLE
import com.autostatistic.account.api.AccountApiExamples.LINK_EXPIRED
import com.autostatistic.account.api.AccountApiExamples.LINK_INVALID
import com.autostatistic.account.api.AccountApiExamples.LINK_USED
import com.autostatistic.account.api.AccountApiExamples.MISSING_TOKEN_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.RESEND_ACCEPTED
import com.autostatistic.account.api.AccountApiExamples.RESEND_MALFORMED_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.RESEND_PATH
import com.autostatistic.account.api.AccountApiExamples.TOKEN_EXAMPLE
import com.autostatistic.account.api.AccountApiExamples.TOKEN_REQUIRED
import com.autostatistic.account.api.AccountApiExamples.USED_DETAIL
import com.autostatistic.account.api.AccountApiExamples.USED_EXAMPLE
import com.autostatistic.account.application.CheckAuthQuota
import com.autostatistic.account.application.ConfirmEmail
import com.autostatistic.account.application.ResendConfirmation
import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.account.domain.ConfirmationError
import com.autostatistic.shared.api.ApiProblems
import com.autostatistic.shared.api.FieldError
import com.autostatistic.shared.api.ProblemDetailSchema
import com.autostatistic.shared.api.ValidationProblemDetailSchema
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.EmailAddressError
import com.autostatistic.shared.domain.RequestContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON_VALUE
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import io.swagger.v3.oas.annotations.parameters.RequestBody as ApiRequestBody

class ConfirmEmailRequest(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = TOKEN_EXAMPLE)
    val token: String? = null,
)

data class ResendConfirmationRequest(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = EMAIL_EXAMPLE)
    val email: String? = null,
)

@RestController
class EmailConfirmationController(
    private val confirmation: ConfirmEmail,
    private val resendConfirmation: ResendConfirmation,
    private val quota: CheckAuthQuota,
) {
    @PostMapping(CONFIRM_PATH, consumes = [APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "confirmEmail",
        tags = ["auth"],
        summary = "Подтверждение email по токену из ссылки",
        description = "Веб-интерфейс берёт token из параметра ссылки в письме и передаёт его в теле запроса.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "Email подтверждён",
        content = [
            Content(
                mediaType = APPLICATION_JSON_VALUE,
                schema = Schema(implementation = MessageResponse::class),
                examples = [ExampleObject(value = """{"message":"$CONFIRMED"}""")],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "400",
        description =
            "Ошибка поля token (REQUIRED), недействительная, использованная или истёкшая ссылка, некорректный JSON",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(anyOf = [ValidationProblemDetailSchema::class, ProblemDetailSchema::class]),
                examples = [
                    ExampleObject(name = "validation-failed", value = MISSING_TOKEN_EXAMPLE),
                    ExampleObject(name = LINK_INVALID, value = INVALID_EXAMPLE),
                    ExampleObject(name = LINK_USED, value = USED_EXAMPLE),
                    ExampleObject(name = LINK_EXPIRED, value = EXPIRED_EXAMPLE),
                    ExampleObject(name = "malformed-json", value = CONFIRM_MALFORMED_EXAMPLE),
                ],
            ),
        ],
    )
    fun confirm(
        @RequestBody
        @ApiRequestBody(
            required = true,
            content = [Content(examples = [ExampleObject(value = """{"token":"$TOKEN_EXAMPLE"}""")])],
        )
        request: ConfirmEmailRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> {
        val token =
            request.token?.takeUnless(String::isBlank)
                ?: return validation(FieldError("token", "REQUIRED", TOKEN_REQUIRED))
        return confirmation.confirm(token, context).fold(
            { error -> ResponseEntity.of(error.toProblem()).build() },
            { ResponseEntity.ok(MessageResponse(CONFIRMED)) },
        )
    }

    @PostMapping(RESEND_PATH, consumes = [APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "resendEmailConfirmation",
        tags = ["auth"],
        summary = "Повторная отправка письма подтверждения",
        description = "Ответ одинаков для любого корректного email.",
    )
    @ApiResponse(
        responseCode = "202",
        description = "Запрос принят. Ответ одинаков для любого корректного email.",
        content = [
            Content(
                mediaType = APPLICATION_JSON_VALUE,
                schema = Schema(implementation = MessageResponse::class),
                examples = [ExampleObject(value = """{"message":"$RESEND_ACCEPTED"}""")],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "400",
        description = "Ошибка поля email (REQUIRED, INVALID_FORMAT, TOO_LONG) или некорректный JSON",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(anyOf = [ValidationProblemDetailSchema::class, ProblemDetailSchema::class]),
                examples = [
                    ExampleObject(name = "validation-failed", value = BAD_EMAIL_EXAMPLE),
                    ExampleObject(name = "malformed-json", value = RESEND_MALFORMED_EXAMPLE),
                ],
            ),
        ],
    )
    fun resend(
        @RequestBody
        @ApiRequestBody(
            required = true,
            content = [Content(examples = [ExampleObject(value = """{"email":"$EMAIL_EXAMPLE"}""")])],
        )
        request: ResendConfirmationRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> =
        quota.check(AuthOperation.RESEND_CONFIRMATION, context, request.email)?.response()
            ?: EmailAddress.parse(request.email.orEmpty()).fold(
                { validation(it.toFieldError()) },
                {
                    resendConfirmation.resend(it, request.email.orEmpty(), context)
                    ResponseEntity.accepted().body(MessageResponse(RESEND_ACCEPTED))
                },
            )

    private fun validation(error: FieldError): ResponseEntity<ProblemDetail> =
        ResponseEntity.of(ApiProblems.validation(nonEmptyListOf(error))).build()

    private fun ConfirmationError.toProblem(): ProblemDetail =
        when (this) {
            ConfirmationError.Invalid -> {
                ApiProblems.problem(HttpStatus.BAD_REQUEST, LINK_INVALID, INVALID_TITLE, INVALID_TITLE)
            }

            is ConfirmationError.AlreadyUsedOrRevoked -> {
                ApiProblems.problem(HttpStatus.BAD_REQUEST, LINK_USED, INVALID_TITLE, USED_DETAIL)
            }

            is ConfirmationError.Expired -> {
                ApiProblems.problem(HttpStatus.BAD_REQUEST, LINK_EXPIRED, EXPIRED_TITLE, EXPIRED_DETAIL)
            }
        }
}

internal fun EmailAddressError.toFieldError(): FieldError =
    when (this) {
        EmailAddressError.Blank -> FieldError("email", "REQUIRED", "Укажите email")
        EmailAddressError.InvalidFormat -> FieldError("email", "INVALID_FORMAT", BAD_EMAIL_FORMAT)
        EmailAddressError.TooLong -> FieldError("email", "TOO_LONG", "Email не длиннее 254 символов")
    }
