package com.contour.eq.ui

import android.media.audiofx.Visualizer
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private const val BINS = 56

/**
 * Live spectrum of what's playing, from Android's Visualizer on the output mix.
 * Returns null when [active] is false or the phone doesn't allow it.
 * Needs RECORD_AUDIO granted (Android's rule for reading output levels; nothing is recorded).
 */
@Composable
fun rememberSpectrum(active: Boolean): MutableState<FloatArray?> {
    val state = remember { mutableStateOf<FloatArray?>(null) }
    DisposableEffect(active) {
        if (!active) {
            state.value = null
            return@DisposableEffect onDispose { }
        }
        var vis: Visualizer? = null
        var stopped = false // callbacks arrive on the main thread, same as dispose
        val smooth = FloatArray(BINS)
        try {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            v.setCaptureSize(min(1024, range[1]))
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(visualizer: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}
                override fun onFftDataCapture(visualizer: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                    // ignore late frames after stopping; take the rate from the callback, never the
                    // (possibly closed) visualizer
                    if (fft == null || stopped) return
                    val bins = try { spectrumBins(fft, com.contour.eq.service.rateOrDefault(samplingRate), BINS) } catch (_: Throwable) { return }
                    for (i in 0 until BINS) {
                        // fast attack, slow release, like a real analyzer
                        smooth[i] = if (bins[i] > smooth[i]) bins[i] else smooth[i] * 0.82f + bins[i] * 0.18f
                    }
                    state.value = smooth.copyOf()
                }
            }, min(Visualizer.getMaxCaptureRate(), 20000), false, true)
            v.setEnabled(true)
            vis = v
        } catch (e: Throwable) {
            Log.w("ContourSpectrum", "Visualizer unavailable", e)
            state.value = null
        }
        onDispose {
            stopped = true
            try { vis?.setDataCaptureListener(null, 0, false, false) } catch (_: Throwable) {}
            try { vis?.setEnabled(false); vis?.release() } catch (_: Throwable) {}
            state.value = null
        }
    }
    return state
}

/** Turns Android's packed FFT bytes into [count] log-spaced levels in 0..1. */
fun spectrumBins(fft: ByteArray, sampleRate: Double, count: Int): FloatArray {
    val BINS = count
    val n = fft.size // captureSize; bins k = 1 .. n/2-1 at k * sr / n
    val out = FloatArray(BINS)
    val fMin = 25.0; val fMax = min(20000.0, sampleRate / 2)
    val ratio = fMax / fMin
    for (b in 0 until BINS) {
        val lo = fMin * ratio.pow(b.toDouble() / BINS)
        val hi = fMin * ratio.pow((b + 1).toDouble() / BINS)
        val kLo = max(1, (lo * n / sampleRate).toInt())
        val kHi = min(n / 2 - 1, max(kLo, (hi * n / sampleRate).toInt()))
        var peak = 0.0
        for (k in kLo..kHi) {
            val re = fft[2 * k].toDouble(); val im = fft[2 * k + 1].toDouble()
            peak = max(peak, hypot(re, im))
        }
        // ~ -60..0 dB onto 0..1, with a gentle tilt so highs aren't invisible
        val db = 20 * log10(peak / 128.0 + 1e-6) + 3.0 * ln(lo / fMin) / ln(2.0) * 0.5
        out[b] = ((db + 60) / 60).toFloat().coerceIn(0f, 1f)
    }
    return out
}
