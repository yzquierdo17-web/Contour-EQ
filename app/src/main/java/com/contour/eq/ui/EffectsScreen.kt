package com.contour.eq.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Palette
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.contour.eq.data.AppState
import com.contour.eq.data.EngineStatus
import com.contour.eq.data.EqProfile
import com.contour.eq.data.Repository
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun EffectsScreen(repo: Repository, profile: EqProfile, state: AppState, status: EngineStatus, volume: Double) {
    fun edit(t: (EqProfile) -> EqProfile) = repo.editActive(t)
    fun r1(v: Double) = (v * 10).roundToInt() / 10.0
    var hearingTest by remember { mutableStateOf(false) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    if (hearingTest) HearingTestDialog(repo) { hearingTest = false }

    val sleepUntil by repo.sleepUntil.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleepUntil) {
        while (sleepUntil != null) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
    }

    Column(Modifier.fillMaxSize()) {
    FxSectionBar(section) { section = it }
    // each section starts at its top
    key(section) {
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (section == 0) {
            item {
                SectionCard {
                    IconTitle(Icons.Filled.VolumeUp, "Gain")
                    SwitchRow(
                        "Auto headroom", "Lowers volume by the biggest boost so nothing clips",
                        profile.autoPreamp, info = "Boosting a band can push the loudest moments past the maximum, which distorts. Auto headroom turns the overall level down by exactly your biggest boost, so boosts stay clean. Turn the phone volume up a touch to compensate.",
                    ) { on -> edit { it.copy(autoPreamp = on) } }
                    LabeledSlider("Preamp", profile.preampDb, fmtDb(profile.preampDb), -15.0..6.0,
                        onChange = { v -> edit { it.copy(preampDb = r1(v)) } },
                        exact = Exact(profile.preampDb, -15.0, 6.0, "dB") { v -> edit { it.copy(preampDb = r1(v)) } })
                    BoostControl(repo, state)
                    val b = profile.balance
                    LabeledSlider(
                        "Balance", b,
                        when { abs(b) < 0.01 -> "Center"; b < 0 -> "L ${(-b * 100).roundToInt()}%"; else -> "R ${(b * 100).roundToInt()}%" },
                        -1.0..1.0,
                        onChange = { v -> edit { it.copy(balance = if (abs(v) < 0.03) 0.0 else (v * 100).roundToInt() / 100.0) } },
                    )
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Tune, "Tone")
                    LabeledSlider("Bass boost", profile.bassBoostDb, fmtDb(profile.bassBoostDb), 0.0..12.0,
                        onChange = { v -> edit { it.copy(bassBoostDb = r1(v)) } },
                        exact = Exact(profile.bassBoostDb, 0.0, 12.0, "dB") { v -> edit { it.copy(bassBoostDb = r1(v)) } })
                    LabeledSlider("Treble", profile.trebleDb, fmtDb(profile.trebleDb), -8.0..8.0,
                        onChange = { v -> edit { it.copy(trebleDb = r1(v)) } },
                        exact = Exact(profile.trebleDb, -8.0, 8.0, "dB") { v -> edit { it.copy(trebleDb = r1(v)) } })
                    LabeledSlider(
                        "Bass enhancer", profile.bassEnhancer,
                        if (profile.bassEnhancer < 0.01) "Off" else "${(profile.bassEnhancer * 100).roundToInt()}%",
                        0.0..1.0,
                        onChange = { v -> edit { it.copy(bassEnhancer = if (v < 0.03) 0.0 else (v * 100).roundToInt() / 100.0) } },
                    )
                    Text(
                        "Tight, punchy bass for earbuds and speakers: lifts the punch range, trims rumble they can't play, and compresses it so it stays strong.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Compress, "Volume leveler")
                    SwitchRow(
                        "Even out loudness", "Tames loud ads, quiet dialogue and sudden explosions",
                        profile.leveler, info = "A compressor: it turns loud parts down and quiet parts up so the level stays steady. Great for videos and night listening; keep it off for music you want dynamic.",
                    ) { on -> edit { it.copy(leveler = on) } }
                    LabeledSlider(
                        "Strength", profile.levelerStrength, "${(profile.levelerStrength * 100).roundToInt()}%", 0.0..1.0,
                        onChange = { v -> edit { it.copy(levelerStrength = (v * 100).roundToInt() / 100.0) } },
                        enabled = profile.leveler,
                    )
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Hearing, "Hearing test")
                    val has = profile.hearingLeft.isNotEmpty() || profile.hearingRight.isNotEmpty()
                    Text(
                        if (has) "Your per-ear correction is saved in this profile."
                        else "Tune the sound to your own ears, left and right separately. About 2 minutes.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                    if (has) {
                        SwitchRow("Apply my hearing correction", null, profile.hearingEnabled) { on ->
                            edit { it.copy(hearingEnabled = on) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { hearingTest = true }) { Text(if (has) "Retake test" else "Start test") }
                        if (has) {
                            OutlinedButton(onClick = { edit { it.copy(hearingLeft = emptyList(), hearingRight = emptyList()) } }) {
                                Text("Clear")
                            }
                        }
                    }
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.GraphicEq, "Loudness")
                    SwitchRow(
                        "Loudness compensation",
                        "Restores bass and treble at low volume (now ${(volume * 100).roundToInt()}%)",
                        profile.loudness, info = "Our ears hear less bass and treble when it's quiet. This adds them back in proportion to how far the volume is down, so quiet listening still sounds full.",
                    ) { on -> edit { it.copy(loudness = on) } }
                    LabeledSlider(
                        "Strength", profile.loudnessStrength, "${(profile.loudnessStrength * 100).roundToInt()}%", 0.0..1.0,
                        onChange = { v -> edit { it.copy(loudnessStrength = (v * 100).roundToInt() / 100.0) } },
                        enabled = profile.loudness,
                    )
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Shield, "Limiter")
                    SwitchRow("Limiter", "Catches peaks before they distort", profile.limiterEnabled, info = "A safety net that stops anything from going above the threshold. Leave it on; it only acts on the loudest peaks.") { on ->
                        edit { it.copy(limiterEnabled = on) }
                    }
                    LabeledSlider(
                        "Threshold", profile.limiterThresholdDb, String.format(Locale.US, "%.1f dB", profile.limiterThresholdDb),
                        -18.0..0.0,
                        onChange = { v -> edit { it.copy(limiterThresholdDb = r1(v)) } },
                        enabled = profile.limiterEnabled,
                        exact = Exact(profile.limiterThresholdDb, -18.0, 0.0, "dB") { v -> edit { it.copy(limiterThresholdDb = r1(v)) } },
                    )
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.SurroundSound, "Spatial")
                    LabeledSlider(
                        "Virtualizer",
                        profile.virtualizerStrength.toDouble(),
                        if (profile.virtualizerStrength == 0) "Off" else "${profile.virtualizerStrength / 10}%",
                        0.0..1000.0,
                        onChange = { v -> edit { it.copy(virtualizerStrength = (v / 50).roundToInt() * 50) } },
                        enabled = status.virtualizerSupported,
                    )
                    if (!status.virtualizerSupported) {
                        Text("This phone's audio driver doesn't offer a virtualizer.", color = Warn, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Widens the stage on headphones. Some phones only apply it to wired/USB output.",
                            color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { SpatialAudioCard() }
        }
        if (section == 1) {
            item { ProGate("Pro engine", Icons.Filled.AutoAwesome, "Crossfeed, harmonic bass, stereo width and separate game sound, on every app.") { ProEngineCard(repo, state) } }
            item {
                val pro by repo.proStatus.collectAsStateWithLifecycle()
                ProGate("Dynamic EQ", Icons.Filled.GraphicEq, "Bands that turn down only when harsh sounds, sibilance or boom get too loud.") { DynamicEqCard(repo, profile, pro.running) }
            }
            item { ProGate("Convolution", Icons.Filled.AutoAwesome, "Load impulse responses (WAV) for rooms, speakers or exact headphone correction.") { ConvolutionCard(repo, state) } }
        }
        if (section == 2) {
            item { ProGate("Smart switching", Icons.Filled.AutoMode, "Switch profiles automatically by time of day and by music genre.") { SmartSwitchingCard(repo, state) } }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Bedtime, "Sleep timer")
                    val until = sleepUntil
                    if (until != null) {
                        val left = ((until - now) / 1000).coerceAtLeast(0)
                        Text(
                            String.format(Locale.US, "%d:%02d left", left / 60, left % 60),
                            style = MaterialTheme.typography.headlineSmall, color = Accent,
                        )
                        Text(
                            "Night mode is on (loudness + leveler). Volume fades out near the end, then playback pauses.",
                            color = TextDim, style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        DepthChip("Cancel", false, onClick = { repo.cancelSleep() })
                    } else {
                        Text("Fade out and pause after:", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth().chipScroll(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(15, 30, 45, 60, 90).forEach { m -> DepthChip("$m min", false, onClick = { repo.startSleep(m) }) }
                        }
                    }
                }
            }
        }
        if (section == 3) {
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Wallpaper, "Visualizer wallpaper")
                    Text(
                        "3D spectrum bars on your home and lock screen that move with whatever is playing. Pauses when hidden, so it doesn't drain the battery.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    DepthChip("Set as wallpaper", false, onClick = {
                        val i = android.content.Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
                            android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                            android.content.ComponentName(context, com.contour.eq.service.VisualizerWallpaper::class.java),
                        )
                        try { context.startActivity(i) } catch (_: Exception) {
                            context.startActivity(android.content.Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
                        }
                    })
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Palette, "Appearance")
                    Text("Theme", style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("dark" to "Dark", "light" to "Aluminum", "system" to "System").forEach { (id, label) ->
                            DepthChip(label, state.themeMode == id, onClick = { repo.setLook { it.copy(themeMode = id) } })
                        }
                    }
                    Text("Language", style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.chipScroll().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        I18n.CHOICES.forEach { (id, label) ->
                            DepthChip(label, state.language == id, onClick = { repo.setLook { it.copy(language = id) } })
                        }
                    }
                    SwitchRow(
                        "Live notification",
                        if (android.os.Build.VERSION.SDK_INT >= 36) "Profile in the status bar chip and on the lock screen" else "Needs Android 16",
                        state.liveNotification,
                        enabled = android.os.Build.VERSION.SDK_INT >= 36,
                    ) { on -> repo.setLook { it.copy(liveNotification = on) } }
                    SwitchRow("High contrast", "Brighter text and edges", state.highContrast) { on ->
                        repo.setLook { it.copy(highContrast = on) }
                    }
                    SwitchRow(
                        "Motion lighting",
                        "Light and shadows follow your phone's tilt",
                        state.motionLighting,
                    ) { repo.setMotionLighting(it) }
                    LabeledSlider(
                        "Tilt sensitivity", state.tiltSensitivity.toDouble(), "${(state.tiltSensitivity * 100).roundToInt()}%", 0.0..2.0,
                        onChange = { v -> repo.setLook { it.copy(tiltSensitivity = ((v * 20).roundToInt() / 20.0).toFloat()) } },
                        enabled = state.motionLighting,
                    )
                    LabeledSlider(
                        "Shadow strength", state.shadowStrength.toDouble(), "${(state.shadowStrength * 100).roundToInt()}%", 0.0..1.5,
                        onChange = { v -> repo.setLook { it.copy(shadowStrength = ((v * 20).roundToInt() / 20.0).toFloat()) } },
                    )
                    LabeledSlider(
                        "Waterfall depth", state.waterfallDepth.toDouble(), "${state.waterfallDepth} frames", 8.0..32.0,
                        onChange = { v -> repo.setLook { it.copy(waterfallDepth = v.roundToInt()) } },
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Effects quality", style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("auto" to "Auto", "high" to "High", "low" to "Battery saver").forEach { (id, label) ->
                            DepthChip(label, state.quality == id, onClick = { repo.setLook { it.copy(quality = id) } })
                        }
                    }
                    if (state.quality == "auto" && state.autoLowDetected) {
                        Text(
                            "Auto simplified the effects because this phone was dropping frames.",
                            color = Warn, style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { repo.setLook { it.copy(autoLowDetected = false) } }) { Text("Try full effects again") }
                    }
                }
            }
            item {
                SectionCard {
                    IconTitle(Icons.Filled.Memory, "Engine")
                    var unrestricted by remember { mutableStateOf(com.contour.eq.service.Background.isUnrestricted(context)) }
                    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                        unrestricted = com.contour.eq.service.Background.isUnrestricted(context)
                        onPauseOrDispose { }
                    }
                    if (!unrestricted) {
                        Text(
                            "Your phone may stop the EQ when the app is closed. Allow Contour to run in the background (Unrestricted battery) to keep it on.",
                            color = Warn, style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(6.dp))
                        DepthChip("Allow background", false, onClick = { com.contour.eq.service.Background.requestUnrestricted(context) })
                        Spacer(Modifier.height(8.dp))
                    } else {
                        StatusLine("Background", "Unrestricted, stays on when closed", true)
                    }
                    SwitchRow(
                        "Global mode",
                        "Apply to all audio (games, browsers, any app). If music apps sound unchanged with this on, turn it off to process them directly.",
                        state.globalMode, info = "Global mode puts the EQ on Android's final mix, so every app is covered. Some phones don't allow it; then Contour processes music apps one by one instead.",
                    ) { repo.setGlobalMode(it) }
                    Spacer(Modifier.height(6.dp))
                    StatusLine("Service", if (status.running) "Running" else "Stopped", status.running)
                    StatusLine(
                        "Global mix",
                        when {
                            status.globalAttached -> "Attached"
                            status.globalError != null -> "Not supported here (${status.globalError})"
                            else -> "Off"
                        },
                        status.globalAttached,
                    )
                    StatusLine(
                        "App sessions",
                        when {
                            status.sessions.isEmpty() -> "None yet — press play in Spotify, YouTube Music, Poweramp…"
                            status.globalAttached -> status.sessions.values.distinct().joinToString { it.substringAfterLast('.') } +
                                " (standing by: global mix already covers them)"
                            else -> status.sessions.values.distinct().joinToString { it.substringAfterLast('.') }
                        },
                        status.sessions.isNotEmpty(),
                    )
                }
            }
        }
    }
    }
    }
}

@Composable
private fun StatusLine(label: String, value: String, good: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.width(110.dp), color = TextDim, style = MaterialTheme.typography.bodySmall)
        Text(value, color = if (good) Accent else TextDim, style = MaterialTheme.typography.bodySmall)
    }
}


/** Sound · Pro · Automation · App: keeps each part of Effects short. */
@Composable
private fun FxSectionBar(selected: Int, onSelect: (Int) -> Unit) {
    val sections = listOf(
        Icons.Filled.Tune to "Sound", Icons.Filled.AutoAwesome to "Pro",
        Icons.Filled.AutoMode to "Smart", Icons.Filled.Palette to "App",
    )
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    val roomy = maxWidth >= 360.dp
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).sunken(16.dp).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        sections.forEachIndexed { i, (icon, label) ->
            val on = i == selected
            Row(
                Modifier.weight(1f)
                    .then(if (on) Modifier.raised(12.dp, 4.dp) else Modifier)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(i) }
                    .semantics { contentDescription = label; this.selected = on }
                    .testTag("fx_$label")
                    .padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (roomy || on) {
                    Icon(icon, null, Modifier.size(16.dp), tint = if (on) Accent else TextDim)
                    Spacer(Modifier.width(4.dp))
                }
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) MaterialTheme.colorScheme.onSurface else TextDim, maxLines = 1, softWrap = false)
            }
        }
    }
    }
}
