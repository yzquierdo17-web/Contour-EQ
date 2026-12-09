package com.contour.eq.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

/**
 * Drives [Light] from the gravity sensor. Your usual holding angle becomes "light from
 * above" (a slow-moving baseline), so only tilting away from it moves the light.
 */
class TiltLight(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var bx = Float.NaN; private var by = 0f
    private var sx = 0f; private var sy = 0f

    fun start() {
        sensor?.let { sm?.registerListener(this, it, if (Look.lowQuality) SensorManager.SENSOR_DELAY_UI else SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm?.unregisterListener(this)
        Light.tilt.value = Offset.Zero
    }

    override fun onSensorChanged(e: SensorEvent) {
        val gx = e.values[0]; val gy = e.values[1]
        if (bx.isNaN()) { bx = gx; by = gy }
        // baseline drifts to your holding angle over a few seconds
        bx += (gx - bx) * 0.008f; by += (gy - by) * 0.008f
        val k = Look.tiltSensitivity.coerceIn(0f, 2f) / 3.2f
        val tx = (-(gx - bx) * k).coerceIn(-1f, 1f)
        val ty = ((gy - by) * k).coerceIn(-1f, 1f)
        sx += (tx - sx) * 0.18f; sy += (ty - sy) * 0.18f
        val cur = Light.tilt.value
        if (abs(cur.x - sx) > 0.004f || abs(cur.y - sy) > 0.004f) Light.tilt.value = Offset(sx, sy)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
