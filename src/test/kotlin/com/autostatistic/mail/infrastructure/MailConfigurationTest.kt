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

// AC-5: эксплуатационный режим без обязательных параметров не стартует; режимы выбирают реализацию EmailSender.
class MailConfigurationTest :
    FunSpec({
        val runner =
            ApplicationContextRunner()
                .withUserConfiguration(MailConfiguration::class.java, WebConfiguration::class.java)
                .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration::class.java))

        val baseUrl = "app.web.base-url=https://app.example.org"
        val fromAddress = "app.mail.from-address=noreply@example.org"
        val smtpHost = "spring.mail.host=127.0.0.1"

        /** Сообщения всей цепочки причин сбоя старта. */
        fun startupFailureMessages(context: AssertableApplicationContext): String =
            generateSequence(context.startupFailure.shouldNotBeNull()) { it.cause }
                .joinToString("\n") { it.message.orEmpty() }

        context("smtp mode (default) fails to start with a clear configuration error") {
            test("without app.mail.from-address") {
                runner.withPropertyValues(baseUrl, smtpHost).run { context ->
                    startupFailureMessages(context) shouldContain
                        "app.mail.from-address (APP_MAIL_FROM_ADDRESS) must be a valid email when app.mail.mode=smtp"
                }
            }

            test("with an invalid app.mail.from-address") {
                runner.withPropertyValues(baseUrl, smtpHost, "app.mail.from-address=not-an-email").run { context ->
                    startupFailureMessages(context) shouldContain "app.mail.from-address"
                }
            }

            test("without app.web.base-url") {
                runner.withPropertyValues(fromAddress, smtpHost).run { context ->
                    startupFailureMessages(context) shouldContain "app.web.base-url (APP_WEB_BASE_URL) must be set"
                }
            }

            test("with a relative or non-http app.web.base-url") {
                listOf("/relative", "ftp://files.example.org", "mailto:a@example.org").forEach { url ->
                    runner.withPropertyValues(fromAddress, smtpHost, "app.web.base-url=$url").run { context ->
                        startupFailureMessages(context) shouldContain "must be an absolute http(s) URL"
                    }
                }
            }

            test("without spring.mail.host") {
                runner.withPropertyValues(baseUrl, fromAddress).run { context ->
                    startupFailureMessages(context) shouldContain "spring.mail.host (SPRING_MAIL_HOST)"
                }
            }

            test("explicit mode=smtp behaves the same as the default") {
                runner.withPropertyValues("app.mail.mode=smtp", baseUrl, smtpHost).run { context ->
                    startupFailureMessages(context) shouldContain "app.mail.from-address"
                }
            }
        }

        test("smtp mode with all parameters set uses SmtpEmailSender") {
            runner.withPropertyValues(baseUrl, fromAddress, smtpHost).run { context ->
                context.startupFailure.shouldBeNull()
                context.getBean(EmailSender::class.java).shouldBeInstanceOf<SmtpEmailSender>()
                context.getBean(WebLinks::class.java).link("/x") shouldBe "https://app.example.org/x"
            }
        }

        context("stub mode") {
            test("uses StubEmailSender, also exposed as CapturedEmails, without sender address and SMTP host") {
                runner.withPropertyValues("app.mail.mode=stub", baseUrl).run { context ->
                    context.startupFailure.shouldBeNull()
                    val sender = context.getBean(EmailSender::class.java).shouldBeInstanceOf<StubEmailSender>()
                    context.getBean(CapturedEmails::class.java) shouldBe sender
                }
            }

            test("still requires app.web.base-url") {
                runner.withPropertyValues("app.mail.mode=stub").run { context ->
                    startupFailureMessages(context) shouldContain "app.web.base-url"
                }
            }
        }
    })
