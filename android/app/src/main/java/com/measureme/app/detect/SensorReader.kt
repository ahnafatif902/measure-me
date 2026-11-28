package com.measureme.app.detect

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.measureme.app.pipeline.Tilt
import com.measureme.app.pipeline.TiltMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SensorReader, the phone's live orientation from the platform-fused gravity
 * sensor, used while the camera screen is open.
 *
 * TYPE_GRAVITY is the fused gravity vector, already filtered from hand-shake
 * noise, so it is stable enough to drive the level chip and the ±8° hard
 * shutter gate. If the device has no gravity sensor, [liveTilt] stays null and
 * the gate stays closed; the app never guesses a tilt.
 */
class SensorReader(context: Context) : SensorEventListener {

    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gravity = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)

    private val _liveTilt = MutableStateFlow<Tilt?>(null)

    /** Live orientation while the camera screen is open; null between runs. */
    val liveTilt: StateFlow<Tilt?> = _liveTilt.asStateFlow()

    /** Snapshot the latest fused orientation at shutter time. */
    fun snapshot(): Tilt? = _liveTilt.value

    fun start() {
        val m = manager ?: return
        val s = gravity ?: return
        _liveTilt.value = null
        // SENSOR_DELAY_UI ≈ 16 Hz: plenty for a still photo, negligible cost.
        m.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        manager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GRAVITY) return
        val tilt = TiltMath.fromGravity(event.values[0], event.values[1], event.values[2])
        // Confined value assignment from the sensor thread; collectors see it
        // within one frame at the ~16 Hz sample rate.
        _liveTilt.value = tilt
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
