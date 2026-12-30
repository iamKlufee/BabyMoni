package com.babymoni.bed

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.CancellationSignal
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

internal class CryCalibrationDialog(
    private val activity: Activity,
    private val currentThreshold: () -> Int,
    private val formatThreshold: (Int) -> String,
    private val saveThreshold: (Int) -> Unit
) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor()
    private val context = activity.applicationContext
    private var dialog: AlertDialog? = null
    private lateinit var cryButton: Button
    private lateinit var backgroundButton: Button
    private lateinit var removeBackground: Button
    private lateinit var status: TextView
    private lateinit var result: TextView
    private var cry: FloatArray? = null
    private var background: FloatArray? = null
    private var suggestion: Int? = null
    private var pending: CancellationSignal? = null
    val isShowing get() = dialog?.isShowing == true

    fun show() {
        val padding = (22 * activity.resources.displayMetrics.density).toInt()
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        form.addView(TextView(activity).apply {
            text = activity.getString(R.string.calibration_instructions, CryRecording.MIN_SECONDS, CryRecording.MAX_SECONDS)
        })
        cryButton = form.addButton { pick(CRY_FILE) }
        backgroundButton = form.addButton { pick(BACKGROUND_FILE) }
        removeBackground = form.addButton {
            background = null
            render()
        }.apply { text = activity.getString(R.string.calibration_remove_background) }
        status = TextView(activity).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        result = TextView(activity).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        form.addView(status)
        form.addView(result)
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.calibrate_cry)
            .setView(ScrollView(activity).apply { addView(form) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.calibration_save) { _, _ -> suggestion?.let(saveThreshold) }
            .create().apply {
                setOnDismissListener { dismissed ->
                    if (dialog === dismissed) {
                        pending?.cancel()
                        pending = null
                        cry = null
                        background = null
                        suggestion = null
                        dialog = null
                    }
                }
                show()
            }
        render()
    }

    @Suppress("DEPRECATION")
    private fun pick(request: Int) {
        try {
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "audio/*"
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            }, request)
        } catch (_: ActivityNotFoundException) {
            render(activity.getString(R.string.calibration_picker_missing))
        }
    }

    fun onActivityResult(request: Int, code: Int, data: Intent?) {
        if (request != CRY_FILE && request != BACKGROUND_FILE) return
        val uri = data?.data ?: return
        if (code != Activity.RESULT_OK || !isShowing || pending != null) return
        val cancel = CancellationSignal()
        val isCry = request == CRY_FILE
        pending = cancel
        render(activity.getString(if (isCry) R.string.calibration_analyzing_cry else R.string.calibration_analyzing_background))
        executor.execute {
            var problem = activity.getString(R.string.calibration_cannot_read)
            val scores = try {
                CryRecording.scores(context, uri, cancel)
            } catch (_: CryRecording.TooShort) {
                problem = activity.getString(R.string.calibration_recording_short, CryRecording.MIN_SECONDS)
                null
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                problem = activity.getString(R.string.calibration_model_error)
                null
            }
            activity.runOnUiThread {
                if (pending === cancel && isShowing) {
                    pending = null
                    if (scores != null) {
                        if (isCry) cry = scores else background = scores
                    }
                    render(if (scores == null) problem else "")
                }
            }
        }
    }

    private fun render(message: String = "") {
        val current = currentThreshold()
        val cryScores = cry
        val backgroundScores = background
        val proposed = cryScores?.let { CryCalibration.recommend(it, backgroundScores, current) }
        suggestion = proposed
        cryButton.text = if (cryScores == null) activity.getString(R.string.calibration_pick_cry) else activity.getString(R.string.calibration_replace_cry)
        backgroundButton.text = if (backgroundScores == null) activity.getString(R.string.calibration_pick_background) else activity.getString(R.string.calibration_replace_background)
        removeBackground.visibility = if (backgroundScores == null) View.GONE else View.VISIBLE
        val idle = pending == null
        cryButton.isEnabled = idle
        backgroundButton.isEnabled = idle
        removeBackground.isEnabled = idle
        status.text = message
        status.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        val currentValue = formatThreshold(current)
        val thresholdSummary = when {
            cryScores == null -> activity.getString(R.string.calibration_current, currentValue)
            proposed == current -> activity.getString(R.string.calibration_current_works, currentValue)
            proposed != null -> activity.getString(R.string.calibration_suggestion, currentValue, formatThreshold(proposed))
            !CryCalibration.triggers(cryScores, CryThreshold.MIN) -> activity.getString(R.string.calibration_no_sustained_cry)
            else -> activity.getString(R.string.calibration_background_triggered)
        }
        result.text = if (proposed == null) {
            thresholdSummary
        } else {
            val hint = if (backgroundScores == null) R.string.calibration_add_background else R.string.calibration_background_clear
            "$thresholdSummary\n${activity.getString(hint)}"
        }
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = idle && proposed != null && proposed != current
    }

    override fun close() {
        pending?.cancel()
        pending = null
        dialog?.dismiss()
        executor.shutdownNow()
    }

    private fun LinearLayout.addButton(action: () -> Unit) = Button(activity).apply {
        isAllCaps = false
        setOnClickListener { action() }
        addView(this)
    }

    private companion object {
        const val CRY_FILE = 31
        const val BACKGROUND_FILE = 32
    }
}
