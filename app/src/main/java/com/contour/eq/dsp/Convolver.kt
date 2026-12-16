package com.contour.eq.dsp

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** In-place iterative radix-2 complex FFT of a fixed power-of-two size. */
class Fft(val n: Int) {
    private val levels = Integer.numberOfTrailingZeros(n)
    private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { sin(2 * PI * it / n) }
    private val rev = IntArray(n) { Integer.reverse(it) ushr (32 - levels) }

    init { require(n >= 2 && n and (n - 1) == 0) { "FFT size must be a power of two" } }

    /** Forward transform (inverse = true: unscaled inverse; divide by n yourself). */
    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean = false) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        val sign = if (inverse) 1.0 else -1.0
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val wr = cosT[k]; val wi = sign * sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                i += size
            }
            size *= 2
        }
    }
}

/** Impulse response, resampled and split into frequency-domain partitions, ready for [Convolver]. */
class IrKernel(
    val name: String,
    /** [channel][partition] spectra (re, im) of size 2 * BLOCK. 1 or 2 channels. */
    val re: Array<Array<DoubleArray>>,
    val im: Array<Array<DoubleArray>>,
    val lengthSamples: Int,
    val sampleRate: Double,
) {
    val channels get() = re.size
    val partitions get() = re[0].size
    val lengthMs get() = lengthSamples * 1000.0 / sampleRate

    companion object {
        /** Processing block: also the added latency (≈5 ms at 48 kHz). */
        const val BLOCK = 256
        /** Longest IR used: ≈340 ms at 48 kHz — enough for headphone/speaker IRs and small rooms. */
        const val MAX_TAPS = 16384

        fun fromSamples(name: String, chans: List<DoubleArray>, srcRate: Double, rate: Double): IrKernel {
            require(chans.isNotEmpty() && chans[0].isNotEmpty()) { "The file has no audio" }
            val use = chans.take(2).map { resample(it, srcRate, rate).let { r -> if (r.size > MAX_TAPS) r.copyOf(MAX_TAPS) else r } }
            val len = use.maxOf { it.size }
            // Normalise so the loudest frequency is at 0 dB: an IR never makes anything louder.
            var n = 1; while (n < len) n *= 2
            val fft = Fft(max(2, n))
            var peak = 0.0
            for (c in use) {
                val r = DoubleArray(fft.n); val i = DoubleArray(fft.n)
                c.copyInto(r)
                fft.transform(r, i)
                for (k in 0..fft.n / 2) peak = max(peak, sqrt(r[k] * r[k] + i[k] * i[k]))
            }
            val scale = if (peak > 1e-9) 1.0 / peak else 1.0
            val parts = (len + BLOCK - 1) / BLOCK
            val pf = Fft(2 * BLOCK)
            val re = Array(use.size) { Array(parts) { DoubleArray(2 * BLOCK) } }
            val im = Array(use.size) { Array(parts) { DoubleArray(2 * BLOCK) } }
            use.forEachIndexed { ch, data ->
                for (p in 0 until parts) {
                    val r = re[ch][p]
                    for (k in 0 until BLOCK) { val idx = p * BLOCK + k; if (idx < data.size) r[k] = data[idx] * scale }
                    pf.transform(r, im[ch][p])
                }
            }
            return IrKernel(name, re, im, len, rate)
        }

        /** Linear-interpolation resampler (fine for IRs, which are mostly smooth). */
        fun resample(x: DoubleArray, from: Double, to: Double): DoubleArray {
            if (from == to || x.size < 2) return x
            val outLen = ((x.size - 1) * to / from).toInt() + 1
            val ratio = from / to
            // (level is normalised afterwards, so no gain correction is needed here)
            return DoubleArray(outLen) { i ->
                val pos = i * ratio; val j = pos.toInt(); val f = pos - j
                if (j + 1 < x.size) x[j] * (1 - f) + x[j + 1] * f else x[x.size - 1]
            }
        }
    }
}

/** Reads PCM (16/24/32-bit) or float WAV files. */
object WavReader {
    class Wav(val channels: List<DoubleArray>, val sampleRate: Int)

    fun read(file: File): Wav = read(file.readBytes())

    fun read(bytes: ByteArray): Wav {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
        require(bytes.size > 12 && tag(0) == "RIFF" && tag(8) == "WAVE") { "Not a WAV file" }
        var pos = 12
        var format = 0; var chans = 0; var rate = 0; var bits = 0
        var dataAt = -1; var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = tag(pos); val len = b.getInt(pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    format = b.getShort(body).toInt() and 0xffff
                    chans = b.getShort(body + 2).toInt()
                    rate = b.getInt(body + 4)
                    bits = b.getShort(body + 14).toInt()
                    if (format == 0xFFFE && len >= 26) format = b.getShort(body + 24).toInt() and 0xffff
                }
                "data" -> { dataAt = body; dataLen = minOf(len, bytes.size - body) }
            }
            if (len < 0) break
            pos = body + len + (len and 1)
        }
        require(dataAt >= 0 && chans in 1..8 && rate > 0) { "Unsupported WAV file" }
        require((format == 1 && bits in listOf(16, 24, 32)) || (format == 3 && bits == 32)) { "Use a 16/24/32-bit or float WAV" }
        val frameBytes = chans * bits / 8
        val frames = dataLen / frameBytes
        val out = List(chans) { DoubleArray(frames) }
        for (f in 0 until frames) for (c in 0 until chans) {
            val at = dataAt + f * frameBytes + c * bits / 8
            out[c][f] = when {
                format == 3 -> b.getFloat(at).toDouble()
                bits == 16 -> b.getShort(at) / 32768.0
                bits == 24 -> ((bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or (bytes[at + 2].toInt() shl 16)) / 8388608.0
                else -> b.getInt(at) / 2147483648.0
            }
        }
        return Wav(out, rate)
    }
}

/**
 * Uniformly partitioned overlap-save convolution for one channel. Feed and read one sample
 * at a time with [process]; adds [IrKernel.BLOCK] samples of latency.
 */
class Convolver(private val k: IrKernel, private val ch: Int) {
    private val b = IrKernel.BLOCK
    private val n = 2 * b
    private val fft = Fft(n)
    private val input = DoubleArray(n)          // previous block + current block
    private val out = DoubleArray(b)
    private val fdlRe = Array(k.partitions) { DoubleArray(n) }
    private val fdlIm = Array(k.partitions) { DoubleArray(n) }
    private var slot = 0
    private var pos = 0
    private val accRe = DoubleArray(n); private val accIm = DoubleArray(n)
    private val hRe = k.re[ch.coerceAtMost(k.channels - 1)]
    private val hIm = k.im[ch.coerceAtMost(k.channels - 1)]

    fun process(x: Double): Double {
        input[b + pos] = x
        val y = out[pos]
        if (++pos == b) { block(); pos = 0 }
        return y
    }

    private fun block() {
        val xr = fdlRe[slot]; val xi = fdlIm[slot]
        input.copyInto(xr); xi.fill(0.0)
        fft.transform(xr, xi)
        accRe.fill(0.0); accIm.fill(0.0)
        val parts = k.partitions
        for (p in 0 until parts) {
            val s = (slot - p + parts) % parts
            val ar = fdlRe[s]; val ai = fdlIm[s]; val br = hRe[p]; val bi = hIm[p]
            for (i in 0 until n) {
                accRe[i] += ar[i] * br[i] - ai[i] * bi[i]
                accIm[i] += ar[i] * bi[i] + ai[i] * br[i]
            }
        }
        fft.transform(accRe, accIm, inverse = true)
        val scale = 1.0 / n
        for (i in 0 until b) out[i] = accRe[b + i] * scale
        input.copyInto(input, 0, b, n)          // slide: current block becomes "previous"
        slot = (slot + 1) % parts
    }
}
