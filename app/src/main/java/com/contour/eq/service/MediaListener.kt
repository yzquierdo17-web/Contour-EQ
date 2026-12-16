package com.contour.eq.service

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.contour.eq.Diagnostics
import com.contour.eq.audio.ForegroundAppTracker
import com.contour.eq.data.NowPlaying
import com.contour.eq.data.Repository

/**
 * Notification access is how Android lets an app see and control the media that's playing
 * (Spotify, YouTube Music, Amazon Music, Tidal…). Contour reads the playing track (title,
 * artist, art, genre) and sends play/pause/skip; notifications themselves are ignored.
 */
class MediaListener : NotificationListenerService() {
    private var msm: MediaSessionManager? = null
    private val watched = HashMap<MediaSession.Token, MediaController>()
    private var lastTrack: String? = null
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> watch(list ?: emptyList()) }

    override fun onListenerConnected() {
        try {
            val m = getSystemService(MediaSessionManager::class.java)
            msm = m
            val me = ComponentName(this, MediaListener::class.java)
            m.addOnActiveSessionsChangedListener(sessionsChanged, me)
            watch(m.getActiveSessions(me))
        } catch (t: Throwable) {
            Diagnostics.nonFatal(this, "media-listener", t)
        }
    }

    override fun onListenerDisconnected() {
        msm?.removeOnActiveSessionsChangedListener(sessionsChanged)
        watched.values.forEach { runCatching { it.unregisterCallback(callback) } }
        watched.clear()
        active = null
        Repository.get(this).apply { onGenre(null); onExternalPlaying(null) }
    }

    private fun watch(list: List<MediaController>) {
        watched.values.forEach { runCatching { it.unregisterCallback(callback) } }
        watched.clear()
        list.filter { it.packageName != packageName } // Contour Player reports itself directly
            .forEach { c -> c.registerCallback(callback); watched[c.sessionToken] = c }
        refresh()
    }

    private fun refresh() {
        val repo = Repository.get(this)
        val all = watched.values.toList()
        val pick = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: all.firstOrNull { it.metadata != null }
        active = pick
        val m = pick?.metadata
        repo.onGenre(pick?.takeIf { it.playbackState?.state == PlaybackState.STATE_PLAYING }?.metadata?.let { genreOf(it) })
        if (pick == null || m == null) { repo.onExternalPlaying(null); return }
        val st = pick.playbackState
        val title = m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val playing = st?.state == PlaybackState.STATE_PLAYING

        // "Pause at end of song" for other apps: when the track changes, pause it.
        val key = "${pick.packageName}|$title|$artist"
        if (repo.sleepEndOfSong.value && lastTrack != null && key != lastTrack && playing) {
            runCatching { pick.transportControls.pause() }
            repo.setSleepEndOfSong(false)
        }
        lastTrack = key

        repo.onExternalPlaying(
            NowPlaying(
                pkg = pick.packageName,
                appLabel = ForegroundAppTracker.labelOf(this, pick.packageName) ?: pick.packageName,
                title = title,
                artist = artist,
                album = m.getString(MediaMetadata.METADATA_KEY_ALBUM),
                art = artOf(m),
                playing = playing,
                positionMs = st?.position ?: 0L,
                durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION),
                measuredAt = st?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
                speed = st?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            )
        )
    }

    companion object {
        /** The other app's session Contour is showing (for play/pause/skip). */
        @Volatile var active: MediaController? = null
            private set

        private val artCache = object : android.util.LruCache<Int, Bitmap>(4) {}

        /** The track's art, scaled to at most 512 px so it's cheap to keep and show. */
        private fun artOf(m: MediaMetadata): Bitmap? {
            val b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                ?: return null
            val id = System.identityHashCode(b)
            artCache.get(id)?.let { return it }
            val max = maxOf(b.width, b.height)
            val out = if (max <= 512) b else Bitmap.createScaledBitmap(b, b.width * 512 / max, b.height * 512 / max, true)
            artCache.put(id, out)
            return out
        }

        /** The genre tag, or "Podcast" for podcast apps that don't tag a genre. */
        fun genreOf(m: MediaMetadata): String? =
            m.getString(MediaMetadata.METADATA_KEY_GENRE)?.takeIf { it.isNotBlank() }
                ?: if (m.getLong("android.media.metadata.MEDIA_TYPE") == 2L) "Podcast" else null

        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            return flat.contains(ComponentName(context, MediaListener::class.java).flattenToString())
        }

        const val SETTINGS_ACTION = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
    }
}
