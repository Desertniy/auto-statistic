package com.autostatistic.account.application

import arrow.core.Either
import com.autostatistic.account.domain.AuthenticatedUser
import com.autostatistic.account.domain.UserId
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class Logout(
    private val sessions: AuthSessionRepository,
    private val clock: Clock,
    private val transactions: TransactionRunner,
    private val audit: SecurityAuditLog,
) {
    fun logout(
        principal: AuthenticatedUser,
        rawRefresh: String?,
        request: RequestContext,
    ): Boolean {
        val at = clock.instant()
        val clearCookie =
            transactions
                .inTransaction<Nothing, Boolean> {
                    sessions.revoke(principal.sessionId, at)
                    val refresh = rawRefresh?.let(SecretToken::parse)
                    val token = refresh?.let { sessions.findToken(it.hash(), SessionTokenKind.REFRESH) }
                    Either.Right(token?.sessionId == principal.sessionId)
                }.getOrNull() == true
        audit.loggedOut(principal.userId.value, request, at)
        return clearCookie
    }
}

@Service
class AuthenticateToken(
    private val credentials: SessionCredentials,
) {
    fun authenticate(
        raw: String,
        request: RequestContext,
    ): AuthenticatedUser? = SecretToken.parse(raw)?.let { credentials.authenticate(it, request) }
}

data class CurrentAccount(
    val email: EmailAddress,
    val displayName: String?,
)

@Service
class GetCurrentAccount(
    private val users: UserRepository,
) {
    fun get(id: UserId): CurrentAccount {
        val user = checkNotNull(users.findById(id)) { "Session account is missing" }
        return CurrentAccount(user.email, user.displayName?.value)
    }
}
