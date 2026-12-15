package com.contour.eq.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.contour.eq.audio.RoomMeasure
import com.contour.eq.data.Correction
import com.contour.eq.data.OutputDevice
import com.contour.eq.data.ParamBand
import com.contour.eq.data.Repository
import com.contour.eq.dsp.Biquad
import com.contour.eq.dsp.RoomFit
import kotlinx.coroutines.launch
import kotlin.math.ln
import kotlin.math.roundToInt

private sealed interface RoomStep {
    data object Intro : RoomStep
    data class Measuring(val progress: Float) : RoomStep
    data class Done(val desired: DoubleArray, val bands: List<ParamBand>, val warning: String?) : RoomStep
    data class Failed(val message: String) : RoomStep
}

/** Guided speaker + room measurement that ends in a correction for this output. */
@Composable
fun RoomCorrectionDialog(repo: Repository, device: OutputDevice, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<RoomStep>(RoomStep.Intro) }

    fun start() {
        step = RoomStep.Measuring(0f)
        scope.launch {
            repo.setBypass(true)
            try {
                val r = RoomMeasure(context).run { p -> step = RoomStep.Measuring(p) }
                val st = repo.state.value
                val cal = when {
                    st.micCalibration.isNotEmpty() -> st.micCalibration
                    st.genericPhoneMic -> RoomFit.GENERIC_PHONE_MIC
                    else -> emptyList()
                }
                val desired = RoomFit.desired(RoomFit.applyCalibration(r.levelsDb, cal))
                step = RoomStep.Done(desired, RoomFit.fit(desired), r.quality)
            } catch (e: Exception) {
                step = RoomStep.Failed("The measurement couldn't run: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                repo.setBypass(false)
            }
        }
    }

    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start() else step = RoomStep.Failed("Room correction needs the microphone to hear your speaker.")
    }

    AlertDialog(
        onDismissRequest = { if (step !is RoomStep.Measuring) onDone() },
        title = { Text("Room correction") },
        text = {
            Column {
                when (val s = step) {
                    RoomStep.Intro -> {
                        Text("Tunes ${device.name} to your room using the phone's mic.")
                        Spacer(Modifier.height(10.dp))
                        listOf(
                            "Sit where you usually listen and hold the phone at ear height, mic toward the speaker.",
                            "Set the volume to your normal listening level.",
                            "Keep the room quiet for about 20 seconds while tones play. Other audio (YouTube, music) pauses and resumes after.",
                        ).forEachIndexed { i, t -> Text("${i + 1}. $t", color = TextDim, modifier = Modifier.padding(vertical = 3.dp)) }
                        Spacer(Modifier.height(10.dp))
                        MicCalibrationRow(repo)
                    }
                    is RoomStep.Measuring -> {
                        Text("Listening… keep still and quiet.")
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth(), color = Accent)
                    }
                    is RoomStep.Done -> {
                        val (before, after) = remember(s) { RoomFit.error(s.desired, s.bands) }
                        if (s.warning != null) Text(s.warning, color = Warn, style = MaterialTheme.typography.bodySmall)
                        RoomGraph(s.desired, s.bands)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Average error ${"%.1f".format(before)} dB → ${"%.1f".format(after)} dB with ${s.bands.size} filters.",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Dashed: what your room needs · glowing: the correction. Peaks are cut fully; dips get only a small lift, since rooms can't be fixed by boosting.",
                            color = TextDim, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    is RoomStep.Failed -> Text(s.message, color = Warn)
                }
            }
        },
        confirmButton = {
            when (val s = step) {
                RoomStep.Intro, is RoomStep.Failed -> TextButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
                    else mic.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(if (s is RoomStep.Failed) "Try again" else "Start") }
                is RoomStep.Done -> TextButton(onClick = {
                    repo.setCorrection(
                        device.key,
                        Correction(name = "Room: ${device.name}", source = "your room measurement", bands = s.bands, auto = false),
                    )
                    onDone()
                }) { Text("Use correction") }
                is RoomStep.Measuring -> {}
            }
        },
        dismissButton = {
            if (step !is RoomStep.Measuring) TextButton(onClick = onDone) { Text(if (step is RoomStep.Done) "Discard" else "Cancel") }
        },
    )
}

/** Which mic correction measurements use: a calibration file, the typical phone curve, or none. */
@Composable
private fun MicCalibrationRow(repo: Repository) {
    val context = LocalContext.current
    val state = repo.state.collectAsStateWithLifecycle().value
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = try { context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }.orEmpty() } catch (_: Exception) { "" }
        val cal = RoomFit.parseCalibration(text)
        if (cal.size < 5) { error = "That file has no frequency/dB pairs." ; return@rememberLauncherForActivityResult }
        error = null
        val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Calibration file"
        repo.setLook { it.copy(micCalibration = cal, micCalibrationName = name) }
    }
    Text("Mic calibration", fontWeight = FontWeight.SemiBold)
    Text(
        when {
            state.micCalibration.isNotEmpty() -> "Using ${state.micCalibrationName ?: "your calibration file"} (${state.micCalibration.size} points)."
            state.genericPhoneMic -> "Using a typical phone-mic correction. For exact results, use a measurement mic (e.g. miniDSP UMIK) over USB and load its file."
            else -> "No mic correction."
        },
        color = TextDim, style = MaterialTheme.typography.bodySmall,
    )
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DepthChip("Load file", false, onClick = { picker.launch(arrayOf("text/*", "*/*")) })
        if (state.micCalibration.isNotEmpty()) {
            DepthChip("Remove file", false, onClick = { repo.setLook { it.copy(micCalibration = emptyList(), micCalibrationName = null) } })
        } else {
            DepthChip(if (state.genericPhoneMic) "Typical phone ✓" else "Typical phone", state.genericPhoneMic, onClick = {
                repo.setLook { it.copy(genericPhoneMic = !it.genericPhoneMic) }
            })
        }
    }
    error?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun RoomGraph(desired: DoubleArray, bands: List<ParamBand>) {
    val freqs = RoomFit.FREQS
    val qs = remember(bands) { bands.map { Biquad.from(it) } }
    Canvas(Modifier.fillMaxWidth().height(150.dp).padding(top = 8.dp)) {
        drawScreen()
        val span = ln(freqs.last() / freqs.first())
        fun x(f: Double) = (ln(f / freqs.first()) / span * size.width).toFloat()
        fun y(db: Double) = (size.height / 2 - db.coerceIn(-14.0, 14.0) / 14.0 * (size.height / 2)).toFloat()
        drawLine(Color.White.copy(alpha = 0.2f), Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.5f)
        val need = Path(); val corr = Path()
        freqs.forEachIndexed { i, f ->
            val c = qs.sumOf { it.responseDb(f) }
            if (i == 0) { need.moveTo(x(f), y(desired[i])); corr.moveTo(x(f), y(c)) }
            else { need.lineTo(x(f), y(desired[i])); corr.lineTo(x(f), y(c)) }
        }
        drawPath(need, Color.White.copy(alpha = 0.5f), style = Stroke(2.5f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
        drawGlow(corr, ScreenAccent, 4f)
    }
}

@Suppress("unused")
private fun Double.r1() = (this * 10).roundToInt() / 10.0
