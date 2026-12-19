package com.autostatistic.account.domain

sealed interface ConfirmationError {
    data object Invalid : ConfirmationError

    data class AlreadyUsedOrRevoked(
        val userId: UserId,
    ) : ConfirmationError

    data class Expired(
        val userId: UserId,
    ) : ConfirmationError
}

sealed interface ResendOutcome {
    data class Sent(
        val userId: UserId,
    ) : ResendOutcome

    data object UnknownEmail : ResendOutcome

    data class AlreadyConfirmed(
        val userId: UserId,
    ) : ResendOutcome
}
