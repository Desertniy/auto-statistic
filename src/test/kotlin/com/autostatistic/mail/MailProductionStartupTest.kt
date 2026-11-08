package com.autostatistic.mail

import com.autostatistic.AutoStatisticApplication
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.mail.infrastructure.SmtpEmailSender
import com.autostatistic.support.LogCapture
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.boot.SpringApplication
import org.springframework.mail.javamail.JavaMailSender
import kotlin.time.Duration.Companion.seconds

// AC-5 на приложении целиком: эксплуатационная конфигурация (без профиля test, режим smtp по умолчанию) без обязательных
// параметров писем не стартует, причина — в логе старта с именем переменной окружения.
class MailProductionStartupTest :
    FunSpec({
        // БД — общий контейнер тестов (Testcontainers JDBC URL), чтобы старт падал только на параметрах писем.
        val database =
            arrayOf(
                "--DB_URL=jdbc:tc:postgresql:18-alpine:///auto_statistic?TC_DAEMON=true",
                "--DB_USERNAME=test",
                "--DB_PASSWORD=test",
            )
        val baseUrl = "--app.web.base-url=https://app.example.org"
        val fromAddress = "--app.mail.from-address=noreply@example.org"
        val smtpHost = "--spring.mail.host=127.0.0.1"

        fun start(vararg args: String): LogCapture.Captured<Unit> =
            LogCapture.capture {
                SpringApplication
                    .run(
                        AutoStatisticApplication::class.java,
                        "--spring.profiles.active=default",
                        "--server.port=0",
                        *database,
                        *args,
                    ).close()
            }

        fun LogCapture.Captured<Unit>.failureText(): String {
            val failure = result.exceptionOrNull().shouldNotBeNull()
            return (generateSequence(failure) { it.cause }.map { it.message.orEmpty() } + text).joinToString("\n")
        }

        test("fails to start without APP_WEB_BASE_URL").config(timeout = 120.seconds) {
            start(fromAddress, smtpHost).failureText() shouldContain
                "app.web.base-url (APP_WEB_BASE_URL) must be set"
        }

        test("fails to start without APP_MAIL_FROM_ADDRESS").config(timeout = 120.seconds) {
            start(baseUrl, smtpHost).failureText() shouldContain
                "app.mail.from-address (APP_MAIL_FROM_ADDRESS) must be a valid email when app.mail.mode=smtp"
        }

        test("fails to start without SPRING_MAIL_HOST").config(timeout = 120.seconds) {
            start(baseUrl, fromAddress).failureText() shouldContain
                "app.mail.mode=smtp requires spring.mail.host (SPRING_MAIL_HOST)"
        }

        test("starts in smtp mode when all mail parameters are set").config(timeout = 120.seconds) {
            SpringApplication
                .run(
                    AutoStatisticApplication::class.java,
                    "--spring.profiles.active=default",
                    "--server.port=0",
                    *database,
                    baseUrl,
                    fromAddress,
                    smtpHost,
                ).use { context ->
                    context.getBean(EmailSender::class.java).shouldBeInstanceOf<SmtpEmailSender>()
                    context.getBeanNamesForType(JavaMailSender::class.java).size shouldBe 1
                }
        }
    })
