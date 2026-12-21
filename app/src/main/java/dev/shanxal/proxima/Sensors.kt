// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.sqrt

/**
 * Motion and heading. "Moving" (walking) makes the signal filters trust new readings more; the heading
 * drives the direction sweep in homing mode. Sensors run only while something listens (start/stop).
 */
class Sensors(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val accel = sm?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val rotation = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val _moving = MutableStateFlow(false)
    val moving: StateFlow<Boolean> = _moving.asStateFlow()
    private val _heading = MutableStateFlow<Float?>(null)
    /** Compass heading in degrees (0 = north), null when there is no rotation sensor. */
    val heading: StateFlow<Float?> = _heading.asStateFlow()

    private var users = 0
    private var energy = 0.0
    private val rot = FloatArray(9)
    private val orient = FloatArray(3)

    val hasCompass: Boolean get() = rotation != null

    @Synchronized fun start() {
        if (users++ > 0) return
        accel?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        rotation?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    @Synchronized fun stop() {
        if (users == 0 || --users > 0) return
        sm?.unregisterListener(this)
        _moving.value = false
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val m = sqrt((e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble())
                energy = energy * 0.9 + m * 0.1
                val walking = energy > 0.6
                if (walking != _moving.value) _moving.value = walking
            }
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                SensorManager.getOrientation(rot, orient)
                _heading.value = ((Math.toDegrees(orient[0].toDouble()) + 360) % 360).toFloat()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
