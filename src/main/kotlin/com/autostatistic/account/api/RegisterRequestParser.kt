package com.autostatistic.account.api

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import arrow.core.raise.zipOrAccumulate
import com.autostatistic.account.application.RegistrationCommand
import com.autostatistic.account.domain.CommonPasswords
import com.autostatistic.account.domain.DisplayName
import com.autostatistic.account.domain.PasswordPolicy
import com.autostatistic.account.domain.PasswordViolation
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.account.domain.ValidPassword
import com.autostatistic.legal.domain.LegalDocumentVersionId
import com.autostatistic.shared.api.FieldError
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.EmailAddressError
import com.autostatistic.shared.domain.RequestContext
import org.springframework.stereotype.Component

@Component
class RegisterRequestParser(
    private val commonPasswords: CommonPasswords,
) {
    fun parse(
        request: RegisterRequest,
        context: RequestContext,
    ): Either<NonEmptyList<FieldError>, RegistrationCommand> {
        val email = parseEmail(request.email.orEmpty())
        return either {
            zipOrAccumulate(
                { email.bind() },
                { parsePassword(request.password, email.getOrNull()).bind() },
                {
                    DisplayName
                        .parse(
                            request.name,
                        ).mapLeft { FieldError("name", "TOO_LONG", "Имя не длиннее 100 символов") }
                        .bind()
                },
                { ensure(request.personalDataConsent == true) { CONSENT_REQUIRED } },
                { ensure(request.privacyPolicyAccepted == true) { ACCEPTANCE_REQUIRED } },
                { parseVersion("privacyPolicyVersionId", request.privacyPolicyVersionId).bind() },
                { parseVersion("consentVersionId", request.consentVersionId).bind() },
            ) { parsedEmail, password, name, _, _, policy, consent ->
                RegistrationCommand(parsedEmail, password, name, policy, consent, context)
            }
        }
    }

    private fun parseEmail(raw: String): Either<FieldError, EmailAddress> =
        EmailAddress.parse(raw).mapLeft {
            when (it) {
                EmailAddressError.Blank -> FieldError("email", "REQUIRED", "Укажите email")
                EmailAddressError.InvalidFormat -> FieldError("email", "INVALID_FORMAT", "Некорректный формат email")
                EmailAddressError.TooLong -> FieldError("email", "TOO_LONG", "Email не длиннее 254 символов")
            }
        }

    private fun parsePassword(
        raw: String?,
        email: EmailAddress?,
    ): Either<FieldError, ValidPassword> =
        either {
            val value =
                ensureNotNull(raw?.takeIf(String::isNotEmpty)) { FieldError("password", "REQUIRED", "Укажите пароль") }
            PasswordPolicy
                .validate(RawPassword(value), email, commonPasswords)
                .mapLeft { violation ->
                    when (violation) {
                        PasswordViolation.TooShort -> {
                            FieldError("password", "TOO_SHORT", "Пароль не короче 12 символов")
                        }

                        PasswordViolation.TooLong -> {
                            FieldError("password", "TOO_LONG", "Пароль не длиннее 128 символов")
                        }

                        PasswordViolation.EqualsEmail -> {
                            FieldError(
                                "password",
                                "EQUALS_EMAIL",
                                "Пароль не должен совпадать с email",
                            )
                        }

                        PasswordViolation.Common -> {
                            FieldError("password", "COMMON_PASSWORD", COMMON_PASSWORD_MESSAGE)
                        }
                    }
                }.bind()
        }

    private fun parseVersion(
        field: String,
        raw: String?,
    ): Either<FieldError, LegalDocumentVersionId> =
        either {
            val value =
                ensureNotNull(
                    raw?.takeUnless(String::isBlank),
                ) { FieldError(field, "REQUIRED", "Укажите версию документа") }
            LegalDocumentVersionId.parse(value).mapLeft { outdatedVersion(field) }.bind()
        }

    private companion object {
        const val COMMON_PASSWORD_MESSAGE =
            "Этот пароль слишком распространён или встречался в утечках, выберите другой"
        val CONSENT_REQUIRED =
            FieldError(
                "personalDataConsent",
                "CONSENT_REQUIRED",
                "Без согласия на обработку персональных данных регистрация невозможна",
            )
        val ACCEPTANCE_REQUIRED =
            FieldError("privacyPolicyAccepted", "ACCEPTANCE_REQUIRED", "Примите политику конфиденциальности")
    }
}

internal fun outdatedVersion(field: String): FieldError =
    FieldError(field, "NOT_CURRENT_VERSION", "Примите актуальную версию документа")
