package dev.typemore.ime.layout

import android.graphics.RenderNode

/** [half]: 0 left, 1 right, [EXTRA] for a key someone put into empty space. */
class Cell(val key: Key, @JvmField val l: Float, @JvmField val t: Float, @JvmField val r: Float, @JvmField val b: Float, val half: Int) {
    @JvmField val cx = (l + r) / 2; @JvmField val cy = (t + b) / 2
    val w get() = r - l; val h get() = b - t; val extra get() = half == EXTRA
    /** Drawn as a bare symbol. */
    val ghost get() = half == EXTRA && (key.code == K.HAND || key.code == K.FULL)
    // Drawing state lives here so that a frame touches one array only.
    @JvmField val node = RenderNode("key"); @JvmField var fx = 0f; @JvmField var fy = 0f; @JvmField var fsx = 1f; @JvmField var fsy = 1f
    /** Squared distance from a point to the rectangle. */
    fun dist(x: Float, y: Float): Float { val dx = maxOf(l - x, 0f, x - r); val dy = maxOf(t - y, 0f, y - b); return dx * dx + dy * dy }
    companion object { const val EXTRA = 2 }
}

class Geometry(val layout: Layout, val cells: Array<Cell>, val w: Float, val h: Float, val unit: Float, val rowH: Float, private val l: Float, private val r: Float, private val gapL: Float, private val gap: Float) {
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
        for (c in cells) { val i = c.key.letter - 'a'.code; if (i in 0..25 && !c.extra) { s[i * 2] += flatX(c.cx) / unit; s[i * 2 + 1] += c.cy / rowH; n[i]++ } }
        for (i in 0..25) { if (n[i] == 0) return null; s[i * 2] /= n[i].toFloat(); s[i * 2 + 1] /= n[i].toFloat() }
        return s
    }

    companion object {
        /** Keys between [l] and [r], in two halves when there is a [gap] between them. [extras] keep their places. */
        fun build(layout: Layout, w: Float, h: Float, l: Float, r: Float, gap: Float, dup: Boolean, splitSpace: Boolean, extras: List<Cell> = emptyList()): Geometry {
            val out = ArrayList<Cell>(48); val rh = h / layout.heightUnits; val half = (r - l - gap) / 2; val lEnd = l + half; val rStart = r - half
            fun done(u: Float): Geometry { out += extras; return Geometry(layout, out.toTypedArray(), w, h, u, rh, l, r, lEnd, gap) }
            if (gap <= 0f) { place(layout.rows, layout.units, l, r - l, rh, 0, out); return done((r - l) / layout.units) }
            if (layout.kind != Layout.Kind.QWERTY && layout.kind != Layout.Kind.SYMBOL) {
                val u = half / 5; val b = layout.halves
                if (b == null) { place(layout.rows, layout.units, l, half, rh, 0, out); place(layout.rows, layout.units, rStart, half, rh, 1, out) }
                else for ((side, x0) in listOf(b.first to l, b.second to rStart)) for (k in side) { val e = if (k.bleed) minOf(l * .7f, l - (extras.maxOfOrNull { if (it.r <= l + 1f) it.r else 0f } ?: 0f)) else 0f; place(k.rows, k.units, x0 + k.at * u - e, k.w * u + e, rh, if (side === b.first) 0 else 1, out) }
                return done(u)
            }
            val hu = layout.units / 2; val u = half / hu; var y = 0f
            for (row in layout.rows) {
                val b = y + rh * row.h; val ks = row.keys; val st = ks.indexOfFirst { it.stretch }
                if (st >= 0) {
                    val lw = ks.subList(0, st).sumOf { it.w.toDouble() }.toFloat(); val rw = ks.subList(st + 1, ks.size).sumOf { it.w.toDouble() }.toFloat()
                    val ls = minOf(1f, (hu - .8f) / maxOf(lw, .01f)) * u; val rs = minOf(1f, (hu - .8f) / maxOf(rw, .01f)) * u
                    var x = l; for (i in 0 until st) { out += Cell(ks[i], x, y, x + ks[i].w * ls, b, 0); x += ks[i].w * ls }
                    val e = r - rw * rs
                    if (splitSpace) { out += Cell(ks[st], x, y, lEnd, b, 0); out += Cell(ks[st], rStart, y, e, b, 1) } else out += Cell(ks[st], x, y, e, b, 0)
                    x = e; for (i in st + 1 until ks.size) { out += Cell(ks[i], x, y, x + ks[i].w * rs, b, 1); x += ks[i].w * rs }
                } else {
                    var sp = row.split; if (sp < 0) { val total = ks.sumOf { it.w.toDouble() }.toFloat(); var s = 0f; sp = 0; while (sp < ks.size && s + ks[sp].w / 2 < total / 2) s += ks[sp++].w }
                    val left = ks.subList(0, sp) + if (dup && sp < ks.size && ks[sp].dup) listOf(ks[sp]) else emptyList(); val right = (if (dup && sp > 0 && ks[sp - 1].dup) listOf(ks[sp - 1]) else emptyList()) + ks.subList(sp, ks.size)
                    val lw = left.sumOf { it.w.toDouble() }.toFloat(); val ls = if (lw > hu) hu / lw else 1f; var x = l + if (lw * ls > hu - .01f) 0f else minOf(hu - lw * ls, .5f) * u
                    for (k in left) { out += Cell(k, x, y, x + k.w * ls * u, b, 0); x += k.w * ls * u }
                    val rw = right.sumOf { it.w.toDouble() }.toFloat(); val rs = if (rw > hu) hu / rw else 1f; x = r - rw * rs * u - minOf(hu - rw * rs, .5f) * u
                    for (k in right) { out += Cell(k, x, y, x + k.w * rs * u, b, 1); x += k.w * rs * u }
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
