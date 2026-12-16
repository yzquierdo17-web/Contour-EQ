package com.contour.eq.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.contour.eq.BuildConfig
import com.contour.eq.data.Repository
import com.contour.eq.update.Release
import com.contour.eq.update.Updates
import kotlinx.coroutines.launch

/** Starts the update, asking for "install unknown apps" first if needed. */
private fun startUpdate(context: android.content.Context, scope: kotlinx.coroutines.CoroutineScope, r: Release) {
    if (!Updates.canInstall(context)) {
        context.startActivity(Updates.installPermissionIntent(context))
        return
    }
    scope.launch { Updates.downloadAndInstall(context, r) }
}

/** Banner at the top of the EQ tab when a newer version is out. */
@Composable
fun UpdateBanner() {
    if (!Updates.enabled) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Updates.state.collectAsStateWithLifecycle()
    var notes by remember { mutableStateOf<Release?>(null) }
    val release = when (val s = st) {
        is Updates.State.Available -> s.release
        is Updates.State.Downloading -> s.release
        is Updates.State.Installing -> s.release
        else -> null
    } ?: return

    SectionCard {
        IconTitle(Icons.Filled.SystemUpdate, "Update ${release.versionName} is ready")
        when (val s = st) {
            is Updates.State.Downloading -> {
                Text("Downloading… ${(s.progress * 100).toInt()}%", color = TextDim, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = Accent)
            }
            is Updates.State.Installing -> Text("Confirm the install on the next screen.", color = TextDim, style = MaterialTheme.typography.bodySmall)
            else -> {
                Text(release.notes.lineSequence().take(3).joinToString("\n"), color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DepthChip("Update now", false, onClick = { startUpdate(context, scope, release) })
                    DepthChip("What's new", false, onClick = { notes = release })
                }
            }
        }
    }
    notes?.let { r -> NotesDialog("What's new in ${r.versionName}", r.notes) { notes = null } }
}

/** About + updates card (Profiles tab). */
@Composable
fun AboutCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Updates.state.collectAsStateWithLifecycle()
    var notes by remember { mutableStateOf<String?>(null) }
    SectionCard {
        IconTitle(Icons.Filled.NewReleases, "About")
        Text("Contour EQ ${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.SemiBold)
        val proOn by com.contour.eq.billing.Pro.unlocked.collectAsStateWithLifecycle()
        var proSheet by remember { mutableStateOf(false) }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            ProBadge()
            Spacer(Modifier.width(8.dp))
            Text(if (proOn) tr("Contour Pro is unlocked") else tr("Free version"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (!proOn) TextButton(onClick = { proSheet = true }) { Text("Unlock Pro") }
        }
        if (proSheet) ProSheet { proSheet = false }
        Text(
            when (val s = st) {
                Updates.State.Checking -> "Checking for updates…"
                Updates.State.UpToDate -> "You're up to date."
                is Updates.State.Available -> "Version ${s.release.versionName} is available."
                is Updates.State.Downloading -> "Downloading ${s.release.versionName}…"
                is Updates.State.Installing -> "Installing…"
                is Updates.State.Failed -> s.message
                Updates.State.Idle -> if (Updates.enabled) "Updates are checked automatically twice a day." else "Updates come from Google Play."
            },
            color = TextDim, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val s = st
            if (s is Updates.State.Available) DepthChip("Update now", false, onClick = { startUpdate(context, scope, s.release) })
            else if (Updates.enabled) DepthChip("Check for updates", false, onClick = { scope.launch { Updates.check() } })
            DepthChip("What's new", false, onClick = {
                scope.launch { notes = Updates.notesForInstalled() ?: "Improvements and fixes." }
            })
        }
    }
    notes?.let { NotesDialog("What's new in ${BuildConfig.VERSION_NAME}", it) { notes = null } }
}

/** Shown once after updating to a new version. */
@Composable
fun WhatsNewOnUpdate(repo: Repository) {
    val state by repo.state.collectAsStateWithLifecycle()
    var notes by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val seen = state.lastSeenVersion
        if (seen == 0) { repo.setLook { it.copy(lastSeenVersion = BuildConfig.VERSION_CODE) }; return@LaunchedEffect }
        if (seen < BuildConfig.VERSION_CODE) {
            notes = Updates.notesForInstalled() ?: "Improvements and fixes."
            repo.setLook { it.copy(lastSeenVersion = BuildConfig.VERSION_CODE) }
        }
        Updates.check()
    }
    notes?.let { NotesDialog("What's new in ${BuildConfig.VERSION_NAME}", it) { notes = null } }
}

@Composable
fun NotesDialog(title: String, notes: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { androidx.compose.material3.Icon(Icons.Filled.NewReleases, null, tint = Accent) },
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                notes.lines().filter { it.isNotBlank() }.forEach { line ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text("•", color = Accent)
                        Spacer(Modifier.width(8.dp))
                        Text(line.removePrefix("- ").substringBefore("\n"), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
    )
}

/** Small (i) that explains a control in plain words. */
@Composable
fun InfoTip(title: String, body: String) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.size(30.dp)) {
        androidx.compose.material3.Icon(Icons.Outlined.Info, "About $title", tint = TextDim, modifier = Modifier.size(17.dp))
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Got it") } },
        )
    }
}
