package com.contour.eq.ui

import android.Manifest
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Equalizer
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
        setContent { ContourTheme { MainScreen(repo, pendingLink.value) { pendingLink.value = null } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forwardSession(intent)
        readLink(intent)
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

    override fun onResume() {
        super.onResume()
        // Restart if the system killed us while in the background.
        if (!EqService.running) EqService.start(this)
    }
}

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("EQ", Icons.Filled.Equalizer),
    Tab("Effects", Icons.Filled.GraphicEq),
    Tab("Devices", Icons.Filled.Devices),
    Tab("Profiles", Icons.Filled.LibraryMusic),
)

@Composable
fun MainScreen(repo: Repository, sharedLink: String? = null, onLinkHandled: () -> Unit = {}) {
    val state by repo.state.collectAsStateWithLifecycle()
    val device by repo.currentDevice.collectAsStateWithLifecycle()
    val status by repo.status.collectAsStateWithLifecycle()
    val volume by repo.volume.collectAsStateWithLifecycle()
    val fgApp by repo.foregroundApp.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val inChat by repo.inChat.collectAsStateWithLifecycle()
    val chatActive = state.chatEnabled && inChat
    val overridePkg = if (chatActive) null else repo.overridingApp(state, fgApp)
    val appLabel = overridePkg?.let { remember(it) { ForegroundAppTracker.labelOf(context, it) } }
    val overrideLabel = if (chatActive) "Voice chat" else appLabel
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val profile = repo.activeProfile(state, device, fgApp)

    if (!state.onboarded) {
        Box(Modifier.fillMaxSize().background(PageBrush)) { Onboarding(repo, state, device) }
        return
    }
    if (sharedLink != null) ImportSharedDialog(sharedLink, repo, onLinkHandled)
    val profiles = repo.allProfiles(state)

    Box(Modifier.fillMaxSize().background(PageBrush)) {
    Scaffold(
        containerColor = Color.Transparent,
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
                            else -> listOfNotNull(overrideLabel ?: device.name, profile.name, correction?.let { "AutoEQ" }).joinToString(" · ")
                        },
                        color = if (state.enabled) TextDim else Warn,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
                PowerButton(state.enabled) { repo.setEnabled(!state.enabled) }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = Color.Transparent,
                modifier = Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).raised(28.dp, 18.dp),
                windowInsets = WindowInsets(0, 0, 0, 0),
            ) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon, null) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = SunkTop),
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        Crossfade(targetState = tab, modifier = Modifier.padding(pad).fillMaxSize(), label = "tabs") { current ->
            when (current) {
                0 -> EqScreen(repo, profile, device, volume, profiles, overrideLabel, overridePkg, state, chatActive)
                1 -> EffectsScreen(repo, profile, state, status, volume)
                2 -> DevicesScreen(repo, state, device)
                else -> ProfilesScreen(repo, state, profile, device)
            }
        }
    }
}
}
