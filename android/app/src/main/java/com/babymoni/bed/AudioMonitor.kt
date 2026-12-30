package com.babymoni.bed

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.media.MediaRecorder
import android.os.SystemClock
import java.util.concurrent.Executors

internal class AudioMonitor(private val context: Context, private val state: MonitorState) {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile var threshold = CryThreshold.DEFAULT
    @Volatile private var active = 0
    private var recorder: AudioRecord? = null

    @Synchronized fun start(session: Int, cryEnabled: Boolean, callEnabled: Boolean) {
        active = session
        executor.execute { if (active == session) capture(session, cryEnabled, callEnabled) }
    }

    @Synchronized fun stop() {
        active = 0
        runCatching { recorder?.stop() }
    }

    fun close() {
        stop()
        executor.shutdown()
    }

    @SuppressLint("MissingPermission")
    private fun capture(session: Int, cryEnabled: Boolean, callEnabled: Boolean) {
        var record: AudioRecord? = null
        try {
            CryClassifier(context).use { classifier ->
                val window = CryClassifier.WINDOW
                val minimum = AudioRecord.getMinBufferSize(CryClassifier.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT)
                check(minimum > 0)
                val audio = AudioRecord(MediaRecorder.AudioSource.MIC, CryClassifier.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum * 2, 32_000))
                record = audio
                synchronized(this) {
                    if (active != session) return
                    check(audio.state == AudioRecord.STATE_INITIALIZED)
                    recorder = audio
                    audio.startRecording()
                    check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                }
                val samples = ShortArray(window)
                val step = CryClassifier.STEP
                var cryRule = CryRule()
                val callRule = ShortCallRule()
                var filled = 0
                while (active == session) {
                    val count = audio.read(samples, filled, window - filled, AudioRecord.READ_BLOCKING)
                    check(count > 0)
                    filled += count
                    if (filled < window) continue
                    if (Build.VERSION.SDK_INT >= 29 && audio.activeRecordingConfiguration?.isClientSilenced == true) {
                        cryRule = CryRule()
                        callRule.reset()
                        state.audioSample(session, Signal.MIC_ERROR)
                    } else {
                        val score = classifier.score(samples)
                        val now = SystemClock.elapsedRealtime()
                        val cry = cryEnabled && cryRule.sample(now, score, threshold) == Signal.CRY
                        val signal = when {
                            cry -> {
                                callRule.reset()
                                Signal.CRY
                            }
                            callEnabled && callRule.sample(now, classifier.isShortCallCandidate(score)) -> Signal.CALL
                            else -> Signal.AUDIO_OK
                        }
                        state.audioSample(session, signal, score.takeIf { cryEnabled })
                    }
                    samples.copyInto(samples, startIndex = step)
                    filled = window - step
                }
            }
        } catch (_: Exception) {
            state.audioSample(session, Signal.MIC_ERROR)
        } catch (_: LinkageError) {
            state.audioSample(session, Signal.MIC_ERROR)
        } finally {
            synchronized(this) {
                if (recorder === record) recorder = null
                runCatching { record?.stop() }
                record?.release()
            }
        }
    }
}
