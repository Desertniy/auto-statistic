package com.autostatistic.account.infrastructure

import arrow.core.Either
import com.autostatistic.account.application.ConsentRepository
import com.autostatistic.account.application.EmailTaken
import com.autostatistic.account.application.EmailVerificationTokenRepository
import com.autostatistic.account.application.UserRepository
import com.autostatistic.account.domain.Consent
import com.autostatistic.account.domain.EmailVerificationToken
import com.autostatistic.account.domain.PasswordHash
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
import com.autostatistic.legal.application.LegalDocumentQueries
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.support.TestData
import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.shouldBe
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

@SpringBootTest
@ApplyExtension(SpringExtension::class)
class RegistrationRepositoriesTest(
    users: UserRepository,
    consents: ConsentRepository,
    tokens: EmailVerificationTokenRepository,
    transaction: TransactionRunner,
    legal: LegalDocumentQueries,
    jdbc: JdbcClient,
) : FunSpec({
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)

        fun newUser(): User =
            User(
                UserId(UUID.randomUUID()),
                EmailAddress.parse(TestData.uniqueEmail()).shouldBeRight(),
                null,
                PasswordHash("test-hash"),
                null,
                now,
            )

        test("a duplicate email preserves the original and the transaction can still commit") {
            val original = newUser()
            val another = newUser()
            users.insert(original).shouldBeRight()
            transaction
                .inTransaction<Nothing, Unit> {
                    users.insert(another.copy(email = original.email)).shouldBeLeft(EmailTaken)
                    users.findByEmail(original.email) shouldBe original
                    users.insert(another).shouldBeRight()
                    Either.Right(Unit)
                }.shouldBeRight()
            users.findByEmail(another.email) shouldBe another
        }

        test("consent stores both versions, exact time and inet address") {
            val user = newUser()
            users.insert(user).shouldBeRight()
            val current = legal.current()
            consents.insert(Consent(user.id, current.privacyPolicy.id, current.consent.id, now, IpAddress("::1")))
            val stored =
                jdbc
                    .sql(
                        "SELECT privacy_policy_version_id, consent_version_id, given_at, host(ip) " +
                            "FROM user_consent WHERE user_id = :id",
                    ).param("id", user.id.value)
                    .query { result, _ ->
                        listOf(
                            result.getString(1),
                            result.getString(2),
                            result.getObject(3, OffsetDateTime::class.java).toInstant(),
                            result.getString(4),
                        )
                    }.single()
            stored shouldBe listOf(current.privacyPolicy.id.value, current.consent.id.value, now, "::1")
        }

        test("verification token stores its hash and expiration") {
            val user = newUser()
            users.insert(user).shouldBeRight()
            val token =
                EmailVerificationToken(
                    UUID.randomUUID(),
                    user.id,
                    SecretToken("x".repeat(43)).hash(),
                    now,
                    now.plusSeconds(86400),
                )
            tokens.insert(token)
            val stored =
                jdbc
                    .sql("SELECT token_hash, expires_at FROM email_verification_token WHERE id = :id")
                    .param("id", token.id)
                    .query { result, _ ->
                        result.getString(1) to
                            result.getObject(2, OffsetDateTime::class.java).toInstant()
                    }.single()
            stored shouldBe (token.tokenHash.value to token.expiresAt)
        }
    })
