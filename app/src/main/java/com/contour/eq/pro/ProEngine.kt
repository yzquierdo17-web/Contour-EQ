package com.contour.eq.pro

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.os.Process
import android.util.Log
import com.contour.eq.dsp.ProPlan
import com.contour.eq.dsp.ProProcessor

/**
 * Captures apps' playback, processes it, and plays the result. One lane per group:
 * everything together, or games and media separately when "split" is on (each lane
 * mixes into the output on its own track).
 */
class ProEngine(
    private val projection: MediaProjection,
    split: Boolean,
    /** Apps not to capture: Contour itself and apps left alone (they aren't muted, so capturing them would double them). */
    private val excludedUids: Set<Int> = emptySet(),
) {

    class Lane(val name: String, val usages: IntArray) {
        val processor = ProProcessor(SAMPLE_RATE.toDouble())
        @Volatile var running = false
        var thread: Thread? = null
        var record: AudioRecord? = null
        var track: AudioTrack? = null
        val sessionId: Int get() = track?.audioSessionId ?: -1
    }

    val lanes: List<Lane> = if (split) {
        listOf(
            Lane("media", intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_UNKNOWN)),
            Lane("game", intArrayOf(AudioAttributes.USAGE_GAME)),
        )
    } else {
        listOf(Lane("all", intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)))
    }

    /** Output latency estimate in ms (capture buffer + playback buffer). */
    var latencyMs = 0
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        for (lane in lanes) {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(projection).apply {
                lane.usages.forEach { addMatchingUsage(it) }
                (excludedUids + Process.myUid()).forEach { excludeUid(it) }
            }.build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val recMin = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(recMin * 2)
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            val outFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            val trackMin = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        // never capture our own output (that would loop)
                        .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                        .build()
                )
                .setAudioFormat(outFormat)
                .setBufferSizeInBytes(trackMin * 2)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            lane.record = record
            lane.track = track
            latencyMs = ((recMin + trackMin * 2) / 8.0 / SAMPLE_RATE * 1000).toInt() + 20

            lane.running = true
            lane.thread = Thread({ loop(lane) }, "ContourPro-${lane.name}").also { it.start() }
        }
    }

    private fun loop(lane: Lane) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val record = lane.record ?: return
        val track = lane.track ?: return
        val frames = 256
        val buf = FloatArray(frames * 2)
        try {
            record.startRecording()
            track.play()
            while (lane.running) {
                val n = record.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (n <= 0) { if (n < 0) break else continue }
                lane.processor.process(buf, n / 2)
                track.write(buf, 0, n, AudioTrack.WRITE_BLOCKING)
            }
        } catch (e: Throwable) {
            Log.w("ContourPro", "Lane ${lane.name} stopped", e)
        } finally {
            try { record.stop() } catch (_: Throwable) {}
            try { track.stop() } catch (_: Throwable) {}
            record.release()
            track.release()
        }
    }

    fun setPlan(laneName: String, plan: ProPlan) {
        lanes.filter { it.name == laneName || (laneName == "media" && it.name == "all") }.forEach { it.processor.use(plan) }
    }

    fun ownSessions(): Set<Int> = lanes.map { it.sessionId }.filter { it > 0 }.toSet()

    fun stop() {
        lanes.forEach { it.running = false }
        lanes.forEach { try { it.thread?.join(500) } catch (_: Throwable) {} }
    }

    companion object {
        const val SAMPLE_RATE = 48000
    }
}
