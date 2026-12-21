package com.contour.eq.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.contour.eq.audio.ForegroundAppTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.contour.eq.data.AppState
import com.contour.eq.data.OutputDevice
import com.contour.eq.data.OutputKind
import com.contour.eq.data.Repository

private sealed interface PickTarget {
    data class Device(val device: OutputDevice) : PickTarget
    data class Kind(val kind: OutputKind) : PickTarget
    data object Default : PickTarget
    data class App(val pkg: String, val label: String) : PickTarget
    data object Chat : PickTarget
}

@Composable
fun DevicesScreen(repo: Repository, state: AppState, current: OutputDevice) {
    var target by remember { mutableStateOf<PickTarget?>(null) }
    var pickingApp by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var usageGranted by remember { mutableStateOf(ForegroundAppTracker.hasPermission(context)) }
    LifecycleResumeEffect(Unit) {
        usageGranted = ForegroundAppTracker.hasPermission(context)
        onPauseOrDispose { }
    }
    val profiles = repo.allProfiles(state)
    fun nameOf(id: String?) = id?.let { repo.profile(it, state).name }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard {
                Text("Playing through", color = TextDim, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                AssignRow(
                    current.kind, current.name,
                    "Profile: " + repo.activeProfile(state, current).name +
                        if (state.deviceProfiles.containsKey(current.key)) "" else " (from ${current.kind.label} setting)",
                ) { target = PickTarget.Device(current) }
                DeviceDetailsLine(repo, current)
            }
        }
        item {
            CorrectionCard(repo, current, state.deviceCorrections[current.key], current.key in state.autoChecked, state.autoCorrection)
        }
        item { MusicAppsCard(repo, state) }
        item {
            SectionCard {
                IconTitle(Icons.Filled.Tune, "By output type")
                Text("Used for any device of that type without its own profile.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                listOf(OutputKind.WIRED, OutputKind.USB, OutputKind.BLUETOOTH, OutputKind.SPEAKER).forEach { k ->
                    AssignRow(k, k.label, nameOf(state.kindProfiles[k]) ?: "Default (${nameOf(state.defaultProfileId)})") {
                        target = PickTarget.Kind(k)
                    }
                }
            }
        }
        item {
            SectionCard {
                IconTitle(Icons.Filled.Headphones, "Your devices")
                SwitchRow(
                    "Auto-detect headphones",
                    "Applies the AutoEQ correction when new Bluetooth headphones connect",
                    state.autoCorrection,
                ) { repo.setAutoCorrection(it) }
                if (state.knownDevices.isEmpty()) {
                    Text(
                        "Connect Bluetooth headphones, a USB DAC or wired headphones and they'll show up here.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                }
                state.knownDevices.forEach { d ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            AssignRow(
                                d.kind, d.name + if (d.key == current.key) "  •  connected" else "",
                                (nameOf(state.deviceProfiles[d.key]) ?: "Follows ${d.kind.label} setting") +
                                    (state.deviceCorrections[d.key]?.let { " · AutoEQ: ${it.name}" } ?: ""),
                            ) { target = PickTarget.Device(d) }
                        }
                        IconButton(onClick = { repo.forgetDevice(d.key) }) {
                            Icon(Icons.Filled.Close, "Forget", tint = TextDim)
                        }
                    }
                }
            }
        }
        item {
            SectionCard {
                IconTitle(Icons.Filled.Apps, "Per-app profiles")
                Text(
                    "Give a game or app its own sound. It takes over while that app is open, on any output.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                SwitchRow("Use per-app profiles", null, state.perAppEnabled) { repo.setPerApp(it) }
                if (state.perAppEnabled && !usageGranted) {
                    Text(
                        "Android needs Usage access to tell which app is open. Find Contour EQ in the list and turn it on.",
                        color = Warn, style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { context.startActivity(ForegroundAppTracker.permissionIntent()) }) {
                        Text("Open Usage access settings")
                    }
                }
                state.appProfiles.forEach { (pkg, pid) ->
                    val label = remember(pkg) { ForegroundAppTracker.labelOf(context, pkg) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).clickable { target = PickTarget.App(pkg, label) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Apps, null, tint = Accent)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(label)
                                Text(nameOf(pid) ?: "", color = TextDim, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        IconButton(onClick = { repo.assignApp(pkg, null) }) { Icon(Icons.Filled.Close, "Remove", tint = TextDim) }
                    }
                }
                OutlinedButton(onClick = { pickingApp = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add app")
                }
            }
        }
        item {
            SectionCard {
                IconTitle(Icons.Filled.Headset, "Voice chat mode")
                Text(
                    "While you're in a call or voice chat (Discord, WhatsApp, Meet…), switch game and media audio to a mix that leaves room for voices.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                SwitchRow("Use voice chat mode", null, state.chatEnabled) { repo.setChat(enabled = it) }
                AssignRow(OutputKind.OTHER, "Profile during voice chat", nameOf(state.chatProfileId) ?: "Chat Mix") {
                    target = PickTarget.Chat
                }
                Text(
                    "Android keeps voices in their own stream, so this shapes the game and music around them rather than the voices themselves.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        item {
            SectionCard {
                IconTitle(Icons.Filled.RecordVoiceOver, "Voice clarity", info = "Cuts rumble and boom and lifts the range where speech is clearest. Used for podcast and audiobook apps, and for tracks tagged as podcasts (needs notification access). Phone and internet calls are kept out of reach of all apps by Android, so they can't be changed.")
                SwitchRow("Clearer podcasts and audiobooks", "Uses the Voice clarity sound while spoken content plays", state.speechClarity) { on ->
                    repo.setLook { it.copy(speechClarity = on) }
                }
            }
        }
        item {
            SectionCard {
                IconTitle(Icons.Filled.Layers, "Fallback")
                AssignRow(OutputKind.OTHER, "Default profile", nameOf(state.defaultProfileId) ?: "Flat") {
                    target = PickTarget.Default
                }
            }
        }
    }

    when (val t = target) {
        is PickTarget.Device -> ProfilePickerDialog(
            "Profile for ${t.device.name}", profiles, state.deviceProfiles[t.device.key],
            allowNone = "Follow ${t.device.kind.label} setting",
            onPick = { repo.assignDevice(t.device.key, it); target = null },
            onDismiss = { target = null },
        )
        is PickTarget.Kind -> ProfilePickerDialog(
            "Profile for ${t.kind.label}", profiles, state.kindProfiles[t.kind],
            allowNone = "Use default profile",
            onPick = { repo.assignKind(t.kind, it); target = null },
            onDismiss = { target = null },
        )
        PickTarget.Default -> ProfilePickerDialog(
            "Default profile", profiles, state.defaultProfileId,
            onPick = { id -> if (id != null) repo.setDefault(id); target = null },
            onDismiss = { target = null },
        )
        is PickTarget.App -> ProfilePickerDialog(
            "Profile for ${t.label}", profiles, state.appProfiles[t.pkg],
            allowNone = "No app profile",
            onPick = { repo.assignApp(t.pkg, it); target = null },
            onDismiss = { target = null },
        )
        PickTarget.Chat -> ProfilePickerDialog(
            "Profile during voice chat", profiles, state.chatProfileId,
            onPick = { id -> if (id != null) repo.setChat(profileId = id); target = null },
            onDismiss = { target = null },
        )
        null -> Unit
    }

    if (pickingApp) {
        AppPickerDialog(
            onPick = { pkg, label -> pickingApp = false; target = PickTarget.App(pkg, label) },
            onDismiss = { pickingApp = false },
        )
    }
}

@Composable
fun AppPickerDialog(onPick: (String, String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<Pair<String, String>>?>(null) {
        value = withContext(Dispatchers.IO) { ForegroundAppTracker.launchableApps(context) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Choose an app") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search apps") })
                Spacer(Modifier.height(8.dp))
                val list = apps
                if (list == null) {
                    CircularProgressIndicator(Modifier.padding(16.dp))
                } else {
                    val shown = list.filter { query.isBlank() || it.second.contains(query, true) || it.first.contains(query, true) }
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(shown, key = { it.first }) { (pkg, label) ->
                            Column(Modifier.fillMaxWidth().clickable { onPick(pkg, label) }.padding(vertical = 10.dp)) {
                                Text(label)
                                Text(pkg, color = TextDim, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
    )
}

/** "Up to 384 kHz · 32-bit float · mixer 48 kHz · LDAC" for the current output. */
@Composable
private fun DeviceDetailsLine(repo: Repository, device: OutputDevice) {
    val d by repo.deviceDetails.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Bluetooth codec: only readable with the Pro engine setup (DUMP permission)
    val codec by produceState<String?>(null, device.key) {
        value = if (device.kind == OutputKind.BLUETOOTH && com.contour.eq.pro.ShizukuSetup.proReady(context)) {
            withContext(Dispatchers.IO) { bluetoothCodec() }
        } else null
    }
    val details = d ?: return
    fun khz(hz: Int) = if (hz % 1000 == 0) "${hz / 1000} kHz" else String.format(java.util.Locale.US, "%.1f kHz", hz / 1000.0)
    val parts = listOfNotNull(
        details.sampleRates.maxOrNull()?.let { "Up to ${khz(it)}" } ?: "Any sample rate",
        details.formats.lastOrNull(),
        details.channels.maxOrNull()?.let { if (it > 2) "$it channels" else null },
        details.mixerRate?.let { "Android mixes at ${khz(it)}" },
        codec,
    )
    Text(parts.joinToString(" · "), color = TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 36.dp))
}

private fun bluetoothCodec(): String? = try {
    val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "bluetooth_manager"))
    val text = p.inputStream.bufferedReader().use { it.readText() }
    Regex("(?i)(?:current codec|codecName)[:=]\\s*([A-Za-z0-9_+ ]{2,20}?)(?:[,}\\n]|$)").find(text)?.groupValues?.get(1)?.trim()
        ?.removePrefix("SOURCE_CODEC_TYPE_")?.uppercase()
} catch (_: Exception) {
    null
}

@Composable
private fun AssignRow(kind: OutputKind, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(kindIcon(kind), null, tint = Accent)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}
