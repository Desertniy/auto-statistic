package com.autostatistic.account.api

import arrow.core.nonEmptyListOf
import com.autostatistic.account.api.PasswordRecoveryApiExamples.ACCEPTED
import com.autostatistic.account.api.PasswordRecoveryApiExamples.EXPIRED
import com.autostatistic.account.api.PasswordRecoveryApiExamples.INVALID
import com.autostatistic.account.api.PasswordRecoveryApiExamples.MALFORMED
import com.autostatistic.account.api.PasswordRecoveryApiExamples.MEDIA_TYPE
import com.autostatistic.account.api.PasswordRecoveryApiExamples.PASSWORD_VALIDATION
import com.autostatistic.account.api.PasswordRecoveryApiExamples.UNAVAILABLE
import com.autostatistic.account.application.CheckAuthQuota
import com.autostatistic.account.application.RequestPasswordReset
import com.autostatistic.account.application.ResetPassword
import com.autostatistic.account.application.ResetPasswordFailure
import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.shared.api.ApiProblems
import com.autostatistic.shared.api.FieldError
import com.autostatistic.shared.api.ProblemDetailSchema
import com.autostatistic.shared.api.ValidationProblemDetailSchema
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.AccessMode.WRITE_ONLY
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED
import io.swagger.v3.oas.annotations.responses.ApiResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON_VALUE
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

class ForgotPasswordRequest(
    @field:Schema(requiredMode = REQUIRED, example = AccountApiExamples.EMAIL_EXAMPLE)
    val email: String? = null,
) {
    override fun toString(): String = "ForgotPasswordRequest(***)"
}

class ResetPasswordRequest(
    @field:Schema(requiredMode = REQUIRED, accessMode = WRITE_ONLY, example = AccountApiExamples.TOKEN_EXAMPLE)
    val token: String? = null,
    @field:Schema(requiredMode = REQUIRED, accessMode = WRITE_ONLY, format = "password")
    val newPassword: String? = null,
) {
    override fun toString(): String = "ResetPasswordRequest(***)"
}

@RestController
class PasswordRecoveryController(
    private val requestPasswordReset: RequestPasswordReset,
    private val resetPassword: ResetPassword,
    private val quota: CheckAuthQuota,
) {
    @PostMapping("/api/v1/auth/forgot-password", consumes = [APPLICATION_JSON_VALUE])
    @Operation(operationId = "forgotPassword", tags = ["auth"], summary = "Запросить ссылку восстановления пароля")
    @ApiResponse(
        responseCode = "200",
        description = "Запрос принят. Ответ одинаков для любого корректного email.",
        content = [
            Content(
                mediaType = APPLICATION_JSON_VALUE,
                schema = Schema(implementation = MessageResponse::class),
                examples = [ExampleObject(value = """{"message":"$ACCEPTED"}""")],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "400",
        description = "Ошибка email (REQUIRED, INVALID_FORMAT, TOO_LONG) или некорректный JSON",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(anyOf = [ValidationProblemDetailSchema::class, ProblemDetailSchema::class]),
                examples = [
                    ExampleObject(name = "validation-failed", value = AccountApiExamples.BAD_EMAIL_EXAMPLE),
                    ExampleObject(name = "malformed-json", value = MALFORMED),
                ],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "415",
        description = "Неподдерживаемый тип содержимого",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = ProblemDetailSchema::class),
                examples = [ExampleObject(name = "unsupported-media-type", value = MEDIA_TYPE)],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "503",
        description = "Запрос временно невозможно принять",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = ProblemDetailSchema::class),
                examples = [ExampleObject(name = "password-recovery-unavailable", value = UNAVAILABLE)],
            ),
        ],
    )
    fun forgot(
        @RequestBody request: ForgotPasswordRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> =
        quota.check(AuthOperation.FORGOT_PASSWORD, context, request.email)?.response()
            ?: EmailAddress.parse(request.email.orEmpty()).fold(
                { ResponseEntity.of(validation(it.toFieldError())).build<ProblemDetail>() },
                { email ->
                    requestPasswordReset.request(email, context).fold(
                        { ResponseEntity.of(unavailable()).build<ProblemDetail>() },
                        { ResponseEntity.ok(MessageResponse(ACCEPTED)) },
                    )
                },
            )

    @PostMapping("/api/v1/auth/reset-password", consumes = [APPLICATION_JSON_VALUE])
    @Operation(operationId = "resetPassword", tags = ["auth"], summary = "Установить новый пароль по ссылке")
    @ApiResponse(responseCode = "204", description = "Пароль изменён, прежние сессии отозваны", content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description =
            "Недействительная или истёкшая ссылка, некорректный JSON или ошибка поля newPassword " +
                "(REQUIRED, TOO_SHORT, TOO_LONG, EQUALS_EMAIL, COMMON_PASSWORD, SAME_AS_CURRENT)",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(anyOf = [ValidationProblemDetailSchema::class, ProblemDetailSchema::class]),
                examples = [
                    ExampleObject(name = "link-invalid", value = INVALID),
                    ExampleObject(name = "link-expired", value = EXPIRED),
                    ExampleObject(name = "validation-failed", value = PASSWORD_VALIDATION),
                    ExampleObject(name = "malformed-json", value = MALFORMED),
                ],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "415",
        description = "Неподдерживаемый тип содержимого",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = ProblemDetailSchema::class),
                examples = [ExampleObject(name = "unsupported-media-type", value = MEDIA_TYPE)],
            ),
        ],
    )
    fun reset(
        @RequestBody request: ResetPasswordRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> =
        resetPassword
            .reset(
                request.token?.let(SecretToken::parse),
                request.newPassword?.let(::RawPassword),
                context,
            ).fold(
                { ResponseEntity.of(it.toProblem()).build<ProblemDetail>() },
                { ResponseEntity.noContent().build<Unit>() },
            )

    private fun ResetPasswordFailure.toProblem(): ProblemDetail =
        when (this) {
            ResetPasswordFailure.InvalidLink -> {
                linkProblem("link-invalid", PasswordRecoveryApiExamples.INVALID_TEXT)
            }

            ResetPasswordFailure.ExpiredLink -> {
                linkProblem("link-expired", PasswordRecoveryApiExamples.EXPIRED_TEXT)
            }

            ResetPasswordFailure.PasswordRequired -> {
                validation(FieldError("newPassword", "REQUIRED", "Укажите новый пароль"))
            }

            is ResetPasswordFailure.PasswordRejected -> {
                validation(violation.fieldError("newPassword"))
            }

            ResetPasswordFailure.SameAsCurrent -> {
                validation(FieldError("newPassword", "SAME_AS_CURRENT", "Новый пароль должен отличаться от текущего"))
            }
        }

    private fun validation(error: FieldError): ProblemDetail = ApiProblems.validation(nonEmptyListOf(error))

    private fun linkProblem(
        code: String,
        message: String,
    ): ProblemDetail = ApiProblems.problem(HttpStatus.BAD_REQUEST, code, message, message)

    private fun unavailable(): ProblemDetail =
        ApiProblems.problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            "password-recovery-unavailable",
            PasswordRecoveryApiExamples.UNAVAILABLE_TITLE,
            PasswordRecoveryApiExamples.UNAVAILABLE_DETAIL,
        )
}
