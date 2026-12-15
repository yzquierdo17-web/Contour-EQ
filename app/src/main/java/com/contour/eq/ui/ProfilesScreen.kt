package com.contour.eq.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
        item {
            Text(
                "Tap a profile to use it on ${device.name}",
                color = TextDim, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
        }
        item { AboutCard() }
        item {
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
        items(repo.allProfiles(state), key = { it.id }) { p ->
            ProfileRow(
                p, isActive = p.id == active.id,
                onUse = { repo.assignDevice(device.key, p.id) },
                onDuplicate = { repo.duplicate(p.id) },
                onRename = { renaming = p },
                onDelete = { repo.delete(p.id) },
                onShareLink = { sharing = p },
                onShare = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "${p.name} ParametricEQ")
                        .putExtra(Intent.EXTRA_TEXT, AutoEqParser.export(p))
                    context.startActivity(Intent.createChooser(send, "Export ${p.name}"))
                },
            )
        }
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
    p: EqProfile, isActive: Boolean,
    onUse: () -> Unit, onDuplicate: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, onShare: () -> Unit,
    onShareLink: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxWidth()
            .then(if (isActive) Modifier.sunken(18.dp).border(1.dp, Accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp)) else Modifier.raised(18.dp, 8.dp))
            .clickable(onClick = onUse),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Sparkline(p)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal, color = if (isActive) Accent else MaterialTheme.colorScheme.onSurface)
                Text(
                    (if (p.builtIn) "Built-in" else "Custom") + if (isActive) " · active" else "",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Share (QR / link)") }, onClick = { menu = false; onShareLink() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text("Export (Equalizer APO)") }, onClick = { menu = false; onShare() })
                    if (!p.builtIn) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                    }
                }
            }
        }
    }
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
