package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import com.autostatistic.account.domain.ConfirmationError
import com.autostatistic.account.domain.UserId
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class ConfirmEmail(
    private val transactions: TransactionRunner,
    private val users: UserRepository,
    private val tokens: EmailVerificationTokenRepository,
    private val clock: Clock,
    private val audit: SecurityAuditLog,
) {
    fun confirm(
        rawToken: String,
        request: RequestContext,
    ): Either<ConfirmationError, UserId> =
        confirmToken(rawToken).also { result ->
            val at = clock.instant()
            result.fold(
                { error ->
                    when (error) {
                        ConfirmationError.Invalid -> {
                            audit.confirmationInvalidToken(request, at)
                        }

                        is ConfirmationError.AlreadyUsedOrRevoked -> {
                            audit.confirmationTokenAlreadyUsed(error.userId.value, request, at)
                        }

                        is ConfirmationError.Expired -> {
                            audit.confirmationTokenExpired(error.userId.value, request, at)
                        }
                    }
                },
                { audit.emailConfirmed(it.value, request, at) },
            )
        }

    private fun confirmToken(rawToken: String): Either<ConfirmationError, UserId> =
        either {
            val hash = ensureNotNull(SecretToken.parse(rawToken)) { ConfirmationError.Invalid }.hash()
            transactions
                .inTransaction {
                    either {
                        // Resend uses the same lock order: the account before its verification tokens.
                        ensure(users.lockByVerificationToken(hash)) { ConfirmationError.Invalid }
                        val token = ensureNotNull(tokens.findByHashForUpdate(hash)) { ConfirmationError.Invalid }
                        val now = clock.instant()
                        val consumed = token.consume(now).bind()
                        tokens.markUsed(consumed.id, now)
                        users.confirmEmail(consumed.userId, now)
                        tokens.revokeActive(consumed.userId, now)
                        consumed.userId
                    }
                }.bind()
        }
}
