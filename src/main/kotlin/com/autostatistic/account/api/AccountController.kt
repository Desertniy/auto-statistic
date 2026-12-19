package com.autostatistic.account.api

import com.autostatistic.account.application.GetCurrentAccount
import com.autostatistic.account.domain.AuthenticatedUser
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED
import io.swagger.v3.oas.annotations.responses.ApiResponse
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

data class CurrentAccountResponse(
    @field:Schema(requiredMode = REQUIRED, example = AccountApiExamples.EMAIL_EXAMPLE)
    val email: String,
    @field:Schema(requiredMode = REQUIRED, example = "Иван")
    val name: String?,
)

@RestController
class AccountController(
    private val accounts: GetCurrentAccount,
) {
    @GetMapping("/api/v1/account/me")
    @Operation(operationId = "getCurrentAccount", tags = ["account"], summary = "Профиль текущего аккаунта")
    @ApiResponse(responseCode = "200", description = "Данные текущего аккаунта")
    fun me(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: AuthenticatedUser,
    ): CurrentAccountResponse {
        val account = accounts.get(principal.userId)
        return CurrentAccountResponse(account.email.value, account.displayName)
    }
}
