package com.babymoni.bed

import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.mail.AuthenticationFailedException
import javax.mail.SendFailedException

internal class MailDelivery(
    private val clock: () -> Long,
    private val text: MailText,
    private val intervalMs: Long = 15_000,
    private val submit: (MailAccount, List<MailAlert>, Instant) -> Unit = { account, alerts, time ->
        AlertMail.submit(AlertMail.session(account.server), account, alerts, time, text)
    }
) {
    private val worker = ScheduledThreadPoolExecutor(1).apply {
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    @Volatile var account: MailAccount? = null
        private set
    @Volatile var status = ""
        private set
    @Volatile var testing = false
        private set
    private var configuration = 0L
    private var authFailed = false
    private var active = emptyList<MailAlert>()
    private var automaticScheduled = false
    private var nextAutomaticAt = 0L

    @Synchronized fun configure(value: MailAccount?) {
        configuration++
        account = value
        testing = false
        authFailed = false
        status = ""
        scheduleAutomatic()
    }

    @Synchronized fun onAlertsChanged(types: Set<String>) {
        active = MailAlert.values().filter { it != MailAlert.TEST && it.name in types }
        scheduleAutomatic()
    }

    @Synchronized fun test() {
        val destination = account ?: return
        if (testing || worker.isShutdown) return
        val revision = configuration
        val queuedAt = clock()
        testing = true
        val description = text(MailAlert.TEST.titleRes)
        status = text(R.string.mail_waiting, description)
        worker.execute {
            synchronized(this) {
                if (revision != configuration) return@execute
                if (clock() - queuedAt >= 30_000) {
                    testing = false
                    status = text(R.string.mail_timeout)
                    return@execute
                }
                status = text(R.string.mail_sending, description)
            }
            val error = runCatching { submit(destination, listOf(MailAlert.TEST), Instant.now()) }.exceptionOrNull()
            synchronized(this) {
                if (revision != configuration) return@execute
                testing = false
                report(description, error)
                scheduleAutomatic()
            }
        }
    }

    // Every call happens under the monitor lock or from a synchronized method.
    private fun scheduleAutomatic() {
        if (automaticScheduled || worker.isShutdown || !canSendAutomatically()) return
        automaticScheduled = true
        val delay = (nextAutomaticAt - clock()).coerceAtLeast(0L)
        worker.schedule(::sendCurrentAlerts, delay, TimeUnit.MILLISECONDS)
    }

    private fun canSendAutomatically() = account?.enabled == true && !authFailed && active.isNotEmpty()

    private fun sendCurrentAlerts() {
        val destination: MailAccount
        val alerts: List<MailAlert>
        val revision: Long
        val description: String
        synchronized(this) {
            if (!canSendAutomatically()) {
                automaticScheduled = false
                return
            }
            destination = checkNotNull(account)
            alerts = active
            revision = configuration
            // A pause is a single status change. Sustained detection and collection alerts can repeat.
            if (alerts == listOf(MailAlert.MONITOR_PAUSED)) active = emptyList()
            description = AlertMail.title(alerts, text)
            status = text(R.string.mail_sending, description)
        }
        val error = runCatching { submit(destination, alerts, Instant.now()) }.exceptionOrNull()
        synchronized(this) {
            nextAutomaticAt = clock() + intervalMs
            automaticScheduled = false
            if (revision == configuration) report(description, error)
            scheduleAutomatic()
        }
    }

    private fun report(description: String, error: Throwable?) {
        val outcome = when (error) {
            null -> {
                authFailed = false
                text(R.string.mail_server_accepted)
            }
            is AuthenticationFailedException -> {
                authFailed = true
                text(R.string.mail_login_failed)
            }
            is SendFailedException -> text(R.string.mail_rejected)
            else -> text(R.string.mail_unconfirmed)
        }
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        status = text(R.string.mail_outcome, time, description, outcome)
    }

    @Synchronized fun close() {
        active = emptyList()
        worker.shutdown()
    }
}
