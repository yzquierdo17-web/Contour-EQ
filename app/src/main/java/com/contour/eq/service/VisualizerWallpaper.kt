package com.contour.eq.service

import com.contour.eq.ui.tr

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import com.contour.eq.data.Repository
import com.contour.eq.ui.spectrumBins
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Visualizer reports its rate in millihertz; fall back to 48 kHz if it's missing. */
internal fun rateOrDefault(milliHz: Int): Double = if (milliHz > 0) milliHz / 1000.0 else 48000.0

/**
 * Live wallpaper: 3D spectrum bars that move with whatever is playing, with a mirror
 * reflection and a soft glow. Breathes gently when nothing plays; stops drawing
 * entirely while hidden, so it costs no battery behind apps.
 */
class VisualizerWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine = BarsEngine()

    private inner class BarsEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private var visible = false
        private var vis: Visualizer? = null
        private val count = 40
        private val target = FloatArray(count)
        private val level = FloatArray(count)
        private var frame = 0L
        private var w = 0; private var h = 0

        private val front = Paint(Paint.ANTI_ALIAS_FLAG)
        private val top = Paint(Paint.ANTI_ALIAS_FLAG)
        private val side = Paint(Paint.ANTI_ALIAS_FLAG)
        private val refl = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bg = Paint()
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x668A90A0; textAlign = Paint.Align.CENTER }

        private val draw = object : Runnable {
            override fun run() {
                drawFrame()
                if (visible) handler.postDelayed(this, 33)
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            w = width; h = height
            bg.shader = RadialGradient(w * 0.5f, h * 0.35f, max(w, h) * 0.9f,
                intArrayOf(0xFF1C2030.toInt(), 0xFF0E0F13.toInt(), 0xFF06070A.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            label.textSize = w * 0.032f
            drawFrame()
        }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            if (v) { startCapture(); handler.post(draw) } else { handler.removeCallbacks(draw); stopCapture() }
        }

        override fun onDestroy() {
            super.onDestroy()
            visible = false
            handler.removeCallbacks(draw)
            stopCapture()
        }

        private fun startCapture() {
            if (vis != null) return
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try {
                val v = Visualizer(0)
                v.setCaptureSize(min(1024, Visualizer.getCaptureSizeRange()[1]))
                v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(visualizer: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}
                    override fun onFftDataCapture(visualizer: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        // Android can deliver one last frame after we've stopped: ignore it, and never
                        // query the visualizer here (that throws once it's closed). The rate comes with the data.
                        if (fft == null || vis == null || !visible) return
                        try {
                            val bins = spectrumBins(fft, rateOrDefault(samplingRate), count)
                            System.arraycopy(bins, 0, target, 0, count)
                        } catch (_: Throwable) {
                        }
                    }
                }, min(Visualizer.getMaxCaptureRate(), 20000), false, true)
                v.setEnabled(true)
                vis = v
            } catch (_: Throwable) {
                vis = null
            }
        }

        private fun stopCapture() {
            val v = vis
            vis = null // set first, so a late callback sees we're stopped
            try { v?.setDataCaptureListener(null, 0, false, false) } catch (_: Throwable) {}
            try { v?.setEnabled(false); v?.release() } catch (_: Throwable) {}
        }

        private fun drawFrame() {
            if (w == 0) return
            val holder = surfaceHolder
            var c: Canvas? = null
            try {
                c = holder.lockCanvas() ?: return
                render(c)
            } finally {
                if (c != null) try { holder.unlockCanvasAndPost(c) } catch (_: Exception) {}
            }
        }

        private fun render(c: Canvas) {
            frame++
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
            val listening = vis != null
            val active = target.any { it > 0.05f }
            for (i in 0 until count) {
                val idle = 0.06f + 0.05f * (1 + sin(frame * 0.04 + i * 0.35).toFloat()) / 2
                val t = if (listening && active) target[i] else idle
                level[i] = if (t > level[i]) level[i] + (t - level[i]) * 0.55f else level[i] * 0.9f + t * 0.1f
            }

            val baseY = h * 0.62f
            val margin = w * 0.06f
            val slot = (w - 2 * margin) / count
            val bw = slot * 0.62f
            val d = bw * 0.5f
            val maxH = h * 0.34f
            val on = Repository.get(applicationContext).state.value.enabled
            val accent = if (on) 0xFF4FD1C5.toInt() else 0xFF8A90A0.toInt()
            val violet = 0xFF9F7AEA.toInt()

            // floor glow
            glow.shader = RadialGradient(w / 2f, baseY, w * 0.55f,
                intArrayOf(withAlpha(accent, 60), withAlpha(accent, 0)), null, Shader.TileMode.CLAMP)
            c.drawOval(margin, baseY - h * 0.05f, w - margin, baseY + h * 0.05f, glow)

            for (i in 0 until count) {
                val x = margin + i * slot + (slot - bw) / 2
                val bh = max(3f, level[i] * maxH)
                val topY = baseY - bh
                val mix = i.toFloat() / (count - 1)
                val col = blend(accent, violet, mix)

                front.shader = LinearGradient(0f, topY, 0f, baseY, withAlpha(col, 235), withAlpha(col, 70), Shader.TileMode.CLAMP)
                c.drawRect(x, topY, x + bw, baseY, front)

                side.color = withAlpha(darken(col, 0.45f), 180)
                c.drawPath(Path().apply {
                    moveTo(x + bw, topY); lineTo(x + bw + d, topY - d * 0.6f); lineTo(x + bw + d, baseY - d * 0.6f); lineTo(x + bw, baseY); close()
                }, side)

                top.color = blend(col, Color.WHITE, 0.35f)
                c.drawPath(Path().apply {
                    moveTo(x, topY); lineTo(x + d, topY - d * 0.6f); lineTo(x + bw + d, topY - d * 0.6f); lineTo(x + bw, topY); close()
                }, top)

                // reflection on the glossy floor
                refl.shader = LinearGradient(0f, baseY, 0f, baseY + bh * 0.6f, withAlpha(col, 70), withAlpha(col, 0), Shader.TileMode.CLAMP)
                c.drawRect(x, baseY + 2f, x + bw, baseY + bh * 0.6f, refl)
            }

            if (!listening) {
                c.drawText(tr("Allow the microphone in Contour EQ to make this move with your music"), w / 2f, h * 0.78f, label)
            }
        }

        private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)
        private fun darken(color: Int, f: Float) = Color.rgb(
            (Color.red(color) * f).toInt(), (Color.green(color) * f).toInt(), (Color.blue(color) * f).toInt(),
        )
        private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
        )
    }
}
