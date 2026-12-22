package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import com.autostatistic.account.domain.AuthSession
import com.autostatistic.account.domain.AuthenticatedUser
import com.autostatistic.account.domain.LoginFailure
import com.autostatistic.account.domain.PasswordHash
import com.autostatistic.account.domain.SessionExpiry
import com.autostatistic.account.domain.SessionId
import com.autostatistic.account.domain.SessionPolicy
import com.autostatistic.account.domain.UserId
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.audit.application.SessionExpirationReason
import com.autostatistic.shared.application.SecretTokenGenerator
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class IssuedSession(
    val id: SessionId,
    val userId: UserId,
    val token: SecretToken,
    val refreshToken: SecretToken,
    val issuedAt: Instant,
    val absoluteExpiresAt: Instant,
)

@Service
class SessionCredentials(
    private val sessions: AuthSessionRepository,
    private val generator: SecretTokenGenerator,
    private val policy: SessionPolicy,
    private val transactions: TransactionRunner,
    private val clock: Clock,
    private val audit: SecurityAuditLog,
    private val users: UserRepository,
) {
    fun start(
        userId: UserId,
        verifiedHash: PasswordHash,
    ): Either<LoginFailure.WrongPassword, IssuedSession> =
        transactions.inTransaction {
            either {
                ensure(users.lockById(userId)) { LoginFailure.WrongPassword(userId) }
                ensure(users.findById(userId)?.passwordHash == verifiedHash) { LoginFailure.WrongPassword(userId) }
                val at = clock.instant()
                val session = AuthSession(SessionId(UUID.randomUUID()), userId, at, at, at.plus(policy.absoluteTimeout))
                sessions.insert(session)
                issue(session, at)
            }
        }

    fun authenticate(
        token: SecretToken,
        request: RequestContext,
    ): AuthenticatedUser? =
        withCredential(token, SessionTokenKind.ACCESS, request) { session, at, credential ->
            val expires = checkNotNull(credential.accessExpiresAt)
            if (at >= expires) {
                CredentialOutcome.Denied
            } else {
                sessions.touch(session.id, at)
                CredentialOutcome.Accepted(AuthenticatedUser(session.userId, session.id))
            }
        }

    fun refresh(
        token: SecretToken,
        request: RequestContext,
    ): IssuedSession? =
        withCredential(token, SessionTokenKind.REFRESH, request) { session, at, credential ->
            if (credential.consumedAt != null) {
                sessions.revoke(session.id, at)
                CredentialOutcome.Reused(session.userId, at)
            } else {
                sessions.consumeRefresh(token.hash(), at)
                sessions.touch(session.id, at)
                CredentialOutcome.Accepted(issue(session, at))
            }
        }

    private fun issue(
        session: AuthSession,
        at: Instant,
    ): IssuedSession {
        val access = generator.generate()
        val refresh = generator.generate()
        sessions.addCredentials(session.id, access.hash(), policy.accessExpiresAt(at, session), refresh.hash())
        return IssuedSession(session.id, session.userId, access, refresh, at, session.absoluteExpiresAt)
    }

    private fun <T> withCredential(
        token: SecretToken,
        kind: SessionTokenKind,
        request: RequestContext,
        use: (AuthSession, Instant, SessionToken) -> CredentialOutcome<T>,
    ): T? {
        val hash = token.hash()
        val result =
            transactions
                .inTransaction<Nothing, CredentialOutcome<T>> {
                    val lookup =
                        sessions.findToken(hash, kind) ?: return@inTransaction Either.Right(CredentialOutcome.Denied)
                    val session =
                        sessions.lock(lookup.sessionId) ?: return@inTransaction Either.Right(CredentialOutcome.Denied)
                    if (session.revokedAt != null) return@inTransaction Either.Right(CredentialOutcome.Denied)

                    val at = clock.instant()
                    val expired = policy.expiry(session, at)
                    if (expired != null) {
                        sessions.revoke(session.id, at)
                        Either.Right(CredentialOutcome.Expired(session.userId, at, expired))
                    } else {
                        val current =
                            sessions.findToken(hash, kind)
                                ?: return@inTransaction Either.Right(CredentialOutcome.Denied)
                        Either.Right(use(session, at, current))
                    }
                }.getOrNull()
        return when (result) {
            is CredentialOutcome.Accepted -> {
                result.value
            }

            is CredentialOutcome.Expired -> {
                val reason =
                    when (result.reason) {
                        SessionExpiry.IDLE_TIMEOUT -> SessionExpirationReason.IDLE_TIMEOUT
                        SessionExpiry.ABSOLUTE_TIMEOUT -> SessionExpirationReason.ABSOLUTE_TIMEOUT
                    }
                audit.sessionExpired(result.userId.value, reason, request, result.at)
                null
            }

            is CredentialOutcome.Reused -> {
                audit.refreshReused(result.userId.value, request, result.at)
                null
            }

            CredentialOutcome.Denied, null -> {
                null
            }
        }
    }
}

private sealed interface CredentialOutcome<out T> {
    data class Accepted<T>(
        val value: T,
    ) : CredentialOutcome<T>

    data class Expired(
        val userId: UserId,
        val at: Instant,
        val reason: SessionExpiry,
    ) : CredentialOutcome<Nothing>

    data class Reused(
        val userId: UserId,
        val at: Instant,
    ) : CredentialOutcome<Nothing>

    data object Denied : CredentialOutcome<Nothing>
}
