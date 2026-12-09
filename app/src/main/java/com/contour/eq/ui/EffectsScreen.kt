package com.contour.eq.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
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
    if (hearingTest) HearingTestDialog(repo) { hearingTest = false }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard {
                Title("Gain")
                SwitchRow(
                    "Auto headroom", "Lowers volume by the biggest boost so nothing clips",
                    profile.autoPreamp,
                ) { on -> edit { it.copy(autoPreamp = on) } }
                LabeledSlider("Preamp", profile.preampDb, fmtDb(profile.preampDb), -15.0..6.0,
                    onChange = { v -> edit { it.copy(preampDb = r1(v)) } })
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
                Title("Tone")
                LabeledSlider("Bass boost", profile.bassBoostDb, fmtDb(profile.bassBoostDb), 0.0..12.0,
                    onChange = { v -> edit { it.copy(bassBoostDb = r1(v)) } })
                LabeledSlider("Treble", profile.trebleDb, fmtDb(profile.trebleDb), -8.0..8.0,
                    onChange = { v -> edit { it.copy(trebleDb = r1(v)) } })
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
                Title("Volume leveler")
                SwitchRow(
                    "Even out loudness", "Tames loud ads, quiet dialogue and sudden explosions",
                    profile.leveler,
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
                Title("Hearing test")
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
                Title("Loudness")
                SwitchRow(
                    "Loudness compensation",
                    "Restores bass and treble at low volume (now ${(volume * 100).roundToInt()}%)",
                    profile.loudness,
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
                Title("Limiter")
                SwitchRow("Limiter", "Catches peaks before they distort", profile.limiterEnabled) { on ->
                    edit { it.copy(limiterEnabled = on) }
                }
                LabeledSlider(
                    "Threshold", profile.limiterThresholdDb, String.format(Locale.US, "%.1f dB", profile.limiterThresholdDb),
                    -18.0..0.0,
                    onChange = { v -> edit { it.copy(limiterThresholdDb = r1(v)) } },
                    enabled = profile.limiterEnabled,
                )
            }
        }
        item {
            SectionCard {
                Title("Spatial")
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
        item {
            SectionCard {
                Title("Engine")
                SwitchRow(
                    "Global mode",
                    "Apply to all audio (games, browsers, any app). Works on most phones.",
                    state.globalMode,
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
                    if (status.sessions.isEmpty()) "None yet — press play in Spotify, YouTube Music, Poweramp…"
                    else status.sessions.values.distinct().joinToString { it.substringAfterLast('.') },
                    status.sessions.isNotEmpty(),
                )
            }
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun StatusLine(label: String, value: String, good: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.width(110.dp), color = TextDim, style = MaterialTheme.typography.bodySmall)
        Text(value, color = if (good) Accent else TextDim, style = MaterialTheme.typography.bodySmall)
    }
}
