package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import com.autostatistic.account.domain.AuthAttemptDenial
import com.autostatistic.account.domain.LoginAttemptState
import com.autostatistic.account.domain.LoginFailure
import com.autostatistic.account.domain.PasswordHasher
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.audit.application.AuthenticationAuditSubject
import com.autostatistic.audit.application.LockoutStatus
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import org.springframework.stereotype.Service
import org.springframework.transaction.CannotCreateTransactionException
import java.time.Clock
import java.time.Instant

@Service
class Login(
    private val users: UserRepository,
    private val hasher: PasswordHasher,
    private val credentials: SessionCredentials,
    private val clock: Clock,
    private val audit: SecurityAuditLog,
    private val attempts: AuthAttemptRepository,
    private val transactions: TransactionRunner,
) {
    fun login(
        rawEmail: String,
        password: RawPassword,
        request: RequestContext,
    ): Either<LoginFailure, IssuedSession> {
        val email = EmailAddress.parse(rawEmail).getOrNull()
        val outcome =
            if (email == null) {
                LoginOutcome(issueSession(rawEmail, null, password), clock.instant())
            } else {
                checkedLogin(rawEmail, email, password)
            }
        auditLogin(outcome, email, request)
        return outcome.result
    }

    private fun checkedLogin(
        rawEmail: String,
        email: EmailAddress,
        password: RawPassword,
    ): LoginOutcome =
        try {
            checkNotNull(
                transactions
                    .inTransaction<Nothing, LoginOutcome> {
                        val current = attempts.lockLogin(email)
                        val at = clock.instant()
                        Either.Right(
                            current.remaining(at)?.let { remaining ->
                                LoginOutcome(
                                    Either.Left(LoginFailure.AttemptDenied(AuthAttemptDenial.Limited(remaining))),
                                    at,
                                    LockoutStatus.ACTIVE,
                                )
                            } ?: recordAttempt(rawEmail, email, password, current, at),
                        )
                    }.getOrNull(),
            )
        } catch (_: AuthAttemptStorageException) {
            unavailable()
        } catch (_: CannotCreateTransactionException) {
            unavailable()
        }

    private fun unavailable(): LoginOutcome =
        LoginOutcome(Either.Left(LoginFailure.AttemptDenied(AuthAttemptDenial.Unavailable)), clock.instant())

    private fun recordAttempt(
        rawEmail: String,
        email: EmailAddress,
        password: RawPassword,
        current: LoginAttemptState,
        at: Instant,
    ): LoginOutcome {
        val result = issueSession(rawEmail, email, password)
        val state =
            result.fold(
                { failure ->
                    when (failure) {
                        is LoginFailure.UnknownEmail, is LoginFailure.WrongPassword -> current.recordFailure(at)
                        is LoginFailure.EmailNotConfirmed, is LoginFailure.AttemptDenied -> current.prune(at)
                    }
                },
                { current.prune(at).copy(failures = emptyList()) },
            )
        attempts.saveLogin(email, state, at)
        val lockout = LockoutStatus.STARTED.takeIf { state.remaining(at) != null }
        return LoginOutcome(result, at, lockout)
    }

    private fun auditLogin(
        outcome: LoginOutcome,
        email: EmailAddress?,
        request: RequestContext,
    ) {
        val userId =
            outcome.result.fold(
                { failure ->
                    when (failure) {
                        is LoginFailure.UnknownEmail -> {
                            audit.loginUnknownEmail(failure.enteredEmail, request, outcome.at)
                        }

                        is LoginFailure.WrongPassword -> {
                            audit.loginWrongPassword(failure.userId.value, request, outcome.at)
                        }

                        is LoginFailure.EmailNotConfirmed -> {
                            audit.loginEmailNotConfirmed(failure.userId.value, request, outcome.at)
                        }

                        is LoginFailure.AttemptDenied -> {
                            Unit
                        }
                    }
                    (failure as? LoginFailure.WrongPassword)?.userId
                },
                { issued ->
                    audit.loggedIn(issued.userId.value, request, outcome.at)
                    issued.userId
                },
            )
        outcome.lockout?.let {
            audit.loginLockout(it, AuthenticationAuditSubject(userId?.value, email), request, outcome.at)
        }
    }

    private fun issueSession(
        rawEmail: String,
        email: EmailAddress?,
        password: RawPassword,
    ): Either<LoginFailure, IssuedSession> =
        either {
            val user = email?.let(users::findByEmail)
            if (user == null) {
                hasher.matchesDummy(password)
                raise(LoginFailure.UnknownEmail(rawEmail.trim()))
            }
            ensure(hasher.matches(password, user.passwordHash)) { LoginFailure.WrongPassword(user.id) }
            ensure(user.isEmailConfirmed) { LoginFailure.EmailNotConfirmed(user.id) }

            credentials.startInTransaction(user.id, user.passwordHash).bind()
        }

    private data class LoginOutcome(
        val result: Either<LoginFailure, IssuedSession>,
        val at: Instant,
        val lockout: LockoutStatus? = null,
    )
}
