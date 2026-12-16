package com.contour.eq.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.contour.eq.player.PlayerHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Short confirmations ("Added to queue") shown as a snackbar from anywhere in the UI. */
object Toaster {
    class Message(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null)
    private val _messages = MutableSharedFlow<Message>(extraBufferCapacity = 4)
    val messages: SharedFlow<Message> = _messages.asSharedFlow()
    fun show(text: String) { _messages.tryEmit(Message(tr(text))) }
    fun showRaw(text: String) { _messages.tryEmit(Message(text)) }
    fun withUndo(text: String, undo: () -> Unit) { _messages.tryEmit(Message(text, tr("Undo"), undo)) }
}

/** Asks the Music tab to open the full player (from the mini player on other tabs). */
object MusicUi {
    val openFull = MutableStateFlow(false)
}

/** The player's state read straight from the running service, for the mini player on other tabs. */
@Composable
fun rememberHubState(fast: Boolean = false): PState {
    val st by produceState(PState()) {
        while (true) {
            val p = PlayerHub.player
            value = if (p == null) PState() else PState(
                p.currentMediaItem, p.isPlaying, p.currentPosition,
                p.duration.takeIf { it > 0 } ?: 0L, p.shuffleModeEnabled, p.repeatMode, p.currentMediaItemIndex, p.mediaItemCount,
            )
            delay(if (p?.isPlaying == true) (if (fast) 200 else 500) else if (fast) 400 else 1500)
        }
    }
    return st
}

/** Compact player bar shown above the tabs (except on Music, which has its own). */
@Composable
fun GlobalMiniPlayer(visible: Boolean, onOpen: () -> Unit) {
    val ps = rememberHubState()
    AnimatedVisibility(visible && ps.item != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val md = ps.item?.mediaMetadata
        Box(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp)) {
            Column(Modifier.fillMaxWidth().raised(16.dp, 6.dp).clickable(onClick = onOpen)) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ItemArt(ps.item, 38.dp, corner = 8.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(md?.title?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(md?.artist?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { PlayerHub.player?.let { if (it.isPlaying) it.pause() else it.play() } }) {
                        Icon(if (ps.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (ps.playing) "Pause" else "Play", tint = Accent)
                    }
                    IconButton(onClick = { PlayerHub.player?.seekToNext() }) { Icon(Icons.Filled.SkipNext, "Next") }
                }
                if (ps.duration > 0) LinearProgressIndicator(
                    progress = { (ps.position.toFloat() / ps.duration).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp), color = Accent, trackColor = Accent.copy(alpha = 0.12f),
                )
            }
        }
    }
}
