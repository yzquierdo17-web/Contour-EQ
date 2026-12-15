package com.contour.eq.dsp

import com.contour.eq.data.CurvePoint
import com.contour.eq.data.EqProfile
import com.contour.eq.data.FilterType
import com.contour.eq.data.ParamBand
import java.util.Locale
import java.util.UUID

/**
 * Imports AutoEQ / Equalizer APO presets. Paste either file from
 * github.com/jaakkopasanen/AutoEq for your headphones:
 *  - "... ParametricEQ.txt"  (Preamp + Filter lines)
 *  - "... GraphicEQ.txt"     (GraphicEQ: 20 -1.2; 21 -1.3; ...)
 */
object AutoEqParser {
    private val preampRx = Regex("""(?i)preamp\s*:\s*(-?\d+(?:\.\d+)?)\s*dB""")
    private val filterRx = Regex(
        """(?i)filter\s*\d*\s*:\s*(ON|OFF)\s+([A-Z]+)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz(?:\s+Gain\s+(-?\d+(?:\.\d+)?)\s*dB)?(?:\s+Q\s+(\d+(?:\.\d+)?))?"""
    )
    private val graphicRx = Regex("""(?i)GraphicEQ\s*:(.*)""")

    class ParseException(msg: String) : Exception(msg)

    fun parse(text: String, name: String): EqProfile {
        var preamp = 0.0
        val bands = ArrayList<ParamBand>()
        var curve = emptyList<CurvePoint>()

        preampRx.find(text)?.let { preamp = it.groupValues[1].toDouble() }

        filterRx.findAll(text).forEach { m ->
            val on = m.groupValues[1].equals("ON", true)
            val type = when (m.groupValues[2].uppercase()) {
                "PK", "PEQ", "PEAK" -> FilterType.PEAK
                "LS", "LSC", "LSQ", "LOWSHELF" -> FilterType.LOW_SHELF
                "HS", "HSC", "HSQ", "HIGHSHELF" -> FilterType.HIGH_SHELF
                "LP", "LPQ" -> FilterType.LOW_PASS
                "HP", "HPQ" -> FilterType.HIGH_PASS
                else -> return@forEach
            }
            val freq = m.groupValues[3].toDouble()
            val gain = m.groupValues[4].toDoubleOrNull() ?: 0.0
            val q = m.groupValues[5].toDoubleOrNull() ?: when (type) {
                FilterType.PEAK -> 1.0
                else -> 0.707
            }
            bands += ParamBand(type, freq, gain, q, on)
        }

        graphicRx.find(text)?.let { m ->
            curve = m.groupValues[1].split(';').mapNotNull { pair ->
                val parts = pair.trim().split(Regex("\\s+"))
                if (parts.size < 2) return@mapNotNull null
                val f = parts[0].toDoubleOrNull() ?: return@mapNotNull null
                val g = parts[1].toDoubleOrNull() ?: return@mapNotNull null
                CurvePoint(f, g)
            }.sortedBy { it.freq }
        }

        // Plain two-column data (CSV from other apps, REW, measurement exports): frequency, dB
        if (bands.isEmpty() && curve.isEmpty()) {
            curve = text.lineSequence().mapNotNull { line ->
                val nums = line.trim().split(Regex("[\\s,;\\t]+")).mapNotNull { it.toDoubleOrNull() }
                if (nums.size >= 2 && nums[0] in 10.0..24000.0 && nums[1] in -40.0..40.0) CurvePoint(nums[0], nums[1]) else null
            }.sortedBy { it.freq }.distinctBy { it.freq }.toList().takeIf { it.size >= 5 } ?: emptyList()
        }
        if (bands.isEmpty() && curve.isEmpty()) {
            throw ParseException("No filters found. Paste the ParametricEQ.txt or GraphicEQ.txt text from AutoEQ.")
        }
        return EqProfile(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "AutoEQ import" },
            paramBands = bands,
            customCurve = curve,
            preampDb = preamp,
            // AutoEQ already provides the right preamp.
            autoPreamp = preamp == 0.0,
        )
    }

    /**
     * AutoEQ "GraphicEQ:" format (127 points), which Wavelet, JamesDSP and other AutoEQ-aware
     * apps import. Includes the preamp, so the loudest point is at or below 0 dB.
     */
    fun exportGraphicEq(profile: EqProfile): String {
        val pts = CurveBuilder.displayCurve(profile, 127, withPreamp = true)
        return "GraphicEQ: " + pts.joinToString("; ") { (f, db) -> String.format(Locale.US, "%.0f %.1f", f, db) }
    }

    /** Frequency,dB table for spreadsheets and measurement tools. */
    fun exportCsv(profile: EqProfile): String = buildString {
        appendLine("frequency,gain_db")
        CurveBuilder.displayCurve(profile, 200, withPreamp = true).forEach { (f, db) ->
            appendLine(String.format(Locale.US, "%.1f,%.2f", f, db))
        }
    }

    /** Exports a profile's parametric part back to Equalizer APO format. */
    fun export(profile: EqProfile): String = buildString {
        appendLine("Preamp: ${String.format(Locale.US, "%.1f", profile.preampDb)} dB")
        val all = EqProfile.GRAPHIC_FREQS.mapIndexedNotNull { i, f ->
            val g = profile.graphicGains.getOrElse(i) { 0.0 }
            if (g == 0.0) null else ParamBand(FilterType.PEAK, f, g, EqProfile.GRAPHIC_Q)
        } + profile.paramBands
        all.forEachIndexed { i, b ->
            val code = when (b.type) {
                FilterType.PEAK -> "PK"; FilterType.LOW_SHELF -> "LSC"; FilterType.HIGH_SHELF -> "HSC"
                FilterType.LOW_PASS -> "LPQ"; FilterType.HIGH_PASS -> "HPQ"
            }
            val onOff = if (b.enabled) "ON" else "OFF"
            val gain = if (b.type.usesGain) " Gain ${String.format(Locale.US, "%.1f", b.gainDb)} dB" else ""
            appendLine("Filter ${i + 1}: $onOff $code Fc ${b.freq.toInt()} Hz$gain Q ${String.format(Locale.US, "%.2f", b.q)}")
        }
    }
}
