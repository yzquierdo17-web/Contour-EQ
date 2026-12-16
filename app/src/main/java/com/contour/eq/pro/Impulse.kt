package com.contour.eq.pro

import android.content.Context
import android.net.Uri
import com.contour.eq.dsp.IrKernel
import com.contour.eq.dsp.WavReader
import java.io.File

/** Impulse responses for convolution: one slot, kept in app storage. */
object Impulse {
    fun file(context: Context) = File(context.filesDir, "impulse.wav")

    fun kernel(f: File, name: String, rate: Double): IrKernel {
        val w = WavReader.read(f)
        return IrKernel.fromSamples(name, w.channels, w.sampleRate.toDouble(), rate)
    }

    /** Copies and checks a WAV the user picked. Returns its kernel (for showing length) or throws with a readable message. */
    fun import(context: Context, uri: Uri, name: String): IrKernel {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf); if (n < 0) break
                total += n
                require(total < 40 * 1024 * 1024) { "That file is too big for an impulse response" }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: error("Couldn't open the file")
        val w = WavReader.read(bytes)
        val k = IrKernel.fromSamples(name, w.channels, w.sampleRate.toDouble(), ProEngine.SAMPLE_RATE.toDouble())
        file(context).writeBytes(bytes)
        return k
    }

    fun remove(context: Context) { file(context).delete() }
}
