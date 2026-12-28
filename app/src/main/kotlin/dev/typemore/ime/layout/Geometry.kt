package dev.typemore.ime.layout

import android.graphics.RenderNode
import kotlin.math.ceil

/**
 * A key and its place. l, t, r, b and everything that comes from them are its place on a keyboard with straight rows. On the screen its middle is at [x], [y],
 * it is [dw] by [dh] large and turned by [rot] degrees; without a bend that is the same.
 *
 * [half]: 0 left, 1 right, [EXTRA] for a key someone put into empty space.
 */
class Cell(val key: Key, @JvmField val l: Float, @JvmField val t: Float, @JvmField val r: Float, @JvmField val b: Float, val half: Int) {
    @JvmField val cx = (l + r) / 2; @JvmField val cy = (t + b) / 2
    @JvmField var x = cx; @JvmField var y = cy; @JvmField var rot = 0f; @JvmField var dw = r - l; @JvmField var dh = b - t; private var sin = 0f; private var cos = 1f
    /** Its upper left corner on the screen, which it turns around. */ @JvmField var nx = l; @JvmField var ny = t
    fun put(x: Float, y: Float, rot: Float, dw: Float, dh: Float) { this.x = x; this.y = y; this.rot = rot; this.dw = dw; this.dh = dh; val a = Math.toRadians(rot.toDouble()); sin = kotlin.math.sin(a).toFloat(); cos = kotlin.math.cos(a).toFloat(); nx = x - (dw * cos - dh * sin) / 2; ny = y - (dw * sin + dh * cos) / 2 }
    /** A distance on the screen as seen from the key: to its right, and down. */
    fun across(dx: Float, dy: Float) = dx * cos + dy * sin; fun down(dx: Float, dy: Float) = dy * cos - dx * sin
    /** Back to the screen, from the middle of the key in its own widths and heights. */
    fun px(u: Float, v: Float) = x + u * dw * cos - v * dh * sin; fun py(u: Float, v: Float) = y + u * dw * sin + v * dh * cos
    val w get() = r - l; val h get() = b - t; val extra get() = half == EXTRA
    /** Drawn as a bare symbol. */
    val ghost get() = half == EXTRA && (key.code == K.HAND || key.code == K.FULL)
    // Drawing state lives here so that a frame touches one array only.
    @JvmField var node = RenderNode("key"); /** What it looked like before. */ @JvmField var back = NONE; @JvmField var fx = 0f; @JvmField var fy = 0f; @JvmField var fsx = 1f; @JvmField var fsy = 1f; @JvmField var frot = 0f
    /** Squared distance from a point on the screen to the key. */
    fun dist(x: Float, y: Float): Float { val ex = x - this.x; val ey = y - this.y; val dx = maxOf(kotlin.math.abs(ex * cos + ey * sin) - dw / 2, 0f); val dy = maxOf(kotlin.math.abs(ey * cos - ex * sin) - dh / 2, 0f); return dx * dx + dy * dy }
    /** What is drawn into [node] next takes the place of what is there now, which is kept in [back]. */
    fun turn() { val n = if (back === NONE) RenderNode("key") else back; back = node; node = n }
    companion object { const val EXTRA = 2; private val NONE = RenderNode("none") }
}

class Geometry(val layout: Layout, val cells: Array<Cell>, val w: Float, val h: Float, val unit: Float, val rowH: Float, private val l: Float, private val r: Float, private val gapL: Float, private val gap: Float, private val arches: List<Arch>? = null) {
    init { if (arches != null) for (c in cells) if (!c.extra) arches[c.half].set(c) }
    val bent get() = arches != null
    private fun same(a: Cell, b: Cell) = kotlin.math.abs(a.x - b.x) < 1f && kotlin.math.abs(a.y - b.y) < 1f && kotlin.math.abs(a.dw - b.dw) < 1f && kotlin.math.abs(a.dh - b.dh) < 1f && a.rot == b.rot
    /** Every key is where it is in [o]. */
    fun sameAs(o: Geometry) = cells.size == o.cells.size && cells.indices.all { same(cells[it], o.cells[it]) }
    /** One of the keys is exactly where [c] of another keyboard is. */
    fun covers(c: Cell) = cells.any { same(it, c) }
    val split get() = gap > 0f
    /** Fingers are not precise: a touch beside a key still counts, but one in the middle of nowhere does not. */
    fun hit(x: Float, y: Float): Cell? {
        var best: Cell? = null; var d = rowH * rowH * .64f
        for (c in cells) { if (c.key.code == K.HOLE) continue; val v = c.dist(x, y); if (c.extra) { if (v == 0f) return c; if (v > rowH * rowH * .04f) continue }; if (v < d) { d = v; best = c } }
        // The empty side of a one-handed keyboard changes hands wherever it is touched, unless it is as wide as on an unfolded phone, where the other hand holds on.
        if (best == null && (x < l || x > r)) { d = rowH * rowH * 1.7f; for (c in cells) if (c.ghost) { val v = c.dist(x, y); if (v < d) { d = v; best = c } } }
        return best
    }
    /** The gap between the halves does not exist for gestures. */
    fun flatX(x: Float) = if (!split || x <= gapL) x else maxOf(gapL, x - gap)

    /** Letter centres in key units for the glide decoder; a letter present on both halves sits in the middle. */
    fun letterCentres(): FloatArray? {
        val s = FloatArray(52); val n = IntArray(26)
        for (c in cells) { val i = c.key.letter - 'a'.code; if (i in 0..25 && !c.extra) { s[i * 2] += flatX(c.x) / unit; s[i * 2 + 1] += c.y / rowH; n[i]++ } }
        for (i in 0..25) { if (n[i] == 0) return null; s[i * 2] /= n[i].toFloat(); s[i * 2 + 1] /= n[i].toFloat() }
        return s
    }

    companion object {
        private const val SLIM = 15f / 16; /** Shift and its like: 1.5 keys become 1.25. */ private const val WIDE = 5f / 6
        /** Keys between [l] and [r], in two halves when there is a [gap] between them. [extras] keep their places. [h] and everything else is without the bend, which [arches] adds at the end. */
        fun build(layout: Layout, w: Float, h: Float, l: Float, r: Float, gap: Float, dup: Boolean, splitSpace: Boolean, extras: List<Cell> = emptyList(), arches: List<Arch>? = null): Geometry {
            val out = ArrayList<Cell>(48); val rh = h / layout.heightUnits; val half = (r - l - gap) / 2; val lEnd = l + half; val rStart = r - half
            fun done(u: Float): Geometry { out += extras; return Geometry(layout, out.toTypedArray(), w, h, u, rh, l, r, lEnd, gap, arches) }
            if (gap <= 0f) { place(layout.rows, layout.units, l, r - l, rh, 0, out); return done((r - l) / layout.units) }
            if (layout.kind != Layout.Kind.QWERTY && layout.kind != Layout.Kind.SYMBOL && layout.kind != Layout.Kind.ZHUYIN) {
                val u = half / 5; val b = layout.halves
                if (b == null) { place(layout.rows, layout.units, l, half, rh, 0, out); place(layout.rows, layout.units, rStart, half, rh, 1, out) }
                else for ((side, x0) in listOf(b.first to l, b.second to rStart)) for (k in side) { val e = if (k.bleed) minOf(l * .7f, l - (extras.maxOfOrNull { if (it.r <= l + 1f) it.r else 0f } ?: 0f)) else 0f; place(k.rows, k.units, x0 + k.at * u - e, k.w * u + e, rh, if (side === b.first) 0 else 1, out) }
                return done(u)
            }
            // Measured on Gboard: the top row fills its half; keys of the others are 1/16 narrower and line up along the gap, so the second row
            // begins 5/16 of a key further in, and the wide keys at the outer end take what is left. The right half is the mirror image.
            // Eleven columns make six for each half.
            val hu = if (layout.kind == Layout.Kind.ZHUYIN) ceil(layout.units / 2) else layout.units / 2; val u = half / hu; var y = 0f
            for (row in layout.rows) {
                val b = y + rh * row.h; val ks = row.keys; val st = ks.indexOfFirst { it.stretch }; val wide = ks.any { it.w > 1f }; val n = if (wide || row.tuck || ks.sumOf { it.w.toDouble() } < layout.units - .01) SLIM else 1f
                fun w(k: Key) = if (k.w > 1f) k.w * WIDE else k.w * n
                fun sum(l: List<Key>) = l.sumOf { w(it).toDouble() }.toFloat()
                /** Puts keys side by side from [x0] on, each [s] times as wide as it would like to be. */
                fun put(l: List<Key>, x0: Float, s: Float, side: Int): Float { var x = x0; for (k in l) { val e = x + w(k) * s * u; out += Cell(k, x, y, e, b, side); x = e }; return x }
                if (st >= 0) {
                    val left = ks.subList(0, st); val right = ks.subList(st + 1, ks.size)
                    fun fit(v: Float) = minOf(1f, (hu - .8f) / maxOf(v, .01f))
                    val rs = fit(sum(right)); val e = r - sum(right) * rs * u
                    val x = put(left, l, fit(sum(left)), 0)
                    if (splitSpace || arches != null) { out += Cell(ks[st], x, y, lEnd, b, 0); out += Cell(ks[st], rStart, y, e, b, 1) } else out += Cell(ks[st], x, y, e, b, 0)
                    put(right, e, rs, 1)
                } else {
                    var sp = row.split; if (sp < 0) { val total = ks.sumOf { it.w.toDouble() }.toFloat(); var s = 0f; sp = 0; while (sp < ks.size && s + ks[sp].w / 2 < total / 2) s += ks[sp++].w }
                    // A key both thumbs reach for is on both sides, as long as there is room.
                    fun twin(k: Key?, l: List<Key>) = k != null && dup && k.dup && sum(l) + w(k) <= hu + .01f
                    val a = ks.subList(0, sp); val z = ks.subList(sp, ks.size); val left = if (twin(z.firstOrNull(), a)) a + z.first() else a; val right = if (twin(a.lastOrNull(), z)) listOf(a.last()) + z else z
                    fun fit(v: Float) = if (v > hu) hu / v else 1f
                    fun inset(v: Float) = if (wide) 0f else minOf(hu - v, hu * (1 - SLIM)) * u
                    val lw = sum(left) * fit(sum(left)); val rw = sum(right) * fit(sum(right)); put(left, l + inset(lw), fit(sum(left)), 0); put(right, r - rw * u - inset(rw), fit(sum(right)), 1)
                }
                y = b
            }
            return done(u)
        }

        private fun place(rows: List<Row>, units: Float, x0: Float, w: Float, rh: Float, half: Int, out: ArrayList<Cell>) {
            val u = w / units; var y = 0f
            for (row in rows) {
                val total = row.keys.sumOf { it.w.toDouble() }.toFloat(); val stretch = row.keys.count { it.stretch }; val scale = if (total > units) units / total else 1f
                val extra = if (stretch > 0 && total < units) (units - total) / stretch else 0f; var x = x0 + if (extra > 0f) 0f else (units - total * scale) / 2 * u
                for (k in row.keys) { val kw = (k.w * scale + if (k.stretch) extra else 0f) * u; out += Cell(k, x, y, x + kw, y + rh * row.h * k.rows, half); x += kw }
                y += rh * row.h
            }
        }
    }
}
