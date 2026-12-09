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
import androidx.compose.foundation.background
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

        val perms = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (perms.isNotEmpty()) permissionLauncher.launch(perms.toTypedArray())

        forwardSession(intent)
        setContent { ContourTheme { MainScreen(repo) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forwardSession(intent)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(repo: Repository) {
    val state by repo.state.collectAsStateWithLifecycle()
    val device by repo.currentDevice.collectAsStateWithLifecycle()
    val status by repo.status.collectAsStateWithLifecycle()
    val volume by repo.volume.collectAsStateWithLifecycle()
    val fgApp by repo.foregroundApp.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val overridePkg = repo.overridingApp(state, fgApp)
    val overrideLabel = overridePkg?.let { remember(it) { ForegroundAppTracker.labelOf(context, it) } }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val profile = repo.activeProfile(state, device, fgApp)
    val profiles = repo.allProfiles(state)

    Box(Modifier.fillMaxSize().background(PageBrush)) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("Contour EQ") },
                actions = {
                    Text(if (state.enabled) "On" else "Off", color = if (state.enabled) Accent else TextDim)
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = state.enabled, onCheckedChange = { repo.setEnabled(it) })
                    Spacer(Modifier.width(12.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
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
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!state.enabled) {
                Text(
                    "Equalizer paused — audio is playing unprocessed",
                    color = Warn, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            when (tab) {
                0 -> EqScreen(repo, profile, device, volume, profiles, overrideLabel, overridePkg)
                1 -> EffectsScreen(repo, profile, state, status, volume)
                2 -> DevicesScreen(repo, state, device)
                else -> ProfilesScreen(repo, state, profile, device)
            }
        }
    }
}
}
