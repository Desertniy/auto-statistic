package com.autostatistic.mail.infrastructure

import com.autostatistic.mail.application.EmailDeliveryFailed
import com.autostatistic.mail.application.EmailKind
import com.autostatistic.mail.application.EmailMessage
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.infrastructure.WebConfiguration
import com.autostatistic.shared.infrastructure.WebLinks
import com.autostatistic.support.FakeSmtpServer
import com.autostatistic.support.LogCapture
import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.mail.javamail.JavaMailSenderImpl
import java.util.Properties
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

// AC-1, AC-4, AC-6 в режиме smtp на живом SMTP-диалоге (FakeSmtpServer на loopback): доставка, отказ сервера,
// зависший сервер; в логах нет содержимого письма и текста ответа сервера.
class SmtpEmailSenderDeliveryTest :
    FunSpec({
        val from = EmailAddress.parse("noreply@example.org").shouldBeRight()
        val to = EmailAddress.parse("user@example.com").shouldBeRight()

        fun mailSender(port: Int): JavaMailSenderImpl =
            JavaMailSenderImpl().apply {
                host = "127.0.0.1"
                this.port = port
                defaultEncoding = "UTF-8"
                javaMailProperties =
                    Properties().apply {
                        setProperty("mail.smtp.connectiontimeout", "1000")
                        setProperty("mail.smtp.timeout", "1000")
                        setProperty("mail.smtp.writetimeout", "1000")
                    }
            }

        fun message(token: String) =
            EmailMessage(
                to,
                EmailKind("email-confirmation"),
                "Подтвердите адрес электронной почты",
                "Здравствуйте! Ссылка для подтверждения: https://app.example.org/confirm-email?token=$token",
            )

        fun parse(received: FakeSmtpServer.Received): MimeMessage =
            MimeMessage(Session.getInstance(Properties()), received.data.inputStream())

        test("delivers the email to the SMTP server: envelope, From with name, Cyrillic subject and body")
            .config(timeout = 30.seconds) {
                FakeSmtpServer.start().use { server ->
                    // given
                    val sender = SmtpEmailSender(mailSender(server.port), from, "Авто-статистика")
                    val token = "token-${UUID.randomUUID()}"
                    val sent = message(token)

                    // when
                    val captured = LogCapture.capture { sender.send(sent) }

                    // then: Right, письмо дошло до сервера без искажений
                    captured.result.getOrThrow().shouldBeRight()
                    val received = server.received.shouldHaveSize(1).single()
                    received.mailFrom shouldBe "<noreply@example.org>"
                    received.recipients shouldContainExactly listOf("<user@example.com>")
                    val mime = parse(received)
                    mime.subject shouldBe sent.subject
                    mime.content.shouldBeInstanceOf<String>().trimEnd() shouldBe sent.body
                    mime.contentType shouldContain "charset=UTF-8"
                    val fromHeader = mime.from.single().shouldBeInstanceOf<InternetAddress>()
                    fromHeader.address shouldBe "noreply@example.org"
                    fromHeader.personal shouldBe "Авто-статистика"
                    // успешная отправка не пишет содержимое в лог
                    captured.text shouldNotContain token
                    captured.text shouldNotContain sent.subject
                }
            }

        test("AC-4: recipient rejected by the server gives Left; the log has no server reply text and no content")
            .config(timeout = 30.seconds) {
                val replyMarker = "reply-${UUID.randomUUID()}"
                val rejecting = FakeSmtpServer.Behavior.RejectRecipient("mailbox unavailable $replyMarker")
                FakeSmtpServer.start(rejecting).use { server ->
                    // given
                    val sender = SmtpEmailSender(mailSender(server.port), from, "auto-statistic")
                    val token = "token-${UUID.randomUUID()}"

                    // when
                    val captured = LogCapture.capture { sender.send(message(token)) }

                    // then
                    captured.result.getOrThrow().shouldBeLeft() shouldBe EmailDeliveryFailed
                    server.received.shouldBeEmpty()
                    val failure = captured.lines.single { it.startsWith("Email delivery failed:") }
                    failure shouldContain "kind=email-confirmation, to=user@example.com, error="
                    captured.text shouldNotContain token
                    captured.text shouldNotContain replyMarker
                    captured.text shouldNotContain "Подтвердите"
                }
            }

        test("AC-4: SMTP server that accepts the connection but never answers gives Left within the timeouts")
            .config(timeout = 60.seconds) {
                FakeSmtpServer.start(FakeSmtpServer.Behavior.Silent).use { server ->
                    // given: таймауты 1 с
                    val sender = SmtpEmailSender(mailSender(server.port), from, "auto-statistic")

                    // when
                    val (captured, elapsed) =
                        measureTimedValue { LogCapture.capture { sender.send(message("t")) } }

                    // then: не зависает и не бросает исключение
                    captured.result.getOrThrow().shouldBeLeft() shouldBe EmailDeliveryFailed
                    elapsed shouldBeLessThan 15.seconds
                    captured.text shouldContain "Email delivery failed: kind=email-confirmation"
                }
            }

        test("CR/LF in the subject does not inject extra headers or recipients")
            .config(timeout = 30.seconds) {
                FakeSmtpServer.start().use { server ->
                    val sender = SmtpEmailSender(mailSender(server.port), from, "auto-statistic")
                    val sent = EmailMessage(to, EmailKind("k"), "Тема\r\nBcc: evil@example.org", "Текст")

                    sender.send(sent).shouldBeRight()

                    val received = server.received.single()
                    received.recipients shouldContainExactly listOf("<user@example.com>")
                    parse(received).getHeader("Bcc").shouldBeNull()
                }
            }

        test("AC-1: smtp mode wired from spring.mail.* and app.mail.* delivers through the configured server")
            .config(timeout = 30.seconds) {
                FakeSmtpServer.start().use { server ->
                    ApplicationContextRunner()
                        .withUserConfiguration(MailConfiguration::class.java, WebConfiguration::class.java)
                        .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration::class.java))
                        .withPropertyValues(
                            "spring.mail.host=127.0.0.1",
                            "spring.mail.port=${server.port}",
                            "spring.mail.default-encoding=UTF-8",
                            "spring.mail.properties.mail.smtp.timeout=1000",
                            "app.mail.from-address=Sender@Example.org",
                            "app.mail.from-name=Авто-статистика",
                            "app.web.base-url=https://app.example.org/web",
                        ).run { context ->
                            context.startupFailure.shouldBeNull()
                            val sender = context.getBean(EmailSender::class.java)
                            val link =
                                context.getBean(WebLinks::class.java).link(
                                    "/confirm-email",
                                    mapOf("token" to "a+b"),
                                )

                            val sent = EmailMessage(to, EmailKind("email-confirmation"), "Тема", "Ссылка: $link")
                            sender.send(sent).shouldBeRight()

                            val received = server.received.single()
                            received.mailFrom shouldBe "<sender@example.org>"
                            val mime = parse(received)
                            mime.from
                                .single()
                                .shouldBeInstanceOf<InternetAddress>()
                                .personal shouldBe "Авто-статистика"
                            mime.content.shouldBeInstanceOf<String>().trimEnd() shouldBe
                                "Ссылка: https://app.example.org/web/confirm-email?token=a%2Bb"
                        }
                }
            }
    })
