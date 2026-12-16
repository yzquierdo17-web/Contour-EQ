package com.contour.eq.player

import java.io.File

/** Lyrics: synced (LRC timestamps) or plain lines. */
data class Lyrics(val lines: List<Pair<Long, String>>, val synced: Boolean) {
    /** Index of the line being sung at [ms], or -1. */
    fun lineAt(ms: Long): Int = if (!synced) -1 else lines.indexOfLast { it.first <= ms }

    companion object {
        private val TAG = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

        fun parse(text: String): Lyrics? {
            val out = ArrayList<Pair<Long, String>>()
            var any = false
            text.lineSequence().forEach { raw ->
                val tags = TAG.findAll(raw).toList()
                if (tags.isEmpty()) {
                    // skip LRC header tags like [ar:...]
                    if (raw.isNotBlank() && !raw.trimStart().matches(Regex("""^\[[a-z]+:.*]$"""))) out += -1L to raw.trim()
                    return@forEach
                }
                any = true
                val words = raw.substring(tags.last().range.last + 1).trim()
                tags.forEach { m ->
                    val (mm, ss, frac) = m.destructured
                    val ms = mm.toLong() * 60_000 + ss.toLong() * 1000 + when (frac.length) { 0 -> 0; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
                    out += ms to words
                }
            }
            if (out.isEmpty()) return null
            return if (any) Lyrics(out.filter { it.first >= 0 }.sortedBy { it.first }, true) else Lyrics(out, false)
        }

        /** A .lrc or .txt file next to the song with the same name, if Android lets us read it. */
        fun fromFile(songPath: String?): Lyrics? {
            songPath ?: return null
            val base = songPath.substringBeforeLast('.')
            for (ext in listOf(".lrc", ".LRC", ".txt")) {
                val f = File(base + ext)
                val text = runCatching { if (f.canRead()) f.readText() else null }.getOrNull() ?: continue
                parse(text)?.let { return it }
            }
            return null
        }
    }
}
