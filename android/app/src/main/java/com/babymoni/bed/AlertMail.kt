package com.babymoni.bed

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.mail.Message
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage

internal fun interface MailText {
    operator fun invoke(resource: Int, vararg args: Any): String
}

internal enum class MailAlert(val titleRes: Int) {
    TEST(R.string.alert_test),
    CRY(R.string.alert_cry),
    CALL(R.string.alert_call),
    FACE_MISSING(R.string.alert_face_missing),
    DARK(R.string.alert_dark),
    CAMERA_ERROR(R.string.alert_camera_error),
    MIC_ERROR(R.string.alert_mic_error),
    MONITOR_PAUSED(R.string.alert_monitor_paused)
}

internal object AlertMail {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX", Locale.ROOT)

    fun session(server: SmtpServer): Session = Session.getInstance(Properties().apply {
        setProperty("mail.smtp.host", server.host)
        setProperty("mail.smtp.port", server.port.toString())
        setProperty("mail.smtp.auth", "true")
        setProperty("mail.smtp.ssl.enable", (server.security == SmtpSecurity.TLS).toString())
        setProperty("mail.smtp.ssl.checkserveridentity", "true")
        val startTls = server.security == SmtpSecurity.STARTTLS
        setProperty("mail.smtp.starttls.enable", startTls.toString())
        setProperty("mail.smtp.starttls.required", startTls.toString())
        setProperty("mail.smtp.connectiontimeout", "8000")
        setProperty("mail.smtp.timeout", "10000")
        setProperty("mail.smtp.writetimeout", "10000")
        setProperty("mail.smtp.quitwait", "false")
    })

    fun title(alerts: List<MailAlert>, text: MailText): String =
        alerts.singleOrNull()?.let { text(it.titleRes) } ?: text(R.string.mail_alert_count, alerts.size)

    fun submit(session: Session, account: MailAccount, alerts: List<MailAlert>, timestamp: Instant, text: MailText) {
        val eventTime = stamp.format(timestamp.atZone(ZoneId.systemDefault()))
        val body = if (alerts == listOf(MailAlert.TEST)) {
            text(R.string.mail_test_body)
        } else {
            alerts.joinToString("\r\n") { text(it.titleRes) } + "\r\n" + text(R.string.mail_check_bedside)
        }
        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(account.sender, "BabyMoni", "UTF-8"))
            setRecipient(Message.RecipientType.TO, InternetAddress(account.recipient))
            setSubject(text(R.string.mail_subject, title(alerts, text)), "UTF-8")
            sentDate = Date.from(timestamp)
            setText("$body\r\n" + text(R.string.mail_checked_at, eventTime), "UTF-8")
            saveChanges()
        }
        val transport = session.getTransport("smtp")
        try {
            transport.connect(account.username, account.code)
            transport.sendMessage(message, message.allRecipients)
        } finally {
            // A QUIT failure after DATA acceptance must not trigger a duplicate email.
            runCatching { transport.close() }
        }
    }
}
