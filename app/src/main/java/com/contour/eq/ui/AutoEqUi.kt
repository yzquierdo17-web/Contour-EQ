package com.contour.eq.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.contour.eq.data.AutoEqCatalog
import com.contour.eq.data.Correction
import com.contour.eq.data.OutputDevice
import com.contour.eq.data.OutputKind
import com.contour.eq.data.Repository
import com.contour.eq.data.Targets
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The headphone-correction layer for the current output: shows what's applied
 * (found automatically or chosen), lets you switch it off, change or remove it.
 */
@Composable
fun CorrectionCard(repo: Repository, device: OutputDevice, correction: Correction?, autoChecked: Boolean, autoOn: Boolean) {
    if (device.kind == OutputKind.SPEAKER) return
    var searching by remember { mutableStateOf(false) }
    var measuring by remember { mutableStateOf(false) }
    if (measuring) RoomCorrectionDialog(repo, device) { measuring = false }

    SectionCard {
        IconTitle(
            if (correction?.auto == true) Icons.Filled.AutoAwesome else Icons.Filled.Headphones,
            "Sound correction",
        ) {
            if (correction != null) DepthSwitch(correction.enabled, { repo.setCorrectionEnabled(device.key, it) })
        }
        when {
            correction != null -> {
                Text(correction.name, fontWeight = FontWeight.SemiBold)
                Text(
                    (if (correction.source == "your room measurement") "Room correction" else "AutoEQ · measured by ${correction.source.ifBlank { "AutoEQ" }}") +
                        if (correction.auto) " · found automatically" else "",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Flattens your headphones' own colouring. Your profile plays on top.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Target sound", style = MaterialTheme.typography.bodyMedium)
                    InfoTip("Target sound", "AutoEQ makes your headphones match a reference sound. Harman is the research-based default most people like. Neutral removes Harman's bass lift, Warm and Bright tilt it, Bass lover adds more low end.")
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Targets.all.forEach { (id, label) ->
                        DepthChip(label, correction.target == id, onClick = { repo.updateCorrection(device.key) { it.copy(target = id) } })
                    }
                }
                if (correction.target == Targets.CUSTOM) {
                    Text(
                        "Your own target: how much more or less of each range than Harman.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                    Targets.CUSTOM_FREQS.indices.forEach { i ->
                        val v = correction.customTarget.getOrElse(i) { 0.0 }
                        LabeledSlider(
                            Targets.CUSTOM_LABELS[i], v, fmtDb(v), -8.0..8.0,
                            onChange = { nv ->
                                repo.updateCorrection(device.key) { c ->
                                    val list = MutableList(Targets.CUSTOM_FREQS.size) { c.customTarget.getOrElse(it) { 0.0 } }
                                    list[i] = (nv * 2).roundToInt() / 2.0
                                    c.copy(customTarget = list)
                                }
                            },
                        )
                    }
                    TextButton(onClick = { repo.updateCorrection(device.key) { it.copy(customTarget = emptyList()) } }) { Text("Reset custom target") }
                }
                LabeledSlider(
                    "Bass on top", correction.targetBass, fmtDb(correction.targetBass), -6.0..8.0,
                    onChange = { v -> repo.updateCorrection(device.key) { it.copy(targetBass = (v * 2).roundToInt() / 2.0) } },
                    exact = Exact(correction.targetBass, -6.0, 8.0, "dB") { v -> repo.updateCorrection(device.key) { it.copy(targetBass = v) } },
                )
                LabeledSlider(
                    "Tilt (warm ↔ bright)", correction.targetTilt,
                    when { correction.targetTilt > 0.05 -> "Brighter ${fmtDb(correction.targetTilt)}"; correction.targetTilt < -0.05 -> "Warmer ${fmtDb(correction.targetTilt)}"; else -> "Even" },
                    -3.0..3.0,
                    onChange = { v -> repo.updateCorrection(device.key) { it.copy(targetTilt = (v * 4).roundToInt() / 4.0) } },
                )
            }
            device.kind == OutputKind.BLUETOOTH && autoOn && !autoChecked -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Looking up ${device.name} in AutoEQ…", color = TextDim, style = MaterialTheme.typography.bodySmall)
            }
            device.kind == OutputKind.BLUETOOTH -> Text(
                "No automatic match for \"${device.name}\". Search for your model to correct its sound.",
                color = TextDim, style = MaterialTheme.typography.bodySmall,
            )
            else -> Text(
                "Which headphones are plugged in? Pick them to correct their sound on ${device.name}.",
                color = TextDim, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (correction == null) {
            // one-tap picks: headphones you've corrected on other outputs, plus your Salnotes Zero
            val recent = remember(device.key) {
                val salnotes = com.contour.eq.data.Presets.all.first { it.id == com.contour.eq.data.Presets.SALNOTES_ZERO_ID }.let {
                    Correction(name = "7Hz Salnotes Zero", source = "oratory1990", bands = it.paramBands, preampDb = it.preampDb)
                }
                (repo.state.value.deviceCorrections.values.filter { !it.name.startsWith("Room:") } + salnotes)
                    .distinctBy { it.name }.take(4)
            }
            Spacer(Modifier.height(8.dp))
            Text("Quick pick", style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                recent.forEach { c ->
                    DepthChip(c.name, false, onClick = { repo.setCorrection(device.key, c.copy(enabled = true, auto = false)) })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DepthChip(if (correction == null) "Find my headphones" else "Change", false, onClick = { searching = true })
            if (correction != null) DepthChip("Remove", false, onClick = { repo.setCorrection(device.key, null) })
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Using a speaker?", color = TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            DepthChip("Measure my room", false, onClick = { measuring = true })
        }
    }

    if (searching) {
        AutoEqSearchDialog(
            initialQuery = if (device.kind == OutputKind.BLUETOOTH) device.name else "",
            onPicked = { repo.setCorrection(device.key, it); searching = false },
            onDismiss = { searching = false },
        )
    }
}

/** Search the AutoEQ database and download one model's correction. */
@Composable
fun AutoEqSearchDialog(initialQuery: String, onPicked: (Correction) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val catalog = remember { AutoEqCatalog(context) }
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<AutoEqCatalog.Entry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf(initialQuery.replace(Regex("^.*?['’]s\\s+"), "")) }
    var busy by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try { all = catalog.load() } catch (e: Exception) { error = "Couldn't download the AutoEQ list. Check your connection." }
    }
    val results = remember(all, query) { all?.let { catalog.search(it, query) } ?: emptyList() }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        icon = { Icon(Icons.Filled.Search, null, tint = Accent) },
        title = { Text("Find your headphones") },
        text = {
            Column {
                OutlinedTextField(
                    query, { query = it }, singleLine = true,
                    placeholder = { Text("Salnotes Zero, AirPods Pro, HD 650…") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                when {
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                    all == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp)); Text("Loading database…", color = TextDim)
                    }
                    busy != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp)); Text("Downloading $busy…", color = TextDim)
                    }
                    query.isBlank() -> Text("${all!!.size} measured headphones. Type your model.", color = TextDim)
                    results.isEmpty() -> Text("No matches. Try fewer words.", color = TextDim)
                    else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(results, key = { it.path }) { e ->
                            Column(
                                Modifier.fillMaxWidth().clickable {
                                    busy = e.name
                                    scope.launch {
                                        try { onPicked(catalog.fetchCorrection(e, auto = false)) }
                                        catch (ex: Exception) { error = "Couldn't download ${e.name}. Try another measurement." }
                                        finally { busy = null }
                                    }
                                }.padding(vertical = 10.dp)
                            ) {
                                Text(e.name)
                                Text(e.label, color = TextDim, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
    )
}
