package com.autostatistic.mail.infrastructure

import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.infrastructure.WebConfiguration
import com.autostatistic.shared.infrastructure.WebLinks
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.env.SystemEnvironmentPropertySource
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl

// AC-1, AC-2, AC-5: параметры задаются переменными окружения (имена из README), режимы и их граничные значения.
class MailEnvironmentConfigurationTest :
    FunSpec({
        val runner =
            ApplicationContextRunner()
                .withUserConfiguration(MailConfiguration::class.java, WebConfiguration::class.java)
                .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration::class.java))

        /** Переменные окружения: источник с именем `*-systemEnvironment` получает ту же relaxed-привязку, что и реальное окружение. */
        fun ApplicationContextRunner.withEnvironment(vararg variables: Pair<String, String>): ApplicationContextRunner =
            withInitializer { context ->
                context.environment.propertySources.addFirst(
                    SystemEnvironmentPropertySource("test-systemEnvironment", mapOf<String, Any>(*variables)),
                )
            }

        fun startupFailureMessages(context: AssertableApplicationContext): String =
            generateSequence(context.startupFailure.shouldNotBeNull()) { it.cause }
                .joinToString("\n") { it.message.orEmpty() }

        test("AC-1: sender, web base URL and SMTP transport are taken from the documented environment variables") {
            runner
                .withEnvironment(
                    "APP_WEB_BASE_URL" to "https://web.example.org/app",
                    "APP_MAIL_FROM_ADDRESS" to "noreply@example.org",
                    "APP_MAIL_FROM_NAME" to "Авто-статистика",
                    "SPRING_MAIL_HOST" to "smtp.example.org",
                    "SPRING_MAIL_PORT" to "2525",
                    "SPRING_MAIL_USERNAME" to "smtp-user",
                    "SPRING_MAIL_PASSWORD" to "smtp-secret",
                ).run { context ->
                    context.startupFailure.shouldBeNull()
                    context.getBean(EmailSender::class.java).shouldBeInstanceOf<SmtpEmailSender>()
                    val transport = context.getBean(JavaMailSender::class.java).shouldBeInstanceOf<JavaMailSenderImpl>()
                    transport.host shouldBe "smtp.example.org"
                    transport.port shouldBe 2525
                    transport.username shouldBe "smtp-user"
                    transport.password shouldBe "smtp-secret"
                    val mail = context.getBean(AppMailProperties::class.java)
                    mail.sender.toString() shouldBe "noreply@example.org"
                    mail.fromName shouldBe "Авто-статистика"
                    context.getBean(WebLinks::class.java).link("/x") shouldBe "https://web.example.org/app/x"
                }
        }

        test("AC-2: APP_MAIL_MODE=stub selects the stub even when an SMTP host is configured") {
            runner
                .withEnvironment(
                    "APP_MAIL_MODE" to "stub",
                    "APP_WEB_BASE_URL" to "http://localhost:3000",
                    "SPRING_MAIL_HOST" to "smtp.example.org",
                ).run { context ->
                    context.startupFailure.shouldBeNull()
                    context
                        .getBeansOfType(
                            EmailSender::class.java,
                        ).values
                        .single()
                        .shouldBeInstanceOf<StubEmailSender>()
                }
        }

        context("mode value") {
            test("is case-insensitive: STUB selects the stub") {
                runner
                    .withPropertyValues("app.mail.mode=STUB", "app.web.base-url=http://localhost:3000")
                    .run { context ->
                        context.startupFailure.shouldBeNull()
                        context.getBean(EmailSender::class.java).shouldBeInstanceOf<StubEmailSender>()
                    }
            }

            test("is case-insensitive: SMTP still requires the sender address") {
                runner
                    .withPropertyValues(
                        "app.mail.mode=SMTP",
                        "app.web.base-url=https://a.example.org",
                        "spring.mail.host=h",
                    ).run { context -> startupFailureMessages(context) shouldContain "app.mail.from-address" }
            }

            test("an unknown mode fails the startup naming app.mail.mode") {
                runner
                    .withPropertyValues("app.mail.mode=mock", "app.web.base-url=https://a.example.org")
                    .run { context -> startupFailureMessages(context) shouldContain "app.mail.mode" }
            }

            // Замечание QA T03 З-1, F-002/T04 AC-9: пустое значение — режим по умолчанию (smtp), как у AppMailProperties.
            test("a blank mode does not start the application without an email sender") {
                runner
                    .withPropertyValues(
                        "app.mail.mode=",
                        "app.web.base-url=https://a.example.org",
                        "app.mail.from-address=noreply@example.org",
                        "spring.mail.host=h",
                    ).run { context ->
                        context.startupFailure.shouldBeNull()
                        context
                            .getBeansOfType(EmailSender::class.java)
                            .values
                            .single()
                            .shouldBeInstanceOf<SmtpEmailSender>()
                        context.getBean(AppMailProperties::class.java).mode shouldBe MailMode.SMTP
                    }
            }

            test("AC-9: a blank APP_MAIL_MODE selects the default smtp sender") {
                runner
                    .withEnvironment(
                        "APP_MAIL_MODE" to "",
                        "APP_WEB_BASE_URL" to "https://a.example.org",
                        "APP_MAIL_FROM_ADDRESS" to "noreply@example.org",
                        "SPRING_MAIL_HOST" to "h",
                    ).run { context ->
                        context.startupFailure.shouldBeNull()
                        context
                            .getBeansOfType(EmailSender::class.java)
                            .values
                            .single()
                            .shouldBeInstanceOf<SmtpEmailSender>()
                    }
            }

            test("AC-9: a whitespace-only APP_MAIL_MODE selects the default smtp sender") {
                // Окружение, а не withPropertyValues: значение передаётся как есть, без обрезки пробелов.
                runner
                    .withEnvironment(
                        "APP_MAIL_MODE" to "   ",
                        "APP_WEB_BASE_URL" to "https://a.example.org",
                        "APP_MAIL_FROM_ADDRESS" to "noreply@example.org",
                        "SPRING_MAIL_HOST" to "h",
                    ).run { context ->
                        context.startupFailure.shouldBeNull()
                        context
                            .getBeansOfType(EmailSender::class.java)
                            .values
                            .single()
                            .shouldBeInstanceOf<SmtpEmailSender>()
                        context.getBean(AppMailProperties::class.java).mode shouldBe MailMode.SMTP
                    }
            }

            test(
                "AC-9: a blank mode without the sender address fails the startup instead of running without a sender",
            ) {
                runner
                    .withPropertyValues(
                        "app.mail.mode=",
                        "app.web.base-url=https://a.example.org",
                        "spring.mail.host=h",
                    ).run { context -> startupFailureMessages(context) shouldContain "app.mail.from-address" }
            }
        }

        test("AC-5: a blank APP_MAIL_FROM_ADDRESS in smtp mode fails the startup") {
            runner
                .withEnvironment(
                    "APP_MAIL_FROM_ADDRESS" to "   ",
                    "APP_WEB_BASE_URL" to "https://a.example.org",
                    "SPRING_MAIL_HOST" to "h",
                ).run { context ->
                    startupFailureMessages(context) shouldContain
                        "app.mail.from-address (APP_MAIL_FROM_ADDRESS)"
                }
        }

        test("AC-5: a blank APP_WEB_BASE_URL fails the startup") {
            runner
                .withEnvironment(
                    "APP_MAIL_FROM_ADDRESS" to "noreply@example.org",
                    "APP_WEB_BASE_URL" to "",
                    "SPRING_MAIL_HOST" to "h",
                ).run { context -> startupFailureMessages(context) shouldContain "app.web.base-url (APP_WEB_BASE_URL)" }
        }
    })
