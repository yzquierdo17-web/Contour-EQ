package com.contour.eq.dsp

import com.contour.eq.data.Correction
import com.contour.eq.data.CurvePoint
import com.contour.eq.data.EqProfile
import com.contour.eq.data.FilterType
import com.contour.eq.data.ParamBand
import com.contour.eq.data.ProSettings
import com.contour.eq.data.Targets
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tanh

/**
 * The Pro engine's own audio processing, run on captured stereo float audio.
 * Chain: preamp/balance → EQ (biquads, per ear) → harmonic bass → crossfeed →
 * stereo width → leveler → limiter.
 */
class RtBiquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var z1 = 0.0; private var z2 = 0.0

    fun set(c: Biquad) { b0 = c.b0; b1 = c.b1; b2 = c.b2; a1 = c.a1; a2 = c.a2 }

    /** Transposed direct form II: stable and cheap. */
    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() { z1 = 0.0; z2 = 0.0 }
}

/** Everything the processor needs, computed off the audio thread. */
class ProPlan(
    val left: List<Biquad>,
    val right: List<Biquad>,
    val gainL: Double,
    val gainR: Double,
    val settings: ProSettings,
    val levelerStrength: Double,
    val limiterOn: Boolean,
    val limiterCeiling: Double,
    val bypass: Boolean,
) {
    companion object {
        val PASS = ProPlan(emptyList(), emptyList(), 1.0, 1.0, ProSettings(), 0.0, false, 1.0, true)

        /**
         * Turns a profile (+ device correction) into filters. Free-form curves (AutoEQ
         * GraphicEQ, hearing test) are fitted with peaking filters, as the Pro engine runs
         * true filters rather than Android's band EQ.
         */
        fun build(profile: EqProfile, correction: Correction?, volume: Double, settings: ProSettings, sampleRate: Double): ProPlan {
            val base = ArrayList<ParamBand>()
            EqProfile.GRAPHIC_FREQS.forEachIndexed { i, f ->
                val g = profile.graphicGains.getOrElse(i) { 0.0 }
                if (g != 0.0) base += ParamBand(FilterType.PEAK, f, g, EqProfile.GRAPHIC_Q)
            }
            base += profile.paramBands.filter { it.enabled && (it.gainDb != 0.0 || !it.type.usesGain) }
            if (profile.bassBoostDb != 0.0) base += ParamBand(FilterType.LOW_SHELF, 105.0, profile.bassBoostDb, 0.7)
            if (profile.trebleDb != 0.0) base += ParamBand(FilterType.HIGH_SHELF, 8000.0, profile.trebleDb, 0.7)
            if (profile.loudness) base += CurveBuilder.loudnessBands(volume, profile.loudnessStrength)
            base += CurveBuilder.bassEnhancerBands(profile.bassEnhancer)
            var curve: List<CurvePoint> = profile.customCurve
            if (correction != null && correction.enabled) {
                base += correction.bands
                base += Targets.bands(correction.target, correction.targetBass, correction.targetTilt)
                curve = CurveBuilder.mergeCurves(correction.curve, curve)
            }
            val leftBands = base + fitCurve(CurveBuilder.mergeCurves(curve, if (profile.hearingEnabled) profile.hearingLeft else emptyList()))
            val rightBands = base + fitCurve(CurveBuilder.mergeCurves(curve, if (profile.hearingEnabled) profile.hearingRight else emptyList()))

            // headroom: same rule as the classic engine
            val peak = CurveBuilder.build(Correctionless.withCorrection(profile, correction), volume).peakDb
            val pre = profile.preampDb + if (profile.autoPreamp) -max(0.0, peak) else if (correction?.enabled == true) correction.preampDb else 0.0
            val b = profile.balance.coerceIn(-1.0, 1.0)
            val gl = dbToLin(pre) * (if (b > 0) 1 - b else 1.0)
            val gr = dbToLin(pre) * (if (b < 0) 1 + b else 1.0)

            return ProPlan(
                leftBands.map { Biquad.from(it, sampleRate) },
                rightBands.map { Biquad.from(it, sampleRate) },
                gl, gr, settings,
                if (profile.leveler) profile.levelerStrength else 0.0,
                profile.limiterEnabled, dbToLin(profile.limiterThresholdDb), bypass = false,
            )
        }

        private fun fitCurve(curve: List<CurvePoint>): List<ParamBand> {
            if (curve.isEmpty()) return emptyList()
            val desired = DoubleArray(RoomFit.FREQS.size) { CurveBuilder.interpolateCurve(curve, RoomFit.FREQS[it]) }
            return RoomFit.fit(desired, maxBands = 12, tolerance = 0.4)
        }
    }
}

/** Keeps [ProPlan] free of a Repository dependency (pure, testable). */
object Correctionless {
    fun withCorrection(p: EqProfile, c: Correction?): EqProfile {
        if (c == null || !c.enabled) return p
        return p.copy(
            paramBands = c.bands + Targets.bands(c.target, c.targetBass, c.targetTilt) + p.paramBands,
            customCurve = CurveBuilder.mergeCurves(c.curve, p.customCurve),
        )
    }
}

fun dbToLin(db: Double) = 10.0.pow(db / 20.0)

private val LEVEL_TARGET = dbToLin(-18.0)

/**
 * Stateful stereo processor. [process] works in place on interleaved L/R floats.
 * Swap plans with [use]; filter state carries over when the band count matches,
 * so live slider moves don't click.
 */
class ProProcessor(private val sampleRate: Double) {
    @Volatile private var pending: ProPlan? = null
    private var plan: ProPlan = ProPlan.PASS
    private var fl = arrayOf<RtBiquad>()
    private var fr = arrayOf<RtBiquad>()

    // harmonic bass
    private val bassLp1 = RtBiquad(); private val bassLp2 = RtBiquad(); private val harmHp = RtBiquad()
    // crossfeed: 1-pole low-pass of each side + short delay
    private var cfL = 0.0; private var cfR = 0.0
    private val delayLen = (sampleRate * 0.0003).toInt().coerceAtLeast(1)
    private val dl = DoubleArray(delayLen); private val dr = DoubleArray(delayLen); private var di = 0
    // dynamics
    private var levEnv = 0.0
    private var levGain = 1.0
    private var limGain = 1.0

    init {
        bassLp1.set(Biquad.from(ParamBand(FilterType.LOW_PASS, 120.0, 0.0, 0.707), sampleRate))
        bassLp2.set(Biquad.from(ParamBand(FilterType.LOW_PASS, 120.0, 0.0, 0.707), sampleRate))
        harmHp.set(Biquad.from(ParamBand(FilterType.HIGH_PASS, 90.0, 0.0, 0.707), sampleRate))
    }

    fun use(p: ProPlan) { pending = p }

    companion object {
        /** Latest output levels for the on-screen meter: linear peak before the limiter, RMS, and limiter reduction (dB). */
        @Volatile var meterPeak = 0f
        @Volatile var meterRms = 0f
        @Volatile var meterReductionDb = 0f
    }

    private fun swapIfPending() {
        val p = pending ?: return
        pending = null
        if (fl.size != p.left.size) fl = Array(p.left.size) { RtBiquad() }
        if (fr.size != p.right.size) fr = Array(p.right.size) { RtBiquad() }
        p.left.forEachIndexed { i, c -> fl[i].set(c) }
        p.right.forEachIndexed { i, c -> fr[i].set(c) }
        plan = p
    }

    fun process(buf: FloatArray, frames: Int) {
        swapIfPending()
        val p = plan
        if (p.bypass) { measure(buf, frames, 0.0); return }
        var blockPeak = 0.0
        var minGain = 1.0
        val s = p.settings
        val harm = s.harmonics.coerceIn(0.0, 1.0)
        val cf = s.crossfeed.coerceIn(0.0, 1.0)
        val cfLevel = if (cf > 0) dbToLin(-10.0 + 5.5 * cf) else 0.0 // -10 dB .. -4.5 dB
        val cfCoef = exp(-2 * PI * 700.0 / sampleRate)
        val norm = 1.0 / (1.0 + cfLevel)
        val width = s.width.coerceIn(0.0, 2.0)
        val lev = p.levelerStrength
        val levAtk = exp(-1.0 / (sampleRate * 0.02)); val levRel = exp(-1.0 / (sampleRate * 0.4))
        val limRel = exp(-1.0 / (sampleRate * 0.06))

        for (i in 0 until frames) {
            var l = buf[2 * i] * p.gainL
            var r = buf[2 * i + 1] * p.gainR
            for (f in fl) l = f.process(l)
            for (f in fr) r = f.process(r)

            if (harm > 0) {
                // isolate the low bass, saturate it to create harmonics, keep only the harmonics
                val low = bassLp2.process(bassLp1.process((l + r) * 0.5))
                val h = harmHp.process(tanh(low * 4.0) * 0.5 - low * 0.35)
                l += h * harm * 1.6; r += h * harm * 1.6
            }

            if (cfLevel > 0) {
                cfL = (1 - cfCoef) * l + cfCoef * cfL
                cfR = (1 - cfCoef) * r + cfCoef * cfR
                val oL = dl[di]; val oR = dr[di]
                dl[di] = cfL; dr[di] = cfR
                di = (di + 1) % delayLen
                val nl = (l + oR * cfLevel) * norm
                val nr = (r + oL * cfLevel) * norm
                l = nl; r = nr
            }

            if (width != 1.0) {
                val m = (l + r) * 0.5; val sd = (l - r) * 0.5 * width
                l = m + sd; r = m - sd
            }

            if (lev > 0) {
                val x = max(abs(l), abs(r))
                levEnv = if (x > levEnv) levAtk * levEnv + (1 - levAtk) * x else levRel * levEnv + (1 - levRel) * x
                // the gain moves slowly, so recompute it every 32 samples instead of every sample
                if (i and 31 == 0) {
                    val g = if (levEnv > 1e-5) (LEVEL_TARGET / levEnv).coerceIn(0.25, 4.0) else 1.0
                    levGain = g.pow(0.6 * lev)
                }
                l *= levGain; r *= levGain
            }

            // limiter: instant attack, smooth release, never above the ceiling
            val ceiling = if (p.limiterOn) p.limiterCeiling else 1.0
            val x = max(abs(l), abs(r))
            if (x > blockPeak) blockPeak = x
            var g = minOf(1.0, limGain / limRel)          // recover towards unity
            if (x * g > ceiling) g = ceiling / x           // then clamp this sample
            limGain = g
            if (g < minGain) minGain = g
            buf[2 * i] = (l * limGain).toFloat()
            buf[2 * i + 1] = (r * limGain).toFloat()
        }
        meterPeak = maxOf(meterPeak, blockPeak.toFloat())
        meterReductionDb = maxOf(meterReductionDb, (-20 * kotlin.math.log10(minGain)).toFloat())
        measure(buf, frames, -1.0)
    }

    /** RMS (and peak when [peak] < 0 is not given) of the block, for the meter. */
    private fun measure(buf: FloatArray, frames: Int, peak: Double) {
        var sum = 0.0
        var pk = 0f
        for (i in 0 until frames * 2) { val v = buf[i]; sum += v * v; val a = abs(v); if (a > pk) pk = a }
        meterRms = maxOf(meterRms, kotlin.math.sqrt(sum / (frames * 2).coerceAtLeast(1)).toFloat())
        if (peak >= 0) meterPeak = maxOf(meterPeak, pk)
    }
}
