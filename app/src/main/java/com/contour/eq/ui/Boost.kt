package com.contour.eq.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SpatialAudio
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.contour.eq.data.AppState
import com.contour.eq.data.Repository
import java.util.Locale
import kotlin.math.roundToInt

// ---------------------------------------------------------------- volume boost

/** Volume Boost slider (0..12 dB). The first time it goes up, a hearing-safety note is shown. */
@Composable
fun BoostControl(repo: Repository, state: AppState) {
    var pending by remember { mutableStateOf<Double?>(null) }
    val b = state.boostDb
    LabeledSlider(
        "Volume boost", b, if (b <= 0.0) tr("Off") else String.format(Locale.US, "+%.1f dB", b), 0.0..12.0,
        onChange = { v ->
            val r = (v * 2).roundToInt() / 2.0
            if (r > 0 && !state.boostWarned) pending = r else repo.setLook { it.copy(boostDb = r) }
        },
        info = "Makes everything louder than the phone's maximum. The limiter turns on automatically to keep peaks clean, so very loud passages get squeezed rather than distorted. Raise it only as much as you need.",
    )
    if (b >= 9.0) Text("High boost: loud passages are compressed by the limiter.", color = Warn, style = MaterialTheme.typography.bodySmall)
    pending?.let { want ->
        AlertDialog(
            onDismissRequest = { pending = null },
            icon = { Icon(Icons.Filled.VolumeUp, null, tint = Accent) },
            title = { Text("Protect your hearing") },
            text = { Text("Listening at high volume for long periods can damage your hearing. Volume Boost goes beyond your phone's maximum, so raise it only as much as you need, and keep it lower on headphones.") },
            confirmButton = { TextButton(onClick = { repo.setLook { it.copy(boostDb = want, boostWarned = true) }; pending = null }) { Text("I understand") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun BoostDialog(repo: Repository, state: AppState, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        icon = { Icon(Icons.Filled.VolumeUp, null, tint = Accent) },
        title = { Text("Volume boost") },
        text = {
            Column {
                Text("Louder than your phone's maximum, for quiet videos, weak speakers and low-volume headphones.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                BoostControl(repo, state)
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
    )
}

// ---------------------------------------------------------------- spatial audio

data class SpatialStatus(val supported: Boolean, val available: Boolean, val enabled: Boolean, val headTracking: Boolean)

fun spatialStatus(context: Context): SpatialStatus {
    if (Build.VERSION.SDK_INT < 32) return SpatialStatus(false, false, false, false)
    val sp = context.getSystemService(AudioManager::class.java).spatializer
    val headTracking = Build.VERSION.SDK_INT >= 33 && runCatching { sp.isHeadTrackerAvailable }.getOrDefault(false)
    return SpatialStatus(sp.immersiveAudioLevel != android.media.Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE, sp.isAvailable, sp.isEnabled, headTracking)
}

/** Android's own spatial audio (and head tracking): status, and where to turn it on. */
@Composable
fun SpatialAudioCard() {
    val context = LocalContext.current
    var st by remember { mutableStateOf(spatialStatus(context)) }
    LifecycleResumeEffectCompat { st = spatialStatus(context) }
    SectionCard {
        IconTitle(
            Icons.Filled.SpatialAudio, "Spatial audio",
            info = "Android's spatial audio places sound around you, and with supported headphones (such as Pixel Buds Pro or some Galaxy Buds) follows your head as you turn. It's switched on per headphone in Android's Bluetooth settings. Contour Player allows it on its music; streaming apps decide for themselves.",
        )
        val lines = when {
            !st.supported -> listOf("This phone doesn't support Android spatial audio.")
            else -> listOf(
                if (st.enabled) tr("Spatial audio is on") else tr("Spatial audio is off"),
                if (!st.available) tr("Not available for the current output. Connect headphones that support it.")
                else if (st.headTracking) tr("Head tracking is available with these headphones") else tr("No head tracking on this output"),
            )
        }
        lines.forEach { Text(it, color = TextDim, style = MaterialTheme.typography.bodySmall) }
        if (st.supported) {
            Spacer(Modifier.height(8.dp))
            DepthChip("Open Bluetooth settings", false, onClick = {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }
    }
}
