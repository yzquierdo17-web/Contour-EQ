package com.contour.eq.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.contour.eq.data.AppState
import com.contour.eq.data.Repository
import com.contour.eq.player.ContourPlayerService
import com.contour.eq.player.MusicLibrary
import com.contour.eq.service.MediaControl
import com.contour.eq.service.MediaListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

// ---------------------------------------------------------------- artwork

/** Album art thumbnails, cached by album. */
object ArtCache {
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = HashSet<String>()

    fun load(context: Context, songUri: Uri, artUri: Uri, albumKey: Long, px: Int): Bitmap? {
        val key = "$albumKey@$px"
        cache.get(key)?.let { return it }
        if (key in missing) return null
        val b = runCatching {
            if (Build.VERSION.SDK_INT >= 29) context.contentResolver.loadThumbnail(songUri, Size(px, px), null)
            else context.contentResolver.openInputStream(artUri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        if (b == null) missing += key else cache.put(key, b)
        return b
    }
}

@Composable
fun AlbumArt(songUri: Uri?, artUri: Uri?, albumKey: Long, size: Dp, px: Int = 160, corner: Dp = 10.dp, fallback: Bitmap? = null) {
    val context = LocalContext.current
    val img by produceState<ImageBitmap?>(fallback?.asImageBitmap(), songUri, albumKey, px, fallback) {
        value = fallback?.asImageBitmap() ?: if (songUri != null && artUri != null) withContext(Dispatchers.IO) {
            ArtCache.load(context, songUri, artUri, albumKey, px)?.asImageBitmap()
        } else null
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(Accent.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        val i = img
        if (i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Filled.MusicNote, null, tint = Accent.copy(alpha = 0.7f), modifier = Modifier.size(size / 2))
    }
}

/** Art for a media item from Contour Player ("song:<id>"). */
@Composable
fun ItemArt(item: MediaItem?, size: Dp, px: Int = 160, corner: Dp = 10.dp) {
    val context = LocalContext.current
    val song = remember(item?.mediaId) { item?.mediaId?.removePrefix("song:")?.toLongOrNull()?.let { id -> MusicLibrary.cached().firstOrNull { it.id == id } ?: MusicLibrary.byId(context, id) } }
    AlbumArt(song?.uri, song?.artUri, song?.albumId ?: -1, size, px, corner)
}

fun fmtTime(ms: Long): String {
    if (ms <= 0 || ms == C.TIME_UNSET) return "0:00"
    val s = ms / 1000
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

// ---------------------------------------------------------------- controller

/** A media controller connected to Contour Player (starts the player service). */
@Composable
fun rememberPlayerController(): Player? {
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, ContourPlayerService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({ controller = runCatching { future.get() }.getOrNull() }, ContextCompat.getMainExecutor(context))
        onDispose { MediaController.releaseFuture(future); controller = null }
    }
    return controller
}

data class PState(
    val item: MediaItem? = null,
    val playing: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val index: Int = 0,
    val count: Int = 0,
)

@Composable
fun rememberPlayerState(player: Player?): PState {
    val st by produceState(PState(), player) {
        while (player != null) {
            value = PState(
                player.currentMediaItem, player.isPlaying, player.currentPosition,
                player.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
                player.shuffleModeEnabled, player.repeatMode, player.currentMediaItemIndex, player.mediaItemCount,
            )
            delay(if (player.isPlaying) 250 else 600)
        }
    }
    return st
}

// ---------------------------------------------------------------- now playing (EQ tab)

/** What's playing in any app (or Contour Player), with controls and which sound it's using. */
@Composable
fun NowPlayingCard(repo: Repository, state: AppState, profileName: String) {
    val context = LocalContext.current
    val np by repo.nowPlaying.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(MediaListener.hasAccess(context)) }
    var picking by remember { mutableStateOf(false) }
    LifecycleResumeEffectCompat { access = MediaListener.hasAccess(context) }
    val n = np
    if (n == null) {
        if (!access && !state.hideNowPlayingHint) SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.QueueMusic, null, tint = Accent)
                Spacer(Modifier.width(10.dp))
                Text("See and control what's playing in Spotify, YouTube Music and other apps.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                DepthChip("Allow", false, onClick = { context.startActivity(Intent(MediaListener.SETTINGS_ACTION)) })
                DepthChip("Not now", false, onClick = { repo.setLook { it.copy(hideNowPlayingHint = true) } })
            }
        }
        return
    }
    // Contour Player has its own mini player under the tabs; this card is for other apps.
    if (n.isContour) return
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(n.playing) { while (n.playing) { delay(500); tick++ } }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AlbumArt(null, null, -1, 56.dp, fallback = n.art)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(n.title.ifBlank { n.appLabel }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(n.artist, n.appLabel).joinToString(" · "), color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (n.durationMs > 0) {
            val pos = remember(tick, n) { n.positionNow() }
            LinearProgressIndicator(
                progress = { (pos.toFloat() / n.durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(3.dp).clip(RoundedCornerShape(2.dp)),
                color = Accent, trackColor = Accent.copy(alpha = 0.15f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text("${tr("Sound:")} $profileName", color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (state.appProfiles[n.pkg] != null) tr("Change") else "${tr("Own sound for")} ${n.appLabel}",
                    color = Accent, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { picking = true }.padding(vertical = 4.dp),
                )
            }
            IconButton(onClick = { MediaControl.previous(context) }) { Icon(Icons.Filled.SkipPrevious, "Previous") }
            FilledIconButton(onClick = { MediaControl.playPause(context) }) {
                Icon(if (n.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (n.playing) "Pause" else "Play")
            }
            IconButton(onClick = { MediaControl.next(context) }) { Icon(Icons.Filled.SkipNext, "Next") }
        }
    }
    if (picking) {
        ProfilePickerDialog(
            "${tr("Sound for")} ${n.appLabel}", repo.allProfiles(state), state.appProfiles[n.pkg], allowNone = tr("Same as the device"),
            onPick = { id -> repo.assignApp(n.pkg, id); if (id != null) repo.setLook { it.copy(perAppEnabled = true) }; Toaster.show("Saved"); picking = false },
            onDismiss = { picking = false },
        )
    }
}

// ---------------------------------------------------------------- music apps (Devices tab)

data class MusicApp(val pkg: String, val name: String)

val KNOWN_MUSIC_APPS = listOf(
    MusicApp("com.spotify.music", "Spotify"),
    MusicApp("com.google.android.apps.youtube.music", "YouTube Music"),
    MusicApp("com.amazon.mp3", "Amazon Music"),
    MusicApp("com.apple.android.music", "Apple Music"),
    MusicApp("com.aspiro.tidal", "Tidal"),
    MusicApp("deezer.android.app", "Deezer"),
    MusicApp("com.qobuz.music", "Qobuz"),
    MusicApp("com.pandora.android", "Pandora"),
    MusicApp("com.soundcloud.android", "SoundCloud"),
    MusicApp("com.sirius", "SiriusXM"),
    MusicApp("com.iheartradio.android.modules.music", "iHeartRadio"),
    MusicApp("com.anghami", "Anghami"),
    MusicApp("com.napster.android", "Napster"),
    MusicApp("com.google.android.youtube", "YouTube"),
    MusicApp("com.audible.application", "Audible"),
    MusicApp("au.com.shiftyjelly.pocketcasts", "Pocket Casts"),
    MusicApp("com.maxmpz.audioplayer", "Poweramp"),
    MusicApp("com.extreamsd.usbaudioplayerpro", "USB Audio Player PRO"),
    MusicApp("com.neutroncode.mp", "Neutron"),
    MusicApp("in.krosbits.musicolet", "Musicolet"),
)

@Composable
fun MusicAppsCard(repo: Repository, state: AppState) {
    val context = LocalContext.current
    val installed = remember {
        KNOWN_MUSIC_APPS.filter { runCatching { context.packageManager.getApplicationInfo(it.pkg, 0) }.isSuccess }
    }
    var picking by remember { mutableStateOf<MusicApp?>(null) }
    SectionCard {
        IconTitle(Icons.Filled.LibraryMusic, "Music apps",
            info = "Give each streaming app its own sound. It's used while that app is playing, even in the background. Spotify blocks audio capture, so Pro engine effects can't reach it; the EQ, AutoEQ and limiter still apply.")
        if (installed.isEmpty()) {
            Text("No music apps found.", color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
        installed.forEach { app ->
            val icon = remember(app.pkg) {
                runCatching { context.packageManager.getApplicationIcon(app.pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
            }
            Row(
                Modifier.fillMaxWidth().clickable { picking = app }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Image(icon, null, Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)))
                else Icon(Icons.Filled.Apps, null, Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        state.appProfiles[app.pkg]?.let { repo.profile(it, state).name } ?: tr("Same as the device"),
                        color = if (state.appProfiles.containsKey(app.pkg)) Accent else TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = {
                    context.packageManager.getLaunchIntentForPackage(app.pkg)?.let { context.startActivity(it) }
                }) { Text("Open") }
            }
        }
        if (installed.isNotEmpty() && !MediaListener.hasAccess(context)) {
            Text("Tip: allow notification access so Contour knows which app is playing in the background.", color = TextDim, style = MaterialTheme.typography.bodySmall)
            DepthChip("Allow notification access", false, onClick = { context.startActivity(Intent(MediaListener.SETTINGS_ACTION)) })
        }
    }
    picking?.let { app ->
        ProfilePickerDialog(
            "${tr("Sound for")} ${app.name}", repo.allProfiles(state), state.appProfiles[app.pkg], allowNone = tr("Same as the device"),
            onPick = { id -> repo.assignApp(app.pkg, id); if (id != null) repo.setLook { it.copy(perAppEnabled = true) }; Toaster.show("Saved"); picking = null },
            onDismiss = { picking = null },
        )
    }
}
