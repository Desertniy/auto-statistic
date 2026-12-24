package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.merge
import com.autostatistic.account.domain.PasswordResetToken
import com.autostatistic.account.domain.User
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.application.SecretTokenGenerator
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

fun interface PasswordRecoveryDispatcher {
    fun accept(task: Runnable): Boolean
}

data object RecoveryUnavailable

@Suppress("LongParameterList")
@Service
class RequestPasswordReset(
    private val dispatcher: PasswordRecoveryDispatcher,
    private val transactions: TransactionRunner,
    private val users: UserRepository,
    private val tokens: PasswordResetTokenRepository,
    private val tokenGenerator: SecretTokenGenerator,
    private val emails: AccountEmails,
    private val emailSender: EmailSender,
    private val clock: Clock,
    private val audit: SecurityAuditLog,
) {
    fun request(
        email: EmailAddress,
        context: RequestContext,
    ): Either<RecoveryUnavailable, Unit> {
        val requestedAt = clock.instant()
        return if (dispatcher.accept { process(email, context, requestedAt) }) {
            Either.Right(Unit)
        } else {
            Either.Left(RecoveryUnavailable)
        }
    }

    private fun process(
        email: EmailAddress,
        context: RequestContext,
        requestedAt: Instant,
    ) {
        val issued =
            transactions
                .inTransaction<Nothing, Issued?> {
                    Either.Right(users.findByEmailForUpdate(email)?.let(::issue))
                }.merge()
        audit.passwordResetRequested(issued?.user?.id?.value, email.value, context, requestedAt)
        issued?.let {
            emailSender.send(emails.passwordReset(it.user.email, it.token)).onLeft {
                logger.warn("Password recovery email not delivered")
            }
        }
    }

    private fun issue(user: User): Issued {
        val raw = tokenGenerator.generate()
        tokens.replace(PasswordResetToken.issue(user.id, raw.hash(), clock.instant()))
        return Issued(user, raw)
    }

    private data class Issued(
        val user: User,
        val token: SecretToken,
    )

    private companion object {
        val logger = LoggerFactory.getLogger(RequestPasswordReset::class.java)
    }
}
