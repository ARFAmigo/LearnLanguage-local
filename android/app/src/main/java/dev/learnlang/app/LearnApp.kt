package dev.learnlang.app

import android.app.Application
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.learnlang.app.data.Repository
import dev.learnlang.app.data.readSets
import java.io.File
import java.util.concurrent.TimeUnit

/** Holds the single Repository shared by the UI and the background worker. */
class LearnApp : Application() {
    val repository: Repository by lazy {
        Repository(File(filesDir, "state.json"), BuildConfig.DEFAULT_SERVER, BuildConfig.DEFAULT_TOKEN).apply {
            builtInSets = { runCatching { readSets(assets.open("sets.txt").bufferedReader().use { it.readLines() }) }
                .getOrDefault(emptyList()) }
        }
    }

    val speaker: Speaker by lazy { Speaker(this) }

    override fun onCreate() {
        super.onCreate()
        SyncScheduler.apply(this, repository.state.value.syncIntervalHours)
    }
}

object SyncScheduler {
    private const val WORK_NAME = "periodic-sync"

    /** hours <= 0 turns background sync off. */
    fun apply(context: Context, hours: Int) {
        val wm = WorkManager.getInstance(context)
        if (hours <= 0) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<SyncWorker>(hours.toLong(), TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // An unreachable Mac is normal (asleep, off the tailnet); just try again next period.
        runCatching { (applicationContext as LearnApp).repository.sync() }
        return Result.success()
    }
}
