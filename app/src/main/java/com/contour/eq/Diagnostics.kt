package com.contour.eq

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.contour.eq.data.Repository
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash capture and "send feedback". Nothing leaves the phone on its own: a crash is
 * saved to a file, and the next launch asks whether to share it. Reports contain the
 * phone model, Android version, the app's own log and engine status — no personal data.
 */
object Diagnostics {
    private const val CRASH_FILE = "last_crash.txt"

    fun install(app: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                File(app.filesDir, CRASH_FILE).writeText(report(app, error, "Crash in thread ${thread.name}"))
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun pendingCrash(context: Context): String? =
        File(context.filesDir, CRASH_FILE).takeIf { it.exists() }?.readText()

    fun clearCrash(context: Context) {
        File(context.filesDir, CRASH_FILE).delete()
    }

    fun report(context: Context, error: Throwable? = null, title: String = "Feedback"): String = buildString {
        appendLine("Contour EQ report: $title")
        appendLine("Time: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()))
        appendLine("App: ${versionName(context)}")
        appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        try {
            val repo = Repository.get(context)
            val s = repo.state.value
            val st = repo.status.value
            appendLine("EQ on: ${s.enabled} · global mode: ${s.globalMode} · global attached: ${st.globalAttached} ${st.globalError ?: ""}")
            appendLine("App sessions: ${st.sessions.values.joinToString()}")
            appendLine("Output: ${repo.currentDevice.value.kind} · profile: ${repo.activeProfile().name}")
            appendLine("Corrections: ${s.deviceCorrections.size} · profiles: ${s.profiles.size} · per-app: ${s.perAppEnabled}")
            appendLine("Look: theme=${s.themeMode} quality=${s.quality} autoLow=${s.autoLowDetected}")
        } catch (_: Throwable) {
        }
        if (error != null) {
            appendLine()
            appendLine("---- Error ----")
            val sw = StringWriter()
            error.printStackTrace(PrintWriter(sw))
            append(sw.toString().take(12_000))
        }
        appendLine()
        appendLine("---- Recent log ----")
        append(ownLog().takeLast(20_000))
    }

    /** This app's own recent log lines (apps can only read their own). */
    private fun ownLog(): String = try {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "500", "--pid=${Process.myPid()}"))
        p.inputStream.bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        "(log unavailable: ${e.message})"
    }

    private fun versionName(context: Context): String = try {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        info.versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }

    /** Opens the share sheet with the report so you can send it any way you like. */
    fun share(context: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Contour EQ report")
            .putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, "Send report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
