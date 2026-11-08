package com.autostatistic.mail.infrastructure

import com.autostatistic.mail.application.EmailKind
import com.autostatistic.mail.application.EmailMessage
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.support.LogCapture
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class StubEmailSenderTest :
    FunSpec({
        fun address(raw: String): EmailAddress = EmailAddress.parse(raw).shouldBeRight()

        fun message(
            to: EmailAddress,
            subject: String = "Подтвердите email",
            body: String = "Перейдите по ссылке",
        ) = EmailMessage(to, EmailKind("email-confirmation"), subject, body)

        context("AC-2: emails are captured instead of being sent") {
            test("lastFor returns the latest email for the address with recipient, subject and body") {
                val stub = StubEmailSender()
                val to = address("user@example.com")
                val first = message(to, subject = "Первое")
                val second = message(to, subject = "Второе", body = "Текст второго письма")

                stub.send(first).shouldBeRight()
                stub.send(second).shouldBeRight()

                stub.lastFor(to) shouldBe second
                stub.allFor(to) shouldContainExactly listOf(first, second)
            }

            test("keeps emails of different recipients apart") {
                val stub = StubEmailSender()
                val alice = address("alice@example.com")
                val bob = address("bob@example.com")

                stub.send(message(alice, subject = "Алисе"))

                stub.lastFor(bob).shouldBeNull()
                stub.allFor(bob).shouldBeEmpty()
                stub.allFor(alice).map { it.subject } shouldContainExactly listOf("Алисе")
            }

            test("finds emails by the normalized address") {
                val stub = StubEmailSender()
                val sent = message(address("User@Example.com"))

                stub.send(sent)

                stub.lastFor(address(" user@EXAMPLE.com ")) shouldBe sent
            }
        }

        test("AC-3: logs only the fact of sending - kind and recipient, without subject, body and token links") {
            // given: письмо с маркером-«токеном» в ссылке
            val stub = StubEmailSender()
            val token = "token-${UUID.randomUUID()}"
            val subject = "Тема-${UUID.randomUUID()}"
            val body = "Подтвердите email: http://localhost:3000/confirm-email?token=$token"

            // when
            val captured = LogCapture.capture { stub.send(message(address("log@example.com"), subject, body)) }

            // then
            captured.text shouldContain "Email captured by stub: kind=email-confirmation, to=log@example.com"
            captured.text shouldNotContain token
            captured.text shouldNotContain subject
            captured.text shouldNotContain "confirm-email"
        }

        test("AC-2: captures every email sent concurrently from many threads") {
            // given: письма отправляются из потоков обработки запросов
            val stub = StubEmailSender()
            val recipients = List(4) { address("r$it@example.com") }
            val pool = Executors.newFixedThreadPool(THREADS)

            // when
            try {
                List(THREADS) { thread ->
                    pool.submit {
                        repeat(
                            EMAILS_PER_THREAD,
                        ) { n -> stub.send(message(recipients[n % recipients.size], subject = "$thread-$n")) }
                    }
                }.forEach { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

            // then: ни одно письмо не потеряно
            recipients.sumOf { stub.allFor(it).size } shouldBe THREADS * EMAILS_PER_THREAD
            recipients.forEach { stub.allFor(it).size shouldBe THREADS * EMAILS_PER_THREAD / recipients.size }
        }

        test("allFor returns a snapshot that is not affected by later emails") {
            val stub = StubEmailSender()
            val to = address("snap@example.com")
            stub.send(message(to, subject = "1"))

            val snapshot = stub.allFor(to)
            stub.send(message(to, subject = "2"))

            snapshot.map { it.subject } shouldContainExactly listOf("1")
        }

        test("EmailMessage.toString does not reveal subject and body") {
            val text = message(address("a@example.com"), subject = "secret-subject", body = "secret-body").toString()

            text shouldNotContain "secret-subject"
            text shouldNotContain "secret-body"
            text shouldContain "a@example.com"
        }
    })

private const val THREADS = 8
private const val EMAILS_PER_THREAD = 200
