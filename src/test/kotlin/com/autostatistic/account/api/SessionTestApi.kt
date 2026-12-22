package com.autostatistic.account.api

import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.support.TestData
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.test.web.servlet.client.RestTestClient

internal class SessionTestApi(
    private val client: RestTestClient,
    private val emails: CapturedEmails,
    private val userAgent: String? = null,
) {
    private val json = object : ParameterizedTypeReference<Map<String, Any?>>() {}

    fun post(
        path: String,
        body: Any? = null,
        authorization: String? = null,
        refreshCookie: String? = null,
    ) = client
        .post()
        .uri(path)
        .also { builder ->
            if (body != null) builder.contentType(APPLICATION_JSON).body(body)
            if (userAgent != null) builder.header(HttpHeaders.USER_AGENT, userAgent)
            if (authorization != null) builder.header(HttpHeaders.AUTHORIZATION, authorization)
            if (refreshCookie != null) builder.cookie(SessionController.REFRESH_COOKIE, refreshCookie)
        }.exchange()
        .returnResult(json)

    fun get(
        path: String,
        authorization: String? = null,
    ) = client
        .get()
        .uri(path)
        .also { builder ->
            if (authorization != null) builder.header(HttpHeaders.AUTHORIZATION, authorization)
        }.exchange()
        .returnResult(json)

    fun register(name: String? = null): String {
        val email = TestData.uniqueEmail()
        post("/api/v1/auth/register", sessionRegistration(email, name)).status shouldBe HttpStatus.ACCEPTED
        return email
    }

    fun confirm(email: String) {
        post(AccountApiExamples.CONFIRM_PATH, mapOf("token" to latestToken(email))).status shouldBe HttpStatus.OK
    }

    fun latestToken(email: String): String {
        val address = EmailAddress.parse(email).getOrNull().shouldNotBeNull()
        return emails
            .lastFor(
                address,
            ).shouldNotBeNull()
            .body
            .substringAfter("/confirm-email?token=")
            .substringBefore('\n')
    }

    fun login(
        email: String,
        password: String = SESSION_TEST_PASSWORD,
    ) = post("/api/v1/auth/login", LoginRequest(email, password))

    fun issueToken(email: String): String {
        val login = login(email)
        login.status shouldBe HttpStatus.OK
        return login.responseBody
            ?.get("accessToken")
            .shouldNotBeNull()
            .toString()
    }

    fun logout(token: String) = post("/api/v1/auth/logout", authorization = "Bearer $token")

    fun logoutAll(
        token: String? = null,
        refreshCookie: String? = null,
    ) = post("/api/v1/auth/logout-all", authorization = token?.let { "Bearer $it" }, refreshCookie = refreshCookie)
}

internal const val SESSION_TEST_PASSWORD = "Длинный пароль с пробелами"

internal fun sessionRegistration(
    email: String,
    name: String?,
): RegisterRequest =
    RegisterRequest(
        email = email,
        password = SESSION_TEST_PASSWORD,
        name = name,
        privacyPolicyAccepted = true,
        personalDataConsent = true,
        privacyPolicyVersionId = "privacy-policy-stub-1",
        consentVersionId = "personal-data-consent-stub-1",
    )
