package com.babymoni.bed

internal class ShortCallRule {
    private var segmentStartedAt: Long? = null
    private var lastShortCallAt: Long? = null
    private var alertUntil = Long.MIN_VALUE

    fun reset() {
        segmentStartedAt = null
        lastShortCallAt = null
        alertUntil = Long.MIN_VALUE
    }

    fun sample(now: Long, candidate: Boolean): Boolean {
        if (candidate) {
            if (segmentStartedAt == null) segmentStartedAt = now
        } else {
            val started = segmentStartedAt
            if (started != null) {
                segmentStartedAt = null
                if (now - started <= MAX_SEGMENT_MS) {
                    val previous = lastShortCallAt
                    if (previous != null && now - previous <= SERIES_MS) alertUntil = now + SERIES_MS
                    lastShortCallAt = now
                } else {
                    lastShortCallAt = null
                }
            }
        }
        return now < alertUntil
    }

    companion object {
        private const val MAX_SEGMENT_MS = 1800L
        private const val SERIES_MS = 5000L

        fun isCandidate(call: Float, cry: Float, background: Float): Boolean =
            call >= 0.30f && cry < 0.25f && call > background
    }
}
