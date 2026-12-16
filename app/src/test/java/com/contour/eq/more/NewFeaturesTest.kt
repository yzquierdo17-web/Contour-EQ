package com.contour.eq.more

import com.contour.eq.data.AppState
import com.contour.eq.data.Correction
import com.contour.eq.data.DynamicBand
import com.contour.eq.data.EqProfile
import com.contour.eq.data.Sync
import com.contour.eq.data.Targets
import com.contour.eq.data.TimeRule
import com.contour.eq.dsp.Convolver
import com.contour.eq.dsp.DynPlan
import com.contour.eq.dsp.Fft
import com.contour.eq.dsp.IrKernel
import com.contour.eq.dsp.ProPlan
import com.contour.eq.dsp.ProProcessor
import com.contour.eq.dsp.WavReader
import com.contour.eq.data.ProSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class NewFeaturesTest {
    // ---- FFT / convolution ----
    @Test fun fftRoundTrip() {
        val f = Fft(64)
        val x = DoubleArray(64) { sin(it * 0.3) + it % 5 }
        val re = x.copyOf(); val im = DoubleArray(64)
        f.transform(re, im); f.transform(re, im, inverse = true)
        for (i in 0 until 64) assertEquals(x[i], re[i] / 64, 1e-9)
    }

    @Test fun convolverMatchesDirectConvolution() {
        val ir = DoubleArray(700) { if (it == 0) 1.0 else 0.5 * Math.exp(-it / 60.0) * sin(it * 0.2) }
        val k = IrKernel.fromSamples("t", listOf(ir), 48000.0, 48000.0)
        // the kernel is normalised, so compare shape: fit one overall scale, then every sample must match
        val c = Convolver(k, 0)
        val input = DoubleArray(3000) { sin(it * 0.05) + if (it % 97 == 0) 1.0 else 0.0 }
        val out = DoubleArray(input.size) { c.process(input[it]) }
        val lat = IrKernel.BLOCK
        // direct convolution
        val direct = DoubleArray(input.size) { n -> var s = 0.0; for (j in ir.indices) if (n - j >= 0) s += ir[j] * input[n - j]; s }
        var num = 0.0; var den = 0.0
        for (n in 1000 until 2500) { num += out[n + lat] * direct[n]; den += direct[n] * direct[n] }
        val scale = num / den
        for (n in 1000 until 2500) assertEquals(direct[n] * scale, out[n + lat], 1e-6 * (1 + abs(direct[n])))
    }

    @Test fun irIsNormalisedSoItNeverBoosts() {
        val ir = DoubleArray(512) { if (it < 4) 3.0 else 0.0 }
        val k = IrKernel.fromSamples("loud", listOf(ir), 44100.0, 48000.0)
        var peak = 0.0
        for (p in 0 until k.partitions) for (i in 0 until 2 * IrKernel.BLOCK) peak = maxOf(peak, sqrt(k.re[0][p][i] * k.re[0][p][i] + k.im[0][p][i] * k.im[0][p][i]))
        assertTrue("peak gain $peak", peak <= 1.0001)
    }

    @Test fun readsWav16AndFloat() {
        fun wav(format: Int, bits: Int, samples: List<Double>): ByteArray {
            val bytesPer = bits / 8
            val data = ByteBuffer.allocate(samples.size * bytesPer).order(ByteOrder.LITTLE_ENDIAN)
            samples.forEach { if (format == 3) data.putFloat(it.toFloat()) else data.putShort((it * 32767).toInt().toShort()) }
            val b = ByteBuffer.allocate(44 + data.capacity()).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()).putInt(16).putShort(format.toShort()).putShort(1).putInt(48000).putInt(48000 * bytesPer)
                .putShort(bytesPer.toShort()).putShort(bits.toShort())
            b.put("data".toByteArray()).putInt(data.capacity()).put(data.array())
            return b.array()
        }
        val pcm = WavReader.read(wav(1, 16, listOf(0.5, -0.25, 0.0)))
        assertEquals(48000, pcm.sampleRate)
        assertEquals(0.5, pcm.channels[0][0], 1e-3)
        val fl = WavReader.read(wav(3, 32, listOf(0.125, -1.0)))
        assertEquals(-1.0, fl.channels[0][1], 1e-6)
    }

    // ---- dynamic EQ ----
    @Test fun dynamicBandCutsOnlyWhenLoud() {
        val sr = 48000.0
        fun runAt(amp: Double): Double {
            val p = ProProcessor(sr)
            val prof = EqProfile("d", "d", limiterEnabled = false, autoPreamp = false, dynamicBands = listOf(DynamicBand(7000.0, 2.0, -30.0, 9.0)))
            p.use(ProPlan.build(prof, null, 1.0, ProSettings(), sr))
            val buf = FloatArray(512)
            var outPow = 0.0; var inPow = 0.0
            for (blk in 0 until 200) {
                for (i in 0 until 256) { val v = amp * sin(2 * PI * 7000 * (blk * 256 + i) / sr); buf[2 * i] = v.toFloat(); buf[2 * i + 1] = v.toFloat() }
                if (blk > 150) for (i in 0 until 256) inPow += buf[2 * i] * buf[2 * i].toDouble()
                p.process(buf, 256)
                if (blk > 150) for (i in 0 until 256) outPow += buf[2 * i] * buf[2 * i].toDouble()
            }
            return 10 * kotlin.math.log10(outPow / inPow)
        }
        assertTrue("quiet passes", runAt(0.005) > -0.5)
        assertTrue("loud is cut", runAt(0.5) < -3.0)
    }

    @Test fun dynPlanTableCoversMaxCut() {
        val d = DynPlan.of(DynamicBand(3000.0, 1.5, -20.0, 6.0), 48000.0)
        assertEquals(24, d.steps)
        assertEquals((24 + 1) * 5, d.cuts.size)
    }

    // ---- custom target ----
    @Test fun customTargetMakesBands() {
        val c = Correction("x", target = Targets.CUSTOM, customTarget = listOf(3.0, 0.0, 0.0, -2.0, 0.0, 0.0, 1.0))
        assertEquals(3, c.targetBands().size)
        assertTrue(Correction("x", target = Targets.CUSTOM).targetBands().isEmpty())
    }

    // ---- time rules ----
    @Test fun timeRuleAcrossMidnight() {
        val night = TimeRule("n", "p", startMin = 23 * 60, endMin = 7 * 60, days = setOf(6)) // Friday nights
        assertTrue(night.matches(6, 23 * 60 + 30))   // Friday 23:30
        assertTrue(night.matches(7, 3 * 60))         // Saturday 03:00 (started Friday)
        assertFalse(night.matches(7, 23 * 60 + 30))  // Saturday 23:30
        assertFalse(night.matches(6, 12 * 60))
        val day = TimeRule("d", "p", startMin = 9 * 60, endMin = 17 * 60)
        assertTrue(day.matches(2, 9 * 60)); assertFalse(day.matches(2, 17 * 60))
        assertFalse(day.copy(enabled = false).matches(2, 10 * 60))
    }

    // ---- sync ----
    @Test fun syncKeepsNewestAndRespectsDeletes() {
        val mine = AppState(profiles = listOf(EqProfile("a", "Mine A", updatedAt = 10), EqProfile("b", "B", updatedAt = 5)), favorites = setOf("a"))
        val theirs = AppState(
            profiles = listOf(EqProfile("a", "Their A", updatedAt = 20), EqProfile("c", "C", updatedAt = 1)),
            deletedProfiles = setOf("b"), favorites = setOf("c"),
        )
        val (merged, changed) = Sync.merge(mine, theirs)
        assertEquals(setOf("a", "c"), merged.profiles.map { it.id }.toSet())
        assertEquals("Their A", merged.profiles.first { it.id == "a" }.name)
        assertEquals(setOf("a", "c"), merged.favorites)
        assertTrue(changed >= 3)
        // and it's stable: merging again changes nothing
        assertEquals(0, Sync.merge(merged, theirs).second)
    }
}
