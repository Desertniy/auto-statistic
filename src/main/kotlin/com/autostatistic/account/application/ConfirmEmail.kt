package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import com.autostatistic.account.domain.ConfirmationError
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class ConfirmEmail(
    private val transactions: TransactionRunner,
    private val users: UserRepository,
    private val tokens: EmailVerificationTokenRepository,
    private val clock: Clock,
) {
    fun confirm(rawToken: String): Either<ConfirmationError, UserId> =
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
