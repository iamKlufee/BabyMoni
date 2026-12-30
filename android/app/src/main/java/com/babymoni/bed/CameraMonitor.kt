package com.babymoni.bed

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import java.io.File
import kotlin.math.abs

@Suppress("DEPRECATION")
internal class CameraMonitor(
    private val context: Context, private val state: MonitorState,
    private val overlay: (Int, RectF?) -> Unit, private val previewSize: (Int, Int, Int) -> Unit
) {
    private val thread = HandlerThread("BabyMoni camera").apply { start() }
    private val handler = Handler(thread.looper)
    private var camera: Camera? = null
    private var processing: FrameAnalysis? = null
    @Volatile private var focus = PointF(0.5f, 0.5f)

    fun target(x: Float, y: Float) {
        focus = PointF(x, y)
    }

    fun start(session: Int, surface: SurfaceTexture) {
        handler.post {
            release()
            try {
                val found = (0 until Camera.getNumberOfCameras()).firstOrNull { id ->
                    val info = Camera.CameraInfo().also { Camera.getCameraInfo(id, it) }
                    info.facing == Camera.CameraInfo.CAMERA_FACING_BACK
                } ?: error("No rear camera")
                val info = Camera.CameraInfo().also { Camera.getCameraInfo(found, it) }
                val opened = Camera.open(found)
                camera = opened
                val params = opened.parameters
                val supported = params.supportedPreviewSizes.filter { it.width <= 1280 && it.height <= 960 }
                val size = (supported.ifEmpty { params.supportedPreviewSizes })
                    .minByOrNull { abs(it.width - 640) + abs(it.height - 480) } ?: error("No preview size")
                params.setPreviewSize(size.width, size.height)
                params.previewFormat = ImageFormat.NV21
                if (Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO in params.supportedFocusModes.orEmpty()) {
                    params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO
                }
                opened.parameters = params
                opened.setDisplayOrientation(info.orientation)
                opened.setPreviewTexture(surface)
                opened.setErrorCallback { _, source ->
                    if (camera === source) {
                        release()
                        fault(session)
                    }
                }
                val rotated = info.orientation % 180 != 0
                previewSize(session, if (rotated) size.height else size.width, if (rotated) size.width else size.height)
                val analysis = FrameAnalysis(size.width, size.height, info.orientation)
                processing = analysis
                opened.setPreviewCallbackWithBuffer { data, source ->
                    if (camera === source && data != null) {
                        try {
                            analysis.sample(session, data)
                            source.addCallbackBuffer(data)
                        } catch (_: Exception) {
                            opened.setPreviewCallbackWithBuffer(null)
                            fault(session)
                        } catch (_: LinkageError) {
                            opened.setPreviewCallbackWithBuffer(null)
                            fault(session)
                        }
                    }
                }
                repeat(2) { opened.addCallbackBuffer(ByteArray(size.width * size.height * 3 / 2)) }
                opened.startPreview()
            } catch (_: Exception) {
                release()
                fault(session)
            } catch (_: LinkageError) {
                release()
                fault(session)
            }
        }
    }

    fun stop(surfaceToRelease: SurfaceTexture? = null) {
        val queued = handler.post {
            release()
            surfaceToRelease?.release()
        }
        if (!queued) surfaceToRelease?.release()
    }

    fun close() {
        stop()
        thread.quitSafely()
    }

    private fun release() {
        camera?.let {
            runCatching { it.setPreviewCallbackWithBuffer(null) }
            runCatching { it.stopPreview() }
            it.release()
        }
        camera = null
        processing?.close()
        processing = null
    }

    private fun fault(session: Int) {
        state.cameraSample(session, Signal.CAMERA_ERROR, false, false)
        overlay(session, null)
    }

    private inner class FrameAnalysis(private val width: Int, private val height: Int, private val rotation: Int) {
        private val detector: FaceDetectorYN
        private val raw: Mat
        private val rgb: Mat
        private val small: Mat
        private val upright: Mat
        private val faces: Mat
        private val rule = PresenceRule()
        private var last = -1000L
        private var darkSince: Long? = null

        init {
            check(OpenCVLoader.initLocal())
            val model = File(context.cacheDir, "yunet-2023mar.onnx")
            if (!model.exists()) context.assets.open("yunet.onnx").use { input ->
                val temp = File.createTempFile("yunet", ".onnx", context.cacheDir)
                try {
                    temp.outputStream().use { input.copyTo(it) }
                    check(temp.renameTo(model))
                } finally {
                    temp.delete()
                }
            }
            detector = FaceDetectorYN.create(model.path, "", Size(320.0, 320.0), 0.75f, 0.3f, 100)
            raw = Mat(height * 3 / 2, width, CvType.CV_8UC1)
            rgb = Mat()
            small = Mat()
            upright = Mat()
            faces = Mat()
        }

        fun sample(session: Int, bytes: ByteArray) {
            val now = SystemClock.elapsedRealtime()
            if (now - last < 250) return
            last = now
            var total = 0
            var count = 0
            for (offset in 0 until width * height step 223) {
                total += bytes[offset].toInt() and 255
                count++
            }
            if (total < count * 29) {
                val start = darkSince ?: now.also { darkSince = it }
                rule.interrupt()
                state.cameraSample(session, if (now - start >= 3000) Signal.DARK else Signal.LOCATING, false, false)
                overlay(session, null)
                return
            }
            darkSince = null
            raw.put(0, 0, bytes)
            Imgproc.cvtColor(raw, rgb, Imgproc.COLOR_YUV2BGR_NV21)
            val scale = 320.0 / maxOf(width, height)
            val analysisSize = Size((width * scale).toInt().toDouble(), (height * scale).toInt().toDouble())
            Imgproc.resize(rgb, small, analysisSize)
            val frame = when (rotation) {
                90 -> upright.also { Core.rotate(small, it, Core.ROTATE_90_CLOCKWISE) }
                180 -> upright.also { Core.rotate(small, it, Core.ROTATE_180) }
                270 -> upright.also { Core.rotate(small, it, Core.ROTATE_90_COUNTERCLOCKWISE) }
                else -> small
            }
            if (detector.inputSize != frame.size()) detector.inputSize = frame.size()
            detector.detect(frame, faces)
            val face = closest(frame.cols(), frame.rows(), focus)
            val signal = rule.sample(now, face != null)
            state.cameraSample(session, signal, face != null, !rule.alertActive)
            overlay(session, face)
        }

        private fun closest(w: Int, h: Int, target: PointF): RectF? {
            var best: RectF? = null
            var distance = 0.28f * 0.28f
            val result = FloatArray(15)
            for (row in 0 until faces.rows()) {
                faces.get(row, 0, result)
                val box = RectF(result[0] / w, result[1] / h,
                    (result[0] + result[2]) / w, (result[1] + result[3]) / h)
                val dx = box.centerX() - target.x
                val dy = box.centerY() - target.y
                val d = dx * dx + dy * dy
                if (d < distance) {
                    best = box
                    distance = d
                }
            }
            return best
        }

        fun close() {
            listOf(raw, rgb, small, upright, faces).forEach(Mat::release)
        }
    }
}
