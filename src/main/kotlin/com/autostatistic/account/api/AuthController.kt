package com.autostatistic.account.api

import com.autostatistic.account.application.CheckAuthQuota
import com.autostatistic.account.application.OutdatedField
import com.autostatistic.account.application.RegisterUser
import com.autostatistic.account.application.RegistrationError
import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.shared.api.ApiProblems
import com.autostatistic.shared.api.ProblemDetailSchema
import com.autostatistic.shared.api.ValidationProblemDetailSchema
import com.autostatistic.shared.domain.RequestContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.MediaType.APPLICATION_JSON_VALUE
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import io.swagger.v3.oas.annotations.parameters.RequestBody as ApiRequestBody

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "auth", description = "Регистрация, подтверждение email, вход и выход")
class AuthController(
    private val parser: RegisterRequestParser,
    private val registration: RegisterUser,
    private val quota: CheckAuthQuota,
) {
    @PostMapping("/register", consumes = [APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "register",
        summary = "Регистрация с согласием на обработку ПДн",
        description = "Ответ 202 одинаков для нового и уже зарегистрированного email",
    )
    @ApiResponse(
        responseCode = "202",
        description = "Запрос принят",
        content = [
            Content(
                mediaType = APPLICATION_JSON_VALUE,
                schema = Schema(implementation = MessageResponse::class),
                examples = [ExampleObject(value = """{"message":"$ACCEPTED_MESSAGE"}""")],
            ),
        ],
    )
    @ApiResponse(
        responseCode = "400",
        description = BAD_REQUEST_DESCRIPTION,
        content = [
            Content(
                mediaType = APPLICATION_PROBLEM_JSON_VALUE,
                schema = Schema(anyOf = [ValidationProblemDetailSchema::class, ProblemDetailSchema::class]),
                examples = [
                    ExampleObject(name = "validation-failed", value = VALIDATION_EXAMPLE),
                    ExampleObject(name = "outdated-version", value = OUTDATED_EXAMPLE),
                    ExampleObject(name = "malformed-json", value = MALFORMED_EXAMPLE),
                ],
            ),
        ],
    )
    fun register(
        @RequestBody
        @ApiRequestBody(
            required = true,
            content = [
                Content(
                    mediaType = APPLICATION_JSON_VALUE,
                    schema = Schema(implementation = RegisterRequest::class),
                    examples = [ExampleObject(value = REQUEST_EXAMPLE)],
                ),
            ],
        )
        request: RegisterRequest,
        @Parameter(hidden = true) context: RequestContext,
    ): ResponseEntity<*> =
        quota.check(AuthOperation.REGISTER, context, request.email)?.response()
            ?: parser.parse(request, context).fold(
                { ApiProblems.validation(it).asResponse() },
                { command ->
                    registration.register(command).fold(
                        { error ->
                            when (error) {
                                is RegistrationError.OutdatedVersions -> {
                                    ApiProblems
                                        .validation(
                                            error.fields.map { it.toError() },
                                        ).asResponse()
                                }
                            }
                        },
                        { ResponseEntity.accepted().body(MessageResponse(ACCEPTED_MESSAGE)) },
                    )
                },
            )

    private fun ProblemDetail.asResponse(): ResponseEntity<ProblemDetail> = ResponseEntity.of(this).build()

    private fun OutdatedField.toError() =
        outdatedVersion(
            when (this) {
                OutdatedField.PRIVACY_POLICY_VERSION -> "privacyPolicyVersionId"
                OutdatedField.CONSENT_VERSION -> "consentVersionId"
            },
        )

    private companion object {
        const val BAD_REQUEST_DESCRIPTION = """
Ошибка полей (`validation-failed`) или некорректный JSON.
Допустимые пары `field` и `code` в `errors` для регистрации:

| Поле | Коды |
| --- | --- |
| `email` | `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG` |
| `password` | `REQUIRED`, `TOO_SHORT`, `TOO_LONG`, `EQUALS_EMAIL`, `COMMON_PASSWORD` |
| `name` | `TOO_LONG` |
| `personalDataConsent` | `CONSENT_REQUIRED` |
| `privacyPolicyAccepted` | `ACCEPTANCE_REQUIRED` |
| `privacyPolicyVersionId` | `REQUIRED`, `NOT_CURRENT_VERSION` |
| `consentVersionId` | `REQUIRED`, `NOT_CURRENT_VERSION` |
"""
        const val ACCEPTED_MESSAGE =
            "Мы отправили письмо на указанный адрес. Перейдите по ссылке из письма, чтобы подтвердить email."
        const val REQUEST_EXAMPLE = """
            {"email":"user@example.com","password":"a unique passphrase","name":"Иван","personalDataConsent":true,
            "privacyPolicyAccepted":true,"privacyPolicyVersionId":"privacy-policy-stub-1",
            "consentVersionId":"personal-data-consent-stub-1"}
        """
        const val VALIDATION_EXAMPLE = """
            {"type":"urn:auto-statistic:problem:validation-failed","title":"Некорректные данные","status":400,
            "detail":"Проверьте поля запроса","instance":"/api/v1/auth/register","code":"validation-failed",
            "errors":[{"field":"email","code":"INVALID_FORMAT","message":"Некорректный формат email"},
            {"field":"password","code":"TOO_SHORT","message":"Пароль не короче 12 символов"}]}
        """
        const val OUTDATED_EXAMPLE = """
            {"type":"urn:auto-statistic:problem:validation-failed","title":"Некорректные данные","status":400,
            "detail":"Проверьте поля запроса","instance":"/api/v1/auth/register","code":"validation-failed",
            "errors":[{"field":"privacyPolicyVersionId","code":"NOT_CURRENT_VERSION",
            "message":"Примите актуальную версию документа"}]}
        """
        const val MALFORMED_EXAMPLE = """
            {"type":"about:blank","title":"Bad Request","status":400,
            "detail":"Failed to read request","instance":"/api/v1/auth/register"}
        """
    }
}
