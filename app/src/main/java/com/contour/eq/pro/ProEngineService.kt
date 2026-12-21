package com.contour.eq.pro

import com.contour.eq.ui.tr

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.contour.eq.Diagnostics
import com.contour.eq.R
import com.contour.eq.data.Repository
import com.contour.eq.dsp.ProPlan
import com.contour.eq.ui.MainActivity
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hosts the Pro engine. Android requires capture to run in a foreground service of type
 * "media projection", started right after you approve the capture prompt.
 */
class ProEngineService : Service() {
    private lateinit var repo: Repository
    private var projection: MediaProjection? = null
    private var engine: ProEngine? = null
    private var muter: SessionMuter? = null
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Diagnostics.nonFatal(this, "pro engine", e) }
    )

    override fun onCreate() {
        super.onCreate()
        repo = Repository.get(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        if (!startAsForeground()) {
            repo.updateProStatus { it.copy(running = false, error = "Android didn't allow the capture to start. Try Start again.") }
            stopSelf()
            return START_NOT_STICKY
        }
        if (code != Activity.RESULT_OK || data == null || engine != null) {
            if (engine == null) stopSelf()
            return START_NOT_STICKY
        }
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("No capture permission")
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            projection = mp
            val s = repo.state.value
            val excludedUids = s.pro.excluded.mapNotNull { pkg ->
                try { packageManager.getPackageUid(pkg, 0) } catch (_: Exception) { null }
            }.toSet()
            val e = ProEngine(mp, s.pro.split, excludedUids)
            e.start()
            engine = e
            muter = SessionMuter(this, { repo.state.value.pro.excluded }, { e.ownSessions() })
            running = true
            repo.updateProStatus { it.copy(running = true, error = null, latencyMs = e.latencyMs) }
            watch(e)
        } catch (e: Throwable) {
            Diagnostics.nonFatal(this, "pro start", e)
            repo.updateProStatus { it.copy(running = false, error = e.message ?: e.javaClass.simpleName) }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private var irCache: Pair<String, com.contour.eq.dsp.IrKernel?>? = null

    /** The loaded impulse response, prepared once per file. */
    private fun irKernel(s: com.contour.eq.data.ProSettings): com.contour.eq.dsp.IrKernel? {
        val name = s.irName ?: return null
        val f = Impulse.file(this)
        val key = "$name|${f.lastModified()}"
        irCache?.let { if (it.first == key) return it.second }
        val k = try { Impulse.kernel(f, name, ProEngine.SAMPLE_RATE.toDouble()) } catch (t: Throwable) {
            Diagnostics.nonFatal(this, "ir", t); null
        }
        irCache = key to k
        return k
    }

    private fun watch(e: ProEngine) {
        // keep the DSP in sync with whatever is playing: device, app, profile, A/B, on/off
        scope.launch {
            combine(listOf<kotlinx.coroutines.flow.Flow<Any?>>(repo.state, repo.currentDevice, repo.volume, repo.foregroundApp, repo.bypass, repo.liveInputs)) {
                it.toList()
            }.distinctUntilChanged().collectLatest {
                val s = repo.state.value
                val device = repo.currentDevice.value
                val active = s.enabled && !repo.bypass.value
                val correction = repo.correctionFor(device, s)
                val media = repo.withBoost(repo.withFinder(repo.activeProfile(s, device)), s)
                val ir = irKernel(s.pro)
                e.setPlan("media", if (active) ProPlan.build(media, correction, repo.volume.value, s.pro, ProEngine.SAMPLE_RATE.toDouble(), ir) else ProPlan.PASS)
                val game = s.pro.gameProfileId?.let { repo.profile(it, s) } ?: media
                e.setPlan("game", if (active) ProPlan.build(game, correction, repo.volume.value, s.pro, ProEngine.SAMPLE_RATE.toDouble(), ir) else ProPlan.PASS)
            }
        }
        // mute originals of the apps we're processing; refresh as apps start and stop
        scope.launch {
            while (isActive) {
                val apps = try { muter?.tick() ?: emptyList() } catch (t: Throwable) { Diagnostics.nonFatal(this@ProEngineService, "mute", t); emptyList() }
                repo.updateProStatus { it.copy(processed = apps, unmuted = muter?.unmuted ?: emptyList()) }
                delay(1200)
            }
        }
    }

    /**
     * Android requires startForeground() soon after startForegroundService(), but refuses the
     * "media projection" type unless capture was just approved. If it refuses, fall back to a
     * plain type so the app isn't killed, then stop cleanly. Returns true if capture may run.
     */
    private fun startAsForeground(): Boolean {
        val n = buildNotification()
        return try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            ServiceCompat.startForeground(this, NOTIF_ID, n, type)
            true
        } catch (e: Throwable) {
            Diagnostics.nonFatal(this, "pro foreground", e)
            try {
                val fallback = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
                ServiceCompat.startForeground(this, NOTIF_ID, n, fallback)
            } catch (e2: Throwable) {
                Diagnostics.nonFatal(this, "pro foreground fallback", e2)
            }
            false
        }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Pro engine"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 20, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 21, Intent(this, ProEngineService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_eq)
            .setContentTitle(tr("Contour Pro engine"))
            .setContentText(tr("Processing your apps' audio"))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, tr("Stop Pro"), stop)
            .build()
        return n
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        muter?.releaseAll()
        engine?.stop()
        try { projection?.stop() } catch (_: Throwable) {}
        repo.updateProStatus { it.copy(running = false, processed = emptyList()) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "pro_engine"
        private const val NOTIF_ID = 43
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_STOP = "com.contour.eq.PRO_STOP"

        @Volatile var running = false
            private set

        /** Call with the result of the system capture prompt. */
        fun start(context: Context, resultCode: Int, data: Intent) {
            if (!com.contour.eq.billing.Pro.active) return
            val i = Intent(context, ProEngineService::class.java).putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ProEngineService::class.java))
        }
    }
}
