package com.autostatistic.support

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.Writer
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Минимальный SMTP-сервер на loopback для проверки [com.autostatistic.mail.infrastructure.SmtpEmailSender] без внешних
 * сервисов: принимает письма (EHLO/HELO, MAIL, RCPT, DATA, QUIT), отклоняет получателя кодом 550 или молчит после
 * TCP-соединения. Соединения обслуживаются по очереди в daemon-потоке. STARTTLS не объявляется.
 */
class FakeSmtpServer private constructor(
    private val behavior: Behavior,
) : AutoCloseable {
    sealed interface Behavior {
        /** Принимает письма. */
        data object Accept : Behavior

        /** Отклоняет `RCPT TO` ответом `550 <reply>`. */
        data class RejectRecipient(
            val reply: String,
        ) : Behavior

        /** Принимает TCP-соединение и ничего не отвечает (зависший сервер). */
        data object Silent : Behavior
    }

    /** Принятое письмо: конверт и данные `DATA` (байты как есть, ISO-8859-1 ↔ байт). */
    data class Received(
        val mailFrom: String,
        val recipients: List<String>,
        val data: ByteArray,
    )

    private val socket = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    private val openConnections = CopyOnWriteArrayList<Socket>()
    val port: Int get() = socket.localPort
    val received: MutableList<Received> = CopyOnWriteArrayList()

    private val acceptor =
        Thread {
            while (!socket.isClosed) {
                val connection = runCatching { socket.accept() }.getOrNull() ?: break
                openConnections += connection
                runCatching { serve(connection) }
                if (behavior != Behavior.Silent) runCatching { connection.close() }
            }
        }.apply {
            isDaemon = true
            start()
        }

    private fun serve(connection: Socket) {
        if (behavior == Behavior.Silent) return
        val session =
            Session(
                BufferedReader(InputStreamReader(connection.getInputStream(), Charsets.ISO_8859_1)),
                connection.getOutputStream().writer(Charsets.ISO_8859_1),
            )
        session.writer.reply("220 fake ESMTP")
        generateSequence { session.reader.readLine() }.takeWhile(session::handle).count()
    }

    /** Состояние одного SMTP-диалога. */
    private inner class Session(
        val reader: BufferedReader,
        val writer: Writer,
    ) {
        private var mailFrom = ""
        private val recipients = mutableListOf<String>()

        /** Обрабатывает команду; `false` — диалог завершён (`QUIT`). */
        fun handle(line: String): Boolean {
            val command = line.uppercase()
            val reply =
                when {
                    command.startsWith("EHLO") -> "250-fake\r\n250 8BITMIME"
                    command.startsWith("HELO") || command.startsWith("NOOP") -> "250 OK"
                    command.startsWith("RSET") -> reset()
                    command.startsWith("MAIL FROM:") -> mailFrom(line)
                    command.startsWith("RCPT TO:") -> recipient(line)
                    command == "DATA" -> data()
                    command.startsWith("QUIT") -> "221 Bye"
                    else -> "502 Command not implemented"
                }
            writer.reply(reply)
            return !command.startsWith("QUIT")
        }

        private fun reset(): String {
            mailFrom = ""
            recipients.clear()
            return "250 OK"
        }

        private fun mailFrom(line: String): String {
            mailFrom = line.substringAfter(':').trim()
            return "250 OK"
        }

        private fun recipient(line: String): String =
            if (behavior is Behavior.RejectRecipient) {
                "550 ${behavior.reply}"
            } else {
                recipients += line.substringAfter(':').trim()
                "250 OK"
            }

        private fun data(): String {
            writer.reply("354 End data with <CR><LF>.<CR><LF>")
            val data = readData(reader)
            received += Received(mailFrom, recipients.toList(), data.toByteArray(Charsets.ISO_8859_1))
            return "250 OK queued"
        }
    }

    private fun readData(reader: BufferedReader): String =
        generateSequence { reader.readLine() }
            .takeWhile { it != "." }
            .map { if (it.startsWith("..")) it.substring(1) else it }
            .joinToString("\r\n", postfix = "\r\n")

    private fun Writer.reply(text: String) {
        write(text + "\r\n")
        flush()
    }

    override fun close() {
        runCatching { socket.close() }
        openConnections.forEach { runCatching { it.close() } }
        acceptor.join(JOIN_MILLIS)
    }

    companion object {
        private const val BACKLOG = 10
        private const val JOIN_MILLIS = 5_000L

        fun start(behavior: Behavior = Behavior.Accept): FakeSmtpServer = FakeSmtpServer(behavior)
    }
}
