package dev.hayate.ime.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dev.hayate.ime.Prefs
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Decides from tilt which hand the phone is in, and from bounce whether its owner is walking.
 * Pure arithmetic, separate from the sensor so that it can be tested with recorded motion.
 */
class HandLogic(private val angle: () -> Float, private val reverse: () -> Boolean) {
    enum class Side { LEFT, RIGHT }
    private var roll = 0f; private var base = 0f; private var ready = false; private var last = 0L; private var since = 0L; private var armed = true
    private var mean = G; private var energy = 0f
    var walking = false; private set

    fun reset() { ready = false; since = 0; armed = true; energy = 0f; walking = false; last = 0 }

    /** @return the side to move to, or null. [t] in milliseconds. */
    fun feed(x: Float, y: Float, z: Float, t: Long): Side? {
        val dt = if (last == 0L) .06f else ((t - last) / 1000f).coerceIn(.001f, .5f); last = t
        val mag = sqrt(x * x + y * y + z * z); mean += (mag - mean) * minOf(1f, dt / 1f); val d = mag - mean; energy += (d * d - energy) * minOf(1f, dt / 1.2f)
        // Steps shake a hand-held phone by well over 1 m/s²; typing alone stays far below. Hysteresis avoids flapping.
        walking = if (walking) energy > .35f else energy > .9f

        // Sideways tilt: positive when the right edge is lower. Undefined when the screen faces sideways or down.
        if (hypot(x, hypot(y, z)) < 4f || z < -3f) return null
        val now = Math.toDegrees(atan2(-x, hypot(y, z)).toDouble()).toFloat()
        if (!ready) { roll = now; base = now; ready = true; return null }
        roll += (now - roll) * minOf(1f, dt / (if (walking) .28f else .16f))
        val off = roll - base; val need = angle() + if (walking) 4f else 0f
        // The resting pose drifts slowly (lying down, leaning); learn it, but not from the gesture itself.
        base += off * minOf(1f, dt / (if (abs(off) > need * .6f) 12f else 4f))
        if (abs(off) < need * .45f) { armed = true; since = 0; return null }
        if (!armed || abs(off) < need) { if (abs(off) < need) since = 0; return null }
        if (since == 0L) { since = t; return null }
        if (t - since < HOLD_MS) return null
        armed = false; since = 0; return if ((off > 0) != reverse()) Side.RIGHT else Side.LEFT
    }
    companion object { private const val G = 9.81f; const val HOLD_MS = 180 }
}

/** Listens only while the keyboard is visible and something needs it; at 16 Hz the cost is negligible. */
class HandDetector(ctx: Context, private val onSide: (HandLogic.Side) -> Unit, private val onWalk: (Boolean) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java); private val acc = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER); private var on = false; private var walk = false
    private val logic = HandLogic({ Prefs.tiltAngle.toFloat() }, { Prefs.tiltReverse })
    var sides = false
    fun set(active: Boolean, detectSides: Boolean) { sides = detectSides; if (active == on || acc == null) return; on = active; if (active) { logic.reset(); sm!!.registerListener(this, acc, SensorManager.SENSOR_DELAY_UI) } else { sm!!.unregisterListener(this); if (walk) { walk = false; onWalk(false) } } }
    override fun onSensorChanged(e: SensorEvent) { val s = logic.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000); if (s != null && sides) onSide(s); val w = logic.walking && Prefs.walkAssist; if (w != walk) { walk = w; onWalk(w) } }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
