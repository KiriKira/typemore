package dev.typemore.ime.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 文乃, put together from parts on a small grid of pixels. A turn of the head slides face, hair and hat over each other by
 * different amounts, a fall widens cape and hair row by row, and ribbons, braid and tassel are chains with some inertia,
 * drawn along their curve. Everything ends on whole pixels, so it still looks drawn pixel by pixel.
 *
 * [sheet] holds the parts side by side, [SW] x [SH] each, in the order of PARTS in scripts/pixel.py.
 */
class Puppet(sheet: IntArray) {
    private class Part(val x: Int, val y: Int, val w: Int, val h: Int, val p: IntArray)
    private val row = sheet.size / SH
    private fun cut(i: Int): Part { var l = SW; var t = SH; var r = -1; var b = -1; for (y in 0 until SH) for (x in 0 until SW) if (sheet(i, x, y) != 0) { l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y) }
        return if (r < 0) Part(0, 0, 0, 0, IntArray(0)) else Part(l, t, r - l + 1, b - t + 1, IntArray((r - l + 1) * (b - t + 1)) { sheet(i, l + it % (r - l + 1), t + it / (r - l + 1)) }) }
    private var src: IntArray? = sheet
    private fun sheet(i: Int, x: Int, y: Int): Int { val c = src!![y * row + i * SW + x]; return if (c ushr 24 > 127) c or (0xFF shl 24) else 0 }
    private val parts = Array(row / SW) { cut(it) }
    private fun ramp(y: Int, n: Int) = IntArray(n) { sheet(RAMPS, it, y) }
    private val lilac = ramp(0, 7); private val hair = ramp(1, 8); private val gold = ramp(2, 5); private val ink = ramp(3, 6)
    init { src = null }

    /** The picture: opaque pixels, or 0. Column [OX] and row [OY] are 0, 0 of the parts. */
    val px = IntArray(W * H)
    private val id = ByteArray(W * H); private val dist = FloatArray(W * H); private val along = FloatArray(W * H); private val across = FloatArray(W * H)

    // What she does. Everything is measured in pixels of the grid.
    /** Where the head points: -1 left to 1 right, and up or down. */
    var turn = 0f; var nod = 0f
    /** Where the eyes look, on top of that. */
    var lookX = 0; var lookY = 0
    var sitting = false; var leaping = false; /** The pen up in the air. */ var waving = false; var shut = false
    /** Height above the place she stands or sits on. */
    var lift = 0f
    /** Seconds; moves breath, legs and the breeze. */
    var time = 0f; var breeze = 0f; /** How far the legs swing, 0 to 1. */ var swing = 0f
    private var tip = 0f; private var tipV = 0f; private var flare = 0f; private var flareV = 0f; private var lastLift = 0f; private var lastTurn = 0f

    /**
     * A string of points that would like to keep its shape, but has to be pulled along. [k0] at the root, [k1] at the end. Every link
     * bends at most [bend] further than the one above it, so there are curves but no corners; none turns more than [lo] or [hi] from how it hangs.
     */
    private class Chain(val rest: FloatArray, val k0: Float, val k1: Float, val drag: Float, val bend: Float, val lo: Float, val hi: Float) {
        val n = rest.size / 2; val x = FloatArray(n); val y = FloatArray(n); val vx = FloatArray(n); val vy = FloatArray(n); val len = FloatArray(n) { if (it == 0) 0f else hypot(rest[it * 2] - rest[it * 2 - 2], rest[it * 2 + 1] - rest[it * 2 - 1]) }
        fun reset(ax: Float, ay: Float) { for (i in 0 until n) { x[i] = ax + rest[i * 2] - rest[0]; y[i] = ay + rest[i * 2 + 1] - rest[1]; vx[i] = 0f; vy[i] = 0f } }
        /** Speed of the fastest point. */
        fun step(ax: Float, ay: Float, dt: Float, wind: Float, t: Float): Float {
            x[0] = ax; y[0] = ay; var top = 0f; var turned = 0f
            for (i in 1 until n) {
                val f = i / (n - 1f); val k = k0 + (k1 - k0) * f; val ox = x[i]; val oy = y[i]; val w = wind * f
                vx[i] += (k * (x[i - 1] + rest[i * 2] - rest[i * 2 - 2] - ox) - drag * (vx[i] - w * sin(t * 2.3f - i * .7f))) * dt; vy[i] += (k * (y[i - 1] + rest[i * 2 + 1] - rest[i * 2 - 1] - oy) - drag * (vy[i] - w * .35f * cos(t * 1.7f - i * .9f))) * dt
                val dx = ox + vx[i] * dt - x[i - 1]; val dy = oy + vy[i] * dt - y[i - 1]; val rx = rest[i * 2] - rest[i * 2 - 2]; val ry = rest[i * 2 + 1] - rest[i * 2 - 1]
                turned = atan2(rx * dy - ry * dx, rx * dx + ry * dy).coerceIn(maxOf(lo, turned - bend), minOf(hi, turned + bend)); val c = cos(turned); val s = sin(turned); val nx = x[i - 1] + rx * c - ry * s; val ny = y[i - 1] + rx * s + ry * c
                vx[i] = ((nx - ox) / dt).coerceIn(-900f, 900f); vy[i] = ((ny - oy) / dt).coerceIn(-900f, 900f); x[i] = nx; y[i] = ny; top = maxOf(top, abs(vx[i]) + abs(vy[i]))
            }
            return top
        }
    }
    private fun mirror(a: FloatArray) = FloatArray(a.size) { if (it % 2 == 0) SW - a[it] else a[it] }
    private val ribbon = floatArrayOf(14.6f, 33f, 13.4f, 37.2f, 11.2f, 41.2f, 8.4f, 44.8f, 6f, 48.8f, 4.6f, 53.2f, 4.4f, 57.8f, 5.2f, 62.2f)
    private val ribbons = arrayOf(Chain(ribbon, 560f, 130f, 8f, .42f, -.18f, 2.7f), Chain(mirror(ribbon), 560f, 130f, 8f, .42f, -2.7f, .18f))
    private val braid = Chain(floatArrayOf(18.8f, 37f, 17.2f, 40.4f, 16.4f, 44.2f, 16.8f, 48f, 18.2f, 51.6f, 19.8f, 55f, 20.6f, 58.6f), 900f, 300f, 9f, .13f, -.12f, .5f)
    private val tassel = Chain(floatArrayOf(31f, 4f, 33f, 6.4f, 33.6f, 9.4f, 33.4f, 12.6f, 33.2f, 16f), 300f, 160f, 5f, .5f, -1.7f, 1.7f)
    private var started = false

    private fun r(v: Float) = floor(v + .5f).toInt()
    private val headX get() = turn * 1.1f
    private fun bowX(s: Int) = r(headX) + (if (s == 0) 1 else -1) * r(abs(turn) * 1.8f)
    private fun breath() = if (leaping) 0 else if (sin(time * 2.4f) > .1f) 1 else 0
    private val headY get() = breath() + r(nod * .8f)

    /** Moves on by [dt] seconds, and tells how fast the fastest thing is, in pixels per second. */
    fun step(dt: Float): Float {
        if (dt <= 0f) return 0f; val n = maxOf(1, (dt * 240 + .5f).toInt()); val h = dt / n; var top = 0f; val l0 = lastLift; val v = (lift - l0) / dt; val tv = (turn - lastTurn) / dt; lastTurn = turn; time += dt
        for (k in 1..n) {
            // Seen from her, the ground moves: chains live in the room, so their roots go up and down with her.
            val up = l0 + (lift - l0) * k / n
            for (s in 0..1) { val c = ribbons[s]; val ax = c.rest[0] + bowX(s); val ay = c.rest[1] + headY - up; if (!started) c.reset(ax, ay); val q = c.step(ax, ay, h, breeze * 26f, time + s * 1.3f); if (k == n) top = maxOf(top, q) }
            val bx = braid.rest[0] + headX + turn * 1.6f; if (!started) braid.reset(bx, braid.rest[1] - up); val q = braid.step(bx, braid.rest[1] + headY - up, h, breeze * 7f, time); if (k == n) top = maxOf(top, q)
            val hx = tassel.rest[0] + headX + tip; if (!started) tassel.reset(hx, tassel.rest[1] - up); tassel.step(hx, tassel.rest[1] + headY - up, h, breeze * 6f, time); started = true
            tipV += (-tv * 1.3f - tip) * 190f * h - tipV * 9f * h; tip = (tip + tipV * h).coerceIn(-4f, 4f)
            val open = if (v < 0) minOf(.2f, -v / 1500f) else maxOf(-.07f, -v / 4200f); flareV += (open - flare) * 420f * h - flareV * 17f * h; flare += flareV * h
        }
        lastLift = lift; return maxOf(top, abs(tipV) * 2, abs(flareV) * 30)
    }

    // ------------------------------------------------------------------------------------------ drawing

    /** One part, moved by [dx], [dy]; below (or, for the hat, above) row [from] it leans and widens more and more over [over] rows. */
    private fun stamp(i: Int, dx: Int, dy: Int, lean: Float = 0f, widen: Float = 0f, from: Float = 0f, over: Float = 1f, on: Int = 0, end: Int = SH) {
        val p = parts[i]
        for (sy in 0 until minOf(p.h, end - p.y)) {
            val y = p.y + sy + dy + OY; if (y !in 0 until H) continue; val f = ((p.y + sy - from) / over).coerceIn(0f, 1.2f); val w = 1 + widen * f; val m = lean * f * f; val o = sy * p.w; val line = y * W
            if (w == 1f && m == 0f) { for (sx in 0 until p.w) { val c = p.p[o + sx]; if (c != 0) dot(line, p.x + sx + dx + OX, c, i, on) }; continue }
            val a = floor((p.x - MID) * w + MID + m).toInt(); val b = floor((p.x + p.w - MID) * w + MID + m).toInt()
            for (x in a..b) { val sx = floor((x + .5f - m - MID) / w + MID).toInt() - p.x; if (sx < 0 || sx >= p.w) continue; val c = p.p[o + sx]; if (c != 0) dot(line, x + dx + OX, c, i, on) }
        }
    }
    private fun dot(line: Int, x: Int, c: Int, i: Int, on: Int) { if (x !in 0 until W) return; val q = line + x; if (on != 0 && (id[q].toInt() != on || px[q] == EDGE)) return; px[q] = c; id[q] = i.toByte() }
    private fun set(x: Int, y: Int, c: Int) { val u = x + OX; val v = y + OY; if (u in 0 until W && v in 0 until H) { px[v * W + u] = c; id[v * W + u] = 0 } }

    /** The band of [c] with a width of [w0] to [w1] on both sides of its middle, cut out at the end; [t] is a shade for how far along, how far across. */
    private inline fun strip(c: Chain, w0: Float, w1: Float, notch: Float, line: Int, shade: (Float, Float) -> Int) {
        var l = 1e9f; var r = -1e9f; var t = 1e9f; var b = -1e9f; val oy = lift + OY; for (i in 0 until c.n) { l = minOf(l, c.x[i]); r = maxOf(r, c.x[i]); t = minOf(t, c.y[i]); b = maxOf(b, c.y[i]) }
        val x0 = maxOf(1, (l + OX - w1 - 1).toInt()); val x1 = minOf(W - 2, (r + OX + w1 + 1).toInt()); val y0 = maxOf(1, (t + oy - w1 - 1).toInt()); val y1 = minOf(H - 2, (b + oy + w1 + 1).toInt()); if (x1 < x0 || y1 < y0) return
        for (y in y0 - 1..y1 + 1) for (x in x0 - 1..x1 + 1) dist[y * W + x] = 1e9f
        for (i in 1 until c.n) {
            val ax = c.x[i - 1] + OX; val ay = c.y[i - 1] + oy; val ux = (c.x[i] - c.x[i - 1]) / c.len[i]; val uy = (c.y[i] - c.y[i - 1]) / c.len[i]; val m = w1 + 1
            for (y in maxOf(y0, (minOf(ay, c.y[i] + oy) - m).toInt())..minOf(y1, (maxOf(ay, c.y[i] + oy) + m).toInt())) for (x in maxOf(x0, (minOf(ax, c.x[i] + OX) - m).toInt())..minOf(x1, (maxOf(ax, c.x[i] + OX) + m).toInt())) {
                val qx = x + .5f - ax; val qy = y + .5f - ay; val a = qx * ux + qy * uy; if (a > c.len[i] && i == c.n - 1) continue; val s = a.coerceIn(0f, c.len[i]); val ex = qx - ux * s; val ey = qy - uy * s; val d = ex * ex + ey * ey; val q = y * W + x
                if (d < dist[q]) { val at = i - 1 + s / c.len[i]; val wide = w0 + (w1 - w0) * minOf(1f, at / (c.n - 1)); val side = (qx * -uy + qy * ux) / wide; if (d > wide * wide || i == c.n - 1 && c.len[i] - s < notch * (1 - abs(side))) continue; dist[q] = d; along[q] = at; across[q] = side } } }
        for (y in y0..y1) for (x in x0..x1) { val q = y * W + x; if (dist[q] > 1e8f) continue
            px[q] = if (dist[q - 1] > 1e8f || dist[q + 1] > 1e8f || dist[q - W] > 1e8f || dist[q + W] > 1e8f) line else shade(along[q], across[q]); id[q] = 0 }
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
    /** Two legs over the edge, swinging in turn: what comes forward gets shorter and shows its sole. */
    private fun legs() { for (s in 0..1) { val a = sin(time * (2 * PI / 1.7).toFloat() + s * 2.7f) * .95f * swing; val n = r(9f * cos(a * .85f)) - (if (a < 0) 1 else 0); val x = (if (s == 0) 22 else 34) + r(a * .7f) * (if (s == 0) -1 else 1); val p = parts[SHIN]
        for (y in 0 until minOf(n, p.h)) for (u in 0 until p.w) set(x + u, LEDGE - 2 + y, p.p[y * p.w + u]); val b = parts[if (a > .34f) BOOT + 1 else if (a < -.34f) BOOT + 2 else BOOT]; for (y in 0 until b.h) for (u in 0 until b.w) { val c = b.p[y * b.w + u]; if (c != 0) set(x - 1 + b.x + u, LEDGE - 2 + n + b.y + y, c) } } }

    /** Draws her as she is now. [rim] is a line around her, for dark keyboards; 0 for none. */
    fun compose(rim: Int) {
        px.fill(0); id.fill(0); val hx = r(headX); val hy = headY; val far = if (turn > .4f) 1 else if (turn < -.4f) 0 else -1; val low = if (leaping) -1 else 0
        cord(); if (far >= 0) { ribbon(far); stamp(BOW + far, bowX(far), hy) }
        stamp(BACK_HAIR, r(hx - turn * .7f), hy, tip * .3f, flare * .8f, 34f, 18f)
        stamp(CAPE, 0, low, -tip * .3f, flare * 1.25f, 56f, 22f, end = if (sitting) LEDGE - low else SH)
        if (sitting) { val y = LEDGE - 1 + OY; for (x in 0 until W) if (id[y * W + x].toInt() == CAPE) px[y * W + x] = EDGE; legs(); stamp(LAP, 0, 0) }
        else { val up = if (leaping) -2 else 0; val out = if (leaping) 1 else 0; stamp(LEG, -out, up); stamp(LEG + 1, out, up); stamp(DRESS, 0, low, 0f, flare * .8f, 60f, 18f) }
        stamp(FLAPS, 0, low, 0f, flare, 60f, 12f); stamp(NECK, 0, 0); stamp(COLLAR, 0, 0); stamp(TIE, 0, 0)
        if (!leaping) { stamp(ARM, 0, 0); if (!waving) stamp(ARM + 1, 0, 0) }
        stamp(FACE, r(headX + turn * .8f), hy); face(r(headX + turn * 2.7f), hy); stamp(FRINGE, r(headX + turn * 1.6f), hy)
        stamp(HAT_PART, hx, hy, tip, 0f, 28f, -26f); stamp(PANEL, r(headX + turn * 2.4f), hy, on = HAT_PART); stamp(BAND, hx, hy)
        if (leaping) stamp(UP, 0, 0); if (leaping || waving) { val w = if (waving) r(sin(time * 15f) * 1.1f) else 0; if (waving) stamp(PEN, w, 0); stamp(UP + 1, w, 0) }
        plait(); for (s in 0..1) if (s != far) { ribbon(s); stamp(BOW + s, bowX(s), hy) }
        if (rim != 0) for (y in 0 until H) for (x in 0 until W) { val q = y * W + x; if (px[q] != 0) continue; if (x > 0 && solid(px[q - 1], rim) || x < W - 1 && solid(px[q + 1], rim) || y > 0 && solid(px[q - W], rim) || y < H - 1 && solid(px[q + W], rim)) px[q] = rim }
    }
    private fun solid(c: Int, rim: Int) = c != 0 && c != rim

    companion object {
        /** Size of a part, of the picture, and where the parts are in it. */
        const val SW = 61; const val SH = 90; const val W = 101; const val H = 104; const val OX = 20; const val OY = 8; private const val MID = 30.5f
        /** Her height; the row below her feet, and the one she sits on. */
        const val TALL = 88; const val FEET = 88; const val LEDGE = 76; const val EYES = 41
        /** The tip of the raised pen. */
        const val TIP_X = 57; const val TIP_Y = 13
        private val EYE = intArrayOf(24, 35); private const val EDGE = 0xFF211E4B.toInt()
        private const val BACK_HAIR = 0; private const val CAPE = 1; private const val LEG = 2; private const val DRESS = 4; private const val LAP = 5; private const val FLAPS = 6; private const val NECK = 7; private const val COLLAR = 8; private const val TIE = 9; private const val ARM = 10; private const val UP = 12
        private const val PEN = 14; private const val FACE = 15; private const val BLUSH = 16; private const val FRINGE = 17; private const val HAT_PART = 18; private const val PANEL = 19; private const val BAND = 20; private const val BOW = 21; private const val SHIN = 23; private const val BOOT = 24; private const val RAMPS = 27; private const val TASSEL = 100
    }
}
