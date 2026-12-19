package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.merge
import com.autostatistic.account.domain.EmailVerificationToken
import com.autostatistic.account.domain.ResendOutcome
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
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
import java.util.UUID

@Service
class ResendConfirmation(
    private val transactions: TransactionRunner,
    private val users: UserRepository,
    private val tokens: EmailVerificationTokenRepository,
    private val tokenGenerator: SecretTokenGenerator,
    private val properties: AccountProperties,
    private val emails: AccountEmails,
    private val emailSender: EmailSender,
    private val clock: Clock,
    private val audit: SecurityAuditLog,
) {
    fun resend(
        email: EmailAddress,
        enteredEmail: String,
        request: RequestContext,
    ): ResendOutcome =
        resendIfNeeded(email).also { outcome ->
            val at = clock.instant()
            when (outcome) {
                is ResendOutcome.Sent -> audit.confirmationResent(outcome.userId.value, request, at)
                is ResendOutcome.AlreadyConfirmed -> audit.resendAlreadyConfirmed(outcome.userId.value, request, at)
                ResendOutcome.UnknownEmail -> audit.resendUnknownEmail(enteredEmail, request, at)
            }
        }

    private fun resendIfNeeded(email: EmailAddress): ResendOutcome =
        when (val effect = transactions.inTransaction<Nothing, ResendEffect> { Either.Right(prepare(email)) }.merge()) {
            is ResendEffect.NoMail -> {
                effect.outcome
            }

            is ResendEffect.Send -> {
                emailSender.send(emails.confirmation(email, effect.token)).onLeft {
                    logger.warn("Resent confirmation email not delivered")
                }
                ResendOutcome.Sent(effect.userId)
            }
        }

    private fun prepare(email: EmailAddress): ResendEffect {
        val user = users.findByEmailForUpdate(email)
        return when {
            user == null -> ResendEffect.NoMail(ResendOutcome.UnknownEmail)
            user.isEmailConfirmed -> ResendEffect.NoMail(ResendOutcome.AlreadyConfirmed(user.id))
            else -> replaceToken(user)
        }
    }

    private fun replaceToken(user: User): ResendEffect.Send {
        val now = clock.instant()
        val raw = tokenGenerator.generate()
        tokens.revokeActive(user.id, now)
        tokens.insert(
            EmailVerificationToken(
                UUID.randomUUID(),
                user.id,
                raw.hash(),
                now,
                now + properties.emailConfirmation.tokenTtl,
            ),
        )
        return ResendEffect.Send(user.id, raw)
    }

    private sealed interface ResendEffect {
        data class NoMail(
            val outcome: ResendOutcome,
        ) : ResendEffect

        data class Send(
            val userId: UserId,
            val token: SecretToken,
        ) : ResendEffect
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ResendConfirmation::class.java)
    }
}
