package com.example.appusage

import android.content.Context
import androidx.work.*
import androidx.room.Room                           // ← use Room, not AppDatabase.builder
import com.example.appusage.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class TrainerWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val db = Room.databaseBuilder(         // ← FIX
        context.applicationContext,
        AppDatabase::class.java,
        "app-usage-db"
    ).addMigrations(AppDatabase.MIGRATION_1_2)
        .build()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {

        val sessions = db.appSessionDao().getRecentSessions()
        if (sessions.size < 3) return@withContext Result.success()

        val app2id = mapOf(
            "com.google.android.youtube" to 1,
            "com.whatsapp"               to 2,
            "com.instagram.android"      to 3,
            "com.facebook.katana"        to 4,
            "com.google.android.gm"      to 5,
            "com.android.chrome"         to 6
        )

        val triples = mutableListOf<Triple<Int, Int, Int>>()   // ← FIX buildList issue
        for (s in sessions) {
            val posId = app2id[s.packageName] ?: continue
            val negId = Random.nextInt(1, app2id.size + 1).let { if (it == posId) 1 else it }
            triples += Triple(1, posId, negId)                 // userId = 1
        }

        if (triples.isEmpty()) return@withContext Result.success()

        OnDeviceModel(applicationContext).use { model ->
            var lossSum = 0f
            triples.forEach { (u, p, n) -> lossSum += model.trainStep(u, p, n) }
            model.save()
            println("TrainerWorker → avg loss = ${lossSum / triples.size}")
        }
        Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<TrainerWorker>(
                6, TimeUnit.HOURS
            ).setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .setRequiresCharging(true)
                    .build()
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "bpr_ondevice_training",
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
