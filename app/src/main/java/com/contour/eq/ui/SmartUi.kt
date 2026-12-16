package com.contour.eq.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.contour.eq.data.AppState
import com.contour.eq.data.DynamicBand
import com.contour.eq.data.EqProfile
import com.contour.eq.data.FilterType
import com.contour.eq.data.GenreRule
import com.contour.eq.data.ParamBand
import com.contour.eq.data.Repository
import com.contour.eq.data.TimeRule
import com.contour.eq.dsp.ProProcessor
import com.contour.eq.pro.Impulse
import com.contour.eq.service.LocalSync
import com.contour.eq.service.MediaListener
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private fun logToHz(t: Double) = 20.0 * 1000.0.pow(t)           // 0..1 -> 20 Hz..20 kHz
private fun hzToLog(f: Double) = ln(f / 20.0) / ln(1000.0)

// ---------------------------------------------------------------- band finder

/**
 * Band finder: sweeps a narrow +9 dB boost across the spectrum while music plays. Where it
 * sounds worst is where the recording or headphones already have too much, so "Cut here"
 * adds a matching cut.
 */
@Composable
fun BandFinderDialog(repo: Repository, onDone: () -> Unit) {
    var pos by remember { mutableDoubleStateOf(hzToLog(3000.0)) }
    var narrow by remember { mutableStateOf(true) }
    var auto by remember { mutableStateOf(false) }
    val freq = logToHz(pos).roundToInt().toDouble()
    val q = if (narrow) 5.0 else 2.0
    LaunchedEffect(freq, q) { repo.setFinder(ParamBand(FilterType.PEAK, freq, 9.0, q)) }
    LaunchedEffect(auto) {
        while (auto) { delay(60); pos = if (pos >= 1.0) 0.0 else pos + 0.004 }
    }
    DisposableEffect(Unit) { onDispose { repo.setFinder(null) } }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Band finder") },
        text = {
            Column {
                Text(
                    "Play some music, then slide slowly. A boost moves with the slider: where it sounds harsh or boomy, the music already has too much there.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                Text(fmtHz(freq), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = Accent)
                Slider(pos.toFloat(), { pos = it.toDouble(); auto = false })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DepthChip("Narrow", narrow, onClick = { narrow = true })
                    DepthChip("Wide", !narrow, onClick = { narrow = false })
                    DepthChip(if (auto) "Stop sweep" else "Auto sweep", auto, onClick = { auto = !auto })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                repo.setFinder(null)
                repo.editActive { it.copy(paramBands = it.paramBands + ParamBand(FilterType.PEAK, freq, -4.0, q.coerceAtMost(4.0))) }
                onDone()
            }) { Text("Cut here") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Close") } },
    )
}

// ---------------------------------------------------------------- dynamic EQ

@Composable
fun DynamicEqCard(repo: Repository, profile: EqProfile, proRunning: Boolean) {
    var finder by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf(FloatArray(0)) }
    LaunchedEffect(proRunning, profile.dynamicBands.size) {
        while (proRunning) { live = ProProcessor.dynamicCutDb.copyOf(); delay(120) }
    }
    SectionCard {
        IconTitle(
            Icons.Filled.GraphicEq, "Dynamic EQ",
            info = "Each band turns down only while that frequency is too loud, then lets go. It tames harsh \"s\" sounds, shrill peaks and boom without dulling the rest of the time.",
        )
        Text(
            if (proRunning) "Bands cut only when that range gets loud." else "Works with the Pro engine (start it above). Saved in this profile.",
            color = TextDim, style = MaterialTheme.typography.bodySmall,
        )
        profile.dynamicBands.forEachIndexed { i, b ->
            fun set(nb: DynamicBand) = repo.editActive { p -> p.copy(dynamicBands = p.dynamicBands.mapIndexed { j, x -> if (j == i) nb else x }) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = TextDim.copy(alpha = 0.2f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${tr("Band")} ${i + 1} · ${fmtHz(b.freq)}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                val cut = live.getOrNull(i) ?: 0f
                if (proRunning && b.enabled) Text(if (cut > 0.1f) String.format(Locale.US, "−%.1f dB", cut) else tr("idle"), color = if (cut > 0.1f) Warn else TextDim, style = MaterialTheme.typography.bodySmall)
                Switch(b.enabled, { set(b.copy(enabled = it)) }, Modifier.padding(start = 8.dp))
                IconButton(onClick = { repo.editActive { p -> p.copy(dynamicBands = p.dynamicBands.filterIndexed { j, _ -> j != i }) } }) {
                    Icon(Icons.Filled.Delete, "Delete band")
                }
            }
            LabeledSlider("Frequency", hzToLog(b.freq), fmtHz(b.freq), 0.0..1.0, onChange = { set(b.copy(freq = logToHz(it).roundToInt().toDouble())) })
            LabeledSlider("Threshold", b.thresholdDb, String.format(Locale.US, "%.0f dB", b.thresholdDb), -60.0..0.0, onChange = { set(b.copy(thresholdDb = it.roundToInt().toDouble())) },
                info = "How loud that range must get before the band starts cutting. Lower = it acts more often.")
            LabeledSlider("Max cut", b.maxCutDb, String.format(Locale.US, "%.1f dB", b.maxCutDb), 1.0..12.0, onChange = { set(b.copy(maxCutDb = (it * 2).roundToInt() / 2.0)) })
            LabeledSlider("Q (width)", b.q, String.format(Locale.US, "%.1f", b.q), 0.5..6.0, onChange = { set(b.copy(q = (it * 10).roundToInt() / 10.0)) })
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (profile.dynamicBands.size < com.contour.eq.dsp.ProPlan.MAX_DYNAMIC) {
                DynamicBand.PRESETS.forEach { (label, band) ->
                    DepthChip("+ " + tr(label), false, onClick = { repo.editActive { it.copy(dynamicBands = it.dynamicBands + band) } })
                }
            }
            DepthChip("Band finder", false, onClick = { finder = true })
        }
    }
    if (finder) BandFinderDialog(repo) { finder = false }
}

// ---------------------------------------------------------------- convolution

@Composable
fun ConvolutionCard(repo: Repository, state: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember(state.pro.irName) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.pro.irName) {
        info = state.pro.irName?.let {
            runCatching { Impulse.kernel(Impulse.file(context), it, 48000.0) }.getOrNull()
                ?.let { k -> String.format(Locale.US, "%.0f ms · %s", k.lengthMs, if (k.channels == 2) "stereo" else "mono") }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "Impulse response"
            error = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Impulse.import(context, uri, name) }
                repo.setPro { it.copy(irName = name, irEnabled = true) }
                null
            } catch (t: Throwable) {
                t.message ?: "Couldn't read that file"
            }
        }
    }
    SectionCard {
        IconTitle(
            Icons.Filled.Waves, "Convolution",
            info = "Loads an impulse response (a WAV file) — the same files JamesDSP and Viper use — to apply a room, a speaker simulation or an exact headphone correction. Up to about a third of a second long; longer files are shortened.",
        )
        val name = state.pro.irName
        if (name == null) {
            Text("Load a WAV impulse response. Needs the Pro engine.", color = TextDim, style = MaterialTheme.typography.bodySmall)
        } else {
            SwitchRow(name, info ?: "Loading…", state.pro.irEnabled) { on -> repo.setPro { it.copy(irEnabled = on) } }
            LabeledSlider("Mix", state.pro.irMix, "${(state.pro.irMix * 100).roundToInt()}%", 0.0..1.0,
                onChange = { v -> repo.setPro { it.copy(irMix = (v * 20).roundToInt() / 20.0) } })
        }
        error?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            DepthChip(if (name == null) "Load WAV" else "Replace", false, onClick = { pick.launch(arrayOf("audio/*", "application/octet-stream")) })
            if (name != null) DepthChip("Remove", false, onClick = { Impulse.remove(context); repo.setPro { it.copy(irName = null) } })
        }
    }
}

// ---------------------------------------------------------------- smart switching

private fun hhmm(min: Int): String {
    val h = min / 60; val m = min % 60
    return String.format(Locale.US, "%d:%02d %s", if (h % 12 == 0) 12 else h % 12, m, if (h < 12) "am" else "pm")
}

private val DAY_LETTERS = listOf(1 to "S", 2 to "M", 3 to "T", 4 to "W", 5 to "T", 6 to "F", 7 to "S")

@Composable
fun SmartSwitchingCard(repo: Repository, state: AppState) {
    val context = LocalContext.current
    val genre by repo.genre.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(MediaListener.hasAccess(context)) }
    var picking by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var newKeyword by remember { mutableStateOf("") }
    LifecycleResumeEffectCompat { access = MediaListener.hasAccess(context) }
    val all = repo.allProfiles(state)
    fun nameOf(id: String) = all.firstOrNull { it.id == id }?.name ?: "Missing profile"

    SectionCard {
        IconTitle(Icons.Filled.AutoMode, "Smart switching",
            info = "Rules that pick a profile automatically. Order of priority: voice chat, then per-app profiles, then genre, then time, then the device's own profile.")

        // --- time rules
        Text("By time", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        if (state.timeRules.isEmpty()) Text("For example a night profile from 11 pm to 7 am.", color = TextDim, style = MaterialTheme.typography.bodySmall)
        state.timeRules.forEach { r ->
            fun set(nr: TimeRule) = repo.setLook { s -> s.copy(timeRules = s.timeRules.map { if (it.id == r.id) nr else it }) }
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = TextDim.copy(alpha = 0.2f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(nameOf(r.profileId), fontWeight = FontWeight.SemiBold)
                    Text("${hhmm(r.startMin)} – ${hhmm(r.endMin)}", color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
                Switch(r.enabled, { set(r.copy(enabled = it)) })
                IconButton(onClick = { repo.setLook { s -> s.copy(timeRules = s.timeRules - r) } }) { Icon(Icons.Filled.Delete, "Remove") }
            }
            LabeledSlider("Starts", r.startMin.toDouble(), hhmm(r.startMin), 0.0..1425.0, onChange = { set(r.copy(startMin = ((it / 15).roundToInt() * 15))) })
            LabeledSlider("Ends", r.endMin.toDouble(), hhmm(r.endMin), 0.0..1425.0, onChange = { set(r.copy(endMin = ((it / 15).roundToInt() * 15))) })
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DAY_LETTERS.forEach { (d, l) ->
                    DepthChip(l, d in r.days, onClick = { set(r.copy(days = if (d in r.days) r.days - d else r.days + d)) })
                }
            }
            TextButton(onClick = { picking = { id -> set(r.copy(profileId = id)) } }) { Text("Change profile") }
        }
        TextButton(onClick = {
            picking = { id -> repo.setLook { s -> s.copy(timeRules = s.timeRules + TimeRule(UUID.randomUUID().toString(), id)) } }
        }) { Text("Add time rule") }

        // --- genre rules
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = TextDim.copy(alpha = 0.3f))
        SwitchRow(
            "By genre", if (!access) "Needs notification access to see what's playing" else genre?.let { "Playing now: $it" } ?: "Nothing tagged playing",
            state.genreEnabled,
            info = "Reads the genre the music app reports for the current song. Not every app tags genres (Spotify often doesn't); podcasts are detected in most podcast apps. Contour only reads the playing track, not your notifications.",
        ) { on ->
            repo.setLook { it.copy(genreEnabled = on) }
            if (on && !access) context.startActivity(Intent(MediaListener.SETTINGS_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (state.genreEnabled && !access) {
            DepthChip("Allow notification access", false, onClick = { context.startActivity(Intent(MediaListener.SETTINGS_ACTION)) })
        }
        if (state.genreEnabled) {
            state.genreRules.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("“${r.keyword}” → ${nameOf(r.profileId)}", modifier = Modifier.weight(1f))
                    IconButton(onClick = { repo.setLook { s -> s.copy(genreRules = s.genreRules - r) } }) { Icon(Icons.Filled.Delete, "Remove") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newKeyword, { newKeyword = it }, singleLine = true, modifier = Modifier.weight(1f), placeholder = { Text("Hip hop, Rock, Podcast…") })
                TextButton(enabled = newKeyword.isNotBlank(), onClick = {
                    val k = newKeyword.trim()
                    picking = { id -> repo.setLook { s -> s.copy(genreRules = s.genreRules + GenreRule(k, id)) }; newKeyword = "" }
                }) { Text("Add") }
            }
            if (state.genreRules.isEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Hip hop", "Rock", "Classical", "Podcast").forEach { k -> DepthChip(k, false, onClick = { newKeyword = k }) }
                }
            }
        }
    }
    picking?.let { onPick ->
        ProfilePickerDialog("Choose a profile", all, null, onPick = { id -> if (id != null) onPick(id); picking = null }, onDismiss = { picking = null })
    }
}

/** Runs [block] whenever the screen comes back (e.g. from Settings). */
@Composable
fun LifecycleResumeEffectCompat(block: () -> Unit) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) block() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

// ---------------------------------------------------------------- sync

@Composable
fun SyncCard(repo: Repository) {
    var hosting by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    SectionCard {
        IconTitle(Icons.Filled.Sync, "Sync with another phone",
            info = "Both phones need Contour EQ and the same Wi-Fi. Profiles, favorites, folders and headphone corrections are merged both ways; the newest edit of each profile wins. Nothing goes to the internet.")
        Text("Keep profiles the same on two phones over Wi-Fi.", color = TextDim, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            DepthChip("Show my code", false, onClick = { hosting = true })
            DepthChip("Enter a code", false, onClick = { joining = true })
        }
    }
    if (hosting) SyncHostDialog { hosting = false }
    if (joining) SyncJoinDialog { joining = false }
}

private fun syncResult(e: LocalSync.Event?): String? = when (e) {
    is LocalSync.Event.Done -> if (e.changed == 0) tr("Already in sync.") else "${tr("Synced.")} ${e.changed} ${tr("profiles updated")}"
    is LocalSync.Event.Failed -> e.message
    else -> null
}

@Composable
private fun SyncHostDialog(onDone: () -> Unit) {
    val context = LocalContext.current
    val code = remember { LocalSync.newCode() }
    var event by remember { mutableStateOf<LocalSync.Event?>(null) }
    LaunchedEffect(Unit) { LocalSync.host(context, code) { event = it } }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Sync with another phone") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                when (val e = event) {
                    is LocalSync.Event.Done, is LocalSync.Event.Failed -> Text(syncResult(e)!!)
                    else -> {
                        Text("On the other phone: Profiles → Sync → Enter a code.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(12.dp))
                        Text(code, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = Accent)
                        (e as? LocalSync.Event.Waiting)?.address?.let {
                            Spacer(Modifier.height(6.dp))
                            Text("${tr("Address (if it isn't found):")} $it", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(if (event is LocalSync.Event.Done) "Done" else "Cancel") } },
    )
}

@Composable
private fun SyncJoinDialog(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LocalSync.Event?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Enter a code") },
        text = {
            Column {
                result?.let { Text(syncResult(it)!!); Spacer(Modifier.height(8.dp)) }
                if (result !is LocalSync.Event.Done) {
                    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(4) }, singleLine = true, label = { Text("4-digit code") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(address, { address = it.trim() }, singleLine = true, label = { Text("Address (optional)") },
                        placeholder = { Text("192.168.1.20:41234") })
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
                }
            }
        },
        confirmButton = {
            if (result is LocalSync.Event.Done) TextButton(onClick = onDone) { Text("Done") }
            else TextButton(enabled = code.length == 4 && !busy, onClick = {
                busy = true
                scope.launch { result = LocalSync.join(context, code, address.ifBlank { null }); busy = false }
            }) { Text("Sync") }
        },
        dismissButton = { if (!busy && result !is LocalSync.Event.Done) TextButton(onClick = onDone) { Text("Cancel") } },
    )
}
