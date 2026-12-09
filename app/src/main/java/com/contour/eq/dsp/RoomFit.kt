package com.contour.eq.dsp

import com.contour.eq.data.FilterType
import com.contour.eq.data.ParamBand
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Turns a measured speaker+room response into a handful of peaking filters.
 * Rules that keep it safe and musical:
 *  - only corrects 60 Hz–8 kHz (phone mics are unreliable outside that)
 *  - cuts peaks fully, but boosts dips by at most a few dB (dips are often
 *    room cancellations that boosting can't fix and only stresses the speaker)
 *  - leaves the speaker's natural bass roll-off alone
 */
object RoomFit {
    /** 1/6-octave measurement points, 40 Hz – 16 kHz. */
    val FREQS: DoubleArray = run {
        val out = ArrayList<Double>()
        var f = 40.0
        while (f <= 16000.0) { out += f; f *= 2.0.pow(1.0 / 6) }
        out.toDoubleArray()
    }

    const val LOW = 60.0
    const val HIGH = 8000.0
    const val MAX_BOOST = 4.0
    const val MAX_CUT = -12.0

    /** Goertzel magnitude of [f] in samples[from, to). */
    fun goertzel(samples: ShortArray, from: Int, to: Int, f: Double, sr: Int): Double {
        val n = to - from
        if (n <= 0) return 0.0
        val k = 2 * cos(2 * PI * f / sr)
        var s1 = 0.0; var s2 = 0.0
        for (i in from until to) {
            // Hann window to keep neighbouring tones out
            val w = 0.5 - 0.5 * cos(2 * PI * (i - from) / (n - 1))
            val s0 = samples[i] * w + k * s1 - s2
            s2 = s1; s1 = s0
        }
        val power = s1 * s1 + s2 * s2 - k * s1 * s2
        return sqrt(max(power, 0.0)) / n
    }

    /** 1/3-octave smoothing (neighbours on the 1/6-octave grid). */
    fun smooth(db: DoubleArray): DoubleArray = DoubleArray(db.size) { i ->
        val lo = max(0, i - 1); val hi = minOf(db.size - 1, i + 1)
        (lo..hi).map { db[it] }.average()
    }

    /** Desired correction (dB) at each FREQS point for a measured response (dB, any offset). */
    fun desired(measuredDb: DoubleArray): DoubleArray {
        val m = smooth(measuredDb)
        val ref = FREQS.indices.filter { FREQS[it] in 200.0..5000.0 }.map { m[it] }.average()
        val rel = DoubleArray(m.size) { m[it] - ref }
        // Where the speaker has rolled off at the bottom, don't try to dig it out
        var rollOffBelow = 0.0
        for (i in FREQS.indices) {
            if (FREQS[i] > 200) break
            if (rel[i] < -10) rollOffBelow = FREQS[i]
        }
        return DoubleArray(m.size) { i ->
            val f = FREQS[i]
            if (f < LOW || f > HIGH || f <= rollOffBelow * 1.12) return@DoubleArray 0.0
            // gentle "in-room" target: flat to 1 kHz, then -0.8 dB per octave
            val target = if (f <= 1000) 0.0 else -0.8 * log2(f / 1000)
            (target - rel[i]).coerceIn(MAX_CUT, MAX_BOOST)
        }
    }

    /** Greedy fit: repeatedly place a peaking filter on the biggest remaining error. */
    fun fit(desired: DoubleArray, maxBands: Int = 8, tolerance: Double = 1.0): List<ParamBand> {
        val residual = desired.copyOf()
        val bands = ArrayList<ParamBand>()
        repeat(maxBands) {
            var idx = -1; var best = tolerance
            for (i in residual.indices) if (abs(residual[i]) > best) { best = abs(residual[i]); idx = i }
            if (idx < 0) return bands
            val g = residual[idx]
            // width: walk out until the error falls to half
            var lo = idx; while (lo > 0 && residual[lo - 1] * g > 0 && abs(residual[lo - 1]) > abs(g) / 2) lo--
            var hi = idx; while (hi < residual.size - 1 && residual[hi + 1] * g > 0 && abs(residual[hi + 1]) > abs(g) / 2) hi++
            val octaves = max(1.0 / 6, log2(FREQS[hi] / FREQS[lo]) + 1.0 / 6)
            val q = (sqrt(2.0.pow(octaves)) / (2.0.pow(octaves) - 1)).coerceIn(0.7, 8.0)
            val band = ParamBand(FilterType.PEAK, Math.round(FREQS[idx]).toDouble(), Math.round(g * 10) / 10.0, Math.round(q * 100) / 100.0)
            bands += band
            val bq = Biquad.from(band)
            for (i in residual.indices) residual[i] -= bq.responseDb(FREQS[i])
        }
        return bands
    }

    /** Average absolute error 60 Hz–8 kHz, before/after a set of filters (for the result screen). */
    fun error(desired: DoubleArray, bands: List<ParamBand>): Pair<Double, Double> {
        val qs = bands.map { Biquad.from(it) }
        val idx = FREQS.indices.filter { FREQS[it] in LOW..HIGH }
        val before = idx.map { abs(desired[it]) }.average()
        val after = idx.map { i -> abs(desired[i] - qs.sumOf { it.responseDb(FREQS[i]) }) }.average()
        return before to after
    }
}
