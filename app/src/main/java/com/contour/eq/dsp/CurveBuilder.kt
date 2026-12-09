package com.contour.eq.dsp

import com.contour.eq.data.CurvePoint
import com.contour.eq.data.EqProfile
import com.contour.eq.data.FilterType
import com.contour.eq.data.ParamBand
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Turns a profile (graphic + parametric + tone + loudness + imported curve) into
 * one dense curve that DynamicsProcessing can apply as a single post-EQ stage.
 */
object CurveBuilder {
    const val BAND_COUNT = 96
    const val MIN_FREQ = 20.0
    const val MAX_FREQ = 20000.0
    const val MAX_ABS_DB = 24.0

    /** Log-spaced band centres used for the processing EQ. */
    val bandCenters: DoubleArray = logSpace(MIN_FREQ, MAX_FREQ, BAND_COUNT)

    /**
     * Upper edge of each band (DynamicsProcessing's "cutoff frequency").
     * Edge = geometric mean between neighbouring centres; the last band runs to Nyquist-ish.
     */
    val bandCutoffs: FloatArray = FloatArray(BAND_COUNT) { i ->
        if (i == BAND_COUNT - 1) 22000f
        else sqrt(bandCenters[i] * bandCenters[i + 1]).toFloat()
    }

    data class Result(
        /** Gain in dB for each processing band, left channel. */
        val bandGainsL: FloatArray,
        /** Gain in dB for each processing band, right channel. */
        val bandGainsR: FloatArray,
        /** Final input gain (manual preamp + auto headroom), in dB. */
        val preampDb: Float,
        /** Highest boost in the curve before preamp. */
        val peakDb: Double,
    ) {
        /** Average of both channels, handy for display and tests. */
        val bandGainsDb: FloatArray get() = FloatArray(bandGainsL.size) { (bandGainsL[it] + bandGainsR[it]) / 2f }
    }

    /**
     * @param volumeFraction current media volume 0..1, only used for loudness compensation.
     */
    fun build(profile: EqProfile, volumeFraction: Double = 1.0): Result {
        val filters = filtersFor(profile, volumeFraction)
        val hearing = profile.hearingEnabled
        val gl = FloatArray(BAND_COUNT)
        val gr = FloatArray(BAND_COUNT)
        var peak = Double.NEGATIVE_INFINITY
        for (i in 0 until BAND_COUNT) {
            val f = bandCenters[i]
            val base = responseAt(f, filters, profile.customCurve)
            val l = (base + if (hearing) curveOrZero(profile.hearingLeft, f) else 0.0).coerceIn(-MAX_ABS_DB, MAX_ABS_DB)
            val r = (base + if (hearing) curveOrZero(profile.hearingRight, f) else 0.0).coerceIn(-MAX_ABS_DB, MAX_ABS_DB)
            gl[i] = l.toFloat(); gr[i] = r.toFloat()
            peak = max(peak, max(l, r))
        }
        val auto = if (profile.autoPreamp) -max(0.0, peak) else 0.0
        val preamp = (profile.preampDb + auto).coerceIn(-30.0, 12.0)
        return Result(gl, gr, preamp.toFloat(), peak)
    }

    /** Response for drawing the curve on screen (includes preamp so it matches what you hear). */
    fun displayCurve(
        profile: EqProfile, points: Int = 160, volumeFraction: Double = 1.0, withPreamp: Boolean = true,
    ): List<Pair<Double, Double>> {
        val filters = filtersFor(profile, volumeFraction)
        val freqs = logSpace(MIN_FREQ, MAX_FREQ, points)
        val raw = freqs.map { f ->
            var db = responseAt(f, filters, profile.customCurve)
            if (profile.hearingEnabled) db += (curveOrZero(profile.hearingLeft, f) + curveOrZero(profile.hearingRight, f)) / 2
            f to db.coerceIn(-MAX_ABS_DB, MAX_ABS_DB)
        }
        if (!withPreamp) return raw
        val peak = build(profile, volumeFraction).peakDb
        val shift = profile.preampDb + if (profile.autoPreamp) -max(0.0, peak) else 0.0
        return raw.map { it.first to it.second + shift }
    }

    private fun curveOrZero(curve: List<CurvePoint>, f: Double) = if (curve.isEmpty()) 0.0 else interpolateCurve(curve, f)

    /** All filters the profile implies, compiled to biquads. */
    fun filtersFor(profile: EqProfile, volumeFraction: Double): List<Biquad> {
        val bands = ArrayList<ParamBand>()
        EqProfile.GRAPHIC_FREQS.forEachIndexed { i, f ->
            val g = profile.graphicGains.getOrElse(i) { 0.0 }
            if (g != 0.0) bands += ParamBand(FilterType.PEAK, f, g, EqProfile.GRAPHIC_Q)
        }
        profile.paramBands.filter { it.enabled && (it.gainDb != 0.0 || !it.type.usesGain) }.forEach { bands += it }
        if (profile.bassBoostDb != 0.0) bands += ParamBand(FilterType.LOW_SHELF, 105.0, profile.bassBoostDb, 0.7)
        if (profile.trebleDb != 0.0) bands += ParamBand(FilterType.HIGH_SHELF, 8000.0, profile.trebleDb, 0.7)
        if (profile.loudness) bands += loudnessBands(volumeFraction, profile.loudnessStrength)
        bands += bassEnhancerBands(profile.bassEnhancer)
        return bands.map { Biquad.from(it) }
    }

    /**
     * Simple equal-loudness compensation: our ears lose bass (and some treble) at low
     * volume, so restore it in proportion to how far the volume is turned down.
     */
    fun loudnessBands(volumeFraction: Double, strength: Double): List<ParamBand> {
        val attenuationDb = (1.0 - volumeFraction.coerceIn(0.0, 1.0)) * 40.0
        val s = strength.coerceIn(0.0, 1.0)
        val low = (attenuationDb * 0.25 * s).coerceAtMost(10.0)
        val high = (attenuationDb * 0.08 * s).coerceAtMost(4.0)
        if (low < 0.1) return emptyList()
        return listOf(
            ParamBand(FilterType.LOW_SHELF, 90.0, low, 0.7),
            ParamBand(FilterType.HIGH_SHELF, 11000.0, high, 0.7),
        )
    }

    /**
     * Bass enhancer tone shaping: lift the 80–150 Hz punch region that earbuds and phone
     * speakers can actually play, and trim sub-bass they can't, which frees headroom.
     * (The engine adds low-band compression on top for sustained punch.)
     */
    fun bassEnhancerBands(amount: Double): List<ParamBand> {
        val a = amount.coerceIn(0.0, 1.0)
        if (a < 0.01) return emptyList()
        return listOf(
            ParamBand(FilterType.HIGH_PASS, 22.0 + 10.0 * a, 0.0, 0.6),
            ParamBand(FilterType.PEAK, 110.0, 6.0 * a, 0.9),
            ParamBand(FilterType.PEAK, 220.0, -1.5 * a, 1.2),
        )
    }

    fun responseAt(freq: Double, filters: List<Biquad>, curve: List<CurvePoint>): Double {
        var db = 0.0
        for (f in filters) db += f.responseDb(freq)
        if (curve.isNotEmpty()) db += interpolateCurve(curve, freq)
        return db
    }

    /** Linear interpolation of a curve on a log-frequency axis. */
    fun interpolateCurve(curve: List<CurvePoint>, freq: Double): Double {
        if (curve.size == 1) return curve[0].gainDb
        if (freq <= curve.first().freq) return curve.first().gainDb
        if (freq >= curve.last().freq) return curve.last().gainDb
        var lo = 0
        var hi = curve.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (curve[mid].freq <= freq) lo = mid else hi = mid
        }
        val a = curve[lo]; val b = curve[hi]
        val t = (ln(freq) - ln(a.freq)) / (ln(b.freq) - ln(a.freq))
        return a.gainDb + t * (b.gainDb - a.gainDb)
    }

    /** Sum of two free-form curves (either may be empty). */
    fun mergeCurves(a: List<CurvePoint>, b: List<CurvePoint>): List<CurvePoint> {
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        return (a.map { it.freq } + b.map { it.freq }).distinct().sorted().map { f ->
            CurvePoint(f, interpolateCurve(a, f) + interpolateCurve(b, f))
        }
    }

    fun logSpace(from: Double, to: Double, n: Int): DoubleArray {
        val ratio = to / from
        return DoubleArray(n) { i -> from * ratio.pow(i.toDouble() / (n - 1)) }
    }
}
