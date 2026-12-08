// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.email.Email
import app.anvilfit.server.email.Smtp
import app.anvilfit.server.email.SmtpConfig
import app.anvilfit.server.email.SmtpException
import app.anvilfit.server.email.SmtpSecurity
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A pretend mail server on this machine that records what it's sent. */
private class FakeSmtp(val caps: List<String> = listOf("PIPELINING", "AUTH PLAIN LOGIN"), val rcptReply: String = "250 OK") : AutoCloseable {
    val server = ServerSocket(0)
    val port get() = server.localPort
    val commands = ArrayList<String>()
    var data = ""
    private val t = thread(isDaemon = true) {
        runCatching {
            server.accept().use { s ->
                val r = s.getInputStream().bufferedReader()
                val w = s.getOutputStream().bufferedWriter()
                fun say(x: String) { w.write("$x\r\n"); w.flush() }
                say("220 fake.example ESMTP")
                while (true) {
                    val line = r.readLine() ?: break
                    commands += line
                    when {
                        line.startsWith("EHLO") -> { say("250-fake.example hello"); caps.dropLast(1).forEach { say("250-$it") }; say("250 ${caps.last()}") }
                        line.startsWith("AUTH PLAIN") -> say("235 OK")
                        line.startsWith("MAIL FROM") -> say("250 OK")
                        line.startsWith("RCPT TO") -> say(rcptReply)
                        line == "DATA" -> {
                            say("354 go on")
                            val sb = StringBuilder()
                            while (true) { val l = r.readLine() ?: break; if (l == ".") break; sb.append(l).append('\n') }
                            data = sb.toString(); say("250 queued")
                        }
                        line == "QUIT" -> { say("221 bye"); break }
                        else -> say("502 no")
                    }
                }
            }
        }
    }
    fun join() = t.join(5000)
    override fun close() = server.close()
}

class SmtpTest {
    private fun config(port: Int, security: SmtpSecurity = SmtpSecurity.NONE, user: String? = null) =
        SmtpConfig("127.0.0.1", port, security, user, "secret", "gym@example.org", "Fake Street Gym")

    @Test
    fun `a message is handed over with its headers, body and sign-in`() {
        FakeSmtp().use { fake ->
            Smtp.send(config(fake.port, user = "gym"), Email("member@example.com", "Ünïcode subject", "Hello\n.leading dot\nBye"))
            fake.join()
            assertEquals("AUTH PLAIN " + Base64.getEncoder().encodeToString("\u0000gym\u0000secret".toByteArray()), fake.commands.first { it.startsWith("AUTH") })
            assertContains(fake.commands, "MAIL FROM:<gym@example.org>")
            assertContains(fake.commands, "RCPT TO:<member@example.com>")
            assertContains(fake.data, "From: Fake Street Gym <gym@example.org>")
            assertContains(fake.data, "Subject: =?UTF-8?B?")
            val body = fake.data.substringAfter("\n\n").trim().replace("\n", "")
            assertEquals("Hello\r\n.leading dot\r\nBye", String(Base64.getMimeDecoder().decode(body)))
        }
    }

    @Test
    fun `no STARTTLS offered means no sending, not a fallback to plain text`() {
        FakeSmtp().use { fake ->
            val e = assertFailsWith<SmtpException> { Smtp.send(config(fake.port, SmtpSecurity.STARTTLS, "gym"), Email("member@example.com", "Hi", "x")) }
            assertContains(e.message!!, "STARTTLS")
            fake.join()
            assertTrue(fake.commands.none { it.startsWith("AUTH") || it.startsWith("MAIL") })
        }
    }

    @Test
    fun `refusals and bad input are errors`() {
        FakeSmtp(rcptReply = "550 no such user").use { fake ->
            val e = assertFailsWith<SmtpException> { Smtp.send(config(fake.port), Email("member@example.com", "Hi", "x")) }
            assertContains(e.message!!, "550")
        }
        // Header injection and things that aren't addresses never reach a server.
        assertFailsWith<SmtpException> { Smtp.send(config(1), Email("member@example.com", "Hi\r\nBcc: x@example.com", "x")) }
        assertFailsWith<SmtpException> { Smtp.send(config(1), Email("member@example.com>\r\nRCPT TO:<x@example.com", "Hi", "x")) }
        assertFailsWith<SmtpException> { Smtp.send(config(1), Email("not an address", "Hi", "x")) }
    }
}
