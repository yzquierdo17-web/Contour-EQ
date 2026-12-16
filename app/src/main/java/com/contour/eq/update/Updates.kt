package com.contour.eq.update

import com.contour.eq.ui.tr

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.contour.eq.BuildConfig
import com.contour.eq.Diagnostics
import com.contour.eq.R
import com.contour.eq.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** A published version of Contour on GitHub Releases. */
data class Release(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val apkUrl: String?,
    val apkSize: Long,
)

/**
 * In-app updates from the project's GitHub Releases: every build that passes all tests
 * is published there; the app checks, downloads the APK and hands it to Android's
 * installer (you confirm on the system screen).
 */
object Updates {
    private const val API = "https://api.github.com/repos/yzquierdo17-web/Contour-EQ/releases"
    private val json = Json { ignoreUnknownKeys = true }

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class Installing(val release: Release) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** "v1.3.31" -> 31 (the build number is the version code). */
    fun codeFromTag(tag: String): Int? = tag.trimStart('v').split('.').lastOrNull()?.toIntOrNull()

    fun parseRelease(text: String): Release? {
        val o = json.parseToJsonElement(text).jsonObject
        return parseRelease(o)
    }

    private fun parseRelease(o: JsonObject): Release? {
        val tag = o["tag_name"]?.jsonPrimitive?.content ?: return null
        val code = codeFromTag(tag) ?: return null
        val asset = o["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { a ->
            val n = a["name"]?.jsonPrimitive?.content.orEmpty()
            n.startsWith("ContourEQ-") && n.endsWith(".apk") && !n.contains("Wear")
        }
        return Release(
            versionCode = code,
            versionName = tag.trimStart('v'),
            notes = o["body"]?.jsonPrimitive?.content.orEmpty().trim(),
            apkUrl = asset?.get("browser_download_url")?.jsonPrimitive?.content,
            apkSize = asset?.get("size")?.jsonPrimitive?.long ?: 0L,
        )
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "ContourEQ/${BuildConfig.VERSION_NAME}")
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        try {
            if (c.responseCode != 200) throw java.io.IOException("GitHub returned ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Checks for a newer release. Quiet failures: no network just means "not now". */
    /** False in the Google Play build: Play delivers updates there. */
    val enabled get() = BuildConfig.SELF_UPDATE

    suspend fun check(): Release? = if (!enabled) null else withContext(Dispatchers.IO) {
        _state.value = State.Checking
        try {
            val r = parseRelease(get("$API/latest"))
            if (r != null && r.versionCode > BuildConfig.VERSION_CODE && r.apkUrl != null) {
                _state.value = State.Available(r); r
            } else {
                _state.value = State.UpToDate; null
            }
        } catch (e: Exception) {
            _state.value = State.Failed("Couldn't check for updates. Check your connection.")
            null
        }
    }

    /** Release notes for the version that's installed (for "What's new"). */
    suspend fun notesForInstalled(): String? = withContext(Dispatchers.IO) {
        try { parseRelease(get("$API/tags/v${BuildConfig.VERSION_NAME}"))?.notes } catch (_: Exception) { null }
    }

    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** Downloads the APK and starts the system install. */
    suspend fun downloadAndInstall(context: Context, r: Release) = withContext(Dispatchers.IO) {
        val url = r.apkUrl ?: return@withContext
        try {
            _state.value = State.Downloading(r, 0f)
            val file = File(context.cacheDir, "update.apk")
            val c = URL(url).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", "ContourEQ/${BuildConfig.VERSION_NAME}")
            c.instanceFollowRedirects = true
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            val total = c.contentLengthLong.takeIf { it > 0 } ?: r.apkSize
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) _state.value = State.Downloading(r, (done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            c.disconnect()
            _state.value = State.Installing(r)
            install(context, file)
        } catch (e: Exception) {
            Diagnostics.nonFatal(context, "update download", e)
            _state.value = State.Failed("Download failed: ${e.message ?: "network error"}")
        }
    }

    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("contour.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val pi = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(pi.intentSender)
        }
    }

    internal fun reportInstall(status: Int, message: String?) {
        if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            _state.value = State.Failed(message ?: "Install was cancelled")
        }
    }

    // ---- background check ----

    fun scheduleChecks(context: Context) {
        if (!enabled) return
        try {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "contour-updates", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS).build(),
            )
        } catch (e: Throwable) {
            Diagnostics.nonFatal(context, "update schedule", e)
        }
    }

    fun notifyAvailable(context: Context, r: Release) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("updates", tr("Updates"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 30, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            44,
            NotificationCompat.Builder(context, "updates")
                .setSmallIcon(R.drawable.ic_stat_eq)
                .setContentTitle("Contour EQ ${r.versionName} is ready")
                .setContentText(r.notes.lineSequence().firstOrNull()?.removePrefix("- ") ?: tr("Tap to update"))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}

/** Android tells us here how the install went; shows its confirm screen when needed. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        Updates.reportInstall(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Updates.check()?.let { Updates.notifyAvailable(applicationContext, it) }
        return Result.success()
    }
}
