package com.autostatistic.account.api

import arrow.core.Either
import com.autostatistic.mail.application.EmailDeliveryFailed
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.mail.infrastructure.StubEmailSender
import com.autostatistic.shared.application.TransactionRunner
import com.autostatistic.shared.domain.EmailAddress
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(ChangePasswordMailConfiguration::class)
class ChangePasswordApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
    jdbc: JdbcClient,
    transactions: TransactionRunner,
    rejectedRecipients: RejectedPasswordChangeRecipients,
) : FunSpec({
        val api = SessionTestApi(client, emails, "ChangePasswordApiTest")
        val path = "/api/v1/auth/change-password"
        val me = "/api/v1/account/me"
        val replacement = "  Новая парольная фраза 🔑  "

        fun confirmedAccount(): String = api.register().also(api::confirm)

        fun change(
            caller: BrowserCredentials,
            current: String? = SESSION_TEST_PASSWORD,
            next: String? = replacement,
        ) = api.post(path, ChangePasswordRequest(current, next), "Bearer ${caller.access}", caller.refresh)

        fun refresh(device: BrowserCredentials) =
            client
                .post()
                .uri("/api/v1/auth/refresh")
                .header("X-Session-Refresh", "1")
                .cookie(SessionController.REFRESH_COOKIE, device.refresh)
                .exchange()

        test("keeps the active credentials, revokes the second session and changes the login password") {
            val email = confirmedAccount()
            val caller = api.login(email).browserCredentials()
            val otherDevice = api.login(email).browserCredentials()
            val otherAccount = api.login(confirmedAccount()).browserCredentials()
            val changed = change(caller)
            changed.status shouldBe HttpStatus.NO_CONTENT
            changed.responseBody shouldBe null
            changed.responseHeaders.getFirst(HttpHeaders.SET_COOKIE) shouldBe null

            api.get(me, "Bearer ${caller.access}").status shouldBe HttpStatus.OK
            api.get(me, "Bearer ${otherAccount.access}").status shouldBe HttpStatus.OK
            api.get(me, "Bearer ${otherDevice.access}").status shouldBe HttpStatus.UNAUTHORIZED
            refresh(caller)
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.sessionId")
                .isEqualTo(caller.sessionId.toString())
            refresh(otherDevice).expectStatus().isUnauthorized

            val oldLogin = api.login(email)
            oldLogin.status shouldBe HttpStatus.UNAUTHORIZED
            oldLogin.responseBody.shouldNotBeNull()["code"] shouldBe "invalid-credentials"
            val fresh = api.login(email, replacement).browserCredentials()
            api.logoutAll(caller.access).status shouldBe HttpStatus.NO_CONTENT
            api.get(me, "Bearer ${fresh.access}").status shouldBe HttpStatus.UNAUTHORIZED

            val address = EmailAddress.parse(email).getOrNull().shouldNotBeNull()
            val notice = emails.allFor(address).single { it.kind.code == "password-changed" }
            notice.to shouldBe address
            notice.body shouldContain "воспользуйтесь восстановлением пароля"
            notice.body shouldNotContain SESSION_TEST_PASSWORD
            notice.body shouldNotContain replacement
        }

        test("validates fields and audits failures without changing the password or other session") {
            val email = confirmedAccount()
            val caller = api.login(email).browserCredentials()
            val other = api.login(email).browserCredentials()
            val cases =
                listOf(
                    Triple("Неверная парольная фраза", replacement, "currentPassword" to "CURRENT_PASSWORD_INVALID"),
                    Triple(SESSION_TEST_PASSWORD, "🙂".repeat(11), "newPassword" to "TOO_SHORT"),
                    Triple(SESSION_TEST_PASSWORD, "🙂".repeat(129), "newPassword" to "TOO_LONG"),
                    Triple(SESSION_TEST_PASSWORD, email.uppercase(), "newPassword" to "EQUALS_EMAIL"),
                    Triple(SESSION_TEST_PASSWORD, "password1234", "newPassword" to "COMMON_PASSWORD"),
                    Triple(SESSION_TEST_PASSWORD, SESSION_TEST_PASSWORD, "newPassword" to "SAME_AS_CURRENT"),
                )
            cases.forEach { (current, next, expected) ->
                val response = change(caller, current, next)
                response.status shouldBe HttpStatus.BAD_REQUEST
                response.responseBody.shouldNotBeNull()["code"] shouldBe "validation-failed"
                fieldCodes(response.responseBody.shouldNotBeNull()) shouldBe listOf(expected)
                api.get(me, "Bearer ${other.access}").status shouldBe HttpStatus.OK
            }
            val missing = api.post(path, emptyMap<String, String>(), "Bearer ${caller.access}")
            missing.status shouldBe HttpStatus.BAD_REQUEST
            fieldCodes(missing.responseBody.shouldNotBeNull()) shouldBe
                listOf("currentPassword" to "REQUIRED", "newPassword" to "REQUIRED")
            api.login(email).status shouldBe HttpStatus.OK
            refresh(other).expectStatus().isOk
            change(caller).status shouldBe HttpStatus.NO_CONTENT

            val audit =
                jdbc
                    .sql(
                        """
                        SELECT audit.*
                        FROM security_audit_event audit
                        JOIN auth_session session ON session.user_id = audit.user_id
                        WHERE session.id = :id AND event_type = 'PASSWORD_CHANGE'
                        """.trimIndent(),
                    ).param("id", caller.sessionId)
                    .query()
                    .listOfRows()
            audit.map { it["outcome"] }.shouldContainExactlyInAnyOrder(
                listOf("SUCCESS", "INVALID_PASSWORD") + List(6) { "INVALID_INPUT" },
            )
            audit.forEach { event ->
                event["user_agent"] shouldBe "ChangePasswordApiTest"
                event["subject_email"] shouldBe null
                event["revoked_session_count"] shouldBe null
                event["ip"].shouldNotBeNull()
                event.toString() shouldNotContain replacement
                event.toString() shouldNotContain SESSION_TEST_PASSWORD
            }
        }

        test("requires a bearer and valid JSON on the change route") {
            val device = api.login(confirmedAccount()).browserCredentials()
            val unauthenticated = api.post(path, ChangePasswordRequest(SESSION_TEST_PASSWORD, replacement))
            unauthenticated.status shouldBe HttpStatus.UNAUTHORIZED
            unauthenticated.responseHeaders.getFirst(HttpHeaders.WWW_AUTHENTICATE) shouldBe "Bearer"
            val malformed = api.post(path, "{", "Bearer ${device.access}")
            malformed.status shouldBe HttpStatus.BAD_REQUEST
            malformed.responseBody.shouldNotBeNull().containsKey("errors") shouldBe false
            client
                .post()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer ${device.access}")
                .contentType(TEXT_PLAIN)
                .body("body")
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        }

        test("rolls back the password when revocation fails") {
            val email = confirmedAccount()
            val device = api.login(email).browserCredentials()
            val other = api.login(email).browserCredentials()
            jdbc
                .sql(
                    """
                    ALTER TABLE auth_session ADD CONSTRAINT test_password_change_revoke
                    CHECK (id <> '${other.sessionId}' OR revoked_at IS NULL) NOT VALID
                    """.trimIndent(),
                ).update()
            try {
                change(device).status shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                api.login(email).status shouldBe HttpStatus.OK
                api.login(email, replacement).status shouldBe HttpStatus.UNAUTHORIZED
                api.get(me, "Bearer ${other.access}").status shouldBe HttpStatus.OK
                val address = EmailAddress.parse(email).getOrNull().shouldNotBeNull()
                emails.allFor(address).count { it.kind.code == "password-changed" } shouldBe 0
            } finally {
                jdbc.sql("ALTER TABLE auth_session DROP CONSTRAINT test_password_change_revoke").update()
            }
        }

        test("keeps the committed password and revocation when mail delivery returns Left") {
            val email = confirmedAccount()
            val address = EmailAddress.parse(email).getOrNull().shouldNotBeNull()
            val caller = api.login(email).browserCredentials()
            val other = api.login(email).browserCredentials()
            rejectedRecipients.addresses.add(address)
            try {
                change(caller).status shouldBe HttpStatus.NO_CONTENT
                api.login(email, replacement).status shouldBe HttpStatus.OK
                api.get(me, "Bearer ${other.access}").status shouldBe HttpStatus.UNAUTHORIZED
                emails.allFor(address).count { it.kind.code == "password-changed" } shouldBe 0
            } finally {
                rejectedRecipients.addresses.remove(address)
            }
        }

        test("rejects a login whose old password was verified before a concurrent change committed") {
            val email = confirmedAccount()
            val caller = api.login(email).browserCredentials()
            val userId =
                jdbc
                    .sql("SELECT user_id FROM auth_session WHERE id = :id")
                    .param("id", caller.sessionId)
                    .query(UUID::class.java)
                    .single()
            val (changed, racedLogin) =
                orderedRequests(
                    transactions,
                    jdbc,
                    "SELECT id FROM app_user WHERE id = :id FOR NO KEY UPDATE",
                    userId,
                    { change(caller) },
                    { api.login(email) },
                )
            changed.status shouldBe HttpStatus.NO_CONTENT
            racedLogin.status shouldBe HttpStatus.UNAUTHORIZED
            racedLogin.responseBody.shouldNotBeNull()["code"] shouldBe "invalid-credentials"
            api.login(email, replacement).status shouldBe HttpStatus.OK
        }
    })

private fun fieldCodes(body: Map<String, Any?>): List<Pair<Any?, Any?>> =
    (body["errors"] as List<*>).map { error ->
        val fieldError = error as Map<*, *>
        fieldError["field"] to fieldError["code"]
    }

class RejectedPasswordChangeRecipients {
    val addresses = ConcurrentHashMap.newKeySet<EmailAddress>()
}

@TestConfiguration(proxyBeanMethods = false)
class ChangePasswordMailConfiguration {
    @Bean
    fun rejectedPasswordChangeRecipients() = RejectedPasswordChangeRecipients()

    @Bean
    @Primary
    fun conditionalEmailSender(
        stub: StubEmailSender,
        rejected: RejectedPasswordChangeRecipients,
    ): EmailSender =
        EmailSender { message ->
            if (message.kind.code == "password-changed" && message.to in rejected.addresses) {
                Either.Left(EmailDeliveryFailed)
            } else {
                stub.send(message)
            }
        }
}
