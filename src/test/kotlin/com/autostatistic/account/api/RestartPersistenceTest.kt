package com.autostatistic.account.api

import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.support.AppRunner
import com.autostatistic.support.LogCapture
import com.autostatistic.support.PostgresContainers
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.client.RestTestClient

class RestartPersistenceTest :
    FunSpec({
        val container = PostgresContainers.newContainer()

        beforeSpec { container.start() }
        afterSpec { container.stop() }

        test("confirmed account and consent persist across restart and no default security password is logged") {
            val capture =
                LogCapture.capture {
                    val email =
                        AppRunner.run(container).use { context ->
                            val api = context.sessionApi()
                            api.register(name = "Иван").also(api::confirm)
                        }
                    AppRunner.run(container).use { context ->
                        val api = context.sessionApi()
                        val profile = api.get("/api/v1/account/me", "Bearer ${api.issueToken(email)}")
                        profile.status shouldBe HttpStatus.OK
                        profile.responseBody shouldBe mapOf("email" to email, "name" to "Иван")

                        val versions =
                            context
                                .getBean(JdbcClient::class.java)
                                .sql(
                                    """
                                    SELECT privacy_policy_version_id, consent_version_id
                                    FROM user_consent JOIN app_user ON app_user.id = user_id WHERE email = :email
                                    """.trimIndent(),
                                ).param("email", email)
                                .query { result, _ -> result.getString(1) to result.getString(2) }
                                .single()
                        versions shouldBe ("privacy-policy-stub-1" to "personal-data-consent-stub-1")
                    }
                }
            capture.result.getOrThrow()
            capture.text.lowercase() shouldNotContain "generated security password"
        }
    })

private fun ConfigurableApplicationContext.sessionApi(): SessionTestApi {
    val port = environment.getRequiredProperty("local.server.port")
    val client = RestTestClient.bindToServer().baseUrl("http://localhost:$port").build()
    return SessionTestApi(client, getBean(CapturedEmails::class.java))
}
