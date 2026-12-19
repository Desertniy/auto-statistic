package com.autostatistic.audit.api

import com.autostatistic.account.api.AccountApiExamples
import com.autostatistic.account.api.SessionTestApi
import com.autostatistic.account.api.sessionRegistration
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.support.MutableClock
import com.autostatistic.support.TestClockConfiguration
import com.autostatistic.support.TestData
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.RestTestClient
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(TestClockConfiguration::class)
class SecurityAuditFlowTest(
    client: RestTestClient,
    emails: CapturedEmails,
    clock: MutableClock,
    jdbc: JdbcClient,
    @Qualifier("requestMappingHandlerMapping") mappings: RequestMappingHandlerMapping,
) : FunSpec({
        val start = Instant.parse("2026-12-19T12:00:00Z")
        beforeEach { clock.set(start) }
        afterEach { clock.set(start) }

        test("the registration-to-logout flow audits all outcomes with request metadata and without credentials") {
            val userAgent = "Audit integration test ${UUID.randomUUID()}"
            val api = SessionTestApi(client, emails, userAgent)
            val initialTime = clock.instant()
            val email = api.register()
            val registration = sessionRegistration(email, null)
            val initialToken = api.latestToken(email)
            val unknownEmail = TestData.uniqueEmail().uppercase()
            val wrongPassword = "another password unique to this test"
            api.post("/api/v1/auth/register", registration).status shouldBe HttpStatus.ACCEPTED
            api.login(email).status shouldBe HttpStatus.FORBIDDEN
            api.login(email, wrongPassword).status shouldBe HttpStatus.UNAUTHORIZED
            api.login("  $unknownEmail  ", wrongPassword).status shouldBe HttpStatus.UNAUTHORIZED

            clock.advance(Duration.ofDays(2))
            api.post(AccountApiExamples.CONFIRM_PATH, mapOf("token" to initialToken)).responseBody?.get("code") shouldBe
                AccountApiExamples.LINK_EXPIRED
            api.post(AccountApiExamples.RESEND_PATH, mapOf("email" to email)).status shouldBe HttpStatus.ACCEPTED
            val replacementToken = api.latestToken(email)
            api.confirm(email)
            api
                .post(AccountApiExamples.CONFIRM_PATH, mapOf("token" to replacementToken))
                .responseBody
                ?.get("code") shouldBe AccountApiExamples.LINK_USED
            api.post(AccountApiExamples.CONFIRM_PATH, mapOf("token" to "invalid")).responseBody?.get("code") shouldBe
                AccountApiExamples.LINK_INVALID
            api.post(AccountApiExamples.RESEND_PATH, mapOf("email" to email)).status shouldBe HttpStatus.ACCEPTED
            api
                .post(AccountApiExamples.RESEND_PATH, mapOf("email" to "  $unknownEmail  "))
                .status shouldBe HttpStatus.ACCEPTED

            val token = api.issueToken(email)
            api.get("/api/v1/account/me", "Bearer $token").status shouldBe HttpStatus.OK
            api.logout(token).status shouldBe HttpStatus.NO_CONTENT
            api.logout(token).status shouldBe HttpStatus.UNAUTHORIZED
            api.post("/api/v1/auth/login", emptyMap<String, String>()).status shouldBe HttpStatus.BAD_REQUEST

            val userId =
                jdbc
                    .sql("SELECT id FROM app_user WHERE email = :email")
                    .param("email", email)
                    .query(UUID::class.java)
                    .single()
            val rows = auditRows(jdbc, userAgent)
            rows.map(AuditRow::identity).shouldContainExactlyInAnyOrder(
                AuditIdentity("REGISTRATION", "SUCCESS", userId),
                AuditIdentity("REGISTRATION", "EMAIL_ALREADY_REGISTERED", userId),
                AuditIdentity("EMAIL_CONFIRMATION", "SUCCESS", userId),
                AuditIdentity("EMAIL_CONFIRMATION", "INVALID_TOKEN"),
                AuditIdentity("EMAIL_CONFIRMATION", "TOKEN_ALREADY_USED", userId),
                AuditIdentity("EMAIL_CONFIRMATION", "TOKEN_EXPIRED", userId),
                AuditIdentity("EMAIL_CONFIRMATION_RESEND", "SENT", userId),
                AuditIdentity("EMAIL_CONFIRMATION_RESEND", "SKIPPED_ALREADY_CONFIRMED", userId),
                AuditIdentity("EMAIL_CONFIRMATION_RESEND", "SKIPPED_UNKNOWN_EMAIL", subject = unknownEmail),
                AuditIdentity("LOGIN", "SUCCESS", userId),
                AuditIdentity("LOGIN", "INVALID_PASSWORD", userId),
                AuditIdentity("LOGIN", "EMAIL_NOT_CONFIRMED", userId),
                AuditIdentity("LOGIN", "UNKNOWN_EMAIL", subject = unknownEmail),
                AuditIdentity("LOGOUT", "SUCCESS", userId),
            )
            rows.map(AuditRow::at).toSet() shouldBe setOf(initialTime, clock.instant())
            rows.map(AuditRow::ip).toSet() shouldBe setOf("127.0.0.1")
            rows.map(AuditRow::userAgent).toSet() shouldBe setOf(userAgent)

            listOf(registration.password, wrongPassword, initialToken, replacementToken, token)
                .filterNotNull()
                .forEach { secret -> rows.joinToString { it.storedValues } shouldNotContain secret }
        }

        test("authenticated callers have no audit routes and PostgreSQL prevents updates") {
            val api = SessionTestApi(client, emails)
            val email = api.register()
            api.confirm(email)
            val token = api.issueToken(email)
            mappings.handlerMethods.keys
                .flatMap { it.patternValues }
                .none { it.contains("audit", true) } shouldBe true
            val methods = listOf(HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)
            for (path in listOf("/api/v1/audit", "/api/v1/security-audit")) {
                for (method in methods) {
                    val status =
                        client
                            .method(method)
                            .uri(path)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                            .exchange()
                            .returnResult(String::class.java)
                            .status
                    (status == HttpStatus.NOT_FOUND || status == HttpStatus.METHOD_NOT_ALLOWED) shouldBe true
                }
            }

            val failure =
                shouldThrow<DataAccessException> {
                    jdbc
                        .sql(
                            """
                            UPDATE security_audit_event SET outcome = 'CHANGED'
                            WHERE user_id = (SELECT id FROM app_user WHERE email = :email)
                            """.trimIndent(),
                        ).param("email", email)
                        .update()
                }
            failure.message.orEmpty() shouldContain "security_audit_event is append-only"
        }
    })

private data class AuditIdentity(
    val type: String,
    val outcome: String,
    val userId: UUID? = null,
    val subject: String? = null,
)

private data class AuditRow(
    val identity: AuditIdentity,
    val at: Instant,
    val ip: String?,
    val userAgent: String?,
    val storedValues: String,
)

private fun auditRows(
    jdbc: JdbcClient,
    userAgent: String,
): List<AuditRow> =
    jdbc
        .sql(
            """
            SELECT event_type, outcome, user_id, subject_email, occurred_at,
                   host(ip) AS ip, user_agent, to_jsonb(event)::text AS stored_values
            FROM security_audit_event event
            WHERE user_agent = :userAgent
            """.trimIndent(),
        ).param("userAgent", userAgent)
        .query { result, _ ->
            AuditRow(
                AuditIdentity(
                    result.getString("event_type"),
                    result.getString("outcome"),
                    result.getObject("user_id", UUID::class.java),
                    result.getString("subject_email"),
                ),
                result.getObject("occurred_at", OffsetDateTime::class.java).toInstant(),
                result.getString("ip"),
                result.getString("user_agent"),
                result.getString("stored_values"),
            )
        }.list()
