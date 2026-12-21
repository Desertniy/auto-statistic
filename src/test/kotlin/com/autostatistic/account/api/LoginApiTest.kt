package com.autostatistic.account.api

import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.domain.SecretToken
import com.autostatistic.support.LogCapture
import com.autostatistic.support.TestData
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.RestTestClient
import kotlin.time.measureTime

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
class LoginApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
    jdbc: JdbcClient,
) : FunSpec({
        val api = SessionTestApi(client, emails)

        test("registers, confirms, logs in with a case-insensitive email and returns only account details") {
            val email = api.register(name = "Иван")
            api.confirm(email)
            val login = api.login(email.uppercase())
            login.status shouldBe HttpStatus.OK
            login.responseHeaders.location shouldBe null
            login.responseBody?.keys shouldBe setOf("accessToken", "tokenType", "sessionId")
            login.responseBody?.get("tokenType") shouldBe "Bearer"

            val token =
                login.responseBody
                    ?.get("accessToken")
                    .shouldNotBeNull()
                    .toString()
            val me = api.get("/api/v1/account/me", "bEaReR $token")
            me.status shouldBe HttpStatus.OK
            me.responseBody shouldBe mapOf("email" to email, "name" to "Иван")
            api.get("/api/v1/unknown", "Bearer $token").status shouldBe HttpStatus.NOT_FOUND
            api.get("/actuator/env", "Bearer $token").status shouldBe HttpStatus.NOT_FOUND

            api.logout(token).status shouldBe HttpStatus.NO_CONTENT
            api.get("/api/v1/account/me", "Bearer $token").status shouldBe HttpStatus.UNAUTHORIZED
        }

        test("rejects unknown email and a wrong password with identical problem details") {
            val email = api.register()
            api.confirm(email)
            val missing = TestData.uniqueEmail()
            val unknown = api.login(missing, "другой пароль")
            val existing = api.login(email, "другой пароль")
            existing.status shouldBe HttpStatus.UNAUTHORIZED
            existing.status shouldBe unknown.status
            existing.responseHeaders.contentType shouldBe unknown.responseHeaders.contentType
            existing.responseBody shouldBe unknown.responseBody
            existing.responseBody?.get("code") shouldBe AccountApiExamples.INVALID_CREDENTIALS
            val samples =
                List(5) {
                    measureTime { api.login(email, "другой пароль").status shouldBe HttpStatus.UNAUTHORIZED } to
                        measureTime { api.login(missing, "другой пароль").status shouldBe HttpStatus.UNAUTHORIZED }
                }
            val knownMedian = samples.map { it.first }.sorted()[2]
            val unknownMedian = samples.map { it.second }.sorted()[2]
            (maxOf(knownMedian, unknownMedian) <= minOf(knownMedian, unknownMedian) * 2) shouldBe true
        }

        test("only a correct password yields confirmation guidance for an unconfirmed account") {
            val email = api.register()
            val refused = api.login(email)
            refused.status shouldBe HttpStatus.FORBIDDEN
            refused.responseBody?.get("code") shouldBe AccountApiExamples.EMAIL_NOT_CONFIRMED
            refused.responseBody?.get("resendConfirmationPath") shouldBe AccountApiExamples.RESEND_PATH
            api.login(email, "другой пароль").responseBody?.get("code") shouldBe AccountApiExamples.INVALID_CREDENTIALS
        }

        test("validates the required login fields and refuses registration without consent") {
            val login = api.post("/api/v1/auth/login", emptyMap<String, String>())
            login.status shouldBe HttpStatus.BAD_REQUEST
            login.responseBody?.get("code") shouldBe "validation-failed"
            val invalid =
                api.post(
                    "/api/v1/auth/register",
                    sessionRegistration(TestData.uniqueEmail(), null).copy(personalDataConsent = false),
                )
            invalid.status shouldBe HttpStatus.BAD_REQUEST
            invalid.responseBody?.get("code") shouldBe "validation-failed"
        }

        test("protects resources and emits an unauthenticated problem for missing and invalid credentials") {
            for (header in listOf(null, "Bearer xyz", "Basic dGVzdA==")) {
                for (response in listOf(
                    api.get("/api/v1/account/me", header),
                    api.post("/api/v1/auth/logout", authorization = header),
                )) {
                    response.status shouldBe HttpStatus.UNAUTHORIZED
                    response.responseHeaders.contentType?.isCompatibleWith(APPLICATION_PROBLEM_JSON) shouldBe true
                    response.responseHeaders.getFirst(HttpHeaders.WWW_AUTHENTICATE) shouldBe "Bearer"
                    response.responseBody?.keys shouldBe setOf("type", "title", "status", "detail", "instance", "code")
                    response.responseBody?.get("code") shouldBe "unauthenticated"
                }
            }
            api.get("/api/v1/unknown").status shouldBe HttpStatus.UNAUTHORIZED
            api.get("/api/v1/account/me?token=irrelevant").responseBody?.get("instance") shouldBe "/api/v1/account/me"
        }

        test("keeps explicitly public routes accessible to anonymous clients and clients with invalid credentials") {
            api.get("/actuator/health", "Bearer xyz").status shouldBe HttpStatus.OK
            api.get("/api/v1/legal-documents/current").status shouldBe HttpStatus.OK
            api.get("/api/v1/legal-documents/privacy-policy-stub-1").status shouldBe HttpStatus.OK
            listOf(
                "/api/v1/auth/register",
                AccountApiExamples.CONFIRM_PATH,
                AccountApiExamples.RESEND_PATH,
                "/api/v1/auth/login",
            ).forEach { path -> api.post(path, emptyMap<String, String>()).status shouldBe HttpStatus.BAD_REQUEST }
        }

        test("logout revokes only the current session and session credentials stay out of logs and storage") {
            val capture =
                LogCapture.capture {
                    val email = api.register()
                    api.confirm(email)
                    val first = api.issueToken(email)
                    val second = api.issueToken(email)
                    val response = api.logout(first)
                    response.status shouldBe HttpStatus.NO_CONTENT
                    response.responseBody shouldBe null
                    api.logout(first).status shouldBe HttpStatus.UNAUTHORIZED
                    api.get("/api/v1/account/me", "Bearer $first").status shouldBe HttpStatus.UNAUTHORIZED
                    api.get("/api/v1/account/me", "Bearer $second").responseBody shouldBe
                        mapOf("email" to email, "name" to null)
                    api.get("/actuator/health", "Bearer $first").status shouldBe HttpStatus.OK
                    val stored =
                        jdbc
                            .sql(
                                """
                                SELECT auth_session_token.token_hash FROM auth_session_token
                                JOIN auth_session ON auth_session.id = session_id
                                JOIN app_user ON app_user.id = user_id WHERE email = :email AND kind = 'ACCESS'
                                """.trimIndent(),
                            ).param("email", email)
                            .query(String::class.java)
                            .list()
                            .toSet()
                    stored shouldBe setOf(SecretToken(first).hash().value, SecretToken(second).hash().value)
                    listOf(first, second)
                }
            capture.result.getOrThrow().forEach { capture.text shouldNotContain it }
        }
    })
