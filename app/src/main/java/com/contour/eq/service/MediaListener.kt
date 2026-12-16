package com.contour.eq.service

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.contour.eq.Diagnostics
import com.contour.eq.data.Repository

/**
 * Notification access is how Android lets an app see which media is playing. Contour only
 * reads the genre (and whether it's a podcast) of the playing track; notifications themselves
 * are ignored.
 */
class MediaListener : NotificationListenerService() {
    private var msm: MediaSessionManager? = null
    private val watched = HashMap<android.media.session.MediaSession.Token, MediaController>()
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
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
        watched.values.forEach { it.unregisterCallback(callback) }
        watched.clear()
        Repository.get(this).onGenre(null)
    }

    private fun watch(list: List<MediaController>) {
        watched.values.forEach { it.unregisterCallback(callback) }
        watched.clear()
        list.forEach { c -> c.registerCallback(callback); watched[c.sessionToken] = c }
        refresh()
    }

    private fun refresh() {
        val playing = watched.values.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        Repository.get(this).onGenre(playing?.metadata?.let { genreOf(it) })
    }

    companion object {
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
