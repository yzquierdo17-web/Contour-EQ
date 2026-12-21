package com.contour.eq.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.contour.eq.Diagnostics
import com.contour.eq.data.NowPlaying
import com.contour.eq.data.Repository
import com.contour.eq.dsp.IrKernel
import com.contour.eq.dsp.ProPlan
import com.contour.eq.pro.Impulse
import com.contour.eq.ui.MainActivity
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.pow

/** The running player, for Contour's own UI, widget and notification controls (main thread). */
object PlayerHub {
    @Volatile var player: Player? = null
    private val _lyrics = MutableStateFlow<Lyrics?>(null)
    val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()
    internal fun setLyrics(l: Lyrics?) { _lyrics.value = l }

    /** Bit-perfect USB status for the UI: null = off; otherwise a short description or the reason it can't. */
    private val _bitPerfect = MutableStateFlow<BitPerfect?>(null)
    val bitPerfect: StateFlow<BitPerfect?> = _bitPerfect.asStateFlow()
    internal fun setBitPerfect(b: BitPerfect?) { _bitPerfect.value = b }

    data class BitPerfect(val active: Boolean, val text: String)

    fun songItem(s: Song): MediaItem = MediaItem.Builder()
        .setMediaId(s.mediaId)
        .setUri(s.uri)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setAlbumTitle(s.album)
                .setArtworkUri(s.artUri).setIsPlayable(true).setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()
        ).build()
}

/**
 * Contour Player: plays the phone's own music with every Contour effect applied inside the
 * player (no capture, no added delay). Lock screen and notification controls come from the
 * media session; Android Auto browses Songs / Albums / Playlists through the library session.
 */
class ContourPlayerService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private var session: MediaLibraryService.MediaLibrarySession? = null
    private val effects = EffectsAudioProcessor()
    private var replayGain = 1f
    private var irCache: Pair<String, IrKernel?>? = null
    private val trackRate = MutableStateFlow(0)

    override fun onCreate() {
        super.onCreate()
        val repo = Repository.get(this)
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(effects))
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
        }
        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    // let Android's spatial audio (and head tracking, where the headphones have it) take the player's output
                    .setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_AUTO).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        val st = repo.state.value.player
        player.shuffleModeEnabled = st.shuffle
        player.repeatMode = st.repeat
        player.addListener(listener)
        PlayerHub.player = player

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MUSIC)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibraryService.MediaLibrarySession.Builder(this, player, LibraryCallback()).setSessionActivity(open).build()

        // Effects plan follows the same profile, AutoEQ and settings as the rest of Contour.
        scope.launch {
            combine(repo.state, repo.currentDevice, repo.volume, combine(repo.liveInputs, PlayerHub.bitPerfect) { a, b -> a to b }, effects.rate) { s, device, vol, live, rate ->
                val bitPerfect = live.second?.active == true
                if (rate == 0 || !s.enabled || !s.player.effects || !com.contour.eq.billing.Pro.active || bitPerfect) ProPlan.PASS
                else {
                    val profile = repo.withBoost(repo.withFinder(repo.activeProfile(s, device)), s)
                    ProPlan.build(profile, repo.correctionFor(device, s), vol, s.pro, rate.toDouble(), irKernel(s.pro, rate))
                }
            }.collect { effects.use(it) }
        }
        // Fades and ReplayGain both act on the player's volume.
        scope.launch {
            while (true) {
                applyVolume()
                delay(100)
            }
        }
        scope.launch {
            repo.sleepEndOfSong.collect { player.pauseAtEndOfMediaItems = it }
        }
        // Bit-perfect USB: follows the setting, the output device and each track's sample rate.
        scope.launch {
            combine(repo.state, repo.currentDevice, trackRate) { s, _, rate -> s.player.bitPerfect to rate }
                .collect { (on, rate) -> BitPerfectUsb.apply(this@ContourPlayerService, on, rate) }
        }
        // Keep the state, now-playing card and widget up to date while playing.
        scope.launch {
            while (true) {
                publish()
                delay(if (player.isPlaying) 1000 else 3000)
            }
        }
    }

    private fun irKernel(s: com.contour.eq.data.ProSettings, rate: Int): IrKernel? {
        val name = s.irName ?: return null
        val f = Impulse.file(this)
        val key = "$name|${f.lastModified()}|$rate"
        irCache?.let { if (it.first == key) return it.second }
        val k = runCatching { Impulse.kernel(f, name, rate.toDouble()) }.getOrNull()
        irCache = key to k
        return k
    }

    private fun applyVolume() {
        val fadeMs = Repository.get(this).state.value.player.fadeSeconds * 1000L
        var v = replayGain
        if (fadeMs > 0 && player.isPlaying) {
            val pos = player.currentPosition
            val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            val fin = (pos.toFloat() / fadeMs).coerceIn(0f, 1f)
            val fout = if (dur > fadeMs * 2) ((dur - pos).toFloat() / fadeMs).coerceIn(0f, 1f) else 1f
            v *= minOf(fin, fout)
        }
        if (kotlin.math.abs(player.volume - v) > 0.005f) player.volume = v
    }

    private fun publish() {
        val repo = Repository.get(this)
        val item = player.currentMediaItem
        // Only step the system EQ aside when the player is applying the effects itself (Pro).
        repo.setPlayerActive(player.isPlaying && repo.state.value.player.effects && com.contour.eq.billing.Pro.active)
        if (item == null) { repo.onContourPlaying(null); return }
        val md = item.mediaMetadata
        repo.onContourPlaying(
            NowPlaying(
                pkg = packageName, appLabel = "Contour Player",
                title = md.title?.toString() ?: "", artist = md.artist?.toString(), album = md.albumTitle?.toString(),
                art = null, playing = player.isPlaying,
                positionMs = player.currentPosition, durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
                measuredAt = SystemClock.elapsedRealtime(), isContour = true,
            )
        )
        com.contour.eq.service.NowPlayingWidget.updateAll(this)
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = publish()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            replayGain = 1f
            val song = mediaItem?.mediaId?.removePrefix("song:")?.toLongOrNull()?.let { MusicLibrary.byId(this@ContourPlayerService, it) }
            PlayerHub.setLyrics(null)
            scope.launch(Dispatchers.IO) { Lyrics.fromFile(song?.path)?.let { PlayerHub.setLyrics(it) } }
            publish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                Repository.get(this@ContourPlayerService).setSleepEndOfSong(false)
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val repo = Repository.get(this@ContourPlayerService)
            tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.let { g ->
                (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { i -> g.getTrackFormat(i).sampleRate.takeIf { it > 0 }?.let { trackRate.value = it } }
            }
            val metas = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                .flatMap { g -> (0 until g.length).mapNotNull { g.getTrackFormat(it).metadata } }
            replayGain = if (repo.state.value.player.replayGain) metas.firstNotNullOfOrNull { replayGainOf(it) }?.let { db ->
                10f.pow(db / 20f).coerceAtMost(1f) // never louder than the file: no clipping
            } ?: 1f else 1f
            if (PlayerHub.lyrics.value == null) metas.firstNotNullOfOrNull { embeddedLyrics(it) }?.let { PlayerHub.setLyrics(it) }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            Repository.get(this@ContourPlayerService).setLook { it.copy(player = it.player.copy(shuffle = shuffleModeEnabled)) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            Repository.get(this@ContourPlayerService).setLook { it.copy(player = it.player.copy(repeat = repeatMode)) }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            Diagnostics.nonFatal(this@ContourPlayerService, "player", error)
            if (player.hasNextMediaItem()) { player.seekToNextMediaItem(); player.prepare(); player.play() }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibraryService.MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        BitPerfectUsb.apply(this, false, 0)
        scope.cancel()
        Repository.get(this).apply { setPlayerActive(false); onContourPlaying(null) }
        PlayerHub.player = null
        session?.release()
        player.release()
        super.onDestroy()
    }

    /** Browse tree for Android Auto and other media browsers. */
    private inner class LibraryCallback : MediaLibraryService.MediaLibrarySession.Callback {
        private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()

        override fun onGetLibraryRoot(session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, params: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, "Contour Player"), params))

        override fun onGetChildren(
            session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
            page: Int, pageSize: Int, params: MediaLibraryService.LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val ctx = this@ContourPlayerService
            val songs = MusicLibrary.load(ctx)
            val items: List<MediaItem> = when {
                parentId == ROOT -> listOf(folder(SONGS, "Songs"), folder(ALBUMS, "Albums"), folder(PLAYLISTS, "Playlists"))
                parentId == SONGS -> songs.take(1500).map { PlayerHub.songItem(it) }
                parentId == ALBUMS -> MusicLibrary.albums(songs).map { folder("album:${it.id}", it.name) }
                parentId.startsWith("album:") -> MusicLibrary.albums(songs).firstOrNull { "album:${it.id}" == parentId }?.songs?.map { PlayerHub.songItem(it) } ?: emptyList()
                parentId == PLAYLISTS -> Repository.get(ctx).state.value.playlists.map { folder("pl:${it.id}", it.name) }
                parentId.startsWith("pl:") -> Repository.get(ctx).state.value.playlists.firstOrNull { "pl:${it.id}" == parentId }
                    ?.songs?.mapNotNull { id -> songs.firstOrNull { it.id == id } }?.map { PlayerHub.songItem(it) } ?: emptyList()
                else -> emptyList()
            }
            val from = (page * pageSize).coerceAtMost(items.size)
            val to = if (pageSize <= 0) items.size else (from + pageSize).coerceAtMost(items.size)
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items.subList(from, to)), params))
        }

        /** Items from controllers arrive without their URI: look each song up again. */
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val ctx = this@ContourPlayerService
            val resolved = mediaItems.mapNotNull { item ->
                item.mediaId.removePrefix("song:").toLongOrNull()?.let { MusicLibrary.byId(ctx, it) }?.let { PlayerHub.songItem(it) }
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }
    }

    companion object {
        private const val ROOT = "root"
        private const val SONGS = "songs"
        private const val ALBUMS = "albums"
        private const val PLAYLISTS = "playlists"

        /** dB from REPLAYGAIN_TRACK_GAIN (ID3 TXXX or Vorbis comment), e.g. "-6.48 dB". */
        fun replayGainOf(m: Metadata): Float? {
            for (i in 0 until m.length()) {
                val value = when (val e = m.get(i)) {
                    is TextInformationFrame -> e.description?.takeIf { it.equals("REPLAYGAIN_TRACK_GAIN", true) }?.let { e.values.firstOrNull() }
                    is VorbisComment -> e.value.takeIf { e.key.equals("REPLAYGAIN_TRACK_GAIN", true) }
                    else -> null
                } ?: continue
                return parseGain(value)
            }
            return null
        }

        fun parseGain(s: String): Float? = Regex("""[-+]?\d+(\.\d+)?""").find(s)?.value?.toFloatOrNull()

        fun embeddedLyrics(m: Metadata): Lyrics? {
            for (i in 0 until m.length()) {
                val text = when (val e = m.get(i)) {
                    is VorbisComment -> e.value.takeIf { e.key.equals("LYRICS", true) || e.key.equals("UNSYNCEDLYRICS", true) }
                    is TextInformationFrame -> e.description?.takeIf { it.equals("LYRICS", true) }?.let { e.values.firstOrNull() }
                    else -> null
                } ?: continue
                Lyrics.parse(text)?.let { return it }
            }
            return null
        }
    }
}
