package com.autostatistic.account.api

import com.autostatistic.account.application.PasswordRecoveryDispatcher
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.support.LogCapture
import com.autostatistic.support.MutableClock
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
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.TEXT_PLAIN
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.RestTestClient
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(PasswordRecoveryTestConfiguration::class, PasswordRecoveryFailureConfiguration::class)
class PasswordRecoveryApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
    jdbc: JdbcClient,
    clock: MutableClock,
    queue: RecoveryTestQueue,
    transactions: TransactionRunner,
    failures: PasswordRecoveryFailures,
) : FunSpec({
        val api = SessionTestApi(client, emails, "PasswordRecoveryApiTest")
        val forgot = "/api/v1/auth/forgot-password"
        val reset = "/api/v1/auth/reset-password"
        val replacement = "Новое длинное секретное предложение"
        val lock = "SELECT id FROM app_user WHERE id = :id FOR NO KEY UPDATE"

        fun address(email: String): EmailAddress = EmailAddress.parse(email).getOrNull().shouldNotBeNull()

        fun recoveryMail(email: String) = emails.allFor(address(email)).filter { it.kind.code == "password-reset" }

        fun token(email: String): String =
            recoveryMail(email)
                .last()
                .body
                .substringAfter("/reset-password#token=")
                .substringBefore('\n')

        fun request(email: String) = api.post(forgot, mapOf("email" to email))

        fun change(
            token: String,
            password: String = replacement,
        ) = api.post(reset, mapOf("token" to token, "newPassword" to password))

        fun issue(email: String): String {
            request(email).status shouldBe HttpStatus.OK
            queue.take().run()
            return token(email)
        }

        fun userId(email: String): UUID =
            jdbc
                .sql("SELECT id FROM app_user WHERE email = :email")
                .param("email", email)
                .query(UUID::class.java)
                .single()

        fun assertRevoked(device: BrowserCredentials) {
            api.get("/api/v1/account/me", "Bearer ${device.access}").status shouldBe HttpStatus.UNAUTHORIZED
            client
                .post()
                .uri("/api/v1/auth/refresh")
                .header("X-Session-Refresh", "1")
                .cookie(SessionController.REFRESH_COOKIE, device.refresh)
                .exchange()
                .returnResult(String::class.java)
                .status shouldBe HttpStatus.UNAUTHORIZED
        }

        beforeEach {
            clock.set(Instant.parse("2026-01-01T12:00:00Z"))
            queue.clear()
        }

        test("accepts known and unknown emails equally before working and mails only the known address") {
            val email = api.register()
            val unknown = TestData.uniqueEmail()
            val knownResponse = request(email.uppercase())
            val unknownResponse = request(unknown)
            knownResponse.status shouldBe HttpStatus.OK
            unknownResponse.status shouldBe knownResponse.status
            unknownResponse.responseBody shouldBe knownResponse.responseBody
            recoveryMail(email).size shouldBe 0

            queue.take().run()
            queue.take().run()
            recoveryMail(email).size shouldBe 1
            recoveryMail(unknown).size shouldBe 0
            SecretToken.parse(token(email)).shouldNotBeNull()
            jdbc
                .sql(
                    "SELECT outcome FROM security_audit_event WHERE subject_email = :email AND event_type = 'PASSWORD_RESET_REQUEST'",
                ).param("email", unknown)
                .query(String::class.java)
                .single() shouldBe "UNKNOWN_EMAIL"
        }

        test(
            "changes the password, revokes access and refresh on every device, consumes the token and audits without secrets",
        ) {
            val email = api.register().also(api::confirm)
            val first = api.login(email).browserCredentials()
            val second = api.login(email).browserCredentials()
            val id = userId(email)
            val logs =
                LogCapture.capture {
                    val raw = issue(email)
                    val hash = SecretToken(raw).hash().value
                    val persisted =
                        jdbc
                            .sql("SELECT token_hash FROM password_reset_token WHERE user_id = :id")
                            .param("id", id)
                            .query(String::class.java)
                            .single()
                    persisted shouldBe hash
                    val changed = change(raw)
                    changed.status shouldBe HttpStatus.NO_CONTENT
                    changed.responseBody shouldBe null
                    changed.responseHeaders.getFirst(HttpHeaders.SET_COOKIE) shouldBe null
                    change(raw).responseBody.shouldNotBeNull()["code"] shouldBe "link-invalid"
                    raw
                }
            val raw = logs.result.getOrThrow()
            logs.text shouldNotContain raw
            logs.text shouldNotContain replacement
            logs.text shouldNotContain SecretToken(raw).hash().value
            assertRevoked(first)
            assertRevoked(second)
            api.login(email).responseBody.shouldNotBeNull()["code"] shouldBe "invalid-credentials"
            api.login(email, replacement).status shouldBe HttpStatus.OK
            emails.allFor(address(email)).count { it.kind.code == "password-changed" } shouldBe 1

            val audit =
                jdbc
                    .sql(
                        """
                        SELECT * FROM security_audit_event
                        WHERE user_id = :id AND event_type IN ('PASSWORD_RESET_REQUEST', 'PASSWORD_RESET')
                        """.trimIndent(),
                    ).param("id", id)
                    .query()
                    .listOfRows()
            audit.map { it["event_type"] to it["outcome"] }.shouldContainExactlyInAnyOrder(
                listOf("PASSWORD_RESET_REQUEST" to "SUCCESS", "PASSWORD_RESET" to "SUCCESS"),
            )
            audit.forEach { row ->
                row["user_agent"] shouldBe "PasswordRecoveryApiTest"
                row.toString() shouldNotContain raw
                row.toString() shouldNotContain replacement
            }
        }

        test("rejects links at exactly one hour and preserves the old password") {
            val email = api.register().also(api::confirm)
            val token = issue(email)
            clock.advance(Duration.ofHours(1))

            change(token).responseBody.shouldNotBeNull()["code"] shouldBe "link-expired"
            api.login(email).status shouldBe HttpStatus.OK
            api.login(email, replacement).status shouldBe HttpStatus.UNAUTHORIZED
        }

        test("supersedes earlier links and retains the latest one after invalid passwords") {
            val email = api.register()
            val old = issue(email)
            val latest = issue(email)
            change(old).responseBody.shouldNotBeNull()["code"] shouldBe "link-invalid"
            val violations =
                mapOf(
                    "" to "REQUIRED",
                    "short" to "TOO_SHORT",
                    "🙂".repeat(129) to "TOO_LONG",
                    email.uppercase() to "EQUALS_EMAIL",
                    "password1234" to "COMMON_PASSWORD",
                    SESSION_TEST_PASSWORD to "SAME_AS_CURRENT",
                )
            violations.forEach { (password, code) ->
                val response = change(latest, password)
                response.status shouldBe HttpStatus.BAD_REQUEST
                val body = response.responseBody.shouldNotBeNull()
                body["code"] shouldBe "validation-failed"
                val error = (body["errors"] as List<*>).single() as Map<*, *>
                error["field"] shouldBe "newPassword"
                error["code"] shouldBe code
            }
            change(latest).status shouldBe HttpStatus.NO_CONTENT
        }

        test("confirms an unverified account on reset and keeps token purposes distinct") {
            val email = api.register()
            val confirmation = api.latestToken(email)
            val resetToken = issue(email)
            change(confirmation).responseBody.shouldNotBeNull()["code"] shouldBe "link-invalid"
            api.post(AccountApiExamples.CONFIRM_PATH, mapOf("token" to resetToken)).status shouldBe
                HttpStatus.BAD_REQUEST
            change(resetToken).status shouldBe HttpStatus.NO_CONTENT
            api
                .post(AccountApiExamples.CONFIRM_PATH, mapOf("token" to confirmation))
                .responseBody
                .shouldNotBeNull()["code"] shouldBe AccountApiExamples.LINK_USED
            api.login(email, replacement).status shouldBe HttpStatus.OK
        }

        test("returns expected errors for input, content type, other methods and full queue") {
            request("not-email").responseBody.shouldNotBeNull()["code"] shouldBe "validation-failed"
            change("not-a-token").responseBody.shouldNotBeNull()["code"] shouldBe "link-invalid"
            listOf(forgot, reset).forEach { path ->
                api.get(path).status shouldBe HttpStatus.UNAUTHORIZED
                api.post(path, "{").status shouldBe HttpStatus.BAD_REQUEST
                client
                    .post()
                    .uri(path)
                    .contentType(TEXT_PLAIN)
                    .body("plain")
                    .exchange()
                    .returnResult(String::class.java)
                    .status shouldBe HttpStatus.UNSUPPORTED_MEDIA_TYPE
            }
            val email = api.register()
            queue.rejected.set(true)
            val known = request(email)
            val unknown = request(TestData.uniqueEmail())
            known.status shouldBe HttpStatus.SERVICE_UNAVAILABLE
            known.responseBody.shouldNotBeNull()["code"] shouldBe "password-recovery-unavailable"
            unknown.responseBody shouldBe known.responseBody
            recoveryMail(email).size shouldBe 0
            queue.isEmpty() shouldBe true
        }

        test("rolls back password, confirmation, token and revocations when session persistence fails") {
            val email = api.register()
            val id = userId(email)
            val confirmation = api.latestToken(email)
            val resetToken = issue(email)
            failures.revocationUsers.add(id)
            try {
                change(resetToken).status shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                api.login(email, replacement).status shouldBe HttpStatus.UNAUTHORIZED
                api.post(AccountApiExamples.CONFIRM_PATH, mapOf("token" to confirmation)).status shouldBe HttpStatus.OK
                api.login(email).status shouldBe HttpStatus.OK
                emails.allFor(address(email)).count { it.kind.code == "password-changed" } shouldBe 0
            } finally {
                failures.revocationUsers.remove(id)
            }
            change(resetToken).status shouldBe HttpStatus.NO_CONTENT
        }

        test("leaves a session active on rollback and handles audit and mail failures after commit") {
            val email = api.register().also(api::confirm)
            val device = api.login(email).browserCredentials()
            val id = userId(email)
            val recipient = address(email)
            failures.auditUsers.add(id)
            try {
                val resetToken = issue(email)
                failures.revocationUsers.add(id)
                try {
                    change(resetToken).status shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                    api.get("/api/v1/account/me", "Bearer ${device.access}").status shouldBe HttpStatus.OK
                } finally {
                    failures.revocationUsers.remove(id)
                }
                failures.mailRecipients.add(recipient)

                change(resetToken).status shouldBe HttpStatus.NO_CONTENT
                assertRevoked(device)
                api.login(email, replacement).status shouldBe HttpStatus.OK
                emails.allFor(recipient).count { it.kind.code == "password-changed" } shouldBe 0
                request(email).status shouldBe HttpStatus.OK
                queue.take().run()
                recoveryMail(email).size shouldBe 1
            } finally {
                failures.auditUsers.remove(id)
                failures.mailRecipients.remove(recipient)
            }
        }

        test("serializes concurrent resets and rejects an old login waiting for the account lock") {
            val email = api.register().also(api::confirm)
            val firstToken = issue(email)
            val (changed, racedLogin) =
                orderedRequests(transactions, jdbc, lock, userId(email), { change(firstToken) }, { api.login(email) })
            changed.status shouldBe HttpStatus.NO_CONTENT
            racedLogin.responseBody.shouldNotBeNull()["code"] shouldBe "invalid-credentials"

            val latest = issue(email)
            val (first, second) =
                orderedRequests(
                    transactions,
                    jdbc,
                    lock,
                    userId(email),
                    { change(latest, SESSION_TEST_PASSWORD) },
                    { change(latest, SESSION_TEST_PASSWORD) },
                )
            first.status shouldBe HttpStatus.NO_CONTENT
            second.responseBody.shouldNotBeNull()["code"] shouldBe "link-invalid"
        }

        test("rechecks the token after a replacement queued ahead of the reset acquires the account lock") {
            val email = api.register().also(api::confirm)
            val old = issue(email)
            request(email).status shouldBe HttpStatus.OK
            val job = queue.take()

            val (_, stale) = orderedRequests(transactions, jdbc, lock, userId(email), job::run, { change(old) })

            stale.responseBody.shouldNotBeNull()["code"] shouldBe "link-invalid"
            change(token(email)).status shouldBe HttpStatus.NO_CONTENT
        }
    })

class RecoveryTestQueue : PasswordRecoveryDispatcher {
    private val pending = LinkedBlockingQueue<Runnable>()
    val rejected = AtomicBoolean()

    override fun accept(task: Runnable): Boolean = !rejected.get() && pending.offer(task)

    fun take(): Runnable = checkNotNull(pending.poll(5, TimeUnit.SECONDS))

    fun isEmpty(): Boolean = pending.isEmpty()

    fun clear() {
        pending.clear()
        rejected.set(false)
    }
}

@TestConfiguration(proxyBeanMethods = false)
class PasswordRecoveryTestConfiguration {
    @Bean
    @Primary
    fun recoveryTestQueue() = RecoveryTestQueue()

    @Bean
    @Primary
    fun recoveryTestClock() = MutableClock(Instant.parse("2026-01-01T12:00:00Z"))
}
