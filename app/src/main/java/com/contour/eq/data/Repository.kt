package com.contour.eq.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** What the current output can do, read from Android. */
data class DeviceDetails(
    /** Supported sample rates in Hz (empty = any rate). */
    val sampleRates: List<Int>,
    /** Readable sample formats, e.g. "16-bit", "24-bit", "32-bit float". */
    val formats: List<String>,
    val channels: List<Int>,
    /** Rate Android's mixer runs at, in Hz. */
    val mixerRate: Int?,
)

/** Live status of the Pro engine. */
data class ProStatus(
    val running: Boolean = false,
    /** Apps whose audio is currently captured and processed. */
    val processed: List<String> = emptyList(),
    val latencyMs: Int = 0,
    val error: String? = null,
    /** Apps whose original couldn't be silenced, so they'd play twice. */
    val unmuted: List<String> = emptyList(),
)

/** Live, non-persisted status published by the audio engine. */
data class EngineStatus(
    val running: Boolean = false,
    val globalAttached: Boolean = false,
    val globalError: String? = null,
    /** Audio session id -> package that opened it. */
    val sessions: Map<Int, String> = emptyMap(),
    val virtualizerSupported: Boolean = true,
)

/**
 * Single source of truth shared by the UI and the background service.
 * Built-in presets live in code; only user data is written to disk.
 */
@OptIn(FlowPreview::class)
class Repository private constructor(context: Context) {
    private val file = File(context.filesDir, "contour_state.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> com.contour.eq.Diagnostics.nonFatal(appContext, "repository", e) }
    )
    private val appContext = context.applicationContext

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _currentDevice = MutableStateFlow(OutputDevice("speaker", OutputKind.SPEAKER, "Phone speaker"))
    val currentDevice: StateFlow<OutputDevice> = _currentDevice.asStateFlow()

    private val _details = MutableStateFlow<DeviceDetails?>(null)
    val deviceDetails: StateFlow<DeviceDetails?> = _details.asStateFlow()
    fun onDetails(d: DeviceDetails?) { _details.value = d }

    private val _volume = MutableStateFlow(1.0)
    val volume: StateFlow<Double> = _volume.asStateFlow()

    /** Package of the app in front, when per-app profiles are on and usage access is granted. */
    private val _foregroundApp = MutableStateFlow<String?>(null)
    val foregroundApp: StateFlow<String?> = _foregroundApp.asStateFlow()

    /** True while the A/B "hold to compare" button is pressed or a hearing test runs. */
    private val _bypass = MutableStateFlow(false)
    val bypass: StateFlow<Boolean> = _bypass.asStateFlow()

    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    init {
        _state.drop(1).debounce(300).onEach { save(it) }.launchIn(scope)
    }

    // ---- profiles -------------------------------------------------------

    fun allProfiles(s: AppState = _state.value): List<EqProfile> = Presets.all + s.profiles

    fun profile(id: String, s: AppState = _state.value): EqProfile =
        allProfiles(s).firstOrNull { it.id == id } ?: Presets.all.first()

    /** A profile auditioned temporarily (blind A/B test); wins over everything while set. */
    private val _preview = MutableStateFlow<String?>(null)
    val preview: StateFlow<String?> = _preview.asStateFlow()
    fun setPreview(id: String?) { _preview.value = id }

    /** Band finder: a narrow boost swept across the spectrum, layered on what's playing (never saved). */
    private val _finder = MutableStateFlow<ParamBand?>(null)
    val finder: StateFlow<ParamBand?> = _finder.asStateFlow()
    fun setFinder(b: ParamBand?) { _finder.value = b }
    fun withFinder(p: EqProfile): EqProfile = _finder.value?.let { p.copy(paramBands = p.paramBands + it) } ?: p

    /** Genre of what's playing now (from the media app), when genre switching is on. */
    private val _genre = MutableStateFlow<String?>(null)
    val genre: StateFlow<String?> = _genre.asStateFlow()
    fun onGenre(g: String?) { _genre.value = g?.trim()?.takeIf { it.isNotEmpty() } }

    /** Current (day of week, minute of day); ticked every minute by the service for time rules. */
    private val _clock = MutableStateFlow(nowClock())
    val clock: StateFlow<Pair<Int, Int>> = _clock.asStateFlow()
    fun tickClock() { _clock.value = nowClock() }

    // ---- now playing (any app, or Contour Player) ----
    private val _externalPlaying = MutableStateFlow<NowPlaying?>(null)
    private val _contourPlaying = MutableStateFlow<NowPlaying?>(null)
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    /** What's playing: Contour Player if it's playing, else another app (playing first, then the last paused). */
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()
    fun onExternalPlaying(np: NowPlaying?) { _externalPlaying.value = np; pickNowPlaying() }
    fun onContourPlaying(np: NowPlaying?) { _contourPlaying.value = np; pickNowPlaying() }
    private fun pickNowPlaying() {
        val c = _contourPlaying.value; val e = _externalPlaying.value
        val np = when {
            c?.playing == true -> c
            e?.playing == true -> e
            else -> c ?: e
        }
        _nowPlaying.value = np
        playingPkg.value = np?.takeIf { it.playing }?.pkg
    }

    /** True while Contour Player is playing: it applies the effects itself, so the system-wide chain steps aside. */
    private val _playerActive = MutableStateFlow(false)
    val playerActive: StateFlow<Boolean> = _playerActive.asStateFlow()
    fun setPlayerActive(on: Boolean) { _playerActive.value = on }

    /** Pause when the current song ends (Contour Player, or the playing app). */
    private val _sleepEndOfSong = MutableStateFlow(false)
    val sleepEndOfSong: StateFlow<Boolean> = _sleepEndOfSong.asStateFlow()
    fun setSleepEndOfSong(on: Boolean) { _sleepEndOfSong.value = on }

    /** Package of the app that's playing right now (for per-app profiles that follow the music). */
    private val playingPkg = MutableStateFlow<String?>(null)

    /** Everything besides [state] that can change what plays; engines watch this. */
    val liveInputs: Flow<Any?> = combine(
        combine(_preview, _finder, _genre, _clock, playingPkg) { a, b, c, d, e -> listOf(a, b, c, d, e) },
        com.contour.eq.billing.Pro.unlocked,
    ) { a, pro -> a to pro }

    /** Spoken content is playing: a podcast or audiobook app, or a track tagged as a podcast or audiobook. */
    fun speechPlaying(s: AppState = _state.value): Boolean {
        val np = _nowPlaying.value ?: return false
        if (!np.playing || s.appProfiles.containsKey(np.pkg)) return false
        val g = _genre.value?.lowercase().orEmpty()
        return np.pkg in SPEECH_APPS || "podcast" in g || "audiobook" in g || "spoken" in g
    }

    /** A per-app profile for the app playing music, even when it's in the background. */
    fun playingAppProfile(s: AppState = _state.value): String? {
        val np = _nowPlaying.value ?: return null
        if (!s.perAppEnabled || !np.playing || np.isContour) return null
        return s.appProfiles[np.pkg]
    }

    fun genreProfile(s: AppState = _state.value, g: String? = _genre.value): String? {
        if (!s.genreEnabled || g == null || !com.contour.eq.billing.Pro.active) return null
        val lower = g.lowercase()
        return s.genreRules.firstOrNull { it.keyword.isNotBlank() && lower.contains(it.keyword.lowercase().trim()) }?.profileId
    }

    fun timeProfile(s: AppState = _state.value, c: Pair<Int, Int> = _clock.value): String? =
        if (!com.contour.eq.billing.Pro.active) null else s.timeRules.firstOrNull { it.matches(c.first, c.second) }?.profileId

    /** True while a phone call or voice chat has the audio system in communication mode. */
    private val _inChat = MutableStateFlow(false)
    val inChat: StateFlow<Boolean> = _inChat.asStateFlow()
    fun onChatChanged(active: Boolean) { _inChat.value = active }
    fun setChat(enabled: Boolean? = null, profileId: String? = null) = _state.update { s ->
        s.copy(chatEnabled = enabled ?: s.chatEnabled, chatProfileId = profileId ?: s.chatProfileId)
    }

    fun chatOverride(s: AppState = _state.value): Boolean = s.chatEnabled && _inChat.value

    /** The app whose own profile is in charge right now, if any. */
    fun overridingApp(s: AppState = _state.value, app: String? = _foregroundApp.value): String? =
        if (s.perAppEnabled && app != null && s.appProfiles.containsKey(app)) app else null

    fun resolveProfileId(device: OutputDevice, s: AppState = _state.value, app: String? = _foregroundApp.value): String =
        _preview.value
            ?: (if (chatOverride(s)) s.chatProfileId else null)
            ?: overridingApp(s, app)?.let { s.appProfiles[it] }
            ?: (if (s.speechClarity && speechPlaying(s)) Presets.VOICE_CLARITY_ID else null)
            ?: playingAppProfile(s)?.takeIf { exists(it, s) }
            ?: genreProfile(s)?.takeIf { exists(it, s) }
            ?: timeProfile(s)?.takeIf { exists(it, s) }
            ?: s.deviceProfiles[device.key] ?: s.kindProfiles[device.kind] ?: s.defaultProfileId

    private fun exists(id: String, s: AppState) = Presets.all.any { it.id == id } || s.profiles.any { it.id == id }

    fun activeProfile(
        s: AppState = _state.value,
        device: OutputDevice = _currentDevice.value,
        app: String? = _foregroundApp.value,
    ): EqProfile = profile(resolveProfileId(device, s, app), s)

    fun correctionFor(device: OutputDevice = _currentDevice.value, s: AppState = _state.value): Correction? =
        s.deviceCorrections[device.key]

    /** Active profile with this device's headphone correction layered underneath. What the engine plays. */
    fun effectiveProfile(
        s: AppState = _state.value,
        device: OutputDevice = _currentDevice.value,
        app: String? = _foregroundApp.value,
    ): EqProfile = withBoost(withCorrection(withFinder(activeProfile(s, device, app)), correctionFor(device, s)), s)

    /** Volume Boost: extra gain on top of the profile, with the limiter forced on so it stays clean. */
    fun withBoost(p: EqProfile, s: AppState = _state.value): EqProfile {
        val b = s.boostDb.coerceIn(0.0, 12.0)
        if (b <= 0.0) return p
        return p.copy(preampDb = p.preampDb + b, limiterEnabled = true, limiterThresholdDb = minOf(p.limiterThresholdDb, -1.0))
    }

    fun setCorrection(deviceKey: String, c: Correction?) = _state.update { s ->
        s.copy(
            deviceCorrections = if (c == null) s.deviceCorrections - deviceKey else s.deviceCorrections + (deviceKey to c),
            autoChecked = s.autoChecked + deviceKey,
        )
    }

    fun setCorrectionEnabled(deviceKey: String, on: Boolean) = _state.update { s ->
        val c = s.deviceCorrections[deviceKey] ?: return@update s
        s.copy(deviceCorrections = s.deviceCorrections + (deviceKey to c.copy(enabled = on)))
    }

    fun markAutoChecked(deviceKey: String) = _state.update { it.copy(autoChecked = it.autoChecked + deviceKey) }
    fun setAutoCorrection(on: Boolean) = _state.update { it.copy(autoCorrection = on) }

    /**
     * Edits the profile playing right now. Editing a built-in preset makes a personal copy
     * and points this device (or the app in front) at it, so presets are never destroyed.
     */
    fun editActive(transform: (EqProfile) -> EqProfile) {
        val device = _currentDevice.value
        val app = _foregroundApp.value
        snapshotForUndo()
        _state.update { s ->
            val current = activeProfile(s, device, app)
            if (current.builtIn && chatOverride(s)) {
                val copy = transform(current).copy(
                    id = UUID.randomUUID().toString(), name = "${current.name} – voice chat", builtIn = false, basedOn = current.id,
                    updatedAt = System.currentTimeMillis(),
                )
                s.copy(profiles = s.profiles + copy, chatProfileId = copy.id)
            } else if (current.builtIn) {
                val appKey = overridingApp(s, app)
                val copy = transform(current).copy(
                    id = UUID.randomUUID().toString(),
                    name = "${current.name} – ${appKey?.substringAfterLast('.') ?: device.name}",
                    builtIn = false,
                    basedOn = current.id,
                    updatedAt = System.currentTimeMillis(),
                )
                if (appKey != null) {
                    s.copy(profiles = s.profiles + copy, appProfiles = s.appProfiles + (appKey to copy.id))
                } else {
                    s.copy(profiles = s.profiles + copy, deviceProfiles = s.deviceProfiles + (device.key to copy.id))
                }
            } else {
                s.copy(profiles = s.profiles.map { if (it.id == current.id) transform(it).copy(updatedAt = System.currentTimeMillis()) else it })
            }
        }
    }

    // ---- undo / redo / reset -----------------------------------------------

    private val undoStack = ArrayDeque<AppState>()
    private val redoStack = ArrayDeque<AppState>()
    private var lastEditAt = 0L
    private val _history = MutableStateFlow(false to false)
    /** (canUndo, canRedo) */
    val history: StateFlow<Pair<Boolean, Boolean>> = _history.asStateFlow()

    /** One undo step per gesture: edits closer than 700 ms apart (a slider drag) merge. */
    private fun snapshotForUndo(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (force || now - lastEditAt > 700) {
            undoStack.addLast(_state.value)
            if (undoStack.size > 60) undoStack.removeFirst()
            redoStack.clear()
        }
        lastEditAt = now
        _history.value = undoStack.isNotEmpty() to redoStack.isNotEmpty()
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_state.value)
        _state.value = prev
        lastEditAt = 0
        _history.value = undoStack.isNotEmpty() to redoStack.isNotEmpty()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_state.value)
        _state.value = next
        lastEditAt = 0
        _history.value = undoStack.isNotEmpty() to redoStack.isNotEmpty()
    }

    /** The preset an edited copy came from, if any. */
    fun originalOf(p: EqProfile): EqProfile? = p.basedOn?.let { id -> Presets.all.firstOrNull { it.id == id } }

    /** Puts an edited preset copy back to how the preset sounds, keeping its name and assignments. */
    fun resetActiveToOriginal() {
        val current = activeProfile()
        val original = originalOf(current) ?: return
        snapshotForUndo(force = true)
        _state.update { s ->
            s.copy(profiles = s.profiles.map {
                if (it.id == current.id) original.copy(id = current.id, name = current.name, builtIn = false, basedOn = original.id) else it
            })
        }
    }

    /** Next/previous profile for whatever is playing (widget, notification, watch). */
    fun cycleProfile(direction: Int) {
        val all = allProfiles()
        if (all.isEmpty()) return
        val i = all.indexOfFirst { it.id == activeProfile().id }
        val next = all[(i + direction).mod(all.size)]
        val app = overridingApp()
        if (app != null) assignApp(app, next.id) else assignDevice(_currentDevice.value.key, next.id)
    }

    // ---- smart suggestions -------------------------------------------------

    /** Last app (other than Contour) that was in front, from usage access. */
    private val _lastApp = MutableStateFlow<String?>(null)
    val lastApp: StateFlow<String?> = _lastApp.asStateFlow()
    fun onLastApp(pkg: String?) { _lastApp.value = pkg }

    private fun recordChoice(profileId: String) {
        val app = _lastApp.value ?: return
        _state.update { s ->
            if (!s.smartSuggestions || s.appProfiles.containsKey(app)) s
            else {
                val k = "$app|$profileId"
                s.copy(choiceCounts = s.choiceCounts + (k to ((s.choiceCounts[k] ?: 0) + 1)))
            }
        }
    }

    /** (package, profileId) worth offering as a per-app profile, or null. */
    fun suggestion(s: AppState = _state.value): Pair<String, String>? {
        if (!s.smartSuggestions) return null
        return s.choiceCounts.entries
            .filter { it.value >= 3 && it.key !in s.dismissedSuggestions }
            .map { it.key.substringBefore('|') to it.key.substringAfter('|') }
            .firstOrNull { (pkg, id) -> !s.appProfiles.containsKey(pkg) && allProfiles(s).any { it.id == id } }
    }

    fun acceptSuggestion(pkg: String, profileId: String) = _state.update { s ->
        s.copy(perAppEnabled = true, appProfiles = s.appProfiles + (pkg to profileId), dismissedSuggestions = s.dismissedSuggestions + "$pkg|$profileId")
    }

    fun dismissSuggestion(pkg: String, profileId: String) = _state.update { s ->
        s.copy(dismissedSuggestions = s.dismissedSuggestions + "$pkg|$profileId")
    }

    fun setSmartSuggestions(on: Boolean) = _state.update { it.copy(smartSuggestions = on) }
    fun setLook(f: (AppState) -> AppState) = _state.update(f)
    fun setPro(f: (ProSettings) -> ProSettings) = _state.update { it.copy(pro = f(it.pro)) }

    /** Live Pro engine status (not saved). */
    private val _proStatus = MutableStateFlow(ProStatus())
    val proStatus: StateFlow<ProStatus> = _proStatus.asStateFlow()
    fun updateProStatus(f: (ProStatus) -> ProStatus) = _proStatus.update(f)
    fun setMotionLighting(on: Boolean) = _state.update { it.copy(motionLighting = on) }
    fun setOnboarded() = _state.update { it.copy(onboarded = true) }

    // ---- sleep timer -------------------------------------------------------

    private val _sleepUntil = MutableStateFlow<Long?>(null)
    /** Wall-clock millis when the sleep timer ends, or null. */
    val sleepUntil: StateFlow<Long?> = _sleepUntil.asStateFlow()
    fun startSleep(minutes: Int) { _sleepUntil.value = System.currentTimeMillis() + minutes * 60_000L }
    fun cancelSleep() { _sleepUntil.value = null }

    // ---- target curves -----------------------------------------------------

    fun updateCorrection(deviceKey: String, f: (Correction) -> Correction) = _state.update { s ->
        val c = s.deviceCorrections[deviceKey] ?: return@update s
        s.copy(deviceCorrections = s.deviceCorrections + (deviceKey to f(c)))
    }

    fun addProfile(p: EqProfile, assignToCurrent: Boolean) {
        val device = _currentDevice.value
        _state.update { s ->
            s.copy(
                profiles = s.profiles.filterNot { it.id == p.id } + p.copy(builtIn = false, updatedAt = System.currentTimeMillis()),
                deviceProfiles = if (assignToCurrent) s.deviceProfiles + (device.key to p.id) else s.deviceProfiles,
            )
        }
    }

    fun duplicate(id: String): EqProfile {
        val src = profile(id)
        val copy = src.copy(id = UUID.randomUUID().toString(), name = "${src.name} copy", builtIn = false, updatedAt = System.currentTimeMillis())
        _state.update { it.copy(profiles = it.profiles + copy) }
        return copy
    }

    fun rename(id: String, name: String) = _state.update { s ->
        s.copy(profiles = s.profiles.map { if (it.id == id) it.copy(name = name, updatedAt = System.currentTimeMillis()) else it })
    }

    fun delete(id: String) = _state.update { s ->
        s.copy(
            profiles = s.profiles.filterNot { it.id == id },
            deletedProfiles = s.deletedProfiles + id,
            deviceProfiles = s.deviceProfiles.filterValues { it != id },
            kindProfiles = s.kindProfiles.filterValues { it != id },
            appProfiles = s.appProfiles.filterValues { it != id },
            defaultProfileId = if (s.defaultProfileId == id) Presets.FLAT_ID else s.defaultProfileId,
        )
    }

    // ---- assignments ----------------------------------------------------

    fun assignDevice(deviceKey: String, profileId: String?) {
        _state.update { s ->
            s.copy(deviceProfiles = if (profileId == null) s.deviceProfiles - deviceKey else s.deviceProfiles + (deviceKey to profileId))
        }
        if (profileId != null) recordChoice(profileId)
    }

    fun assignKind(kind: OutputKind, profileId: String?) = _state.update { s ->
        s.copy(kindProfiles = if (profileId == null) s.kindProfiles - kind else s.kindProfiles + (kind to profileId))
    }

    fun assignApp(pkg: String, profileId: String?) = _state.update { s ->
        s.copy(appProfiles = if (profileId == null) s.appProfiles - pkg else s.appProfiles + (pkg to profileId))
    }

    fun setPerApp(on: Boolean) = _state.update { it.copy(perAppEnabled = on) }

    fun setDefault(profileId: String) = _state.update { it.copy(defaultProfileId = profileId) }

    fun forgetDevice(key: String) = _state.update { s ->
        s.copy(knownDevices = s.knownDevices.filterNot { it.key == key }, deviceProfiles = s.deviceProfiles - key)
    }

    // ---- global ---------------------------------------------------------

    fun setEnabled(on: Boolean) = _state.update { it.copy(enabled = on) }
    fun setGlobalMode(on: Boolean) = _state.update { it.copy(globalMode = on) }

    // ---- engine-side updates -------------------------------------------

    fun onDeviceChanged(device: OutputDevice) {
        _currentDevice.value = device
        if (device.kind != OutputKind.SPEAKER) {
            _state.update { s ->
                if (s.knownDevices.any { it.key == device.key }) s
                else s.copy(knownDevices = s.knownDevices + device)
            }
        }
    }

    fun onVolumeChanged(fraction: Double) { _volume.value = fraction }
    fun onForegroundApp(pkg: String?) { _foregroundApp.value = pkg }
    fun setBypass(on: Boolean) { _bypass.value = on }

    // ---- backup ---------------------------------------------------------

    fun exportJson(): String =
        Json { prettyPrint = true; encodeDefaults = true }.encodeToString(AppState.serializer(), _state.value)

    /** Replaces everything with a backup. Throws if the file isn't a Contour backup. */
    fun importJson(text: String) {
        val restored = json.decodeFromString(AppState.serializer(), text)
        _state.value = restored
    }
    fun updateStatus(f: (EngineStatus) -> EngineStatus) = _status.update(f)

    /** Undo for delete: puts the profile back, with the devices it was assigned to. */
    fun restoreProfile(p: EqProfile, devices: Set<String>) = _state.update { s ->
        s.copy(
            profiles = s.profiles.filterNot { it.id == p.id } + p,
            deletedProfiles = s.deletedProfiles - p.id,
            deviceProfiles = s.deviceProfiles + devices.associateWith { p.id },
        )
    }

    /** What phone-to-phone sync sends: profiles and the things that go with them. */
    fun syncPayload(): String = json.encodeToString(AppState.serializer(), _state.value.let { s ->
        AppState(
            profiles = s.profiles, favorites = s.favorites, folders = s.folders,
            deviceCorrections = s.deviceCorrections, appProfiles = s.appProfiles, deletedProfiles = s.deletedProfiles,
        )
    })

    /** Merges another phone's payload; returns how many profiles were added or updated. */
    fun mergeSync(text: String): Int {
        val other = json.decodeFromString(AppState.serializer(), text)
        var changed = 0
        _state.update { s ->
            val merged = Sync.merge(s, other)
            changed = merged.second
            merged.first
        }
        return changed
    }

    // ---- persistence ----------------------------------------------------

    private fun load(): AppState = try {
        if (file.exists()) json.decodeFromString(AppState.serializer(), file.readText()) else AppState()
    } catch (e: Exception) {
        AppState()
    }

    private fun save(s: AppState) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(AppState.serializer(), s))
            tmp.renameTo(file)
        } catch (_: Exception) {
        }
    }

    companion object {
        private val shareJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        const val SHARE_PREFIX = "contoureq://profile/"

        /** Compact link carrying a whole profile: deflated JSON, base64url. */
        fun encodeShare(p: EqProfile): String {
            val raw = shareJson.encodeToString(EqProfile.serializer(), p.copy(builtIn = false, basedOn = null)).toByteArray()
            val bos = java.io.ByteArrayOutputStream()
            java.util.zip.DeflaterOutputStream(bos, java.util.zip.Deflater(9)).use { it.write(raw) }
            return SHARE_PREFIX + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bos.toByteArray())
        }

        /** Parses a share link (or the bare code). Throws if it isn't one. */
        fun decodeShare(text: String): EqProfile {
            val code = text.trim().substringAfter(SHARE_PREFIX).substringAfterLast('/').trim()
            val bytes = java.util.Base64.getUrlDecoder().decode(code)
            val json = java.util.zip.InflaterInputStream(bytes.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)
            val p = shareJson.decodeFromString(EqProfile.serializer(), json)
            return p.copy(id = UUID.randomUUID().toString(), builtIn = false, basedOn = null)
        }

        fun withCorrection(p: EqProfile, c: Correction?): EqProfile {
            if (c == null || !c.enabled) return p
            return p.copy(
                paramBands = c.bands + c.targetBands() + p.paramBands,
                customCurve = com.contour.eq.dsp.CurveBuilder.mergeCurves(c.curve, p.customCurve),
                // Auto headroom already covers the correction's boosts; otherwise honour its preamp.
                preampDb = p.preampDb + if (p.autoPreamp) 0.0 else c.preampDb,
            )
        }

        @Volatile private var instance: Repository? = null
        fun get(context: Context): Repository =
            instance ?: synchronized(this) {
                instance ?: Repository(context.applicationContext).also { instance = it }
            }
    }
}

/** (Calendar.DAY_OF_WEEK, minutes after midnight) right now. */
fun nowClock(): Pair<Int, Int> {
    val c = java.util.Calendar.getInstance()
    return c.get(java.util.Calendar.DAY_OF_WEEK) to (c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE))
}

/** Pure merge rules for phone-to-phone sync (unit-tested). */
object Sync {
    /** Newest copy of each profile wins; deletions on either phone stick; maps are unioned (this phone wins ties). */
    fun merge(mine: AppState, other: AppState): Pair<AppState, Int> {
        val deleted = mine.deletedProfiles + other.deletedProfiles
        val byId = LinkedHashMap<String, EqProfile>()
        mine.profiles.forEach { byId[it.id] = it }
        var changed = 0
        other.profiles.forEach { p ->
            val cur = byId[p.id]
            if (cur == null || p.updatedAt > cur.updatedAt) { byId[p.id] = p.copy(builtIn = false); changed++ }
        }
        deleted.forEach { if (byId.remove(it) != null && mine.profiles.any { p -> p.id == it }) changed++ }
        val alive = byId.keys
        return mine.copy(
            profiles = byId.values.toList(),
            deletedProfiles = deleted,
            favorites = (mine.favorites + other.favorites).filterTo(HashSet()) { it in alive || it.startsWith("preset.") },
            folders = other.folders + mine.folders,
            deviceCorrections = other.deviceCorrections + mine.deviceCorrections,
            appProfiles = other.appProfiles + mine.appProfiles,
        ) to changed
    }
}

/** A track playing in some app (or in Contour Player). */
data class NowPlaying(
    val pkg: String,
    val appLabel: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val art: android.graphics.Bitmap?,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    /** SystemClock.elapsedRealtime() when [positionMs] was measured, so the UI can extrapolate. */
    val measuredAt: Long,
    val speed: Float = 1f,
    val isContour: Boolean = false,
) {
    fun positionNow(now: Long = android.os.SystemClock.elapsedRealtime()): Long =
        if (!playing) positionMs else (positionMs + ((now - measuredAt) * speed).toLong()).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
}

/** Podcast and audiobook apps, for Voice clarity. */
val SPEECH_APPS = setOf(
    "com.audible.application", "au.com.shiftyjelly.pocketcasts", "com.google.android.apps.podcasts",
    "fm.castbox.audiobook.radio.podcast", "com.bambuna.podcastaddict", "app.tunein.player", "com.storytel",
    "com.google.android.apps.books", "fm.player", "com.spotify.music.podcasts",
)
