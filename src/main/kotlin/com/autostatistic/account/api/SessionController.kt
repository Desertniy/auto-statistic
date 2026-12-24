package com.autostatistic.account.api

import arrow.core.toNonEmptyListOrNull
import com.autostatistic.account.application.ChangePassword
import com.autostatistic.account.application.CheckAuthQuota
import com.autostatistic.account.application.IssuedSession
import com.autostatistic.account.application.Login
import com.autostatistic.account.application.Logout
import com.autostatistic.account.application.LogoutAll
import com.autostatistic.account.application.RefreshSession
import com.autostatistic.account.domain.AuthOperation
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
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON_VALUE
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import java.time.Duration
import java.util.UUID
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
    @field:Schema(requiredMode = REQUIRED, description = "Идентификатор сессии для сопоставления состояния клиента")
    val sessionId: UUID,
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
    private val logoutAll: LogoutAll,
    private val refreshSession: RefreshSession,
    private val changePassword: ChangePassword,
    private val quota: CheckAuthQuota,
) {
    @PostMapping("/api/v1/auth/login", consumes = [APPLICATION_JSON_VALUE])
    @Operation(operationId = "login", tags = ["auth"], summary = "Вход", description = LOGIN_DESCRIPTION)
    @ApiResponse(
        responseCode = "200",
        description = "Начата новая сессия",
        headers = [
            Header(name = HttpHeaders.SET_COOKIE, description = REFRESH_COOKIE_ISSUE, schema = Schema(type = "string")),
            Header(name = HttpHeaders.CACHE_CONTROL, schema = Schema(type = "string", example = NO_STORE)),
        ],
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
    @ApiResponse(responseCode = "415", description = "Требуется application/json", content = [Content()])
    fun login(
        @RequestBody
        @ApiRequestBody(
            required = true,
            content = [Content(examples = [ExampleObject(value = AccountApiExamples.LOGIN_REQUEST)])],
        )
        request: LoginRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> {
        quota.check(AuthOperation.LOGIN, context, request.email)?.let { return it.response() }
        val email = request.email.orEmpty()
        val password = request.password.orEmpty()
        val errors =
            buildList {
                if (email.isBlank()) add(FieldError("email", "REQUIRED", "Укажите email"))
                if (password.isEmpty()) add(FieldError("password", "REQUIRED", "Укажите пароль"))
            }.toNonEmptyListOrNull()
        return if (errors != null) {
            ResponseEntity.of(ApiProblems.validation(errors)).build<ProblemDetail>()
        } else {
            login.login(email, RawPassword(password), context).fold(
                { it.response() },
                ::credentialsResponse,
            )
        }
    }

    @PostMapping("/api/v1/auth/refresh")
    @Operation(
        operationId = "refreshSession",
        tags = ["auth"],
        summary = "Продление учётных данных сессии",
        security = [SecurityRequirement(name = REFRESH_SCHEME)],
    )
    @ApiResponse(
        responseCode = "200",
        description = "Выданы новые учётные данные",
        headers = [
            Header(name = HttpHeaders.SET_COOKIE, description = REFRESH_COOKIE_ISSUE, schema = Schema(type = "string")),
            Header(name = HttpHeaders.CACHE_CONTROL, schema = Schema(type = "string", example = NO_STORE)),
        ],
        content = [Content(mediaType = APPLICATION_JSON_VALUE, schema = Schema(implementation = LoginResponse::class))],
    )
    @ApiResponse(
        responseCode = "401",
        description = "Продление недоступно",
        headers = [Header(name = HttpHeaders.CACHE_CONTROL, schema = Schema(type = "string", example = NO_STORE))],
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = ProblemDetailSchema::class),
                examples = [ExampleObject(name = "unauthenticated", value = REFRESH_UNAUTHENTICATED_EXAMPLE)],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "403",
        description = "Требуется заголовок X-Session-Refresh со значением 1",
        headers = [Header(name = HttpHeaders.CACHE_CONTROL, schema = Schema(type = "string", example = NO_STORE))],
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(implementation = ProblemDetailSchema::class),
                examples = [ExampleObject(name = "invalid-refresh-request", value = INVALID_REFRESH_EXAMPLE)],
            ),
        ],
    )
    fun refresh(
        @Parameter(required = true, schema = Schema(allowableValues = ["1"]))
        @RequestHeader(name = REFRESH_HEADER, required = false)
        confirmation: String?,
        @Parameter(hidden = true) @CookieValue(name = REFRESH_COOKIE, required = false) cookie: String?,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> {
        if (confirmation != "1") {
            val problem =
                ApiProblems.problem(
                    HttpStatus.FORBIDDEN,
                    "invalid-refresh-request",
                    "Продление запрещено",
                    "Укажите заголовок X-Session-Refresh со значением 1.",
                )
            return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .contentType(APPLICATION_PROBLEM_JSON)
                .body(problem)
        }
        val issued = refreshSession.refresh(cookie, context)
        return issued?.let(::credentialsResponse)
            ?: ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .contentType(APPLICATION_PROBLEM_JSON)
                .body(ApiProblems.unauthenticated())
    }

    @PostMapping("/api/v1/auth/logout")
    @Operation(operationId = "logout", tags = ["auth"], summary = "Завершение текущей сессии")
    @ApiResponse(
        responseCode = "204",
        description = "Сессия завершена",
        content = [Content()],
        headers = [
            Header(name = HttpHeaders.SET_COOKIE, description = REFRESH_COOKIE_CLEAR, schema = Schema(type = "string")),
        ],
    )
    fun logout(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: AuthenticatedUser,
        @Parameter(hidden = true) @CookieValue(name = REFRESH_COOKIE, required = false) cookie: String?,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<Void> = logoutResponse(logout.logout(principal, cookie, context))

    @PostMapping("/api/v1/auth/logout-all")
    @Operation(operationId = "logoutAll", tags = ["auth"], summary = "Выход со всех устройств")
    @ApiResponse(
        responseCode = "204",
        description = "Все сессии аккаунта завершены",
        content = [Content()],
        headers = [
            Header(name = HttpHeaders.SET_COOKIE, description = REFRESH_COOKIE_CLEAR, schema = Schema(type = "string")),
        ],
    )
    fun logoutAll(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: AuthenticatedUser,
        @Parameter(hidden = true) @CookieValue(name = REFRESH_COOKIE, required = false) cookie: String?,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> =
        logoutAll.logout(principal, cookie, context).fold(
            { unauthenticatedResponse() },
            ::logoutResponse,
        )

    @PostMapping("/api/v1/auth/change-password", consumes = [APPLICATION_JSON_VALUE])
    @Operation(operationId = "changePassword", tags = ["auth"], summary = "Смена пароля")
    @ApiResponse(responseCode = "204", description = "Пароль изменён, текущая сессия сохранена", content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = CHANGE_PASSWORD_BAD_REQUEST,
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(anyOf = [ValidationProblemDetailSchema::class, ProblemDetailSchema::class]),
                examples = [
                    ExampleObject(name = "validation-failed", value = AccountApiExamples.CHANGE_PASSWORD_VALIDATION),
                    ExampleObject(name = "malformed-json", value = AccountApiExamples.CHANGE_PASSWORD_MALFORMED),
                ],
            ),
        ],
    )
    @ApiResponse(responseCode = "415", description = "Требуется application/json", content = [Content()])
    fun changePassword(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: AuthenticatedUser,
        @RequestBody request: ChangePasswordRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> =
        quota.check(AuthOperation.CHANGE_PASSWORD, context, userId = principal.userId)?.response()
            ?: changePassword
                .change(
                    principal,
                    request.currentPassword?.let(::RawPassword),
                    request.newPassword?.let(::RawPassword),
                    context,
                ).fold(
                    { failure ->
                        failure.fieldErrors()?.let {
                            ResponseEntity
                                .of(
                                    ApiProblems.validation(it),
                                ).build<ProblemDetail>()
                        }
                            ?: unauthenticatedResponse()
                    },
                    { ResponseEntity.noContent().build<Void>() },
                )

    private fun unauthenticatedResponse(): ResponseEntity<ProblemDetail> =
        ResponseEntity
            .status(HttpStatus.UNAUTHORIZED)
            .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
            .contentType(APPLICATION_PROBLEM_JSON)
            .body(ApiProblems.unauthenticated())

    private fun logoutResponse(clearCookie: Boolean): ResponseEntity<Void> {
        val response = ResponseEntity.noContent()
        if (clearCookie) response.header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString())
        return response.build()
    }

    private fun credentialsResponse(issued: IssuedSession): ResponseEntity<LoginResponse> {
        val maxAge = Duration.between(issued.issuedAt, issued.absoluteExpiresAt)
        return ResponseEntity
            .ok()
            .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
            .header(HttpHeaders.SET_COOKIE, refreshCookie(issued.refreshToken.value, maxAge).toString())
            .body(LoginResponse(issued.token.value, issued.id.value))
    }

    private fun refreshCookie(
        value: String,
        maxAge: Duration,
    ): ResponseCookie =
        ResponseCookie
            .from(REFRESH_COOKIE, value)
            .secure(true)
            .httpOnly(true)
            .sameSite("Strict")
            .path("/")
            .maxAge(maxAge)
            .build()

    private fun LoginFailure.response(): ResponseEntity<ProblemDetail> =
        when (this) {
            is LoginFailure.AttemptDenied -> {
                denial.response()
            }

            is LoginFailure.UnknownEmail, is LoginFailure.WrongPassword -> {
                ApiProblems
                    .problem(
                        HttpStatus.UNAUTHORIZED,
                        AccountApiExamples.INVALID_CREDENTIALS,
                        AccountApiExamples.LOGIN_DENIED_TITLE,
                        AccountApiExamples.LOGIN_DENIED_DETAIL,
                    ).let { ResponseEntity.of(it).build() }
            }

            is LoginFailure.EmailNotConfirmed -> {
                ApiProblems
                    .problem(
                        HttpStatus.FORBIDDEN,
                        AccountApiExamples.EMAIL_NOT_CONFIRMED,
                        AccountApiExamples.LOGIN_UNCONFIRMED_TITLE,
                        AccountApiExamples.LOGIN_UNCONFIRMED_DETAIL,
                    ).apply { setProperty("resendConfirmationPath", AccountApiExamples.RESEND_PATH) }
                    .let { ResponseEntity.of(it).build() }
            }
        }

    companion object {
        const val REFRESH_COOKIE = "__Host-autostat-refresh"
        const val REFRESH_SCHEME = "refreshCookie"
        private const val REFRESH_HEADER = "X-Session-Refresh"
        private const val CHANGE_PASSWORD_BAD_REQUEST =
            "Ошибки полей (validation-failed): currentPassword — REQUIRED, CURRENT_PASSWORD_INVALID. " +
                "newPassword — REQUIRED, TOO_SHORT, TOO_LONG, EQUALS_EMAIL, COMMON_PASSWORD, SAME_AS_CURRENT. " +
                "Некорректный JSON или отсутствующее тело — стандартный ProblemDetail без списка полей."
        private const val NO_STORE = "no-store"
        private const val REFRESH_COOKIE_ISSUE = "Новый refresh: Secure; HttpOnly; SameSite=Strict; Path=/"
        private const val REFRESH_COOKIE_CLEAR = "Cookie удаляется, если она принадлежит отзываемой сессии"
        private const val INVALID_REFRESH_EXAMPLE = """{"type":"urn:auto-statistic:problem:invalid-refresh-request",
            "status":403,"title":"Продление запрещено","detail":"Укажите заголовок X-Session-Refresh со значением 1.",
            "code":"invalid-refresh-request","instance":"/api/v1/auth/refresh"}"""
        private const val REFRESH_UNAUTHENTICATED_EXAMPLE = """{"type":"urn:auto-statistic:problem:unauthenticated",
            "status":401,"title":"Требуется вход","detail":"Войдите, чтобы продолжить",
            "code":"unauthenticated","instance":"/api/v1/auth/refresh"}"""
        private const val LOGIN_DESCRIPTION = "Ответ 401 одинаков для неизвестного email и неверного пароля."
    }
}
