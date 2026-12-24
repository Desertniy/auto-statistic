package com.autostatistic.account.infrastructure

import com.autostatistic.account.domain.SessionPolicy
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.time.Duration

class SessionLifetimeConfigurationTest :
    FunSpec({
        val context =
            ApplicationContextRunner().withUserConfiguration(
                SessionLifetimeConfiguration::class.java,
                SessionLifetimePropertiesTestContext::class.java,
            )

        test("binds the default limits") {
            context.run { app ->
                app.getBean(SessionPolicy::class.java) shouldBe
                    SessionPolicy(Duration.ofDays(30), Duration.ofDays(90), Duration.ofMinutes(15))
            }
        }

        test("binds shorter limits from configuration") {
            context
                .withPropertyValues(
                    "app.auth.session.idle-timeout=3m",
                    "app.auth.session.absolute-timeout=5m",
                    "app.auth.session.access-token-ttl=10s",
                ).run { app ->
                    app.getBean(SessionPolicy::class.java) shouldBe
                        SessionPolicy(Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(10))
                }
        }

        test("fails at startup with inconsistent limits") {
            context.withPropertyValues("app.auth.session.access-token-ttl=91d").run { app ->
                app.startupFailure.shouldNotBeNull().stackTraceToString() shouldContain "Session durations must satisfy"
            }
        }
    })

@TestConfiguration(proxyBeanMethods = false)
@EnableConfigurationProperties(SessionLifetimeProperties::class)
private class SessionLifetimePropertiesTestContext
