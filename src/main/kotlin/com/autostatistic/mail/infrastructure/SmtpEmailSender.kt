package com.autostatistic.mail.infrastructure

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import com.autostatistic.mail.application.EmailDeliveryFailed
import com.autostatistic.mail.application.EmailMessage
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.domain.EmailAddress
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.slf4j.LoggerFactory
import org.springframework.mail.MailException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.mail.javamail.MimeMessagePreparator

/**
 * Отправка через SMTP (`app.mail.mode=smtp`, ADR-0011). Сообщение собирается внутри [MimeMessagePreparator], поэтому
 * и ошибки сборки (`MessagingException`, неподдерживаемая кодировка) приходят как [MailException]. Сбой отправки — `Left`
 * и ERROR в логе с типом письма, получателем и классом исключения; тело и `message` исключения (там может оказаться
 * содержимое) не логируются.
 */
class SmtpEmailSender(
    private val mailSender: JavaMailSender,
    private val from: EmailAddress,
    private val fromName: String,
) : EmailSender {
    override fun send(message: EmailMessage): Either<EmailDeliveryFailed, Unit> =
        try {
            mailSender.send(MimeMessagePreparator { mime -> prepare(mime, message) })
            Unit.right()
        } catch (e: MailException) {
            log.error(
                "Email delivery failed: kind={}, to={}, error={}",
                message.kind.code,
                message.to.value,
                e.javaClass.simpleName,
            )
            EmailDeliveryFailed.left()
        }

    /** То же сообщение, что уходит при [send], — для проверки кодировки и заголовков. */
    internal fun buildMimeMessage(message: EmailMessage): MimeMessage =
        mailSender.createMimeMessage().also { prepare(it, message) }

    private fun prepare(
        mime: MimeMessage,
        message: EmailMessage,
    ) {
        MimeMessageHelper(mime, false, CHARSET).apply {
            setFrom(InternetAddress(from.value, fromName, CHARSET))
            setTo(message.to.value)
            setSubject(message.subject)
            setText(message.body, false)
        }
    }

    private companion object {
        private const val CHARSET = "UTF-8"
        private val log = LoggerFactory.getLogger(SmtpEmailSender::class.java)
    }
}
