package com.autostatistic.account.api

import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.support.TestData
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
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
class RegistrationApiTest(
    client: RestTestClient,
    jdbc: JdbcClient,
    capturedEmails: CapturedEmails,
) : FunSpec({
        val json = object : ParameterizedTypeReference<Map<String, Any?>>() {}

        fun register(request: RegisterRequest) =
            client
                .post()
                .uri("/api/v1/auth/register")
                .contentType(APPLICATION_JSON)
                .body(request)
                .exchange()
                .returnResult(json)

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

        test("invalid request fields are returned together and outdated versions prevent inserting the account") {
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

            val email = TestData.uniqueEmail()
            val outdated = register(validRegistration(email).copy(privacyPolicyVersionId = "unknown-version"))
            outdated.status shouldBe HttpStatus.BAD_REQUEST
            outdated.responseBody.toString() shouldContain "NOT_CURRENT_VERSION"
            jdbc
                .sql("SELECT count(*) FROM app_user WHERE email = :email")
                .param("email", email)
                .query(Int::class.java)
                .single() shouldBe 0
        }
    })

private fun validRegistration(email: String): RegisterRequest =
    RegisterRequest(
        email = email,
        password = "Длинный пароль с пробелами",
        privacyPolicyAccepted = true,
        personalDataConsent = true,
        privacyPolicyVersionId = "privacy-policy-stub-1",
        consentVersionId = "personal-data-consent-stub-1",
    )
