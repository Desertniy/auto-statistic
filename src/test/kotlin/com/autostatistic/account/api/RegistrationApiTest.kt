package com.autostatistic.account.api

import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.support.DedicatedPostgresConfiguration
import com.autostatistic.support.LogCapture
import com.autostatistic.support.TestData
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withTests
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.RestTestClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(DedicatedPostgresConfiguration::class)
class RegistrationApiTest(
    client: RestTestClient,
    jdbc: JdbcClient,
    capturedEmails: CapturedEmails,
) : FunSpec({
        val json = object : ParameterizedTypeReference<Map<String, Any?>>() {}

        fun register(request: Any) =
            client
                .post()
                .uri("/api/v1/auth/register")
                .contentType(APPLICATION_JSON)
                .body(request)
                .exchange()
                .returnResult(json)

        beforeSpec {
            jdbc
                .sql(
                    """
                    INSERT INTO legal_document_version (id, type, effective_from, content, stub, published_at)
                    VALUES ('old-privacy', 'PRIVACY_POLICY', DATE '2025-01-01', 'Previous policy', true, now()),
                           ('old-consent', 'PERSONAL_DATA_CONSENT', DATE '2025-01-01', 'Previous consent', true, now())
                    """.trimIndent(),
                ).update()
        }

        test("successful and rejected registration keep the raw password out of app logs and storage") {
            val email = TestData.uniqueEmail()
            val success = validRegistration(email).copy(password = "Новый пароль")
            val rejection =
                validRegistration(
                    TestData.uniqueEmail(),
                ).copy(password = "Отклонённая парольная фраза", personalDataConsent = false)
            val capture = LogCapture.capture { register(success) to register(rejection) }
            val (accepted, rejected) = capture.result.getOrThrow()
            accepted.status shouldBe HttpStatus.ACCEPTED
            rejected.status shouldBe HttpStatus.BAD_REQUEST
            capture.text shouldContain email
            capture.text shouldNotContain success.password.shouldNotBeNull()
            capture.text shouldNotContain rejection.password.shouldNotBeNull()
            val hash =
                jdbc
                    .sql("SELECT password_hash FROM app_user WHERE email = :email")
                    .param("email", email)
                    .query(String::class.java)
                    .single()
            hash shouldStartWith "{argon2id-v1}"
            hash shouldNotContain success.password.shouldNotBeNull()
        }

        test(
            "registration stores the normalized unconfirmed account, consent and token, and uses the same reply for a duplicate",
        ) {
            val email = TestData.uniqueEmail()
            val first = register(validRegistration(email.uppercase().let { "  $it  " }))
            first.status shouldBe HttpStatus.ACCEPTED
            first.responseBody.shouldNotBeNull().keys shouldBe setOf("message")

            val original =
                jdbc
                    .sql("SELECT password_hash, email_confirmed_at, display_name FROM app_user WHERE email = :email")
                    .param("email", email)
                    .query { result, _ -> Triple(result.getString(1), result.getObject(2), result.getString(3)) }
                    .single()
            original.first shouldStartWith "{argon2id-v1}"
            original.second shouldBe null
            original.third shouldBe null
            val consent =
                jdbc
                    .sql(
                        """
                        SELECT privacy_policy_version_id, consent_version_id, host(ip), given_at IS NOT NULL
                        FROM user_consent JOIN app_user ON app_user.id = user_consent.user_id WHERE app_user.email = :email
                        """.trimIndent(),
                    ).param("email", email)
                    .query {
                        result,
                        _,
                        ->
                        listOf(result.getString(1), result.getString(2), result.getString(3), result.getBoolean(4))
                    }.single()
            consent[0] shouldBe "privacy-policy-stub-1"
            consent[1] shouldBe "personal-data-consent-stub-1"
            consent[2].shouldNotBeNull()
            consent[3] shouldBe true
            val address = EmailAddress.parse(email).getOrNull().shouldNotBeNull()
            val body = capturedEmails.lastFor(address).shouldNotBeNull().body
            body shouldContain "/confirm-email?token="
            val token = body.substringAfter("/confirm-email?token=").substringBefore('\n')
            val expectedHash =
                SecretToken
                    .parse(token)
                    .shouldNotBeNull()
                    .hash()
                    .value
            jdbc
                .sql(
                    "SELECT token_hash FROM email_verification_token JOIN app_user ON app_user.id = user_id WHERE app_user.email = :email",
                ).param("email", email)
                .query(String::class.java)
                .single() shouldBe expectedHash

            val duplicate = register(validRegistration(email.uppercase()).copy(password = "Другой пароль для теста"))
            duplicate.status shouldBe HttpStatus.ACCEPTED
            duplicate.responseBody shouldBe first.responseBody
            capturedEmails.allFor(address).map { it.kind.code } shouldBe
                listOf("email-confirmation", "registration-attempt")
            jdbc
                .sql(
                    "SELECT password_hash FROM app_user WHERE email = :email",
                ).param("email", email)
                .query(String::class.java)
                .single() shouldBe original.first
        }

        test(
            "simultaneous registrations with the same normalized email both succeed and only one account gets a token",
        ) {
            val email = TestData.uniqueEmail()
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            Executors.newFixedThreadPool(2).let { executor ->
                try {
                    val results =
                        listOf(email, email.uppercase()).map { address ->
                            executor.submit<HttpStatus> {
                                ready.countDown()
                                check(start.await(10, SECONDS)) { "Concurrent request was not released" }
                                HttpStatus.valueOf(register(validRegistration(address)).status.value())
                            }
                        }
                    ready.await(10, SECONDS) shouldBe true
                    start.countDown()
                    results.map { it.get(20, SECONDS) } shouldBe listOf(HttpStatus.ACCEPTED, HttpStatus.ACCEPTED)
                } finally {
                    executor.shutdownNow()
                }
            }
            jdbc
                .sql("SELECT count(*) FROM app_user WHERE email = :email")
                .param("email", email)
                .query(Int::class.java)
                .single() shouldBe 1
            val address = EmailAddress.parse(email).getOrNull().shouldNotBeNull()
            capturedEmails.allFor(address).map { it.kind.code } shouldContainExactlyInAnyOrder
                listOf("email-confirmation", "registration-attempt")
        }

        test("invalid request fields are returned together") {
            val invalid =
                register(
                    validRegistration(
                        "invalid",
                    ).copy(password = "short", personalDataConsent = false, name = "x".repeat(101)),
                )
            invalid.status shouldBe HttpStatus.BAD_REQUEST
            val errors = invalid.responseBody.shouldNotBeNull()["errors"] as List<*>
            errors.map { (it as Map<*, *>)["code"] } shouldContainExactlyInAnyOrder
                listOf("INVALID_FORMAT", "TOO_SHORT", "CONSENT_REQUIRED", "TOO_LONG")
        }

        context("a single invalid registration field prevents inserting the account") {
            withTests<RejectedField>(
                RejectedField::toString,
                RejectedField("email", "REQUIRED") { it.copy(email = null) },
                RejectedField("email", "INVALID_FORMAT") { it.copy(email = "invalid-${it.email}".replace('@', '#')) },
                RejectedField("email", "TOO_LONG") { it.copy(email = "a".repeat(255) + it.email) },
                RejectedField("password", "REQUIRED") { it.copy(password = null) },
                RejectedField("password", "TOO_SHORT") { it.copy(password = "x".repeat(11)) },
                RejectedField("password", "TOO_LONG") { it.copy(password = "x".repeat(129)) },
                RejectedField("password", "EQUALS_EMAIL") { it.copy(password = it.email?.uppercase()) },
                RejectedField("password", "COMMON_PASSWORD") { it.copy(password = "PASSWORD1234") },
                RejectedField(
                    "personalDataConsent",
                    "CONSENT_REQUIRED",
                    "missing",
                ) { it.copy(personalDataConsent = null) },
                RejectedField(
                    "personalDataConsent",
                    "CONSENT_REQUIRED",
                    "false",
                ) { it.copy(personalDataConsent = false) },
                RejectedField(
                    "privacyPolicyAccepted",
                    "ACCEPTANCE_REQUIRED",
                ) { it.copy(privacyPolicyAccepted = false) },
                RejectedField("privacyPolicyVersionId", "REQUIRED") { it.copy(privacyPolicyVersionId = null) },
                RejectedField("consentVersionId", "REQUIRED") { it.copy(consentVersionId = "   ") },
                RejectedField("privacyPolicyVersionId", "NOT_CURRENT_VERSION", "unknown") {
                    it.copy(privacyPolicyVersionId = "unknown-version")
                },
                RejectedField("privacyPolicyVersionId", "NOT_CURRENT_VERSION", "outdated") {
                    it.copy(privacyPolicyVersionId = "old-privacy")
                },
                RejectedField(
                    "consentVersionId",
                    "NOT_CURRENT_VERSION",
                    "outdated",
                ) { it.copy(consentVersionId = "old-consent") },
            ) { case ->
                val email = TestData.uniqueEmail()
                val request = case.invalid(validRegistration(email))
                val result = register(request.withoutNullFields())
                result.status shouldBe HttpStatus.BAD_REQUEST
                val body = result.responseBody.shouldNotBeNull()
                body["code"] shouldBe "validation-failed"
                val errors = body["errors"] as List<*>
                errors.map { (it as Map<*, *>)["field"] to it["code"] } shouldBe listOf(case.field to case.code)
                jdbc
                    .sql("SELECT count(*) FROM app_user WHERE email IN (:emails)")
                    .param("emails", listOfNotNull(email, request.email))
                    .query(Int::class.java)
                    .single() shouldBe 0
            }
        }
    })

private data class RejectedField(
    val field: String,
    val code: String,
    val scenario: String = "",
    val invalid: (RegisterRequest) -> RegisterRequest,
) {
    override fun toString(): String = listOf(field, code, scenario).filter(String::isNotBlank).joinToString(" ")
}

private fun RegisterRequest.withoutNullFields(): Map<String, Any?> =
    mapOf(
        "email" to email,
        "password" to password,
        "name" to name,
        "personalDataConsent" to personalDataConsent,
        "privacyPolicyAccepted" to privacyPolicyAccepted,
        "privacyPolicyVersionId" to privacyPolicyVersionId,
        "consentVersionId" to consentVersionId,
    ).filterValues { it != null }

private fun validRegistration(email: String): RegisterRequest =
    RegisterRequest(
        email = email,
        password = "Длинный пароль с пробелами",
        privacyPolicyAccepted = true,
        personalDataConsent = true,
        privacyPolicyVersionId = "privacy-policy-stub-1",
        consentVersionId = "personal-data-consent-stub-1",
    )
