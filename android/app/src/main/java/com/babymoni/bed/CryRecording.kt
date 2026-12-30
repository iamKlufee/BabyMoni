package com.babymoni.bed

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

internal object CryRecording {
    const val MIN_SECONDS = 4
    const val MAX_SECONDS = 30

    class TooShort : Exception()

    fun scores(context: Context, uri: Uri, cancel: CancellationSignal): FloatArray {
        require(uri.scheme == "content")
        val pcm = decode(context, uri, cancel)
        if (pcm.count < MIN_SECONDS * CryClassifier.SAMPLE_RATE) throw TooShort()
        return CryClassifier(context).use { classifier ->
            FloatArray(1 + (pcm.count - CryClassifier.WINDOW) / CryClassifier.STEP) { index ->
                cancel.throwIfCanceled()
                classifier.score(pcm.samples, index * CryClassifier.STEP)
            }
        }
    }

    private fun decode(context: Context, uri: Uri, cancel: CancellationSignal): MonoPcm {
        val file = checkNotNull(context.contentResolver.openAssetFileDescriptor(uri, "r", cancel))
        return file.use {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file)
                val track = (0 until extractor.trackCount).first { index ->
                    extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                }
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                val codec = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
                try {
                    codec.configure(format, null, null, 0)
                    codec.start()
                    collect(extractor, codec, cancel)
                } finally {
                    codec.release()
                }
            } finally {
                extractor.release()
            }
        }
    }

    private fun collect(extractor: MediaExtractor, codec: MediaCodec, cancel: CancellationSignal): MonoPcm {
        var inputEnded = false
        var outputEnded = false
        var pcm: MonoPcm? = null
        val info = MediaCodec.BufferInfo()
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (!outputEnded && pcm?.full != true) {
            cancel.throwIfCanceled()
            check(SystemClock.elapsedRealtime() < deadline)
            if (!inputEnded) {
                val input = codec.dequeueInputBuffer(5_000)
                if (input >= 0) {
                    val buffer = checkNotNull(codec.getInputBuffer(input))
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        codec.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val output = codec.dequeueOutputBuffer(info, 5_000)
            when {
                output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(pcm == null || pcm.count == 0)
                    pcm = MonoPcm(codec.outputFormat)
                }
                output >= 0 -> {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val buffer = checkNotNull(codec.getOutputBuffer(output)).order(ByteOrder.nativeOrder())
                            buffer.limit(info.offset + info.size)
                            buffer.position(info.offset)
                            val target = pcm ?: MonoPcm(codec.outputFormat).also { pcm = it }
                            target.append(buffer)
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    } finally {
                        codec.releaseOutputBuffer(output, false)
                    }
                }
            }
        }
        return pcm ?: throw TooShort()
    }

    private class MonoPcm(format: MediaFormat) {
        val samples = ShortArray(MAX_SECONDS * CryClassifier.SAMPLE_RATE)
        var count = 0
            private set
        val full get() = count == samples.size
        private val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        private val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else AudioFormat.ENCODING_PCM_16BIT
        private val frameBytes = channels * when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> error("Unsupported PCM encoding")
        }
        private var remaining = rate
        private var weightedSum = 0.0

        init { check(rate > 0 && channels > 0) }

        fun append(buffer: ByteBuffer) {
            check(buffer.remaining() % frameBytes == 0)
            while (!full && buffer.remaining() >= frameBytes) {
                var sum = 0.0
                repeat(channels) {
                    sum += when (encoding) {
                        AudioFormat.ENCODING_PCM_8BIT -> ((buffer.get().toInt() and 0xff) - 128) * 256.0
                        AudioFormat.ENCODING_PCM_16BIT -> buffer.short.toDouble()
                        else -> buffer.float.toDouble() * 32768.0
                    }
                }
                val mono = sum / channels
                // Average the source frames that overlap each 16 kHz sample, across codec buffers.
                var units = CryClassifier.SAMPLE_RATE
                while (units > 0 && !full) {
                    val overlap = minOf(units, remaining)
                    weightedSum += mono * overlap
                    units -= overlap
                    remaining -= overlap
                    if (remaining == 0) {
                        samples[count++] = (weightedSum / rate).coerceIn(-32768.0, 32767.0).roundToInt().toShort()
                        remaining = rate
                        weightedSum = 0.0
                    }
                }
            }
        }
    }
}
