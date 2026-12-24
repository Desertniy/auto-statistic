package com.autostatistic.account.application

import com.autostatistic.account.domain.AuthOperation
import com.autostatistic.account.domain.AuthSession
import com.autostatistic.account.domain.LoginAttemptState
import com.autostatistic.account.domain.LoginFailure
import com.autostatistic.account.domain.PasswordHash
import com.autostatistic.account.domain.PasswordHasher
import com.autostatistic.account.domain.QuotaState
import com.autostatistic.account.domain.QuotaSubject
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.account.domain.SessionId
import com.autostatistic.account.domain.SessionPolicy
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
import com.autostatistic.account.domain.ValidPassword
import com.autostatistic.audit.application.SecurityAuditLog
import com.autostatistic.audit.application.SecurityAuditRepository
import com.autostatistic.audit.domain.SecurityAuditEvent
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.shared.domain.TokenHash
import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class LoginTest :
    FunSpec({
        val time = Instant.parse("2026-12-19T12:00:00Z")
        val email = "owner@example.com"
        val request = RequestContext(IpAddress("127.0.0.1"), null)
        val tester =
            User(
                id = UserId(UUID.randomUUID()),
                email = EmailAddress.parse(email).getOrNull().shouldNotBeNull(),
                displayName = null,
                passwordHash = PasswordHash("fixture"),
                emailConfirmedAt = time,
                createdAt = time,
            )

        fun loginWith(
            user: User?,
            hasher: CountingHasher,
            sessions: RecordingSessions,
        ): Login {
            val clock = Clock.fixed(time, ZoneOffset.UTC)
            val audit =
                SecurityAuditLog(
                    object : SecurityAuditRepository {
                        override fun insert(event: SecurityAuditEvent) = Unit

                        override fun deleteOlderThan(threshold: Instant): Int = 0
                    },
                )
            val tokens = listOf(SecretToken(FIXTURE_TOKEN), SecretToken(FIXTURE_REFRESH)).iterator()
            val users = LookupUsers(user)
            val credentials =
                SessionCredentials(
                    sessions,
                    tokens::next,
                    SessionPolicy(Duration.ofDays(30), Duration.ofDays(90), Duration.ofMinutes(15)),
                    TransactionRunner(TransactionTemplate(NoOpTransactionManager)),
                    clock,
                    audit,
                    users,
                )
            return Login(
                users,
                hasher,
                credentials,
                clock,
                audit,
                LoginOnlyAttemptRepository,
                TransactionRunner(TransactionTemplate(NoOpTransactionManager)),
            )
        }

        test("unknown and malformed emails perform exactly one dummy password check") {
            listOf("incorrect-email", "absent@example.com").forEach { raw ->
                val hasher = CountingHasher()
                val sessions = RecordingSessions()
                loginWith(tester, hasher, sessions)
                    .login(raw, RawPassword("wrong"), request)
                    .shouldBeLeft(LoginFailure.UnknownEmail(raw))
                hasher.checks shouldBe listOf(Check.DUMMY)
                sessions.inserted.size shouldBe 0
            }
        }

        test("performs a single real check and rejects a wrong password for either confirmation state") {
            listOf(tester, tester.copy(emailConfirmedAt = null)).forEach { user ->
                val hasher = CountingHasher()
                val sessions = RecordingSessions()
                loginWith(user, hasher, sessions)
                    .login(email, RawPassword("wrong"), request)
                    .shouldBeLeft(LoginFailure.WrongPassword(tester.id))
                hasher.checks shouldBe listOf(Check.REAL)
                sessions.inserted.size shouldBe 0
            }
        }

        test("checks the password before deciding whether email needs confirmation") {
            val hasher = CountingHasher()
            val sessions = RecordingSessions()
            loginWith(tester.copy(emailConfirmedAt = null), hasher, sessions)
                .login(email, RawPassword("correct"), request)
                .shouldBeLeft(LoginFailure.EmailNotConfirmed(tester.id))
            hasher.checks shouldBe listOf(Check.REAL)
            sessions.inserted.size shouldBe 0
        }

        test("a successful login performs one check and persists only a token hash") {
            val hasher = CountingHasher()
            val sessions = RecordingSessions()
            val issued =
                loginWith(
                    tester,
                    hasher,
                    sessions,
                ).login(email, RawPassword("correct"), request).shouldBeRight()
            hasher.checks shouldBe listOf(Check.REAL)
            sessions.inserted shouldBe
                listOf(AuthSession(issued.id, tester.id, time, time, time.plus(Duration.ofDays(90))))
            sessions.hashes shouldBe listOf(issued.token.hash(), issued.refreshToken.hash())
        }
    })

private const val FIXTURE_TOKEN = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

private const val FIXTURE_REFRESH = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"

private object LoginOnlyAttemptRepository : AuthAttemptRepository {
    override fun lockQuota(
        operation: AuthOperation,
        subject: QuotaSubject,
    ): QuotaState = error("Not used")

    override fun saveQuota(
        operation: AuthOperation,
        subject: QuotaSubject,
        state: QuotaState,
    ): Unit = error("Not used")

    override fun lockLogin(email: EmailAddress): LoginAttemptState = LoginAttemptState(emptyList(), null, 0)

    override fun saveLogin(
        email: EmailAddress,
        state: LoginAttemptState,
        now: Instant,
    ) = Unit
}

private object NoOpTransactionManager : PlatformTransactionManager {
    override fun getTransaction(definition: TransactionDefinition?): TransactionStatus = SimpleTransactionStatus()

    override fun commit(status: TransactionStatus) = Unit

    override fun rollback(status: TransactionStatus) = Unit
}

private enum class Check { DUMMY, REAL }

private class CountingHasher : PasswordHasher {
    val checks = mutableListOf<Check>()

    override fun hash(password: ValidPassword): PasswordHash = error("Not used")

    override fun matches(
        password: RawPassword,
        hash: PasswordHash,
    ): Boolean {
        checks += Check.REAL
        return password.value == "correct"
    }

    override fun matchesDummy(password: RawPassword) {
        checks += Check.DUMMY
    }
}

private class LookupUsers(
    private val user: User?,
) : UserRepository {
    override fun findByEmail(email: EmailAddress): User? = user?.takeIf { it.email == email }

    override fun findById(id: UserId): User? = user?.takeIf { it.id == id }

    override fun updatePasswordHash(
        userId: UserId,
        hash: PasswordHash,
    ): Unit = error("Not used")

    override fun lockById(id: UserId): Boolean = user?.id == id

    override fun insert(user: User) = error("Not used")

    override fun findByEmailForUpdate(email: EmailAddress): User? = error("Not used")

    override fun lockByVerificationToken(hash: TokenHash): Boolean = error("Not used")

    override fun confirmEmail(
        userId: UserId,
        at: Instant,
    ): Unit = error("Not used")
}

private class RecordingSessions : AuthSessionRepository {
    val inserted = mutableListOf<AuthSession>()

    override fun insert(session: AuthSession) {
        inserted += session
    }

    val hashes = mutableListOf<TokenHash>()

    override fun addCredentials(
        id: SessionId,
        accessHash: TokenHash,
        accessExpiresAt: Instant,
        refreshHash: TokenHash,
    ) {
        hashes += listOf(accessHash, refreshHash)
    }

    override fun findToken(
        hash: TokenHash,
        kind: SessionTokenKind,
    ): SessionToken? = error("Not used")

    override fun lock(id: SessionId): AuthSession? = error("Not used")

    override fun touch(
        id: SessionId,
        at: Instant,
    ): Unit = error("Not used")

    override fun consumeRefresh(
        hash: TokenHash,
        at: Instant,
    ): Unit = error("Not used")

    override fun revoke(
        id: SessionId,
        at: Instant,
    ): Unit = error("Not used")

    override fun revokeForUser(
        userId: UserId,
        at: Instant,
        except: SessionId?,
    ): List<SessionId> = error("Not used")
}
