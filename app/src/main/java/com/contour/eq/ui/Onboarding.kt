package com.contour.eq.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.contour.eq.audio.ForegroundAppTracker
import com.contour.eq.data.AppState
import com.contour.eq.data.OutputDevice
import com.contour.eq.data.Presets
import com.contour.eq.data.Repository
import com.contour.eq.service.EqService

private fun granted(context: Context, perm: String) =
    ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

/** First-run setup: what the app does, the permissions it needs (and why), headphones, starting sound. */
@Composable
fun Onboarding(repo: Repository, state: AppState, device: OutputDevice) {
    val context = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(4) { i ->
                Box(Modifier.weight(1f).height(6.dp).sunken(3.dp)) {
                    if (i <= step) Box(Modifier.fillMaxSize().background(Accent, RoundedCornerShape(3.dp)))
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        AnimatedContent(targetState = step, modifier = Modifier.weight(1f), label = "onboarding") { s ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                when (s) {
                    0 -> Welcome()
                    1 -> Permissions()
                    2 -> Headphones(repo, state, device)
                    else -> StartingSound(repo, state)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) TextButton(onClick = { step-- }) { Text("Back") }
            Spacer(Modifier.weight(1f))
            Button(onClick = {
                if (step < 3) step++ else { repo.setOnboarded(); EqService.start(context) }
            }) { Text(if (step < 3) "Continue" else "Start listening") }
        }
    }
}

@Composable
private fun Welcome() {
    Spacer(Modifier.height(30.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(88.dp).raised(44.dp, 18.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.GraphicEq, null, tint = Accent, modifier = Modifier.size(44.dp))
        }
    }
    Spacer(Modifier.height(24.dp))
    Text("Contour EQ", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Text("Your sound, on every output", color = TextDim, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Spacer(Modifier.height(28.dp))
    listOf(
        Icons.Filled.Headphones to "Bluetooth, USB DACs and the headphone jack each get their own sound, switched automatically.",
        Icons.Filled.CheckCircle to "Headphones are corrected with AutoEQ measurements, with your taste on top.",
        Icons.Filled.Apps to "Works in every app: music, video and games.",
    ).forEach { (icon, text) ->
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).sunken(19.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Accent, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(14.dp))
            Text(text)
        }
    }
}

@Composable
private fun Permissions() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    Text("A few permissions", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text("Each one is optional except notifications. Here's exactly what they're for.", color = TextDim)
    Spacer(Modifier.height(16.dp))
    key(tick) {
        if (Build.VERSION.SDK_INT >= 33) {
            PermissionRow(
                Icons.Filled.Notifications, "Notifications",
                "Android stops background apps unless they show a notification. This keeps your EQ running.",
                granted(context, Manifest.permission.POST_NOTIFICATIONS),
            ) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            PermissionRow(
                Icons.Filled.Bluetooth, "Nearby devices",
                "Reads your Bluetooth headphones' name, so each pair gets its own sound and AutoEQ match.",
                granted(context, Manifest.permission.BLUETOOTH_CONNECT),
            ) { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
        }
        PermissionRow(
            Icons.Filled.BatteryChargingFull, "Run in the background",
            "Recommended, especially on Motorola: lets the EQ keep working when the app is closed. Choose \"Allow\" (Unrestricted battery).",
            com.contour.eq.service.Background.isUnrestricted(context),
        ) { com.contour.eq.service.Background.requestUnrestricted(context) }
        PermissionRow(
            Icons.Filled.Apps, "Usage access (optional)",
            "Tells which app is open, for per-app profiles and suggestions. Opens Settings: find Contour EQ and turn it on.",
            ForegroundAppTracker.hasPermission(context),
        ) { context.startActivity(ForegroundAppTracker.permissionIntent()) }
        PermissionRow(
            Icons.Filled.GraphicEq, "Microphone (optional)",
            "Only for the live spectrum: Android uses this permission to let apps see output levels. Nothing is recorded.",
            granted(context, Manifest.permission.RECORD_AUDIO),
        ) { launcher.launch(Manifest.permission.RECORD_AUDIO) }
    }
}

@Composable
private fun PermissionRow(icon: ImageVector, title: String, why: String, ok: Boolean, onAllow: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).raised(18.dp, 8.dp).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Accent)
            Spacer(Modifier.width(10.dp))
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            if (ok) Icon(Icons.Filled.CheckCircle, "Allowed", tint = Accent)
            else DepthChip("Allow", false, onClick = onAllow)
        }
        Spacer(Modifier.height(4.dp))
        Text(why, color = TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Headphones(repo: Repository, state: AppState, device: OutputDevice) {
    Text("Your headphones", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text(
        "Contour can correct your headphones' sound using lab measurements of 8,800+ models.",
        color = TextDim,
    )
    Spacer(Modifier.height(16.dp))
    SwitchRow(
        "Auto-detect Bluetooth headphones",
        "Find and apply the correction when they connect",
        state.autoCorrection,
    ) { repo.setAutoCorrection(it) }
    Spacer(Modifier.height(8.dp))
    if (device.kind != com.contour.eq.data.OutputKind.SPEAKER) {
        CorrectionCard(repo, device, state.deviceCorrections[device.key], device.key in state.autoChecked, state.autoCorrection)
    } else {
        Text(
            "Plug in or connect your headphones now to set them up, or do it later from the EQ tab.",
            color = TextDim, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun StartingSound(repo: Repository, state: AppState) {
    Text("Pick a starting sound", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text("Used everywhere until you set something per device or app. Change it any time.", color = TextDim)
    Spacer(Modifier.height(16.dp))
    val picks = listOf("preset.flat", "preset.bass", "preset.vshape", "preset.vocal", "preset.footsteps", "preset.late_night")
    picks.mapNotNull { id -> Presets.all.firstOrNull { it.id == id } }.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 5.dp)) {
            row.forEach { p ->
                val selected = state.defaultProfileId == p.id
                Column(
                    Modifier.weight(1f)
                        .then(if (selected) Modifier.sunken(18.dp) else Modifier.raised(18.dp, 8.dp))
                        .clickable { repo.setDefault(p.id) }
                        .padding(12.dp),
                ) {
                    Sparkline(p, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Text(p.name, color = if (selected) Accent else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
