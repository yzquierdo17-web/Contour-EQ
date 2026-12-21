package com.contour.eq.service

import com.contour.eq.ui.tr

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
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import com.contour.eq.Diagnostics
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
    /** What the notification/widget/tile/watch currently show; skip refreshes that change nothing. */
    private var lastShown = ""
    // A failing background task is logged and survived, never allowed to crash the app.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Diagnostics.nonFatal(this, "service task", e) }
    )

    /** Runs one startup step; a failure there disables that feature instead of the whole app. */
    private inline fun safely(step: String, block: () -> Unit) {
        try { block() } catch (e: Throwable) { Diagnostics.nonFatal(this, step, e) }
    }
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

        monitor = OutputDeviceMonitor(this, { repo.onDeviceChanged(it) }, { repo.onDetails(it) })
        safely("device monitor") { monitor.start() }

        safely("session receiver") {
            ContextCompat.registerReceiver(
                this, sessionReceiver,
                IntentFilter().apply {
                    addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                    addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
                },
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
        safely("volume observer") {
            contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
            readVolume()
        }

        repo.updateStatus { it.copy(running = true) }

        // Global mode on/off
        scope.launch {
            // The Pro engine mutes and processes apps itself; the classic global effect stands down meanwhile.
            combine(repo.state, repo.proStatus) { st, pro -> st.globalMode && st.enabled && !Diagnostics.safeMode && !pro.running }
                .distinctUntilChanged().collectLatest { wantGlobal ->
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
            onRaw = { repo.onLastApp(it) },
        )
        scope.launch {
            repo.state.map { (it.perAppEnabled && it.appProfiles.isNotEmpty()) || it.smartSuggestions }.distinctUntilChanged().collectLatest { on ->
                if (on) appTracker.start() else appTracker.stop()
            }
        }

        scope.launch { repo.sleepUntil.collect { runSleep(it) } }
        scope.launch {
            combine(repo.nowPlaying, repo.state, repo.currentDevice) { _, _, _ -> Unit }.collect {
                NowPlayingWidget.updateAll(this@EqService)
                Shortcuts.update(this@EqService, repo.state.value)
            }
        }
        // time rules: re-check every minute, on the minute
        scope.launch {
            while (true) {
                repo.tickClock()
                kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L + 50)
            }
        }

        // Pro engine started: release every classic effect so the two never fight over a session
        scope.launch {
            repo.proStatus.map { it.running }.distinctUntilChanged().collect { pro -> if (pro) engine.detachAll() }
        }

        // Voice chat detection: calls and VoIP apps put audio in communication mode
        scope.launch {
            while (true) {
                val m = audioManager.mode
                repo.onChatChanged(m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_IN_CALL)
                kotlinx.coroutines.delay(1500)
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
            combine(
                combine(
                    repo.state, repo.currentDevice, repo.volume, repo.foregroundApp,
                    // Contour Player applies the effects itself while playing, so the system chain steps aside
                    combine(repo.bypass, repo.inChat, repo.proStatus, repo.playerActive) { b, c, pro, pl -> Triple(b || pl, c, pro.running) },
                ) { s, device, vol, app, flags ->
                    com.contour.eq.ui.I18n.apply(s.language)
                    val bypass = flags.first || flags.third
                    val label = if (repo.chatOverride(s)) tr("Voice chat") else app?.let { ForegroundAppTracker.labelOf(this@EqService, it) }
                    Applied(repo.effectiveProfile(s, device, app), vol, s.enabled && !bypass, s.enabled, device.name, label)
                },
                repo.sleepUntil,
                repo.liveInputs,
            ) { first, sleep, _ ->
                // the blind test's preview (if any) is resolved inside effectiveProfile
                val a = first.copy(profile = repo.effectiveProfile())
                // While the sleep timer runs: gentle loudness + leveler so quiet listening stays clear
                if (sleep != null) a.copy(profile = a.profile.copy(loudness = true, leveler = true, levelerStrength = maxOf(0.6, a.profile.levelerStrength))) else a
            }.distinctUntilChanged().collectLatest { a ->
                engine.apply(a.profile, a.volume, a.processing)
                val where = a.app ?: a.deviceName
                val shownKey = "${a.enabled}|$where|${a.profile.name}|${Diagnostics.safeMode}|${repo.state.value.liveNotification}|${com.contour.eq.ui.I18n.lang}"
                if (shownKey == lastShown) return@collectLatest
                lastShown = shownKey
                safely("notification") {
                    chip = a.profile.name
                    updateNotification(
                        when {
                            Diagnostics.safeMode -> tr("Safe mode · open the app")
                            a.enabled -> "$where · ${a.profile.name}"
                            else -> tr("Paused")
                        }
                    )
                }
                safely("widget") { ContourWidget.updateAll(this@EqService) }
                safely("tile") { ContourTile.refresh(this@EqService) }
                safely("watch") { WearBridge.push(this@EqService, a.enabled, a.profile.name, where) }
            }
        }
    }

    private data class Applied(
        val profile: EqProfile, val volume: Double, val processing: Boolean,
        val enabled: Boolean, val deviceName: String, val app: String?,
    )

    // ---- sleep timer: fade the media volume over the last part, then pause playback ----

    private var sleepJob: kotlinx.coroutines.Job? = null
    private var volumeBeforeSleep = -1

    private fun runSleep(until: Long?) {
        sleepJob?.cancel()
        if (until == null) return
        sleepJob = scope.launch {
            val fadeMs = minOf(5 * 60_000L, (until - System.currentTimeMillis()) / 3)
            kotlinx.coroutines.delay((until - fadeMs - System.currentTimeMillis()).coerceAtLeast(0))
            volumeBeforeSleep = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val steps = volumeBeforeSleep.coerceAtLeast(1)
            for (i in 1..steps) {
                kotlinx.coroutines.delay(fadeMs / steps)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (volumeBeforeSleep - i).coerceAtLeast(0), 0)
            }
            pauseOtherPlayers()
            kotlinx.coroutines.delay(1500)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volumeBeforeSleep, 0)
            volumeBeforeSleep = -1
            repo.cancelSleep()
        }
    }

    /** Asking for audio focus makes music and video apps pause themselves. */
    private fun pauseOtherPlayers() {
        val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            ).build()
        audioManager.requestAudioFocus(req)
        handler.postDelayed({ audioManager.abandonAudioFocusRequest(req) }, 3000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_NEXT -> repo.cycleProfile(1)
            ACTION_PREV -> repo.cycleProfile(-1)
            ACTION_SESSION -> IntentCompat.getParcelableExtra(intent, EXTRA_FORWARDED, Intent::class.java)?.let { handleSessionIntent(it) }
            ACTION_TOGGLE -> repo.setEnabled(!repo.state.value.enabled)
        }
        return START_STICKY
    }

    private fun handleSessionIntent(intent: Intent) {
        val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
        val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: "unknown"
        if (session <= 0) return
        if (Diagnostics.safeMode || com.contour.eq.pro.ProEngineService.running) return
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
            NotificationChannel(CHANNEL, tr("Equalizer running"), NotificationManager.IMPORTANCE_LOW).apply {
                description = tr("Keeps Contour EQ active for all audio outputs")
                setShowBadge(false)
            }
        )
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(tr("Starting…")), type)
    }

    /** Short text for the Android 16 status-bar chip. */
    private var chip = ""

    /**
     * Android 16 "Live Updates": asks for the notification to be promoted to the status-bar
     * chip and lock screen. Called through reflection so it works without the API 36 SDK; older
     * Android, or a user who turned Live Updates off, simply gets the normal notification.
     */
    private fun promote(n: Notification): Notification {
        if (Build.VERSION.SDK_INT < 36 || !::repo.isInitialized || !repo.state.value.liveNotification) return n
        return try {
            val b = Notification.Builder.recoverBuilder(this, n)
            val cls = Notification.Builder::class.java
            cls.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true)
            if (chip.isNotBlank()) runCatching { cls.getMethod("setShortCriticalText", String::class.java).invoke(b, chip.take(12)) }
            b.build()
        } catch (t: Throwable) {
            n
        }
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
            .addAction(0, tr("◀ Preset"), serviceIntent(ACTION_PREV, 2))
            .addAction(0, if (enabled) tr("Pause EQ") else tr("Resume EQ"), toggle)
            .addAction(0, tr("Preset ▶"), serviceIntent(ACTION_NEXT, 3))
            .build()
            .let { promote(it) }
    }

    private fun serviceIntent(action: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, EqService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        running = false
        // Stopped by the system (not by the user turning the EQ off)? Come back shortly.
        if (::repo.isInitialized && repo.state.value.enabled) Background.checkSoon(applicationContext)
        scope.cancel()
        try { unregisterReceiver(sessionReceiver) } catch (_: Exception) {}
        safely("unregister observer") { contentResolver.unregisterContentObserver(volumeObserver) }
        safely("restore volume") { if (volumeBeforeSleep >= 0) audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volumeBeforeSleep, 0) }
        safely("stop monitor") { monitor.stop() }
        if (::appTracker.isInitialized) appTracker.stop()
        engine.releaseAll()
        repo.updateStatus { it.copy(running = false) }
        super.onDestroy()
    }

    /** Swiped out of Recents: some phones then stop the service, so line up a restart. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (repo.state.value.enabled) Background.checkSoon(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "ContourService"
        private const val CHANNEL = "eq_running"
        private const val NOTIF_ID = 42
        const val ACTION_SESSION = "com.contour.eq.SESSION"
        const val ACTION_TOGGLE = "com.contour.eq.TOGGLE"
        const val ACTION_NEXT = "com.contour.eq.NEXT"
        const val ACTION_PREV = "com.contour.eq.PREV"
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
