package com.autostatistic.mail.infrastructure

import arrow.core.Either
import arrow.core.right
import com.autostatistic.mail.application.EmailDeliveryFailed
import com.autostatistic.mail.application.EmailMessage
import com.autostatistic.mail.application.EmailSender
import com.autostatistic.shared.domain.EmailAddress
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Перехваченные заглушкой письма — для тестов и локальной разработки. */
interface CapturedEmails {
    fun lastFor(to: EmailAddress): EmailMessage?

    fun allFor(to: EmailAddress): List<EmailMessage>
}

/**
 * Заглушка отправки (`app.mail.mode=stub`): письма наружу не уходят, а хранятся в памяти. В лог — только факт отправки
 * (тип письма и получатель), без темы, тела и ссылок (NFR-SEC-3).
 */
class StubEmailSender :
    EmailSender,
    CapturedEmails {
    // Изменяемое состояние в бине допустимо только здесь: dev/test stub (ADR-0011). Потокобезопасные коллекции —
    // письма отправляются из потоков обработки запросов.
    private val captured = ConcurrentHashMap<EmailAddress, CopyOnWriteArrayList<EmailMessage>>()

    override fun send(message: EmailMessage): Either<EmailDeliveryFailed, Unit> {
        captured.computeIfAbsent(message.to) { CopyOnWriteArrayList() }.add(message)
        log.info("Email captured by stub: kind={}, to={}", message.kind.code, message.to.value)
        return Unit.right()
    }

    override fun lastFor(to: EmailAddress): EmailMessage? = captured[to]?.lastOrNull()

    override fun allFor(to: EmailAddress): List<EmailMessage> = captured[to]?.toList().orEmpty()

    private companion object {
        private val log = LoggerFactory.getLogger(StubEmailSender::class.java)
    }
}
