package com.contour.eq.dsp

import com.contour.eq.data.EqProfile
import com.contour.eq.data.FilterType
import com.contour.eq.data.ParamBand
import com.contour.eq.data.Presets
import com.contour.eq.data.ProSettings
import com.contour.eq.pro.AudioSessions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

class ProDspTest {
    private val sr = 48000.0

    private fun sine(f: Double, amp: Double, frames: Int, stereoDiff: Boolean = false) = FloatArray(frames * 2) { i ->
        val n = i / 2
        val v = amp * sin(2 * PI * f * n / sr)
        (if (stereoDiff && i % 2 == 1) -v else v).toFloat()
    }

    private fun peak(buf: FloatArray, ch: Int, skipFrames: Int): Double {
        var m = 0.0
        var i = skipFrames * 2 + ch
        while (i < buf.size) { m = max(m, abs(buf[i].toDouble())); i += 2 }
        return m
    }

    private fun plan(bands: List<ParamBand> = emptyList(), settings: ProSettings = ProSettings(), limiter: Boolean = false, ceiling: Double = 1.0) =
        ProPlan(bands.map { Biquad.from(it, sr) }, bands.map { Biquad.from(it, sr) }, 1.0, 1.0, settings, 0.0, limiter, ceiling, bypass = false)

    @Test fun realtimeBiquadMatchesDesign() {
        val p = ProProcessor(sr)
        p.use(plan(listOf(ParamBand(FilterType.PEAK, 1000.0, 6.0, 1.0))))
        val buf = sine(1000.0, 0.2, 9600)
        p.process(buf, 9600)
        assertEquals(0.2 * dbToLin(6.0), peak(buf, 0, 4800), 0.01)
    }

    @Test fun limiterNeverExceedsCeiling() {
        val p = ProProcessor(sr)
        p.use(plan(limiter = true, ceiling = dbToLin(-1.0)))
        val buf = sine(200.0, 2.0, 4800)
        p.process(buf, 4800)
        assertTrue(peak(buf, 0, 10) <= dbToLin(-1.0) + 1e-6)
    }

    @Test fun zeroWidthIsMono() {
        val p = ProProcessor(sr)
        p.use(plan(settings = ProSettings(width = 0.0)))
        val buf = sine(500.0, 0.3, 2000, stereoDiff = true)
        p.process(buf, 2000)
        for (i in 0 until 2000) assertEquals(buf[2 * i], buf[2 * i + 1], 1e-6f)
    }

    @Test fun crossfeedKeepsMonoBassLevel() {
        val p = ProProcessor(sr)
        p.use(plan(settings = ProSettings(crossfeed = 1.0)))
        val buf = sine(100.0, 0.3, 9600)
        p.process(buf, 9600)
        assertEquals(0.3, peak(buf, 0, 4800), 0.03)
    }

    @Test fun crossfeedNarrowsWideStereo() {
        val p = ProProcessor(sr)
        p.use(plan(settings = ProSettings(crossfeed = 1.0)))
        val buf = sine(300.0, 0.3, 9600, stereoDiff = true)
        p.process(buf, 9600)
        assertTrue(peak(buf, 0, 4800) < 0.3 * 0.85)
    }

    @Test fun harmonicsAddUpperBassToDeepBass() {
        val dry = sine(50.0, 0.4, 9600)
        val p = ProProcessor(sr)
        p.use(plan(settings = ProSettings(harmonics = 1.0)))
        val wet = dry.copyOf()
        p.process(wet, 9600)
        // energy at 150 Hz (3rd harmonic) appears
        fun goertzelAt(buf: FloatArray, f: Double): Double {
            val s = ShortArray(4800) { (buf[(4800 + it) * 2] * 32767).toInt().coerceIn(-32768, 32767).toShort() }
            return RoomFit.goertzel(s, 0, s.size, f, sr.toInt())
        }
        assertTrue(goertzelAt(wet, 150.0) > 5 * goertzelAt(dry, 150.0) + 1.0)
    }

    @Test fun planFromPresetIsFinite() {
        val salnotes = Presets.all.first { it.id == Presets.SALNOTES_ZERO_ID }
        val plan = ProPlan.build(salnotes, null, 1.0, ProSettings(), sr)
        assertEquals(salnotes.paramBands.size, plan.left.size)
        assertTrue(plan.left.all { !it.b0.isNaN() && !it.a1.isNaN() })
        assertTrue(plan.gainL < 1.0) // preamp applied
    }

    @Test fun parsesAudioDump() {
        val dump = """
            playback activity as reported through PlayerBase:
              ID:31 -- type:android.media.AudioTrack -- u/pid:10155/9876 -- state:started -- attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0x800 tags= bundle=null -- session:1753 -- deviceId:3
              ID:47 -- type:android.media.SoundPool -- u/pid:1000/1529 -- state:idle -- attr:AudioAttributes: usage=USAGE_ASSISTANCE_SONIFICATION content=CONTENT_TYPE_SONIFICATION flags=0x800 tags= bundle=null -- session:9 -- deviceId:0
              ID:52 -- type:aaudio -- u/pid:10201/4321 -- state:paused -- attr:AudioAttributes: usage=USAGE_GAME content=CONTENT_TYPE_UNKNOWN flags=0x0 tags= bundle=null -- sessionId:2041
        """.trimIndent()
        val players = AudioSessions.parse(dump)
        assertEquals(3, players.size)
        assertEquals(1753, players[0].session)
        assertEquals("USAGE_MEDIA", players[0].usage)
        assertEquals(10155, players[0].uid)
        assertEquals("USAGE_GAME", players[2].usage)
        assertEquals(2041, players[2].session)
        assertEquals(2, players.count { it.usage in AudioSessions.CAPTURABLE })
    }
}
