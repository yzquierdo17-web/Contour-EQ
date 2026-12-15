package com.contour.eq.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.contour.eq.data.OutputDevice
import com.contour.eq.data.OutputKind

/**
 * Tracks which output media is playing through. Android sends media to the most
 * recently connected external device (Bluetooth, USB DAC or wired), falling back to
 * the speaker, so we mirror that: newest connection wins, ties broken by kind.
 */
class OutputDeviceMonitor(
    context: Context,
    private val onChange: (OutputDevice) -> Unit,
    private val onDetails: (com.contour.eq.data.DeviceDetails?) -> Unit = {},
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val connectedAt = HashMap<Int, Long>() // AudioDeviceInfo.id -> time first seen
    private var last: OutputDevice? = null
    private var counter = 0L

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            addedDevices.filter { it.isSink }.forEach { connectedAt.putIfAbsent(it.id, ++counter) }
            // Bluetooth routes switch a moment after the device appears.
            recompute(); handler.postDelayed({ recompute() }, 600)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            removedDevices.forEach { connectedAt.remove(it.id) }
            recompute()
        }
    }

    fun start() {
        am.registerAudioDeviceCallback(callback, handler) // fires onAudioDevicesAdded for current devices
        recompute()
    }

    fun stop() {
        am.unregisterAudioDeviceCallback(callback)
        handler.removeCallbacksAndMessages(null)
    }

    fun recompute() {
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val best = outputs
            .mapNotNull { info -> kindOf(info.type)?.let { info to it } }
            .filter { it.second != OutputKind.SPEAKER }
            .maxWithOrNull(
                compareBy<Pair<AudioDeviceInfo, OutputKind>> { connectedAt[it.first.id] ?: 0L }
                    .thenBy { rank(it.second) }
            )
        val device = best?.let { (info, kind) -> describe(info, kind) }
            ?: OutputDevice("speaker", OutputKind.SPEAKER, OutputKind.SPEAKER.label)
        if (device != last) {
            last = device
            onChange(device)
            val info = best?.first ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            onDetails(info?.let { detailsOf(it) })
        }
    }

    private fun describe(info: AudioDeviceInfo, kind: OutputKind): OutputDevice {
        val product = info.productName?.toString()?.trim().orEmpty()
        return when (kind) {
            OutputKind.WIRED -> OutputDevice("wired", kind, OutputKind.WIRED.label)
            else -> {
                val name = product.ifEmpty { kind.label }
                OutputDevice("${kind.name.lowercase()}:$name", kind, name)
            }
        }
    }

    private fun detailsOf(info: AudioDeviceInfo) = com.contour.eq.data.DeviceDetails(
        sampleRates = info.sampleRates.toList().sorted(),
        formats = info.encodings.toList().mapNotNull {
            when (it) {
                android.media.AudioFormat.ENCODING_PCM_16BIT -> "16-bit"
                android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit"
                android.media.AudioFormat.ENCODING_PCM_32BIT -> "32-bit"
                android.media.AudioFormat.ENCODING_PCM_FLOAT -> "32-bit float"
                else -> null
            }
        }.distinct(),
        channels = info.channelCounts.toList().distinct().sorted(),
        mixerRate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull(),
    )

    private fun rank(kind: OutputKind) = when (kind) {
        OutputKind.BLUETOOTH -> 3
        OutputKind.USB -> 2
        OutputKind.WIRED -> 1
        else -> 0
    }

    companion object {
        // Raw values for types added after our minSdk (28), so we can match them on any version.
        private const val TYPE_BLE_HEADSET = 26
        private const val TYPE_BLE_SPEAKER = 27
        private const val TYPE_BLE_BROADCAST = 30

        fun kindOf(type: Int): OutputKind? = when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_HEARING_AID,
            TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_BLE_BROADCAST -> OutputKind.BLUETOOTH

            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> OutputKind.USB

            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG -> OutputKind.WIRED

            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputKind.SPEAKER

            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_DOCK -> OutputKind.OTHER

            // Earpiece, SCO (calls), telephony, remote submix etc. are not media outputs.
            else -> null
        }
    }
}
