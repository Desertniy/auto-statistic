package com.autostatistic.mail.infrastructure

import com.autostatistic.mail.application.EmailDeliveryFailed
import com.autostatistic.mail.application.EmailKind
import com.autostatistic.mail.application.EmailMessage
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.support.LogCapture
import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.springframework.mail.javamail.JavaMailSenderImpl
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Properties
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

class SmtpEmailSenderTest :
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

        // Порт, на котором никто не слушает: занимаем свободный и сразу освобождаем.
        fun closedPort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        test("AC-4: unavailable SMTP server gives Left without throwing and logs an ERROR without the content")
            .config(timeout = 30.seconds) {
                // given: письмо с маркером-«токеном», SMTP-сервер недоступен
                val token = "token-${UUID.randomUUID()}"
                val sender = SmtpEmailSender(mailSender(closedPort()), from, "auto-statistic")
                val message =
                    EmailMessage(
                        to,
                        EmailKind("email-confirmation"),
                        "Тема письма",
                        "Ссылка: https://app/confirm?token=$token",
                    )

                // when
                val captured = LogCapture.capture { sender.send(message) }

                // then: исключение наружу не вылетает, результат — Left
                captured.result.getOrThrow().shouldBeLeft() shouldBe EmailDeliveryFailed
                captured.text shouldContain
                    "Email delivery failed: kind=email-confirmation, to=user@example.com, error="
                captured.text shouldNotContain token
                captured.text shouldNotContain "Тема письма"
            }

        context("AC-6: message is built in Russian with UTF-8") {
            val sender = SmtpEmailSender(mailSender(closedPort()), from, "Авто-статистика")
            val message =
                EmailMessage(
                    to,
                    EmailKind("email-confirmation"),
                    "Подтвердите адрес электронной почты",
                    "Здравствуйте! Перейдите по ссылке, чтобы подтвердить email: https://app.example.org/confirm-email?token=abc",
                )

            test("Content-Type is text/plain with charset UTF-8") {
                val mime = sender.buildMimeMessage(message).apply { saveChanges() }

                mime.contentType shouldContain "text/plain"
                mime.contentType shouldContain "charset=UTF-8"
            }

            test("From carries the configured address and display name") {
                val mime = sender.buildMimeMessage(message)

                val fromAddress = mime.from.single().shouldBeInstanceOf<InternetAddress>()
                fromAddress.address shouldBe "noreply@example.org"
                fromAddress.personal shouldBe "Авто-статистика"
                mime.allRecipients.single().toString() shouldBe "user@example.com"
            }

            test("Cyrillic subject and body survive encoding unchanged") {
                // given: сообщение сериализуется в байты (как при отправке) и читается обратно
                val raw = ByteArrayOutputStream().also { sender.buildMimeMessage(message).writeTo(it) }.toByteArray()
                val parsed = MimeMessage(Session.getInstance(Properties()), raw.inputStream())

                // then
                parsed.subject shouldBe message.subject
                parsed.content.shouldBeInstanceOf<String>().trimEnd() shouldBe message.body
                String(raw, Charsets.US_ASCII) shouldContain "=?UTF-8?"
            }
        }
    })
