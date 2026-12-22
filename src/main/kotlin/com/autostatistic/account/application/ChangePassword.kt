package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import com.autostatistic.account.domain.AuthenticatedUser
import com.autostatistic.account.domain.CommonPasswords
import com.autostatistic.account.domain.PasswordHasher
import com.autostatistic.account.domain.PasswordPolicy
import com.autostatistic.account.domain.PasswordViolation
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.account.domain.SessionPolicy
import com.autostatistic.audit.application.PasswordChangeOutcome
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

sealed interface ChangePasswordFailure {
    data object Unauthenticated : ChangePasswordFailure

    data object PasswordsRequired : ChangePasswordFailure

    data object CurrentPasswordRequired : ChangePasswordFailure

    data object CurrentPasswordInvalid : ChangePasswordFailure

    data object NewPasswordRequired : ChangePasswordFailure

    data class NewPasswordRejected(
        val violation: PasswordViolation,
    ) : ChangePasswordFailure

    data object SameAsCurrent : ChangePasswordFailure
}

@Suppress("LongParameterList")
@Service
class ChangePassword(
    private val users: UserRepository,
    private val sessions: AuthSessionRepository,
    private val sessionPolicy: SessionPolicy,
    private val commonPasswords: CommonPasswords,
    private val hasher: PasswordHasher,
    private val clock: Clock,
    private val transactions: TransactionRunner,
    private val audit: SecurityAuditLog,
    private val emails: AccountEmails,
    private val emailSender: EmailSender,
) {
    fun change(
        principal: AuthenticatedUser,
        currentPassword: RawPassword?,
        newPassword: RawPassword?,
        request: RequestContext,
    ): Either<ChangePasswordFailure, Unit> =
        changeInTransaction(principal, currentPassword, newPassword)
            .onLeft { audit.passwordChange(principal.userId.value, it.auditOutcome(), request, clock.instant()) }
            .map { result ->
                audit.passwordChange(principal.userId.value, PasswordChangeOutcome.SUCCESS, request, result.at)
                emailSender.send(emails.passwordChanged(result.email)).onLeft {
                    logger.warn("Password change notification not delivered")
                }
                Unit
            }

    private fun changeInTransaction(
        principal: AuthenticatedUser,
        currentPassword: RawPassword?,
        newPassword: RawPassword?,
    ): Either<ChangePasswordFailure, Changed> =
        transactions.inTransaction {
            either {
                val unauthenticated = ChangePasswordFailure.Unauthenticated
                ensure(users.lockById(principal.userId)) { unauthenticated }
                val session = ensureNotNull(sessions.lock(principal.sessionId)) { unauthenticated }
                val at = clock.instant()
                ensure(session.userId == principal.userId && session.revokedAt == null) { unauthenticated }
                ensure(sessionPolicy.expiry(session, at) == null) { unauthenticated }

                val user = ensureNotNull(users.findById(principal.userId)) { unauthenticated }
                val current = currentPassword?.takeIf { it.value.isNotEmpty() }
                val replacement = newPassword?.takeIf { it.value.isNotEmpty() }
                ensure(current != null || replacement != null) { ChangePasswordFailure.PasswordsRequired }
                ensureNotNull(current) { ChangePasswordFailure.CurrentPasswordRequired }
                ensure(hasher.matches(current, user.passwordHash)) { ChangePasswordFailure.CurrentPasswordInvalid }
                ensureNotNull(replacement) { ChangePasswordFailure.NewPasswordRequired }
                ensure(!hasher.matches(replacement, user.passwordHash)) { ChangePasswordFailure.SameAsCurrent }
                val valid =
                    PasswordPolicy
                        .validate(replacement, user.email, commonPasswords)
                        .mapLeft { ChangePasswordFailure.NewPasswordRejected(it) }
                        .bind()

                users.updatePasswordHash(user.id, hasher.hash(valid))
                sessions.revokeForUser(user.id, at, except = session.id)
                Changed(user.email, at)
            }
        }

    private fun ChangePasswordFailure.auditOutcome(): PasswordChangeOutcome =
        when (this) {
            ChangePasswordFailure.Unauthenticated -> PasswordChangeOutcome.SESSION_INVALID

            ChangePasswordFailure.CurrentPasswordInvalid -> PasswordChangeOutcome.INVALID_PASSWORD

            ChangePasswordFailure.PasswordsRequired,
            ChangePasswordFailure.CurrentPasswordRequired,
            ChangePasswordFailure.NewPasswordRequired,
            is ChangePasswordFailure.NewPasswordRejected,
            ChangePasswordFailure.SameAsCurrent,
            -> PasswordChangeOutcome.INVALID_INPUT
        }

    private data class Changed(
        val email: EmailAddress,
        val at: Instant,
    )

    private companion object {
        val logger = LoggerFactory.getLogger(ChangePassword::class.java)
    }
}
