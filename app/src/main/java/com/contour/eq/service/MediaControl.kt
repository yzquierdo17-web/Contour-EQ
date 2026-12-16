package com.contour.eq.service

import android.content.Context
import com.contour.eq.data.Repository
import com.contour.eq.player.PlayerHub

/** Play/pause/skip for whatever's showing as Now Playing: Contour Player, or another app. Main thread. */
object MediaControl {
    private fun contour(context: Context) = Repository.get(context).nowPlaying.value?.isContour == true

    fun playPause(context: Context) {
        val np = Repository.get(context).nowPlaying.value
        if (np == null || np.isContour) {
            PlayerHub.player?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == androidx.media3.common.Player.STATE_IDLE) it.prepare(); it.play() } }
            return
        }
        MediaListener.active?.transportControls?.let { if (np.playing) it.pause() else it.play() }
    }

    fun next(context: Context) {
        if (contour(context)) PlayerHub.player?.seekToNext() else MediaListener.active?.transportControls?.skipToNext()
    }

    fun previous(context: Context) {
        if (contour(context)) PlayerHub.player?.seekToPrevious() else MediaListener.active?.transportControls?.skipToPrevious()
    }

    fun seekTo(context: Context, ms: Long) {
        if (contour(context)) PlayerHub.player?.seekTo(ms) else MediaListener.active?.transportControls?.seekTo(ms)
    }
}
