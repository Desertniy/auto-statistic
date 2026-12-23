package com.autostatistic.audit.application

import com.autostatistic.audit.domain.SecurityAuditEvent
import com.autostatistic.audit.domain.SecurityEventOutcome
import com.autostatistic.audit.domain.SecurityEventType
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.UUID

enum class SessionExpirationReason {
    IDLE_TIMEOUT,
    ABSOLUTE_TIMEOUT,
}

enum class PasswordChangeOutcome {
    SUCCESS,
    INVALID_PASSWORD,
    INVALID_INPUT,
    SESSION_INVALID,
}

enum class PasswordResetOutcome {
    SUCCESS,
    INVALID_TOKEN,
    EXPIRED_TOKEN,
    INVALID_INPUT,
}

enum class AccountQuotaOperation(
    internal val eventType: SecurityEventType,
) {
    LOGIN(SecurityEventType.LOGIN_RATE_LIMIT),
    REGISTER(SecurityEventType.REGISTRATION_RATE_LIMIT),
    RESEND_CONFIRMATION(SecurityEventType.RESEND_CONFIRMATION_RATE_LIMIT),
    FORGOT_PASSWORD(SecurityEventType.PASSWORD_RESET_REQUEST_RATE_LIMIT),
    CHANGE_PASSWORD(SecurityEventType.PASSWORD_CHANGE_RATE_LIMIT),
}

data class AuthenticationAuditSubject(
    val userId: UUID?,
    val email: EmailAddress?,
)

enum class LockoutStatus { STARTED, ACTIVE }

interface SecurityAuditRepository {
    fun insert(event: SecurityAuditEvent)

    fun deleteOlderThan(threshold: Instant): Int
}

// The per-outcome entry points keep the audit domain inside its own context.
@Suppress("TooManyFunctions")
@Service
class SecurityAuditLog(
    private val repository: SecurityAuditRepository,
) {
    // Fail-open per ADR-0012: the persistence failure must not change the business result.
    @Suppress("TooGenericExceptionCaught")
    fun record(event: SecurityAuditEvent) {
        try {
            repository.insert(event)
        } catch (exception: Exception) {
            logger.error(
                "Security audit write failed: type={}, outcome={}, error={}",
                event.type,
                event.outcome,
                exception.javaClass.simpleName,
            )
        }
    }

    fun registered(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.registered(userId, request, at))

    fun emailAlreadyRegistered(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.emailAlreadyRegistered(userId, request, at))

    fun emailConfirmed(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.emailConfirmed(userId, request, at))

    fun confirmationInvalidToken(
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.confirmationInvalidToken(request, at))

    fun confirmationTokenAlreadyUsed(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.confirmationTokenAlreadyUsed(userId, request, at))

    fun confirmationTokenExpired(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.confirmationTokenExpired(userId, request, at))

    fun confirmationResent(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.confirmationResent(userId, request, at))

    fun resendAlreadyConfirmed(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.resendAlreadyConfirmed(userId, request, at))

    fun resendUnknownEmail(
        enteredEmail: String,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.resendUnknownEmail(enteredEmail, request, at))

    fun quotaExceeded(
        operation: AccountQuotaOperation,
        sourceLimited: Boolean,
        subject: AuthenticationAuditSubject,
        request: RequestContext,
        at: Instant,
    ) {
        val outcome =
            if (sourceLimited) {
                SecurityEventOutcome.IP_LIMIT_EXCEEDED
            } else {
                SecurityEventOutcome.EMAIL_LIMIT_EXCEEDED
            }
        record(
            SecurityAuditEvent.authAttemptLimit(
                operation.eventType,
                outcome,
                subject.userId,
                subject.email,
                request,
                at,
            ),
        )
    }

    fun loginLockout(
        status: LockoutStatus,
        subject: AuthenticationAuditSubject,
        request: RequestContext,
        at: Instant,
    ) {
        val outcome =
            when (status) {
                LockoutStatus.STARTED -> SecurityEventOutcome.LOCKOUT_STARTED
                LockoutStatus.ACTIVE -> SecurityEventOutcome.LOCKOUT_ACTIVE
            }
        record(
            SecurityAuditEvent.authAttemptLimit(
                SecurityEventType.LOGIN_LOCKOUT,
                outcome,
                subject.userId,
                subject.email,
                request,
                at,
            ),
        )
    }

    fun loggedIn(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.loggedIn(userId, request, at))

    fun loginWrongPassword(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.loginWrongPassword(userId, request, at))

    fun loginEmailNotConfirmed(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.loginEmailNotConfirmed(userId, request, at))

    fun loginUnknownEmail(
        enteredEmail: String,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.loginUnknownEmail(enteredEmail, request, at))

    fun loggedOut(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.loggedOut(userId, request, at))

    fun loggedOutAll(
        userId: UUID,
        revokedSessionCount: Int,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.loggedOutAll(userId, revokedSessionCount, request, at))

    fun passwordChange(
        userId: UUID,
        outcome: PasswordChangeOutcome,
        request: RequestContext,
        at: Instant,
    ) {
        val auditOutcome =
            when (outcome) {
                PasswordChangeOutcome.SUCCESS -> SecurityEventOutcome.SUCCESS
                PasswordChangeOutcome.INVALID_PASSWORD -> SecurityEventOutcome.INVALID_PASSWORD
                PasswordChangeOutcome.INVALID_INPUT -> SecurityEventOutcome.INVALID_INPUT
                PasswordChangeOutcome.SESSION_INVALID -> SecurityEventOutcome.SESSION_INVALID
            }
        record(SecurityAuditEvent.passwordChange(userId, auditOutcome, request, at))
    }

    fun passwordResetRequested(
        userId: UUID?,
        email: String,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.passwordResetRequested(userId, email, request, at))

    fun passwordReset(
        userId: UUID?,
        outcome: PasswordResetOutcome,
        request: RequestContext,
        at: Instant,
    ) {
        val mapped =
            when (outcome) {
                PasswordResetOutcome.SUCCESS -> SecurityEventOutcome.SUCCESS
                PasswordResetOutcome.INVALID_TOKEN -> SecurityEventOutcome.INVALID_TOKEN
                PasswordResetOutcome.EXPIRED_TOKEN -> SecurityEventOutcome.TOKEN_EXPIRED
                PasswordResetOutcome.INVALID_INPUT -> SecurityEventOutcome.INVALID_INPUT
            }
        record(SecurityAuditEvent.passwordReset(userId, mapped, request, at))
    }

    fun sessionExpired(
        userId: UUID,
        reason: SessionExpirationReason,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.sessionExpired(userId, reason == SessionExpirationReason.IDLE_TIMEOUT, request, at))

    fun refreshReused(
        userId: UUID,
        request: RequestContext,
        at: Instant,
    ) = record(SecurityAuditEvent.refreshReused(userId, request, at))

    private companion object {
        val logger = LoggerFactory.getLogger(SecurityAuditLog::class.java)
    }
}
