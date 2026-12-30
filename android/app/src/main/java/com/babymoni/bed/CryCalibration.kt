package com.babymoni.bed

internal object CryCalibration {
    fun triggers(scores: FloatArray, threshold: Int): Boolean {
        val rule = CryRule()
        return scores.indices.any { index ->
            rule.sample(index * CryClassifier.STEP_MS, scores[index], threshold) == Signal.CRY
        }
    }

    fun recommend(cry: FloatArray, background: FloatArray?, current: Int): Int? {
        return (CryThreshold.MIN..CryThreshold.MAX)
            .sortedBy { kotlin.math.abs(it - current) }
            .firstOrNull { threshold ->
                triggers(cry, threshold) && (background == null || !triggers(background, threshold))
            }
    }
}
