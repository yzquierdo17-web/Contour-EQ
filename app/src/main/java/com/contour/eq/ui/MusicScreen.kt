package com.contour.eq.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.contour.eq.data.AppState
import com.contour.eq.data.Playlist
import com.contour.eq.data.Repository
import com.contour.eq.player.MusicLibrary
import com.contour.eq.player.PlayerHub
import com.contour.eq.player.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class Section(val label: String) { SONGS("Songs"), ALBUMS("Albums"), ARTISTS("Artists"), FOLDERS("Folders"), PLAYLISTS("Playlists") }

/** An opened album / artist / folder / playlist. */
private data class Group(val title: String, val songs: List<Song>, val playlistId: String? = null)

@Composable
fun MusicScreen(repo: Repository, state: AppState) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(MusicLibrary.hasPermission(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            SectionCard {
                IconTitle(Icons.Filled.LibraryMusic, "Contour Player")
                Text(
                    "Plays the music saved on your phone, with every Contour effect built in: no Pro engine needed, no delay.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = { ask.launch(MusicLibrary.permission) }) { Text("Allow access to your music") }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Streaming apps (Spotify, YouTube Music, Amazon Music) can't play inside other apps. Control them from the EQ tab and give each its own sound under Devices → Music apps.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        return
    }

    val player = rememberPlayerController()
    val ps = rememberPlayerState(player)
    var reload by remember { mutableIntStateOf(0) }
    val songs by produceState(MusicLibrary.cached(), reload) {
        value = withContext(Dispatchers.IO) { MusicLibrary.load(context, refresh = reload > 0 || MusicLibrary.cached().isEmpty()) }
    }
    var section by rememberSaveable { mutableStateOf(Section.SONGS) }
    var query by rememberSaveable { mutableStateOf("") }
    var open by remember { mutableStateOf<Group?>(null) }
    var addTo by remember { mutableStateOf<Song?>(null) }
    var newPlaylist by remember { mutableStateOf(false) }

    fun play(list: List<Song>, start: Int, shuffle: Boolean = false) {
        val p = player ?: return
        p.shuffleModeEnabled = shuffle
        p.setMediaItems(list.map { PlayerHub.songItem(it) }, if (shuffle) (list.indices).random() else start, 0)
        p.prepare(); p.play()
    }

    val menu: @Composable (Song) -> Unit = { s -> SongMenu(s, open?.playlistId, player, onAddToPlaylist = { addTo = s }, onRemove = { pid ->
        repo.setLook { st -> st.copy(playlists = st.playlists.map { if (it.id == pid) it.copy(songs = it.songs - s.id) else it }) }
        open = open?.let { g -> g.copy(songs = g.songs.filterNot { it.id == s.id }) }
    }) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp)) {
            if (open == null) {
                OutlinedTextField(
                    query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search your music") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                )
                Row(Modifier.chipScroll().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Section.entries.forEach { s -> DepthChip(s.label, section == s && query.isBlank(), onClick = { section = s; query = "" }) }
                }
            } else {
                val g = open!!
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                    IconButton(onClick = { open = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Column(Modifier.weight(1f)) {
                        Text(g.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${g.songs.size} ${tr("songs")}", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { play(g.songs, 0, shuffle = true) }, enabled = g.songs.isNotEmpty()) { Icon(Icons.Filled.Shuffle, "Shuffle") }
                    FilledIconButton(onClick = { play(g.songs, 0) }, enabled = g.songs.isNotEmpty()) { Icon(Icons.Filled.PlayArrow, "Play all") }
                    if (g.playlistId != null) IconButton(onClick = {
                        repo.setLook { st -> st.copy(playlists = st.playlists.filterNot { it.id == g.playlistId }) }; open = null
                    }) { Icon(Icons.Filled.Delete, "Delete playlist") }
                }
            }
        }

        Box(Modifier.weight(1f)) {
            val g = open
            when {
                songs.isEmpty() -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No music found on this phone.", color = TextDim, textAlign = TextAlign.Center)
                    TextButton(onClick = { reload++ }) { Text("Refresh") }
                }
                g != null -> SongList(g.songs, ps.item?.mediaId, { i -> play(g.songs, i) }, menu)
                query.isNotBlank() -> { val r = MusicLibrary.search(songs, query); SongList(r, ps.item?.mediaId, { i -> play(r, i) }, menu) }
                section == Section.SONGS -> SongList(songs, ps.item?.mediaId, { i -> play(songs, i) }, menu, header = {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DepthChip("Shuffle all", false, onClick = { play(songs, 0, shuffle = true) })
                        DepthChip("Recently added", false, onClick = { open = Group(tr("Recently added"), songs.sortedByDescending { it.dateAdded }.take(100)) })
                    }
                })
                section == Section.ALBUMS -> GroupList(MusicLibrary.albums(songs).map { Triple(it.name, it.artist, it.songs) }) { t, l -> open = Group(t, l) }
                section == Section.ARTISTS -> GroupList(MusicLibrary.artists(songs).map { Triple(it.first, "${it.second.size} ${tr("songs")}", it.second) }) { t, l -> open = Group(t, l) }
                section == Section.FOLDERS -> GroupList(MusicLibrary.folders(songs).map { Triple(it.first, "${it.second.size} ${tr("songs")}", it.second) }) { t, l -> open = Group(t, l) }
                else -> Column(Modifier.fillMaxSize()) {
                    TextButton(onClick = { newPlaylist = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("New playlist")
                    }
                    if (state.playlists.isEmpty()) Text("Make a playlist, then add songs with ⋮ → Add to playlist.", color = TextDim, modifier = Modifier.padding(16.dp))
                    GroupList(state.playlists.map { pl -> Triple(pl.name, "${pl.songs.size} ${tr("songs")}", pl.songs.mapNotNull { id -> songs.firstOrNull { it.id == id } }) }) { t, l ->
                        open = Group(t, l, state.playlists.firstOrNull { it.name == t }?.id)
                    }
                }
            }
        }

        if (ps.item != null) MiniPlayer(ps, player) { MusicUi.openFull.value = true }
    }

    addTo?.let { song ->
        AddToPlaylistDialog(state.playlists, onPick = { pl ->
            repo.setLook { st -> st.copy(playlists = st.playlists.map { if (it.id == pl.id && song.id !in it.songs) it.copy(songs = it.songs + song.id) else it }) }
            Toaster.showRaw("${tr("Added to")} ${pl.name}")
            addTo = null
        }, onNew = { addTo = null; newPlaylist = true }, onDismiss = { addTo = null })
    }
    if (newPlaylist) NameDialog("New playlist", "") { name ->
        if (!name.isNullOrBlank()) { repo.setLook { st -> st.copy(playlists = st.playlists + Playlist(UUID.randomUUID().toString(), name.trim())) }; Toaster.show("Playlist created") }
        newPlaylist = false
    }
}

@Composable
private fun SongList(
    songs: List<Song>, currentId: String?, onPlay: (Int) -> Unit, menu: @Composable (Song) -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    LazyColumn(state = rememberLazyListState(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        if (header != null) item(key = "header") { header() }
        items(songs.size, key = { songs[it].id }) { i ->
            val s = songs[i]
            val current = s.mediaId == currentId
            Row(Modifier.fillMaxWidth().clickable { onPlay(i) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AlbumArt(s.uri, s.artUri, s.albumId, 46.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (current) Accent else MaterialTheme.colorScheme.onSurface, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
                    Text("${s.artist} · ${fmtTime(s.durationMs)}", color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                menu(s)
            }
        }
    }
}

@Composable
private fun GroupList(groups: List<Triple<String, String, List<Song>>>, onOpen: (String, List<Song>) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        items(groups, key = { it.first + it.second }) { (title, sub, list) ->
            val first = list.firstOrNull()
            Row(Modifier.fillMaxWidth().clickable { onOpen(title, list) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AlbumArt(first?.uri, first?.artUri, first?.albumId ?: -1, 52.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(sub, color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                Icon(Icons.Filled.ChevronRight, null, tint = TextDim)
            }
        }
    }
}

@Composable
private fun SongMenu(s: Song, playlistId: String?, player: Player?, onAddToPlaylist: () -> Unit, onRemove: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "More") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Play next") }, onClick = {
                open = false
                player?.let { p -> if (p.mediaItemCount == 0) { p.setMediaItem(PlayerHub.songItem(s)); p.prepare() } else p.addMediaItem(p.currentMediaItemIndex + 1, PlayerHub.songItem(s)) }
                Toaster.show("Plays next")
            })
            DropdownMenuItem(text = { Text("Add to queue") }, onClick = {
                open = false
                player?.let { p -> p.addMediaItem(PlayerHub.songItem(s)); if (p.mediaItemCount == 1) p.prepare() }
                Toaster.show("Added to queue")
            })
            DropdownMenuItem(text = { Text("Add to playlist…") }, onClick = { open = false; onAddToPlaylist() })
            if (playlistId != null) DropdownMenuItem(text = { Text("Remove from playlist") }, onClick = { open = false; onRemove(playlistId) })
        }
    }
}

@Composable
private fun MiniPlayer(ps: PState, player: Player?, onOpen: () -> Unit) {
    val md = ps.item?.mediaMetadata
    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.fillMaxWidth().raised(16.dp, 6.dp).clickable(onClick = onOpen)) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ItemArt(ps.item, 44.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(md?.title?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(md?.artist?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { player?.let { if (it.isPlaying) it.pause() else it.play() } }) {
                    Icon(if (ps.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (ps.playing) "Pause" else "Play", tint = Accent)
                }
                IconButton(onClick = { player?.seekToNext() }) { Icon(Icons.Filled.SkipNext, "Next") }
            }
            if (ps.duration > 0) LinearProgressIndicator(
                progress = { (ps.position.toFloat() / ps.duration).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp), color = Accent, trackColor = Accent.copy(alpha = 0.12f),
            )
        }
    }
}

/** Full-screen player, drawn over the whole app (opened from any mini player). */
@Composable
fun FullPlayerOverlay(repo: Repository, state: AppState, onClose: () -> Unit) {
    val player = PlayerHub.player ?: run { LaunchedEffect(Unit) { onClose() }; return }
    val ps = rememberHubState(fast = true)
    androidx.activity.compose.BackHandler(onBack = onClose)
    FullPlayer(repo, state, player, ps, onClose)
}

@Composable
private fun FullPlayer(repo: Repository, state: AppState, player: Player, ps: PState, onClose: () -> Unit) {
    val lyrics by PlayerHub.lyrics.collectAsStateWithLifecycle()
    val sleepEnd by repo.sleepEndOfSong.collectAsStateWithLifecycle()
    val sleepUntil by repo.sleepUntil.collectAsStateWithLifecycle()
    val device by repo.currentDevice.collectAsStateWithLifecycle()
    var view by remember { mutableIntStateOf(0) } // 0 art, 1 lyrics, 2 queue
    var dragging by remember { mutableStateOf<Float?>(null) }
    val md = ps.item?.mediaMetadata
    run {
        Surface(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }, color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize()
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Accent.copy(alpha = 0.16f), androidx.compose.ui.graphics.Color.Transparent), endY = 900f))
                    .systemBarsPadding().padding(horizontal = 20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.KeyboardArrowDown, "Close") }
                    Text("Contour Player", modifier = Modifier.weight(1f), textAlign = TextAlign.Center, color = TextDim, style = MaterialTheme.typography.labelLarge)
                    IconButton(onClick = { view = if (view == 2) 0 else 2 }) { Icon(Icons.Filled.QueueMusic, "Queue", tint = if (view == 2) Accent else MaterialTheme.colorScheme.onSurface) }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    when (view) {
                        1 -> LyricsView(lyrics, ps.position)
                        2 -> QueueView(player, ps)
                        else -> ItemArt(ps.item, minOf(maxWidth, maxHeight, 360.dp), px = 900, corner = 22.dp) // art shrinks to fit small screens
                    }
                }
                Text(md?.title?.toString() ?: "", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(md?.artist, md?.albumTitle).joinToString(" · "), color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Slider(
                    value = dragging ?: (if (ps.duration > 0) ps.position.toFloat() / ps.duration else 0f),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { player.seekTo((it * ps.duration).toLong()) }; dragging = null },
                )
                Row { Text(fmtTime(dragging?.let { (it * ps.duration).toLong() } ?: ps.position), color = TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.weight(1f)); Text(fmtTime(ps.duration), color = TextDim, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { player.shuffleModeEnabled = !ps.shuffle }) { Icon(Icons.Filled.Shuffle, "Shuffle", tint = if (ps.shuffle) Accent else TextDim) }
                    IconButton(onClick = { player.seekToPrevious() }) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp)) }
                    FilledIconButton(onClick = { if (ps.playing) player.pause() else player.play() }, modifier = Modifier.size(68.dp)) {
                        Icon(if (ps.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (ps.playing) "Pause" else "Play", Modifier.size(38.dp))
                    }
                    IconButton(onClick = { player.seekToNext() }) { Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp)) }
                    IconButton(onClick = { player.repeatMode = (ps.repeat + 1) % 3 }) {
                        Icon(if (ps.repeat == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Repeat", tint = if (ps.repeat != 0) Accent else TextDim)
                    }
                }
                Row(Modifier.chipScroll().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DepthChip("Lyrics", view == 1, onClick = { view = if (view == 1) 0 else 1 })
                    DepthChip(if (sleepEnd) "Stops after this song" else if (sleepUntil != null) "Sleep timer on" else "Sleep", sleepEnd || sleepUntil != null, onClick = {
                        when {
                            sleepEnd || sleepUntil != null -> { repo.setSleepEndOfSong(false); repo.cancelSleep() }
                            else -> repo.setSleepEndOfSong(true)
                        }
                    })
                    if (!sleepEnd && sleepUntil == null) listOf(15, 30, 60).forEach { m -> DepthChip("$m min", false, onClick = { repo.startSleep(m) }) }
                }
                val profile = repo.activeProfile(state, device).name
                val bp by PlayerHub.bitPerfect.collectAsStateWithLifecycle()
                bp?.let { Text(if (it.active) "${it.text} · ${tr("effects off")}" else it.text, color = if (it.active) Accent else Warn, style = MaterialTheme.typography.bodySmall) }
                Text(
                    if (state.player.effects && state.enabled && com.contour.eq.billing.Pro.active) "${tr("Sound:")} $profile · ${tr("effects run inside the player")}"
                    else if (!com.contour.eq.billing.Pro.active) "${tr("Sound:")} $profile · ${tr("system EQ")}" else tr("Effects off in the player"),
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.chipScroll().padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val proOn by com.contour.eq.billing.Pro.unlocked.collectAsStateWithLifecycle()
                    var proSheet by remember { mutableStateOf(false) }
                    DepthChip(if (proOn) "Effects" else "Effects · Pro", state.player.effects && proOn, onClick = {
                        if (!proOn) proSheet = true else repo.setLook { it.copy(player = it.player.copy(effects = !it.player.effects)) }
                    })
                    if (proSheet) ProSheet { proSheet = false }
                    DepthChip("Bit-perfect USB", state.player.bitPerfect, onClick = { repo.setLook { it.copy(player = it.player.copy(bitPerfect = !it.player.bitPerfect)) } })
                    DepthChip("Volume match", state.player.replayGain, onClick = { repo.setLook { it.copy(player = it.player.copy(replayGain = !it.player.replayGain)) } })
                    listOf(0, 3, 6, 10).forEach { f ->
                        DepthChip(if (f == 0) "No fade" else "Fade ${f}s", state.player.fadeSeconds == f, onClick = { repo.setLook { it.copy(player = it.player.copy(fadeSeconds = f)) } })
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsView(lyrics: com.contour.eq.player.Lyrics?, position: Long) {
    if (lyrics == null) {
        Text(
            "No lyrics for this song. Put a .lrc file with the same name next to the song, or use files with embedded lyrics.",
            color = TextDim, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp),
        )
        return
    }
    val current = lyrics.lineAt(position)
    val list = rememberLazyListState()
    LaunchedEffect(current) { if (current > 2) list.animateScrollToItem(current - 2) }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 24.dp)) {
        items(lyrics.lines.size) { i ->
            Text(
                lyrics.lines[i].second.ifBlank { "♪" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal,
                color = if (i == current) Accent else if (lyrics.synced) TextDim else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun QueueView(player: Player, ps: PState) {
    val items = remember(ps.count, ps.index, ps.item) { (0 until ps.count).map { player.getMediaItemAt(it) } }
    LazyColumn(Modifier.fillMaxSize()) {
        items(items.size) { i ->
            val md = items[i].mediaMetadata
            Row(Modifier.fillMaxWidth().clickable { player.seekTo(i, 0) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", color = TextDim, modifier = Modifier.width(32.dp))
                Column(Modifier.weight(1f)) {
                    Text(md.title?.toString() ?: "", color = if (i == ps.index) Accent else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(md.artist?.toString() ?: "", color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (i != ps.index) IconButton(onClick = { player.removeMediaItem(i) }) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
    }
}

@Composable
private fun AddToPlaylistDialog(playlists: List<Playlist>, onPick: (Playlist) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to playlist") },
        text = {
            Column {
                playlists.forEach { pl ->
                    Text(pl.name, modifier = Modifier.fillMaxWidth().clickable { onPick(pl) }.padding(vertical = 12.dp))
                }
                TextButton(onClick = onNew) { Text("New playlist") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String?) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("Name") }) },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}
