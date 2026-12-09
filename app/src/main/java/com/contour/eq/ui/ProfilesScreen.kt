package com.contour.eq.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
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
import com.contour.eq.dsp.AutoEqParser

@Composable
fun ProfilesScreen(repo: Repository, state: AppState, active: EqProfile, device: OutputDevice) {
    val context = LocalContext.current
    var importText by remember { mutableStateOf<String?>(null) }
    var importName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<EqProfile?>(null) }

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
                Text("AutoEQ for your headphones", fontWeight = FontWeight.SemiBold)
                Text(
                    "Find your model, then import its ParametricEQ.txt or GraphicEQ.txt to correct its sound.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { importText = ""; importName = "" }, Modifier.weight(1f)) {
                        Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(4.dp)); Text("Paste")
                    }
                    OutlinedButton(onClick = { fileLauncher.launch("text/*") }, Modifier.weight(1f)) {
                        Icon(Icons.Filled.FileOpen, null); Spacer(Modifier.width(4.dp)); Text("File")
                    }
                }
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://autoeq.app")))
                }) { Icon(Icons.Filled.Search, null); Spacer(Modifier.width(4.dp)); Text("Find my headphones on autoeq.app") }
            }
        }
        item {
            Text(
                "Tap a profile to use it on ${device.name}",
                color = TextDim, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
        }
        items(repo.allProfiles(state), key = { it.id }) { p ->
            ProfileRow(
                p, isActive = p.id == active.id,
                onUse = { repo.assignDevice(device.key, p.id) },
                onDuplicate = { repo.duplicate(p.id) },
                onRename = { renaming = p },
                onDelete = { repo.delete(p.id) },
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
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onUse),
        colors = CardDefaults.cardColors(containerColor = if (isActive) AccentDim.copy(alpha = 0.45f) else Surface1),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal)
                Text(
                    (if (p.builtIn) "Built-in" else "Custom") + if (isActive) " · active" else "",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
