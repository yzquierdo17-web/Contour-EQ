package com.contour.eq.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.contour.eq.audio.ForegroundAppTracker
import com.contour.eq.data.AppState
import com.contour.eq.data.Repository
import com.contour.eq.pro.ProEngineService
import com.contour.eq.pro.ShizukuSetup
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Pro engine: setup checklist, start/stop, and the effects only it can do. */
@Composable
fun ProEngineCard(repo: Repository, state: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by repo.proStatus.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val shizuku = remember(tick) { ShizukuSetup.state(context) }
    val ready = remember(tick) { ShizukuSetup.proReady(context) }
    var setupLog by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showAdb by remember { mutableStateOf(false) }
    var pickGame by remember { mutableStateOf(false) }
    var pickExclude by remember { mutableStateOf(false) }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) ProEngineService.start(context, r.resultCode, data)
        else repo.updateProStatus { it.copy(error = "Capture wasn't allowed. Tap Start and choose \"Start now\" (entire screen).") }
    }

    SectionCard {
        IconTitle(Icons.Filled.Bolt, "Pro engine", info = "Normally Contour uses Android's built-in EQ effects. The Pro engine instead captures each app's audio, silences the original and plays its own processed copy. That allows effects Android's effects can't do, at the cost of a little delay.") {
            StatusPill(if (status.running) "On" else "Off", status.running)
        }
        Text(
            "Contour processes your apps' audio itself instead of using Android's built-in effects. " +
                "Unlocks crossfeed, harmonic bass, stereo width and separate game/media sound.",
            color = TextDim, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(10.dp))

        if (!ready) {
            Text("One-time setup", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            SetupStep(
                done = shizuku == ShizukuSetup.State.READY,
                title = when (shizuku) {
                    ShizukuSetup.State.NOT_INSTALLED -> "Install Shizuku"
                    ShizukuSetup.State.NOT_RUNNING -> "Start Shizuku"
                    ShizukuSetup.State.NEEDS_PERMISSION -> "Allow Contour in Shizuku"
                    ShizukuSetup.State.READY -> "Shizuku is ready"
                },
                hint = when (shizuku) {
                    ShizukuSetup.State.NOT_INSTALLED -> "Free app that gives Contour the setup rights it needs, without root."
                    ShizukuSetup.State.NOT_RUNNING -> "Open Shizuku and start it with Wireless debugging (it explains how). Come back after."
                    ShizukuSetup.State.NEEDS_PERMISSION -> "Shizuku will ask whether Contour EQ may use it."
                    ShizukuSetup.State.READY -> "Now run the setup below."
                },
                action = when (shizuku) {
                    ShizukuSetup.State.NOT_INSTALLED -> "Get Shizuku" to {
                        openUrl(context, "https://play.google.com/store/apps/details?id=${ShizukuSetup.SHIZUKU_PACKAGE}"); Unit
                    }
                    ShizukuSetup.State.NOT_RUNNING -> "Open Shizuku" to {
                        context.packageManager.getLaunchIntentForPackage(ShizukuSetup.SHIZUKU_PACKAGE)?.let { context.startActivity(it) }; Unit
                    }
                    ShizukuSetup.State.NEEDS_PERMISSION -> "Allow" to {
                        scope.launch { ShizukuSetup.requestPermission(); tick++ }; Unit
                    }
                    ShizukuSetup.State.READY -> null
                },
            )
            SetupStep(
                done = false,
                title = "Grant Pro engine access",
                hint = "Runs the one-time grants through Shizuku (also turns on usage access and unrestricted battery).",
                action = if (shizuku == ShizukuSetup.State.READY && !busy) "Run setup" to {
                    busy = true
                    scope.launch {
                        setupLog = try { ShizukuSetup.grantAll(context) } catch (e: Exception) { "Setup failed: ${e.message}" }
                        busy = false; tick++
                    }; Unit
                } else null,
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp), color = Accent)
            setupLog?.let { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = TextDim) }
            TextButton(onClick = { showAdb = !showAdb }) { Text(if (showAdb) "Hide computer setup" else "No Shizuku? Set up with a computer (ADB)") }
            AnimatedVisibility(showAdb) {
                Column {
                    val cmds = ShizukuSetup.commands(context.packageName).joinToString("\n") { "adb shell $it" }
                    SelectionContainer {
                        Text(cmds, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = TextDim)
                    }
                    DepthChip("Copy commands", false, onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", cmds))
                    })
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = Accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Setup done", color = TextDim, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            if (status.running) {
                Text(
                    if (status.processed.isEmpty()) "Waiting for audio… play something."
                    else "Processing: " + status.processed.map { ForegroundAppTracker.labelOf(context, it) }.distinct().joinToString(),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text("About ${status.latencyMs} ms of delay; fine for music and video, noticeable in fast games.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                if (status.unmuted.isNotEmpty()) {
                    val names = status.unmuted.map { ForegroundAppTracker.labelOf(context, it) }.distinct()
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Couldn't silence ${names.joinToString()}'s original sound, so you'd hear it twice (an echo). " +
                            "Leave it alone and restart Pro to fix it.",
                        color = Warn, style = MaterialTheme.typography.bodySmall,
                    )
                    DepthChip("Leave alone and restart", false, onClick = {
                        repo.setPro { it.copy(excluded = it.excluded + status.unmuted) }
                        ProEngineService.stop(context)
                    })
                }
                Spacer(Modifier.height(8.dp))
                DepthChip("Stop Pro engine", false, onClick = { ProEngineService.stop(context) })
            } else {
                DepthChip("Start Pro engine", false, onClick = {
                    val mpm = context.getSystemService(MediaProjectionManager::class.java)
                    val i = if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                    else mpm.createScreenCaptureIntent()
                    consent.launch(i)
                })
                Text(
                    "Android will ask to start capturing. Choose \"Start now\". Only audio is used; nothing is recorded or saved.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        status.error?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }

        Spacer(Modifier.height(12.dp))
        Text("Pro effects", fontWeight = FontWeight.SemiBold)
        val pro = state.pro
        LabeledSlider(
            "Crossfeed", pro.crossfeed, if (pro.crossfeed < 0.01) "Off" else "${(pro.crossfeed * 100).roundToInt()}%", 0.0..1.0,
            info = "Headphones put each channel in only one ear, which can feel \"inside your head\". Crossfeed blends a little of each side into the other, like speakers in a room.",
            onChange = { v -> repo.setPro { it.copy(crossfeed = if (v < 0.03) 0.0 else (v * 100).roundToInt() / 100.0) } },
        )
        LabeledSlider(
            "Harmonic bass", pro.harmonics, if (pro.harmonics < 0.01) "Off" else "${(pro.harmonics * 100).roundToInt()}%", 0.0..1.0,
            info = "Small drivers can't play deep bass. This adds the overtones of the bass, which your brain hears as the missing low notes: deeper-sounding bass without overloading the driver.",
            onChange = { v -> repo.setPro { it.copy(harmonics = if (v < 0.03) 0.0 else (v * 100).roundToInt() / 100.0) } },
        )
        LabeledSlider(
            "Stereo width", pro.width,
            when { pro.width < 0.97 -> "Narrower ${(pro.width * 100).roundToInt()}%"; pro.width > 1.03 -> "Wider ${(pro.width * 100).roundToInt()}%"; else -> "Normal" },
            0.0..2.0,
            onChange = { v -> repo.setPro { it.copy(width = if (kotlin.math.abs(v - 1) < 0.04) 1.0 else (v * 100).roundToInt() / 100.0) } },
        )
        SwitchRow(
            "Separate game and media sound",
            "Games get their own profile; voice chat is never touched. Applies next time Pro starts.",
            pro.split,
        ) { on -> repo.setPro { it.copy(split = on) } }
        if (pro.split) {
            val gameName = pro.gameProfileId?.let { repo.profile(it, state).name } ?: "Same as media"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Game profile: $gameName", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                DepthChip("Change", false, onClick = { pickGame = true })
            }
        }

        Spacer(Modifier.height(10.dp))
        Text("Left alone", fontWeight = FontWeight.SemiBold)
        Text(
            "Apps that block audio capture (like Spotify and Chrome) would go silent if muted, so they keep playing normally without Pro effects.",
            color = TextDim, style = MaterialTheme.typography.bodySmall,
        )
        val installed = remember(pro.excluded) {
            pro.excluded.filter { runCatching { context.packageManager.getApplicationInfo(it, 0) }.isSuccess }
                .sortedBy { ForegroundAppTracker.labelOf(context, it).lowercase() }
        }
        if (installed.isEmpty()) Text("None of these apps are installed.", color = TextDim, style = MaterialTheme.typography.bodySmall)
        installed.forEach { pkg ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(remember(pkg) { ForegroundAppTracker.labelOf(context, pkg) }, Modifier.weight(1f))
                IconButton(onClick = { repo.setPro { it.copy(excluded = it.excluded - pkg) } }) {
                    Icon(Icons.Filled.Close, "Stop leaving alone", tint = TextDim)
                }
            }
        }
        DepthChip("Add app", false, onClick = { pickExclude = true })
    }

    if (pickGame) {
        ProfilePickerDialog(
            "Profile for games", repo.allProfiles(state), state.pro.gameProfileId, allowNone = "Same as media",
            onPick = { id -> repo.setPro { it.copy(gameProfileId = id) }; pickGame = false },
            onDismiss = { pickGame = false },
        )
    }
    if (pickExclude) {
        AppPickerDialog(
            onPick = { pkg, _ -> repo.setPro { it.copy(excluded = it.excluded + pkg) }; pickExclude = false },
            onDismiss = { pickExclude = false },
        )
    }
}

@Composable
private fun SetupStep(done: Boolean, title: String, hint: String, action: Pair<String, () -> Unit>?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).sunken(13.dp), contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Filled.CheckCircle, null, tint = Accent, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(hint, color = TextDim, style = MaterialTheme.typography.bodySmall)
            if (action != null) {
                Spacer(Modifier.height(6.dp))
                DepthChip(action.first, false, onClick = action.second)
            }
        }
    }
}

/** Small lit pill showing on/off. */
@Composable
fun StatusPill(text: String, on: Boolean) {
    val pulse by rememberInfiniteTransition(label = "pill").animateFloat(
        0.4f, 1f, infiniteRepeatable(androidx.compose.animation.core.tween(1200), androidx.compose.animation.core.RepeatMode.Reverse), label = "p",
    )
    Row(
        Modifier.sunken(12.dp).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(8.dp)) {
            drawCircle(if (on) Accent.copy(alpha = pulse) else TextDim)
        }
        Spacer(Modifier.width(6.dp))
        Text(text, color = if (on) Accent else TextDim, style = MaterialTheme.typography.labelMedium)
    }
}

private fun openUrl(context: Context, url: String) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
}
