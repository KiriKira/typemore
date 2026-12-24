package dev.typemore.ime.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import dev.typemore.ime.Prefs
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Notices a flick of the phone to one side, which throws the keyboard there, and whether its owner is walking.
 *
 * People do it in three ways, and what stays where it is makes the difference. The elbow: the forearm swings, and the phone
 * travels far along an arc. The wrist: the phone hardly travels but turns, like a door knob or a wiper. Nothing: the hand is
 * thrown sideways as a whole. So the gyroscope carries gravity and the speed gained so far along with every turn; what remains
 * is how fast the phone really travels along its arc, and to that comes how fast its face and its upper edge sweep sideways.
 * A flick is fast and over at once, while an arm that carries the phone somewhere takes its time. A hand that turns the phone
 * may also want to show it to somebody, so a light turn only counts when it comes straight back.
 * How the phone is held does not matter, so this works the same standing or on one's back.
 * Pure arithmetic, separate from the sensors so that it can be tested with made-up motion.
 */
class HandLogic(private val level: () -> Float) {
    enum class Side { LEFT, RIGHT }
    private var last = 0.0; private var lastTurn = 0.0; private var ready = false; private var gyro = false
    private var gx = 0f; private var gy = 0f; private var gz = 0f                          // gravity, in the phone's axes
    private var mx = 0f; private var my = 0f; private var mz = 0f; private var stir = 0f
    private var vx = 0f; private var vy = 0f; private var vz = 0f                          // speed gained lately, m/s
    private var wx = 0f; private var wy = 0f; private var wz = 0f                          // turning, rad/s
    // How hard the phone was accelerated and how far it had turned sideways, over the last moments.
    private val since = FloatArray(PAST); private val hard = FloatArray(PAST); private val way = FloatArray(PAST); private val rolled = FloatArray(PAST); private val nodded = FloatArray(PAST); private val spun = FloatArray(PAST); private var i = 0; private var turned = 0f; private var roll = 0f; private var nod = 0f; private var spin = 0f; private var start = 0.0
    // The push going on: which way, its speed over time, and the top speed with the share of it that goes sideways.
    private val at = FloatArray(200); private val v = FloatArray(200); private var n = 0
    private var sign = 0; private var peak = 0f; private var before = 0f; private var ended = 0.0; private var share = 0f; private var twist = 0f; private var deg = 0f; private var born = 0.0; private var spent = false
    // A push too light to count by itself, until the hand comes back.
    private var held = 0; private var heldForce = 0f; private var heldPeak = 0f; private var heldAt = 0.0
    private var px = 0f; private var py = 0f; private var pz = 0f; private var hx = 0f; private var hy = 0f; private var hz = 0f // how it was turning at the peak, now and then
    private var lastAt = -10.0; private var lastSign = 0; private var lastForce = 0f
    private var mean = 9.81f; private var energy = 0f
    var walking = false; private set
    /** How hard the last flick was, on the scale of [level] (0 to 1, more for very hard ones), and how fast in m/s. */
    var force = 0f; private set
    var speed = 0f; private set

    fun reset() { ready = false; gyro = false; last = 0.0; lastTurn = 0.0; energy = 0f; walking = false; vx = 0f; vy = 0f; vz = 0f; wx = 0f; wy = 0f; wz = 0f; stir = 0f; sign = 0; before = 0f; ended = 0.0; lastAt = -10.0; i = 0; turned = 0f; roll = 0f; nod = 0f; spin = 0f; held = 0 }

    /** From the gyroscope, rad/s; [t] in seconds. */
    fun turn(x: Float, y: Float, z: Float, t: Double) {
        val dt = if (gyro) (t - lastTurn).toFloat().coerceIn(0f, .1f) else 0f; lastTurn = t; gyro = true
        carry((x + wx) * .5f * dt, (y + wy) * .5f * dt, (z + wz) * .5f * dt); wx = x; wy = y; wz = z
    }
    /** The phone turned by this much, in radians. What stays put in the room turns the other way in the phone's axes. */
    private fun carry(a: Float, b: Float, c: Float) {
        var p = gx - (b * gz - c * gy) * .5f; var q = gy - (c * gx - a * gz) * .5f; var r = gz - (a * gy - b * gx) * .5f; gx -= b * r - c * q; gy -= c * p - a * r; gz -= a * q - b * p
        p = vx - (b * vz - c * vy) * .5f; q = vy - (c * vx - a * vz) * .5f; r = vz - (a * vy - b * vx) * .5f; vx -= b * r - c * q; vy -= c * p - a * r; vz -= a * q - b * p
        // Sideways is about the vertical for a phone held up, and about the screen's own axis for one that lies flat or hangs overhead.
        val yaw = (a * gx + b * gy + c * gz) / max(1f, sqrt(gx * gx + gy * gy + gz * gz)); turned -= if (abs(yaw) > abs(c)) yaw else c; roll += b; nod += a; spin += c
    }

    /** From the accelerometer, m/s²; [t] in seconds. @return the side to throw the keyboard to, or null. */
    fun feed(x: Float, y: Float, z: Float, t: Double): Side? {
        val dt = if (last == 0.0) .02f else (t - last).toFloat().coerceIn(.001f, .1f); last = t
        // Steps shake a hand-held phone by well over 1 m/s²; typing stays far below. Capped, or one flick would look like a walk.
        val mag = sqrt(x * x + y * y + z * z); mean += (mag - mean) * k(dt, 1f); val d = mag - mean; energy += (min(d * d, 4f) - energy) * k(dt, 1.2f)
        walking = if (walking) energy > .35f else energy > .9f
        if (!ready) { ready = true; gx = x; gy = y; gz = z; mx = x; my = y; mz = z; start = t; return null }

        // The two sensors do not report at the same moment, and in a flick the phone turns far in between.
        if (gyro) { val h = (t - lastTurn).toFloat().coerceIn(0f, .03f); carry(wx * h, wy * h, wz * h); lastTurn = max(lastTurn, t) }

        // Readings that stop changing are gravity, wherever it points now; while they change, trust what was known.
        // A long even push looks steady too, but then the pull is not the usual one, or the phone is turning.
        val q = k(dt, .06f); mx += (x - mx) * q; my += (y - my) * q; mz += (z - mz) * q
        stir += (abs(x - mx) + abs(y - my) + abs(z - mz) - stir) * k(dt, .1f); val still = stir < .95f && abs(d) < .4f && abs(wx) + abs(wy) + abs(wz) < 1.5f
        val g = k(dt, if (still) .5f else 6f); gx += (x - gx) * g; gy += (y - gy) * g; gz += (z - gz) * g
        val ax = x - gx; val ay = y - gy; val az = z - gz; val leak = exp(-dt / if (still) .12f else 2f); vx = vx * leak + ax * dt; vy = vy * leak + ay * dt; vz = vz * leak + az * dt
        val now = (t - start).toFloat(); val o = i++ and PAST - 1; since[o] = now; hard[o] = sqrt(ax * ax + ay * ay + az * az); rolled[o] = roll; nodded[o] = nod; spun[o] = spin; way[o] = turned

        // About the elbow the whole phone travels. About the wrist it hardly does: it turns, in the hand's plane like a wiper or
        // about its long side like a door knob, and then its upper edge and its face go sideways. A hand turned to the right
        // shows the screen to the right; an arm swung to the right shows it to the left, but travels much farther.
        val along = vx - TOP * wz; val knob = FACE * wy; val u = if (along * knob > 0 || abs(knob) > 2 * abs(along)) along + knob else along
        var out: Side? = null; val dir = if (u > .05f) 1 else if (u < -.05f) -1 else 0
        if (sign != 0 && !spent) {
            // The way back, turning back as well, tells a flick from a hand that turns to stay there. If it is the stronger half, the first was the run-up.
            if (held == -sign && sign * u < peak * .85f) { if (t - heldAt > .8) held = 0 else if (peak > heldPeak * .3f) { if (peak < heldPeak * 1.3f && px * hx + py * hy + pz * hz < 0) out = fire(held, heldForce, heldPeak, t); held = 0 } }
            val s = sign * u; if (n < at.size) { at[n] = (t - born).toFloat(); v[n++] = s } else spent = true
            if (s > peak) { peak = s; px = wx; py = wy; pz = wz; share = s / sqrt(u * u + vy * vy + vz * vz); twist = (((abs(knob) + TOP * abs(wz)) / s - .15f) / .35f).coerceIn(0f, 1f) }
            else if (s <= peak * FALL && t - born <= .7) {
                // When a long movement ends, a little of it is left over the other way.
                spent = true; if (born - ended < .15 && peak < before * .7f || under(now) > UNDER) share = 0f; val f = force(peak * FALL, now)
                if (out == null && share >= SHARE) { val alone = f - TURNED * twist; val back = f + BACK * twist * ((deg - 9f) / 7f).coerceIn(-1f, 1f); if (alone >= level()) out = fire(sign, back, peak, t) else if (back >= level()) { held = sign; heldForce = back; heldPeak = peak; heldAt = t; hx = px; hy = py; hz = pz } }
            }
        }
        if (dir != sign) { if (sign != 0) { before = peak; ended = t }; sign = dir; peak = abs(u); px = wx; py = wy; pz = wz; share = 0f; born = t; spent = false; at[0] = 0f; v[0] = abs(u); n = 1 }
        return out
    }
    /** How far the phone was turned in the half second before the last .3 s, in radians. */
    private fun under(now: Float): Float { var x = -1; for (b in 1..min(i, PAST - 1)) { val o = (i - b) and PAST - 1; val ago = now - since[o]; if (ago < .3f) continue; if (x < 0) x = o; if (ago > .8f || b == min(i, PAST - 1)) { val p = rolled[x] - rolled[o]; val q = nodded[x] - nodded[o]; val r = spun[x] - spun[o]; return sqrt(p * p + q * q + r * r) } }; return 0f }
    private fun fire(way: Int, f: Float, top: Float, t: Double): Side? {
        held = 0; var out: Side? = null
        // The hand swinging back, or shaking on, is part of the same gesture, unless it is clearly the stronger half: then the first was the run-up.
        val gap = t - lastAt; if (if (way == lastSign) gap > .65 else gap > 1.3 || f > lastForce + .07f) { lastSign = way; lastForce = f; force = f; speed = top; out = if (way > 0) Side.RIGHT else Side.LEFT }
        lastAt = t; return out
    }
    /** From the top speed and from how short the push was, measured where it passed [c] on the way up and on the way down, and from the last quarter second as a whole. */
    private fun force(c: Float, now: Float): Float {
        var j = n - 1; val end = at[j - 1] + (v[j - 1] - c) / max(1e-6f, v[j - 1] - v[j]) * (at[j] - at[j - 1]); j--
        while (j > 0 && v[j] > c) j--
        val begin = if (v[j] < c) at[j] + (c - v[j]) / max(1e-6f, v[j + 1] - v[j]) * (at[j + 1] - at[j]) else at[j]; val w = max(.02f, end - begin)
        var a = 1f; deg = 1f; for (b in 1..min(i, PAST - 1)) { val o = (i - b) and PAST - 1; if (now - since[o] > .25f) break; a = max(a, hard[o]); deg = max(deg, max(abs(turned - way[o]), abs(roll - rolled[o])) * 57.3f) }
        // Short, fast, and not just a twitch: a thumb rocks the phone just as quickly, but by a centimetre.
        val s = min(min(ln(peak * 1.83f / (w * w) / 50f) / ln(12f), ln(peak / (if (walking) 1.4f else 1f) / .25f) / ln(10f)), ln(peak * w * .89f / .026f) / 1.55f) + .15f * ln(a / 8f) + if (gyro) .12f * ln(min(deg, 50f) / 15f) else -.3f // without a gyroscope, tilting is harder to tell apart
        return (s + .7f) / 1.8f
    }
    private fun k(dt: Float, tau: Float) = dt / (tau + dt)
    private companion object {
        /** From the middle of the phone towards its upper edge, in metres. */
        const val TOP = .04f
        /** From the axis of the forearm to the screen and on to where the eye sees it turn. */
        const val FACE = .08f
        /** What it counts that the hand came back at once, and that the phone was turned rather than moved. */
        const val BACK = .17f
        const val TURNED = .17f
        /** A phone that has been turning for a while, by this much (radians), is not being flicked: somebody turns over in bed. */
        const val UNDER = .6f
        /** Readings remembered: more than .8 s at 200 a second. */
        const val PAST = 256
        /** Judged once the speed is down to this part of the top speed. */
        const val FALL = .45f
        /** The part of the speed that has to go sideways. Small, because a phone is held at an angle to the arm. */
        const val SHARE = .3f
    }
}

/** Listens only while something needs it: 100 times a second for flicks, since the wrist takes a tenth of a second, 15 for walking alone, which does without the gyroscope. */
class HandDetector(ctx: Context, private val level: () -> Float, private val rotation: () -> Int, private val onSide: (HandLogic.Side, HandLogic) -> Unit, private val onWalk: (Boolean) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java); private val acc = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER); private val gyro = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var on = false; private var walk = false; private var flicks = false; private var turned = 0; private var looked = 0L
    private val logic = HandLogic(level)
    val works get() = acc != null
    fun set(active: Boolean, detectFlicks: Boolean) {
        if (acc == null || active == on && detectFlicks == flicks) return
        if (on) sm!!.unregisterListener(this); on = active; flicks = detectFlicks; logic.reset(); looked = 0; if (walk) { walk = false; onWalk(false) }
        if (active) { val rate = if (detectFlicks) 10_000 else SensorManager.SENSOR_DELAY_UI; sm!!.registerListener(this, acc, rate); if (detectFlicks && gyro != null) sm.registerListener(this, gyro, rate) }
    }
    override fun onSensorChanged(e: SensorEvent) {
        // Sideways is sideways on the screen; the sensors keep to the phone however the screen is turned.
        if (abs(e.timestamp - looked) > 1_000_000_000) { looked = e.timestamp; val r = rotation(); if (r != turned) { turned = r; logic.reset() } }
        val a = e.values[0]; val b = e.values[1]; val z = e.values[2]; val t = e.timestamp / 1e9
        val x = when (turned) { Surface.ROTATION_90 -> -b; Surface.ROTATION_180 -> -a; Surface.ROTATION_270 -> b; else -> a }; val y = when (turned) { Surface.ROTATION_90 -> a; Surface.ROTATION_180 -> -b; Surface.ROTATION_270 -> -a; else -> b }
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) { logic.turn(x, y, z, t); return }
        val s = logic.feed(x, y, z, t); if (s != null && flicks) onSide(s, logic)
        val w = logic.walking && Prefs.walkAssist; if (w != walk) { walk = w; onWalk(w) }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
