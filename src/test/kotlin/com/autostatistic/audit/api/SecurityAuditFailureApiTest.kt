package com.autostatistic.audit.api

import com.autostatistic.account.api.SessionTestApi
import com.autostatistic.audit.application.AUDIT_STORAGE_FAILURE
import com.autostatistic.audit.application.SecurityAuditRepository
import com.autostatistic.audit.application.UnavailableAuditRepository
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.support.LogCapture
import com.autostatistic.support.MutableClock
import com.autostatistic.support.TestClockConfiguration
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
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
import org.springframework.http.HttpStatus
import org.springframework.test.web.servlet.client.RestTestClient
import java.time.Duration
import java.time.Instant

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(AuditFailureConfiguration::class, TestClockConfiguration::class)
class SecurityAuditFailureApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
    clock: MutableClock,
) : FunSpec({
        test("login and logout complete when audit writes fail") {
            val api = SessionTestApi(client, emails)
            val email = api.register()
            api.confirm(email)

            val captured =
                LogCapture.capture {
                    val token = api.issueToken(email)
                    api.get("/api/v1/account/me", "Bearer $token").status shouldBe HttpStatus.OK
                    api.logout(token).status shouldBe HttpStatus.NO_CONTENT
                    api.get("/api/v1/account/me", "Bearer $token").status shouldBe HttpStatus.UNAUTHORIZED
                }

            captured.result.getOrThrow()
            captured.text shouldContain "Security audit write failed: type=LOGIN, outcome=SUCCESS"
            captured.text shouldContain "Security audit write failed: type=LOGOUT, outcome=SUCCESS"
            captured.text shouldNotContain AUDIT_STORAGE_FAILURE
        }
        test("mass logout remains committed when audit storage fails") {
            val api = SessionTestApi(client, emails)
            val email = api.register()
            api.confirm(email)
            val tokens = List(2) { api.issueToken(email) }

            val captured = LogCapture.capture { api.logoutAll(tokens.first()).status shouldBe HttpStatus.NO_CONTENT }
            captured.result.getOrThrow()
            captured.text shouldContain "Security audit write failed: type=LOGOUT_ALL, outcome=SUCCESS"
            captured.text shouldNotContain AUDIT_STORAGE_FAILURE
            tokens.forEach { api.get("/api/v1/account/me", "Bearer $it").status shouldBe HttpStatus.UNAUTHORIZED }
        }

        test("expiration commits when audit storage fails") {
            val initial = Instant.parse("2026-12-19T12:00:00Z")
            clock.set(initial)
            val api = SessionTestApi(client, emails)
            val email = api.register()
            api.confirm(email)
            val token = api.issueToken(email)
            clock.advance(Duration.ofDays(30))
            val captured =
                LogCapture.capture {
                    api.get("/api/v1/account/me", "Bearer $token").status shouldBe HttpStatus.UNAUTHORIZED
                }
            captured.result.getOrThrow()
            captured.text shouldContain "Security audit write failed: type=SESSION_EXPIRATION, outcome=IDLE_TIMEOUT"
            clock.set(initial)
            api.get("/api/v1/account/me", "Bearer $token").status shouldBe HttpStatus.UNAUTHORIZED
        }
    })

@TestConfiguration(proxyBeanMethods = false)
class AuditFailureConfiguration {
    @Bean
    @Primary
    fun unavailableAuditRepository(): SecurityAuditRepository = UnavailableAuditRepository()
}
