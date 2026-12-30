package com.babymoni.bed

internal enum class Signal {
    IDLE, STARTING, AUDIO_OK, CRY, CALL, MIC_ERROR, FACE, LOCATING, FACE_MISSING, DARK, CAMERA_ERROR
}

internal class PresenceRule(private val missingMs: Long = 3000, private val recoveryMs: Long = 800) {
    private var missingSince: Long? = null
    private var visibleSince: Long? = null
    private var alert = false

    val alertActive: Boolean get() = alert

    fun sample(now: Long, detected: Boolean): Signal {
        if (detected) {
            missingSince = null
            val start = visibleSince ?: now.also { visibleSince = it }
            if (now - start >= recoveryMs) alert = false
            return Signal.FACE
        }
        visibleSince = null
        val start = missingSince ?: now.also { missingSince = it }
        if (now - start >= missingMs) alert = true
        return if (alert) Signal.FACE_MISSING else Signal.LOCATING
    }

    fun interrupt() {
        missingSince = null
        visibleSince = null
    }
}

internal object CryThreshold {
    const val MIN = 5
    const val MAX = 95
    const val DEFAULT = 25
}

internal class CryRule {
    private var start: Long? = null
    private var lastPositive: Long? = null
    private var positives = 0
    private var alert = false
    private var previousThreshold = CryThreshold.DEFAULT

    fun sample(now: Long, score: Float, threshold: Int = CryThreshold.DEFAULT): Signal {
        if (threshold != previousThreshold) {
            previousThreshold = threshold
            start = null
            lastPositive = null
            positives = 0
            alert = false
        }
        val elapsed = lastPositive?.let { now - it } ?: Long.MAX_VALUE
        if (elapsed >= 2200) alert = false
        if (elapsed > 1300) {
            start = null
            positives = 0
        }
        if (score >= threshold / 100f) {
            val first = start ?: now.also { start = it }
            lastPositive = now
            positives++
            if (now - first >= 3000 && positives >= 5) alert = true
        }
        return if (alert) Signal.CRY else Signal.AUDIO_OK
    }
}

internal data class Snapshot(val audio: Signal, val camera: Signal, val cryPeak: Float?)

internal class MonitorState(
    private val onAlertsChanged: (Set<String>) -> Unit = {},
    private val clock: () -> Long
) {
    private val cryScores = ArrayDeque<Pair<Long, Float>>()
    private val alerts = mutableSetOf<String>()
    private var publishedAlerts = emptySet<String>()
    private var generation = 0
    private var running = false
    private var cryEnabled = false
    private var callEnabled = false
    private var faceEnabled = false
    private val audioEnabled get() = cryEnabled || callEnabled
    private var started = 0L
    private var audio = Signal.IDLE
    private var camera = Signal.IDLE
    private var audioAt: Long? = null
    private var cameraAt: Long? = null

    @Synchronized fun start(cryEnabled: Boolean = true, faceEnabled: Boolean = true, callEnabled: Boolean = false): Int {
        require(cryEnabled || faceEnabled || callEnabled)
        this.cryEnabled = cryEnabled
        this.callEnabled = callEnabled
        this.faceEnabled = faceEnabled
        generation++
        running = true
        started = clock()
        audio = if (audioEnabled) Signal.STARTING else Signal.IDLE
        camera = if (faceEnabled) Signal.STARTING else Signal.IDLE
        audioAt = null
        cameraAt = null
        cryScores.clear()
        alerts.clear()
        publishAlerts(emptySet())
        return generation
    }

    @Synchronized fun stop(notifyPause: Boolean = true) {
        val wasRunning = running
        running = false
        generation++
        audio = Signal.IDLE
        camera = Signal.IDLE
        audioAt = null
        cameraAt = null
        cryScores.clear()
        alerts.clear()
        if (wasRunning) publishAlerts(if (notifyPause) setOf("MONITOR_PAUSED") else emptySet())
    }

    @Synchronized fun audioSample(session: Int, result: Signal, score: Float? = null) {
        if (!running || !audioEnabled || session != generation) return
        if ((result == Signal.CRY && !cryEnabled) || (result == Signal.CALL && !callEnabled)) return
        if (result != Signal.MIC_ERROR) {
            val now = clock()
            audioAt = now
            if (cryEnabled && score != null) {
                cryScores.addLast(now to score)
                while (cryScores.size > 24) cryScores.removeFirst()
            }
        } else {
            cryScores.clear()
        }
        audio = result
        updateAlert("MIC_ERROR", result == Signal.MIC_ERROR)
        if (result != Signal.MIC_ERROR) updateAlert("CRY", result == Signal.CRY)
        updateAlert("CALL", result == Signal.CALL)
        publishActiveAlerts()
    }

    @Synchronized fun cameraSample(session: Int, result: Signal, present: Boolean, recovered: Boolean) {
        if (!running || !faceEnabled || session != generation) return
        if (result != Signal.CAMERA_ERROR) cameraAt = clock()
        camera = result
        updateAlert("CAMERA_ERROR", result == Signal.CAMERA_ERROR)
        if (result != Signal.CAMERA_ERROR) {
            updateAlert("DARK", result == Signal.DARK)
            if (present && recovered) updateAlert("FACE_MISSING", false)
            if (result == Signal.FACE_MISSING) updateAlert("FACE_MISSING", true)
        }
        publishActiveAlerts()
    }

    private fun publishActiveAlerts() {
        // Earlier findings are no longer observable while the corresponding input is impaired.
        publishAlerts(alerts.filterTo(mutableSetOf()) { type ->
            when (type) {
                "CRY" -> audio != Signal.MIC_ERROR
                "FACE_MISSING" -> camera == Signal.FACE_MISSING || camera == Signal.FACE
                "DARK" -> camera != Signal.CAMERA_ERROR
                else -> true
            }
        })
    }

    private fun publishAlerts(current: Set<String>) {
        if (current == publishedAlerts) return
        publishedAlerts = current
        onAlertsChanged(current)
    }

    @Synchronized fun snapshot(): Snapshot {
        val now = clock()
        if (running) {
            if (audioEnabled && now - (audioAt ?: started) > 5000) audioSample(generation, Signal.MIC_ERROR)
            if (faceEnabled && now - (cameraAt ?: started) > 5000) cameraSample(generation, Signal.CAMERA_ERROR, false, false)
        }
        while (cryScores.isNotEmpty() && now - cryScores.first().first > 3000) cryScores.removeFirst()
        return Snapshot(audio, camera, cryScores.maxOfOrNull { it.second })
    }

    private fun updateAlert(event: String, active: Boolean) {
        if (active) alerts.add(event) else alerts.remove(event)
    }
}
