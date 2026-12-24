package com.autostatistic.account.api

import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import com.autostatistic.account.application.ChangePasswordFailure
import com.autostatistic.shared.api.FieldError
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.AccessMode.WRITE_ONLY
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED

class ChangePasswordRequest(
    @field:Schema(requiredMode = REQUIRED, accessMode = WRITE_ONLY, format = "password")
    val currentPassword: String? = null,
    @field:Schema(requiredMode = REQUIRED, accessMode = WRITE_ONLY, format = "password")
    val newPassword: String? = null,
) {
    override fun toString(): String = "ChangePasswordRequest(***)"
}

internal fun ChangePasswordFailure.fieldErrors(): NonEmptyList<FieldError>? =
    when (this) {
        ChangePasswordFailure.Unauthenticated -> {
            null
        }

        ChangePasswordFailure.PasswordsRequired -> {
            nonEmptyListOf(currentRequired, newRequired)
        }

        ChangePasswordFailure.CurrentPasswordRequired -> {
            nonEmptyListOf(currentRequired)
        }

        ChangePasswordFailure.NewPasswordRequired -> {
            nonEmptyListOf(newRequired)
        }

        ChangePasswordFailure.CurrentPasswordInvalid -> {
            nonEmptyListOf(FieldError("currentPassword", "CURRENT_PASSWORD_INVALID", "Текущий пароль неверен"))
        }

        ChangePasswordFailure.SameAsCurrent -> {
            nonEmptyListOf(FieldError("newPassword", "SAME_AS_CURRENT", "Новый пароль должен отличаться от текущего"))
        }

        is ChangePasswordFailure.NewPasswordRejected -> {
            nonEmptyListOf(violation.fieldError("newPassword"))
        }
    }

private val currentRequired = FieldError("currentPassword", "REQUIRED", "Укажите текущий пароль")
private val newRequired = FieldError("newPassword", "REQUIRED", "Укажите новый пароль")
