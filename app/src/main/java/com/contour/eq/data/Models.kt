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
    /** Which "neutral" the correction aims for; see [Targets]. AutoEQ results are computed for Harman. */
    val target: String = Targets.HARMAN,
    /** Extra bass on top of the target, dB (low shelf at 105 Hz). */
    val targetBass: Double = 0.0,
    /** Tilt around 1 kHz, dB: + brighter, − warmer. */
    val targetTilt: Double = 0.0,
    /** For the "custom" target: dB at each [Targets.CUSTOM_FREQS] point, relative to Harman. */
    val customTarget: List<Double> = emptyList(),
) {
    fun targetBands(): List<ParamBand> = Targets.bands(target, targetBass, targetTilt, customTarget)
}

/**
 * Alternative targets expressed as the difference from Harman. Because an AutoEQ
 * correction is (target − measurement), switching target is exactly adding
 * (new target − Harman) on top.
 */
object Targets {
    const val HARMAN = "harman"
    val all = listOf(
        HARMAN to "Harman",
        "neutral" to "Neutral",
        "warm" to "Warm",
        "bright" to "Bright",
        "bass" to "Bass lover",
        CUSTOM to "Custom",
    )
    const val CUSTOM = "custom"
    val CUSTOM_FREQS = listOf(40.0, 120.0, 400.0, 1500.0, 3500.0, 7000.0, 12000.0)
    val CUSTOM_LABELS = listOf("Sub bass", "Bass", "Low mids", "Mids", "Presence", "Treble", "Air")

    fun label(id: String) = all.firstOrNull { it.first == id }?.second ?: "Harman"

    fun bands(id: String, bass: Double, tilt: Double, custom: List<Double> = emptyList()): List<ParamBand> {
        val out = ArrayList<ParamBand>()
        when (id) {
            CUSTOM -> CUSTOM_FREQS.forEachIndexed { i, f ->
                val g = custom.getOrElse(i) { 0.0 }
                if (g != 0.0) out += when (i) {
                    0 -> ParamBand(FilterType.LOW_SHELF, f, g, 0.7)
                    CUSTOM_FREQS.lastIndex -> ParamBand(FilterType.HIGH_SHELF, f, g, 0.7)
                    else -> ParamBand(FilterType.PEAK, f, g, 0.9)
                }
            }
            // Harman's bass shelf removed: roughly diffuse-field flat
            "neutral" -> out += ParamBand(FilterType.LOW_SHELF, 105.0, -6.0, 0.7)
            "warm" -> { out += ParamBand(FilterType.LOW_SHELF, 105.0, 2.0, 0.7); out += ParamBand(FilterType.HIGH_SHELF, 6000.0, -2.0, 0.7) }
            "bright" -> { out += ParamBand(FilterType.LOW_SHELF, 105.0, -1.5, 0.7); out += ParamBand(FilterType.HIGH_SHELF, 5000.0, 2.0, 0.7) }
            "bass" -> out += ParamBand(FilterType.LOW_SHELF, 105.0, 5.0, 0.7)
        }
        if (bass != 0.0) out += ParamBand(FilterType.LOW_SHELF, 105.0, bass, 0.7)
        if (tilt != 0.0) {
            out += ParamBand(FilterType.HIGH_SHELF, 1000.0, tilt, 0.4)
            out += ParamBand(FilterType.LOW_SHELF, 1000.0, -tilt, 0.4)
        }
        return out
    }
}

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
    /** For copies made by editing a preset: the preset's id, so "reset to original" works. */
    val basedOn: String? = null,
    /** Bands that only cut when that frequency gets loud (Pro engine). */
    val dynamicBands: List<DynamicBand> = emptyList(),
    /** Last edit time (ms), so phone-to-phone sync keeps the newest copy. */
    val updatedAt: Long = 0,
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
    val onboarded: Boolean = false,
    /** "package|profileId" -> times you picked that profile right after using that app. */
    val choiceCounts: Map<String, Int> = emptyMap(),
    val dismissedSuggestions: Set<String> = emptySet(),
    val smartSuggestions: Boolean = true,
    /** Switch to [chatProfileId] while a call or voice chat (Discord, WhatsApp…) is active. */
    val chatEnabled: Boolean = false,
    val chatProfileId: String = Presets.CHAT_MIX_ID,
    /** Lighting and shadows follow the phone's tilt. */
    val motionLighting: Boolean = true,
    /** "dark", "light" (aluminium) or "system". */
    val themeMode: String = "dark",
    val highContrast: Boolean = false,
    val shadowStrength: Float = 1f,
    val tiltSensitivity: Float = 1f,
    val waterfallDepth: Int = 22,
    /** "auto", "high" or "low". */
    val quality: String = "auto",
    /** Set when auto quality saw sustained dropped frames on this phone. */
    val autoLowDetected: Boolean = false,
    val pro: ProSettings = ProSettings(),
    /** Version whose "What's new" was last shown. */
    val lastSeenVersion: Int = 0,
    /** Starred profile ids. */
    val favorites: Set<String> = emptySet(),
    /** Custom ordering of the profile list (ids); unlisted ones follow in default order. */
    val profileOrder: List<String> = emptyList(),
    /** Profile id -> folder name. */
    val folders: Map<String, String> = emptyMap(),
    /** Measurement-mic calibration (dB to subtract), from a file or the generic phone curve. */
    val micCalibration: List<CurvePoint> = emptyList(),
    val micCalibrationName: String? = null,
    val genericPhoneMic: Boolean = true,
    /** "auto", "en", "es", "pt" or "fr". */
    val language: String = "auto",
    val timeRules: List<TimeRule> = emptyList(),
    val genreEnabled: Boolean = false,
    val genreRules: List<GenreRule> = emptyList(),
    /** Ids of deleted profiles, so sync doesn't bring them back. */
    val deletedProfiles: Set<String> = emptySet(),
    /** Android 16 Live Update notification (status bar chip, lock screen). */
    val liveNotification: Boolean = true,
    val playlists: List<Playlist> = emptyList(),
    val hideNowPlayingHint: Boolean = false,
    /** Extra loudness above the phone's maximum, dB (0..12). The limiter is forced on while it's up. */
    val boostDb: Double = 0.0,
    val boostWarned: Boolean = false,
    /** Use the speech-focused Voice clarity sound for podcasts and audiobooks. */
    val speechClarity: Boolean = false,
    /** The short first-run tour has been seen. */
    val tourDone: Boolean = false,
    val player: PlayerSettings = PlayerSettings(),
)

@Serializable
data class Playlist(val id: String, val name: String, val songs: List<Long> = emptyList())

@Serializable
data class PlayerSettings(
    /** Fade out the end and fade in the start of each song, seconds (0 = off). */
    val fadeSeconds: Int = 0,
    /** Use ReplayGain tags to even out loudness between songs. */
    val replayGain: Boolean = true,
    /** Run Contour's effects inside the player (no capture, no lag). */
    val effects: Boolean = true,
    val shuffle: Boolean = false,
    /** 0 off, 1 all, 2 one (Player.REPEAT_MODE_*). */
    val repeat: Int = 0,
    /** Android 14+: send music to a USB DAC at its own sample rate, skipping Android's mixer. */
    val bitPerfect: Boolean = false,
)

/**
 * Pro engine: Contour captures apps' audio itself and runs its own DSP, instead of
 * using Android's built-in effects. Unlocks crossfeed, harmonic bass, stereo width
 * and separate game/media sound. Needs a one-time setup with Shizuku or ADB.
 */
/** A band that turns itself down only while that frequency is loud (sibilance, harsh peaks, boom). */
@Serializable
data class DynamicBand(
    val freq: Double = 7000.0,
    val q: Double = 2.0,
    /** Level (dBFS, in that band) above which it starts cutting. */
    val thresholdDb: Double = -30.0,
    /** Most it will cut, dB (positive number). */
    val maxCutDb: Double = 6.0,
    val enabled: Boolean = true,
) {
    companion object {
        val PRESETS = listOf(
            "De-ess" to DynamicBand(7000.0, 2.0, -32.0, 6.0),
            "Harsh peaks" to DynamicBand(3200.0, 1.6, -28.0, 5.0),
            "Boom control" to DynamicBand(110.0, 1.2, -22.0, 6.0),
        )
    }
}

/** Switch to a profile during a time window (e.g. a night profile after 11 pm). */
@Serializable
data class TimeRule(
    val id: String,
    val profileId: String,
    /** Minutes after midnight. End before start means it runs past midnight. */
    val startMin: Int = 23 * 60,
    val endMin: Int = 7 * 60,
    /** java.util.Calendar days (1 = Sunday .. 7 = Saturday). */
    val days: Set<Int> = (1..7).toSet(),
    val enabled: Boolean = true,
) {
    /** [day] is Calendar.DAY_OF_WEEK, [minute] minutes after midnight. A window past midnight belongs to the day it started. */
    fun matches(day: Int, minute: Int): Boolean {
        if (!enabled) return false
        val yesterday = if (day == 1) 7 else day - 1
        return if (startMin <= endMin) day in days && minute >= startMin && minute < endMin
        else (day in days && minute >= startMin) || (yesterday in days && minute < endMin)
    }
}

@Serializable
data class GenreRule(val keyword: String, val profileId: String)

@Serializable
data class ProSettings(
    /** 0..1: blend of each ear into the other (headphones sound less "inside your head"). */
    val crossfeed: Double = 0.0,
    /** 0..1: synthesised bass harmonics, so small drivers *suggest* bass they can't play. */
    val harmonics: Double = 0.0,
    /** 0..2: stereo width (1 = unchanged). */
    val width: Double = 1.0,
    /** Process games and media separately, each with its own profile. */
    val split: Boolean = false,
    /** Profile for games when split is on (null = same as media). */
    val gameProfileId: String? = null,
    /** Apps left alone (they block capture, so muting them would silence them). */
    val excluded: Set<String> = setOf("com.spotify.music", "com.android.chrome", "com.soundcloud.android", "com.google.android.youtube.tv"),
    /** Convolution: name of the loaded impulse response (file kept in app storage), or null. */
    val irName: String? = null,
    val irEnabled: Boolean = true,
    /** 0..1 wet/dry mix of the impulse response. */
    val irMix: Double = 1.0,
)
