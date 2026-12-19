package com.autostatistic.audit.api

import com.autostatistic.account.api.SessionTestApi
import com.autostatistic.audit.application.AUDIT_STORAGE_FAILURE
import com.autostatistic.audit.application.SecurityAuditRepository
import com.autostatistic.audit.application.UnavailableAuditRepository
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.support.LogCapture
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

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
@Import(AuditFailureConfiguration::class)
class SecurityAuditFailureApiTest(
    client: RestTestClient,
    emails: CapturedEmails,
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
    })

@TestConfiguration(proxyBeanMethods = false)
class AuditFailureConfiguration {
    @Bean
    @Primary
    fun unavailableAuditRepository(): SecurityAuditRepository = UnavailableAuditRepository()
}
