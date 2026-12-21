package com.contour.eq.data

import com.contour.eq.data.FilterType.HIGH_SHELF
import com.contour.eq.data.FilterType.LOW_SHELF
import com.contour.eq.data.FilterType.PEAK

/** Built-in presets. Graphic gains follow [EqProfile.GRAPHIC_FREQS]: 31 62 125 250 500 1k 2k 4k 8k 16k. */
object Presets {
    const val FLAT_ID = "preset.flat"
    const val VOICE_CLARITY_ID = "preset.voice_clarity"
    const val SALNOTES_ZERO_ID = "preset.autoeq.salnotes_zero"
    const val CHAT_MIX_ID = "preset.chat_mix"

    private fun g(id: String, name: String, vararg gains: Double) =
        EqProfile(id = id, name = name, graphicGains = gains.toList(), builtIn = true)

    val all: List<EqProfile> = listOf(
        EqProfile(id = FLAT_ID, name = "Flat", builtIn = true),
        g("preset.bass", "Bass Boost", 6.0, 5.0, 4.0, 2.0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0),
        g("preset.bass_cut", "Bass Reducer", -6.0, -5.0, -4.0, -2.0, -0.5, 0.0, 0.0, 0.0, 0.0, 0.0),
        g("preset.treble", "Treble Boost", 0.0, 0.0, 0.0, 0.0, 0.0, 0.5, 1.5, 3.0, 4.5, 5.0),
        g("preset.vshape", "V-Shape", 5.0, 4.0, 2.5, 0.0, -1.5, -1.5, 0.0, 2.0, 3.5, 4.0),
        g("preset.vocal", "Vocal", -2.0, -2.0, -1.0, 0.5, 2.0, 3.0, 3.0, 2.0, 0.5, 0.0),
        g("preset.rock", "Rock", 4.0, 3.0, 1.5, -0.5, -1.0, 0.5, 2.0, 3.0, 3.5, 3.5),
        g("preset.electronic", "Electronic", 5.0, 4.5, 2.0, 0.0, -1.5, 1.0, 0.5, 1.0, 3.5, 4.5),
        g("preset.hiphop", "Hip-Hop", 5.5, 5.0, 2.0, 1.5, -0.5, -0.5, 1.0, 0.0, 1.5, 2.5),
        g("preset.acoustic", "Acoustic", 3.0, 2.5, 1.5, 0.5, 1.0, 1.0, 2.0, 2.5, 2.0, 1.5),
        g("preset.speech", "Podcast / Speech", -6.0, -4.0, -1.5, 0.0, 1.5, 3.0, 3.5, 2.5, 0.0, -2.0),
        EqProfile(
            id = "preset.footsteps", name = "Gaming: Footsteps", builtIn = true,
            // Pull back explosions/rumble, lift the 1.5–5 kHz range where steps and reloads live.
            paramBands = listOf(
                ParamBand(LOW_SHELF, 120.0, -6.0, 0.7),
                ParamBand(PEAK, 250.0, -2.0, 1.0),
                ParamBand(PEAK, 2000.0, 3.0, 1.2),
                ParamBand(PEAK, 4000.0, 4.0, 1.4),
                ParamBand(HIGH_SHELF, 9000.0, 1.0, 0.7),
            ),
        ),
        EqProfile(
            id = CHAT_MIX_ID, name = "Chat Mix", builtIn = true,
            // Game/music step back where voices live, so teammates stay clear
            paramBands = listOf(
                ParamBand(LOW_SHELF, 150.0, -2.0, 0.7),
                ParamBand(PEAK, 1200.0, -2.5, 0.9),
                ParamBand(PEAK, 2800.0, -3.5, 0.8),
            ),
            leveler = true, levelerStrength = 0.5,
        ),
        EqProfile(
            id = "preset.late_night", name = "Late Night", builtIn = true,
            loudness = true, loudnessStrength = 0.8, limiterThresholdDb = -6.0,
        ),
        // Speech: cut rumble and boom, lift the 2-4 kHz range where consonants live.
        EqProfile(
            id = VOICE_CLARITY_ID, name = "Voice clarity", builtIn = true,
            paramBands = listOf(
                ParamBand(com.contour.eq.data.FilterType.HIGH_PASS, 120.0, 0.0, 0.7),
                ParamBand(com.contour.eq.data.FilterType.PEAK, 300.0, -3.0, 1.0),
                ParamBand(com.contour.eq.data.FilterType.PEAK, 2800.0, 4.0, 1.2),
                ParamBand(com.contour.eq.data.FilterType.HIGH_SHELF, 8000.0, -2.0, 0.7),
            ),
            leveler = true,
        ),
        // AutoEQ correction for 7Hz Salnotes Zero, measured by oratory1990
        // (github.com/jaakkopasanen/AutoEq, ParametricEQ.txt).
        EqProfile(
            id = SALNOTES_ZERO_ID, name = "AutoEQ: 7Hz Salnotes Zero", builtIn = true,
            preampDb = -2.5, autoPreamp = false,
            paramBands = listOf(
                ParamBand(LOW_SHELF, 105.0, -0.4, 0.70),
                ParamBand(PEAK, 7148.0, 2.5, 1.39),
                ParamBand(PEAK, 186.0, -1.3, 1.35),
                ParamBand(PEAK, 65.0, 1.7, 1.11),
                ParamBand(PEAK, 1677.0, -1.1, 1.82),
                ParamBand(HIGH_SHELF, 10000.0, -1.3, 0.70),
                ParamBand(PEAK, 857.0, 0.9, 1.64),
                ParamBand(PEAK, 9824.0, 0.9, 1.98),
                ParamBand(PEAK, 3316.0, -0.6, 2.50),
                ParamBand(PEAK, 1261.0, -0.7, 3.34),
            ),
        ),
    )
}
