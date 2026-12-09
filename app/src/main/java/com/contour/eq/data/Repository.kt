package com.contour.eq.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _currentDevice = MutableStateFlow(OutputDevice("speaker", OutputKind.SPEAKER, "Phone speaker"))
    val currentDevice: StateFlow<OutputDevice> = _currentDevice.asStateFlow()

    private val _volume = MutableStateFlow(1.0)
    val volume: StateFlow<Double> = _volume.asStateFlow()

    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    init {
        _state.drop(1).debounce(300).onEach { save(it) }.launchIn(scope)
    }

    // ---- profiles -------------------------------------------------------

    fun allProfiles(s: AppState = _state.value): List<EqProfile> = Presets.all + s.profiles

    fun profile(id: String, s: AppState = _state.value): EqProfile =
        allProfiles(s).firstOrNull { it.id == id } ?: Presets.all.first()

    fun resolveProfileId(device: OutputDevice, s: AppState = _state.value): String =
        s.deviceProfiles[device.key] ?: s.kindProfiles[device.kind] ?: s.defaultProfileId

    fun activeProfile(s: AppState = _state.value, device: OutputDevice = _currentDevice.value): EqProfile =
        profile(resolveProfileId(device, s), s)

    /**
     * Edits the profile playing on the current output. Editing a built-in preset makes a
     * personal copy and points this device at it, so presets are never destroyed.
     */
    fun editActive(transform: (EqProfile) -> EqProfile) {
        val device = _currentDevice.value
        _state.update { s ->
            val current = activeProfile(s, device)
            if (current.builtIn) {
                val copy = transform(current).copy(
                    id = UUID.randomUUID().toString(),
                    name = "${current.name} – ${device.name}",
                    builtIn = false,
                )
                s.copy(
                    profiles = s.profiles + copy,
                    deviceProfiles = s.deviceProfiles + (device.key to copy.id),
                )
            } else {
                s.copy(profiles = s.profiles.map { if (it.id == current.id) transform(it) else it })
            }
        }
    }

    fun addProfile(p: EqProfile, assignToCurrent: Boolean) {
        val device = _currentDevice.value
        _state.update { s ->
            s.copy(
                profiles = s.profiles + p.copy(builtIn = false),
                deviceProfiles = if (assignToCurrent) s.deviceProfiles + (device.key to p.id) else s.deviceProfiles,
            )
        }
    }

    fun duplicate(id: String): EqProfile {
        val src = profile(id)
        val copy = src.copy(id = UUID.randomUUID().toString(), name = "${src.name} copy", builtIn = false)
        _state.update { it.copy(profiles = it.profiles + copy) }
        return copy
    }

    fun rename(id: String, name: String) = _state.update { s ->
        s.copy(profiles = s.profiles.map { if (it.id == id) it.copy(name = name) else it })
    }

    fun delete(id: String) = _state.update { s ->
        s.copy(
            profiles = s.profiles.filterNot { it.id == id },
            deviceProfiles = s.deviceProfiles.filterValues { it != id },
            kindProfiles = s.kindProfiles.filterValues { it != id },
            defaultProfileId = if (s.defaultProfileId == id) Presets.FLAT_ID else s.defaultProfileId,
        )
    }

    // ---- assignments ----------------------------------------------------

    fun assignDevice(deviceKey: String, profileId: String?) = _state.update { s ->
        s.copy(deviceProfiles = if (profileId == null) s.deviceProfiles - deviceKey else s.deviceProfiles + (deviceKey to profileId))
    }

    fun assignKind(kind: OutputKind, profileId: String?) = _state.update { s ->
        s.copy(kindProfiles = if (profileId == null) s.kindProfiles - kind else s.kindProfiles + (kind to profileId))
    }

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
    fun updateStatus(f: (EngineStatus) -> EngineStatus) = _status.update(f)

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
        @Volatile private var instance: Repository? = null
        fun get(context: Context): Repository =
            instance ?: synchronized(this) {
                instance ?: Repository(context.applicationContext).also { instance = it }
            }
    }
}
