package com.example.appusage

import android.annotation.SuppressLint
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.room.*
import com.example.appusage.ui.theme.AppUsageTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.animation.*
import com.example.appusage. OnDeviceBPR
import androidx.core.content.edit

//import org.tensorflow.lite.Interpreter
//import java.nio.ByteBuffer
//import java.nio.ByteOrder

fun assetFilePath(context: Context, assetName: String): String {
    val file = File(context.filesDir, assetName)
    if (file.exists()) return file.absolutePath

    context.assets.open(assetName).use { inputStream ->
        FileOutputStream(file).use { outputStream ->
            inputStream.copyTo(outputStream)
        }
    }
    return file.absolutePath
}

fun getReadableAppName(packageManager: PackageManager, packageName: String): String {
    try {
        val appInfo = packageManager.getApplicationInfo(packageName, 0)
        val appLabel = packageManager.getApplicationLabel(appInfo)
        if (appLabel != null && appLabel.toString().isNotEmpty()) {
            return appLabel.toString()
        }
    } catch (e: Exception) { }
    
    return when {
        packageName.contains("instagram") -> "Instagram"
        packageName.contains("facebook") || packageName.contains("fb") -> "Facebook"
        packageName.contains("twitter") || packageName.contains("x.android") -> "Twitter/X"
        packageName.contains("whatsapp") -> "WhatsApp"
        packageName.contains("snapchat") -> "Snapchat"
        packageName.contains("youtube") -> "YouTube"
        packageName.contains("gmail") -> "Gmail"
        packageName.contains("chrome") -> "Chrome"
        packageName.contains("maps") -> "Google Maps"
        else -> {
            try {
                val parts = packageName.split(".")
                if (parts.size > 2) {
                    val lastPart = parts.last()
                    lastPart.replaceFirstChar { it.uppercase() }
                        .replace("_", " ").replace("-", " ")
                } else {
                    packageName.split(".").last().capitalize()
                }
            } catch (e: Exception) {
                packageName
            }
        }
    }
}

enum class SortOption {
    ByTime,
    ByDuration,
    ByName
}

object PreferencesConstants {
    const val PREF_NAME = "AppUsagePrefs"
    const val KEY_TRACKING_ENABLED = "tracking_enabled"
}

class AppUsageTracker(private val context: Context) {
    private var lastTrackedApp: String? = null
    private var lastTrackedTime: Long = 0
    private val minimumTimeThreshold = 1000
    private val activeSessions = mutableMapOf<String, AppSession>()
    private val scope = CoroutineScope(Dispatchers.IO)

    private val db = Room.databaseBuilder(
        context.applicationContext,
        AppDatabase::class.java,
        "app-usage-db"
    ).addMigrations(AppDatabase.MIGRATION_1_2).build()

    private val dao = db.appSessionDao()

    fun trackCurrentApp() {
        val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val endTime = System.currentTimeMillis()
        val startTime = endTime - 1000

        val events = usageStatsManager.queryEvents(startTime, endTime)
        val event = UsageEvents.Event()

        while (events.hasNextEvent()) {
            events.getNextEvent(event)

            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                event.eventType == UsageEvents.Event.ACTIVITY_PAUSED) {
                handleAppEvent(event)
            }
        }
    }

    private fun handleAppEvent(event: UsageEvents.Event) {
        val currentTime = event.timeStamp
        val packageName = event.packageName

        if (isSystemApp(packageName)) return
        if (packageName == lastTrackedApp &&
            currentTime - lastTrackedTime < minimumTimeThreshold) return

        val appName = getAppName(packageName)

        when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> {
                handleAppOpen(packageName, appName, currentTime)
            }
            UsageEvents.Event.ACTIVITY_PAUSED -> {
                handleAppClose(packageName, currentTime)
            }
        }

        lastTrackedApp = packageName
        lastTrackedTime = currentTime
    }

    private fun handleAppOpen(packageName: String, appName: String, time: Long) {
        activeSessions[packageName] = AppSession(
            packageName = packageName,
            appName = appName,
            startTime = time
        )
    }

    private fun handleAppClose(packageName: String, time: Long) {
        activeSessions[packageName]?.let { session ->
            session.endTime = time
            session.duration = time - session.startTime

            scope.launch {
                dao.insert(session)
            }
            Log.d(
                "AppUsageTracker",
                "App Closed: ${session.appName}, " +
                        "Duration: ${session.duration / 1000} seconds, " +
                        "Start Time: ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(session.startTime))}, " +
                        "End Time: ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(session.endTime))}"
            )

            activeSessions.remove(packageName)
        }
    }

    private fun getAppName(packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName
        }
    }

    private fun isSystemApp(packageName: String): Boolean {
        val pm = context.packageManager
        return try {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var model: OnDeviceModel        // Changed to generic model

    // Add these missing state variables
    private val _sessions = mutableStateOf<List<AppSession>>(emptyList())
    private val _recommendedApp = mutableStateOf("Fetching data...")
    private val _confidence = mutableStateOf(0.0f)
    private val _modelType = mutableStateOf("BPR")
    
    // Add dynamic metrics state variables
    private val _accuracy = mutableStateOf("N/A")
    private val _precision = mutableStateOf("N/A")
    private val _recall = mutableStateOf("N/A")
    private val _metricsLoading = mutableStateOf(false)

    val db by lazy {
        Room.databaseBuilder(
            applicationContext,
            AppDatabase::class.java,
            "app-usage-db"
        ).addMigrations(AppDatabase.MIGRATION_1_2).build()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        /* initialize model - load saved model or default to BPR */
        val savedModelType = getSavedModelType()
        val selectedModel = when (savedModelType) {
            "BPR" -> "bpr_ondevice.tflite"
            "MLP" -> "mlp_ondevice.tflite"
            else -> "bpr_ondevice.tflite"
        }
        
        model = OnDeviceModel(this, selectedModel)
        _modelType.value = model.modelType
        
        // Inspect model capabilities
        Log.d("ModelInspection", model.inspectModel())
        
        // Start calculating metrics in background
        calculateModelMetrics()

        /* permissions */
        if (!isUsageAccessGranted()) {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        val savedTracking = getTrackingState()

        setContent {
            AppUsageTheme(darkTheme = true) {
                var sessions        by remember { mutableStateOf(_sessions.value) }
                var isTracking      by remember { mutableStateOf(savedTracking) }
                var recommendedApp  by remember { mutableStateOf(_recommendedApp.value) }
                var confidence      by remember { mutableStateOf(_confidence.value) }
                var modelType       by remember { mutableStateOf(_modelType.value) }
                var accuracy        by remember { mutableStateOf(_accuracy.value) }
                var precision       by remember { mutableStateOf(_precision.value) }
                var recall          by remember { mutableStateOf(_recall.value) }
                var metricsLoading  by remember { mutableStateOf(_metricsLoading.value) }

                // Update UI state when underlying state changes
                LaunchedEffect(_modelType.value) {
                    modelType = _modelType.value
                }
                
                LaunchedEffect(_confidence.value) {
                    confidence = _confidence.value
                }
                
                LaunchedEffect(_recommendedApp.value) {
                    recommendedApp = _recommendedApp.value
                }
                
                LaunchedEffect(_accuracy.value) {
                    accuracy = _accuracy.value
                }
                
                LaunchedEffect(_precision.value) {
                    precision = _precision.value
                }
                
                LaunchedEffect(_recall.value) {
                    recall = _recall.value
                }
                
                LaunchedEffect(_metricsLoading.value) {
                    metricsLoading = _metricsLoading.value
                }

                /* auto-refresh UI every 10 s */
                LaunchedEffect(Unit) {
                    while (true) {
                        val (score, appName) = getTopRecommendation(packageManager)
                        confidence      = score
                        recommendedApp  = appName
                        modelType       = _modelType.value // Update model type too
                        sessions = db.appSessionDao().getRecentSessions().map {
                            it.copy(appName = getReadableAppName(packageManager, it.packageName))
                        }
                        delay(10_000)
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    floatingActionButton = {
                        FloatingActionButton(
                            onClick = {
                                CoroutineScope(Dispatchers.IO).launch {
                                    val (sc, app) = getTopRecommendation(packageManager)
                                    val sess      = db.appSessionDao().getRecentSessions().map {
                                        it.copy(appName = getReadableAppName(packageManager, it.packageName))
                                    }
                                    withContext(Dispatchers.Main) {
                                        confidence = sc
                                        recommendedApp = app
                                        sessions = sess
                                    }
                                }
                            },
                            containerColor = MaterialTheme.colorScheme.primary
                        ) {
                            Icon(Icons.Default.Refresh, null,
                                tint = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                ) { inner ->
                    Column(
                        Modifier
                            .padding(inner)
                            .fillMaxSize()
                    ) {
                        Text(
                            "App Usage Tracker",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(16.dp)
                        )

                        InferenceScoreCard(
                            confidence, 
                            recommendedApp, 
                            modelType,
                            accuracy,
                            precision,
                            recall,
                            metricsLoading,
                            onModelSwitch = { newModel -> switchModel(newModel) }
                        )

                        EnhancedToggle(
                            isChecked = isTracking,
                            onCheckedChange = { enabled ->
                                isTracking = enabled
                                saveTrackingState(enabled)
                                if (enabled) startTrackingService() else stopTrackingService()
                            }
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            "Recent App Usage",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )

                        EnhancedSessionList(sessions)
                    }
                }
            }
        }
    }

//    override fun onCreate(savedInstanceState: Bundle?) {
//        // Added the missing closing parenthesis here
//        super.onCreate(savedInstanceState)
//
//        // Correctly loading TFLite model
//        val modelFile = File(assetFilePath(this, "BPR.tflite"))
//        tfliteInterpreter = Interpreter(modelFile)
//
//        // Check and request permissions
//        if (!isUsageAccessGranted()) {
//            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
//            startActivity(intent)
//        }
//
//        val savedTrackingState = getTrackingState()
//
//        setContent {
//            AppUsageTheme(darkTheme = true) {
//                // Fix the state declarations
//                var sessions by remember { mutableStateOf(_sessions.value) }
//                var isTrackingEnabled by remember { mutableStateOf(savedTrackingState) }
//                var recommendedApp by remember { mutableStateOf(_recommendedApp.value) }
//                var confidence by remember { mutableStateOf(_confidence.value) }
//
//                // Update LaunchedEffect to use the local state variables
//                LaunchedEffect(Unit) {
//                    while (true) {
//                        val (score, appName) = getTopRecommendation(packageManager)
//                        confidence = score
//                        recommendedApp = appName
//                        sessions = db.appSessionDao().getRecentSessions().map { session ->
//                            val appName = getReadableAppName(packageManager, session.packageName)
//                            session.copy(appName = appName)
//                        }
//                        delay(10000) // Update every 10 seconds
//                    }
//                }
//
//                Scaffold(
//                    modifier = Modifier.fillMaxSize(),
//                    floatingActionButton = {
//                        FloatingActionButton(
//                            onClick = {
//                                CoroutineScope(Dispatchers.IO).launch {
//                                    val (score, appName) = getTopRecommendation(packageManager)
//                                    withContext(Dispatchers.Main) {
//                                        confidence = score
//                                        recommendedApp = appName
//                                    }
//                                    val sessionsList = db.appSessionDao().getRecentSessions()
//                                    val updatedSessions = sessionsList.map { session ->
//                                        val appName = getReadableAppName(packageManager, session.packageName)
//                                        session.copy(appName = appName)
//                                    }
//                                    withContext(Dispatchers.Main) {
//                                        sessions = updatedSessions
//                                    }
//                                }
//                            },
//                            containerColor = MaterialTheme.colorScheme.primary
//                        ) {
//                            Icon(
//                                imageVector = Icons.Default.Refresh,
//                                contentDescription = "Refresh",
//                                tint = MaterialTheme.colorScheme.onPrimary
//                            )
//                        }
//                    }
//                ) { innerPadding ->
//                    Column(
//                        modifier = Modifier
//                            .padding(innerPadding)
//                            .fillMaxSize()
//                    ) {
//                        Text(
//                            text = "App Usage Tracker",
//                            style = MaterialTheme.typography.headlineMedium,
//                            fontWeight = FontWeight.Bold,
//                            color = MaterialTheme.colorScheme.onBackground,
//                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)
//                        )
//
//                        InferenceScoreCard(score = confidence, appName = recommendedApp)
//
//                        EnhancedToggle(
//                            isChecked = isTrackingEnabled,
//                            onCheckedChange = { isChecked ->
//                                isTrackingEnabled = isChecked
//                                saveTrackingState(isChecked)
//                                if (isChecked) startTrackingService() else stopTrackingService()
//                            }
//                        )
//
//                        Spacer(modifier = Modifier.height(8.dp))
//
//                        Text(
//                            text = "Recent App Usage",
//                            style = MaterialTheme.typography.titleMedium,
//                            color = MaterialTheme.colorScheme.onBackground,
//                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
//                        )
//
//                        EnhancedSessionList(sessions = sessions)
//                    }
//                }
//            }
//        }
//    }

    override fun onResume() {
        super.onResume()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AppUsageTracker(applicationContext).trackCurrentApp()

                val (sc, app)   = getTopRecommendation(packageManager)
                val sessionsNew = db.appSessionDao().getRecentSessions().map {
                    it.copy(appName = getReadableAppName(packageManager, it.packageName))
                }

                withContext(Dispatchers.Main) {
                    _confidence.value     = sc
                    _recommendedApp.value = app
                    _sessions.value       = sessionsNew
                }
            } catch (e: Exception) {
                Log.e("AppTracker", "Error updating data in onResume", e)
            }
        }
    }
//    override fun onResume() {
//        super.onResume()
//
//        // Force immediate data refresh when activity comes to foreground
//        CoroutineScope(Dispatchers.IO).launch {
//            try {
//                // Force tracking the current app - log to debug
//                Log.d("AppTracker", "Forcing tracking update in onResume")
//                AppUsageTracker(applicationContext).trackCurrentApp()
//
//                // Update recommendation and sessions
//                val sessionsList = db.appSessionDao().getRecentSessions()
//                Log.d("AppTracker", "Found ${sessionsList.size} recent sessions")
//
//                val (newScore, newAppName) = getTopRecommendation(packageManager)
//                Log.d("AppTracker", "Got recommendation: $newAppName with score $newScore")
//
//                val updatedSessions = sessionsList.map { session ->
//                    val appName = getReadableAppName(packageManager, session.packageName)
//                    session.copy(appName = appName)
//                }
//
//                withContext(Dispatchers.Main) {
//                    // Update the state objects directly
//                    _confidence.value = newScore
//                    _recommendedApp.value = newAppName
//                    _sessions.value = updatedSessions
//                }
//            } catch (e: Exception) {
//                Log.e("AppTracker", "Error updating data in onResume", e)
//            }
//        }
//    }

    // Add proper cleanup for TFLite
    override fun onDestroy() {
        super.onDestroy()
        if (::model.isInitialized) {
            model.close()
        }
    }

    private fun isUsageAccessGranted(): Boolean {
        val usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val appList = usageStatsManager.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY,
            System.currentTimeMillis() - 1000 * 60 * 60 * 24,
            System.currentTimeMillis()
        )
        return appList != null && appList.isNotEmpty()
    }

    @SuppressLint("UseKtx")
    private fun saveTrackingState(isEnabled: Boolean) {
        getSharedPreferences(PreferencesConstants.PREF_NAME, MODE_PRIVATE)
            .edit() {
                putBoolean(PreferencesConstants.KEY_TRACKING_ENABLED, isEnabled)
            }
    }

    private fun getTrackingState(): Boolean {
        return getSharedPreferences(PreferencesConstants.PREF_NAME, MODE_PRIVATE)
            .getBoolean(PreferencesConstants.KEY_TRACKING_ENABLED, false)
    }

    private fun startTrackingService() {
        Intent(applicationContext, UsageTrackingService::class.java).also {
            it.action = UsageTrackingService.Actions.START.toString()
            startForegroundService(it)
        }
    }

    private fun stopTrackingService() {
        Intent(applicationContext, UsageTrackingService::class.java).also {
            it.action = UsageTrackingService.Actions.STOP.toString()
            startService(it)
        }
    }

    /* ------------------------------ recommendation ------------------------------ */
    private fun getTopRecommendation(pm: PackageManager): Pair<Float, String> {
        return try {
            val recent = runBlocking { db.appSessionDao().getRecentSessions() }
            if (recent.isEmpty()) return 0f to "Collecting data…"

            /* fixed mapping between package and item-ID */
            val app2id = mapOf(
                "com.google.android.youtube" to 1,
                "com.whatsapp"               to 2,
                "com.instagram.android"      to 3,
                "com.facebook.katana"        to 4,
                "com.google.android.gm"      to 5,
                "com.android.chrome"         to 6
            )

            val candidatePkgs = recent.map { it.packageName }
                .distinct()
                .filter { it in app2id }

            if (candidatePkgs.isEmpty()) return 0f to "Collecting data…"

            var bestScore = Float.NEGATIVE_INFINITY
            var bestPkg   = ""

            candidatePkgs.forEach { pkg ->
                val score = model.score(1, app2id[pkg]!!)   // userId hard-coded to 1
                if (score > bestScore) { bestScore = score; bestPkg = pkg }
            }

            if (bestPkg.isEmpty()) 0f to "Collecting data…"
            else {
                val norm = ((bestScore.coerceIn(-10f, 10f) + 10f) / 20f)
                norm to getReadableAppName(pm, bestPkg)
            }
        } catch (e: Exception) {
            Log.e("Inference", "Error during recommendation", e)
            0f to "Error"
        }
    }
//    private fun getTopRecommendation(packageManager: PackageManager): Pair<Float, String> {
//        try {
//            val recentSessionsList = runBlocking { db.appSessionDao().getRecentSessions() }
//            if (recentSessionsList.isEmpty()) {
//                return Pair(0.0f, "Fetching the data")
//            }
//
//            val appItemMap = mapOf(
//                "com.google.android.youtube" to 1,
//                "com.whatsapp" to 2,
//                "com.instagram.android" to 3,
//                "com.facebook.katana" to 4,
//                "com.google.android.gm" to 5,
//                "com.android.chrome" to 6
//            )
//
//            val candidateApps = recentSessionsList.map { it.packageName }
//                .distinct()
//                .filter { it in appItemMap }
//
//            if (candidateApps.isEmpty()) {
//                return Pair(0.0f, "Fetching the data")
//            }
//
//            val userId = 1
//
//            var maxScore = Float.MIN_VALUE
//            var recommendedApp = ""
//            var recommendedAppName = ""
//
//            // Get user embedding
//            val userInput = Array(1) { IntArray(1) { userId } }
//            val userEmbedding = Array(1) { FloatArray(embeddingSize) }
//            tfliteInterpreter.run(userInput, userEmbedding)
//
//            // Prepare arrays for item inference (will be reused)
//            val itemInput = Array(1) { IntArray(1) } // Will set item ID for each app
//            val itemEmbedding = Array(1) { FloatArray(embeddingSize) }
//
//            for (app in candidateApps) {
//                val itemId = appItemMap[app] ?: continue
//
//                // Set item ID in input array
//                itemInput[0][0] = itemId
//
//                // Run inference to get item embedding
//                tfliteInterpreter.run(itemInput, itemEmbedding)
//
//                // Calculate dot product between user and item embeddings
//                var score = 0f
//                for (i in 0 until embeddingSize) {
//                    score += userEmbedding[0][i] * itemEmbedding[0][i]
//                }
//
//                if (score > maxScore) {
//                    maxScore = score
//                    recommendedApp = app
//                    recommendedAppName = getReadableAppName(packageManager, app)
//                }
//            }
//
//            if (recommendedApp.isNotEmpty()) {
//                val normalizedScore = (maxScore.coerceIn(-10f, 10f) + 10f) / 20f
//                return Pair(normalizedScore, recommendedAppName)
//            }
//            return Pair(0.0f, "Fetching the data")
//        } catch (e: Exception) {
//            Log.e("Inference", "Error during recommendation: ${e.message}", e)
//            return Pair(0.0f, "Error Getting Recommendation")
//        }
//    }

    // Function to switch between models dynamically
    private fun switchModel(modelName: String) {
        try {
            Log.d("ModelSwitch", "Switching to model: $modelName")
            
            // Close current model
            if (::model.isInitialized) {
                model.close()
            }
            
            // Initialize new model
            val modelFile = when (modelName) {
                "BPR" -> "bpr_ondevice.tflite"
                "MLP" -> "mlp_ondevice.tflite"
                else -> "bpr_ondevice.tflite"
            }
            
            Log.d("ModelSwitch", "Loading model file: $modelFile")
            model = OnDeviceModel(this, modelFile)
            _modelType.value = model.modelType
            Log.d("ModelSwitch", "Model type detected: ${model.modelType}")
            
            // Inspect new model capabilities
            Log.d("ModelInspection", model.inspectModel())
            
            // Save the selected model type
            saveModelType(modelName)
            
            // Reset metrics to N/A while calculating new ones
            _accuracy.value = "N/A"
            _precision.value = "N/A"
            _recall.value = "N/A"
            
            // Calculate new metrics for the switched model
            calculateModelMetrics()
            
            // Refresh recommendation with new model immediately
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val (score, appName) = getTopRecommendation(packageManager)
                    Log.d("ModelSwitch", "New recommendation: $appName with score: $score")
                    withContext(Dispatchers.Main) {
                        _confidence.value = score
                        _recommendedApp.value = appName
                        Log.d("ModelSwitch", "UI state updated - ModelType: ${_modelType.value}, App: ${_recommendedApp.value}")
                    }
                } catch (e: Exception) {
                    Log.e("ModelSwitch", "Error getting new recommendation", e)
                }
            }
        } catch (e: Exception) {
            Log.e("ModelSwitch", "Error switching model", e)
        }
    }

    // Functions for persistent model selection
    private fun saveModelType(modelType: String) {
        getSharedPreferences(PreferencesConstants.PREF_NAME, MODE_PRIVATE)
            .edit()
            .putString("selected_model_type", modelType)
            .apply()
    }

    private fun getSavedModelType(): String {
        return getSharedPreferences(PreferencesConstants.PREF_NAME, MODE_PRIVATE)
            .getString("selected_model_type", "BPR") ?: "BPR"
    }

    // Function to calculate model metrics dynamically
    private fun calculateModelMetrics() {
        _metricsLoading.value = true
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Log.d("ModelMetrics", "Extracting metrics from ${_modelType.value} model")
                
                // Add a small delay to ensure UI shows N/A first
                delay(100)
                
                // Get metrics directly from the TensorFlow Lite model
                val modelMetrics = model.getModelMetrics()
                withContext(Dispatchers.Main) {
                    if (modelMetrics != null) {
                        _accuracy.value = modelMetrics.accuracy
                        _precision.value = modelMetrics.precision
                        _recall.value = modelMetrics.recall
                        _metricsLoading.value = false
                        Log.d("ModelMetrics", "Metrics extracted from model - Accuracy: ${modelMetrics.accuracy}, Precision: ${modelMetrics.precision}, Recall: ${modelMetrics.recall}")
                    } else {
                        Log.d("ModelMetrics", "Metrics extraction failed")
                    }
                }
                
            } catch (e: Exception) {
                Log.e("ModelMetrics", "Error extracting metrics from model", e)
                withContext(Dispatchers.Main) {
                    _accuracy.value = "Error"
                    _precision.value = "Error" 
                    _recall.value = "Error"
                    _metricsLoading.value = false
                }
            }
        }
    }

    // ...existing code...
}

@Composable
fun EnhancedToggle(isChecked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    var showTooltip by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isChecked) 
                MaterialTheme.colorScheme.primaryContainer 
            else 
                MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = if (isChecked)
                        MaterialTheme.colorScheme.primary
                    else
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )

                Column {
                    Text(
                        text = "Enable App Usage Tracking",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isChecked)
                            MaterialTheme.colorScheme.onPrimaryContainer
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Track which apps you use and for how long",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isChecked)
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
            Switch(
                checked = isChecked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.primary,
                    checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            )
        }

        AnimatedVisibility(
            visible = showTooltip,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    
                    Text(
                        text = "App usage data is stored locally on your device and helps improve recommendations.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showTooltip = !showTooltip }
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (showTooltip) 
                    Icons.Default.KeyboardArrowUp 
                else 
                    Icons.Default.KeyboardArrowDown,
                contentDescription = if (showTooltip) "Hide details" else "Show details",
                tint = if (isChecked)
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f)
                else
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
        }
    }
}

@Composable
fun EnhancedSessionList(sessions: List<AppSession>) {
    if (sessions.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No app usage data yet",
                style = MaterialTheme.typography.bodyLarge
            )
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 88.dp)
        ) {
            items(sessions.sortedByDescending { it.startTime }) { session ->
                EnhancedSessionCard(session = session)
            }
        }
    }
}

@Composable
fun EnhancedSessionCard(session: AppSession) {
    val context = LocalContext.current
    val packageManager = context.packageManager
    val appIcon = remember(session.packageName) {
        try {
            packageManager.getApplicationIcon(session.packageName).toBitmap().asImageBitmap()
        } catch (e: Exception) {
            null
        }
    }
    val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
    val startTime = timeFormat.format(Date(session.startTime))
    val endTime = timeFormat.format(Date(session.endTime))
    val durationText = remember(session.duration) {
        val seconds = session.duration / 1000
        when {
            seconds < 60L -> "$seconds seconds"
            seconds < 3600L -> {
                val minutes = seconds / 60
                val remainingSeconds = seconds % 60
                if (remainingSeconds == 0L) "$minutes min" else "$minutes min $remainingSeconds sec"
            }
            else -> {
                val hours = seconds / 3600
                val minutes = (seconds % 3600) / 60
                if (minutes == 0L) "$hours hr" else "$hours hr $minutes min"
            }
        }
    }
    Card(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        if (appIcon == null) 
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                        else 
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.2f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon,
                        contentDescription = "App icon for ${session.appName}",
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Text(
                        text = session.appName.take(1).uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.width(16.dp))
            
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.appName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                
                Text(
                    text = "Duration: $durationText",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column {
                        Text(
                            text = "Started",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                        Text(
                            text = startTime,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column {
                        Text(
                            text = "Ended",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                        Text(
                            text = endTime,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun InferenceScoreCard(
    score: Float, 
    appName: String, 
    modelType: String,
    accuracy: String,
    precision: String,
    recall: String,
    metricsLoading: Boolean,
    onModelSwitch: (String) -> Unit
) {
    var showModelSelector by remember { mutableStateOf(false) }
    
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "ML Recommendation",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                
                // Clickable Model Type Badge with Dropdown
                Box {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                        ),
                        modifier = Modifier
                            .padding(4.dp)
                            .clickable { showModelSelector = !showModelSelector }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = modelType,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = if (showModelSelector) 
                                    Icons.Default.KeyboardArrowUp 
                                else 
                                    Icons.Default.KeyboardArrowDown,
                                contentDescription = "Switch Model",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    
                    // Dropdown Menu
                    DropdownMenu(
                        expanded = showModelSelector,
                        onDismissRequest = { showModelSelector = false }
                    ) {
                        DropdownMenuItem(
                            text = { 
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("BPR Model")
                                    if (modelType == "BPR") {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("✓", color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            },
                            onClick = {
                                onModelSwitch("BPR")
                                showModelSelector = false
                            }
                        )
                        DropdownMenuItem(
                            text = { 
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("MLP Model")
                                    if (modelType == "MLP") {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("✓", color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            },
                            onClick = {
                                onModelSwitch("MLP")
                                showModelSelector = false
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = appName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            
            // Always show confidence score with proper formatting
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Confidence Score:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                LinearProgressIndicator(
                    // Always show at least 10% progress for visual feedback
                    progress = { score.coerceIn(0.1f, 1f) },
                    modifier = Modifier
                        .weight(1f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = MaterialTheme.colorScheme.secondary,
                    trackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    // Show percentage for all values
                    text = "${(score * 100).toInt()}%",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            
            // ML Metrics Box
            Spacer(modifier = Modifier.height(12.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Model Performance Metrics",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    if (metricsLoading) {
                        // Show loading state
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Calculating metrics...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                        }
                    } else {
                        // Show dynamic metrics
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            MetricItem("Accuracy", accuracy)
                            MetricItem("Precision", precision)
                            MetricItem("Recall", recall)
                        }
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Based on your app usage patterns",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
fun MetricItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
        )
    }
}
