package com.contour.eq.data

import kotlinx.serialization.Serializable

@Serializable
enum class FilterType(val label: String, val usesGain: Boolean) {
    PEAK("Peak", true),
    LOW_SHELF("Low shelf", true),
    HIGH_SHELF("High shelf", true),
    LOW_PASS("Low pass", false),
    HIGH_PASS("High pass", false),
}

/** One parametric filter (same model as AutoEQ / Equalizer APO). */
@Serializable
data class ParamBand(
    val type: FilterType = FilterType.PEAK,
    val freq: Double = 1000.0,
    val gainDb: Double = 0.0,
    val q: Double = 1.0,
    val enabled: Boolean = true,
)

/** A point of a free-form target curve (AutoEQ "GraphicEQ:" format). */
@Serializable
data class CurvePoint(val freq: Double, val gainDb: Double)

/**
 * A headphone correction (AutoEQ) attached to one output device. It sits *under*
 * whatever sound profile is playing, so "accurate headphones + your taste" stack.
 */
@Serializable
data class Correction(
    val name: String,
    /** Who measured it, e.g. "oratory1990". */
    val source: String = "",
    val bands: List<ParamBand> = emptyList(),
    val curve: List<CurvePoint> = emptyList(),
    val preampDb: Double = 0.0,
    val enabled: Boolean = true,
    /** True when it was found automatically from the device's name. */
    val auto: Boolean = false,
)

@Serializable
data class EqProfile(
    val id: String,
    val name: String,
    /** 10-band graphic EQ, one gain per [GRAPHIC_FREQS] entry. */
    val graphicGains: List<Double> = List(GRAPHIC_FREQS.size) { 0.0 },
    /** Unlimited parametric filters layered on top of the graphic EQ. */
    val paramBands: List<ParamBand> = emptyList(),
    /** Optional imported free-form curve (AutoEQ GraphicEQ). */
    val customCurve: List<CurvePoint> = emptyList(),
    val preampDb: Double = 0.0,
    /** Automatically lowers gain by the curve's highest boost so loud bands never clip. */
    val autoPreamp: Boolean = true,
    val bassBoostDb: Double = 0.0,
    val trebleDb: Double = 0.0,
    val loudness: Boolean = false,
    /** 0..1: how strongly bass/treble are restored at low volume. */
    val loudnessStrength: Double = 0.6,
    val limiterEnabled: Boolean = true,
    val limiterThresholdDb: Double = -1.0,
    /** -1 (left) .. 1 (right). */
    val balance: Double = 0.0,
    /** 0..1000, Android Virtualizer strength. 0 = off. */
    val virtualizerStrength: Int = 0,
    /** 0..1: punchy, compressed low end that small drivers can reproduce. 0 = off. */
    val bassEnhancer: Double = 0.0,
    /** Evens out loud and quiet audio (ads, podcasts, explosions). */
    val leveler: Boolean = false,
    /** 0..1 */
    val levelerStrength: Double = 0.5,
    /** Per-ear correction from the hearing test, added on top of everything else. */
    val hearingLeft: List<CurvePoint> = emptyList(),
    val hearingRight: List<CurvePoint> = emptyList(),
    val hearingEnabled: Boolean = true,
    /** Set on built-in presets; editing one makes a user copy. */
    val builtIn: Boolean = false,
) {
    companion object {
        val GRAPHIC_FREQS = listOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        const val GRAPHIC_Q = 1.41
    }
}

/** What kind of output the audio is currently routed to. */
@Serializable
enum class OutputKind(val label: String) {
    SPEAKER("Phone speaker"),
    WIRED("Headphone jack"),
    USB("USB audio"),
    BLUETOOTH("Bluetooth"),
    OTHER("Other output"),
}

/** A specific output device the user has used. Key is stable across reconnects. */
@Serializable
data class OutputDevice(
    val key: String,
    val kind: OutputKind,
    val name: String,
)

@Serializable
data class AppState(
    val enabled: Boolean = true,
    val profiles: List<EqProfile> = emptyList(),
    /** Output device key -> profile id. */
    val deviceProfiles: Map<String, String> = emptyMap(),
    /** Output kind -> profile id, used when a device has no own assignment. */
    val kindProfiles: Map<OutputKind, String> = emptyMap(),
    /** Fallback profile id. */
    val defaultProfileId: String = Presets.FLAT_ID,
    /** Every device seen so far, so it can be assigned a profile while disconnected. */
    val knownDevices: List<OutputDevice> = emptyList(),
    /** Also attach to the global mix (session 0). Works on many but not all phones. */
    val globalMode: Boolean = true,
    /** App package -> profile id. Wins over device assignments while that app is open. */
    val appProfiles: Map<String, String> = emptyMap(),
    val perAppEnabled: Boolean = false,
    /** Output device key -> headphone correction layered under the profile. */
    val deviceCorrections: Map<String, Correction> = emptyMap(),
    /** Look up and apply AutoEQ automatically when new Bluetooth headphones connect. */
    val autoCorrection: Boolean = true,
    /** Devices we already searched (found or not), so we don't keep retrying. */
    val autoChecked: Set<String> = emptySet(),
)
