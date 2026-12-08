// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.email

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

@Serializable
enum class SmtpSecurity {
    /** Plain connection upgraded with STARTTLS (port 587). Refused if the server doesn't offer it. */
    @SerialName("starttls") STARTTLS,
    /** TLS from the start (port 465). */
    @SerialName("tls") TLS,
    /** No encryption: only for a relay on the same machine or network. */
    @SerialName("none") NONE,
}

data class SmtpConfig(
    val host: String,
    val port: Int,
    val security: SmtpSecurity,
    val username: String?,
    val password: String?,
    val from: String,
    val fromName: String?,
    /** Our name in EHLO. */
    val helo: String = "anvilfit",
)

class SmtpException(message: String) : Exception(message)

/** An email to send: plain text, UTF-8. */
data class Email(val to: String, val subject: String, val text: String)

/** Sends mail. An interface so tests (and servers without email) can stand in. */
fun interface MailSender {
    fun send(config: SmtpConfig, email: Email)
}

/**
 * A small SMTP client (RFC 5321) with STARTTLS (RFC 3207) and AUTH PLAIN/LOGIN (RFC 4954): enough to
 * hand mail to the server's provider or relay. Certificates and host names are checked; a password is
 * never sent over an unencrypted connection except to this machine.
 */
object Smtp : MailSender {
    private const val TIMEOUT_MS = 15_000
    private val ADDRESS = Regex("""^[^\s<>()\[\]\\,;:"@]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$""")

    fun validAddress(a: String) = a.length <= 254 && ADDRESS.matches(a)

    override fun send(config: SmtpConfig, email: Email) {
        if (!validAddress(email.to)) throw SmtpException("not an email address: ${email.to.take(80)}")
        if (!validAddress(config.from)) throw SmtpException("the sender address isn't valid")
        val message = compose(config, email)
        val raw = Socket()
        raw.connect(InetSocketAddress(config.host, config.port), TIMEOUT_MS)
        raw.soTimeout = TIMEOUT_MS
        var socket: Socket = if (config.security == SmtpSecurity.TLS) tls(raw, config.host) else raw
        try {
            var conn = Conn(socket)
            conn.expect(220)
            var caps = conn.ehlo(config.helo)
            if (config.security == SmtpSecurity.STARTTLS) {
                if (caps.none { it.equals("STARTTLS", ignoreCase = true) }) throw SmtpException("the mail server doesn't offer STARTTLS")
                conn.command("STARTTLS", 220)
                socket = tls(socket, config.host)
                conn = Conn(socket)
                caps = conn.ehlo(config.helo)
            }
            if (!config.username.isNullOrEmpty()) {
                val encrypted = socket is SSLSocket
                if (!encrypted && !InetAddress.getByName(config.host).isLoopbackAddress) {
                    throw SmtpException("won't send the password over an unencrypted connection: use STARTTLS or TLS")
                }
                auth(conn, caps, config.username, config.password.orEmpty())
            }
            conn.command("MAIL FROM:<${config.from}>", 250)
            conn.command("RCPT TO:<${email.to}>", 250, 251)
            conn.command("DATA", 354)
            conn.writeData(message)
            conn.expect(250)
            runCatching { conn.command("QUIT", 221) }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun tls(socket: Socket, host: String): SSLSocket {
        val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(socket, host, socket.port, true) as SSLSocket
        s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        s.soTimeout = TIMEOUT_MS
        s.startHandshake()
        return s
    }

    private fun auth(conn: Conn, caps: List<String>, user: String, password: String) {
        val methods = caps.firstOrNull { it.startsWith("AUTH", ignoreCase = true) }?.uppercase()?.split(' ', '=').orEmpty()
        val b64 = { s: String -> Base64.getEncoder().encodeToString(s.toByteArray(StandardCharsets.UTF_8)) }
        when {
            "PLAIN" in methods -> conn.command("AUTH PLAIN ${b64("\u0000$user\u0000$password")}", 235, secret = true)
            "LOGIN" in methods -> {
                conn.command("AUTH LOGIN", 334)
                conn.command(b64(user), 334, secret = true)
                conn.command(b64(password), 235, secret = true)
            }
            else -> throw SmtpException("the mail server offers no sign-in this client knows (PLAIN or LOGIN)")
        }
    }

    /** The message: headers and a base64 UTF-8 text body, CRLF line ends. */
    fun compose(config: SmtpConfig, email: Email, date: ZonedDateTime = ZonedDateTime.now()): String {
        for (v in listOf(email.subject, config.fromName.orEmpty())) if (v.any { it == '\r' || it == '\n' }) throw SmtpException("line breaks in a header")
        val from = if (config.fromName.isNullOrBlank()) config.from else "${word(config.fromName)} <${config.from}>"
        val domain = config.from.substringAfter('@')
        val body = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(email.text.replace("\r\n", "\n").replace("\n", "\r\n").toByteArray(StandardCharsets.UTF_8))
        return buildString {
            append("From: ").append(from).append("\r\n")
            append("To: <").append(email.to).append(">\r\n")
            append("Subject: ").append(word(email.subject)).append("\r\n")
            append("Date: ").append(DateTimeFormatter.RFC_1123_DATE_TIME.format(date)).append("\r\n")
            append("Message-ID: <").append(UUID.randomUUID()).append('@').append(domain).append(">\r\n")
            append("MIME-Version: 1.0\r\n")
            append("Content-Type: text/plain; charset=UTF-8\r\n")
            append("Content-Transfer-Encoding: base64\r\n")
            append("Auto-Submitted: auto-generated\r\n")
            append("\r\n")
            append(body).append("\r\n")
        }
    }

    /** A header value: as is when plain ASCII, else an RFC 2047 encoded word. */
    private fun word(s: String): String =
        if (s.all { it.code in 32..126 }) s
        else s.chunked(30).joinToString(" ") { "=?UTF-8?B?" + Base64.getEncoder().encodeToString(it.toByteArray(StandardCharsets.UTF_8)) + "?=" }

    private class Conn(socket: Socket) {
        private val input = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
        private val out: OutputStream = socket.getOutputStream()

        /** Reads a (possibly multi-line) reply: its code and lines. */
        fun reply(): Pair<Int, List<String>> {
            val lines = ArrayList<String>()
            while (true) {
                val line = input.readLine() ?: throw SmtpException("the mail server closed the connection")
                if (line.length < 3 || !line.take(3).all(Char::isDigit)) throw SmtpException("unexpected reply from the mail server")
                lines += line.drop(4)
                if (line.length == 3 || line[3] == ' ') return line.take(3).toInt() to lines
                if (lines.size > 100) throw SmtpException("reply too long")
            }
        }

        fun expect(vararg codes: Int): List<String> {
            val (code, lines) = reply()
            if (code !in codes) throw SmtpException("mail server said: $code ${lines.lastOrNull().orEmpty().take(200)}")
            return lines
        }

        fun command(line: String, vararg codes: Int, secret: Boolean = false): List<String> {
            out.write("$line\r\n".toByteArray(StandardCharsets.UTF_8)); out.flush()
            return try { expect(*codes) } catch (e: SmtpException) {
                throw if (secret) SmtpException("the mail server refused the sign-in") else e
            }
        }

        /** EHLO: returns the server's capabilities (the lines after the greeting). */
        fun ehlo(name: String): List<String> = command("EHLO $name", 250).drop(1)

        /** The message, with lines starting "." doubled, ended by "." alone. */
        fun writeData(message: String) {
            val sb = StringBuilder()
            for (line in message.removeSuffix("\r\n").split("\r\n")) sb.append(if (line.startsWith(".")) ".$line" else line).append("\r\n")
            sb.append(".\r\n")
            out.write(sb.toString().toByteArray(StandardCharsets.UTF_8)); out.flush()
        }
    }
}
