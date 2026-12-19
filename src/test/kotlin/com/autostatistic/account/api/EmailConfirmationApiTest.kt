package com.autostatistic.account.api

import com.autostatistic.account.api.AccountApiExamples.CONFIRMED
import com.autostatistic.account.api.AccountApiExamples.CONFIRM_PATH
import com.autostatistic.account.api.AccountApiExamples.LINK_EXPIRED
import com.autostatistic.account.api.AccountApiExamples.LINK_INVALID
import com.autostatistic.account.api.AccountApiExamples.LINK_USED
import com.autostatistic.account.api.AccountApiExamples.RESEND_ACCEPTED
import com.autostatistic.account.api.AccountApiExamples.RESEND_PATH
import com.autostatistic.account.api.AccountApiExamples.TOKEN_EXAMPLE
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.support.LogCapture
import com.autostatistic.support.MutableClock
import com.autostatistic.support.TestClockConfiguration
import com.autostatistic.support.TestData
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.RestTestClient
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(TestClockConfiguration::class)
class EmailConfirmationApiTest(
    client: RestTestClient,
    jdbc: JdbcClient,
    emails: CapturedEmails,
    clock: MutableClock,
) : FunSpec({
        val api = ConfirmationTestApi(client, jdbc, emails)
        val start = Instant.parse("2026-12-19T12:00:00Z")

        beforeEach { clock.set(start) }

        test("confirms by token and keeps the original confirmation time on repeated use") {
            val email = api.register()
            val token = api.latestToken(email)
            val response = api.confirm(token)
            response.status shouldBe HttpStatus.OK
            response.responseBody shouldBe mapOf("message" to CONFIRMED)
            api.confirmedAt(email) shouldBe start
            clock.advance(Duration.ofSeconds(1))

            val repeated = api.confirm(token)
            repeated.status shouldBe HttpStatus.BAD_REQUEST
            repeated.responseBody?.get("code") shouldBe LINK_USED
            api.confirmedAt(email) shouldBe start
        }

        test("accepts a token before 24h and rejects another at expiry") {
            val email = api.register()
            val expiredEmail = api.register()
            clock.advance(Duration.ofHours(24).minusSeconds(1))
            api.confirm(api.latestToken(email)).status shouldBe HttpStatus.OK

            clock.advance(Duration.ofSeconds(1))
            val expired = api.confirm(api.latestToken(expiredEmail))
            expired.status shouldBe HttpStatus.BAD_REQUEST
            expired.responseBody?.get("code") shouldBe LINK_EXPIRED
            api.confirmedAt(expiredEmail) shouldBe null
        }

        test("rejects unknown and malformed tokens and gives a field error when absent") {
            listOf(TOKEN_EXAMPLE, "abc", "A".repeat(10_000)).forEach {
                val response = api.confirm(it)
                response.status shouldBe HttpStatus.BAD_REQUEST
                response.responseBody?.get("code") shouldBe LINK_INVALID
            }
            listOf(emptyMap(), mapOf("token" to " ")).forEach {
                val response = api.post(CONFIRM_PATH, it)
                response.status shouldBe HttpStatus.BAD_REQUEST
                val body = response.responseBody.shouldNotBeNull()
                body["code"] shouldBe "validation-failed"
                val errors = body["errors"] as List<*>
                errors.map { (it as Map<*, *>)["field"] to it["code"] } shouldBe listOf("token" to "REQUIRED")
            }
        }

        test("resend replaces the link and returns the same reply for unknown and confirmed email") {
            val email = api.register()
            val oldToken = api.latestToken(email)
            val resend = api.resend(email)
            resend.status shouldBe HttpStatus.ACCEPTED
            resend.responseBody shouldBe mapOf("message" to RESEND_ACCEPTED)
            emails.allFor(email).size shouldBe 2
            api.confirm(oldToken).responseBody?.get("code") shouldBe LINK_USED
            api.confirm(api.latestToken(email)).status shouldBe HttpStatus.OK

            val unknown = TestData.uniqueEmail().asEmail()
            for (address in listOf(email, unknown)) {
                val response = api.resend(address)
                response.status shouldBe resend.status
                response.responseBody shouldBe resend.responseBody
            }
            emails.allFor(email).size shouldBe 2
            emails.allFor(unknown).size shouldBe 0
        }

        test("resend rejects an invalid email") {
            val response = api.post(RESEND_PATH, mapOf("email" to "invalid"))
            response.status shouldBe HttpStatus.BAD_REQUEST
            response.responseBody?.get("code") shouldBe "validation-failed"
            val errors = response.responseBody?.get("errors") as List<*>
            errors.map { (it as Map<*, *>)["field"] to it["code"] } shouldBe listOf("email" to "INVALID_FORMAT")
        }

        test("stores hashes and does not log the issued or revoked tokens") {
            val capture =
                LogCapture.capture {
                    val email = api.register()
                    val initial = api.latestToken(email)
                    api.resend(email).status shouldBe HttpStatus.ACCEPTED
                    val replacement = api.latestToken(email)
                    api.confirm(initial).responseBody?.get("code") shouldBe LINK_USED
                    api.confirm(replacement).status shouldBe HttpStatus.OK
                    val tokens = listOf(initial, replacement)
                    api.hashes(email).shouldContainExactlyInAnyOrder(tokens.map { SecretToken(it).hash().value })
                    tokens
                }
            capture.result.getOrThrow().forEach { capture.text shouldNotContain it }
        }

        test("concurrent confirmation consumes the same token only once") {
            val email = api.register()
            val token = api.latestToken(email)
            val replies = parallelRequests { api.confirm(token) }
            replies.map { it.status }.shouldContainExactlyInAnyOrder(HttpStatus.OK, HttpStatus.BAD_REQUEST)
            replies.single { it.status == HttpStatus.BAD_REQUEST }.responseBody?.get("code") shouldBe LINK_USED
        }

        test("concurrent resends leave a single active token") {
            val email = api.register()
            val replies = parallelRequests { api.resend(email) }
            replies.map { it.status } shouldBe listOf(HttpStatus.ACCEPTED, HttpStatus.ACCEPTED)
            api.activeTokens(email) shouldBe 1
            emails.allFor(email).size shouldBe 3
        }
    })

private class ConfirmationTestApi(
    private val client: RestTestClient,
    private val jdbc: JdbcClient,
    private val emails: CapturedEmails,
) {
    private val json = object : ParameterizedTypeReference<Map<String, Any?>>() {}

    fun post(
        path: String,
        request: Any,
    ) = client
        .post()
        .uri(path)
        .contentType(APPLICATION_JSON)
        .body(request)
        .exchange()
        .returnResult(json)

    fun confirm(token: String) = post(CONFIRM_PATH, mapOf("token" to token))

    fun resend(email: EmailAddress) = post(RESEND_PATH, mapOf("email" to email.value))

    fun register(): EmailAddress {
        val email = TestData.uniqueEmail().asEmail()
        val request =
            RegisterRequest(
                email = email.value,
                password = "Длинный пароль с пробелами",
                privacyPolicyAccepted = true,
                personalDataConsent = true,
                privacyPolicyVersionId = "privacy-policy-stub-1",
                consentVersionId = "personal-data-consent-stub-1",
            )
        post("/api/v1/auth/register", request).status shouldBe HttpStatus.ACCEPTED
        return email
    }

    fun latestToken(email: EmailAddress): String =
        emails
            .lastFor(email)
            .shouldNotBeNull()
            .body
            .substringAfter("/confirm-email?token=")
            .substringBefore('\n')

    fun confirmedAt(email: EmailAddress): Instant? =
        jdbc
            .sql("SELECT email_confirmed_at FROM app_user WHERE email = :email")
            .param("email", email.value)
            .query { result, _ -> result.getObject(1, OffsetDateTime::class.java)?.toInstant() }
            .list()
            .single()

    fun hashes(email: EmailAddress): List<String> =
        jdbc
            .sql("SELECT token_hash $TOKEN_QUERY")
            .param("email", email.value)
            .query(String::class.java)
            .list()
            .map { it.shouldNotBeNull() }

    fun activeTokens(email: EmailAddress): Int =
        jdbc
            .sql("SELECT count(*) $TOKEN_QUERY AND used_at IS NULL AND revoked_at IS NULL")
            .param("email", email.value)
            .query(Int::class.java)
            .single()

    private companion object {
        const val TOKEN_QUERY =
            "FROM email_verification_token JOIN app_user ON app_user.id = user_id WHERE email = :email"
    }
}

private fun String.asEmail() = EmailAddress.parse(this).getOrNull().shouldNotBeNull()

private fun <T> parallelRequests(request: () -> T): List<T> {
    val executor = Executors.newFixedThreadPool(2)
    val start = CountDownLatch(1)
    return try {
        val futures =
            List(2) {
                executor.submit<T> {
                    check(start.await(10, SECONDS))
                    request()
                }
            }
        start.countDown()
        futures.map { it.get(20, SECONDS) }
    } finally {
        executor.shutdownNow()
    }
}
