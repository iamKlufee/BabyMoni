package com.babymoni.bed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortCallRuleTest {
    @Test fun twoSeparateShortCallsAlertOnceAndThenClear() {
        val rule = ShortCallRule()
        assertFalse(rule.sample(0, true))
        assertFalse(rule.sample(300, true))
        assertFalse(rule.sample(600, false))
        assertFalse(rule.sample(900, true))
        assertTrue(rule.sample(1200, false))
        assertTrue(rule.sample(1500, false))
        assertFalse(rule.sample(6200, false))
    }

    @Test fun singleLongSoundAndDistantShortCallsAreNotASeries() {
        val rule = ShortCallRule()
        for (time in 0L..2400L step 300L) assertFalse(rule.sample(time, true))
        assertFalse(rule.sample(2700, false))
        assertFalse(rule.sample(3000, true))
        assertFalse(rule.sample(3300, false))
        assertFalse(rule.sample(8700, true))
        assertFalse(rule.sample(9000, false))
    }

    @Test fun microphoneInterruptDiscardsPartialSeriesAndClearVetoesWork() {
        val rule = ShortCallRule()
        assertFalse(rule.sample(0, true))
        assertFalse(rule.sample(300, false))
        rule.reset()
        assertFalse(rule.sample(600, true))
        assertFalse(rule.sample(900, false))
        assertTrue(ShortCallRule.isCandidate(call = 0.60f, cry = 0.12f, background = 0.20f))
        assertFalse(ShortCallRule.isCandidate(call = 0.60f, cry = 0.50f, background = 0.20f))
        assertFalse(ShortCallRule.isCandidate(call = 0.60f, cry = 0.12f, background = 0.65f))
        assertFalse(ShortCallRule.isCandidate(call = 0.25f, cry = 0.12f, background = 0.20f))
    }

    @Test fun callOnlyMonitoringPublishesDistinctEventAndKeepsCryCalibrationSeparate() {
        var now = 0L
        val alerts = mutableListOf<Set<String>>()
        val monitor = MonitorState({ alerts.add(it) }) { now }
        val session = monitor.start(cryEnabled = false, faceEnabled = false, callEnabled = true)
        monitor.audioSample(session, Signal.CRY, 0.8f)
        assertEquals(Signal.STARTING, monitor.snapshot().audio)
        monitor.audioSample(session, Signal.CALL, 0.2f)
        monitor.audioSample(session, Signal.CALL)
        val snapshot = monitor.snapshot()
        assertEquals(Signal.CALL, snapshot.audio)
        assertEquals(Signal.IDLE, snapshot.camera)
        assertNull(snapshot.cryPeak)
        assertEquals(setOf(MailAlert.CALL.name), alerts.last())
        now = 5100L
        assertEquals(Signal.MIC_ERROR, monitor.snapshot().audio)
        assertEquals(setOf("MIC_ERROR"), alerts.last())
    }
}
