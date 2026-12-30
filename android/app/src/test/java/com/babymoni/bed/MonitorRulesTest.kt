package com.babymoni.bed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MonitorRulesTest {
    @Test fun shortCryDoesNotAlertAndSustainedCryCanRearm() {
        val rule = CryRule()
        assertEquals(Signal.AUDIO_OK, rule.sample(0, 0.8f))
        assertEquals(Signal.AUDIO_OK, rule.sample(300, 0.8f))
        assertEquals(Signal.AUDIO_OK, rule.sample(1500, 0.1f))
        for (now in 2000L..4700L step 300) {
            assertEquals(Signal.AUDIO_OK, rule.sample(now, 0.8f))
        }
        assertEquals(Signal.CRY, rule.sample(5000, 0.8f))
        assertEquals(Signal.CRY, rule.sample(6500, 0.1f))
        assertEquals(Signal.AUDIO_OK, rule.sample(7300, 0.1f))
        for (now in 8000L..10_700L step 300) {
            val score = if (now % 600 == 200L) 0.8f else 0.1f
            assertEquals(Signal.AUDIO_OK, rule.sample(now, score))
        }
        assertEquals(Signal.CRY, rule.sample(11_000, 0.8f))
    }

    @Test fun faceLossRequiresFreshFramesAndStableRecovery() {
        val rule = PresenceRule()
        assertEquals(Signal.LOCATING, rule.sample(0, false))
        assertEquals(Signal.FACE, rule.sample(1500, true))
        assertEquals(Signal.LOCATING, rule.sample(2500, false))
        rule.interrupt()
        assertEquals(Signal.LOCATING, rule.sample(6000, false))
        assertEquals(Signal.FACE_MISSING, rule.sample(9000, false))
        assertEquals(Signal.FACE, rule.sample(9200, true))
        assertEquals(Signal.FACE_MISSING, rule.sample(9450, false))
        rule.sample(9600, true)
        rule.sample(10_400, true)
        assertEquals(Signal.LOCATING, rule.sample(10_500, false))
    }

    @Test fun highSensitivityPicksUpWeakIntermittentScoresWithoutAlertingOnAShortCry() {
        val low = CryRule()
        val high = CryRule()
        for (now in 0L..3600L step 300) {
            val score = if (now % 900 == 0L) 0.20f else 0.05f
            assertEquals(Signal.AUDIO_OK, low.sample(now, score, 35))
            val expected = if (now == 3600L) Signal.CRY else Signal.AUDIO_OK
            assertEquals(expected, high.sample(now, score, 15))
        }

        val brief = CryRule()
        for (now in 0L..4500L step 300) {
            val score = if (now <= 600L) 0.80f else 0.05f
            assertEquals(Signal.AUDIO_OK, brief.sample(now, score, 15))
        }
    }

    @Test fun changingThresholdRestartsTheDetectionWindow() {
        val rule = CryRule()
        for (now in 0L..2700L step 300) {
            assertEquals(Signal.AUDIO_OK, rule.sample(now, 0.26f, 25))
        }
        assertEquals(Signal.AUDIO_OK, rule.sample(3000L, 0.32f, 31))
        for (now in 3300L..5700L step 300) {
            assertEquals(Signal.AUDIO_OK, rule.sample(now, 0.32f, 31))
        }
        assertEquals(Signal.CRY, rule.sample(6000L, 0.32f, 31))
        assertEquals(Signal.AUDIO_OK, rule.sample(6300L, 0.32f, 34))
    }

    @Test fun recentCryScoreExpiresAndClearsOnMicFault() {
        var now = 0L
        val monitor = MonitorState { now }
        val session = monitor.start()
        monitor.audioSample(session, Signal.AUDIO_OK, 0.42f)
        now = 1000
        monitor.audioSample(session, Signal.AUDIO_OK, 0.12f)
        assertEquals(0.42f, monitor.snapshot().cryPeak)
        now = 3100
        assertEquals(0.12f, monitor.snapshot().cryPeak)
        monitor.audioSample(session, Signal.MIC_ERROR)
        assertNull(monitor.snapshot().cryPeak)
    }

    @Test fun stalledCameraDoesNotReplaceAudioOrRepeatTheSameAlertUpdate() {
        var now = 0L
        val alerts = mutableListOf<Set<String>>()
        val monitor = MonitorState({ alerts.add(it) }) { now }
        val session = monitor.start()
        monitor.cameraSample(session, Signal.FACE, present = true, recovered = true)
        now = 5100
        monitor.audioSample(session, Signal.CRY)

        val status = monitor.snapshot()
        assertEquals(Signal.CAMERA_ERROR, status.camera)
        assertEquals(Signal.CRY, status.audio)
        monitor.snapshot()
        assertEquals(listOf(setOf("CRY"), setOf("CRY", "CAMERA_ERROR")), alerts)

        monitor.stop()
        monitor.audioSample(session, Signal.CRY)
        assertEquals(Signal.IDLE, monitor.snapshot().audio)
        assertEquals(setOf("MONITOR_PAUSED"), alerts.last())
    }

    @Test fun onlyEnabledChannelAcceptsSamplesAndReportsFaults() {
        var now = 0L
        val mail = mutableListOf<Set<String>>()
        val monitor = MonitorState({ mail.add(it) }) { now }
        val crySession = monitor.start(cryEnabled = true, faceEnabled = false)
        monitor.cameraSample(crySession, Signal.FACE_MISSING, present = false, recovered = false)
        now = 5100L
        monitor.audioSample(crySession, Signal.CRY)
        val cry = monitor.snapshot()
        assertEquals(Signal.IDLE, cry.camera)
        assertEquals(Signal.CRY, cry.audio)
        assertEquals(setOf("CRY"), mail.last())

        monitor.stop()
        val faceSession = monitor.start(cryEnabled = false, faceEnabled = true)
        monitor.audioSample(faceSession, Signal.MIC_ERROR)
        monitor.cameraSample(crySession, Signal.DARK, present = false, recovered = false)
        now += 5100L
        val face = monitor.snapshot()
        assertEquals(Signal.IDLE, face.audio)
        assertEquals(Signal.CAMERA_ERROR, face.camera)
        assertEquals(setOf("CAMERA_ERROR"), mail.last())
        assertThrows(IllegalArgumentException::class.java) { monitor.start(cryEnabled = false, faceEnabled = false) }
    }

    @Test fun languageChangeClearsAlertsWithoutSendingAPauseAlert() {
        val alerts = mutableListOf<Set<String>>()
        val monitor = MonitorState({ alerts.add(it) }) { 0L }
        val session = monitor.start()
        monitor.audioSample(session, Signal.CRY)

        monitor.stop(notifyPause = false)
        val restarted = monitor.start()
        monitor.audioSample(session, Signal.CRY)
        assertEquals(Signal.STARTING, monitor.snapshot().audio)
        monitor.audioSample(restarted, Signal.CRY)
        assertEquals(listOf(setOf("CRY"), emptySet(), setOf("CRY")), alerts)
    }
}
