package com.contour.eq.ui

import android.Manifest
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.contour.eq.audio.ForegroundAppTracker
import com.contour.eq.data.Repository
import com.contour.eq.service.EqService

class MainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { EqService.start(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = Repository.get(this)
        EqService.start(this)

        forwardSession(intent)
        readLink(intent)
        readTab(intent)
        // Motion lighting follows the setting while the app is on screen
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                repo.state.map { it.motionLighting }.distinctUntilChanged().collect { on ->
                    if (on && !com.contour.eq.Diagnostics.safeMode) tilt.start() else tilt.stop()
                }
            }
        }
        setContent {
            val s by repo.state.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            Look.light = when (s.themeMode) { "light" -> true; "system" -> !systemDark; else -> false }
            Look.highContrast = s.highContrast
            Look.shadowStrength = s.shadowStrength
            Look.tiltSensitivity = s.tiltSensitivity
            Look.waterfallDepth = s.waterfallDepth
            Look.lowQuality = com.contour.eq.Diagnostics.safeMode || s.quality == "low" || (s.quality == "auto" && s.autoLowDetected)
            val light = Look.light
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            ContourTheme { MainScreen(repo, pendingLink.value) { pendingLink.value = null } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forwardSession(intent)
        readLink(intent)
        readTab(intent)
    }

    private fun readTab(intent: Intent?) {
        intent?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it >= 0 }?.let { requestedTab.value = it }
        // app-icon shortcut: use a favorite profile on whatever is playing now
        if (intent?.action == com.contour.eq.service.Shortcuts.ACTION_USE_PROFILE) {
            val id = intent.getStringExtra(com.contour.eq.service.Shortcuts.EXTRA_PROFILE) ?: return
            val repo = com.contour.eq.data.Repository.get(this)
            repo.assignDevice(repo.currentDevice.value.key, id)
            Toaster.showRaw("${tr("Using")} ${repo.profile(id).name}")
            intent.action = null
        }
    }

    companion object {
        const val EXTRA_TAB = "com.contour.eq.TAB"
        const val TAB_MUSIC = 1
        /** A tab another screen (widget, player notification) asked to open. */
        val requestedTab = kotlinx.coroutines.flow.MutableStateFlow(-1)
    }

    /** A shared profile link (contoureq://profile/...) opened from chat, browser or camera. */
    private val pendingLink = mutableStateOf<String?>(null)

    private fun readLink(intent: Intent?) {
        val data = intent?.dataString ?: return
        if (data.startsWith(Repository.SHARE_PREFIX)) pendingLink.value = data
    }

    /** Opened from a player's "Equalizer" button: make sure we're attached to its session. */
    private fun forwardSession(intent: Intent?) {
        if (intent?.action != AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL) return
        val open = Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).putExtras(intent)
        try {
            startService(
                Intent(this, EqService::class.java)
                    .setAction(EqService.ACTION_SESSION)
                    .putExtra(EqService.EXTRA_FORWARDED, open)
            )
        } catch (_: Exception) {}
    }

    private val tilt by lazy { TiltLight(this) }

    // ---- auto quality: watch for dropped frames and simplify effects if the phone struggles ----

    private var frames = 0
    private var janky = 0
    private val frameListener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        val repo = Repository.get(this)
        val st = repo.state.value
        if (st.quality != "auto" || st.autoLowDetected) return@OnFrameMetricsAvailableListener
        frames++
        if (metrics.getMetric(FrameMetrics.TOTAL_DURATION) > 22_000_000L) janky++
        if (frames >= 300) {
            if (janky > frames * 0.3) {
                Log.i("ContourLook", "Auto quality: $janky/$frames slow frames, simplifying effects")
                repo.setLook { it.copy(autoLowDetected = true) }
            }
            frames = 0; janky = 0
        }
    }

    override fun onPause() {
        super.onPause()
        tilt.stop()
        try { window.removeOnFrameMetricsAvailableListener(frameListener) } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        frames = 0; janky = 0
        window.addOnFrameMetricsAvailableListener(frameListener, android.os.Handler(mainLooper))
        // Restart if the system killed us while in the background.
        if (!EqService.running) EqService.start(this)
    }
}

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("EQ", Icons.Filled.Equalizer),
    Tab("Music", Icons.Filled.MusicNote),
    Tab("Effects", Icons.Filled.GraphicEq),
    Tab("Devices", Icons.Filled.Devices),
    Tab("Profiles", Icons.Filled.LibraryMusic),
)

@Composable
private fun SafeModeBanner() {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).raised(18.dp, 8.dp).padding(14.dp)) {
        Text("Safe mode", color = Warn, fontWeight = FontWeight.SemiBold)
        Text(
            "Contour crashed twice, so the EQ is paused while you send a report. Sending it shows exactly what went wrong.",
            color = TextDim, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DepthChip("Send report", false, onClick = {
                val crash = com.contour.eq.Diagnostics.pendingCrash(context)
                com.contour.eq.Diagnostics.share(context, crash ?: com.contour.eq.Diagnostics.report(context))
            })
            DepthChip("Try normal mode", false, onClick = {
                com.contour.eq.Diagnostics.leaveSafeMode(context)
                EqService.stop(context)
                EqService.start(context)
                (context as? android.app.Activity)?.recreate()
            })
        }
    }
}

@Composable
fun MainScreen(repo: Repository, sharedLink: String? = null, onLinkHandled: () -> Unit = {}) {
    val state by repo.state.collectAsStateWithLifecycle()
    remember(state.language) { I18n.apply(state.language) }
    val device by repo.currentDevice.collectAsStateWithLifecycle()
    val status by repo.status.collectAsStateWithLifecycle()
    val volume by repo.volume.collectAsStateWithLifecycle()
    val fgApp by repo.foregroundApp.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val inChat by repo.inChat.collectAsStateWithLifecycle()
    val proOn = repo.proStatus.collectAsStateWithLifecycle().value.running
    val chatActive = state.chatEnabled && inChat
    val overridePkg = if (chatActive) null else repo.overridingApp(state, fgApp)
    val appLabel = overridePkg?.let { remember(it) { ForegroundAppTracker.labelOf(context, it) } }
    val overrideLabel = if (chatActive) "Voice chat" else appLabel
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val wantTab by MainActivity.requestedTab.collectAsStateWithLifecycle()
    LaunchedEffect(wantTab) { if (wantTab >= 0) { tab = wantTab; MainActivity.requestedTab.value = -1 } }

    val profile = repo.activeProfile(state, device, fgApp)

    if (!state.onboarded) {
        Box(Modifier.fillMaxSize().background(PageBrush)) { Onboarding(repo, state, device) }
        return
    }
    if (sharedLink != null) ImportSharedDialog(sharedLink, repo, onLinkHandled)
    if (state.tourDone) WhatsNewOnUpdate(repo)

    // Crashed last time? Offer to send the report (nothing is sent automatically).
    var crash by remember { mutableStateOf(com.contour.eq.Diagnostics.pendingCrash(context)) }
    crash?.let { report ->
        AlertDialog(
            onDismissRequest = { com.contour.eq.Diagnostics.clearCrash(context); crash = null },
            title = { Text("Sorry, Contour EQ closed unexpectedly") },
            text = { Text("A report was saved on your phone. Sending it shows exactly what went wrong so it can be fixed. It has your phone model and the app's log, nothing personal.") },
            confirmButton = {
                TextButton(onClick = {
                    com.contour.eq.Diagnostics.share(context, report)
                    com.contour.eq.Diagnostics.clearCrash(context); crash = null
                }) { Text("Send report") }
            },
            dismissButton = {
                TextButton(onClick = { com.contour.eq.Diagnostics.clearCrash(context); crash = null }) { Text("Not now") }
            },
        )
    }
    val profiles = repo.allProfiles(state)

    Box(Modifier.fillMaxSize().background(PageBrush)) {
    val fullPlayer by MusicUi.openFull.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
    val snackbar = remember { SnackbarHostState() }
    var showHelp by remember { mutableStateOf(false) }
    if (showHelp) HelpSheet(tab) { showHelp = false }
    if (!state.tourDone) TourDialog { repo.setLook { it.copy(tourDone = true) } }
    LaunchedEffect(Unit) {
        Toaster.messages.collect { m ->
            snackbar.currentSnackbarData?.dismiss()
            launch {
                val r = snackbar.showSnackbar(m.text, actionLabel = m.action, duration = if (m.action != null) SnackbarDuration.Long else SnackbarDuration.Short)
                if (r == SnackbarResult.ActionPerformed) m.onAction?.invoke()
            }
        }
    }
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Contour EQ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    val correction = state.deviceCorrections[device.key]?.takeIf { it.enabled }
                    Text(
                        when {
                            !state.enabled -> "Paused · audio is unprocessed"
                            else -> listOfNotNull(
                                overrideLabel ?: device.name, profile.name, correction?.let { "AutoEQ" },
                                if (proOn) "Pro" else null,
                            ).joinToString(" · ")
                        },
                        color = if (state.enabled) TextDim else Warn,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = { showHelp = true }, modifier = Modifier.testTag("help")) {
                    Icon(Icons.AutoMirrored.Filled.HelpOutline, "Help", tint = TextDim)
                }
                PowerButton(state.enabled) { repo.setEnabled(!state.enabled) }
            }
        },
        bottomBar = {
            Column {
                GlobalMiniPlayer(visible = tab != MainActivity.TAB_MUSIC) { tab = MainActivity.TAB_MUSIC; MusicUi.openFull.value = true }
                DepthNavBar(tabs.map { it.label to it.icon }, tab) { tab = it }
            }
        },
    ) { pad ->
        AnimatedContent(
            targetState = tab,
            modifier = Modifier.padding(pad).fillMaxSize(),
            transitionSpec = {
                // Screens slide in from depth: the old one sinks back, the new one rises forward
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(320)) { it * dir / 5 } + fadeIn(tween(260)) + scaleIn(tween(320), initialScale = 0.93f)) togetherWith
                    (slideOutHorizontally(tween(320)) { -it * dir / 5 } + fadeOut(tween(200)) + scaleOut(tween(320), targetScale = 0.93f))
            },
            label = "tabs",
        ) { current ->
            Column(Modifier.fillMaxSize()) {
            if (com.contour.eq.Diagnostics.safeMode) SafeModeBanner()
            Box(Modifier.weight(1f)) {
            when (current) {
                0 -> EqScreen(repo, profile, device, volume, profiles, overrideLabel, overridePkg, state, chatActive)
                1 -> MusicScreen(repo, state)
                2 -> EffectsScreen(repo, profile, state, status, volume)
                3 -> DevicesScreen(repo, state, device)
                else -> ProfilesScreen(repo, state, profile, device)
            }
            }
            }
        }
    }
    androidx.compose.animation.AnimatedVisibility(
        fullPlayer,
        enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
    ) {
        FullPlayerOverlay(repo, state) { MusicUi.openFull.value = false }
    }
    }
}
}
