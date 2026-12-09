package com.contour.eq.data

import android.content.Context
import com.contour.eq.dsp.AutoEqParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Searchable copy of the AutoEQ database (github.com/jaakkopasanen/AutoEq):
 * ~8,800 measured headphones and IEMs. The index is downloaded once and cached;
 * a profile is fetched only when you pick it.
 */
class AutoEqCatalog(context: Context) {

    data class Entry(
        val name: String,
        /** URL-encoded folder path relative to results/, e.g. "oratory1990/in-ear/7Hz%20Salnotes%20Zero". */
        val path: String,
        val source: String,
        val rig: String?,
    ) {
        val label: String get() = if (rig != null) "$source · $rig" else source
    }

    private val cache = File(context.filesDir, "autoeq_index.md")
    @Volatile private var entries: List<Entry>? = null

    /** Loads the index (cache first, network if missing or [refresh]). */
    suspend fun load(refresh: Boolean = false): List<Entry> = withContext(Dispatchers.IO) {
        entries?.takeIf { !refresh }?.let { return@withContext it }
        val text = if (!refresh && cache.exists() && cache.length() > 10_000) {
            cache.readText()
        } else {
            download(INDEX_URL).also { cache.writeText(it) }
        }
        parseIndex(text).also { entries = it }
    }

    fun search(all: List<Entry>, query: String, limit: Int = 60): List<Entry> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return all.asSequence()
            .filter { e -> val n = e.name.lowercase(); words.all { n.contains(it) } }
            .sortedWith(compareBy<Entry>({ !it.name.lowercase().startsWith(words.first()) }, { sourceRank(it.source) }, { it.name.length }))
            .take(limit)
            .toList()
    }

    /** Best AutoEQ entry for a Bluetooth device name like "Yamil's Galaxy Buds2 Pro", or null. */
    fun match(all: List<Entry>, deviceName: String): Entry? = bestMatch(all, deviceName)

    /** Downloads one entry's preset as a headphone correction. */
    suspend fun fetchCorrection(entry: Entry, auto: Boolean): Correction {
        val p = fetchProfile(entry)
        return Correction(
            name = entry.name, source = entry.source,
            bands = p.paramBands, curve = p.customCurve, preampDb = p.preampDb, auto = auto,
        )
    }

    /** Downloads and parses the ParametricEQ preset for one entry. */
    suspend fun fetchProfile(entry: Entry): EqProfile = withContext(Dispatchers.IO) {
        val folder = entry.path.substringAfterLast('/')
        val url = "$RESULTS_URL/${entry.path}/$folder%20ParametricEQ.txt".replace("#", "%23")
        AutoEqParser.parse(download(url), "AutoEQ: ${entry.name}")
    }

    private fun download(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        try {
            if (conn.responseCode != 200) throw java.io.IOException("Server returned ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val RESULTS_URL = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results"
        private const val INDEX_URL = "$RESULTS_URL/INDEX.md"
        private val LINE = Regex("""^- \[(.+?)]\(\./(.+)\) by (.+?)(?: on (.+))?$""")

        /** Most trusted measurement sources first. */
        private fun sourceRank(source: String) = when (source) {
            "oratory1990" -> 0
            "crinacle" -> 1
            "Rtings" -> 2
            "Innerfidelity" -> 3
            else -> 4
        }

        private val STOP = setOf(
            "headphones", "headphone", "earbuds", "earphones", "wireless", "bluetooth", "stereo",
            "audio", "the", "le", "tws", "hands", "free", "headset", "true",
        )

        /** Lowercase, drop owner prefix ("Yamil's"), filler words and punctuation, join. */
        fun normalize(s: String, stripParens: Boolean): String {
            var t = s.lowercase()
            t = t.replace(Regex("^.*?['’]s\\s+"), "")
            if (stripParens) t = t.replace(Regex("\\(.*?\\)"), "")
            return t.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it !in STOP }.joinToString("")
        }

        fun bestMatch(all: List<Entry>, deviceName: String): Entry? {
            val full = normalize(deviceName, false)
            val base = normalize(deviceName, true)
            if (base.length < 4) return null
            var best: Entry? = null
            var bestKey: Triple<Double, Int, Int>? = null
            for (e in all) {
                val eFull = normalize(e.name, false)
                val eBase = normalize(e.name, true)
                val score = when {
                    eFull.isEmpty() -> continue
                    eFull == full -> 1.01
                    eBase == base -> 1.0
                    eBase.contains(base) || base.contains(eBase) ->
                        minOf(eBase.length, base.length).toDouble() / maxOf(eBase.length, base.length) * 0.95
                    else -> continue
                }
                // higher score, then trusted source, then the plain (non-variant) name
                val key = Triple(-score, sourceRank(e.source), if (e.name.contains('(')) 1 else 0)
                if (bestKey == null || compareValuesBy(key, bestKey, { it.first }, { it.second }, { it.third }) < 0) {
                    best = e; bestKey = key
                }
            }
            return if (bestKey != null && -bestKey.first >= 0.55) best else null
        }

        fun parseIndex(text: String): List<Entry> = text.lineSequence().mapNotNull { line ->
            LINE.find(line.trim())?.let { m ->
                Entry(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4].ifBlank { null })
            }
        }.toList()
    }
}
