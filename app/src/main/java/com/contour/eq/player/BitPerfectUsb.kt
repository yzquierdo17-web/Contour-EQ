package com.contour.eq.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import java.util.Locale

/**
 * Android 14+ bit-perfect playback to a USB DAC: the DAC is opened at the song's own sample
 * rate and Android's mixer passes the samples through untouched (no resampling, no system
 * volume or effects). While it's on, Android mutes other sounds, and Contour's effects are off.
 */
object BitPerfectUsb {
    private var appliedTo: Int? = null

    fun apply(context: Context, on: Boolean, sampleRate: Int) {
        val am = context.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT < 34) {
            PlayerHub.setBitPerfect(if (on) PlayerHub.BitPerfect(false, "Needs Android 14 or newer") else null)
            return
        }
        val usb = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        // undo a previous choice when turned off or the DAC changed
        appliedTo?.let { id ->
            if (!on || usb?.id != id) {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id }?.let { d ->
                    runCatching { am.clearPreferredMixerAttributes(media, d) }
                }
                appliedTo = null
            }
        }
        if (!on) { PlayerHub.setBitPerfect(null); return }
        if (usb == null) { PlayerHub.setBitPerfect(PlayerHub.BitPerfect(false, "Connect a USB DAC")); return }
        if (sampleRate <= 0) { PlayerHub.setBitPerfect(PlayerHub.BitPerfect(false, "Waiting for a song")); return }
        val options = runCatching { am.getSupportedMixerAttributes(usb) }.getOrNull().orEmpty()
            .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT && it.format.sampleRate == sampleRate }
        // the player decodes to 16-bit, so only a 16-bit stereo mode is truly bit-perfect
        val pick = options.firstOrNull { it.format.encoding == AudioFormat.ENCODING_PCM_16BIT && it.format.channelCount == 2 }
        if (pick == null) {
            PlayerHub.setBitPerfect(PlayerHub.BitPerfect(false, "This DAC doesn't offer bit-perfect at ${khz(sampleRate)}"))
            return
        }
        val ok = runCatching { am.setPreferredMixerAttributes(media, usb, pick) }.getOrDefault(false)
        if (ok) appliedTo = usb.id
        PlayerHub.setBitPerfect(
            if (ok) PlayerHub.BitPerfect(true, "Bit-perfect · ${khz(sampleRate)} · ${bits(pick.format.encoding)}")
            else PlayerHub.BitPerfect(false, "Android refused bit-perfect for this DAC")
        )
    }

    private fun khz(rate: Int) = if (rate % 1000 == 0) "${rate / 1000} kHz" else String.format(Locale.US, "%.1f kHz", rate / 1000.0)

    private fun bits(enc: Int) = when (enc) {
        AudioFormat.ENCODING_PCM_16BIT -> "16-bit"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit"
        AudioFormat.ENCODING_PCM_32BIT -> "32-bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "32-bit float"
        else -> "PCM"
    }
}
