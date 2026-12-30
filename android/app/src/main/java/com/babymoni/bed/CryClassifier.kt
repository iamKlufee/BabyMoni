package com.babymoni.bed

import android.content.Context
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class CryClassifier(context: Context) : AutoCloseable {
    private val labels = context.assets.open("yamnet_label_list.txt").bufferedReader().use { it.readLines() }
    private val cryIndex = labels.indexOf("Baby cry, infant cry")
    private val callIndices = indices("Shout", "Yell", "Children shouting", "Screaming")
    private val backgroundIndices = indices("Conversation", "Narration, monologue", "Television")
    private val input = buffer(WINDOW * Float.SIZE_BYTES)
    private val output = buffer(labels.size * Float.SIZE_BYTES)
    private val interpreter: Interpreter

    init {
        check(cryIndex == 20)
        val model = context.assets.open("yamnet.tflite").use { it.readBytes() }
        val bytes = buffer(model.size).apply {
            put(model)
            rewind()
        }
        val candidate = Interpreter(bytes, Interpreter.Options().setNumThreads(2))
        try {
            val inputTensor = candidate.getInputTensor(0)
            val outputTensor = candidate.getOutputTensor(0)
            check(inputTensor.dataType() == DataType.FLOAT32 && inputTensor.numElements() == WINDOW)
            check(outputTensor.dataType() == DataType.FLOAT32 && outputTensor.numElements() == labels.size)
        } catch (error: Throwable) {
            candidate.close()
            throw error
        }
        interpreter = candidate
    }

    fun score(samples: ShortArray, start: Int = 0): Float {
        input.clear()
        for (index in start until start + WINDOW) input.putFloat(samples[index] / 32768f)
        input.rewind()
        output.clear()
        interpreter.run(input, output)
        return readScore(cryIndex)
    }

    // Read the same inference output as score() from the current audio window.
    fun isShortCallCandidate(cryScore: Float): Boolean = ShortCallRule.isCandidate(
        callIndices.maxOf(::readScore), cryScore, backgroundIndices.maxOf(::readScore)
    )

    private fun indices(vararg names: String) = names.map { name ->
        labels.indexOf(name).also { check(it >= 0) }
    }

    private fun readScore(index: Int) = output.getFloat(index * Float.SIZE_BYTES).also { check(it.isFinite()) }

    override fun close() = interpreter.close()

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW = 15_600
        const val STEP_MS = 300L
        const val STEP = (SAMPLE_RATE * STEP_MS / 1000).toInt()

        private fun buffer(size: Int) = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
    }
}
