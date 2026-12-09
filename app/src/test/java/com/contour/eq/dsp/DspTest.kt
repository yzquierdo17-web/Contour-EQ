package com.contour.eq.dsp

import com.contour.eq.data.EqProfile
import com.contour.eq.data.FilterType
import com.contour.eq.data.ParamBand
import com.contour.eq.data.Presets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DspTest {
    private fun r(type: FilterType, f: Double, g: Double, q: Double, at: Double) =
        Biquad.from(ParamBand(type, f, g, q)).responseDb(at)

    @Test fun peakHitsGainAtCentre() = assertEquals(6.0, r(FilterType.PEAK, 1000.0, 6.0, 1.0, 1000.0), 0.01)
    @Test fun peakIsFlatFarAway() = assertEquals(0.0, r(FilterType.PEAK, 1000.0, 6.0, 1.0, 20000.0), 0.05)
    @Test fun lowShelfFullGainBelow() = assertEquals(6.0, r(FilterType.LOW_SHELF, 105.0, 6.0, 0.7, 20.0), 0.1)
    @Test fun lowShelfHalfGainAtCorner() = assertEquals(3.0, r(FilterType.LOW_SHELF, 105.0, 6.0, 0.7, 105.0), 0.05)
    @Test fun highShelfFullGainAbove() = assertEquals(-4.0, r(FilterType.HIGH_SHELF, 8000.0, -4.0, 0.7, 20000.0), 0.1)
    @Test fun highPassMinus3AtCutoff() = assertEquals(-3.01, r(FilterType.HIGH_PASS, 80.0, 0.0, 0.707, 80.0), 0.05)

    @Test fun flatProfileIsFlat() {
        val res = CurveBuilder.build(EqProfile("x", "x"))
        assertTrue(res.bandGainsDb.all { abs(it) < 1e-6 })
        assertEquals(0f, res.preampDb, 1e-6f)
    }

    @Test fun autoPreampRemovesPeak() {
        val p = EqProfile("x", "x", graphicGains = listOf(6.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))
        val res = CurveBuilder.build(p)
        assertEquals(-res.peakDb.toFloat(), res.preampDb, 0.01f)
        assertTrue(res.peakDb > 5.0)
    }

    @Test fun bandCutoffsIncrease() {
        val c = CurveBuilder.bandCutoffs
        for (i in 1 until c.size) assertTrue(c[i] > c[i - 1])
    }

    @Test fun loudnessOnlyAtLowVolume() {
        assertTrue(CurveBuilder.loudnessBands(1.0, 1.0).isEmpty())
        assertTrue(CurveBuilder.loudnessBands(0.3, 1.0).first().gainDb > 5.0)
    }

    @Test fun parsesAutoEqParametric() {
        val text = """
            Preamp: -2.5 dB
            Filter 1: ON LSC Fc 105 Hz Gain -0.4 dB Q 0.70
            Filter 2: ON PK Fc 7148 Hz Gain 2.5 dB Q 1.39
            Filter 3: OFF PK Fc 186 Hz Gain -1.3 dB Q 1.35
        """.trimIndent()
        val p = AutoEqParser.parse(text, "Test")
        assertEquals(-2.5, p.preampDb, 1e-9)
        assertEquals(3, p.paramBands.size)
        assertEquals(FilterType.LOW_SHELF, p.paramBands[0].type)
        assertEquals(7148.0, p.paramBands[1].freq, 1e-9)
        assertEquals(false, p.paramBands[2].enabled)
        assertEquals(false, p.autoPreamp)
    }

    @Test fun parsesAutoEqGraphic() {
        val p = AutoEqParser.parse("GraphicEQ: 20 -1.0; 1000 0.0; 20000 3.0", "G")
        assertEquals(3, p.customCurve.size)
        assertEquals(1.5, CurveBuilder.interpolateCurve(p.customCurve, 4472.0), 0.05)
    }

    @Test fun exportRoundTrips() {
        val src = Presets.all.first { it.id == Presets.SALNOTES_ZERO_ID }
        val back = AutoEqParser.parse(AutoEqParser.export(src), "rt")
        assertEquals(src.paramBands.size, back.paramBands.size)
        assertEquals(src.preampDb, back.preampDb, 0.05)
    }

    @Test fun salnotesPresetPeakIsModest() {
        val src = Presets.all.first { it.id == Presets.SALNOTES_ZERO_ID }
        val res = CurveBuilder.build(src)
        assertTrue(res.peakDb in 1.5..3.5)
    }

    @Test fun hearingCorrectionIsPerEar() {
        val p = EqProfile(
            "h", "h", autoPreamp = false,
            hearingLeft = listOf(com.contour.eq.data.CurvePoint(1000.0, 4.0)),
            hearingRight = listOf(com.contour.eq.data.CurvePoint(1000.0, -2.0)),
        )
        val res = CurveBuilder.build(p)
        assertEquals(4f, res.bandGainsL[50], 0.01f)
        assertEquals(-2f, res.bandGainsR[50], 0.01f)
        val off = CurveBuilder.build(p.copy(hearingEnabled = false))
        assertEquals(0f, off.bandGainsL[50], 0.01f)
    }

    @Test fun bassEnhancerLiftsPunchRange() {
        val res = CurveBuilder.build(EqProfile("b", "b", bassEnhancer = 1.0, autoPreamp = false))
        val i110 = CurveBuilder.bandCenters.indexOfFirst { it >= 110 }
        val i20 = 0
        assertTrue(res.bandGainsL[i110] > 4f)
        assertTrue(res.bandGainsL[i20] < res.bandGainsL[i110])
        assertTrue(CurveBuilder.bassEnhancerBands(0.0).isEmpty())
    }

    @Test fun parsesAutoEqIndex() {
        val text = """
            # Index
            - [7Hz Salnotes Zero](./oratory1990/in-ear/7Hz%20Salnotes%20Zero) by oratory1990
            - [1MORE Aero (ANC Off)](./HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Aero%20(ANC%20Off)) by HypetheSonics on GRAS RA0045
        """.trimIndent()
        val e = com.contour.eq.data.AutoEqCatalog.parseIndex(text)
        assertEquals(2, e.size)
        assertEquals("7Hz Salnotes Zero", e[0].name)
        assertEquals("oratory1990/in-ear/7Hz%20Salnotes%20Zero", e[0].path)
        assertEquals(null, e[0].rig)
        assertEquals("GRAS RA0045", e[1].rig)
        assertTrue(e[1].path.endsWith("(ANC%20Off)"))
    }

    private val sample = listOf(
        com.contour.eq.data.AutoEqCatalog.Entry("Samsung Galaxy Buds2 Pro", "oratory1990/in-ear/Samsung%20Galaxy%20Buds2%20Pro", "oratory1990", null),
        com.contour.eq.data.AutoEqCatalog.Entry("Samsung Galaxy Buds2", "Rtings/in-ear/Samsung%20Galaxy%20Buds2", "Rtings", null),
        com.contour.eq.data.AutoEqCatalog.Entry("Sony WH-1000XM5", "oratory1990/over-ear/Sony%20WH-1000XM5", "oratory1990", null),
        com.contour.eq.data.AutoEqCatalog.Entry("Sony WH-1000XM4", "oratory1990/over-ear/Sony%20WH-1000XM4", "oratory1990", null),
        com.contour.eq.data.AutoEqCatalog.Entry("Apple AirPods Pro", "crinacle/711%20in-ear/Apple%20AirPods%20Pro", "crinacle", "711"),
        com.contour.eq.data.AutoEqCatalog.Entry("Apple AirPods Pro 2", "crinacle/711%20in-ear/Apple%20AirPods%20Pro%202", "crinacle", "711"),
    )

    @Test fun matchesBluetoothNames() {
        val m = com.contour.eq.data.AutoEqCatalog.Companion
        assertEquals("Samsung Galaxy Buds2 Pro", m.bestMatch(sample, "Galaxy Buds2 Pro")?.name)
        assertEquals("Sony WH-1000XM4", m.bestMatch(sample, "LE_WH-1000XM4")?.name)
        assertEquals("Apple AirPods Pro", m.bestMatch(sample, "Yamil\u2019s AirPods Pro")?.name)
        assertEquals(null, m.bestMatch(sample, "Car Stereo"))
    }

    @Test fun correctionLayersUnderProfile() {
        val p = EqProfile("p", "p", paramBands = listOf(ParamBand(FilterType.PEAK, 100.0, 3.0, 1.0)), autoPreamp = false)
        val c = com.contour.eq.data.Correction("c", bands = listOf(ParamBand(FilterType.PEAK, 5000.0, 2.0, 1.0)), preampDb = -2.0)
        val merged = com.contour.eq.data.Repository.withCorrection(p, c)
        assertEquals(2, merged.paramBands.size)
        assertEquals(-2.0, merged.preampDb, 1e-9)
        assertEquals(1, com.contour.eq.data.Repository.withCorrection(p, c.copy(enabled = false)).paramBands.size)
    }

    @Test fun shareLinkRoundTrips() {
        val src = Presets.all.first { it.id == Presets.SALNOTES_ZERO_ID }.copy(name = "Mine", bassBoostDb = 3.0)
        val link = com.contour.eq.data.Repository.encodeShare(src)
        assertTrue(link.startsWith("contoureq://profile/"))
        assertTrue("link too long for a QR code: ${link.length}", link.length < 1500)
        val back = com.contour.eq.data.Repository.decodeShare(link)
        assertEquals("Mine", back.name)
        assertEquals(src.paramBands, back.paramBands)
        assertEquals(3.0, back.bassBoostDb, 1e-9)
        assertTrue(back.id != src.id)
    }

    @Test fun neutralTargetRemovesBass() {
        val c = com.contour.eq.data.Correction("c", target = "neutral")
        val p = com.contour.eq.data.Repository.withCorrection(EqProfile("p", "p", autoPreamp = false), c)
        val res = CurveBuilder.build(p)
        assertTrue(res.bandGainsL[0] < -5f)
        assertTrue(abs(res.bandGainsL[CurveBuilder.bandCenters.indexOfFirst { it > 3000 }]) < 0.5f)
    }

    @Test fun roomFitCutsBassPeakAndLimitsBoost() {
        val f = RoomFit.FREQS
        // flat room with an 8 dB mode at ~80 Hz and a 10 dB null at ~2 kHz
        val measured = DoubleArray(f.size) { i ->
            Biquad.from(ParamBand(FilterType.PEAK, 80.0, 8.0, 4.0)).responseDb(f[i]) +
                Biquad.from(ParamBand(FilterType.PEAK, 2000.0, -10.0, 5.0)).responseDb(f[i])
        }
        val desired = RoomFit.desired(measured)
        assertTrue(desired.all { it <= RoomFit.MAX_BOOST + 1e-9 })
        val bands = RoomFit.fit(desired)
        assertTrue(bands.isNotEmpty() && bands.size <= 8)
        val bass = bands.minByOrNull { abs(it.freq - 80) }!!
        assertTrue("expected a cut near 80 Hz, got $bass", bass.gainDb < -4 && bass.freq in 60.0..110.0)
        val (before, after) = RoomFit.error(desired, bands)
        assertTrue(after < before * 0.5)
    }

    @Test fun goertzelFindsTone() {
        val sr = 48000
        val s = ShortArray(4800) { (kotlin.math.sin(2 * Math.PI * 1000 * it / sr) * 8000).toInt().toShort() }
        assertTrue(RoomFit.goertzel(s, 0, s.size, 1000.0, sr) > 10 * RoomFit.goertzel(s, 0, s.size, 3000.0, sr))
    }
}
