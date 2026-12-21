package com.contour.eq.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.contour.eq.data.AppState
import com.contour.eq.data.EqProfile
import com.contour.eq.data.FilterType
import com.contour.eq.data.OutputDevice
import com.contour.eq.data.ParamBand
import com.contour.eq.data.Repository
import com.contour.eq.dsp.CurveBuilder
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private val GRAPHIC_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

@Composable
fun EqScreen(
    repo: Repository, profile: EqProfile, device: OutputDevice, volume: Double, profiles: List<EqProfile>,
    appLabel: String?, appPkg: String?, state: AppState, chatActive: Boolean = false,
) {
    val correction = state.deviceCorrections[device.key]
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    var showSpectrum by rememberSaveable { mutableStateOf(false) }
    var showMeter by rememberSaveable { mutableStateOf(false) }
    var showFinder by remember { mutableStateOf(false) }
    var showBoost by remember { mutableStateOf(false) }
    if (showBoost) BoostDialog(repo, state) { showBoost = false }
    if (showFinder) BandFinderDialog(repo) { showFinder = false }
    var micFor by remember { mutableStateOf("") }
    val context = LocalContext.current
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (micFor == "meter") showMeter = granted else showSpectrum = granted
    }
    val levels by rememberOutputLevels(showMeter)
    fun withMic(what: String, on: () -> Unit) {
        if (com.contour.eq.pro.ProEngineService.running ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) on()
        else { micFor = what; micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
    }
    val spectrumState = rememberSpectrum(showSpectrum)
    val bypassed by repo.bypass.collectAsStateWithLifecycle()

    val history by repo.history.collectAsStateWithLifecycle()
    val (canUndo, canRedo) = history
    val original = repo.originalOf(profile)
    var moreMenu by remember { mutableStateOf(false) }
    val suggestion = repo.suggestion(state)

    val header: @Composable () -> Unit = {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (chatActive) Icons.Filled.Headset else if (appLabel != null) Icons.Filled.Apps else kindIcon(device.kind), null, tint = Accent)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(appLabel ?: device.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            profile.name + when {
                                chatActive -> " · while you're in a call or voice chat"
                                appLabel != null -> " · app profile on ${device.name}"
                                else -> ""
                            },
                            color = TextDim, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = { picking = true }) { Text("Change") }
                }
                Spacer(Modifier.height(12.dp))
                CurveGraph(
                    profile, volume,
                    spectrum = { spectrumState.value },
                    editable = tab == 1,
                    onBandDrag = { i, f, g ->
                        repo.editActive { p ->
                            p.copy(paramBands = p.paramBands.mapIndexed { j, b ->
                                if (j == i) b.copy(freq = f, gainDb = if (b.type.usesGain) g else b.gainDb) else b
                            })
                        }
                    },
                    onAddBand = { f, g -> repo.editActive { it.copy(paramBands = it.paramBands + ParamBand(FilterType.PEAK, f, g, 1.0)) } },
                    correction = correction,
                )
                if (correction?.enabled == true) {
                    Text(
                        "Dashed line: ${correction.name} correction · glowing line: what you hear",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    if (tab == 1) "Drag the dots · double-tap the graph to add a band" else "Tap Parametric to drag bands on the graph",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .then(if (bypassed) Modifier.sunken(14.dp) else Modifier.raised(14.dp, 8.dp))
                            .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                repo.setBypass(true)
                                tryAwaitRelease()
                                repo.setBypass(false)
                            })
                        },
                    ) {
                        Text(
                            if (bypassed) "Hearing original" else "Hold to compare",
                            Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            color = if (bypassed) Warn else MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    DepthChip("Find", false, onClick = { showFinder = true })
                    DepthChip(if (state.boostDb > 0) "Boost +${state.boostDb.toInt()}" else "Boost", state.boostDb > 0, onClick = { showBoost = true })
                    DepthChip("Meter", showMeter, onClick = { if (showMeter) showMeter = false else withMic("meter") { showMeter = true } })
                    DepthChip("Spectrum", showSpectrum, onClick = { if (showSpectrum) showSpectrum = false else withMic("spectrum") { showSpectrum = true } })
                }
                if (showMeter) {
                    Spacer(Modifier.height(10.dp))
                    OutputMeter(levels)
                }
                val built = remember(profile, correction, volume) { CurveBuilder.build(Repository.withCorrection(profile, correction), volume) }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Peak boost ${fmtDb(maxOf(0.0, built.peakDb))} · output gain ${fmtDb(built.preampDb.toDouble())}" +
                        if (profile.autoPreamp) " (auto headroom)" else "",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
    }
    val toolbar: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DepthChip("Graphic", tab == 0, onClick = { tab = 0 })
                DepthChip("Parametric", tab == 1, onClick = { tab = 1 })
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { repo.undo() }, enabled = canUndo, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Undo", tint = if (canUndo) Accent else TextDim.copy(alpha = 0.4f))
                }
                IconButton(onClick = { repo.redo() }, enabled = canRedo, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Redo, "Redo", tint = if (canRedo) Accent else TextDim.copy(alpha = 0.4f))
                }
                Box {
                    IconButton(onClick = { moreMenu = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.MoreVert, "More", tint = TextDim)
                    }
                    DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                        if (original != null) {
                            DropdownMenuItem(
                                text = { Text("Restore ${original.name}") },
                                leadingIcon = { Icon(Icons.Filled.SettingsBackupRestore, null) },
                                onClick = { moreMenu = false; repo.resetActiveToOriginal() },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (tab == 0) "Zero all faders" else "Remove all bands") },
                            leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                            onClick = {
                                moreMenu = false
                                repo.editActive {
                                    if (tab == 0) it.copy(graphicGains = List(EqProfile.GRAPHIC_FREQS.size) { 0.0 })
                                    else it.copy(paramBands = emptyList(), customCurve = emptyList())
                                }
                            },
                        )
                    }
                }
            }
    }

    BoxWithConstraints {
        val wide = maxWidth >= 600.dp
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { UpdateBanner() }
            item { NowPlayingCard(repo, state, profile.name) }
            if (suggestion != null) {
                item { SuggestionCard(repo, suggestion.first, suggestion.second, profiles) }
            }
            if (wide && tab == 0) {
                // Tablets / landscape: graph and faders side by side
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1.15f)) { header() }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            toolbar()
                            GraphicFadersCard(repo, profile)
                        }
                    }
                }
                item { CorrectionCard(repo, device, correction, device.key in state.autoChecked, state.autoCorrection) }
            } else {
                item { header() }
                item { CorrectionCard(repo, device, correction, device.key in state.autoChecked, state.autoCorrection) }
                item { toolbar() }
                if (tab == 0) item { GraphicFadersCard(repo, profile) } else parametricSection(repo, profile)
            }
        }
    }

    if (picking) {
        ProfilePickerDialog(
            title = "Profile for ${appLabel ?: device.name}",
            profiles = profiles,
            selectedId = profile.id,
            onPick = { id ->
                if (id != null) {
                    when {
                        chatActive -> repo.setChat(profileId = id)
                        appPkg != null -> repo.assignApp(appPkg, id)
                        else -> repo.assignDevice(device.key, id)
                    }
                }
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun GraphicFadersCard(repo: Repository, profile: EqProfile) {
    run {
        SectionCard {
            Row(Modifier.fillMaxWidth()) {
                EqProfile.GRAPHIC_FREQS.indices.forEach { i ->
                    VerticalFader(
                        value = profile.graphicGains.getOrElse(i) { 0.0 },
                        onChange = { v ->
                            repo.editActive { p ->
                                val g = p.graphicGains.toMutableList()
                                while (g.size < EqProfile.GRAPHIC_FREQS.size) g.add(0.0)
                                g[i] = v
                                p.copy(graphicGains = g)
                            }
                        },
                        label = GRAPHIC_LABELS[i],
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Drag to adjust · double-tap a fader to zero it", color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SuggestionCard(repo: Repository, pkg: String, profileId: String, profiles: List<EqProfile>) {
    val context = LocalContext.current
    val app = remember(pkg) { com.contour.eq.audio.ForegroundAppTracker.labelOf(context, pkg) }
    val name = profiles.firstOrNull { it.id == profileId }?.name ?: return
    SectionCard {
        IconTitle(Icons.Filled.AutoAwesome, "Suggestion")
        Text("You often pick $name after using $app. Switch to it automatically whenever $app is open?")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DepthChip("Yes, automatic", false, onClick = { repo.acceptSuggestion(pkg, profileId) })
            DepthChip("No thanks", false, onClick = { repo.dismissSuggestion(pkg, profileId) })
        }
    }
}

private fun LazyListScope.parametricSection(repo: Repository, profile: EqProfile) {
    if (profile.customCurve.isNotEmpty()) {
        item {
            SectionCard {
                Text("Imported AutoEQ curve", fontWeight = FontWeight.SemiBold)
                Text(
                    "${profile.customCurve.size} points from a GraphicEQ file are applied on top of these bands.",
                    color = TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    profile.paramBands.forEachIndexed { i, band ->
        item(key = "band$i") {
            ParamBandCard(
                index = i,
                band = band,
                onEdit = { transform ->
                    repo.editActive { p -> p.copy(paramBands = p.paramBands.mapIndexed { j, b -> if (j == i) transform(b) else b }) }
                },
                onDelete = { repo.editActive { p -> p.copy(paramBands = p.paramBands.filterIndexed { j, _ -> j != i }) } },
            )
        }
    }
    item {
        OutlinedButton(
            onClick = { repo.editActive { it.copy(paramBands = it.paramBands + ParamBand(FilterType.PEAK, 1000.0, 0.0, 1.0)) } },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add band")
        }
    }
}

private const val F_MIN = 20.0
private const val F_RATIO = 1000.0 // 20 Hz .. 20 kHz
private const val Q_MIN = 0.1
private const val Q_RATIO = 200.0  // 0.1 .. 20

@Composable
private fun ParamBandCard(index: Int, band: ParamBand, onEdit: ((ParamBand) -> ParamBand) -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Band ${index + 1}", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Box {
                AssistChip(onClick = { menu = true }, label = { Text(band.type.label) })
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    FilterType.entries.forEach { t ->
                        DropdownMenuItem(text = { Text(t.label) }, onClick = {
                            menu = false
                            onEdit { b -> b.copy(type = t, q = if (t == FilterType.PEAK) b.q else 0.707) }
                        })
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            DepthSwitch(band.enabled, { on -> onEdit { it.copy(enabled = on) } })
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete band", tint = TextDim) }
        }
        LabeledSlider(
            "Frequency", ln(band.freq / F_MIN) / ln(F_RATIO), fmtHz(band.freq), 0.0..1.0,
            onChange = { t ->
                val f = F_MIN * F_RATIO.pow(t)
                val rounded = if (f < 100) (f * 10).roundToInt() / 10.0 else f.roundToInt().toDouble()
                onEdit { it.copy(freq = rounded) }
            },
            exact = Exact(band.freq, 20.0, 20000.0, "Hz") { f -> onEdit { it.copy(freq = (f * 10).roundToInt() / 10.0) } },
        )
        LabeledSlider(
            "Gain", band.gainDb, fmtDb(band.gainDb), -15.0..15.0,
            onChange = { g -> onEdit { it.copy(gainDb = (g * 10).roundToInt() / 10.0) } },
            enabled = band.type.usesGain,
            exact = Exact(band.gainDb, -15.0, 15.0, "dB") { g -> onEdit { it.copy(gainDb = (g * 10).roundToInt() / 10.0) } },
        )
        LabeledSlider(
            "Q (width)", ln(band.q / Q_MIN) / ln(Q_RATIO), String.format(Locale.US, "%.2f", band.q), 0.0..1.0,
            info = "How wide the band is. Low Q (0.5–1) shapes a broad range gently; high Q (4+) targets a narrow spot, like one harsh frequency.",
            onChange = { t -> onEdit { it.copy(q = (Q_MIN * Q_RATIO.pow(t) * 100).roundToInt() / 100.0) } },
            exact = Exact(band.q, 0.1, 20.0, "Q") { q -> onEdit { it.copy(q = (q * 100).roundToInt() / 100.0) } },
        )
    }
}
