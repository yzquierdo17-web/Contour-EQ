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

        fun parseIndex(text: String): List<Entry> = text.lineSequence().mapNotNull { line ->
            LINE.find(line.trim())?.let { m ->
                Entry(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4].ifBlank { null })
            }
        }.toList()
    }
}
