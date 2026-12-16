package com.contour.eq.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import com.contour.eq.data.Library
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.QrCode2
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.contour.eq.data.AppState
import com.contour.eq.data.EqProfile
import com.contour.eq.data.OutputDevice
import com.contour.eq.data.Repository
import com.contour.eq.data.AutoEqCatalog
import com.contour.eq.dsp.AutoEqParser
import kotlinx.coroutines.launch

@Composable
fun ProfilesScreen(repo: Repository, state: AppState, active: EqProfile, device: OutputDevice) {
    val context = LocalContext.current
    var importText by remember { mutableStateOf<String?>(null) }
    var importName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<EqProfile?>(null) }
    var searching by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Library.ALL) }
    var blindTest by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf<EqProfile?>(null) }
    var foldering by remember { mutableStateOf<EqProfile?>(null) }

    // ---- drag to reorder (only when showing everything, unfiltered) ----
    val listState = rememberLazyListState()
    val reorderable = filter == Library.ALL && query.isBlank()
    val baseOrder = remember(state.profiles, state.profileOrder) { Library.ordered(repo.allProfiles(state), state.profileOrder).map { it.id } }
    val order = remember(baseOrder) { mutableStateListOf<String>().apply { addAll(baseOrder) } }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val byId = repo.allProfiles(state).associateBy { it.id }
    val visible = Library.filter(order.mapNotNull { byId[it] }, query, filter, state.favorites, state.folders)
    fun onDrag(dy: Float) {
        val id = draggingId ?: return
        dragOffset += dy
        val items = listState.layoutInfo.visibleItemsInfo
        val me = items.firstOrNull { it.key == id } ?: return
        val mid = me.offset + dragOffset + me.size / 2
        val target = items.firstOrNull { info ->
            val k = info.key as? String
            k != null && k != id && k in order && mid.toInt() in info.offset..(info.offset + info.size)
        } ?: return
        val moved = Library.move(order.toList(), id, target.key as String)
        order.clear(); order.addAll(moved)
        dragOffset += (me.offset - target.offset)
    }
    fun commitOrder() {
        if (draggingId != null) repo.setLook { it.copy(profileOrder = order.toList()) }
        draggingId = null; dragOffset = 0f
    }
    var sharing by remember { mutableStateOf<EqProfile?>(null) }
    var importShared by remember { mutableStateOf<String?>(null) }
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { importShared = it } }
    var backupMsg by remember { mutableStateOf<String?>(null) }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) backupMsg = try {
            context.contentResolver.openOutputStream(uri)?.use { it.write(repo.exportJson().toByteArray()) }
            "Backup saved"
        } catch (e: Exception) { "Couldn't save the backup" }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) backupMsg = try {
            repo.importJson(readText(context, uri))
            "Restored all profiles and settings"
        } catch (e: Exception) { "That file isn't a Contour EQ backup" }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            importText = readText(context, uri)
            importName = uri.lastPathSegment?.substringAfterLast('/')
                ?.removeSuffix(".txt")?.removeSuffix(" ParametricEQ")?.removeSuffix(" GraphicEQ").orEmpty()
        }
    }

    LazyColumn(state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard {
                IconTitle(Icons.Filled.Headphones, "AutoEQ")
                Text(
                    "Search your headphones to correct their sound on ${device.name}. Your profile keeps playing on top. You can also import AutoEQ text as its own profile.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = { searching = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Search, null); Spacer(Modifier.width(6.dp)); Text("Search 8,800+ headphones")
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { importText = ""; importName = "" }, Modifier.weight(1f)) {
                        Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(4.dp)); Text("Paste")
                    }
                    OutlinedButton(onClick = { fileLauncher.launch("text/*") }, Modifier.weight(1f)) {
                        Icon(Icons.Filled.FileOpen, null); Spacer(Modifier.width(4.dp)); Text("File")
                    }
                }
            }
        }
        item {
            SectionCard {
                IconTitle(Icons.Filled.Backup, "Backup")
                Text(
                    "Save every profile, device and app assignment to a file, or restore one (replaces what's here).",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { backupLauncher.launch("contour-eq-backup.json") }, Modifier.weight(1f)) { Text("Back up") }
                    OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }, Modifier.weight(1f)) { Text("Restore") }
                }
                backupMsg?.let { Text(it, color = Accent, style = MaterialTheme.typography.bodySmall) }
            }
        }
        item {
            SectionCard {
                IconTitle(Icons.Filled.QrCode2, "Shared profiles")
                Text(
                    "Got a profile from a friend? Scan their QR code or paste the link. To share yours, use ⋮ → Share on any profile.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        scanLauncher.launch(
                            ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("Scan a Contour EQ code").setBeepEnabled(false).setOrientationLocked(true)
                        )
                    }, Modifier.weight(1f)) { Text("Scan QR") }
                    OutlinedButton(onClick = {
                        val clip = (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                            .primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        importShared = clip
                    }, Modifier.weight(1f)) { Text("Paste link") }
                }
            }
        }
        // ---- library header: search, filters, blind test ----
        item(key = "library-header") {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Your sounds", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    DepthChip("Blind A/B test", false, onClick = { blindTest = true })
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search profiles") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                )
                Row(
                    Modifier.fillMaxWidth().chipScroll().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    (listOf(Library.ALL to "All", Library.FAVORITES to "★ Favorites", Library.CUSTOM to "Mine", Library.AUTOEQ to "AutoEQ", Library.BUILT_IN to "Built-in") +
                        Library.folderNames(state.folders).map { Library.FOLDER_PREFIX + it to it }).forEach { (id, label) ->
                        DepthChip(label, filter == id, onClick = { filter = id })
                    }
                }
                Text(
                    if (reorderable) "Tap to use on ${device.name} · hold ≡ and drag to reorder"
                    else "Tap to use on ${device.name}",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        if (visible.isEmpty()) {
            item(key = "library-empty") {
                Text("Nothing here yet.", color = TextDim, modifier = Modifier.padding(8.dp))
            }
        }
        items(visible, key = { it.id }) { p ->
            val dragging = p.id == draggingId
            ProfileRow(
                p, isActive = p.id == active.id,
                favorite = p.id in state.favorites,
                folder = state.folders[p.id],
                reorderable = reorderable,
                modifier = Modifier
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer {
                        if (dragging) { translationY = dragOffset; scaleX = 1.02f; scaleY = 1.02f }
                    },
                dragHandle = Modifier.pointerInput(p.id) {
                    detectDragGestures(
                        onDragStart = { draggingId = p.id; dragOffset = 0f },
                        onDragEnd = { commitOrder() },
                        onDragCancel = { commitOrder() },
                    ) { change, amount -> change.consume(); onDrag(amount.y) }
                },
                onUse = { repo.assignDevice(device.key, p.id) },
                onFavorite = { repo.setLook { s -> s.copy(favorites = if (p.id in s.favorites) s.favorites - p.id else s.favorites + p.id) } },
                onFolder = { foldering = p },
                onDuplicate = { repo.duplicate(p.id); Toaster.show("Copy added") },
                onRename = { renaming = p },
                onDelete = {
                    val removed = p
                    val assignedTo = state.deviceProfiles.filterValues { it == p.id }.keys
                    repo.delete(p.id)
                    Toaster.withUndo("${tr("Deleted")} ${removed.name}") { repo.restoreProfile(removed, assignedTo) }
                },
                onShareLink = { sharing = p },
                onShare = { exporting = p },
            )
        }
        item(key = "sync") { ProGate("Sync with another phone", Icons.Filled.Sync, "Keep profiles the same on two phones over Wi-Fi.") { SyncCard(repo) } }
        item(key = "about") { AboutCard() }
        item(key = "help") {
            SectionCard {
                IconTitle(Icons.Filled.BugReport, "Help and feedback")
                Text(
                    "Something not working? Send a report with your phone model and the app's log (nothing personal), or describe it on GitHub.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DepthChip("Send report", false, onClick = {
                        com.contour.eq.Diagnostics.share(context, com.contour.eq.Diagnostics.report(context))
                    })
                    DepthChip("Open GitHub", false, onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/yzquierdo17-web/Contour-EQ/issues")))
                    })
                }
            }
        }
    }

    if (blindTest) BlindTestDialog(repo) { blindTest = false }
    exporting?.let { p -> ExportDialog(p) { exporting = null } }
    foldering?.let { p ->
        FolderDialog(
            current = state.folders[p.id], existing = Library.folderNames(state.folders),
            onSet = { name ->
                repo.setLook { s -> s.copy(folders = if (name.isNullOrBlank()) s.folders - p.id else s.folders + (p.id to name.trim())) }
                foldering = null
            },
            onDismiss = { foldering = null },
        )
    }

    importText?.let { text ->
        ImportDialog(
            initialText = text, initialName = importName,
            onImport = { name, body ->
                try {
                    val profile = AutoEqParser.parse(body, name)
                    repo.addProfile(profile, assignToCurrent = true)
                    importText = null
                    null
                } catch (e: AutoEqParser.ParseException) {
                    e.message
                }
            },
            onDismiss = { importText = null },
        )
    }

    sharing?.let { ShareProfileDialog(it) { sharing = null } }
    importShared?.let { ImportSharedDialog(it, repo) { importShared = null } }

    if (searching) {
        AutoEqSearchDialog(
            initialQuery = device.name.takeIf { device.kind == com.contour.eq.data.OutputKind.BLUETOOTH }.orEmpty(),
            onPicked = { c -> repo.setCorrection(device.key, c); searching = false },
            onDismiss = { searching = false },
        )
    }

    renaming?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename profile") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { repo.rename(p.id, name.trim().ifEmpty { p.name }); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProfileRow(
    p: EqProfile, isActive: Boolean, favorite: Boolean, folder: String?, reorderable: Boolean,
    modifier: Modifier, dragHandle: Modifier,
    onUse: () -> Unit, onFavorite: () -> Unit, onFolder: () -> Unit,
    onDuplicate: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, onShare: () -> Unit,
    onShareLink: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth()
            .then(if (isActive) Modifier.sunken(18.dp).border(1.dp, Accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp)) else Modifier.raised(18.dp, 8.dp))
            .clickable(onClick = onUse),
    ) {
        Row(Modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (reorderable) {
                Icon(Icons.Filled.DragHandle, "Hold and drag to reorder", tint = TextDim, modifier = dragHandle.padding(8.dp).size(20.dp))
            } else Spacer(Modifier.width(10.dp))
            Sparkline(p)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal, color = if (isActive) Accent else MaterialTheme.colorScheme.onSurface)
                Text(
                    listOfNotNull(if (p.builtIn) "Built-in" else "Custom", folder, if (isActive) "active" else null).joinToString(" · "),
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
            IconButton(onClick = onFavorite) {
                Icon(if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder, if (favorite) "Unfavorite" else "Favorite", tint = if (favorite) Warn else TextDim)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Share (QR / link)") }, onClick = { menu = false; onShareLink() })
                    DropdownMenuItem(text = { Text("Export to other apps…") }, onClick = { menu = false; onShare() })
                    DropdownMenuItem(text = { Text("Move to folder…") }, onClick = { menu = false; onFolder() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; onDuplicate() })
                    if (!p.builtIn) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                    }
                }
            }
        }
    }
}

/** Export in the format another app understands. */
@Composable
private fun ExportDialog(p: EqProfile, onDismiss: () -> Unit) {
    val context = LocalContext.current
    fun send(subject: String, text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(i, "Export ${p.name}"))
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export ${p.name}") },
        text = {
            Column {
                listOf(
                    Triple("Equalizer APO / PEACE", "Parametric filters (Windows, also AutoEQ ParametricEQ.txt)") { send("${p.name} ParametricEQ", AutoEqParser.export(p)) },
                    Triple("Wavelet / JamesDSP", "GraphicEQ curve (any app that imports AutoEQ GraphicEQ)") { send("${p.name} GraphicEQ", AutoEqParser.exportGraphicEq(p)) },
                    Triple("Spreadsheet (CSV)", "Frequency and gain table") { send("${p.name}.csv", AutoEqParser.exportCsv(p)) },
                ).forEach { (title, sub, action) ->
                    Column(Modifier.fillMaxWidth().clickable(onClick = action).padding(vertical = 10.dp)) {
                        Text(title, fontWeight = FontWeight.SemiBold)
                        Text(sub, color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun FolderDialog(current: String?, existing: List<String>, onSet: (String?) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("Gaming, Music, Car…") })
                if (existing.isNotEmpty()) {
                    Row(Modifier.chipScroll().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        existing.forEach { f -> DepthChip(f, name == f, onClick = { name = f }) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSet(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onSet(null) }) { Text("No folder") } },
    )
}

/** onImport returns an error message, or null on success. */
@Composable
private fun ImportDialog(initialText: String, initialName: String, onImport: (String, String) -> String?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    var body by remember { mutableStateOf(initialText) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import AutoEQ") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Name (e.g. your headphones)") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    body, { body = it; error = null },
                    label = { Text("Preamp: … / Filter 1: ON PK Fc …") },
                    minLines = 6, maxLines = 12,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { error = onImport(name, body) }) { Text("Import & use") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun readText(context: Context, uri: Uri): String = try {
    context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText().take(200_000) }.orEmpty()
} catch (e: Exception) {
    ""
}
