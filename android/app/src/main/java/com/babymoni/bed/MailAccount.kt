package com.babymoni.bed

import javax.mail.internet.InternetAddress

internal enum class SmtpSecurity(val label: String) {
    TLS("SSL/TLS"),
    STARTTLS("STARTTLS")
}

internal class MailValidationException(val messageRes: Int) : IllegalArgumentException()

internal data class SmtpServer(val host: String, val port: Int, val security: SmtpSecurity) {
    init {
        if (host.length !in 1..253 || !host.split('.').all { hostnameLabel.matches(it) }) {
            throw MailValidationException(R.string.error_smtp_host)
        }
        if (port !in 1..65535) throw MailValidationException(R.string.error_smtp_port)
    }

    companion object {
        private val hostnameLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
    }
}

internal enum class MailProvider(val labelRes: Int, val server: SmtpServer?) {
    GMAIL(R.string.provider_gmail, SmtpServer("smtp.gmail.com", 465, SmtpSecurity.TLS)),
    YAHOO(R.string.provider_yahoo, SmtpServer("smtp.mail.yahoo.com", 465, SmtpSecurity.TLS)),
    ICLOUD(R.string.provider_icloud, SmtpServer("smtp.mail.me.com", 587, SmtpSecurity.STARTTLS)),
    NETEASE_163(R.string.provider_netease_163, SmtpServer("smtp.163.com", 465, SmtpSecurity.TLS)),
    NETEASE_126(R.string.provider_netease_126, SmtpServer("smtp.126.com", 465, SmtpSecurity.TLS)),
    QQ(R.string.provider_qq, SmtpServer("smtp.qq.com", 465, SmtpSecurity.TLS)),
    CUSTOM(R.string.provider_custom, null)
}

internal class MailAccount(
    val sender: String,
    val recipient: String,
    val code: String,
    val enabled: Boolean,
    val server: SmtpServer = checkNotNull(MailProvider.QQ.server),
    val username: String = sender
) {
    init {
        if (!validAddress(sender)) throw MailValidationException(R.string.error_sender)
        if (!validAddress(recipient)) throw MailValidationException(R.string.error_recipient)
        if (username.isBlank() || username.length > 254 || username.any { it.isISOControl() }) {
            throw MailValidationException(R.string.error_smtp_username)
        }
        if (code.isBlank() || code.length > 1024 || code.any { it.isISOControl() }) {
            throw MailValidationException(R.string.error_smtp_code)
        }
    }

    fun matchesLogin(from: String, server: SmtpServer, username: String) =
        sender == from && this.server == server && this.username == username

    fun encode() = listOf("2", sender, recipient, code, enabled.toString(),
        server.host, server.port.toString(), server.security.name, username).joinToString("\n")

    companion object {
        fun decode(value: String): MailAccount {
            val parts = value.split('\n')
            // Releases 0.1.2 and 0.1.3 only stored a QQ mailbox and its authorization code.
            if (parts.size == 4) return MailAccount(parts[0], parts[1], parts[2], parts[3].toBooleanStrict())
            require(parts.size == 9 && parts[0] == "2")
            val server = SmtpServer(parts[5], parts[6].toInt(), SmtpSecurity.valueOf(parts[7]))
            return MailAccount(parts[1], parts[2], parts[3], parts[4].toBooleanStrict(), server, parts[8])
        }

        private val addressPattern = Regex("[A-Za-z0-9._+%-]+@[A-Za-z0-9.-]+[.][A-Za-z]{2,63}")

        private fun validAddress(value: String): Boolean =
            value.length in 5..254 && value.matches(addressPattern) &&
                runCatching { InternetAddress(value, true).validate() }.isSuccess
    }
}
