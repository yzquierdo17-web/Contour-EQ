package com.contour.eq.dsp

import com.contour.eq.data.FilterType
import com.contour.eq.data.ParamBand
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * RBJ "Audio EQ Cookbook" biquads. We never run these filters on audio ourselves —
 * Android's DynamicsProcessing does the processing — we only evaluate their
 * magnitude response to turn parametric filters into a dense band curve.
 */
class Biquad private constructor(
    val b0: Double, val b1: Double, val b2: Double,
    val a1: Double, val a2: Double,
) {
    /** Magnitude response in dB at [freq] Hz. */
    fun responseDb(freq: Double, sampleRate: Double = SAMPLE_RATE): Double {
        val w = 2.0 * PI * freq / sampleRate
        val cw = cos(w); val c2w = cos(2 * w)
        val sw = sin(w); val s2w = sin(2 * w)
        // H(e^jw) = (b0 + b1 e^-jw + b2 e^-2jw) / (1 + a1 e^-jw + a2 e^-2jw)
        val nr = b0 + b1 * cw + b2 * c2w
        val ni = -(b1 * sw + b2 * s2w)
        val dr = 1.0 + a1 * cw + a2 * c2w
        val di = -(a1 * sw + a2 * s2w)
        val mag2 = (nr * nr + ni * ni) / max(dr * dr + di * di, 1e-30)
        return 10.0 * log10(max(mag2, 1e-30))
    }

    companion object {
        const val SAMPLE_RATE = 48000.0

        /** A filter that does nothing (for padding). */
        val IDENTITY = Biquad(1.0, 0.0, 0.0, 0.0, 0.0)

        fun from(band: ParamBand, sampleRate: Double = SAMPLE_RATE): Biquad {
            val f = band.freq.coerceIn(10.0, sampleRate * 0.49)
            val q = band.q.coerceIn(0.05, 30.0)
            val a = 10.0.pow(band.gainDb / 40.0)
            val w0 = 2.0 * PI * f / sampleRate
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val (b0, b1, b2, a0, a1, a2) = when (band.type) {
                FilterType.PEAK -> Six(
                    1 + alpha * a, -2 * cw, 1 - alpha * a,
                    1 + alpha / a, -2 * cw, 1 - alpha / a,
                )
                FilterType.LOW_SHELF -> {
                    val s = 2 * sqrt(a) * alpha
                    Six(
                        a * ((a + 1) - (a - 1) * cw + s),
                        2 * a * ((a - 1) - (a + 1) * cw),
                        a * ((a + 1) - (a - 1) * cw - s),
                        (a + 1) + (a - 1) * cw + s,
                        -2 * ((a - 1) + (a + 1) * cw),
                        (a + 1) + (a - 1) * cw - s,
                    )
                }
                FilterType.HIGH_SHELF -> {
                    val s = 2 * sqrt(a) * alpha
                    Six(
                        a * ((a + 1) + (a - 1) * cw + s),
                        -2 * a * ((a - 1) + (a + 1) * cw),
                        a * ((a + 1) + (a - 1) * cw - s),
                        (a + 1) - (a - 1) * cw + s,
                        2 * ((a - 1) - (a + 1) * cw),
                        (a + 1) - (a - 1) * cw - s,
                    )
                }
                FilterType.LOW_PASS -> Six(
                    (1 - cw) / 2, 1 - cw, (1 - cw) / 2,
                    1 + alpha, -2 * cw, 1 - alpha,
                )
                FilterType.HIGH_PASS -> Six(
                    (1 + cw) / 2, -(1 + cw), (1 + cw) / 2,
                    1 + alpha, -2 * cw, 1 - alpha,
                )
            }
            return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }
    }

    private data class Six(
        val c1: Double, val c2: Double, val c3: Double,
        val c4: Double, val c5: Double, val c6: Double,
    )
}
