package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.raise.either
import arrow.core.raise.ensure
import arrow.core.toNonEmptyListOrNull
import com.autostatistic.account.domain.Consent
import com.autostatistic.account.domain.DisplayName
import com.autostatistic.account.domain.EmailVerificationToken
import com.autostatistic.account.domain.PasswordHasher
import com.autostatistic.account.domain.RegistrationOutcome
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
import com.autostatistic.account.domain.ValidPassword
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.legal.application.LegalDocumentQueries
import com.autostatistic.legal.domain.LegalDocumentVersionId
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.application.SecretTokenGenerator
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

data class RegistrationCommand(
    val email: EmailAddress,
    val password: ValidPassword,
    val displayName: DisplayName?,
    val privacyPolicyVersion: LegalDocumentVersionId,
    val consentVersion: LegalDocumentVersionId,
    val request: RequestContext,
)

sealed interface RegistrationError {
    data class OutdatedVersions(
        val fields: NonEmptyList<OutdatedField>,
    ) : RegistrationError
}

enum class OutdatedField { PRIVACY_POLICY_VERSION, CONSENT_VERSION }

@Service
class RegisterUser(
    private val documents: LegalDocumentQueries,
    private val hasher: PasswordHasher,
    private val transactions: TransactionRunner,
    private val users: UserRepository,
    private val consents: ConsentRepository,
    private val tokens: EmailVerificationTokenRepository,
    private val tokenGenerator: SecretTokenGenerator,
    private val properties: AccountProperties,
    private val emails: AccountEmails,
    private val emailSender: EmailSender,
    private val clock: Clock,
    private val audit: SecurityAuditLog,
) {
    fun register(command: RegistrationCommand): Either<RegistrationError, RegistrationOutcome> =
        either {
            val outdated = outdatedFields(command)
            ensure(outdated == null) { RegistrationError.OutdatedVersions(checkNotNull(outdated)) }

            val user =
                User(
                    UserId(UUID.randomUUID()),
                    command.email,
                    command.displayName,
                    hasher.hash(command.password),
                    null,
                    clock.instant(),
                )
            val effect =
                transactions
                    .inTransaction<Nothing, RegistrationEffect> {
                        Either.Right(
                            persist(user, command),
                        )
                    }.bind()
            val message =
                when (effect) {
                    is RegistrationEffect.NewAccount -> emails.confirmation(user.email, effect.token)
                    is RegistrationEffect.ExistingAccount -> emails.registrationAttempt(user.email)
                }
            emailSender.send(message).onLeft { logger.warn("Registration email not delivered: kind={}", message.kind) }
            when (effect) {
                is RegistrationEffect.NewAccount -> {
                    audit.registered(user.id.value, command.request, clock.instant())
                    RegistrationOutcome.Registered(user.id)
                }

                is RegistrationEffect.ExistingAccount -> {
                    audit.emailAlreadyRegistered(effect.id.value, command.request, clock.instant())
                    RegistrationOutcome.EmailAlreadyRegistered(effect.id)
                }
            }
        }

    private fun outdatedFields(command: RegistrationCommand): NonEmptyList<OutdatedField>? {
        val current = documents.current()
        return buildList {
            if (command.privacyPolicyVersion != current.privacyPolicy.id) add(OutdatedField.PRIVACY_POLICY_VERSION)
            if (command.consentVersion != current.consent.id) add(OutdatedField.CONSENT_VERSION)
        }.toNonEmptyListOrNull()
    }

    private fun persist(
        user: User,
        command: RegistrationCommand,
    ): RegistrationEffect =
        users.insert(user).fold(
            {
                val existing =
                    checkNotNull(users.findByEmail(user.email)) { "app_user row for conflicting email not found" }
                RegistrationEffect.ExistingAccount(existing.id)
            },
            {
                consents.insert(
                    Consent(
                        user.id,
                        command.privacyPolicyVersion,
                        command.consentVersion,
                        user.createdAt,
                        command.request.ip,
                    ),
                )
                val token = tokenGenerator.generate()
                tokens.insert(
                    EmailVerificationToken(
                        UUID.randomUUID(),
                        user.id,
                        token.hash(),
                        user.createdAt,
                        user.createdAt + properties.emailConfirmation.tokenTtl,
                    ),
                )
                RegistrationEffect.NewAccount(token)
            },
        )

    private sealed interface RegistrationEffect {
        data class NewAccount(
            val token: SecretToken,
        ) : RegistrationEffect

        data class ExistingAccount(
            val id: UserId,
        ) : RegistrationEffect
    }

    private companion object {
        val logger = LoggerFactory.getLogger(RegisterUser::class.java)
    }
}
