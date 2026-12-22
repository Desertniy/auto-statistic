package com.autostatistic.account.application

import arrow.core.Either
import com.autostatistic.account.domain.AuthAttemptDenial
import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.account.domain.QuotaSubject
import com.autostatistic.account.domain.UserId
import com.autostatistic.audit.application.AccountQuotaOperation
import com.autostatistic.audit.application.AuthenticationAuditSubject
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.RequestContext
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionException
import java.net.InetAddress
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Service
class CheckAuthQuota(
    private val repository: AuthAttemptRepository,
    private val policy: AuthQuotaPolicy,
    private val transactions: TransactionRunner,
    private val users: UserRepository,
    private val audit: SecurityAuditLog,
    private val clock: Clock,
) {
    fun check(
        operation: AuthOperation,
        request: RequestContext,
        rawEmail: String? = null,
        userId: UserId? = null,
    ): AuthAttemptDenial? {
        val email = rawEmail?.let { EmailAddress.parse(it).getOrNull() }
        val source = QuotaSubject.Source(request.ip.canonical())
        val ipDenial = consume(operation, source, request, email, userId)
        return ipDenial ?: try {
            val account = email ?: userId?.let { users.findById(it)?.email }
            account?.let { consume(operation, QuotaSubject.Account(it), request, account, userId) }
        } catch (_: DataAccessException) {
            AuthAttemptDenial.Unavailable
        }
    }

    private fun consume(
        operation: AuthOperation,
        subject: QuotaSubject,
        request: RequestContext,
        email: EmailAddress?,
        userId: UserId?,
    ): AuthAttemptDenial? =
        try {
            val exceeded =
                transactions
                    .inTransaction<Nothing, QuotaExceeded?> {
                        val current = repository.lockQuota(operation, subject)
                        val now = clock.instant()
                        val updated = current.consume(now, policy.quota(operation, subject))
                        Either.Right(
                            if (updated != null) {
                                repository.saveQuota(operation, subject, updated)
                                null
                            } else {
                                QuotaExceeded(Duration.between(now, current.expiresAt), now)
                            },
                        )
                    }.getOrNull()
            exceeded?.let {
                audit.quotaExceeded(
                    operation.auditType(),
                    subject is QuotaSubject.Source,
                    AuthenticationAuditSubject(userId?.value, email),
                    request,
                    it.at,
                )
                AuthAttemptDenial.Limited(it.remaining)
            }
        } catch (_: AuthAttemptStorageException) {
            AuthAttemptDenial.Unavailable
        } catch (_: TransactionException) {
            AuthAttemptDenial.Unavailable
        }

    private data class QuotaExceeded(
        val remaining: Duration,
        val at: Instant,
    )
}

private fun AuthOperation.auditType(): AccountQuotaOperation =
    when (this) {
        AuthOperation.LOGIN -> AccountQuotaOperation.LOGIN
        AuthOperation.REGISTER -> AccountQuotaOperation.REGISTER
        AuthOperation.RESEND_CONFIRMATION -> AccountQuotaOperation.RESEND_CONFIRMATION
        AuthOperation.FORGOT_PASSWORD -> AccountQuotaOperation.FORGOT_PASSWORD
        AuthOperation.CHANGE_PASSWORD -> AccountQuotaOperation.CHANGE_PASSWORD
    }

private fun IpAddress.canonical(): IpAddress {
    val literal = value.substringBefore('%')
    // An address containing ':' is parsed as an IPv6 literal. The resolver is never used for hostnames.
    return if (':' in literal && ipv6Characters.matches(literal)) {
        IpAddress(InetAddress.getByName(literal).hostAddress)
    } else {
        this
    }
}

private val ipv6Characters = Regex("[0-9a-fA-F:.]+")
