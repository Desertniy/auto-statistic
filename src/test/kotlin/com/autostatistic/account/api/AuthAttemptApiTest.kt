package com.autostatistic.account.api

import arrow.core.Either
import com.autostatistic.AutoStatisticApplication
import com.autostatistic.account.application.UserRepository
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
import com.autostatistic.account.infrastructure.AuthAttemptCleanup
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.support.AppRunner
import com.autostatistic.support.DedicatedPostgresConfiguration
import com.autostatistic.support.MutableClock
import com.autostatistic.support.TestData
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.SpringApplication
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.core.ParameterizedTypeReference
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.EntityExchangeResult
import org.springframework.test.web.servlet.client.RestTestClient
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(
    webEnvironment = RANDOM_PORT,
    properties = [
        "app.auth.attempt-limits.login.ip.count=8",
        "app.auth.attempt-limits.register.ip.count=8",
        "app.auth.attempt-limits.resend-confirmation.ip.count=8",
        "app.auth.attempt-limits.forgot-password.ip.count=8",
        "app.auth.attempt-limits.change-password.ip.count=8",
        "app.auth.attempt-limits.lock-timeout=3s",
        "server.forward-headers-strategy=native",
        "server.tomcat.remoteip.internal-proxies=127[.]0[.]0[.]1|0:0:0:0:0:0:0:1",
    ],
)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(DedicatedPostgresConfiguration::class, AttemptTestConfiguration::class)
class AuthAttemptApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
    jdbc: JdbcClient,
    postgres: PostgreSQLContainer,
    queue: RecoveryTestQueue,
    cleanup: AuthAttemptCleanup,
    transactions: TransactionRunner,
) : FunSpec({
        val api = SessionTestApi(client, emails)

        beforeEach {
            attemptClock.set(START)
            queue.clear()
            jdbc.sql("DELETE FROM auth_request_quota").update()
        }

        test("blocks after five failures with the same response for known and unknown accounts, then escalates") {
            val known = api.register().also(api::confirm)
            val unknown = TestData.uniqueEmail()

            repeat(5) {
                val left = client.authPost("login", LoginRequest(known, WRONG_PASSWORD), CLIENT_ONE)
                val right = client.authPost("login", LoginRequest(unknown, WRONG_PASSWORD), CLIENT_TWO)
                left.status shouldBe HttpStatus.UNAUTHORIZED
                left.responseBody shouldBe right.responseBody
            }
            val denied = client.authPost("login", LoginRequest(known, SESSION_TEST_PASSWORD), CLIENT_ONE)
            denied.assertLimited("900")
            val missing = client.authPost("login", LoginRequest(unknown, WRONG_PASSWORD), CLIENT_TWO)
            missing.assertLimited("900")
            denied.responseBody shouldBe missing.responseBody

            val other = api.register().also(api::confirm)
            client.authPost("login", LoginRequest(other, SESSION_TEST_PASSWORD), CLIENT_ONE).status shouldBe
                HttpStatus.OK

            attemptClock.advance(Duration.ofMinutes(15))
            client.authPost("login", LoginRequest(known, SESSION_TEST_PASSWORD), CLIENT_ONE).status shouldBe
                HttpStatus.OK
            repeat(5) {
                client.authPost("login", LoginRequest(known, WRONG_PASSWORD), CLIENT_ONE).status shouldBe
                    HttpStatus.UNAUTHORIZED
            }
            client.authPost("login", LoginRequest(known, SESSION_TEST_PASSWORD), CLIENT_ONE).assertLimited("1800")
            jdbc
                .sql(
                    """
                    SELECT outcome FROM security_audit_event
                    WHERE event_type = 'LOGIN_LOCKOUT' AND ip = CAST(:ip AS inet)
                        AND user_id = (SELECT id FROM app_user WHERE email = :email)
                    """.trimIndent(),
                ).param("ip", CLIENT_ONE)
                .param("email", known)
                .query(String::class.java)
                .list() shouldBe
                listOf("LOCKOUT_STARTED", "LOCKOUT_STARTED")
        }

        test("successful login clears a partial failure series") {
            val email = api.register().also(api::confirm)
            repeat(4) {
                client.authPost("login", LoginRequest(email, WRONG_PASSWORD), CLIENT_ONE).status shouldBe
                    HttpStatus.UNAUTHORIZED
            }
            client.authPost("login", LoginRequest(email, SESSION_TEST_PASSWORD), CLIENT_ONE).status shouldBe
                HttpStatus.OK
            repeat(4) {
                client.authPost("login", LoginRequest(email, WRONG_PASSWORD), CLIENT_TWO).status shouldBe
                    HttpStatus.UNAUTHORIZED
            }
            client.authPost("login", LoginRequest(email, SESSION_TEST_PASSWORD), CLIENT_TWO).status shouldBe
                HttpStatus.OK
        }

        test("limits each of the five routes by source and preserves access from another address") {
            val email = api.register().also(api::confirm)
            val authorization = "Bearer ${api.issueToken(email)}"
            val secondToken = api.issueToken(email)
            for (operation in listOf(
                "login",
                "register",
                "email-confirmation/resend",
                "forgot-password",
                "change-password",
            )) {
                repeat(8) {
                    client.authPost(operation, emptyMap<String, String>(), CLIENT_ONE, authorization).status shouldBe
                        HttpStatus.BAD_REQUEST
                }
                val body = if (operation == "change-password") passwordChange() else emptyMap()
                client.authPost(operation, body, CLIENT_ONE, authorization).assertLimited("900")
                client.authPost(operation, emptyMap<String, String>(), CLIENT_TWO, authorization).status shouldBe
                    HttpStatus.BAD_REQUEST
            }
            api.get("/api/v1/account/me", authorization).status shouldBe HttpStatus.OK
            api.get("/api/v1/account/me", "Bearer $secondToken").status shouldBe HttpStatus.OK
            val change = client.authPost("change-password", passwordChange(), CLIENT_TWO, authorization)
            change.status shouldBe HttpStatus.NO_CONTENT
            api.login(email, REPLACEMENT_PASSWORD).status shouldBe HttpStatus.OK

            jdbc
                .sql(
                    """
                    SELECT count(DISTINCT event_type) FROM security_audit_event
                    WHERE outcome = 'IP_LIMIT_EXCEEDED' AND ip = CAST(:ip AS inet)
                    """.trimIndent(),
                ).param("ip", CLIENT_ONE)
                .query(Int::class.java)
                .single() shouldBe 5
        }

        test("limits email delivery across different sources without disclosing account existence") {
            for (operation in listOf("email-confirmation/resend", "forgot-password")) {
                val known = api.register()
                val unknown = TestData.uniqueEmail()
                val expected = if (operation == "forgot-password") HttpStatus.OK else HttpStatus.ACCEPTED
                repeat(3) {
                    client.authPost(operation, mapOf("email" to known), CLIENT_ONE).status shouldBe expected
                    client.authPost(operation, mapOf("email" to unknown), CLIENT_ONE).status shouldBe expected
                    if (operation == "forgot-password") repeat(2) { queue.take().run() }
                }
                val address = EmailAddress.parse(known).getOrNull().shouldNotBeNull()
                val count = emails.allFor(address).size
                val denied = client.authPost(operation, mapOf("email" to known.uppercase()), CLIENT_TWO)
                val missing = client.authPost(operation, mapOf("email" to unknown), CLIENT_TWO)
                denied.assertLimited("900")
                missing.responseBody shouldBe denied.responseBody
                missing.status shouldBe denied.status
                queue.isEmpty() shouldBe true
                emails.allFor(address).size shouldBe count
                jdbc
                    .sql(
                        """
                        SELECT count(*) FROM security_audit_event
                        WHERE outcome = 'EMAIL_LIMIT_EXCEEDED' AND ip = CAST(:ip AS inet) AND subject_email = :email
                        """.trimIndent(),
                    ).param("ip", CLIENT_TWO)
                    .param("email", known)
                    .query(Int::class.java)
                    .single() shouldBe 1
            }
        }

        test("two independently connected instances share the failure counter and preserve existing sessions") {
            val email = api.register().also(api::confirm)
            val token = api.issueToken(email)
            val app = SpringApplication(AutoStatisticApplication::class.java, AttemptTestConfiguration::class.java)
            app.run(*AppRunner.arguments(postgres, emptyArray())).use { context ->
                val port = context.environment.getRequiredProperty("local.server.port")
                val second = RestTestClient.bindToServer().baseUrl("http://localhost:$port").build()
                val before = jdbc.countSessions(email)
                val executor = Executors.newFixedThreadPool(2)
                try {
                    val calls =
                        (0 until 5).map { index ->
                            Callable {
                                val target = if (index % 2 == 0) client else second
                                target.authPost("login", LoginRequest(email, WRONG_PASSWORD), CLIENT_ONE).status
                            }
                        }
                    executor.invokeAll(calls).map { it.get() } shouldBe List(5) { HttpStatus.UNAUTHORIZED }
                } finally {
                    executor.shutdown()
                }
                second.authPost("login", LoginRequest(email, SESSION_TEST_PASSWORD), CLIENT_TWO).assertLimited("900")
                jdbc.countSessions(email) shouldBe before
                api.get("/api/v1/account/me", "Bearer $token").status shouldBe HttpStatus.OK

                for (validFirst in listOf(true, false)) {
                    val subject = api.register().also(api::confirm)
                    repeat(4) {
                        second.authPost("login", LoginRequest(subject, WRONG_PASSWORD), CLIENT_ONE).status shouldBe
                            HttpStatus.UNAUTHORIZED
                    }
                    val valid = { client.authPost("login", LoginRequest(subject, SESSION_TEST_PASSWORD), CLIENT_ONE) }
                    val invalid = { second.authPost("login", LoginRequest(subject, WRONG_PASSWORD), CLIENT_ONE) }
                    val lock =
                        """
                        SELECT account.id FROM auth_login_attempt attempt
                        JOIN app_user account ON attempt.email = account.email
                        WHERE account.id = :id FOR UPDATE OF attempt
                        """.trimIndent()
                    val id = jdbc.accountId(subject)
                    val (first, next) =
                        if (validFirst) {
                            orderedRequests(transactions, jdbc, lock, id, valid, invalid)
                        } else {
                            orderedRequests(transactions, jdbc, lock, id, invalid, valid)
                        }
                    if (validFirst) {
                        first.status shouldBe HttpStatus.OK
                        next.status shouldBe HttpStatus.UNAUTHORIZED
                        jdbc.countSessions(subject) shouldBe 1
                        jdbc.failureCount(subject) shouldBe 1
                    } else {
                        first.status shouldBe HttpStatus.UNAUTHORIZED
                        next.assertLimited("900")
                        jdbc.countSessions(subject) shouldBe 0
                        jdbc.failureCount(subject) shouldBe 0
                    }
                }

                for (forwarded in listOf(CLIENT_ONE, CLIENT_TWO)) {
                    second.authPost("forgot-password", emptyMap<String, String>(), forwarded).status shouldBe
                        HttpStatus.BAD_REQUEST
                }
                jdbc
                    .sql("SELECT used FROM auth_request_quota WHERE operation = 'FORGOT_PASSWORD' AND scope = 'IP'")
                    .query(Int::class.java)
                    .list() shouldBe listOf(2)
            }
        }

        test("change-password distinguishes failing subject lookup from a missing account") {
            val email = api.register().also(api::confirm)
            val authorization = "Bearer ${api.issueToken(email)}"
            val userId = UserId(jdbc.accountId(email))
            try {
                subjectLookup.set(LookupFault(userId, unavailable = true))
                val unavailable = client.authPost("change-password", passwordChange(), CLIENT_ONE, authorization)
                unavailable.status shouldBe HttpStatus.SERVICE_UNAVAILABLE
                unavailable.responseBody?.get("code") shouldBe "auth-attempt-check-unavailable"
                jdbc.passwordChangeEvents(userId) shouldBe emptyList()

                subjectLookup.set(LookupFault(userId, unavailable = false))
                val missing = client.authPost("change-password", passwordChange(), CLIENT_ONE, authorization)
                missing.status shouldBe HttpStatus.UNAUTHORIZED
                missing.responseBody?.get("code") shouldBe "unauthenticated"
                jdbc.passwordChangeEvents(userId) shouldBe listOf("SESSION_INVALID")
            } finally {
                subjectLookup.set(null)
            }
            api.login(email, SESSION_TEST_PASSWORD).status shouldBe HttpStatus.OK
            api.login(email, REPLACEMENT_PASSWORD).status shouldBe HttpStatus.UNAUTHORIZED
        }

        test("a quota storage timeout gives 503 before submitting a recovery request") {
            val path = "forgot-password"
            client.authPost(path, emptyMap<String, String>(), CLIENT_ONE).status shouldBe HttpStatus.BAD_REQUEST
            transactions.inTransaction<Nothing, Unit> {
                jdbc
                    .sql(
                        """
                        SELECT used FROM auth_request_quota
                        WHERE operation = 'FORGOT_PASSWORD' AND scope = 'IP' AND subject = :ip FOR UPDATE
                        """.trimIndent(),
                    ).param("ip", CLIENT_ONE)
                    .query(Int::class.java)
                    .single() shouldBe 1
                val response = client.authPost(path, mapOf("email" to TestData.uniqueEmail()), CLIENT_ONE)
                response.status shouldBe HttpStatus.SERVICE_UNAVAILABLE
                response.responseBody?.get("code") shouldBe "auth-attempt-check-unavailable"
                queue.isEmpty() shouldBe true
                Either.Right(Unit)
            }
            client.authPost(path, emptyMap<String, String>(), CLIENT_ONE).status shouldBe HttpStatus.BAD_REQUEST
        }

        test("cleanup removes expired quota rows while leaving the active window intact") {
            val path = "forgot-password"
            client.authPost(path, emptyMap<String, String>(), CLIENT_ONE).status shouldBe HttpStatus.BAD_REQUEST
            attemptClock.advance(Duration.ofMinutes(1))
            client.authPost(path, emptyMap<String, String>(), CLIENT_TWO).status shouldBe HttpStatus.BAD_REQUEST
            attemptClock.advance(Duration.ofMinutes(14))
            cleanup.removeExpired()
            jdbc
                .sql("SELECT subject FROM auth_request_quota WHERE operation = 'FORGOT_PASSWORD'")
                .query(String::class.java)
                .list() shouldBe listOf(CLIENT_TWO)
        }
    })

@TestConfiguration(proxyBeanMethods = false)
class AttemptTestConfiguration {
    @Bean
    @Primary
    fun attemptTestClock() = attemptClock

    @Bean
    @Primary
    fun attemptTestRecoveryQueue() = RecoveryTestQueue()

    @Bean
    @Primary
    fun attemptTestUsers(
        @Qualifier("jdbcUserRepository") jdbc: UserRepository,
    ): UserRepository =
        object : UserRepository by jdbc {
            override fun findById(id: UserId): User? {
                val fault = subjectLookup.get()?.takeIf { it.userId == id } ?: return jdbc.findById(id)
                if (fault.unavailable) {
                    throw DataAccessResourceFailureException(
                        "Simulated quota subject lookup failure",
                    )
                }
                return null
            }

            override fun lockById(id: UserId): Boolean =
                subjectLookup.get()?.takeIf { it.userId == id && !it.unavailable } == null && jdbc.lockById(id)
        }
}

private data class LookupFault(
    val userId: UserId,
    val unavailable: Boolean,
)

private val subjectLookup = AtomicReference<LookupFault?>()

private const val CLIENT_ONE = "192.0.2.10"
private const val CLIENT_TWO = "192.0.2.11"
private const val WRONG_PASSWORD = "not-the-test-password"
private const val REPLACEMENT_PASSWORD = "New orchard fence with four colors"
private val START = Instant.parse("2026-03-01T12:00:00Z")
private val attemptClock = MutableClock(START)
private val responseType = object : ParameterizedTypeReference<Map<String, Any?>>() {}

private fun RestTestClient.authPost(
    path: String,
    body: Any,
    source: String,
    authorization: String? = null,
) = post()
    .uri("/api/v1/auth/$path")
    .contentType(APPLICATION_JSON)
    .body(body)
    .header("X-Forwarded-For", source)
    .also { if (authorization != null) it.header(HttpHeaders.AUTHORIZATION, authorization) }
    .exchange()
    .returnResult(responseType)

private fun EntityExchangeResult<Map<String, Any?>>.assertLimited(seconds: String) {
    status shouldBe HttpStatus.TOO_MANY_REQUESTS
    responseHeaders.getFirst(HttpHeaders.RETRY_AFTER) shouldBe seconds
    responseHeaders.cacheControl shouldBe "no-store"
    responseHeaders.contentType shouldBe APPLICATION_PROBLEM_JSON
    responseHeaders[HttpHeaders.SET_COOKIE] shouldBe null
    responseBody?.get("code") shouldBe "too-many-attempts"
}

private fun passwordChange(): Map<String, String> =
    mapOf("currentPassword" to SESSION_TEST_PASSWORD, "newPassword" to REPLACEMENT_PASSWORD)

private fun JdbcClient.accountId(email: String): UUID =
    sql("SELECT id FROM app_user WHERE email = :email").param("email", email).query(UUID::class.java).single()

private fun JdbcClient.failureCount(email: String): Int =
    sql("SELECT cardinality(failed_at) FROM auth_login_attempt WHERE email = :email")
        .param("email", email)
        .query(Int::class.java)
        .single()

private fun JdbcClient.passwordChangeEvents(id: UserId): List<String?> =
    sql("SELECT outcome FROM security_audit_event WHERE user_id = :id AND event_type = 'PASSWORD_CHANGE'")
        .param("id", id.value)
        .query(String::class.java)
        .list()

private fun JdbcClient.countSessions(email: String): Int =
    sql("SELECT count(*) FROM auth_session WHERE user_id = (SELECT id FROM app_user WHERE email = :email)")
        .param("email", email)
        .query(Int::class.java)
        .single()
