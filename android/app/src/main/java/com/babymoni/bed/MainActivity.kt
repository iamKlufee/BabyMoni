package com.babymoni.bed

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.util.Locale
import kotlin.math.min

class MainActivity : Activity(), TextureView.SurfaceTextureListener {
    private val ink by lazy { getColor(R.color.baby_ink) }
    private val primary by lazy { getColor(R.color.baby_primary) }
    private val muted by lazy { getColor(R.color.baby_muted) }
    private val alert by lazy { getColor(R.color.baby_alert) }
    private val lavender by lazy { getColor(R.color.baby_lavender) }
    private val line by lazy { getColor(R.color.baby_line) }
    private val handler = Handler(Looper.getMainLooper())
    private val mail = MailDelivery(SystemClock::elapsedRealtime, MailText { id, args -> getString(id, *args) })
    private val state = MonitorState(mail::onAlertsChanged, SystemClock::elapsedRealtime)
    private lateinit var mailStorage: EncryptedSetting
    private lateinit var mailSettings: Button
    private lateinit var mailTest: Button
    private lateinit var mailStatus: TextView
    private var mailReadFailed = false
    private lateinit var camera: CameraMonitor
    private lateinit var audio: AudioMonitor
    private lateinit var calibration: CryCalibrationDialog
    private lateinit var preview: TextureView
    private lateinit var overlay: FaceOverlay
    private lateinit var frame: FrameLayout
    private lateinit var previewPlaceholder: TextView
    private lateinit var previewHint: TextView
    private lateinit var monitorSummary: TextView
    private lateinit var faceOption: Switch
    private lateinit var cryOption: Switch
    private lateinit var callOption: Switch
    private lateinit var audioStatus: TextView
    private lateinit var cryReading: TextView
    private lateinit var crySetting: Button
    private lateinit var cryCalibration: Button
    private lateinit var cameraStatus: TextView
    private lateinit var toggle: Button
    private var visible = false
    private var switchingLanguage = false
    private var resumeMonitoring = false
    private var session = 0
    private var captureStarted = false
    private var requestedStart = false
    private var previewSourceWidth = 0
    private var previewSourceHeight = 0

    private val refresh = object : Runnable {
        override fun run() {
            if (!visible) return
            render()
            handler.postDelayed(this, 700)
        }
    }

    override fun attachBaseContext(base: Context) {
        val tag = base.getSharedPreferences(LANGUAGE_SETTINGS, MODE_PRIVATE).getString(LANGUAGE_TAG, "").orEmpty()
        val context = if (tag.isEmpty()) base else base.createConfigurationContext(Configuration().apply {
            setLocale(Locale.forLanguageTag(tag))
        })
        super.attachBaseContext(context)
    }

    private fun chooseLanguage() {
        val settings = getSharedPreferences(LANGUAGE_SETTINGS, MODE_PRIVATE)
        val tags = listOf("", "zh-CN", "en")
        val current = settings.getString(LANGUAGE_TAG, "").orEmpty()
        val labels = arrayOf(
            getString(R.string.language_system),
            getString(R.string.language_zh),
            getString(R.string.language_en)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.language)
            .setSingleChoiceItems(labels, tags.indexOf(current)) { picker, which ->
                picker.dismiss()
                val selected = tags[which]
                if (selected != current) {
                    switchingLanguage = true
                    resumeMonitoring = session != 0
                    settings.edit().putString(LANGUAGE_TAG, selected).apply()
                    recreate()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        mailStorage = EncryptedSetting(this, "mail", "account", "BabyMoniMailV1")
        val savedAccount = runCatching { mailStorage.read()?.let { MailAccount.decode(it) } }
        mailReadFailed = savedAccount.isFailure
        mail.configure(savedAccount.getOrNull())
        audio = AudioMonitor(this, state)
        val preferences = getPreferences(MODE_PRIVATE)
        val previousThreshold = when (preferences.getString("crySensitivity", null)) {
            "LOW" -> 35
            "HIGH" -> 15
            else -> CryThreshold.DEFAULT
        }
        audio.threshold = preferences.getInt("cryThreshold", previousThreshold)
            .coerceIn(CryThreshold.MIN, CryThreshold.MAX)
        calibration = CryCalibrationDialog(this, { audio.threshold }, ::formatThreshold, ::saveCryThreshold)
        camera = CameraMonitor(this, state, { current, rect ->
            handler.post {
                if (current == session) {
                    overlay.face = rect
                    overlay.invalidate()
                }
            }
        }, { current, width, height ->
            handler.post { if (current == session) resizePreview(width, height) }
        })
        buildUi()
        resumeMonitoring = savedInstanceState?.getBoolean(RESUME_MONITORING) == true
        if (savedInstanceState?.getBoolean("calibrationOpen") == true) calibration.show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("calibrationOpen", calibration.isShowing)
        outState.putBoolean(RESUME_MONITORING, resumeMonitoring)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        calibration.onActivityResult(requestCode, resultCode, data)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        if (resumeMonitoring && !switchingLanguage) {
            resumeMonitoring = false
            startMonitoring(true)
        }
        handler.post(refresh)
    }

    override fun onStop() {
        visible = false
        handler.removeCallbacks(refresh)
        stopMonitoring(notifyPause = !switchingLanguage)
        super.onStop()
    }

    override fun onDestroy() {
        calibration.close()
        mail.close()
        audio.close()
        camera.close()
        super.onDestroy()
    }

    private fun render() {
        val snapshot = state.snapshot()
        val canChoose = session == 0 && !requestedStart
        faceOption.isEnabled = canChoose
        cryOption.isEnabled = canChoose
        callOption.isEnabled = canChoose
        val audioEnabled = cryOption.isChecked || callOption.isChecked
        toggle.isEnabled = !requestedStart && (session != 0 || faceOption.isChecked || audioEnabled)
        toggle.text = if (session == 0) getString(R.string.start_monitoring) else getString(R.string.pause_monitoring)
        val needsAttention = isAlert(snapshot.audio) || isAlert(snapshot.camera)
        val summary = when {
            requestedStart -> getString(R.string.waiting_permissions)
            session == 0 -> getString(R.string.monitoring_paused)
            snapshot.audio == Signal.CRY -> getString(R.string.alert_cry)
            snapshot.audio == Signal.CALL -> getString(R.string.alert_call)
            snapshot.camera == Signal.FACE_MISSING -> getString(R.string.alert_face_missing)
            needsAttention -> getString(R.string.check_monitor)
            else -> getString(R.string.monitoring)
        }
        if (monitorSummary.text != summary) monitorSummary.text = summary
        monitorSummary.setTextColor(if (needsAttention) alert else ink)
        audioStatus.text = getString(R.string.microphone_status, if (audioEnabled) label(snapshot.audio) else getString(R.string.state_off))
        audioStatus.setTextColor(statusColor(snapshot.audio))
        val peak = snapshot.cryPeak?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "—"
        cryReading.text = getString(R.string.cry_peak, peak)
        crySetting.text = getString(R.string.threshold_setting, formatThreshold(audio.threshold))
        val audioControls = if (cryOption.isChecked) View.VISIBLE else View.GONE
        cryReading.visibility = audioControls
        crySetting.visibility = audioControls
        cryCalibration.visibility = audioControls
        cryCalibration.isEnabled = canChoose
        cryCalibration.text = if (session == 0) getString(R.string.calibrate_cry) else getString(R.string.pause_to_calibrate)
        val previewVisibility = if (faceOption.isChecked) View.VISIBLE else View.GONE
        frame.visibility = previewVisibility
        previewHint.visibility = if (faceOption.isChecked && session != 0) View.VISIBLE else View.GONE
        previewPlaceholder.visibility = if (session == 0) View.VISIBLE else View.GONE
        overlay.importantForAccessibility = if (session == 0) View.IMPORTANT_FOR_ACCESSIBILITY_NO
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        val previewHeight = dp(if (session == 0) 96 else 182)
        if (frame.layoutParams.height != previewHeight) {
            frame.layoutParams = frame.layoutParams.apply { height = previewHeight }
        }
        cameraStatus.text = getString(R.string.camera_status, if (faceOption.isChecked) label(snapshot.camera) else getString(R.string.state_off))
        cameraStatus.setTextColor(statusColor(snapshot.camera))
        val account = mail.account
        mailSettings.text = if (account?.enabled == true) getString(R.string.mail_settings_enabled) else getString(R.string.mail_settings_disabled)
        mailTest.visibility = if (account != null) View.VISIBLE else View.GONE
        mailTest.isEnabled = !mail.testing
        mailStatus.text = when {
            mailReadFailed -> getString(R.string.mail_read_failed)
            mail.status.isNotEmpty() -> mail.status
            account == null -> getString(R.string.mail_not_configured)
            account.enabled -> getString(R.string.mail_automatic_enabled)
            else -> getString(R.string.mail_automatic_disabled)
        }
    }

    private fun isAlert(signal: Signal) = when (signal) {
        Signal.CRY, Signal.CALL, Signal.MIC_ERROR, Signal.FACE_MISSING, Signal.DARK, Signal.CAMERA_ERROR -> true
        else -> false
    }

    private fun statusColor(signal: Signal) = when {
        isAlert(signal) -> alert
        signal == Signal.AUDIO_OK || signal == Signal.FACE -> getColor(R.color.baby_ready)
        else -> muted
    }

    private fun label(signal: Signal) = getString(when (signal) {
        Signal.IDLE -> R.string.state_paused
        Signal.STARTING -> R.string.state_starting
        Signal.AUDIO_OK -> R.string.state_listening
        Signal.CRY -> R.string.alert_cry
        Signal.CALL -> R.string.alert_call
        Signal.MIC_ERROR -> R.string.sensor_error
        Signal.FACE -> R.string.face_detected
        Signal.LOCATING -> R.string.face_locating
        Signal.FACE_MISSING -> R.string.alert_face_missing
        Signal.DARK -> R.string.dark_status
        Signal.CAMERA_ERROR -> R.string.sensor_error
    })

    private fun startMonitoring(ask: Boolean) {
        if (!visible || requestedStart || session != 0) return
        val cryEnabled = cryOption.isChecked
        val faceEnabled = faceOption.isChecked
        val callEnabled = callOption.isChecked
        val audioEnabled = cryEnabled || callEnabled
        if (!audioEnabled && !faceEnabled) return
        val permissions = buildList {
            if (faceEnabled) add(Manifest.permission.CAMERA)
            if (audioEnabled) add(Manifest.permission.RECORD_AUDIO)
        }
        val missing = permissions.filter { !granted(it) }
        if (ask && missing.isNotEmpty()) {
            requestedStart = true
            render()
            requestPermissions(missing.toTypedArray(), MONITOR_PERMISSIONS)
            return
        }
        session = state.start(cryEnabled, faceEnabled, callEnabled)
        if (audioEnabled) {
            if (granted(Manifest.permission.RECORD_AUDIO)) audio.start(session, cryEnabled, callEnabled)
            else state.audioSample(session, Signal.MIC_ERROR)
        }
        if (faceEnabled) {
            if (granted(Manifest.permission.CAMERA)) preview.surfaceTexture?.let { startCapture(it) }
            else state.cameraSample(session, Signal.CAMERA_ERROR, false, false)
        }
        render()
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, result: IntArray) {
        super.onRequestPermissionsResult(code, permissions, result)
        if (code == MONITOR_PERMISSIONS && requestedStart) {
            requestedStart = false
            if (permissions.any { !granted(it) }) {
                message(getString(R.string.permissions_missing))
            }
            startMonitoring(false)
        }
    }

    private fun startCapture(surface: SurfaceTexture) {
        if (session != 0 && faceOption.isChecked && !captureStarted && granted(Manifest.permission.CAMERA)) {
            captureStarted = true
            camera.start(session, surface)
        }
    }

    private fun stopMonitoring(notifyPause: Boolean = true) {
        if (session == 0) return
        session = 0
        state.stop(notifyPause)
        audio.stop()
        camera.stop()
        captureStarted = false
        overlay.face = null
        overlay.invalidate()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        startCapture(surface)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        captureStarted = false
        camera.stop(surface)
        return false
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun resizePreview(width: Int, height: Int) {
        previewSourceWidth = width
        previewSourceHeight = height
        fitPreview()
    }

    private fun fitPreview() {
        if (frame.width == 0 || frame.height == 0 || previewSourceWidth == 0 || previewSourceHeight == 0) return
        val scale = min(frame.width.toFloat() / previewSourceWidth, frame.height.toFloat() / previewSourceHeight)
        val width = (previewSourceWidth * scale).toInt()
        val height = (previewSourceHeight * scale).toInt()
        val image = frame.getChildAt(0)
        if (image.layoutParams.width != width || image.layoutParams.height != height) {
            image.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
        }
    }

    private fun formatThreshold(value: Int) = String.format(Locale.ROOT, "%.2f", value / 100f)

    private fun saveCryThreshold(value: Int) {
        audio.threshold = value
        getPreferences(MODE_PRIVATE).edit().putInt("cryThreshold", value).apply()
        render()
    }

    private fun chooseCryThreshold() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(8))
        }
        val selected = text(formatThreshold(audio.threshold), 24, ink)
        val slider = SeekBar(this).apply {
            max = CryThreshold.MAX - CryThreshold.MIN
            progress = audio.threshold - CryThreshold.MIN
            keyProgressIncrement = 1
            contentDescription = getString(R.string.cry_threshold_accessibility)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    selected.text = formatThreshold(progress + CryThreshold.MIN)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        form.addView(selected)
        form.addView(slider)
        form.addView(text(getString(R.string.cry_threshold_hint, formatThreshold(CryThreshold.DEFAULT)), 14, muted))
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.cry_threshold)
            .setView(form)
            .setNeutralButton(R.string.restore_default, null)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                saveCryThreshold(slider.progress + CryThreshold.MIN)
            }
            .show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            slider.progress = CryThreshold.DEFAULT - CryThreshold.MIN
        }
    }

    private fun editMail() {
        val current = mail.account
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(10), dp(22), dp(8))
        }
        fun field(
            label: String,
            value: String?,
            fieldType: Int,
            parent: LinearLayout = form
        ): EditText {
            parent.addView(text(label, 14, muted))
            return EditText(this).apply {
                isSingleLine = true
                inputType = fieldType
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                setText(value)
                parent.addView(this)
            }
        }
        val providers = MailProvider.values()
        var provider = if (current == null) providers.first() else providers.firstOrNull {
            it.server == current.server && current.username == current.sender
        } ?: MailProvider.CUSTOM
        var security = if (provider == MailProvider.CUSTOM) current?.server?.security ?: SmtpSecurity.TLS
            else SmtpSecurity.TLS
        val providerButton = button(getString(provider.labelRes)) {}
        form.addView(text(getString(R.string.smtp_service), 14, muted))
        form.addView(providerButton)
        val custom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        form.addView(custom)
        val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val addressType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val host = field(getString(R.string.smtp_host), current?.server?.host, plain, custom)
        host.hint = "smtp.example.org"
        val port = field(getString(R.string.smtp_port), (current?.server?.port ?: 465).toString(), InputType.TYPE_CLASS_NUMBER, custom)
        val encryption = button(security.label) {}
        custom.addView(text(getString(R.string.smtp_connection_security), 14, muted))
        custom.addView(encryption)
        val username = field(getString(R.string.smtp_username), current?.username?.takeIf { it != current.sender }, plain, custom)
        username.hint = getString(R.string.smtp_username_hint)
        val sender = field(getString(R.string.sender_email), current?.sender, addressType)
        val code = field(getString(R.string.smtp_code), null,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val recipient = field(getString(R.string.recipient_email), current?.recipient, addressType)
        recipient.hint = getString(R.string.recipient_hint)
        fun showProviderOptions() {
            providerButton.setText(provider.labelRes)
            custom.visibility = if (provider == MailProvider.CUSTOM) View.VISIBLE else View.GONE
            code.hint = if (current == null) getString(R.string.smtp_code_hint)
                else getString(R.string.smtp_code_hint_saved)
        }
        showProviderOptions()
        providerButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.pick_smtp_service)
                .setSingleChoiceItems(providers.map { getString(it.labelRes) }.toTypedArray(), provider.ordinal) { picker, which ->
                    if (providers[which] != provider) code.text.clear()
                    provider = providers[which]
                    showProviderOptions()
                    picker.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        encryption.setOnClickListener {
            val options = SmtpSecurity.values()
            AlertDialog.Builder(this)
                .setTitle(R.string.pick_smtp_security)
                .setSingleChoiceItems(options.map { it.label }.toTypedArray(), security.ordinal) { picker, which ->
                    security = options[which]
                    encryption.text = security.label
                    picker.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        val enabled = CheckBox(this).apply {
            text = getString(R.string.automatic_mail)
            isChecked = current?.enabled == true
        }
        form.addView(enabled)
        form.addView(text(getString(R.string.automatic_mail_hint), 14, muted))
        val warning = text("", 14, alert)
        form.addView(warning)
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.mail_alerts)
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
        if (current != null || mailReadFailed) builder.setNeutralButton(R.string.clear_mail_configuration, null)
        val dialog = builder.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        fun save(value: MailAccount?) {
            try {
                mailStorage.write(value?.encode())
                mail.configure(value)
                mailReadFailed = false
                dialog.dismiss()
                render()
            } catch (_: Exception) {
                warning.text = getString(R.string.mail_save_failed)
            }
        }
        dialog.setOnDismissListener { code.text.clear() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { save(null) }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val from = sender.text.toString().trim()
            val to = recipient.text.toString().trim()
            try {
                val server = provider.server ?: SmtpServer(
                    host.text.toString().trim().lowercase(Locale.ROOT),
                    port.text.toString().trim().toIntOrNull() ?: 0,
                    security
                )
                val login = if (provider == MailProvider.CUSTOM) username.text.toString().trim().ifEmpty { from } else from
                val entered = code.text.toString()
                val secret = if (provider == MailProvider.CUSTOM) entered else entered.filterNot { it.isWhitespace() }
                val password = secret.ifEmpty {
                    current?.takeIf { it.matchesLogin(from, server, login) }?.code.orEmpty()
                }
                save(MailAccount(from, to, password, enabled.isChecked, server, login))
            } catch (error: MailValidationException) {
                warning.setText(error.messageRes)
            }
        }
    }

    private fun buildUi() {
        val body = column().apply { setPadding(dp(20), dp(14), dp(20), dp(26)) }
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(body)
        })
        body.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.babymoni_mark)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(39), dp(39)))
            addView(text(getString(R.string.app_name), 24, ink, bold = true), LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(11)
            })
            addView(button(getString(R.string.language), action = ::chooseLanguage))
        })
        body.addSpaced(buildMonitorHeader(), 16)
        body.addSpaced(heading(getString(R.string.monitor_options)), 21)

        val preferences = getPreferences(MODE_PRIVATE)
        faceOption = monitorOption(getString(R.string.face_monitor), preferences.getBoolean("monitorFace", true))
        cryOption = monitorOption(getString(R.string.cry_monitor), preferences.getBoolean("monitorCry", true))
        callOption = monitorOption(getString(R.string.call_monitor), preferences.getBoolean("monitorCall", false))
        body.addSpaced(card().apply {
            addSpaced(faceOption, 0)
            cameraStatus = text("", 14, muted)
            addView(cameraStatus)
            addSpaced(buildPreview(), 12, dp(96))
            previewHint = text(getString(R.string.preview_hint), 13, muted)
            addSpaced(previewHint, 8)
        }, 10)
        body.addSpaced(card().apply {
            addSpaced(cryOption, 0)
            addSpaced(callOption, 0)
            audioStatus = text("", 14, muted)
            addView(audioStatus)
            cryReading = text("", 13, muted)
            addSpaced(cryReading, 4)
            crySetting = button(getString(R.string.cry_threshold), action = ::chooseCryThreshold)
            cryCalibration = button(getString(R.string.calibrate_cry), action = calibration::show)
            addSpaced(crySetting, 12)
            addSpaced(cryCalibration, 6)
        }, 10)

        body.addSpaced(buildMailCard(), 22)
        body.addSpaced(text(getString(R.string.check_in_person), 13, muted).apply { gravity = Gravity.CENTER }, 18)
        body.addSpaced(button(getString(R.string.about_babymoni), action = ::showAbout), 12)
        faceOption.setOnCheckedChangeListener { _, checked ->
            preferences.edit().putBoolean("monitorFace", checked).apply()
            render()
        }
        cryOption.setOnCheckedChangeListener { _, checked ->
            preferences.edit().putBoolean("monitorCry", checked).apply()
            render()
        }
        callOption.setOnCheckedChangeListener { _, checked ->
            preferences.edit().putBoolean("monitorCall", checked).apply()
            render()
        }
    }

    private fun buildMonitorHeader() = column().apply {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(lavender, getColor(R.color.baby_peach))).apply { cornerRadius = dp(24).toFloat() }
        setPadding(dp(16), dp(10), dp(16), dp(16))
        addView(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(column().apply {
                addView(text(getString(R.string.baby_monitor), 13, primary, bold = true))
                monitorSummary = text(getString(R.string.monitoring_paused), 25, ink, bold = true).apply {
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                addSpaced(monitorSummary, 4)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.nursery_moon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(92), dp(92)))
        })
        toggle = button(getString(R.string.start_monitoring), primaryAction = true) {
            if (session == 0) startMonitoring(true) else stopMonitoring()
            render()
        }
        addSpaced(toggle, 4)
    }

    private fun buildPreview(): FrameLayout {
        frame = FrameLayout(this).apply {
            background = panel(Color.rgb(37, 29, 43), 16)
            clipToOutline = true
            addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) fitPreview()
            }
        }
        val image = FrameLayout(this)
        preview = TextureView(this).apply { surfaceTextureListener = this@MainActivity }
        overlay = FaceOverlay(this)
        image.addView(preview, FrameLayout.LayoutParams(-1, -1))
        image.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        frame.addView(image, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        previewPlaceholder = text(getString(R.string.preview_placeholder), 14, muted).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(lavender)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        frame.addView(previewPlaceholder, FrameLayout.LayoutParams(-1, -1))
        return frame
    }

    private fun buildMailCard() = card().apply {
        addView(text(getString(R.string.mail_alerts), 16, ink, bold = true))
        mailStatus = text("", 14, muted)
        addSpaced(mailStatus, 4)
        mailSettings = button(getString(R.string.mail_settings), action = ::editMail)
        mailTest = button(getString(R.string.send_test_email)) {
            mail.test()
            render()
        }
        addSpaced(mailSettings, 12)
        addSpaced(mailTest, 6)
    }

    private fun showAbout() {
        val content = column().apply { setPadding(dp(22), dp(8), dp(22), dp(14)) }
        content.addView(text(getString(R.string.about_description), 15, ink))
        content.addSpaced(heading(getString(R.string.about_story_title)), 16)
        content.addSpaced(text(getString(R.string.about_story), 15, ink), 4)
        content.addSpaced(heading(getString(R.string.about_model_credits)), 16)

        fun addEntry(name: Int, details: Int, document: Int, assetName: String) {
            val documentTitle = getString(document)
            content.addSpaced(text(getString(name), 16, ink, bold = true), 14)
            content.addSpaced(text(getString(details), 14, muted), 4)
            content.addSpaced(button(getString(R.string.about_read_document, documentTitle)) {
                showAboutDocument(documentTitle, assetName)
            }, 6)
        }

        addEntry(
            R.string.about_yamnet_name, R.string.about_yamnet_details,
            R.string.about_apache_license, "Apache-2.0.txt"
        )
        addEntry(
            R.string.about_yunet_name, R.string.about_yunet_details,
            R.string.about_mit_license, "YuNet-MIT.txt"
        )
        addEntry(
            R.string.about_audioset_name, R.string.about_audioset_details,
            R.string.about_audioset_notice, "AudioSet-NOTICE.txt"
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.about_babymoni)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showAboutDocument(title: String, assetName: String) {
        val document = try {
            assets.open(assetName).bufferedReader().use { it.readText() }
        } catch (_: IOException) {
            getString(R.string.about_document_unavailable)
        }
        val body = text(document, 14, ink).apply {
            setPadding(dp(22), dp(8), dp(22), dp(14))
            setTextIsSelectable(true)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card() = column().apply {
        background = panel(getColor(R.color.baby_surface), 20).apply { setStroke(dp(1), line) }
        setPadding(dp(14), dp(11), dp(14), dp(14))
    }

    private fun LinearLayout.addSpaced(view: View, top: Int, height: Int = -2) {
        addView(view, LinearLayout.LayoutParams(-1, height).apply { topMargin = dp(top) })
    }

    private fun heading(title: String) = text(title, 19, ink, bold = true).apply {
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun monitorOption(title: String, checked: Boolean) = Switch(this).apply {
        text = title
        isChecked = checked
        minHeight = dp(48)
        textSize = 17f
        setTextColor(ink)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(title: String, primaryAction: Boolean = false, action: () -> Unit) = Button(this).apply {
        val disabled = intArrayOf(-android.R.attr.state_enabled)
        text = title
        textSize = 15f
        isAllCaps = false
        minHeight = dp(48)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(ColorStateList(arrayOf(disabled, intArrayOf()),
            intArrayOf(muted, if (primaryAction) Color.WHITE else primary)))
        val base = StateListDrawable().apply {
            addState(disabled, panel(line, 14))
            addState(intArrayOf(), panel(if (primaryAction) primary else lavender, 14))
        }
        background = RippleDrawable(ColorStateList.valueOf(0x24604581), base, null)
        stateListAnimator = null
        setOnClickListener { action() }
    }

    private fun panel(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun message(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

    private inner class FaceOverlay(context: Context) : View(context) {
        var face: RectF? = null
        private var targetX = 0.5f
        private var targetY = 0.5f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = getColor(R.color.baby_viewfinder)
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }

        init { contentDescription = getString(R.string.face_area_accessibility) }

        override fun onDraw(canvas: Canvas) {
            val box = face
            if (box != null) {
                canvas.drawRoundRect(box.left * width, box.top * height, box.right * width,
                    box.bottom * height, dp(6).toFloat(), dp(6).toFloat(), paint)
            } else if (session != 0) {
                canvas.drawCircle(targetX * width, targetY * height, dp(10).toFloat(), paint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                targetX = (event.x / width).coerceIn(0f, 1f)
                targetY = (event.y / height).coerceIn(0f, 1f)
                camera.target(targetX, targetY)
                performClick()
                invalidate()
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    private companion object {
        const val LANGUAGE_SETTINGS = "language_preferences"
        const val LANGUAGE_TAG = "language_tag"
        const val RESUME_MONITORING = "resume_monitoring"
        const val MONITOR_PERMISSIONS = 30
    }
}
