package com.autostatistic.mail

import com.autostatistic.mail.application.EmailKind
import com.autostatistic.mail.application.EmailMessage
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.mail.infrastructure.CapturedEmails
import com.autostatistic.mail.infrastructure.StubEmailSender
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.infrastructure.WebLinks
import com.autostatistic.support.TestData
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.mail.javamail.JavaMailSender

// AC-2, AC-6: в профиле test приложение работает с заглушкой, ссылки строятся от app.web.base-url профиля.
@SpringBootTest
@ApplyExtension(SpringExtension::class)
class MailStubProfileTest(
    context: ApplicationContext,
    sender: EmailSender,
    captured: CapturedEmails,
    links: WebLinks,
) : FunSpec({
        test("test profile wires the stub sender and no SMTP transport") {
            sender.shouldBeInstanceOf<StubEmailSender>()
            context.getBeanNamesForType(JavaMailSender::class.java).size shouldBe 0
        }

        test("an email sent by the application is readable by tests as the last email for the address") {
            val to = EmailAddress.parse(TestData.uniqueEmail()).shouldBeRight()
            val link = links.link("/confirm-email", mapOf("token" to "abc"))
            val message = EmailMessage(to, EmailKind("email-confirmation"), "Подтвердите email", "Ссылка: $link")

            sender.send(message).shouldBeRight()

            val last = captured.lastFor(to).shouldNotBeNull()
            last shouldBe message
            link shouldBe "http://localhost:3000/confirm-email?token=abc"
        }
    })
