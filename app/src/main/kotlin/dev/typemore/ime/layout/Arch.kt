package dev.typemore.ime.layout

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How the rows on one half of a split keyboard are bent, in degrees: they slope by [from] at the outer end and by [to] at the inner one.
 * Positive goes down towards the middle of the screen, so the same numbers are mirrored shapes for the two hands.
 */
data class Bend(val from: Float, val to: Float) {
    val turn get() = to - from
    val flat get() = turn < LEAST
    fun times(k: Float) = Bend(from * k, to * k)
    /** Bent by [d] degrees more, in the shape it has. */
    fun more(d: Float): Bend { val t = (turn + d).coerceIn(0f, MOST); if (t < LEAST) return NONE; val b = if (flat) Bend(-t / 6, t * 5 / 6) else times(t / turn); return Bend(b.from.coerceIn(OUT, IN), b.to.coerceAtMost(DOWN)) }
    companion object {
        /** Less is level, for keys that are a hair off look like a mistake. */ const val LEAST = 3f; const val MOST = 55f; private const val OUT = -12f; private const val IN = 10f; private const val DOWN = 46f
        val NONE = Bend(0f, 0f)
        fun of(from: Float, to: Float): Bend { val a = from.coerceIn(OUT, IN); return Bend(a, to.coerceIn(a, DOWN)).let { if (it.flat) NONE else it } }
        /** So that the rows between [outer] and [inner] run along the circles around [c], at height [y]. The arc is that of a left thumb unless [mirror]. */
        fun around(c: Circle, outer: Float, inner: Float, y: Float, mirror: Boolean): Bend {
            fun a(x: Float) = degrees(atan2(if (mirror) c.x - x else x - c.x, c.y - y))
            return of(a(outer), a(inner))
        }
        fun degrees(a: Float) = (a * 180 / PI).toFloat()
    }
}

/** The circle a thumb draws around its joint. */
class Circle(val x: Float, val y: Float, val r: Float) {
    companion object {
        /** The one closest to the first [n] points x, y, x, y…, however fast each part of them was drawn; null when there is too little to tell. After Taubin, which short arcs do not mislead. */
        fun through(p: FloatArray, n: Int): Circle? {
            var len = 0f; for (i in 1 until n) len += hypot(p[i * 2] - p[i * 2 - 2], p[i * 2 + 1] - p[i * 2 - 1]); if (len <= 0f) return null
            val m = 48; val x = DoubleArray(m); val y = DoubleArray(m); var k = 0; var at = 0f
            for (i in 1 until n) { val d = hypot(p[i * 2] - p[i * 2 - 2], p[i * 2 + 1] - p[i * 2 - 1]); while (k < m && d > 0f && len * k / (m - 1) <= at + d) { val t = (len * k / (m - 1) - at) / d; x[k] = (p[i * 2 - 2] + (p[i * 2] - p[i * 2 - 2]) * t).toDouble(); y[k++] = (p[i * 2 - 1] + (p[i * 2 + 1] - p[i * 2 - 1]) * t).toDouble() }; at += d }
            if (k < 8) return null
            var mx = 0.0; var my = 0.0; for (i in 0 until k) { mx += x[i] / k; my += y[i] / k }
            var xx = 0.0; var yy = 0.0; var xy = 0.0; var xz = 0.0; var yz = 0.0; var zz = 0.0
            for (i in 0 until k) { val u = x[i] - mx; val v = y[i] - my; val z = u * u + v * v; xx += u * u / k; yy += v * v / k; xy += u * v / k; xz += u * z / k; yz += v * z / k; zz += z * z / k }
            val z = xx + yy; val cov = xx * yy - xy * xy; val va = zz - z * z; val a3 = 4 * z; val a2 = -3 * z * z - zz; val a1 = va * z + 4 * cov * z - xz * xz - yz * yz; val a0 = xz * (xz * yy - yz * xy) + yz * (yz * xx - xz * xy) - va * cov
            var r = 0.0; var f = a0; for (i in 0 until 30) { val d = a1 + r * (2 * a2 + 3 * a3 * r); val q = r - f / d; if (!q.isFinite() || q == r) break; val g = a0 + q * (a1 + q * (a2 + q * a3)); if (abs(g) >= abs(f)) break; r = q; f = g }
            val det = r * r - r * z + cov; val cx = (xz * (yy - r) - yz * xy) / det / 2; val cy = (yz * (xx - r) - xz * xy) / det / 2; val rad = sqrt(cx * cx + cy * cy + z)
            return if (rad.isFinite() && rad < 1e5) Circle((cx + mx).toFloat(), (cy + my).toFloat(), rad.toFloat()) else null
        }
    }
}

/**
 * One half of a split keyboard, bent. Every row is the same arc of a circle, set below the one before along columns that stay straight and parallel, so
 * that keys are as wide in the last row as in the first. (Around one centre the last row would have to be far narrower.)
 *
 * Keys are laid out flat and then moved by this, once: what is typed and drawn later costs the same as on straight rows. The bent half is exactly as wide as the flat
 * one and starts in the same place.
 */
class Arch private constructor(/** The bend that found room here, maybe less than what was asked for. */ val bend: Bend, val l: Float, val w: Float, /** Its height, bent. */ val h: Float, val mirror: Boolean,
    /** Length of a row over its width when flat. */ private val q: Float, private val r: Float, private val a0: Float, private val lean: Float, private val ox: Float, private val oy: Float) {
    private val sl = sin(lean); private val cl = cos(lean)
    private val bent get() = r > 0f
    fun scaled(k: Float) = Arch(bend, l * k, w * k, h * k, mirror, q, r * k, a0, lean, ox * k, oy * k)
    /** The same [d] further down in a space [h] high. */
    fun lowered(d: Float, h: Float) = Arch(bend, l, w, h, mirror, q, r, a0, lean, ox, oy + d)
    private fun local(x: Float) = if (mirror) l + w - x else x - l

    /** Where the last point given to [place] went. */
    @JvmField var x = 0f; @JvmField var y = 0f
    /** Onto the screen. @return the slope there, in radians, as if for the left hand. */
    private fun put(u: Float, v: Float): Float {
        if (!bent) { x = if (mirror) l + w - u else l + u; y = v + oy; return 0f }
        val a = a0 + u * q / r; val lx = ox + r * sin(a) - v * sl; x = if (mirror) l + w - lx else l + lx; y = oy - r * cos(a) + v * cl; return a
    }
    fun place(px: Float, py: Float) { put(local(px), py) }
    /** Puts a key where it belongs. */
    fun set(c: Cell) {
        val a = put(local(c.cx), c.cy); if (!bent) { c.put(x, y, 0f, c.w, c.h); return }
        // One that takes several rows follows the columns instead. The others would meet at their lower corners if they kept their whole width.
        val tall = c.key.rows > 1; val k = cos(a - lean); val h = if (tall) c.h else c.h * k; val w = c.w * q * if (tall) k else 1 - h / (4 * r); val t = Bend.degrees(if (tall) lean else a); c.put(x, y, if (mirror) -t else t, w, h)
    }

    companion object {
        /** How much of their width keys keep at least: before they get narrower, the half is bent less. */
        private const val KEEP = .85f
        /** Bends the half from [l] on that is [w] wide and [h] high in rows of [row] when flat, as far as [bend] says and [most] in height allows. Null when it stays flat. */
        fun of(bend: Bend, l: Float, w: Float, h: Float, row: Float, mirror: Boolean, most: Float): Arch? {
            if (bend.flat) return null
            fun at(k: Float) = make(bend.times(k), l, w, h, row, mirror).takeIf { it.q >= KEEP && it.h <= most }
            at(1f)?.let { return it }; var lo = 0f; var hi = 1f; var best: Arch? = null; for (i in 0 until 10) { val k = (lo + hi) / 2; val a = if (bend.times(k).flat) null else at(k); if (a != null) { best = a; lo = k } else if (bend.times(k).flat) lo = k else hi = k }
            return best
        }
        /** A flat half beside a bent one. */
        fun level(l: Float, w: Float, h: Float, mirror: Boolean) = Arch(Bend.NONE, l, w, h, mirror, 1f, 0f, 0f, 0f, 0f, 0f)
        private fun make(b: Bend, l: Float, w: Float, h: Float, row: Float, mirror: Boolean): Arch {
            val a0 = (b.from * PI / 180).toFloat(); val a1 = (b.to * PI / 180).toFloat()
            // Columns nearly upright, but no row may cross them at a sharper angle than 40 degrees, for that is what makes keys low.
            val lean = maxOf((a0 + a1) / 8, a1 - (40 * PI / 180).toFloat()); val sl = sin(lean); val cl = cos(lean); val up = row / 2; val low = h - row / 2
            /** Half the height of a key at slope [a]. */
            fun half(a: Float) = up * cos(a - lean)
            // How far the ends reach beyond the arc itself does not depend on its length, so the length that fills the width follows directly.
            val x0 = minOf(-up * sl, -low * sl) - abs(half(a0) * sin(a0)); val x1 = maxOf(-up * sl, -low * sl) + abs(half(a1) * sin(a1)); val per = (sin(a1) - sin(a0)) / (a1 - a0); val len = (w - x1 + x0) / per; val r = len / (a1 - a0)
            fun top(a: Float) = -r * cos(a) + up * cl - half(a) * cos(a)
            fun bottom(a: Float) = -r * cos(a) + low * cl + half(a) * cos(a)
            val t = minOf(top(a0), top(a1), top(0f.coerceIn(a0, a1))); val e = maxOf(bottom(a0), bottom(a1)); return Arch(b, l, w, e - t, mirror, len / w, r, a0, lean, -r * sin(a0) - x0, -t)
        }
    }
}
