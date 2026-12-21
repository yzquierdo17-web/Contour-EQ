package com.contour.eq.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Short help for each tab, opened from the "?" in the top bar. Tab order: EQ, Music, Effects, Devices, Profiles. */
private val HELP: List<Pair<String, List<Pair<String, String>>>> = listOf(
    "EQ" to listOf(
        "Your sound" to "The card at the top shows what's playing through and its profile. Tap Change to pick another profile for that output.",
        "Graphic and Parametric" to "Graphic has 10 faders. Parametric lets you drag bands on the graph; double-tap to add one, tap a band for exact values.",
        "Compare" to "Hold to compare plays the original sound until you let go.",
        "Find" to "Sweeps a boost across the sound. Where it sounds harsh or boomy, tap Cut here.",
        "Boost" to "Volume boost makes everything louder than the phone's maximum. The limiter keeps it clean.",
        "Meter and Spectrum" to "The meter's light turns red when the sound clips: lower a boost or the preamp.",
    ),
    "Music" to listOf(
        "Contour Player" to "Plays the music saved on your phone. Tap a song to play it and the rest of the list.",
        "Song menu" to "Use ⋮ on a song for Play next, Add to queue and Add to playlist.",
        "Full player" to "Tap the mini player for lyrics, the queue, sleep timer, fades, volume match and bit-perfect USB.",
        "Streaming apps" to "Spotify and other apps can't play here, but the EQ tab controls them and Devices → Music apps gives each its own sound.",
    ),
    "Effects" to listOf(
        "Sound" to "Gain, volume boost, tone, leveler, hearing test, loudness, limiter and spatial audio.",
        "Pro" to "Pro engine, dynamic EQ and convolution (Contour Pro).",
        "Smart" to "Switch profiles by time and genre, and the sleep timer.",
        "App" to "Theme, language, wallpaper, notification and engine settings.",
        "Too quiet?" to "Raise Preamp or Volume boost, keep the limiter on, or turn off Auto headroom.",
    ),
    "Devices" to listOf(
        "Per-device sound" to "Each output (Bluetooth, USB, wired, speaker) remembers its own profile.",
        "Per-app sound" to "Give games or apps their own sound. Music apps keep theirs even in the background.",
        "Voice chat and Voice clarity" to "A mix that leaves room for voices during calls, and clearer podcasts and audiobooks.",
        "AutoEQ and room" to "Correct your headphones from lab measurements, or measure your speaker in your room.",
    ),
    "Profiles" to listOf(
        "Library" to "Search, filter, favorite (★), use folders, and hold ≡ to reorder.",
        "Share and export" to "⋮ on a profile: QR code or link, or export for Equalizer APO, Wavelet or a spreadsheet.",
        "AutoEQ" to "Search 8,800+ headphones or import AutoEQ, GraphicEQ, CSV or REW files.",
        "Backup and sync" to "Back up everything to a file, or sync with another phone over Wi-Fi (Contour Pro).",
    ),
)

@Composable
fun HelpSheet(tab: Int, onDone: () -> Unit) {
    val (title, items) = HELP[tab.coerceIn(HELP.indices)]
    AlertDialog(
        onDismissRequest = onDone,
        icon = { Icon(Icons.AutoMirrored.Filled.HelpOutline, null, tint = Accent) },
        title = { Text("${tr("Help")} · ${tr(title)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { (h, body) ->
                    Text(h, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                    Text(body, color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Got it") } },
    )
}

/** A four-step tour shown once after setup. */
@Composable
fun TourDialog(onDone: () -> Unit) {
    val pages: List<Triple<ImageVector, String, String>> = listOf(
        Triple(Icons.Filled.Equalizer, "Your sound, per output", "The EQ tab shows what's playing through and its sound. Each output remembers its own: plug in, and it switches."),
        Triple(Icons.Filled.VolumeUp, "Louder when you need it", "Tap Boost on the EQ tab to go past the phone's maximum. The limiter keeps it clean."),
        Triple(Icons.Filled.MusicNote, "Music and streaming apps", "Play your own music in the Music tab. Spotify and other apps show on the EQ tab, and each can have its own sound."),
        Triple(Icons.Filled.Tune, "Everything else", "Effects is split into Sound, Pro, Smart and App. Tap ? at the top of any tab for help."),
    )
    var page by remember { mutableIntStateOf(0) }
    val (icon, title, body) = pages[page]
    AlertDialog(
        onDismissRequest = onDone,
        icon = { Icon(icon, null, tint = Accent, modifier = Modifier.size(32.dp)) },
        title = { Text(title, textAlign = TextAlign.Center) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(body, textAlign = TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pages.indices.forEach { i ->
                        Surface(Modifier.size(if (i == page) 10.dp else 7.dp), shape = MaterialTheme.shapes.extraLarge,
                            color = if (i == page) Accent else TextDim.copy(alpha = 0.4f)) {}
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (page < pages.lastIndex) page++ else onDone() }) { Text(if (page < pages.lastIndex) "Next" else "Start") }
        },
        dismissButton = { if (page < pages.lastIndex) TextButton(onClick = onDone) { Text("Skip") } },
    )
}
