package com.contour.eq.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.contour.eq.data.CurvePoint
import com.contour.eq.data.Repository
import java.util.Locale
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** Plays a pulsed sine tone in one ear at a chosen level. */
private class TonePlayer {
    @Volatile var freq = 1000.0
    @Volatile var levelDb = -50.0
    @Volatile var rightEar = false
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "ContourTone").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun loop() {
        val sr = 48000
        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf * 2)
            .build()
        track.play()
        val frames = 960 // 20 ms
        val buf = ShortArray(frames * 2)
        var phase = 0.0
        var amp = 0.0
        var t = 0L
        try {
            while (running) {
                val target = 10.0.pow(levelDb / 20.0)
                val step = 2 * PI * freq / sr
                for (i in 0 until frames) {
                    // 450 ms on / 250 ms off pulses are easier to notice near threshold
                    val on = (t % 33600L) < 21600L
                    amp += ((if (on) target else 0.0) - amp) * 0.002
                    val s = (sin(phase) * amp * 32767).toInt().toShort()
                    phase += step; if (phase > 2 * PI) phase -= 2 * PI
                    buf[2 * i] = if (rightEar) ZERO else s
                    buf[2 * i + 1] = if (rightEar) s else ZERO
                    t++
                }
                track.write(buf, 0, buf.size)
            }
        } finally {
            track.stop(); track.release()
        }
    }
}

private const val ZERO: Short = 0

private val TEST_FREQS = listOf(250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0)

/** Typical normal-hearing threshold relative to 1 kHz (ISO 226 shape), so we only correct *your* difference. */
private val NORMAL_OFFSET = mapOf(250.0 to 11.0, 500.0 to 4.0, 1000.0 to 0.0, 2000.0 to -2.0, 4000.0 to -5.0, 8000.0 to 11.0)

/**
 * Six tones per ear. For each, you lower the level until it's barely audible.
 * The differences between your ears and frequencies become a gentle per-ear EQ.
 */
@Composable
fun HearingTestDialog(repo: Repository, onDone: () -> Unit) {
    val player = remember { TonePlayer() }
    // step: -1 intro, 0..11 tones, 12 result
    var step by remember { mutableIntStateOf(-1) }
    var level by remember { mutableDoubleStateOf(-45.0) }
    val thresholds = remember { DoubleArray(12) }

    DisposableEffect(Unit) {
        repo.setBypass(true) // hear the raw tones, not the EQ
        onDispose { player.stop(); repo.setBypass(false) }
    }
    LaunchedEffect(step) {
        if (step in 0..11) {
            player.rightEar = step >= 6
            player.freq = TEST_FREQS[step % 6]
            player.levelDb = level
            player.start()
        } else {
            player.stop()
        }
    }

    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .background(Surface1, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Text("Hearing test", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            when {
                step < 0 -> {
                    Text("Put on the headphones you want to tune and find a quiet room.")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Set your phone volume to where you normally listen. For each beeping tone, slide the level down until you can only just hear it.",
                        color = TextDim,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Takes about 2 minutes. This tunes your sound; it's not a medical hearing test.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row {
                        TextButton(onClick = onDone) { Text("Cancel") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = { level = -45.0; step = 0 }) { Text("Start") }
                    }
                }
                step in 0..11 -> {
                    val ear = if (step < 6) "Left ear" else "Right ear"
                    val f = TEST_FREQS[step % 6]
                    Text("$ear · ${fmtHz(f)}", color = Accent, fontWeight = FontWeight.SemiBold)
                    Text("Tone ${step + 1} of 12", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(16.dp))
                    Text("Slide down until the beeps are barely audible.")
                    Slider(
                        value = level.toFloat(),
                        onValueChange = { level = it.toDouble(); player.levelDb = level },
                        valueRange = -90f..-10f,
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text("Quieter", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.weight(1f))
                        Text("Louder", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { if (step > 0) step -= 1 else step = -1 }) { Text("Back") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = {
                            thresholds[step] = level
                            level = -45.0
                            player.levelDb = level
                            step += 1
                        }) { Text(if (step == 11) "Finish" else "Next") }
                    }
                }
                else -> {
                    val (left, right) = remember { compensation(thresholds) }
                    Text("Your correction", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    TEST_FREQS.forEachIndexed { i, f ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(fmtHz(f), Modifier.width(80.dp), color = TextDim)
                            Text("L " + fmtDb(left[i].gainDb), Modifier.weight(1f))
                            Text("R " + fmtDb(right[i].gainDb), Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Applied gently on top of the profile playing now. You can turn it off in Effects.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row {
                        TextButton(onClick = onDone) { Text("Discard") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = {
                            repo.editActive { it.copy(hearingLeft = left, hearingRight = right, hearingEnabled = true) }
                            onDone()
                        }) { Text("Save") }
                    }
                }
            }
        }
    }
}

/**
 * Thresholds (dBFS, higher = you needed it louder) -> per-ear boost/cut curves.
 * Removes the normal-hearing shape and your overall average, then applies half
 * the difference, capped, so it corrects without over-boosting.
 */
private fun compensation(thr: DoubleArray): Pair<List<CurvePoint>, List<CurvePoint>> {
    val rel = DoubleArray(12) { thr[it] - (NORMAL_OFFSET[TEST_FREQS[it % 6]] ?: 0.0) }
    val mean = rel.average()
    fun ear(offset: Int) = TEST_FREQS.mapIndexed { i, f ->
        val g = ((rel[offset + i] - mean) * 0.5).coerceIn(-6.0, 8.0)
        CurvePoint(f, String.format(Locale.US, "%.1f", g).toDouble())
    }
    return ear(0) to ear(6)
}
