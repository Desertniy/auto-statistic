package com.autostatistic.account.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

private const val DEFAULT_CONFIRMATION_TOKEN_TTL_HOURS = 24L
internal val defaultConfirmationTokenTtl: Duration = Duration.ofHours(DEFAULT_CONFIRMATION_TOKEN_TTL_HOURS)

@ConfigurationProperties("app.account")
data class AccountProperties(
    val emailConfirmation: EmailConfirmation = EmailConfirmation(),
) {
    data class EmailConfirmation(
        val tokenTtl: Duration = defaultConfirmationTokenTtl,
        val linkPath: String = "/confirm-email",
    )
}
