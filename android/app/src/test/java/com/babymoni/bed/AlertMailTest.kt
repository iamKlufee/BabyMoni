package com.babymoni.bed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.mail.AuthenticationFailedException
import javax.mail.MessagingException
import javax.mail.internet.MimeMessage
import javax.xml.parsers.DocumentBuilderFactory

class AlertMailTest {
    private val english by lazy { mailText(Locale.ENGLISH, "values") }
    private val chinese by lazy { mailText(Locale.SIMPLIFIED_CHINESE, "values-zh") }
    private val account = MailAccount("demo@qq.com", "parent@example.org", "fictionalCode123", true)

    @Test fun validatesSettingsAndNeverIncludesSecretsInDefaultDescription() {
        val loaded = MailAccount.decode(account.encode())
        assertTrue(loaded.enabled)
        assertEquals(account.code, loaded.code)
        assertFalse(loaded.toString().contains(account.code))
        assertThrows(IllegalArgumentException::class.java) {
            MailAccount(account.sender, "a@b.cn\r\nBcc:other@example.org", account.code, true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MailAccount("not an email address", account.recipient, account.code, false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MailAccount(account.sender, account.recipient, "", false)
        }
    }

    @Test fun legacyQqSettingsAndCustomLoginRoundTrip() {
        val old = MailAccount.decode("demo@qq.com\nparent@example.org\nfictionalCode123\ntrue")
        assertEquals(MailProvider.QQ.server, old.server)
        assertEquals(old.sender, old.username)
        assertTrue(old.enabled)

        val server = SmtpServer("relay.example.org", 2525, SmtpSecurity.STARTTLS)
        val custom = MailAccount("room@example.org", account.recipient, "custom secret+!", false, server, "mailer")
        val restored = MailAccount.decode(custom.encode())
        assertEquals(custom.code, restored.code)
        assertEquals(server, restored.server)
        assertTrue(restored.matchesLogin(custom.sender, server, "mailer"))
        assertFalse(restored.matchesLogin(custom.sender, server.copy(host = "other.example.org"), "mailer"))
        assertFalse(restored.matchesLogin(custom.sender, server, "other-login"))
        assertThrows(IllegalArgumentException::class.java) {
            SmtpServer("smtps://relay.example.org/path", 465, SmtpSecurity.TLS)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SmtpServer("relay.example.org", 0, SmtpSecurity.TLS)
        }
    }

    @Test fun automaticMailUsesCurrentStateAndRepeatsOnlyWhileAbnormal() {
        data class Sent(val alerts: List<MailAlert>, val at: Long)
        val received = ArrayBlockingQueue<Sent>(8)
        val start = System.nanoTime()
        val clock = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) }
        val interval = 400L
        val mail = MailDelivery(clock, english, interval) { _, alerts, _ -> received.add(Sent(alerts, clock())) }
        val monitor = MonitorState(mail::onAlertsChanged, clock)
        fun next() = checkNotNull(received.poll(3, TimeUnit.SECONDS))
        try {
            val session = monitor.start()
            mail.configure(MailAccount(account.sender, account.recipient, account.code, false))
            monitor.audioSample(session, Signal.CRY)
            monitor.cameraSample(session, Signal.DARK, false, false)
            assertEquals(null, received.poll(100, TimeUnit.MILLISECONDS))
            mail.test()
            assertEquals(listOf(MailAlert.TEST), next().alerts)

            mail.configure(account)
            val first = next()
            assertEquals(listOf(MailAlert.CRY, MailAlert.DARK), first.alerts)
            assertEquals(null, received.poll(interval / 2, TimeUnit.MILLISECONDS))
            val second = next()
            assertEquals(first.alerts, second.alerts)
            assertTrue(second.at - first.at >= interval)

            // Replace the old findings before the next check.
            monitor.audioSample(session, Signal.MIC_ERROR)
            monitor.cameraSample(session, Signal.FACE, true, true)
            assertEquals(listOf(MailAlert.MIC_ERROR), next().alerts)

            monitor.audioSample(session, Signal.AUDIO_OK)
            assertEquals(null, received.poll(interval + 100, TimeUnit.MILLISECONDS))

            monitor.stop()
            assertEquals(listOf(MailAlert.MONITOR_PAUSED), next().alerts)
            assertEquals(null, received.poll(interval + 100, TimeUnit.MILLISECONDS))
        } finally {
            mail.close()
        }
    }

    @Test fun disablingMailCancelsWaitingAutomaticReminders() {
        val received = ArrayBlockingQueue<List<MailAlert>>(8)
        val mail = MailDelivery({ TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }, english, 180) { _, alerts, _ ->
            received.add(alerts)
        }
        try {
            mail.configure(account)
            mail.onAlertsChanged(setOf("CRY"))
            assertEquals(listOf(MailAlert.CRY), received.poll(3, TimeUnit.SECONDS))
            mail.configure(null)
            assertEquals(null, received.poll(350, TimeUnit.MILLISECONDS))
        } finally {
            mail.close()
        }
    }

    @Test fun smtpLoopbackDeliversOneTextPartAndRejectsBadCredentials() {
        val settings = MailAccount("room@example.org", account.recipient, "example token", true,
            SmtpServer("relay.example.org", 2465, SmtpSecurity.TLS), "mailer-service")
        val session = AlertMail.session(settings.server)
        val properties = session.properties
        assertEquals("relay.example.org", properties.getProperty("mail.smtp.host"))
        assertEquals("2465", properties.getProperty("mail.smtp.port"))
        assertEquals("true", properties.getProperty("mail.smtp.ssl.enable"))
        assertEquals("true", properties.getProperty("mail.smtp.ssl.checkserveridentity"))

        // All protocol traffic in this test goes to a local fake SMTP server with dummy data.
        val loopback = InetAddress.getByName("127.0.0.1")
        properties.setProperty("mail.smtp.host", loopback.hostAddress)
        properties.setProperty("mail.smtp.ssl.enable", "false")
        ServerSocket(0, 2, loopback).use { server ->
            server.soTimeout = 5000
            properties.setProperty("mail.smtp.port", server.localPort.toString())
            val at = Instant.parse("2026-12-17T10:22:33Z")
            fun send(alerts: List<MailAlert>, text: MailText): MimeMessage {
                val captured = CompletableFuture.supplyAsync { exchange(server, settings, true) }
                AlertMail.submit(session, settings, alerts, at, text)
                val input = ByteArrayInputStream(captured.get(6, TimeUnit.SECONDS).toByteArray())
                return MimeMessage(session, input)
            }
            val message = send(listOf(MailAlert.CRY, MailAlert.DARK), chinese)
            assertTrue(message.isMimeType("text/plain"))
            assertEquals("BabyMoni · 2 项异常", message.subject)
            assertEquals(settings.recipient, message.allRecipients.single().toString())
            assertEquals(at, message.sentDate.toInstant())
            assertTrue(message.content.toString().contains("检测到持续哭声"))
            assertTrue(message.content.toString().contains("画面过暗"))
            assertTrue(message.content.toString().contains("请到床旁查看"))
            assertFalse(message.content.toString().contains(settings.code))

            val englishAlert = send(listOf(MailAlert.CRY, MailAlert.DARK), english)
            assertEquals("BabyMoni · 2 alerts", englishAlert.subject)
            assertTrue(englishAlert.content.toString().contains("Sustained crying detected"))
            assertTrue(englishAlert.content.toString().contains("Please check in person."))
            val englishTest = send(listOf(MailAlert.TEST), english)
            assertEquals("BabyMoni · Email alert test", englishTest.subject)
            assertTrue(englishTest.content.toString().contains("This is a test email"))

            val rejected = CompletableFuture.supplyAsync { exchange(server, settings, false) }
            assertThrows(AuthenticationFailedException::class.java) {
                AlertMail.submit(session, settings, listOf(MailAlert.TEST), at, english)
            }
            assertEquals("", rejected.get(6, TimeUnit.SECONDS))
        }
    }

    @Test fun startTlsRejectsServerThatDoesNotOfferEncryptionBeforeLogin() {
        val loopback = "127.0.0.1"
        val address = InetAddress.getByName(loopback)
        ServerSocket(0, 1, address).use { server ->
            server.soTimeout = 5000
            val config = SmtpServer(loopback, server.localPort, SmtpSecurity.STARTTLS)
            val session = AlertMail.session(config)
            assertEquals("true", session.properties.getProperty("mail.smtp.ssl.checkserveridentity"))
            assertEquals("true", session.properties.getProperty("mail.smtp.starttls.required"))
            val command = CompletableFuture.supplyAsync {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val output = socket.getOutputStream().bufferedWriter(Charsets.US_ASCII)
                    output.write("220 localhost\r\n")
                    output.flush()
                    assertTrue(input.readLine().startsWith("EHLO "))
                    output.write("250-localhost\r\n250 AUTH LOGIN\r\n")
                    output.flush()
                    input.readLine()
                }
            }
            assertThrows(MessagingException::class.java) {
                AlertMail.submit(session, account, listOf(MailAlert.TEST), Instant.now(), english)
            }
            val nextCommand = command.get(6, TimeUnit.SECONDS)
            assertTrue(nextCommand == null || nextCommand == "QUIT")
        }
    }

    private fun mailText(locale: Locale, folder: String): MailText {
        val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/strings.xml")).getElementsByTagName("string")
        val templates = (0 until strings.length).associate { index ->
            val entry = strings.item(index)
            entry.attributes.getNamedItem("name").nodeValue to entry.textContent
        }
        val namesById = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        return MailText { id, args -> String.format(locale, templates.getValue(namesById.getValue(id)), *args) }
    }

    private fun exchange(server: ServerSocket, account: MailAccount, accept: Boolean): String {
        server.accept().use { connection ->
            connection.soTimeout = 5000
            val input = connection.getInputStream().bufferedReader(Charsets.US_ASCII)
            val output = connection.getOutputStream().bufferedWriter(Charsets.US_ASCII)
            fun reply(line: String) {
                output.write(line + "\r\n")
                output.flush()
            }
            reply("220 localhost")
            assertTrue(input.readLine().startsWith("EHLO "))
            reply("250-localhost")
            reply("250 AUTH LOGIN")
            assertEquals("AUTH LOGIN", input.readLine())
            reply("334 VXNlcm5hbWU6")
            assertEquals(account.username, String(Base64.getDecoder().decode(input.readLine())))
            reply("334 UGFzc3dvcmQ6")
            assertEquals(account.code, String(Base64.getDecoder().decode(input.readLine())))
            if (!accept) {
                reply("535 Authentication failed")
                return ""
            }
            reply("235 Authenticated")
            assertEquals("MAIL FROM:<${account.sender}>", input.readLine())
            reply("250 Accepted")
            assertEquals("RCPT TO:<${account.recipient}>", input.readLine())
            reply("250 Accepted")
            assertEquals("DATA", input.readLine())
            reply("354 Start mail input")
            val data = StringBuilder()
            while (true) {
                val line = checkNotNull(input.readLine())
                if (line == ".") break
                data.append(line).append("\r\n")
            }
            reply("250 Accepted")
            return data.toString()
        }
    }
}
