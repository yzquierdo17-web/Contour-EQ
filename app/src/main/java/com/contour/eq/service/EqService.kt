package com.contour.eq.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.core.content.ContextCompat
import com.contour.eq.R
import com.contour.eq.audio.EffectEngine
import com.contour.eq.audio.ForegroundAppTracker
import com.contour.eq.data.AutoEqCatalog
import com.contour.eq.data.EqProfile
import com.contour.eq.data.OutputKind
import com.contour.eq.audio.OutputDeviceMonitor
import com.contour.eq.data.Repository
import com.contour.eq.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the equalizer alive in the background:
 *  - attaches to the global mix (session 0) and to every session media apps announce
 *  - watches the output route and volume
 *  - re-applies the right profile whenever any of that changes
 */
class EqService : Service() {

    private lateinit var repo: Repository
    private lateinit var engine: EffectEngine
    private lateinit var monitor: OutputDeviceMonitor
    private lateinit var audioManager: AudioManager
    private lateinit var appTracker: ForegroundAppTracker
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = handleSessionIntent(intent)
    }

    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = readVolume()
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        repo = Repository.get(this)
        engine = EffectEngine(repo)
        audioManager = getSystemService(AudioManager::class.java)
        startAsForeground()

        monitor = OutputDeviceMonitor(this) { repo.onDeviceChanged(it) }
        monitor.start()

        ContextCompat.registerReceiver(
            this, sessionReceiver,
            IntentFilter().apply {
                addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
        readVolume()

        repo.updateStatus { it.copy(running = true) }

        // Global mode on/off
        scope.launch {
            repo.state.map { it.globalMode && it.enabled }.distinctUntilChanged().collectLatest { wantGlobal ->
                if (wantGlobal && !engine.isAttached(EffectEngine.GLOBAL_SESSION)) {
                    engine.attach(EffectEngine.GLOBAL_SESSION, "Global mix")
                } else if (!wantGlobal && engine.isAttached(EffectEngine.GLOBAL_SESSION)) {
                    engine.detach(EffectEngine.GLOBAL_SESSION)
                }
            }
        }

        // Per-app profiles: only poll usage stats while the feature is on
        appTracker = ForegroundAppTracker(
            this,
            isMapped = { pkg -> repo.state.value.appProfiles.containsKey(pkg) },
            onChange = { repo.onForegroundApp(it) },
        )
        scope.launch {
            repo.state.map { it.perAppEnabled && it.appProfiles.isNotEmpty() }.distinctUntilChanged().collectLatest { on ->
                if (on) appTracker.start() else appTracker.stop()
            }
        }

        // AutoEQ: when new Bluetooth headphones connect, find and apply their correction
        val catalog = AutoEqCatalog(this)
        scope.launch {
            repo.currentDevice.collectLatest { device ->
                val s = repo.state.value
                if (device.kind != OutputKind.BLUETOOTH || !s.autoCorrection) return@collectLatest
                if (s.deviceCorrections.containsKey(device.key) || device.key in s.autoChecked) return@collectLatest
                try {
                    val entry = catalog.match(catalog.load(), device.name)
                    if (entry == null) {
                        repo.markAutoChecked(device.key)
                    } else {
                        repo.setCorrection(device.key, catalog.fetchCorrection(entry, auto = true))
                        Log.i(TAG, "AutoEQ: ${device.name} -> ${entry.name} (${entry.source})")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "AutoEQ lookup failed, will retry next connect", e)
                }
            }
        }

        // Re-apply on profile edit, route/app/volume change, or A/B bypass
        scope.launch {
            combine(repo.state, repo.currentDevice, repo.volume, repo.foregroundApp, repo.bypass) { s, device, vol, app, bypass ->
                Applied(repo.effectiveProfile(s, device, app), vol, s.enabled && !bypass, s.enabled, device.name, app)
            }.distinctUntilChanged().collectLatest { a ->
                engine.apply(a.profile, a.volume, a.processing)
                val where = a.app?.let { ForegroundAppTracker.labelOf(this@EqService, it) } ?: a.deviceName
                updateNotification(if (a.enabled) "$where · ${a.profile.name}" else "Paused")
                ContourWidget.updateAll(this@EqService)
                ContourTile.refresh(this@EqService)
            }
        }
    }

    private data class Applied(
        val profile: EqProfile, val volume: Double, val processing: Boolean,
        val enabled: Boolean, val deviceName: String, val app: String?,
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SESSION -> IntentCompat.getParcelableExtra(intent, EXTRA_FORWARDED, Intent::class.java)?.let { handleSessionIntent(it) }
            ACTION_TOGGLE -> repo.setEnabled(!repo.state.value.enabled)
        }
        return START_STICKY
    }

    private fun handleSessionIntent(intent: Intent) {
        val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
        val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: "unknown"
        if (session <= 0) return
        when (intent.action) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                Log.i(TAG, "open session $session from $pkg")
                engine.attach(session, pkg)
            }
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                Log.i(TAG, "close session $session from $pkg")
                engine.detach(session)
            }
        }
    }

    private fun readVolume() {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        repo.onVolumeChanged(cur.toDouble() / max)
    }

    // ---- notification ---------------------------------------------------

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Equalizer running", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Keeps Contour EQ active for all audio outputs"
                setShowBadge(false)
            }
        )
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification("Starting…"), type)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, EqService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val enabled = if (::repo.isInitialized) repo.state.value.enabled else true
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_eq)
            .setContentTitle("Contour EQ")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, if (enabled) "Pause EQ" else "Resume EQ", toggle)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        try { unregisterReceiver(sessionReceiver) } catch (_: Exception) {}
        contentResolver.unregisterContentObserver(volumeObserver)
        monitor.stop()
        if (::appTracker.isInitialized) appTracker.stop()
        engine.releaseAll()
        repo.updateStatus { it.copy(running = false) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "ContourService"
        private const val CHANNEL = "eq_running"
        private const val NOTIF_ID = 42
        const val ACTION_SESSION = "com.contour.eq.SESSION"
        const val ACTION_TOGGLE = "com.contour.eq.TOGGLE"
        const val EXTRA_FORWARDED = "forwarded"

        @Volatile var running = false
            private set

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, EqService::class.java))
            } catch (e: Exception) {
                // Android 12+ blocks starting from the background in some cases; the app will start it when opened.
                Log.w(TAG, "Could not start service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, EqService::class.java))
        }
    }
}
