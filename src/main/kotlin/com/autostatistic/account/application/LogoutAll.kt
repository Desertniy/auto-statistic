package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import com.autostatistic.account.domain.AuthenticatedUser
import com.autostatistic.account.domain.SessionPolicy
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

data object LogoutAllUnauthenticated

@Service
class LogoutAll(
    private val users: UserRepository,
    private val sessions: AuthSessionRepository,
    private val policy: SessionPolicy,
    private val clock: Clock,
    private val transactions: TransactionRunner,
    private val audit: SecurityAuditLog,
) {
    fun logout(
        principal: AuthenticatedUser,
        rawRefresh: String?,
        request: RequestContext,
    ): Either<LogoutAllUnauthenticated, Boolean> =
        transactions
            .inTransaction<LogoutAllUnauthenticated, Revocation> {
                either {
                    ensure(users.lockById(principal.userId)) { LogoutAllUnauthenticated }
                    val session = ensureNotNull(sessions.lock(principal.sessionId)) { LogoutAllUnauthenticated }
                    val at = clock.instant()
                    ensure(session.userId == principal.userId && session.revokedAt == null) { LogoutAllUnauthenticated }
                    ensure(policy.expiry(session, at) == null) { LogoutAllUnauthenticated }

                    val revoked = sessions.revokeForUser(principal.userId, at)
                    val refresh = rawRefresh?.let(SecretToken::parse)
                    val token = refresh?.let { sessions.findToken(it.hash(), SessionTokenKind.REFRESH) }
                    Revocation(at, revoked.size, token?.sessionId in revoked)
                }
            }.map { result ->
                audit.loggedOutAll(principal.userId.value, result.count, request, result.at)
                result.clearCookie
            }

    private data class Revocation(
        val at: Instant,
        val count: Int,
        val clearCookie: Boolean,
    )
}
