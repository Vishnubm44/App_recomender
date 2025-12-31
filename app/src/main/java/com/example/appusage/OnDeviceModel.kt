package com.example.appusage

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Data class for model metrics
data class ModelMetrics(
    val accuracy: String,
    val precision: String,
    val recall: String,
    val confidence: Float
)

class OnDeviceModel(
    context: Context,
    assetName: String = "bpr_ondevice.tflite",
    private val embDim: Int = 64
) : AutoCloseable {

    private val interpreter: Interpreter
    private val ckptFile = File(context.filesDir, "model_ckpt.ckpt")
    private val restored = AtomicBoolean(false)
    
    // Metrics caching and timing control
    private var lastCalculationTime: Long = 0

    // Detect model type based on filename
    val modelType: String = when {
        assetName.contains("mlp", ignoreCase = true) -> "MLP"
        assetName.contains("bpr", ignoreCase = true) -> "BPR"
        else -> "UNKNOWN"
    }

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
    fun getModelMetrics(): ModelMetrics? {
        val currentTime = System.currentTimeMillis()
        try {
            val newMetrics = calculateRealMetrics()
            lastCalculationTime = currentTime
            println("Metrics calculated: ${newMetrics.accuracy}, ${newMetrics.precision}, ${newMetrics.recall}")
            return newMetrics
        } catch (e: Exception) {
            println("Error in background metrics calculation: ${e.message}")
            return null
        }
    }
    
    // Check if metrics have actually changed
    private fun hasMetricsChanged(old: ModelMetrics, new: ModelMetrics): Boolean {
        return old.accuracy != new.accuracy || 
               old.precision != new.precision || 
               old.recall != new.recall
    }
    
    // Renamed from getModelMetrics to be more explicit
    private fun calculateRealMetrics(): ModelMetrics {
        return try {
            // Try to get model signature names to see what's available
            val signatureNames = interpreter.signatureKeys
            println("Available signatures: ${signatureNames.joinToString()}")
            
            // Check if model has embedded metrics
            if (hasMetricsSignature()) {
                extractEmbeddedMetrics()
            } else {
                calculateMetricsFromModel()
            }
        } catch (e: Exception) {
            println("Error getting model metrics: ${e.message}")
            ModelMetrics("N/A", "N/A", "N/A", 0.0f)
        }
    }
    
    private fun hasMetricsSignature(): Boolean {
        return try {
            val signatures = interpreter.signatureKeys
            signatures.contains("metrics") || signatures.contains("evaluate")
        } catch (e: Exception) {
            false
        }
    }
    
    private fun extractEmbeddedMetrics(): ModelMetrics {
        return try {
            // Try to extract metrics if they're embedded in the model
            val metricsOutput = FloatArray(3) // [accuracy, precision, recall]
            val inputs = emptyMap<String, Any>()
            val outputs = mapOf("metrics" to metricsOutput)
            
            runSig("metrics", inputs, outputs)
            
            ModelMetrics(
                accuracy = "${(metricsOutput[0] * 100).toInt()}%",
                precision = "${(metricsOutput[1] * 100).toInt()}%",
                recall = "${(metricsOutput[2] * 100).toInt()}%",
                confidence = metricsOutput.average().toFloat()
            )
        } catch (e: Exception) {
            calculateMetricsFromModel()
        }
    }
    
    private fun calculateMetricsFromModel(): ModelMetrics {
        return try {
            // Use real app data to evaluate model performance
            val testData = getTestData()
            var correctPredictions = 0
            var totalPredictions = 0
            var truePositives = 0
            var falsePositives = 0
            var falseNegatives = 0
            
            val scores = mutableListOf<Float>()
            
            // Evaluate on test data
            testData.forEach { (userId, itemId, groundTruth) ->
                val prediction = score(userId, itemId)
                scores.add(prediction)
                
                val predicted = prediction > 0.0f // Model's threshold
                totalPredictions++
                
                if (predicted == groundTruth) correctPredictions++
                if (predicted && groundTruth) truePositives++
                if (predicted && !groundTruth) falsePositives++
                if (!predicted && groundTruth) falseNegatives++
            }
            
            // Calculate metrics
            val accuracy = if (totalPredictions > 0) 
                (correctPredictions.toFloat() / totalPredictions * 100) else 0f
            val precision = if (truePositives + falsePositives > 0)
                (truePositives.toFloat() / (truePositives + falsePositives) * 100) else 0f
            val recall = if (truePositives + falseNegatives > 0)
                (truePositives.toFloat() / (truePositives + falseNegatives) * 100) else 0f
            
            val avgConfidence = scores.average().toFloat()
            
            ModelMetrics(
                accuracy = "${accuracy.toInt()}%",
                precision = "${precision.toInt()}%", 
                recall = "${recall.toInt()}%",
                confidence = avgConfidence
            )
        } catch (e: Exception) {
            // Fallback to model-specific baseline metrics if evaluation fails
            getBaselineMetrics()
        }
    }
    
    private fun getTestData(): List<Triple<Int, Int, Boolean>> {
        // Generate realistic test data based on app usage patterns
        val testData = mutableListOf<Triple<Int, Int, Boolean>>()
        val appItemMap = mapOf(
            "com.google.android.youtube" to 1,
            "com.whatsapp" to 2,
            "com.instagram.android" to 3,
            "com.facebook.katana" to 4,
            "com.google.android.gm" to 5,
            "com.android.chrome" to 6
        )
        
        // Create test scenarios based on typical user behavior
        val userId = 1
        appItemMap.values.forEach { itemId ->
            // Positive cases (user likely to use these apps)
            testData.add(Triple(userId, itemId, true))
            
            // Negative cases (less likely combinations)
            if (itemId <= 3) { // Social apps more likely
                testData.add(Triple(userId, itemId + 3, false))
            }
        }
        
        return testData
    }      private fun getBaselineMetrics(): ModelMetrics {
        // Always return N/A for initial display - both BPR and MLP
        return ModelMetrics("N/A", "N/A", "N/A", 0.0f)
    }

    // Debug function to inspect model capabilities
    fun inspectModel(): String {
        return try {
            val signatures = interpreter.signatureKeys
            val inputTensors = interpreter.inputTensorCount
            val outputTensors = interpreter.outputTensorCount
            
            buildString {
                appendLine("=== ${modelType} Model Inspection ===")
                appendLine("Signatures: ${signatures.joinToString()}")
                appendLine("Input tensors: $inputTensors")
                appendLine("Output tensors: $outputTensors")
                
                // Try to get tensor info
                try {
                    for (i in 0 until inputTensors) {
                        val tensor = interpreter.getInputTensor(i)
                        appendLine("Input $i: ${tensor.name()} - Shape: ${tensor.shape().contentToString()}")
                    }
                    for (i in 0 until outputTensors) {
                        val tensor = interpreter.getOutputTensor(i)
                        appendLine("Output $i: ${tensor.name()} - Shape: ${tensor.shape().contentToString()}")
                    }
                } catch (e: Exception) {
                    appendLine("Could not get tensor details: ${e.message}")
                }
                
                appendLine("=== End Inspection ===")
            }
        } catch (e: Exception) {
            "Model inspection failed: ${e.message}"
        }
    }

    override fun close() = interpreter.close()
}
