package dev.typemore.ime.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dev.typemore.ime.Prefs
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Notices a sideways flick of the phone, which throws the keyboard to that side, and whether its owner is walking.
 *
 * A flick is a sharp sideways start followed by a sharp stop. How the phone is held does not matter: whatever stays
 * constant (gravity, in any direction) is subtracted, so it works the same standing, on one's back or on one's side,
 * and merely tilting or turning the phone never counts because nothing stops it sharply.
 * Pure arithmetic, separate from the sensor so that it can be tested with made-up motion.
 */
class HandLogic(private val force: () -> Int) {
    enum class Side { LEFT, RIGHT }
    private var last = 0L; private var ready = false
    private var gx = 0f; private var gy = 0f; private var gz = 0f          // what is constant: gravity
    private var mx = 0f; private var my = 0f; private var mz = 0f; private var stir = 0f
    private var vx = 0f; private var vy = 0f; private var vz = 0f          // speed gained lately, m/s
    private var toRight = 0f; private var toLeft = 0f                      // recent peak acceleration each way
    private var sign = 0; private var peak = 0f; private var start = 0f; private var stop = 0f; private var born = 0L; private var spent = false; private var sideways = false
    private var lastAt = -10_000L; private var lastSign = 0; private var lastPeak = 0f
    private var mean = 9.81f; private var energy = 0f
    var walking = false; private set
    /** How fast the last flick was, m/s. */
    var speed = 0f; private set

    fun reset() { ready = false; last = 0; energy = 0f; walking = false; vx = 0f; vy = 0f; vz = 0f; toRight = 0f; toLeft = 0f; stir = 0f; sign = 0; lastAt = -10_000L }

    /** @return the side to throw the keyboard to, or null. Acceleration in m/s² as the sensor gives it, [t] in milliseconds. */
    fun feed(x: Float, y: Float, z: Float, t: Long): Side? {
        val dt = if (last == 0L) .02f else ((t - last) / 1000f).coerceIn(.001f, .1f); last = t
        // Steps shake a hand-held phone by well over 1 m/s²; typing stays far below. Capped, or one flick would look like a walk.
        val mag = sqrt(x * x + y * y + z * z); mean += (mag - mean) * k(dt, 1f); val d = mag - mean; energy += (minOf(d * d, 4f) - energy) * k(dt, 1.2f)
        walking = if (walking) energy > .35f else energy > .9f
        if (!ready) { ready = true; gx = x; gy = y; gz = z; mx = x; my = y; mz = z; return null }

        // Readings that stop changing are gravity, wherever it points now; while they change, trust the old value.
        val q = k(dt, .06f); mx += (x - mx) * q; my += (y - my) * q; mz += (z - mz) * q
        stir += (abs(x - mx) + abs(y - my) + abs(z - mz) - stir) * k(dt, .1f); val still = stir < .9f
        val g = k(dt, if (still) .12f else 2.5f); gx += (x - gx) * g; gy += (y - gy) * g; gz += (z - gz) * g
        val ax = x - gx; val leak = exp(-dt / if (still) .08f else .6f)
        vx = vx * leak + ax * dt; vy = vy * leak + (y - gy) * dt; vz = vz * leak + (z - gz) * dt
        val fade = exp(-dt / .15f); toRight = max(ax, toRight * fade); toLeft = max(-ax, toLeft * fade)

        // One push = the speed going up in one direction and back down again.
        var out: Side? = null; val now = if (vx > .04f) 1 else if (vx < -.04f) -1 else 0
        if (sign != 0) {
            val v = sign * vx
            if (v > peak) { peak = v; start = max(start, if (sign > 0) toRight else toLeft); stop = 0f; sideways = v > 1.1f * max(abs(vy), abs(vz)) } else stop = max(stop, -sign * ax)
            // A wrist gets up to speed at once. An arm carrying the phone somewhere needs longer for the same speed, and has to be a lot rougher to count.
            val f = force().coerceIn(0, 2); val w = if (walking) 1.4f else 1f; val a = START[f] * w; val quick = peak <= start * .085f
            if (!spent && sideways && peak >= SPEED[f] * w && start >= (if (quick) a else a * 2.2f) && stop >= a * .6f && v <= peak * .5f && t - born <= 500) {
                spent = true
                // The hand swinging back, or shaking on, is part of the same gesture, unless it is clearly the stronger half: then the first was the run-up.
                if (t - lastAt > 650 || sign != lastSign && peak > lastPeak * 1.35f) { lastSign = sign; lastPeak = peak; speed = peak; out = if (sign > 0) Side.RIGHT else Side.LEFT }
                lastAt = t
            }
        }
        if (now != sign) { sign = now; peak = 0f; start = 0f; stop = 0f; born = t; spent = false; sideways = false }
        return out
    }
    private fun k(dt: Float, tau: Float) = dt / (tau + dt)
    /** Light, medium, strong: acceleration at the start (m/s²) and speed reached (m/s). */
    companion object { private val START = floatArrayOf(3.4f, 4.2f, 7f); private val SPEED = floatArrayOf(.17f, .25f, .38f) }
}

/** Listens only while the keyboard is visible and something needs it: 50 times a second for flicks, 15 for walking alone. */
class HandDetector(ctx: Context, private val onSide: (HandLogic.Side, Float) -> Unit, private val onWalk: (Boolean) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java); private val acc = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER); private var on = false; private var walk = false; private var flicks = false
    private val logic = HandLogic { Prefs.flickForce }
    fun set(active: Boolean, detectFlicks: Boolean) {
        if (acc == null || active == on && detectFlicks == flicks) return
        if (on) sm!!.unregisterListener(this); on = active; flicks = detectFlicks; logic.reset(); if (walk) { walk = false; onWalk(false) }
        if (active) sm!!.registerListener(this, acc, if (detectFlicks) SensorManager.SENSOR_DELAY_GAME else SensorManager.SENSOR_DELAY_UI)
    }
    override fun onSensorChanged(e: SensorEvent) {
        val s = logic.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000); if (s != null && flicks) onSide(s, logic.speed)
        val w = logic.walking && Prefs.walkAssist; if (w != walk) { walk = w; onWalk(w) }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
