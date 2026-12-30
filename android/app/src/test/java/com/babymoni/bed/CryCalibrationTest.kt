package com.babymoni.bed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CryCalibrationTest {
    @Test fun weakCryLowersThresholdOnlyAsMuchAsNeeded() {
        val cry = FloatArray(13) { if (it % 3 == 0) 0.20f else 0.04f }
        assertFalse(CryCalibration.triggers(cry, 25))
        assertTrue(CryCalibration.triggers(cry, 20))
        assertEquals(20, CryCalibration.recommend(cry, null, 25))
        assertEquals(15, CryCalibration.recommend(cry, null, 15))
    }

    @Test fun backgroundCanRequireARaiseOrRuleOutCalibration() {
        val cry = FloatArray(11) { 0.32f }
        val background = FloatArray(11) { 0.26f }
        assertEquals(27, CryCalibration.recommend(cry, background, 25))
        assertNull(CryCalibration.recommend(cry, cry, 25))
    }

    @Test fun briefCryAndSilenceDoNotGetARecommendation() {
        val brief = FloatArray(20) { if (it < 10) 0.99f else 0f }
        assertNull(CryCalibration.recommend(brief, null, 25))
        assertNull(CryCalibration.recommend(FloatArray(20), null, 25))
    }
}
