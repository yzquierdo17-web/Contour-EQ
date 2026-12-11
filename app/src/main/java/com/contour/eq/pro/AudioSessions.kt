package com.contour.eq.pro

/** One app player as listed by Android's audio service dump. */
data class PlayerInfo(val uid: Int, val pid: Int, val state: String, val usage: String, val session: Int)

/**
 * Reads which apps are playing and their audio session ids from `dumpsys audio`
 * (needs the DUMP permission from the one-time setup). Lines look like:
 * "ID:47 -- type:android.media.AudioTrack -- u/pid:10155/9876 -- state:started --
 *  attr:AudioAttributes: usage=USAGE_MEDIA content=... -- session:1753 -- ..."
 */
object AudioSessions {
    private val LINE = Regex("""u/pid:(\d+)/(\d+).*?state:(\w+).*?usage=(\w+).*?session(?:Id)?[:=]\s*(-?\d+)""")

    /** Usages Android lets apps capture; only these can be processed (and so muted). */
    val CAPTURABLE = setOf("USAGE_MEDIA", "USAGE_GAME", "USAGE_UNKNOWN")

    fun parse(dump: String): List<PlayerInfo> = dump.lineSequence().mapNotNull { line ->
        LINE.find(line)?.let { m ->
            PlayerInfo(
                uid = m.groupValues[1].toInt(),
                pid = m.groupValues[2].toInt(),
                state = m.groupValues[3],
                usage = m.groupValues[4],
                session = m.groupValues[5].toInt(),
            )
        }
    }.distinctBy { it.session to it.uid }.toList()

    /** Runs dumpsys as this app (works once DUMP is granted). */
    fun read(): List<PlayerInfo> = try {
        val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "audio"))
        val text = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        parse(text)
    } catch (_: Exception) {
        emptyList()
    }
}
