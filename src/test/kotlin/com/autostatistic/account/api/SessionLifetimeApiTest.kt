package com.autostatistic.account.api

import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.support.MutableClock
import com.autostatistic.support.TestClockConfiguration
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.EntityExchangeResult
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
class SessionLifetimeApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
    clock: MutableClock,
    jdbc: JdbcClient,
) : FunSpec({
        val start = Instant.parse("2026-12-19T12:00:00Z")
        val api = SessionTestApi(client, emails)
        val session = LifetimeApi(client)

        beforeEach { clock.set(start) }

        fun confirmedAccount(): String {
            val email = api.register()
            api.confirm(email)
            return email
        }

        fun login(): BrowserCredentials = api.login(confirmedAccount()).browserCredentials()

        test("refresh and authorized requests advance idle time without changing the absolute deadline") {
            val initial = login()
            clock.advance(Duration.ofDays(29))
            val refreshed = session.refresh(initial.refresh).browserCredentials()
            clock.advance(Duration.ofMinutes(5))
            api.get(ME_ENDPOINT, "Bearer ${refreshed.access}").status shouldBe HttpStatus.OK

            jdbc
                .sql("SELECT last_activity_at, absolute_expires_at FROM auth_session WHERE id = :id")
                .param("id", initial.sessionId)
                .query { row, _ ->
                    row.getObject("last_activity_at", OffsetDateTime::class.java).toInstant() to
                        row.getObject("absolute_expires_at", OffsetDateTime::class.java).toInstant()
                }.single() shouldBe (clock.instant() to start.plus(Duration.ofDays(90)))

            clock.set(start.plus(Duration.ofDays(30)))
            session.refresh(refreshed.refresh).status shouldBe HttpStatus.OK
        }

        test("the access deadline is inclusive and refresh sends a new pair without authenticating resources") {
            val initial = login()
            clock.advance(Duration.ofMinutes(15).minusSeconds(1))
            api.get(ME_ENDPOINT, "Bearer ${initial.access}").status shouldBe HttpStatus.OK
            clock.advance(Duration.ofSeconds(1))
            api.get(ME_ENDPOINT, "Bearer ${initial.access}").status shouldBe HttpStatus.UNAUTHORIZED
            session.refresh(initial.access).status shouldBe HttpStatus.UNAUTHORIZED
            session.refresh(initial.refresh, confirmation = null).status shouldBe HttpStatus.FORBIDDEN
            session.refresh(initial.refresh, confirmation = "0").status shouldBe HttpStatus.FORBIDDEN
            session.getMeWithCookie(initial.refresh).status shouldBe HttpStatus.UNAUTHORIZED

            val result = session.refresh(initial.refresh)
            result.responseHeaders.cacheControl shouldBe "no-store"
            val cookie = result.responseHeaders.getFirst(HttpHeaders.SET_COOKIE).shouldNotBeNull()
            cookie shouldContain "; Secure"
            cookie shouldContain "; HttpOnly"
            cookie shouldContain "; SameSite=Strict"
            cookie shouldContain "; Path=/"
            cookie shouldNotContain "Domain="
            cookie shouldNotContain initial.refresh
            val refreshed = result.browserCredentials()
            refreshed.sessionId shouldBe initial.sessionId
            api.get(ME_ENDPOINT, "Bearer ${refreshed.access}").status shouldBe HttpStatus.OK
            api.get(ME_ENDPOINT, "Bearer ${initial.access}").status shouldBe HttpStatus.UNAUTHORIZED
            session.audit(jdbc, initial.sessionId) shouldBe emptyList()
        }

        test("idle expiration is terminal at thirty days and audited on first detection only") {
            val initial = login()
            clock.advance(Duration.ofDays(30))
            val results =
                race(
                    { session.refresh(initial.refresh).status },
                    { session.getMeWithBearer(initial.access).status },
                )
            results shouldBe listOf(HttpStatus.UNAUTHORIZED, HttpStatus.UNAUTHORIZED)
            session.refresh(initial.refresh).status shouldBe HttpStatus.UNAUTHORIZED
            val event = session.audit(jdbc, initial.sessionId).single()
            event.outcome shouldBe "IDLE_TIMEOUT"
            event.occurredAt shouldBe clock.instant()
            event.userId.shouldNotBeNull()
            event.subjectEmail shouldBe null
            event.ip shouldBe "127.0.0.1"
            event.userAgent shouldBe TEST_USER_AGENT
            event.toString() shouldNotContain initial.access
            event.toString() shouldNotContain initial.refresh
        }

        test("regular activity cannot extend the absolute lifetime and both credentials expire at its deadline") {
            val initial = login()
            var current = initial
            repeat(3) {
                clock.advance(Duration.ofDays(29))
                current = session.refresh(current.refresh).browserCredentials()
            }
            clock.set(start.plus(Duration.ofDays(90)).minusSeconds(1))
            current = session.refresh(current.refresh).browserCredentials()
            api.get(ME_ENDPOINT, "Bearer ${current.access}").status shouldBe HttpStatus.OK
            clock.advance(Duration.ofSeconds(1))
            api.get(ME_ENDPOINT, "Bearer ${current.access}").status shouldBe HttpStatus.UNAUTHORIZED
            session.refresh(current.refresh).status shouldBe HttpStatus.UNAUTHORIZED
            session.audit(jdbc, initial.sessionId).single().outcome shouldBe "ABSOLUTE_TIMEOUT"
        }

        test("logout clears the corresponding cookie and leaves another session cookie intact") {
            val email = confirmedAccount()
            val first = api.login(email).browserCredentials()
            val second = api.login(email).browserCredentials()

            val unrelatedCookie = session.logout(first.access, second.refresh)
            unrelatedCookie.status shouldBe HttpStatus.NO_CONTENT
            unrelatedCookie.responseHeaders.getFirst(HttpHeaders.SET_COOKIE) shouldBe null
            session.refresh(first.refresh).status shouldBe HttpStatus.UNAUTHORIZED

            val rotated = session.refresh(second.refresh).browserCredentials()
            val logout = session.logout(rotated.access, rotated.refresh)
            logout.status shouldBe HttpStatus.NO_CONTENT
            logout.responseHeaders.getFirst(HttpHeaders.SET_COOKIE).shouldNotBeNull() shouldContain "Max-Age=0"
            session.refresh(rotated.refresh).status shouldBe HttpStatus.UNAUTHORIZED
        }

        test("concurrent rotation issues at most one pair and revokes it on reuse") {
            val initial = login()
            val responses = race({ session.refresh(initial.refresh) }, { session.refresh(initial.refresh) })
            responses.map { it.status }.toSet() shouldBe setOf(HttpStatus.OK, HttpStatus.UNAUTHORIZED)
            val rotated = responses.single { it.status == HttpStatus.OK }.browserCredentials()
            api.get(ME_ENDPOINT, "Bearer ${rotated.access}").status shouldBe HttpStatus.UNAUTHORIZED
            session.refresh(rotated.refresh).status shouldBe HttpStatus.UNAUTHORIZED
            session.audit(jdbc, initial.sessionId).single().outcome shouldBe "REFRESH_REUSED"
        }

        test("logout racing refresh leaves both old and newly issued credentials revoked") {
            val initial = login()
            val refresh = CompletableFuture.supplyAsync { session.refresh(initial.refresh) }
            session.logout(initial.access, initial.refresh).status shouldBe HttpStatus.NO_CONTENT
            val result = refresh.get(15, TimeUnit.SECONDS)
            if (result.status == HttpStatus.OK) {
                val rotated = result.browserCredentials()
                session.refresh(rotated.refresh).status shouldBe HttpStatus.UNAUTHORIZED
            } else {
                result.status shouldBe HttpStatus.UNAUTHORIZED
            }
            api.get(ME_ENDPOINT, "Bearer ${initial.access}").status shouldBe HttpStatus.UNAUTHORIZED
            session.refresh(initial.refresh).status shouldBe HttpStatus.UNAUTHORIZED
        }
    })

private const val ME_ENDPOINT = "/api/v1/account/me"
private const val TEST_USER_AGENT = "SessionLifetimeTest"
private const val TEST_COOKIE = "__Host-autostat-refresh"

private class LifetimeApi(
    private val client: RestTestClient,
) {
    private val json = object : ParameterizedTypeReference<Map<String, Any?>>() {}

    fun refresh(
        token: String,
        confirmation: String? = "1",
    ) = client
        .post()
        .uri("/api/v1/auth/refresh")
        .cookie(TEST_COOKIE, token)
        .header(HttpHeaders.USER_AGENT, TEST_USER_AGENT)
        .also { if (confirmation != null) it.header("X-Session-Refresh", confirmation) }
        .exchange()
        .returnResult(json)

    fun logout(
        access: String,
        refresh: String,
    ) = client
        .post()
        .uri("/api/v1/auth/logout")
        .header(HttpHeaders.AUTHORIZATION, "Bearer $access")
        .cookie(TEST_COOKIE, refresh)
        .exchange()
        .returnResult(json)

    fun getMeWithBearer(token: String) =
        client
            .get()
            .uri(ME_ENDPOINT)
            .header(HttpHeaders.USER_AGENT, TEST_USER_AGENT)
            .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
            .exchange()
            .returnResult(json)

    fun getMeWithCookie(token: String) =
        client
            .get()
            .uri(ME_ENDPOINT)
            .cookie(TEST_COOKIE, token)
            .exchange()
            .returnResult(json)

    fun audit(
        jdbc: JdbcClient,
        id: UUID,
    ): List<SessionAuditRecord> =
        jdbc
            .sql(
                """
                SELECT outcome, occurred_at, security_audit_event.user_id, subject_email, host(ip) AS ip, user_agent
                FROM security_audit_event JOIN auth_session ON auth_session.user_id = security_audit_event.user_id
                WHERE auth_session.id = :id AND event_type IN ('SESSION_EXPIRATION', 'SESSION_REFRESH')
                """.trimIndent(),
            ).param("id", id)
            .query { row, _ ->
                SessionAuditRecord(
                    row.getString("outcome"),
                    row.getObject("occurred_at", OffsetDateTime::class.java).toInstant(),
                    row.getObject("user_id", UUID::class.java),
                    row.getString("subject_email"),
                    row.getString("ip"),
                    row.getString("user_agent"),
                )
            }.list()
}

private data class SessionAuditRecord(
    val outcome: String,
    val occurredAt: Instant,
    val userId: UUID?,
    val subjectEmail: String?,
    val ip: String?,
    val userAgent: String?,
)

internal data class BrowserCredentials(
    val access: String,
    val refresh: String,
    val sessionId: UUID,
)

internal fun EntityExchangeResult<Map<String, Any?>>.browserCredentials(): BrowserCredentials {
    status shouldBe HttpStatus.OK
    val body = responseBody.shouldNotBeNull()
    val setCookie = responseHeaders.getFirst(HttpHeaders.SET_COOKIE).shouldNotBeNull()
    return BrowserCredentials(
        body.getValue("accessToken").toString(),
        setCookie.substringBefore(';').substringAfter('='),
        UUID.fromString(body.getValue("sessionId").toString()),
    )
}

private fun <T> race(
    first: () -> T,
    second: () -> T,
): List<T> {
    val firstResponse = CompletableFuture.supplyAsync(first)
    val secondResponse = CompletableFuture.supplyAsync(second)
    return listOf(firstResponse.get(15, TimeUnit.SECONDS), secondResponse.get(15, TimeUnit.SECONDS))
}
