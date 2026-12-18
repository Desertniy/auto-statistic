package com.autostatistic.account.api

import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED

@Schema(name = "RegisterRequest")
data class RegisterRequest(
    @field:Schema(requiredMode = REQUIRED, maxLength = 254, format = "email", example = "user@example.com")
    val email: String? = null,
    @field:Schema(
        requiredMode = REQUIRED,
        minLength = 12,
        maxLength = 128,
        format = "password",
        description = "От 12 до 128 символов. Пароль не равен email и отсутствует в списке распространённых паролей.",
    )
    val password: String? = null,
    @field:Schema(requiredMode = NOT_REQUIRED, maxLength = 100, example = "Иван")
    val name: String? = null,
    @field:Schema(requiredMode = REQUIRED, example = "true")
    val personalDataConsent: Boolean? = null,
    @field:Schema(requiredMode = REQUIRED, example = "true")
    val privacyPolicyAccepted: Boolean? = null,
    @field:Schema(requiredMode = REQUIRED, example = "privacy-policy-stub-1")
    val privacyPolicyVersionId: String? = null,
    @field:Schema(requiredMode = REQUIRED, example = "personal-data-consent-stub-1")
    val consentVersionId: String? = null,
) {
    override fun toString(): String = "RegisterRequest(***)"
}

@Schema(name = "MessageResponse")
data class MessageResponse(
    @field:Schema(requiredMode = REQUIRED)
    val message: String,
)
