package com.contour.eq.more

import com.contour.eq.data.CurvePoint
import com.contour.eq.data.EqProfile
import com.contour.eq.data.Library
import com.contour.eq.dsp.AutoEqParser
import com.contour.eq.dsp.CurveBuilder
import com.contour.eq.dsp.RoomFit
import com.contour.eq.ui.BlindTest
import com.contour.eq.ui.I18n
import com.contour.eq.update.Updates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FeatureTest {
    // ---- updates ----
    @Test fun tagToCode() {
        assertEquals(31, Updates.codeFromTag("v1.3.31"))
        assertEquals(7, Updates.codeFromTag("1.2.7"))
        assertNull(Updates.codeFromTag("latest"))
    }

    @Test fun parsesGithubRelease() {
        val json = """{"tag_name":"v1.3.40","name":"Contour EQ 1.3.40","body":"- Faster\n- Fixes",
            "assets":[{"name":"ContourEQ-Wear-1.3.40.apk","browser_download_url":"https://x/w.apk","size":1},
                      {"name":"ContourEQ-1.3.40.apk","browser_download_url":"https://x/p.apk","size":2}]}"""
        val r = Updates.parseRelease(json)
        assertNotNull(r)
        assertEquals(40, r!!.versionCode)
        assertTrue(r.notes.contains("Faster"))
    }

    // ---- library ----
    private val a = EqProfile("a", "Bass night")
    private val b = EqProfile("b", "AutoEQ Salnotes Zero")
    private val c = EqProfile("c", "Flat", builtIn = true)

    @Test fun orderPutsListedFirstThenOriginal() {
        val out = Library.ordered(listOf(a, b, c), listOf("c", "a"))
        assertEquals(listOf("c", "a", "b"), out.map { it.id })
    }

    @Test fun filtersAndSearch() {
        val all = listOf(a, b, c)
        assertEquals(listOf("b"), Library.filter(all, "", Library.AUTOEQ, emptySet(), emptyMap()).map { it.id })
        assertEquals(listOf("c"), Library.filter(all, "", Library.BUILT_IN, emptySet(), emptyMap()).map { it.id })
        assertEquals(listOf("a"), Library.filter(all, "", Library.FAVORITES, setOf("a"), emptyMap()).map { it.id })
        assertEquals(listOf("a"), Library.filter(all, "", Library.FOLDER_PREFIX + "Car", emptySet(), mapOf("a" to "Car")).map { it.id })
        assertEquals(listOf("b"), Library.filter(all, "zero salnotes", Library.ALL, emptySet(), emptyMap()).map { it.id })
    }

    @Test fun moveReorders() {
        assertEquals(listOf("b", "c", "a"), Library.move(listOf("a", "b", "c"), "a", "c"))
        assertEquals(listOf("c", "a", "b"), Library.move(listOf("a", "b", "c"), "c", "a"))
        assertEquals(listOf("a", "b"), Library.move(listOf("a", "b"), "x", "a"))
    }

    // ---- import/export ----
    @Test fun graphicEqRoundTrip() {
        val p = EqProfile("p", "p", graphicGains = listOf(4.0, 2.0, 0.0, 0.0, -3.0, 0.0, 0.0, 1.0, 0.0, 0.0))
        val back = AutoEqParser.parse(AutoEqParser.exportGraphicEq(p), "back")
        val want = CurveBuilder.build(p).bandGainsDb
        val got = CurveBuilder.build(back).bandGainsDb
        // Same shape after a round trip (preamp may differ).
        val off = want.zip(got).map { it.first - it.second }
        assertTrue(off.max() - off.min() < 0.6)
    }

    @Test fun csvImportsAsCurve() {
        val p = AutoEqParser.parse("frequency,raw\n20,3\n100,1\n1000,0\n5000,1\n10000,-2\n", "csv")
        assertEquals(5, p.customCurve.size)
        assertEquals(-2.0, p.customCurve.last().gainDb, 1e-9)
        assertTrue(AutoEqParser.exportCsv(p).startsWith("frequency,gain_db"))
    }

    // ---- mic calibration ----
    @Test fun calibrationParsesAndSubtracts() {
        val cal = RoomFit.parseCalibration("\"Sens Factor =-1.2dB\"\n20 -3\n1000 0.0\n20000 2\n")
        assertEquals(3, cal.size)
        val freqs = RoomFit.FREQS
        val corrected = RoomFit.applyCalibration(DoubleArray(freqs.size), cal)
        val hi = corrected[freqs.indexOfLast { it <= 20000.0 }]
        assertTrue("mic reads +2 dB high, so real level is lower", hi < 0)
    }

    // ---- blind test ----
    @Test fun blindTestPicksPreferred() {
        val t = BlindTest(a, b, Random(1))
        while (!t.done) t.pick(x = t.profileFor(true).id == a.id) // always choose A
        assertEquals("a", t.winner?.id)
    }

    // ---- translation ----
    @Test fun translationIsCompleteAndSafe() {
        I18n.apply("es")
        assertEquals("Perfiles", I18n.tr("Profiles"))
        assertEquals("Ana's IEM", I18n.tr("Ana's IEM"))
        I18n.apply("pt"); assertEquals("Perfis", I18n.tr("Profiles"))
        I18n.apply("fr"); assertEquals("Profils", I18n.tr("Profiles"))
        I18n.apply("de"); assertEquals("Profiles", I18n.tr("Profiles"))
        I18n.apply("en")
        assertEquals("Profiles", I18n.tr("Profiles"))
        val es = I18n.map("es")
        for (code in listOf("pt", "fr")) {
            val m = I18n.map(code)
            assertEquals("$code is missing strings: ${es.keys - m.keys}", es.keys, m.keys)
        }
        for (code in listOf("es", "pt", "fr")) I18n.map(code).forEach { (en, t) ->
            assertTrue("empty: $en", t.isNotBlank())
            assertEquals("placeholders differ in $code: $en", en.count { it == '%' }, t.count { it == '%' })
        }
    }
}
