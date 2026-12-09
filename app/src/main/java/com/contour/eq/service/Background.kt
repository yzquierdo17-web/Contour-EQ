package com.contour.eq.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.contour.eq.Diagnostics
import com.contour.eq.data.Repository
import java.util.concurrent.TimeUnit

/**
 * Keeping the EQ alive in the background. Motorola (like several other brands) stops
 * background apps more aggressively than stock Android, so we:
 *  1. ask to be excluded from battery optimisation ("Unrestricted" battery),
 *  2. run a light watchdog that restarts the EQ service if it was stopped,
 *  3. restart right away if the app is swiped out of Recents.
 */
object Background {
    fun isUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    @SuppressLint("BatteryLife")
    fun requestUnrestricted(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        try {
            context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Every 15 minutes (Android's minimum), make sure the EQ service is running. */
    fun scheduleWatchdog(context: Context) {
        try {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "contour-watchdog", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build(),
            )
        } catch (e: Throwable) {
            Diagnostics.nonFatal(context, "watchdog schedule", e)
        }
    }

    /** One quick check a few seconds from now (after a swipe-away or a stop). */
    fun checkSoon(context: Context) {
        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "contour-restart", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<WatchdogWorker>().setInitialDelay(3, TimeUnit.SECONDS).build(),
            )
        } catch (e: Throwable) {
            Diagnostics.nonFatal(context, "restart schedule", e)
        }
    }
}

class WatchdogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = Repository.get(applicationContext)
        if (repo.state.value.enabled && !EqService.running && !Diagnostics.safeMode) {
            EqService.start(applicationContext)
        }
        return Result.success()
    }
}
