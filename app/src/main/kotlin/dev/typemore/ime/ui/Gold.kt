package dev.typemore.ime.ui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/** 文乃 with the tall hat and the golden hair: bows and ribbons, a braid, a tassel on the hat. Her parts, in the order of PARTS: scripts/pixel.py. */
class Gold(sheet: IntArray) : Puppet(sheet, 61, 20, RAMPS, 0xFF211E4B.toInt()) {
    override val eyes = 41; override val tipX = 57; override val tipY = 13
    override val glitter = intArrayOf(0xFFE8B84A.toInt(), 0xFFB02C42.toInt(), 0xFFA287CB.toInt(), 0xFFF3D089.toInt())
    private val lilac = ramp(0); private val hair = ramp(1); private val gold = ramp(2); private val ink = ramp(3)
    private val ribbon = floatArrayOf(14.6f, 33f, 13.4f, 37.2f, 11.2f, 41.2f, 8.4f, 44.8f, 6f, 48.8f, 4.6f, 53.2f, 4.4f, 57.8f, 5.2f, 62.2f)
    private val ribbons = arrayOf(Chain(ribbon, 560f, 130f, 8f, .42f, -.18f, 2.7f), Chain(mirror(ribbon), 560f, 130f, 8f, .42f, -2.7f, .18f))
    private val braid = Chain(floatArrayOf(18.8f, 37f, 17.2f, 40.4f, 16.4f, 44.2f, 16.8f, 48f, 18.2f, 51.6f, 19.8f, 55f, 20.6f, 58.6f), 900f, 300f, 9f, .13f, -.12f, .5f)
    private val tassel = Chain(floatArrayOf(31f, 4f, 33f, 6.4f, 33.6f, 9.4f, 33.4f, 12.6f, 33.2f, 16f), 300f, 160f, 5f, .5f, -1.7f, 1.7f)

    override fun move(h: Float, up: Float, v: Float, tv: Float): Float {
        var top = 0f
        for (s in 0..1) { val c = ribbons[s]; val ax = c.rest[0] + aside(s); val ay = c.rest[1] + headY - up; if (!started) c.reset(ax, ay); top = maxOf(top, c.step(ax, ay, h, breeze * 26f, time + s * 1.3f)) }
        val bx = braid.rest[0] + headX + turn * 1.6f; if (!started) braid.reset(bx, braid.rest[1] - up); top = maxOf(top, braid.step(bx, braid.rest[1] + headY - up, h, breeze * 7f, time))
        val hx = tassel.rest[0] + headX + tip; if (!started) tassel.reset(hx, tassel.rest[1] - up); tassel.step(hx, tassel.rest[1] + headY - up, h, breeze * 6f, time); return top
    }

    private fun ribbon(s: Int) { val c = ribbons[s]
        strip(c, 1.7f, 2.9f, 2.4f, lilac[6]) { t, a -> val i = minOf(c.n - 2, t.toInt()); val bend = c.x[i + 1] - c.x[i]; val lit = if (s == 0) -a else a; val z = if (lit > .25f) 1 else if (lit > -.3f) 2 else 3; lilac[(z + (if (t < 1f) 2 else if (t in 5.6f..6.3f) 1 else 0) + (if (abs(bend) > 2.6f && a * bend < 0) -1 else 0)).coerceIn(0, 5)] } }


    /** A lobe of the plait: an ellipse of [a] across and [b] along the direction [ux], [uy]. */
    private fun lobe(cx: Float, cy: Float, a: Float, b: Float, ux: Float, uy: Float) {
        for (y in floor(cy - a - 1).toInt()..floor(cy + a + 1).toInt()) for (x in floor(cx - a - 1).toInt()..floor(cx + a + 1).toInt()) {
            fun d(px: Float, py: Float): Float { val dx = px - cx; val dy = py - cy; val e = (dx * -uy + dy * ux) / a; val f = (dx * ux + dy * uy) / b; return e * e + f * f }
            val mx = x + .5f; val my = y + .5f; if (d(mx, my) > 1f) continue; val rim = d(mx + 1, my) > 1f || d(mx - 1, my) > 1f || d(mx, my + 1) > 1f || d(mx, my - 1) > 1f; val s = (mx - cx) * .5f + (my - cy) * .9f
            set(x, y, hair[if (rim) (if (s < -.6f) 5 else 6) else if (s < -.5f) 1 else if (s < .7f) 2 else 4]) } }
    private fun plait() { val c = braid; val n = 9
        for (k in n downTo 0) { val t = k * (c.n - 1f) / n; val i = minOf(c.n - 2, t.toInt()); val f = t - i; val x = c.x[i] + (c.x[i + 1] - c.x[i]) * f; val y = c.y[i] + (c.y[i + 1] - c.y[i]) * f + lift; val ux = (c.x[i + 1] - c.x[i]) / c.len[i + 1]; val uy = (c.y[i + 1] - c.y[i]) / c.len[i + 1]
            if (k == n) { lobe(x + ux * 1.4f, y + uy * 1.4f, 1.9f, 3f, ux, uy); continue }; val z = if (k % 2 == 0) 1f else -1f; val big = if (k < 7) 1f else .88f; val g = z * .42f; val ca = cos(g); val sa = sin(g)
            lobe(x - uy * z * .95f, y + ux * z * .95f, 2.7f * big, 2.15f * big, ux * ca - uy * sa, uy * ca + ux * sa) } }
    private fun cord() { val c = tassel; for (i in 1..2) for (k in 0..4) { val f = k / 4f; val x = floor(c.x[i - 1] + (c.x[i] - c.x[i - 1]) * f).toInt(); val y = floor(c.y[i - 1] + (c.y[i] - c.y[i - 1]) * f + lift).toInt(); set(x, y, gold[2]); set(x + 1, y, gold[4]) }
        for (k in 0..8) { val f = 2 + k / 4f; val i = minOf(c.n - 2, f.toInt()); val x = c.x[i] + (c.x[i + 1] - c.x[i]) * (f - i); val y = c.y[i] + (c.y[i + 1] - c.y[i]) * (f - i) + lift; val w = 1.2f + k * .24f; for (v in floor(y - w).toInt()..floor(y + w).toInt()) for (u in floor(x - w).toInt()..floor(x + w).toInt()) { val d = hypot(u + .5f - x, v + .5f - y); if (d <= w) { if (d > w - .9f) { if (id0(u, v) != TASSEL) mark(u, v, gold[4]) } else mark(u, v, gold[if (u + .5f < x) 1 else 2]) } } } }
    private fun id0(x: Int, y: Int): Int { val u = x + OX; val v = y + OY; return if (u in 0 until W && v in 0 until H) id[v * W + u].toInt() else 0 }
    private fun mark(x: Int, y: Int, c: Int) { set(x, y, c); val u = x + OX; val v = y + OY; if (u in 0 until W && v in 0 until H) id[v * W + u] = TASSEL.toByte() }


    private fun face(dx: Int, dy: Int) {
        stamp(BLUSH, dx, dy)
        for (x0 in EYE) { val x = x0 + dx + lookX
            if (leaping) { set(x - 1, 42 + dy, ink[0]); set(x, 41 + dy, ink[0]); set(x + 1, 41 + dy, ink[0]); set(x + 2, 42 + dy, ink[0]); set(x - 1, 41 + dy, ink[1]); set(x + 2, 41 + dy, ink[1]) }
            else if (shut) { for (k in -1..2) set(x + k, 42 + dy + (if (k == 0 || k == 1) 1 else 0), ink[0]) }
            else for (k in 0..5) for (u in 0..1) set(x + u, 38 + k + dy + lookY, ink[if (k < 3) 0 else 1]) }
        if (leaping || waving) { for (k in -2..2) set(30 + dx + k, 46 + dy, ink[2]); for (k in -1..1) { set(30 + dx + k, 47 + dy, ink[3]); set(30 + dx + k, 48 + dy, ink[4]) }; set(28 + dx, 47 + dy, ink[2]); set(32 + dx, 47 + dy, ink[2]) } else for (k in -1..1) set(30 + dx + k, 47 + dy, ink[2])
    }
    override fun draw() {
        val hx = r(headX); val hy = headY; val far = if (turn > .4f) 1 else if (turn < -.4f) 0 else -1; val low = if (leaping) -1 else 0
        cord(); if (far >= 0) { ribbon(far); stamp(BOW + far, aside(far), hy) }
        stamp(BACK_HAIR, r(hx - turn * .7f), hy, tip * .3f, flare * .8f, 34f, 18f)
        cloak(CAPE, low)
        if (sitting) { legs(22, 34, SHIN, BOOT); stamp(LAP, 0, 0) }
        else { val up = if (leaping) -2 else 0; val out = if (leaping) 1 else 0; stamp(LEG, -out, up); stamp(LEG + 1, out, up); stamp(DRESS, 0, low, 0f, flare * .8f, 60f, 18f) }
        stamp(FLAPS, 0, low, 0f, flare, 60f, 12f); stamp(NECK, 0, 0); stamp(COLLAR, 0, 0); stamp(TIE, 0, 0)
        if (!leaping) { stamp(ARM, 0, 0); if (!waving) stamp(ARM + 1, 0, 0) }
        stamp(FACE, r(headX + turn * .8f), hy); face(r(headX + turn * 2.7f), hy); stamp(FRINGE, r(headX + turn * 1.6f), hy)
        stamp(HAT_PART, hx, hy, tip, 0f, 28f, -26f); stamp(PANEL, r(headX + turn * 2.4f), hy, on = HAT_PART); stamp(BAND, hx, hy)
        if (leaping) stamp(UP, 0, 0); if (leaping || waving) { val w = if (waving) r(sin(time * 15f) * 1.1f) else 0; if (waving) stamp(PEN, w, 0); stamp(UP + 1, w, 0) }
        plait(); for (s in 0..1) if (s != far) { ribbon(s); stamp(BOW + s, aside(s), hy) }
    }

    private companion object {
        val EYE = intArrayOf(24, 35)
        const val BACK_HAIR = 0; const val CAPE = 1; const val LEG = 2; const val DRESS = 4; const val LAP = 5; const val FLAPS = 6; const val NECK = 7; const val COLLAR = 8; const val TIE = 9; const val ARM = 10; const val UP = 12
        const val PEN = 14; const val FACE = 15; const val BLUSH = 16; const val FRINGE = 17; const val HAT_PART = 18; const val PANEL = 19; const val BAND = 20; const val BOW = 21; const val SHIN = 23; const val BOOT = 24; const val RAMPS = 27; const val TASSEL = 100
    }
}
