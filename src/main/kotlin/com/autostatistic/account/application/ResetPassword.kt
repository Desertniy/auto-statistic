package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import com.autostatistic.account.domain.CommonPasswords
import com.autostatistic.account.domain.PasswordHasher
import com.autostatistic.account.domain.PasswordPolicy
import com.autostatistic.account.domain.PasswordViolation
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
import com.autostatistic.audit.application.PasswordResetOutcome
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

sealed interface ResetPasswordFailure {
    data object InvalidLink : ResetPasswordFailure

    data object ExpiredLink : ResetPasswordFailure

    data object PasswordRequired : ResetPasswordFailure

    data class PasswordRejected(
        val violation: PasswordViolation,
    ) : ResetPasswordFailure

    data object SameAsCurrent : ResetPasswordFailure
}

@Suppress("LongParameterList")
@Service
class ResetPassword(
    private val users: UserRepository,
    private val tokens: PasswordResetTokenRepository,
    private val confirmations: EmailVerificationTokenRepository,
    private val sessions: AuthSessionRepository,
    private val commonPasswords: CommonPasswords,
    private val hasher: PasswordHasher,
    private val clock: Clock,
    private val transactions: TransactionRunner,
    private val audit: SecurityAuditLog,
    private val emails: AccountEmails,
    private val emailSender: EmailSender,
) {
    fun reset(
        token: SecretToken?,
        newPassword: RawPassword?,
        request: RequestContext,
    ): Either<ResetPasswordFailure, Unit> =
        if (token == null) {
            audit.passwordReset(null, PasswordResetOutcome.INVALID_TOKEN, request, clock.instant())
            Either.Left(ResetPasswordFailure.InvalidLink)
        } else {
            resetInTransaction(token, newPassword).fold(
                { denied ->
                    audit.passwordReset(denied.userId?.value, denied.reason.auditOutcome(), request, denied.at)
                    Either.Left(denied.reason)
                },
                { reset ->
                    audit.passwordReset(reset.user.id.value, PasswordResetOutcome.SUCCESS, request, reset.at)
                    emailSender.send(emails.passwordChanged(reset.user.email)).onLeft {
                        logger.warn("Password reset notification not delivered")
                    }
                    Either.Right(Unit)
                },
            )
        }

    private fun resetInTransaction(
        token: SecretToken,
        newPassword: RawPassword?,
    ): Either<Denied, Reset> =
        transactions.inTransaction {
            either {
                val hash = token.hash()
                val userId = ensureNotNull(tokens.findByHash(hash)?.userId) { invalidLink() }
                ensure(users.lockById(userId)) { invalidLink(userId) }
                val record =
                    ensureNotNull(tokens.findByHash(hash)?.takeIf { it.userId == userId }) { invalidLink(userId) }
                val user = ensureNotNull(users.findById(userId)) { invalidLink(userId) }
                val at = clock.instant()
                ensure(!record.isExpired(at)) { Denied(ResetPasswordFailure.ExpiredLink, userId, at) }
                val replacement =
                    ensureNotNull(newPassword?.takeIf { it.value.isNotEmpty() }) {
                        Denied(ResetPasswordFailure.PasswordRequired, userId, at)
                    }
                val valid =
                    PasswordPolicy
                        .validate(replacement, user.email, commonPasswords)
                        .mapLeft { Denied(ResetPasswordFailure.PasswordRejected(it), userId, at) }
                        .bind()
                ensure(!hasher.matches(replacement, user.passwordHash)) {
                    Denied(ResetPasswordFailure.SameAsCurrent, userId, at)
                }

                users.updatePasswordHash(userId, hasher.hash(valid))
                if (!user.isEmailConfirmed) {
                    users.confirmEmail(userId, at)
                    confirmations.revokeActive(userId, at)
                }
                tokens.delete(userId, hash)
                sessions.revokeForUser(userId, at)
                Reset(user, at)
            }
        }

    private fun invalidLink(userId: UserId? = null): Denied =
        Denied(ResetPasswordFailure.InvalidLink, userId, clock.instant())

    private fun ResetPasswordFailure.auditOutcome(): PasswordResetOutcome =
        when (this) {
            ResetPasswordFailure.InvalidLink -> PasswordResetOutcome.INVALID_TOKEN

            ResetPasswordFailure.ExpiredLink -> PasswordResetOutcome.EXPIRED_TOKEN

            ResetPasswordFailure.PasswordRequired,
            is ResetPasswordFailure.PasswordRejected,
            ResetPasswordFailure.SameAsCurrent,
            -> PasswordResetOutcome.INVALID_INPUT
        }

    private data class Denied(
        val reason: ResetPasswordFailure,
        val userId: UserId?,
        val at: Instant,
    )

    private data class Reset(
        val user: User,
        val at: Instant,
    )

    private companion object {
        val logger = LoggerFactory.getLogger(ResetPassword::class.java)
    }
}
