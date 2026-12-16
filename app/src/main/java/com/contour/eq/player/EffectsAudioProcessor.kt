package com.contour.eq.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import com.contour.eq.dsp.ProPlan
import com.contour.eq.dsp.ProProcessor
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.ByteBuffer

/**
 * Runs Contour's full effects chain (EQ, dynamic EQ, convolution, crossfeed, harmonic bass,
 * width, leveler, limiter) inside the player on 16-bit stereo PCM. Other formats pass through.
 */
class EffectsAudioProcessor : BaseAudioProcessor() {
    /** Sample rate of the current stream (0 until configured), so the plan can be built for it. */
    val rate = MutableStateFlow(0)
    @Volatile private var processor: ProProcessor? = null
    @Volatile private var lastPlan: ProPlan? = null
    private var buf = FloatArray(0)

    fun use(plan: ProPlan) {
        lastPlan = plan
        processor?.use(plan)
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) return AudioFormat.NOT_SET
        if (processor == null || rate.value != inputAudioFormat.sampleRate) {
            processor = ProProcessor(inputAudioFormat.sampleRate.toDouble())
            rate.value = inputAudioFormat.sampleRate
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val p = processor
        val samples = bytes / 2
        if (buf.size < samples) buf = FloatArray(samples)
        for (i in 0 until samples) buf[i] = inputBuffer.getShort() / 32768f
        p?.process(buf, samples / 2)
        for (i in 0 until samples) {
            val v = (buf[i] * 32767f).toInt().coerceIn(-32768, 32767)
            out.putShort(v.toShort())
        }
        out.flip()
    }

    override fun onReset() { processor = null; rate.value = 0 }
}
