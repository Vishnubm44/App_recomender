package com.example.appusage

import android.content.Context
import com.example.appusage.assetFilePath
import org.tensorflow.lite.Interpreter
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class OnDeviceBPR(
    context: Context,
    assetName: String = "bpr_ondevice.tflite",
    private val embDim: Int = 64
) : AutoCloseable {

    private val interpreter: Interpreter
    private val ckptFile = File(context.filesDir, "bpr_ckpt.ckpt")
    private val restored = AtomicBoolean(false)

    init {
        val modelPath = assetFilePath(context, assetName)
        interpreter = Interpreter(File(modelPath))
        interpreter.allocateTensors()
        if (ckptFile.exists()) restore()
    }

    /* ---------- helpers for 2.15+ ---------- */

    private fun runSig(
        sigKey: String,
        inputs: Map<String, Any>,
        outputs: Map<String, Any>
    ) {
        interpreter.runSignature(inputs, outputs, sigKey)
    }

    fun score(userId: Int, itemId: Int): Float {
        val inputs  = mapOf(
            "user"     to intArrayOf(userId),
            "pos_item" to intArrayOf(itemId),
            "neg_item" to intArrayOf(itemId)
        )
        val posBuf  = FloatArray(1)
        val negBuf = FloatArray(1)
        val outputs = mapOf("pos_score" to posBuf, "neg_score" to negBuf)
        runSig("infer", inputs, outputs)
        return posBuf[0]
    }

    fun trainStep(user: Int, pos: Int, neg: Int): Float {
        val inputs  = mapOf(
            "user"     to intArrayOf(user),
            "pos_item" to intArrayOf(pos),
            "neg_item" to intArrayOf(neg)
        )
        val lossBuf = FloatArray(1)
        val outputs = mapOf("loss" to lossBuf)
        runSig("train", inputs, outputs)
        return lossBuf[0]
    }

    fun save() {
        val inputs = mapOf("path" to ckptFile.absolutePath)
        runSig("save", inputs, emptyMap())
    }

    private fun restore() {
        if (restored.get()) return
        val inputs = mapOf("path" to ckptFile.absolutePath)
        runSig("restore", inputs, emptyMap())
        restored.set(true)
    }

    override fun close() = interpreter.close()
}
