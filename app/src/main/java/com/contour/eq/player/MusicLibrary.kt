package com.contour.eq.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val track: Int,
    val folder: String,
    val path: String?,
    val dateAdded: Long,
) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    val artUri: Uri get() = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)
    val mediaId get() = "song:$id"
}

data class Album(val id: Long, val name: String, val artist: String, val songs: List<Song>)

/** The phone's music, read from Android's media library. */
object MusicLibrary {
    val permission: String = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasPermission(context: Context) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @Volatile private var cache: List<Song>? = null

    fun cached(): List<Song> = cache ?: emptyList()

    fun byId(context: Context, id: Long): Song? = (cache ?: load(context)).firstOrNull { it.id == id }

    @Suppress("DEPRECATION")
    fun load(context: Context, refresh: Boolean = false): List<Song> {
        if (!refresh) cache?.let { return it }
        if (!hasPermission(context)) return emptyList()
        val cols = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DATE_ADDED,
        )
        val out = ArrayList<Song>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 20000", null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE",
            )?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(7)
                    out += Song(
                        id = c.getLong(0),
                        title = c.getString(1)?.takeIf { it.isNotBlank() } ?: path?.substringAfterLast('/') ?: "Unknown",
                        artist = c.getString(2)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown artist",
                        album = c.getString(3)?.takeIf { it.isNotBlank() } ?: "Unknown album",
                        albumId = c.getLong(4),
                        durationMs = c.getLong(5),
                        track = c.getInt(6) % 1000,
                        folder = path?.substringBeforeLast('/')?.substringAfterLast('/') ?: "Music",
                        path = path,
                        dateAdded = c.getLong(8),
                    )
                }
            }
        }
        cache = out
        return out
    }

    fun albums(songs: List<Song>): List<Album> =
        songs.groupBy { it.albumId }.map { (id, list) ->
            val sorted = list.sortedWith(compareBy({ it.track }, { it.title }))
            Album(id, sorted.first().album, sorted.groupingBy { it.artist }.eachCount().maxByOrNull { it.value }?.key ?: "", sorted)
        }.sortedBy { it.name.lowercase() }

    fun artists(songs: List<Song>): List<Pair<String, List<Song>>> =
        songs.groupBy { it.artist }.toList().sortedBy { it.first.lowercase() }

    fun folders(songs: List<Song>): List<Pair<String, List<Song>>> =
        songs.groupBy { it.folder }.toList().sortedBy { it.first.lowercase() }

    fun search(songs: List<Song>, q: String): List<Song> {
        val words = q.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return songs
        return songs.filter { s -> val hay = "${s.title} ${s.artist} ${s.album}".lowercase(); words.all { hay.contains(it) } }
    }
}
