package dev.typemore.ime.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A pixel mascot, put together from parts on a small grid of pixels. A turn of the head slides face, hair and hat over each
 * other by different amounts, a fall widens cape and hair row by row, and what hangs loose is a chain with some inertia, drawn
 * along its curve. Everything ends on whole pixels, so it still looks drawn pixel by pixel. Who she is: [Gold] or [Silver].
 *
 * [sheet] holds the parts side by side, [SW] x [SH] each; the last one, [ramps], holds colours. [edge] is the line around hat and cape.
 */
@Suppress("PropertyName") abstract class Puppet(sheet: IntArray, val SW: Int, val OX: Int, private val ramps: Int, protected val edge: Int) {
    /** The picture is [W] x [H]; column [OX] and row [OY] are 0, 0 of the parts. */
    val W = SW + 2 * OX; val MID = SW / 2f
    protected val parts = cuts(sheet, SW)
    protected fun ramp(y: Int) = parts[ramps].row(y)

    /** The picture: opaque pixels, or 0. */
    val px = IntArray(W * H)
    protected val id = ByteArray(W * H); protected val dist = FloatArray(W * H); protected val along = FloatArray(W * H); protected val across = FloatArray(W * H)

    // What she does. Everything is measured in pixels of the grid.
    /** Where the head points: -1 left to 1 right, and up or down. */
    var turn = 0f; var nod = 0f
    /** Where the eyes look, on top of that. */
    var lookX = 0; var lookY = 0
    var sitting = false; var leaping = false; /** The pen up in the air. */ var waving = false; var shut = false; /** One eye shut; a smile after a jump. Not everyone does these. */ var wink = false; var glad = false
    /** Height above the place she stands or sits on. */
    var lift = 0f
    /** Seconds; moves breath, legs and the breeze. */
    var time = 0f; var breeze = 0f; /** How far the legs swing, 0 to 1. */ var swing = 0f
    protected var tip = 0f; private var tipV = 0f; protected var flare = 0f; private var flareV = 0f; private var lastLift = 0f; private var lastTurn = 0f; protected var started = false

    /** The row her eyes are in, the tip of the raised pen, the colours of what sparkles, and whether that is little stars. */
    abstract val eyes: Int; abstract val tipX: Int; abstract val tipY: Int; abstract val glitter: IntArray; open val stars get() = false

    /**
     * A string of points that would like to keep its shape, but has to be pulled along. [k0] at the root, [k1] at the end. Every link
     * bends at most [bend] further than the one above it, so there are curves but no corners; none turns more than [lo] or [hi] from how it hangs.
     */
    protected class Chain(val rest: FloatArray, val k0: Float, val k1: Float, val drag: Float, val bend: Float, val lo: Float, val hi: Float) {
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
    protected fun mirror(a: FloatArray) = FloatArray(a.size) { if (it % 2 == 0) SW - a[it] else a[it] }

    protected fun r(v: Float) = floor(v + .5f).toInt()
    protected val headX get() = turn * 1.1f
    /** What hangs on side [s] of the head comes closer to its middle when the head turns. */
    protected fun aside(s: Int) = r(headX) + (if (s == 0) 1 else -1) * r(abs(turn) * 1.8f)
    private fun breath() = if (leaping) 0 else if (sin(time * 2.4f) > .1f) 1 else 0
    protected val headY get() = breath() + r(nod * .8f)

    /** Moves on by [dt] seconds, and tells how fast the fastest thing is, in pixels per second. */
    fun step(dt: Float): Float {
        if (dt <= 0f) return 0f; val n = maxOf(1, (dt * 240 + .5f).toInt()); val h = dt / n; var top = 0f; val l0 = lastLift; val v = (lift - l0) / dt; val tv = (turn - lastTurn) / dt; lastTurn = turn; time += dt
        for (k in 1..n) {
            // Seen from her, the ground moves: chains live in the room, so their roots go up and down with her.
            top = move(h, l0 + (lift - l0) * k / n, v, tv); started = true
            tipV += (-tv * 1.3f - tip) * 190f * h - tipV * 9f * h; tip = (tip + tipV * h).coerceIn(-4f, 4f)
            val open = if (v < 0) minOf(.2f, -v / 1500f) else maxOf(-.07f, -v / 4200f); flareV += (open - flare) * 420f * h - flareV * 17f * h; flare += flareV * h
        }
        lastLift = lift; return maxOf(top, abs(tipV) * 2, abs(flareV) * 30)
    }
    /** What hangs loose moves on by [h] seconds, while she is [up] high, rises by [v] and turns by [tv] a second. The speed of the fastest. */
    protected abstract fun move(h: Float, up: Float, v: Float, tv: Float): Float

    // ------------------------------------------------------------------------------------------ drawing

    /** One part, moved by [dx], [dy]; below (or, for the hat, above) row [from] it leans and widens more and more over [over] rows. */
    protected fun stamp(i: Int, dx: Int, dy: Int, lean: Float = 0f, widen: Float = 0f, from: Float = 0f, over: Float = 1f, on: Int = 0, end: Int = SH) {
        val p = parts[i]
        for (sy in 0 until minOf(p.h, end - p.y)) {
            val y = p.y + sy + dy + OY; if (y !in 0 until H) continue; val f = ((p.y + sy - from) / over).coerceIn(0f, 1.2f); val w = 1 + widen * f; val m = lean * f * f; val o = sy * p.w; val line = y * W
            if (w == 1f && m == 0f) { for (sx in 0 until p.w) { val c = p.p[o + sx]; if (c != 0) dot(line, p.x + sx + dx + OX, c, i, on) }; continue }
            val a = floor((p.x - MID) * w + MID + m).toInt(); val b = floor((p.x + p.w - MID) * w + MID + m).toInt()
            for (x in a..b) { val sx = floor((x + .5f - m - MID) / w + MID).toInt() - p.x; if (sx < 0 || sx >= p.w) continue; val c = p.p[o + sx]; if (c != 0) dot(line, x + dx + OX, c, i, on) }
        }
    }
    private fun dot(line: Int, x: Int, c: Int, i: Int, on: Int) { if (x !in 0 until W) return; val q = line + x; if (on != 0 && (id[q].toInt() != on || px[q] == edge)) return; px[q] = c; id[q] = i.toByte() }
    protected fun set(x: Int, y: Int, c: Int) { val u = x + OX; val v = y + OY; if (u in 0 until W && v in 0 until H) { px[v * W + u] = c; id[v * W + u] = 0 } }

    /** The band of [c] with a width of [w0] to [w1] on both sides of its middle, cut out at the end; [t] is a shade for how far along, how far across. */
    protected inline fun strip(c: Chain, w0: Float, w1: Float, notch: Float, line: Int, shade: (Float, Float) -> Int) {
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
    /** Two legs over the edge, [left] and [right], swinging in turn: what comes forward gets shorter and shows its sole. Boots from [boot] on. */
    protected fun legs(left: Int, right: Int, shin: Int, boot: Int) { for (s in 0..1) { val a = sin(time * (2 * PI / 1.7).toFloat() + s * 2.7f) * .95f * swing; val n = r(9f * cos(a * .85f)) - (if (a < 0) 1 else 0); val x = (if (s == 0) left else right) + r(a * .7f) * (if (s == 0) -1 else 1); val p = parts[shin]
        for (y in 0 until minOf(n, p.h)) for (u in 0 until p.w) set(x + u, LEDGE - 2 + y, p.p[y * p.w + u]); val b = parts[if (a > .34f) boot + 1 else if (a < -.34f) boot + 2 else boot]; for (y in 0 until b.h) for (u in 0 until b.w) { val c = b.p[y * b.w + u]; if (c != 0) set(x - 1 + b.x + u, LEDGE - 2 + n + b.y + y, c) } } }
    /** The cape [i], cut off at the edge she sits on, with a line along it. */
    protected fun cloak(i: Int, low: Int) { stamp(i, 0, low, -tip * .3f, flare * 1.25f, 56f, 22f, end = if (sitting) LEDGE - low else SH); if (sitting) { val y = LEDGE - 1 + OY; for (x in 0 until W) if (id[y * W + x].toInt() == i) px[y * W + x] = edge } }

    /** Draws her as she is now. [rim] is a line around her, for dark keyboards; 0 for none. */
    fun compose(rim: Int) {
        px.fill(0); id.fill(0); draw()
        if (rim != 0) for (y in 0 until H) for (x in 0 until W) { val q = y * W + x; if (px[q] != 0) continue; if (x > 0 && solid(px[q - 1], rim) || x < W - 1 && solid(px[q + 1], rim) || y > 0 && solid(px[q - W], rim) || y < H - 1 && solid(px[q + W], rim)) px[q] = rim }
    }
    protected abstract fun draw()
    private fun solid(c: Int, rim: Int) = c != 0 && c != rim

    /** What is drawn in one field of the sheet: [w] x [h] pixels, from column [x] and row [y] of the field on. */
    class Part(val x: Int, val y: Int, val w: Int, val h: Int, val p: IntArray) { /** The first pixels of row [v] of the field, which are colours. */ fun row(v: Int) = IntArray(8) { val a = it - x; val b = v - y; if (a in 0 until w && b in 0 until h) p[b * w + a] else 0 } }

    companion object {
        /** The fields of a sheet, each [wide] and [SH] high. */
        fun cuts(sheet: IntArray, wide: Int): Array<Part> { val row = sheet.size / SH; fun at(i: Int, x: Int, y: Int): Int { val c = sheet[y * row + i * wide + x]; return if (c ushr 24 > 127) c or (0xFF shl 24) else 0 }
            return Array(row / wide) { i -> var l = wide; var t = SH; var r = -1; var b = -1; for (y in 0 until SH) for (x in 0 until wide) if (at(i, x, y) != 0) { l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y) }
                if (r < 0) Part(0, 0, 0, 0, IntArray(0)) else Part(l, t, r - l + 1, b - t + 1, IntArray((r - l + 1) * (b - t + 1)) { at(i, l + it % (r - l + 1), t + it / (r - l + 1)) }) } }
        /** Height of a part and of the picture, and where in it the parts begin. */
        const val SH = 90; const val H = 104; const val OY = 8
        /** Her height; the row below her feet, and the one she sits on. */
        const val TALL = 88; const val FEET = 88; const val LEDGE = 76
    }
}
