package com.contour.eq.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.content.Context
import com.contour.eq.dsp.RoomFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Measures a speaker in its room: plays a sync tone then one short tone per 1/6 octave
 * through the current output, records with the phone's mic, and reads each tone's level.
 * Bluetooth delay is found from the sync tone, so any output works.
 */
class RoomMeasure(private val context: Context) {

    class Result(val levelsDb: DoubleArray, val quality: String?)

    private val sr = 48000
    private val toneMs = 300
    private val gapMs = 60
    private val leadMs = 500
    private val syncMs = 200
    private val afterSyncMs = 400

    private fun ms(m: Int) = sr * m / 1000

    private fun toneStart(i: Int) = ms(leadMs + syncMs + afterSyncMs) + i * ms(toneMs + gapMs)

    @SuppressLint("MissingPermission")
    suspend fun run(onProgress: (Float) -> Unit): Result = withContext(Dispatchers.Default) {
        val freqs = RoomFit.FREQS
        val total = toneStart(freqs.size) + ms(800)

        // --- stimulus ---
        val play = ShortArray(total)
        fun tone(start: Int, len: Int, f: Double, amp: Double) {
            val fade = ms(10)
            for (j in 0 until len) {
                val env = min(1.0, min(j, len - 1 - j).toDouble() / fade)
                play[start + j] = (sin(2 * PI * f * j / sr) * amp * env * 32767).toInt().toShort()
            }
        }
        tone(ms(leadMs), ms(syncMs), 1000.0, 0.25)
        freqs.forEachIndexed { i, f -> tone(toneStart(i), ms(toneMs), f, 0.25) }

        // --- recorder: least-processed mic source available ---
        val am = context.getSystemService(AudioManager::class.java)
        val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val minRec = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(source, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minRec * 4, sr))
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    // test tones must never be re-played by the Pro engine (that doubles them: an echo)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                    .build()
            )
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(play.size * 2)
            .build()

        val recorded = ShortArray(total + ms(1500)) // room for Bluetooth delay
        // Pause YouTube, music etc. for the measurement: the mic must hear only the test tones
        val focus = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .build()
        am.requestAudioFocus(focus)
        kotlinx.coroutines.delay(600) // let players fade out
        try {
            track.write(play, 0, play.size)
            rec.startRecording()
            track.play()
            var pos = 0
            val chunk = ShortArray(ms(20))
            while (pos < recorded.size && isActive) {
                val n = rec.read(chunk, 0, min(chunk.size, recorded.size - pos))
                if (n <= 0) break
                System.arraycopy(chunk, 0, recorded, pos, n)
                pos += n
                onProgress(pos.toFloat() / recorded.size)
            }
        } finally {
            try { track.stop() } catch (_: Exception) {}
            track.release()
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            am.abandonAudioFocusRequest(focus) // players resume
        }

        // --- find the delay from the sync tone onset ---
        val win = ms(10)
        val energies = (0 until (recorded.size - win) / win).map { b -> RoomFit.goertzel(recorded, b * win, b * win + win, 1000.0, sr) }
        val peak = energies.maxOrNull() ?: 0.0
        val onsetBlock = energies.indexOfFirst { it > peak * 0.3 }.coerceAtLeast(0)
        val delay = (onsetBlock * win - ms(leadMs)).coerceIn(0, ms(1200))

        // --- level of each tone, skipping its edges ---
        val levels = DoubleArray(freqs.size) { i ->
            val a = toneStart(i) + delay + ms(70)
            val b = min(recorded.size, a + ms(toneMs - 110))
            val mag = RoomFit.goertzel(recorded, a, b, freqs[i], sr)
            20 * log10(mag + 1e-9)
        }
        // quiet room / volume sanity check from the 1 kHz-area tones
        val mid = freqs.indices.filter { freqs[it] in 500.0..2000.0 }.map { levels[it] }.average()
        val noise = 20 * log10(RoomFit.goertzel(recorded, 0, ms(leadMs - 50), 1000.0, sr) + 1e-9)
        val quality = when {
            peak < 2.0 -> "Couldn't hear the speaker. Turn the volume up and hold the phone toward it."
            mid - noise < 15 -> "Other sound was playing or it's noisy around you, so results may be rough. Pause other audio and try again somewhere quieter."
            else -> null
        }
        Result(levels, quality)
    }
}
