package com.autostatistic.audit.domain

import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import java.time.Instant
import java.util.UUID

enum class SecurityEventType {
    REGISTRATION,
    EMAIL_CONFIRMATION,
    EMAIL_CONFIRMATION_RESEND,
    LOGIN,
    LOGOUT,
    LOGOUT_ALL,
    PASSWORD_CHANGE,
    PASSWORD_RESET_REQUEST,
    PASSWORD_RESET,
    SESSION_EXPIRATION,
    SESSION_REFRESH,
    LOGIN_RATE_LIMIT,
    REGISTRATION_RATE_LIMIT,
    RESEND_CONFIRMATION_RATE_LIMIT,
    PASSWORD_RESET_REQUEST_RATE_LIMIT,
    PASSWORD_CHANGE_RATE_LIMIT,
    LOGIN_LOCKOUT,
}

enum class SecurityEventOutcome {
    SUCCESS,
    EMAIL_ALREADY_REGISTERED,
    INVALID_TOKEN,
    TOKEN_ALREADY_USED,
    TOKEN_EXPIRED,
    SENT,
    SKIPPED_ALREADY_CONFIRMED,
    SKIPPED_UNKNOWN_EMAIL,
    INVALID_PASSWORD,
    INVALID_INPUT,
    SESSION_INVALID,
    EMAIL_NOT_CONFIRMED,
    UNKNOWN_EMAIL,
    IDLE_TIMEOUT,
    ABSOLUTE_TIMEOUT,
    REFRESH_REUSED,
    IP_LIMIT_EXCEEDED,
    EMAIL_LIMIT_EXCEEDED,
    LOCKOUT_STARTED,
    LOCKOUT_ACTIVE,
}

class SecurityAuditEvent private constructor(
    val occurredAt: Instant,
    val type: SecurityEventType,
    val outcome: SecurityEventOutcome,
    val userId: UUID?,
    val subjectEmail: String?,
    val request: RequestContext,
    val revokedSessionCount: Int? = null,
) {
    // Each factory defines one valid event type and outcome from ADR-0012.
    @Suppress("TooManyFunctions")
    companion object {
        private const val MAX_SUBJECT_EMAIL_LENGTH = 254

        fun sessionExpired(
            userId: UUID,
            idle: Boolean,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.SESSION_EXPIRATION,
                if (idle) SecurityEventOutcome.IDLE_TIMEOUT else SecurityEventOutcome.ABSOLUTE_TIMEOUT,
                userId,
                null,
                request,
            )

        fun refreshReused(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.SESSION_REFRESH,
                SecurityEventOutcome.REFRESH_REUSED,
                userId,
                null,
                request,
            )

        fun registered(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.REGISTRATION,
                SecurityEventOutcome.SUCCESS,
                userId,
                null,
                request,
            )

        fun emailAlreadyRegistered(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.REGISTRATION,
                SecurityEventOutcome.EMAIL_ALREADY_REGISTERED,
                userId,
                null,
                request,
            )

        fun emailConfirmed(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.EMAIL_CONFIRMATION,
                SecurityEventOutcome.SUCCESS,
                userId,
                null,
                request,
            )

        fun confirmationInvalidToken(
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.EMAIL_CONFIRMATION,
                SecurityEventOutcome.INVALID_TOKEN,
                null,
                null,
                request,
            )

        fun confirmationTokenAlreadyUsed(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.EMAIL_CONFIRMATION,
                SecurityEventOutcome.TOKEN_ALREADY_USED,
                userId,
                null,
                request,
            )

        fun confirmationTokenExpired(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.EMAIL_CONFIRMATION,
                SecurityEventOutcome.TOKEN_EXPIRED,
                userId,
                null,
                request,
            )

        fun confirmationResent(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.EMAIL_CONFIRMATION_RESEND,
                SecurityEventOutcome.SENT,
                userId,
                null,
                request,
            )

        fun resendAlreadyConfirmed(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.EMAIL_CONFIRMATION_RESEND,
                SecurityEventOutcome.SKIPPED_ALREADY_CONFIRMED,
                userId,
                null,
                request,
            )

        fun resendUnknownEmail(
            enteredEmail: String,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.EMAIL_CONFIRMATION_RESEND,
                SecurityEventOutcome.SKIPPED_UNKNOWN_EMAIL,
                null,
                auditEmail(enteredEmail),
                request,
            )

        fun loggedIn(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.LOGIN,
                SecurityEventOutcome.SUCCESS,
                userId,
                null,
                request,
            )

        fun loginWrongPassword(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.LOGIN,
                SecurityEventOutcome.INVALID_PASSWORD,
                userId,
                null,
                request,
            )

        fun loginEmailNotConfirmed(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.LOGIN,
                SecurityEventOutcome.EMAIL_NOT_CONFIRMED,
                userId,
                null,
                request,
            )

        fun loginUnknownEmail(
            enteredEmail: String,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.LOGIN,
                SecurityEventOutcome.UNKNOWN_EMAIL,
                null,
                auditEmail(enteredEmail),
                request,
            )

        fun loggedOut(
            userId: UUID,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.LOGOUT,
                SecurityEventOutcome.SUCCESS,
                userId,
                null,
                request,
            )

        fun loggedOutAll(
            userId: UUID,
            revokedSessionCount: Int,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent {
            require(revokedSessionCount > 0) { "At least one session must be revoked" }
            return SecurityAuditEvent(
                at,
                SecurityEventType.LOGOUT_ALL,
                SecurityEventOutcome.SUCCESS,
                userId,
                null,
                request,
                revokedSessionCount,
            )
        }

        fun passwordChange(
            userId: UUID,
            outcome: SecurityEventOutcome,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(at, SecurityEventType.PASSWORD_CHANGE, outcome, userId, null, request)

        fun passwordResetRequested(
            userId: UUID?,
            email: String,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(
                at,
                SecurityEventType.PASSWORD_RESET_REQUEST,
                if (userId == null) SecurityEventOutcome.UNKNOWN_EMAIL else SecurityEventOutcome.SUCCESS,
                userId,
                if (userId == null) auditEmail(email) else null,
                request,
            )

        fun passwordReset(
            userId: UUID?,
            outcome: SecurityEventOutcome,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent = SecurityAuditEvent(at, SecurityEventType.PASSWORD_RESET, outcome, userId, null, request)

        fun authAttemptLimit(
            type: SecurityEventType,
            outcome: SecurityEventOutcome,
            userId: UUID?,
            email: EmailAddress?,
            request: RequestContext,
            at: Instant,
        ): SecurityAuditEvent =
            SecurityAuditEvent(at, type, outcome, userId, email?.value?.takeIf { userId == null }, request)

        private fun auditEmail(enteredEmail: String): String {
            // PostgreSQL text cannot contain a NUL. Keep the remaining input for investigation.
            val email = enteredEmail.trim().replace('\u0000', '\uFFFD')
            val length = minOf(email.codePointCount(0, email.length), MAX_SUBJECT_EMAIL_LENGTH)
            return email.substring(0, email.offsetByCodePoints(0, length))
        }
    }
}
