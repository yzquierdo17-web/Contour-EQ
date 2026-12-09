package com.contour.eq.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
}

@Composable
fun DevicesScreen(repo: Repository, state: AppState, current: OutputDevice) {
    var target by remember { mutableStateOf<PickTarget?>(null) }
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
            }
        }
        item {
            SectionCard {
                Text("By output type", fontWeight = FontWeight.SemiBold)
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
                Text("Your devices", fontWeight = FontWeight.SemiBold)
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
                                nameOf(state.deviceProfiles[d.key]) ?: "Follows ${d.kind.label} setting",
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
                Text("Fallback", fontWeight = FontWeight.SemiBold)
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
        null -> Unit
    }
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
