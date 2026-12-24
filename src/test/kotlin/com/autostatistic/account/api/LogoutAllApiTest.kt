package com.autostatistic.account.api

import arrow.core.Either
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.support.MutableClock
import com.autostatistic.support.TestClockConfiguration
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.RestTestClient
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(TestClockConfiguration::class)
class LogoutAllApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
    clock: MutableClock,
    jdbc: JdbcClient,
    transactions: TransactionRunner,
) : FunSpec({
        val start = Instant.parse("2026-12-22T12:00:00Z")
        val api = SessionTestApi(client, emails, "LogoutAllApiTest")
        val json = object : ParameterizedTypeReference<Map<String, Any?>>() {}
        val me = "/api/v1/account/me"
        beforeEach { clock.set(start) }

        fun confirmedAccount(): String = api.register().also(api::confirm)

        fun refresh(cookie: String) =
            client
                .post()
                .uri("/api/v1/auth/refresh")
                .cookie(SessionController.REFRESH_COOKIE, cookie)
                .header("X-Session-Refresh", "1")
                .exchange()
                .returnResult(json)

        fun auditFor(id: UUID): List<Map<String, Any?>> =
            jdbc
                .sql(
                    """
                    SELECT audit.*
                    FROM security_audit_event audit
                    JOIN auth_session session ON session.user_id = audit.user_id
                    WHERE session.id = :id
                    """.trimIndent(),
                ).param("id", id)
                .query()
                .listOfRows()

        test("revokes and counts one account's sessions while allowing new login") {
            val email = confirmedAccount()
            val devices = List(3) { api.login(email).browserCredentials() }
            val previouslyRevoked = api.login(email).browserCredentials()
            api.logout(previouslyRevoked.access).status shouldBe HttpStatus.NO_CONTENT
            val other = api.login(confirmedAccount()).browserCredentials()

            val response = api.logoutAll(devices.first().access, other.refresh)

            response.status shouldBe HttpStatus.NO_CONTENT
            response.responseBody shouldBe null
            response.responseHeaders.getFirst(HttpHeaders.SET_COOKIE) shouldBe null
            devices.forEach {
                api.get(me, "Bearer ${it.access}").status shouldBe HttpStatus.UNAUTHORIZED
                refresh(it.refresh).status shouldBe HttpStatus.UNAUTHORIZED
            }
            api.get(me, "Bearer ${other.access}").status shouldBe HttpStatus.OK
            refresh(other.refresh).status shouldBe HttpStatus.OK
            val renewed = api.login(email).browserCredentials()
            api.get(me, "Bearer ${renewed.access}").status shouldBe HttpStatus.OK
            refresh(renewed.refresh).status shouldBe HttpStatus.OK

            val rows = auditFor(devices.first().sessionId)
            val event = rows.single { it["event_type"] == "LOGOUT_ALL" }
            event["outcome"] shouldBe "SUCCESS"
            event["revoked_session_count"] shouldBe 3
            event["user_agent"] shouldBe "LogoutAllApiTest"
            event["occurred_at"].shouldNotBeNull()
            event["ip"].shouldNotBeNull()
            event["subject_email"] shouldBe null
            val earlierEvents = rows.filterNot { it["event_type"] == "LOGOUT_ALL" }
            earlierEvents.all { it["revoked_session_count"] == null } shouldBe true
        }

        test("clears the cookie including a consumed refresh from another revoked session") {
            val email = confirmedAccount()
            val caller = api.login(email).browserCredentials()
            val otherDevice = api.login(email).browserCredentials()
            refresh(otherDevice.refresh).status shouldBe HttpStatus.OK

            val response = api.logoutAll(caller.access, otherDevice.refresh)

            response.status shouldBe HttpStatus.NO_CONTENT
            val cookie = response.responseHeaders.getFirst(HttpHeaders.SET_COOKIE).shouldNotBeNull()
            listOf(
                "${SessionController.REFRESH_COOKIE}=;",
                "Max-Age=0",
                "Secure",
                "HttpOnly",
                "SameSite=Strict",
                "Path=/",
            ).forEach { cookie shouldContain it }
        }

        test("requires a valid bearer including when a refresh cookie can still be used") {
            val credentials = api.login(confirmedAccount()).browserCredentials()
            clock.advance(Duration.ofMinutes(15))

            fun assertDenied(
                access: String?,
                cookie: String,
            ) {
                val response = api.logoutAll(access, cookie)
                response.status shouldBe HttpStatus.UNAUTHORIZED
                response.responseBody.shouldNotBeNull()["code"] shouldBe "unauthenticated"
                response.responseHeaders.getFirst(HttpHeaders.WWW_AUTHENTICATE) shouldBe "Bearer"
                response.responseHeaders.getFirst(HttpHeaders.SET_COOKIE) shouldBe null
            }

            listOf(null, "invalid", credentials.access).forEach { assertDenied(it, credentials.refresh) }
            val current = refresh(credentials.refresh).browserCredentials()
            api.logout(current.access).status shouldBe HttpStatus.NO_CONTENT
            assertDenied(current.access, current.refresh)
            auditFor(credentials.sessionId).any { it["event_type"] == "LOGOUT_ALL" } shouldBe false
        }

        test("concurrent logout-all calls record exactly one successful revocation") {
            val email = confirmedAccount()
            val devices = List(2) { api.login(email).browserCredentials() }
            val responses = devices.map { CompletableFuture.supplyAsync { api.logoutAll(it.access).status.value() } }
            responses.map { it.get(15, TimeUnit.SECONDS) }.sorted() shouldBe listOf(204, 401)
            auditFor(devices.first().sessionId)
                .single { it["event_type"] == "LOGOUT_ALL" }["revoked_session_count"] shouldBe 2
        }

        test("an overlapping login is included or remains usable according to account lock order") {
            listOf(true, false).forEach { loginFirst ->
                val email = confirmedAccount()
                val caller = api.login(email).browserCredentials()
                val callerId = caller.sessionId
                val login = { api.login(email).browserCredentials() }
                val logout = { api.logoutAll(caller.access).status }
                val lock =
                    """
                    SELECT account.id FROM app_user account
                    JOIN auth_session session ON session.user_id = account.id
                    WHERE session.id = :id FOR NO KEY UPDATE OF account
                    """.trimIndent()
                val renewed =
                    if (loginFirst) {
                        val (renewed, revoked) = orderedRequests(transactions, jdbc, lock, callerId, login, logout)
                        revoked shouldBe HttpStatus.NO_CONTENT
                        renewed
                    } else {
                        val (revoked, renewed) = orderedRequests(transactions, jdbc, lock, callerId, logout, login)
                        revoked shouldBe HttpStatus.NO_CONTENT
                        renewed
                    }

                api.get(me, "Bearer ${renewed.access}").status shouldBe
                    if (loginFirst) HttpStatus.UNAUTHORIZED else HttpStatus.OK
                auditFor(caller.sessionId).single { it["event_type"] == "LOGOUT_ALL" }["revoked_session_count"] shouldBe
                    if (loginFirst) 2 else 1
            }
        }

        test("overlapping refresh either completes before revocation or sees an already revoked session") {
            listOf(true, false).forEach { refreshFirst ->
                val email = confirmedAccount()
                val caller = api.login(email).browserCredentials()
                val target = api.login(email).browserCredentials()
                val rotate = { refresh(target.refresh) }
                val logout = { api.logoutAll(caller.access).status }
                val lock = "SELECT id FROM auth_session WHERE id = :id FOR UPDATE"
                if (refreshFirst) {
                    val (rotated, revoked) = orderedRequests(transactions, jdbc, lock, target.sessionId, rotate, logout)
                    revoked shouldBe HttpStatus.NO_CONTENT
                    val renewed = rotated.browserCredentials()
                    api.get(me, "Bearer ${renewed.access}").status shouldBe HttpStatus.UNAUTHORIZED
                    refresh(renewed.refresh).status shouldBe HttpStatus.UNAUTHORIZED
                } else {
                    val (revoked, rotated) = orderedRequests(transactions, jdbc, lock, target.sessionId, logout, rotate)
                    revoked shouldBe HttpStatus.NO_CONTENT
                    rotated.status shouldBe HttpStatus.UNAUTHORIZED
                }
            }
        }

        test("audit storage rejects missing or nonpositive logout-all counts and counts on other events") {
            listOf("LOGOUT_ALL" to null, "LOGOUT_ALL" to 0, "LOGIN" to 1).forEach { (type, count) ->
                shouldThrow<DataIntegrityViolationException> {
                    jdbc
                        .sql(
                            """
                            INSERT INTO security_audit_event (id, occurred_at, event_type, outcome, revoked_session_count)
                            VALUES (:id, :at, :type, 'SUCCESS', :count)
                            """.trimIndent(),
                        ).param("id", UUID.randomUUID())
                        .param("at", OffsetDateTime.parse("2026-12-22T12:00:00Z"))
                        .param("type", type)
                        .param("count", count)
                        .update()
                }
            }
        }
    })

internal fun <A, B> orderedRequests(
    transactions: TransactionRunner,
    jdbc: JdbcClient,
    lock: String,
    id: UUID,
    first: () -> A,
    second: () -> B,
): Pair<A, B> {
    val (firstResult, secondResult) =
        transactions
            .inTransaction<Nothing, Pair<CompletableFuture<A>, CompletableFuture<B>>> {
                jdbc
                    .sql(lock)
                    .param("id", id)
                    .query(UUID::class.java)
                    .single()
                val lockHolder = jdbc.sql("SELECT pg_backend_pid()").query(Int::class.java).single()
                val firstResult = CompletableFuture.supplyAsync(first)
                val firstWaiter = waitingOn(jdbc, lockHolder)
                val secondResult = CompletableFuture.supplyAsync(second)
                waitingOn(jdbc, firstWaiter)
                Either.Right(firstResult to secondResult)
            }.getOrNull()
            .shouldNotBeNull()
    return firstResult.get(15, TimeUnit.SECONDS) to secondResult.get(15, TimeUnit.SECONDS)
}

private fun waitingOn(
    jdbc: JdbcClient,
    blocker: Int,
): Int {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
    while (System.nanoTime() < deadline) {
        val waiter =
            jdbc
                .sql("SELECT pid FROM pg_locks WHERE NOT granted AND :blocker = ANY(pg_blocking_pids(pid)) LIMIT 1")
                .param("blocker", blocker)
                .query(Int::class.java)
                .optional()
        if (waiter.isPresent) return waiter.get()
        Thread.sleep(25)
    }
    error("No PostgreSQL transaction waited for backend $blocker")
}
