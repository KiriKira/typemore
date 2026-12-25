package dev.typemore.ime.ui

import kotlin.math.abs
import kotlin.math.sin

/**
 * 文乃 with the wide hat and the silver hair. The brim of the hat is one bent plate: it tilts with a turn of the head and flaps with a
 * jump, and the golden drops along it each swing on their own. Beside her cheeks hang two plaits rolled into rings, from under
 * the hat two long ribbons. Her parts, in the order of PARTS: scripts/pixel_silver.py.
 */
class Silver(sheet: IntArray) : Puppet(sheet, 79, 24, RAMPS, 0xFF1F1E42.toInt()) {
    override val eyes = 40; override val tipX = 76; override val tipY = 25; override val stars get() = true
    override val glitter = intArrayOf(0xFFF0B64F.toInt(), 0xFFFBD98A.toInt(), 0xFFE39A3C.toInt())
    private val cream = ramp(0); private val ink = ramp(1)
    private val ribbon = floatArrayOf(19.6f, 38f, 17f, 42.2f, 14.6f, 46.2f, 12.6f, 50.2f, 11.2f, 54.2f, 10.4f, 58.2f, 10.2f, 62f, 10.4f, 65.8f)
    private val ribbons = arrayOf(Chain(ribbon, 480f, 105f, 7.5f, .42f, -.18f, 2.1f), Chain(mirror(ribbon), 480f, 105f, 7.5f, .42f, -2.1f, .18f))

    /** Something small on a spring. */
    private class Spring(val k: Float, val drag: Float, val most: Float) { var at = 0f; var v = 0f; fun step(h: Float, to: Float) { v += ((to - at) * k - v * drag) * h; at = (at + v * h).coerceIn(-most, most) } }
    /** How far the brim is tilted and bent, in pixels at its ends, and the rolled up tip of the hat. */
    private val roll = Spring(170f, 13f, 3f); private val flap = Spring(230f, 11f, 4f); private val curl = Spring(150f, 6f, 4f)
    private val ringX = Array(2) { Spring(190f, 7f, 3f) }; private val ringY = Array(2) { Spring(260f, 11f, 2.4f) }
    private val dropX = Array(HANGS.size) { Spring(130f, 4.5f, 3.2f) }; private val dropY = Array(HANGS.size) { Spring(240f - it * 5, 10f, 3f) }

    override fun move(h: Float, up: Float, v: Float, tv: Float): Float {
        var top = 0f; val fall = (v / 244).coerceIn(-1.2f, 1.2f)           // 1 as fast as a jump begins, -1 as it ends
        roll.step(h, -turn * 1.7f); flap.step(h, if (fall < 0) fall * 3f else fall * 1.7f); curl.step(h, fall * 2.6f + breeze * .5f * sin(time * 1.6f)); curl.v += tv * h * 3f
        for (s in 0..1) {
            val c = ribbons[s]; val ax = c.rest[0] + aside(s); val ay = c.rest[1] + headY - up + bend(c.rest[0].toInt()); if (!started) c.reset(ax, ay); top = maxOf(top, c.step(ax, ay, h, breeze * 18f, time + s * 1.3f))
            ringX[s].at -= tv * h * 1.5f; ringX[s].step(h, breeze * .7f * sin(time * 1.9f + s)); ringY[s].step(h, fall * 2.2f)
        }
        // What hangs stays behind for a moment when its hook moves, and the breeze goes along the row like a wave.
        for (i in HANGS.indices) { dropX[i].at -= tv * h * 2f; dropX[i].step(h, breeze * 1.05f * sin(time * 2.1f - i * .62f)); dropY[i].step(h, minOf(0f, fall * 2.8f)) }
        return top
    }

    // ------------------------------------------------------------------------------------------ drawing

    /** How much lower the hat is in column [x] of the parts. */
    private fun bend(x: Int): Int { val u = (x + .5f - MID) / 34f; return r(roll.at * u + flap.at * u * u) }
    /** A part of the hat, bent like the brim; what is high up leans with the tip. [over] draws only over the hat itself. */
    private fun worn(i: Int, dx: Int, dy: Int, over: Boolean = false) {
        val p = parts[i]
        for (sx in 0 until p.w) { val x = p.x + sx; val b = bend(x) + if (i == CROWN && x > 52) r(curl.at * (x - 52) / 12f) else 0
            for (sy in 0 until p.h) { val c = p.p[sy * p.w + sx]; if (c == 0) continue; val y = p.y + sy + b; val f = (22 - y) / 22f; val m = if (f > 0) r(tip * f * f) else 0
                if (over) { val u = x + m + dx + OX; val v = y + dy + OY; if (u !in 0 until W || v !in 0 until H) continue; val q = v * W + u; if (id[q].toInt() != CROWN && id[q].toInt() != BRIM || px[q] == edge) continue }
                val u = x + m + dx + OX; val v = y + dy + OY; if (u in 0 until W && v in 0 until H) { px[v * W + u] = c; id[v * W + u] = i.toByte() } } }
    }
    private fun drops(from: Int, to: Int, dx: Int, dy: Int) { val p = parts[DROP]
        for (i in from until to) { val x = HANGS[i]; val y = ROWS[i] + bend(x) + dy; val a = dropX[i].at; val b = dropY[i].at
            for (sy in 0 until p.h) { val u = x - 1 + r(a * sy / 6f) + dx; val v = y + sy + r(b * minOf(1f, sy / 2f)); for (sx in 0 until p.w) { val c = p.p[sy * p.w + sx]; if (c != 0) set(u + sx, v, c) } } } }
    private fun ribbon(s: Int) { val c = ribbons[s]
        strip(c, 2f, 3.15f, 2.3f, cream[6]) { t, a -> val i = minOf(c.n - 2, t.toInt()); val side = c.x[i + 1] - c.x[i]; val lit = if (s == 0) -a else a; val z = if (lit > .3f) 0 else if (lit > -.35f) 1 else 2; cream[(z + (if (t < .9f) 3 else if (t < 1.7f) 1 else if (t in 5.5f..6.2f && abs(a) < .5f) 1 else 0) + (if (abs(side) > 2.6f && a * side < 0) -1 else 0)).coerceIn(0, 4)] } }

    private fun face(dx: Int, dy: Int) {
        stamp(BLUSH, dx, dy); val happy = leaping || glad
        for (s in 0..1) { val x = EYE[s] + dx + lookX
            if (happy || wink && s == 1) { for (k in -1..1) set(x + k, 39 + dy, ink[0]); for (k in intArrayOf(-2, -1, 1, 2)) set(x + k, 40 + dy, ink[0]); set(x - 2, 41 + dy, ink[0]); set(x + 2, 41 + dy, ink[0]) }
            else if (shut) { for (k in -2..2) set(x + k, 41 + dy + (if (abs(k) < 2) 1 else 0), ink[0]) }
            else for (k in 0..6) for (u in -1..1) set(x + u, 37 + k + dy + lookY, ink[if (k < 3) 0 else 1]) }
        val m = 39 + dx; val y = 46 + dy
        if (leaping || waving) { for (k in -2..2) set(m + k, y, ink[2]); for (k in -1..1) { set(m + k, y + 1, ink[3]); set(m + k, y + 2, ink[4]) }; set(m - 2, y + 1, ink[2]); set(m + 2, y + 1, ink[2]) }
        else if (glad || wink) { set(m - 2, y, ink[2]); set(m + 2, y, ink[2]); for (k in -1..1) set(m + k, y + 1, ink[2]) } else for (k in -1..1) set(m + k, y + 1, ink[2])
    }
    override fun draw() {
        val hx = r(headX); val hy = headY; val near = if (turn > .4f) 0 else if (turn < -.4f) 1 else -1; val low = if (leaping) -1 else 0; val hat = r(headX * 1.2f)
        for (s in 0..1) if (s != near) ribbon(s)
        cloak(CAPE, low); worn(UNDER, hat, hy); stamp(BACK_HAIR, r(hx - turn * .7f), hy)
        if (sitting) { legs(31, 42, SHIN, BOOT); stamp(LAP, 0, 0) }
        else { val up = if (leaping) -2 else 0; val out = if (leaping) 1 else 0; stamp(LEG, -out, up); stamp(LEG + 1, out, up); stamp(DRESS, 0, low, 0f, flare * .8f, 64f, 18f) }
        stamp(CORSET, 0, 0); stamp(FLAPS, 0, low, 0f, flare, 62f, 12f); stamp(NECK, 0, 0); stamp(COLLAR, 0, 0)
        if (!leaping) { stamp(ARM, 0, 0); if (!waving) stamp(ARM + 1, 0, 0) }
        if (near >= 0) ribbon(near); drops(FRONT, HANGS.size, hat, hy)
        for (s in 0..1) stamp(RING + s, r(headX * .7f), hy + r(ringY[s].at), ringX[s].at, 0f, 41f, 12f)
        stamp(FACE, r(headX + turn * .8f), hy); face(r(headX + turn * 2.7f), hy); stamp(FRINGE, r(headX + turn * 1.6f), hy)
        worn(CROWN, hat, hy); worn(BRIM, hat, hy); worn(BEADS, r(headX + turn * 1.6f), hy, true); drops(0, FRONT, hat, hy)
        if (leaping) stamp(UP, 0, 0); if (leaping || waving) { val w = if (waving) r(sin(time * 15f) * 1.1f) else 0; if (waving) stamp(QUILL, w, 0); stamp(UP + 1, w, 0) }
    }

    companion object {
        private val EYE = intArrayOf(32, 46)
        /** The column of every drop and the row it hangs from: [FRONT] along the front of the brim, the others behind it. */
        val HANGS = intArrayOf(6, 12, 18, 23, 29, 35, 40, 44, 50, 56, 62, 67, 72, 9, 14); val ROWS = intArrayOf(28, 26, 25, 25, 26, 27, 29, 30, 32, 34, 35, 35, 34, 33, 37); const val FRONT = 13
        private const val UNDER = 0; private const val BACK_HAIR = 1; private const val RING = 2; private const val CAPE = 4; private const val LEG = 5; private const val DRESS = 7; private const val LAP = 8; private const val FLAPS = 9; private const val NECK = 10; private const val CORSET = 11; private const val COLLAR = 12; private const val ARM = 13; private const val UP = 15; private const val QUILL = 17
        private const val FACE = 18; private const val BLUSH = 19; private const val FRINGE = 20; private const val CROWN = 21; private const val BRIM = 22; private const val BEADS = 23; private const val DROP = 24; private const val SHIN = 25; private const val BOOT = 26; private const val RAMPS = 29
    }
}
