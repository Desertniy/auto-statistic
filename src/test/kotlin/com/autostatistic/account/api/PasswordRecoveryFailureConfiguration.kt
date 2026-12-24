package com.autostatistic.account.api

import arrow.core.Either
import com.autostatistic.account.application.AuthSessionRepository
import com.autostatistic.account.domain.SessionId
import com.autostatistic.account.domain.UserId
import com.autostatistic.audit.application.SecurityAuditRepository
import com.autostatistic.audit.domain.SecurityAuditEvent
import com.autostatistic.audit.domain.SecurityEventType
import com.autostatistic.mail.application.EmailDeliveryFailed
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.mail.infrastructure.StubEmailSender
import com.autostatistic.shared.domain.EmailAddress
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.dao.DataAccessResourceFailureException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PasswordRecoveryFailures {
    val revocationUsers = ConcurrentHashMap.newKeySet<UUID>()
    val auditUsers = ConcurrentHashMap.newKeySet<UUID>()
    val mailRecipients = ConcurrentHashMap.newKeySet<EmailAddress>()
}

@TestConfiguration(proxyBeanMethods = false)
class PasswordRecoveryFailureConfiguration {
    @Bean
    fun passwordRecoveryFailures() = PasswordRecoveryFailures()

    @Bean
    @Primary
    fun recoverySessionRepository(
        @Qualifier("jdbcAuthSessionRepository") jdbc: AuthSessionRepository,
        failures: PasswordRecoveryFailures,
    ): AuthSessionRepository =
        object : AuthSessionRepository by jdbc {
            override fun revokeForUser(
                userId: UserId,
                at: Instant,
                except: SessionId?,
            ): List<SessionId> =
                jdbc.revokeForUser(userId, at, except).also {
                    if (except == null && userId.value in failures.revocationUsers) {
                        throw DataAccessResourceFailureException("Simulated recovery revocation failure")
                    }
                }
        }

    @Bean
    @Primary
    fun recoveryAuditRepository(
        @Qualifier("jdbcSecurityAuditRepository") jdbc: SecurityAuditRepository,
        failures: PasswordRecoveryFailures,
    ): SecurityAuditRepository =
        object : SecurityAuditRepository by jdbc {
            override fun insert(event: SecurityAuditEvent) {
                val reset =
                    event.type in setOf(SecurityEventType.PASSWORD_RESET_REQUEST, SecurityEventType.PASSWORD_RESET)
                if (reset && event.userId != null && event.userId in failures.auditUsers) {
                    throw DataAccessResourceFailureException("Simulated recovery audit failure")
                }
                jdbc.insert(event)
            }
        }

    @Bean
    @Primary
    fun recoveryEmailSender(
        stub: StubEmailSender,
        failures: PasswordRecoveryFailures,
    ): EmailSender =
        EmailSender { message ->
            val recovery = message.kind.code in setOf("password-reset", "password-changed")
            if (recovery && message.to in failures.mailRecipients) {
                Either.Left(EmailDeliveryFailed)
            } else {
                stub.send(message)
            }
        }
}
