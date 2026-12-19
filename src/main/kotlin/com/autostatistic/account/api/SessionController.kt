package com.autostatistic.account.api

import arrow.core.toNonEmptyListOrNull
import com.autostatistic.account.application.Login
import com.autostatistic.account.application.Logout
import com.autostatistic.account.domain.AuthenticatedUser
import com.autostatistic.account.domain.LoginFailure
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.shared.api.ApiProblems
import com.autostatistic.shared.api.FieldError
import com.autostatistic.shared.api.ProblemDetailSchema
import com.autostatistic.shared.api.ValidationProblemDetailSchema
import com.autostatistic.shared.domain.RequestContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED
import io.swagger.v3.oas.annotations.responses.ApiResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON_VALUE
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import io.swagger.v3.oas.annotations.parameters.RequestBody as ApiRequestBody

class LoginRequest(
    @field:Schema(requiredMode = REQUIRED, example = AccountApiExamples.EMAIL_EXAMPLE)
    val email: String? = null,
    @field:Schema(requiredMode = REQUIRED, example = "пример парольной фразы")
    val password: String? = null,
)

class LoginResponse(
    @field:Schema(requiredMode = REQUIRED, example = AccountApiExamples.TOKEN_EXAMPLE)
    val accessToken: String,
) {
    @field:Schema(requiredMode = REQUIRED, example = "Bearer", allowableValues = ["Bearer"])
    val tokenType: String = "Bearer"
}

@Schema(name = "EmailNotConfirmedProblemDetail", allOf = [ProblemDetailSchema::class])
class EmailNotConfirmedProblemDetailSchema(
    @field:Schema(requiredMode = REQUIRED, example = AccountApiExamples.RESEND_PATH)
    val resendConfirmationPath: String,
)

@RestController
class SessionController(
    private val login: Login,
    private val logout: Logout,
) {
    @PostMapping("/api/v1/auth/login", consumes = [APPLICATION_JSON_VALUE])
    @Operation(operationId = "login", tags = ["auth"], summary = "Вход", description = LOGIN_DESCRIPTION)
    @ApiResponse(
        responseCode = "200",
        description = "Начата новая сессия",
        content = [Content(mediaType = APPLICATION_JSON_VALUE, schema = Schema(implementation = LoginResponse::class))],
    )
    @ApiResponse(
        responseCode = "400",
        description = "Отсутствует email или пароль (REQUIRED) либо некорректный JSON",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(anyOf = [ValidationProblemDetailSchema::class, ProblemDetailSchema::class]),
                examples = [
                    ExampleObject(name = "validation-failed", value = AccountApiExamples.LOGIN_VALIDATION_EXAMPLE),
                    ExampleObject(name = "malformed-json", value = AccountApiExamples.LOGIN_MALFORMED_EXAMPLE),
                ],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "401",
        description = LOGIN_DESCRIPTION,
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = ProblemDetailSchema::class),
                examples = [
                    ExampleObject(
                        name = AccountApiExamples.INVALID_CREDENTIALS,
                        value = AccountApiExamples.LOGIN_DENIED,
                    ),
                ],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "403",
        description = "Email не подтверждён",
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = EmailNotConfirmedProblemDetailSchema::class),
                examples = [
                    ExampleObject(
                        name = AccountApiExamples.EMAIL_NOT_CONFIRMED,
                        value = AccountApiExamples.LOGIN_UNCONFIRMED,
                    ),
                ],
            ),
        ],
    )
    fun login(
        @RequestBody
        @ApiRequestBody(
            required = true,
            content = [Content(examples = [ExampleObject(value = AccountApiExamples.LOGIN_REQUEST)])],
        )
        request: LoginRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> {
        val email = request.email.orEmpty()
        val password = request.password.orEmpty()
        val errors =
            buildList {
                if (email.isBlank()) add(FieldError("email", "REQUIRED", "Укажите email"))
                if (password.isEmpty()) add(FieldError("password", "REQUIRED", "Укажите пароль"))
            }.toNonEmptyListOrNull()
        if (errors != null) return ResponseEntity.of(ApiProblems.validation(errors)).build<ProblemDetail>()

        return login.login(email, RawPassword(password), context).fold(
            { ResponseEntity.of(it.problem()).build<ProblemDetail>() },
            { ResponseEntity.ok(LoginResponse(it.token.value)) },
        )
    }

    @PostMapping("/api/v1/auth/logout")
    @Operation(operationId = "logout", tags = ["auth"], summary = "Завершение текущей сессии")
    @ApiResponse(responseCode = "204", description = "Сессия завершена", content = [Content()])
    fun logout(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: AuthenticatedUser,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<Void> {
        logout.logout(principal, context)
        return ResponseEntity.noContent().build()
    }

    private fun LoginFailure.problem(): ProblemDetail =
        when (this) {
            is LoginFailure.UnknownEmail, is LoginFailure.WrongPassword -> {
                ApiProblems.problem(
                    HttpStatus.UNAUTHORIZED,
                    AccountApiExamples.INVALID_CREDENTIALS,
                    AccountApiExamples.LOGIN_DENIED_TITLE,
                    AccountApiExamples.LOGIN_DENIED_DETAIL,
                )
            }

            is LoginFailure.EmailNotConfirmed -> {
                ApiProblems
                    .problem(
                        HttpStatus.FORBIDDEN,
                        AccountApiExamples.EMAIL_NOT_CONFIRMED,
                        AccountApiExamples.LOGIN_UNCONFIRMED_TITLE,
                        AccountApiExamples.LOGIN_UNCONFIRMED_DETAIL,
                    ).apply { setProperty("resendConfirmationPath", AccountApiExamples.RESEND_PATH) }
            }
        }

    private companion object {
        const val LOGIN_DESCRIPTION = "Ответ 401 одинаков для неизвестного email и неверного пароля."
    }
}
