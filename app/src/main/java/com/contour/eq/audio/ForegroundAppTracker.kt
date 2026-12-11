package com.contour.eq.audio

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings

/**
 * Figures out which app is in front using Usage Access (the only non-root way on
 * modern Android). Polls lightly and reports only apps the user gave a profile to,
 * so the profile flips back to the device's profile when you leave a mapped app.
 */
class ForegroundAppTracker(
    private val context: Context,
    private val isMapped: (String) -> Boolean,
    private val onChange: (String?) -> Unit,
    /** Every app other than Contour that comes to the front (for smart suggestions). */
    private val onRaw: (String) -> Unit = {},
) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var lastForeground: String? = null
    private var reported: String? = null
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            poll()
            if (running) handler.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        report(null)
    }

    private fun poll() {
        if (!hasPermission(context)) { report(null); return }
        val now = System.currentTimeMillis()
        val events = try { usm.queryEvents(now - LOOKBACK_MS, now) } catch (_: Exception) { return }
        val e = UsageEvents.Event()
        var newest: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) newest = e.packageName
        }
        if (newest != null) lastForeground = newest
        val fg = lastForeground ?: return
        // Opening Contour itself keeps the previous app's profile so you can tweak it.
        if (fg == context.packageName) return
        onRaw(fg)
        report(if (isMapped(fg)) fg else null)
    }

    private fun report(pkg: String?) {
        if (pkg != reported) {
            reported = pkg
            onChange(pkg)
        }
    }

    companion object {
        private const val POLL_MS = 1500L
        private const val LOOKBACK_MS = 60_000L

        fun hasPermission(context: Context): Boolean {
            val ops = context.getSystemService(AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun permissionIntent(): Intent =
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Launchable apps for the picker: package -> label, sorted by label. */
        fun launchableApps(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            return list
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .filter { it.first != context.packageName }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }
        }

        private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun labelOf(context: Context, pkg: String): String = labels.getOrPut(pkg) { lookupLabel(context, pkg) }

        private fun lookupLabel(context: Context, pkg: String): String = try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= 33) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }
}
