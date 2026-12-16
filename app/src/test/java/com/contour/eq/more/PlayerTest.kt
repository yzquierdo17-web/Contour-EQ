package com.contour.eq.more

import com.contour.eq.data.NowPlaying
import com.contour.eq.player.ContourPlayerService
import com.contour.eq.player.Lyrics
import com.contour.eq.player.MusicLibrary
import com.contour.eq.player.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTest {
    @Test fun parsesSyncedLyrics() {
        val l = Lyrics.parse("[ar:Someone]\n[00:01.50]First line\n[00:05.00][00:20.00]Chorus\n[00:10]Middle")!!
        assertTrue(l.synced)
        assertEquals(listOf(1500L, 5000L, 10000L, 20000L), l.lines.map { it.first })
        assertEquals("Chorus", l.lines[1].second)
        assertEquals(-1, l.lineAt(1000))
        assertEquals(1, l.lineAt(6000))
        assertEquals(3, l.lineAt(25000))
    }

    @Test fun parsesPlainLyrics() {
        val l = Lyrics.parse("Line one\nLine two\n")!!
        assertFalse(l.synced)
        assertEquals(2, l.lines.size)
        assertEquals(-1, l.lineAt(5000))
        assertNull(Lyrics.parse("   \n"))
    }

    @Test fun replayGainText() {
        assertEquals(-6.48f, ContourPlayerService.parseGain("-6.48 dB")!!, 1e-4f)
        assertEquals(2.1f, ContourPlayerService.parseGain("+2.10 dB")!!, 1e-4f)
        assertNull(ContourPlayerService.parseGain("none"))
    }

    private fun song(id: Long, title: String, artist: String, album: String, albumId: Long, track: Int = 0) =
        Song(id, title, artist, album, albumId, 200_000, track, "Music", null, id)

    @Test fun libraryGroupsAndSearch() {
        val songs = listOf(
            song(1, "Blue Sky", "Ana", "Weather", 10, 2), song(2, "Rain", "Ana", "Weather", 10, 1),
            song(3, "Night Drive", "Ben", "Roads", 20, 1),
        )
        val albums = MusicLibrary.albums(songs)
        assertEquals(listOf("Roads", "Weather"), albums.map { it.name })
        assertEquals(listOf("Rain", "Blue Sky"), albums[1].songs.map { it.title }) // by track number
        assertEquals(listOf(3L), MusicLibrary.search(songs, "drive ben").map { it.id })
        assertEquals(2, MusicLibrary.artists(songs).first { it.first == "Ana" }.second.size)
    }

    @Test fun nowPlayingPositionAdvancesOnlyWhilePlaying() {
        val np = NowPlaying("p", "App", "T", null, null, null, playing = true, positionMs = 10_000, durationMs = 60_000, measuredAt = 1_000)
        assertEquals(15_000, np.positionNow(6_000))
        assertEquals(60_000, np.positionNow(999_000))
        assertEquals(10_000, np.copy(playing = false).positionNow(6_000))
    }
}
