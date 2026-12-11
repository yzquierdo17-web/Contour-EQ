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
    private const val HISTORY_FILE = "crash_history.txt"

    /** Error type, message and the stack (ours first), compact enough to paste. */
    private fun crashSummary(e: Throwable): String {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        return sw.toString().lines().filter { it.isNotBlank() }.take(45).joinToString("\n")
    }

    private const val NONFATAL_FILE = "nonfatal.txt"

    /**
     * Safe mode: if the app crashed twice within a few minutes, start without attaching
     * the audio effects or heavy visuals so it can still open and send a report.
     */
    @Volatile var safeMode = false
        private set

    fun install(app: Context) {
        val prefs = app.getSharedPreferences("diag", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val recent = prefs.getString("crashTimes", "").orEmpty().split(',')
            .mapNotNull { it.toLongOrNull() }.filter { now - it < 3 * 60_000 }
        safeMode = recent.size >= 2 || prefs.getBoolean("stickySafe", false)

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val text = report(app, error, "Crash in thread ${thread.name}")
                File(app.filesDir, CRASH_FILE).writeText(text)
                // keep the last few crashes even after the prompt is dismissed
                val hist = File(app.filesDir, HISTORY_FILE)
                val entry = "===== " + SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()) + "\n" +
                    crashSummary(error)
                val old = if (hist.exists()) hist.readText().split("===== ").filter { it.isNotBlank() }.takeLast(2).map { "===== $it" } else emptyList()
                hist.writeText((old + entry).joinToString("\n"))
                val times = (recent + System.currentTimeMillis()).takeLast(5).joinToString(",")
                prefs.edit().putString("crashTimes", times).commit()
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun leaveSafeMode(context: Context) {
        safeMode = false
        context.getSharedPreferences("diag", Context.MODE_PRIVATE).edit()
            .putString("crashTimes", "").putBoolean("stickySafe", false).apply()
    }

    /** A problem we caught and survived; kept (briefly) so reports show it. */
    fun nonFatal(context: Context, where: String, e: Throwable) {
        android.util.Log.w("ContourDiag", "Handled error in $where", e)
        try {
            val f = File(context.filesDir, NONFATAL_FILE)
            val line = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()) + " [$where] " +
                e.javaClass.simpleName + ": " + (e.message ?: "") + " @ " +
                e.stackTrace.take(4).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            val old = if (f.exists()) f.readLines().takeLast(40) else emptyList()
            f.writeText((old + line).joinToString("\n"))
        } catch (_: Throwable) {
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
        File(context.filesDir, HISTORY_FILE).takeIf { it.exists() }?.let {
            appendLine()
            appendLine("---- Recent crashes ----")
            appendLine(it.readText().take(9000))
        }
        File(context.filesDir, NONFATAL_FILE).takeIf { it.exists() }?.let {
            appendLine()
            appendLine("---- Handled problems ----")
            appendLine(it.readText())
        }
        appendLine("Safe mode: $safeMode")
        appendLine()
        appendLine("---- Recent log ----")
        append(ownLog().takeLast(20_000))
    }

    /** This app's own recent log lines (apps can only read their own). */
    private fun ownLog(): String = try {
        // apps can read only their own logs; without --pid that includes the run that crashed
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-b", "main,system,crash", "-t", "1500", "*:I"))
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
