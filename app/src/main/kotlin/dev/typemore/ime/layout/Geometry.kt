package dev.typemore.ime.layout

import android.graphics.RenderNode

class Cell(val key: Key, @JvmField val l: Float, @JvmField val t: Float, @JvmField val r: Float, @JvmField val b: Float, val half: Int) {
    @JvmField val cx = (l + r) / 2; @JvmField val cy = (t + b) / 2
    val w get() = r - l; val h get() = b - t
    // Drawing state lives here so that a frame touches one array only.
    @JvmField val node = RenderNode("key"); @JvmField var fx = 0f; @JvmField var fy = 0f; @JvmField var fsx = 1f; @JvmField var fsy = 1f
    /** Squared distance from a point to the rectangle. */
    fun dist(x: Float, y: Float): Float { val dx = maxOf(l - x, 0f, x - r); val dy = maxOf(t - y, 0f, y - b); return dx * dx + dy * dy }
}

class Geometry(val layout: Layout, val cells: Array<Cell>, val w: Float, val h: Float, val unit: Float, val rowH: Float, val split: Boolean, private val gapL: Float, private val gap: Float) {
    fun hit(x: Float, y: Float): Cell? { var best: Cell? = null; var d = Float.MAX_VALUE; for (c in cells) { if (c.key.code == K.HOLE) continue; val v = c.dist(x, y); if (v < d) { d = v; best = c } }; return best }
    /** The gap between the halves does not exist for gestures. */
    fun flatX(x: Float) = if (!split || x <= gapL) x else maxOf(gapL, x - gap)

    /** Letter centres in key units for the glide decoder; a letter present on both halves sits in the middle. */
    fun letterCentres(): FloatArray? {
        val s = FloatArray(52); val n = IntArray(26)
        for (c in cells) { val i = c.key.letter - 'a'.code; if (i in 0..25) { s[i * 2] += flatX(c.cx) / unit; s[i * 2 + 1] += c.cy / rowH; n[i]++ } }
        for (i in 0..25) { if (n[i] == 0) return null; s[i * 2] /= n[i].toFloat(); s[i * 2 + 1] /= n[i].toFloat() }
        return s
    }

    companion object {
        fun build(layout: Layout, w: Float, h: Float, split: Boolean, gap: Float, dup: Boolean, splitSpace: Boolean): Geometry {
            val out = ArrayList<Cell>(48); val rh = h / layout.heightUnits; val half = (w - gap) / 2
            if (!split) { place(layout, 0f, w, rh, 0, out); return Geometry(layout, out.toTypedArray(), w, h, w / layout.units, rh, false, w, 0f) }
            if (layout.kind != Layout.Kind.QWERTY && layout.kind != Layout.Kind.SYMBOL) { place(layout, 0f, half, rh, 0, out); place(layout, w - half, half, rh, 1, out); return Geometry(layout, out.toTypedArray(), w, h, half / layout.units, rh, true, half, gap) }
            val hu = layout.units / 2; val u = half / hu; var y = 0f
            for (row in layout.rows) {
                val b = y + rh * row.h; val ks = row.keys; val st = ks.indexOfFirst { it.stretch }
                if (st >= 0) {
                    val lw = ks.subList(0, st).sumOf { it.w.toDouble() }.toFloat(); val rw = ks.subList(st + 1, ks.size).sumOf { it.w.toDouble() }.toFloat()
                    val ls = minOf(1f, (hu - .8f) / maxOf(lw, .01f)) * u; val rs = minOf(1f, (hu - .8f) / maxOf(rw, .01f)) * u
                    var x = 0f; for (i in 0 until st) { out += Cell(ks[i], x, y, x + ks[i].w * ls, b, 0); x += ks[i].w * ls }
                    val e = w - rw * rs
                    if (splitSpace) { out += Cell(ks[st], x, y, half, b, 0); out += Cell(ks[st], w - half, y, e, b, 1) } else out += Cell(ks[st], x, y, e, b, 0)
                    x = e; for (i in st + 1 until ks.size) { out += Cell(ks[i], x, y, x + ks[i].w * rs, b, 1); x += ks[i].w * rs }
                } else {
                    var sp = row.split; if (sp < 0) { val total = ks.sumOf { it.w.toDouble() }.toFloat(); var s = 0f; sp = 0; while (sp < ks.size && s + ks[sp].w / 2 < total / 2) s += ks[sp++].w }
                    val left = ks.subList(0, sp) + if (dup && sp < ks.size && ks[sp].dup) listOf(ks[sp]) else emptyList(); val right = (if (dup && sp > 0 && ks[sp - 1].dup) listOf(ks[sp - 1]) else emptyList()) + ks.subList(sp, ks.size)
                    val lw = left.sumOf { it.w.toDouble() }.toFloat(); val ls = if (lw > hu) hu / lw else 1f; var x = minOf(hu - lw * ls, .5f) * u; if (lw * ls > hu - .01f) x = 0f
                    for (k in left) { out += Cell(k, x, y, x + k.w * ls * u, b, 0); x += k.w * ls * u }
                    val rw = right.sumOf { it.w.toDouble() }.toFloat(); val rs = if (rw > hu) hu / rw else 1f; x = w - rw * rs * u - minOf(hu - rw * rs, .5f) * u
                    for (k in right) { out += Cell(k, x, y, x + k.w * rs * u, b, 1); x += k.w * rs * u }
                }
                y = b
            }
            return Geometry(layout, out.toTypedArray(), w, h, u, rh, true, half, gap)
        }

        private fun place(l: Layout, x0: Float, w: Float, rh: Float, half: Int, out: ArrayList<Cell>) {
            val u = w / l.units; var y = 0f
            for (row in l.rows) {
                val total = row.keys.sumOf { it.w.toDouble() }.toFloat(); val stretch = row.keys.count { it.stretch }; val scale = if (total > l.units) l.units / total else 1f
                val extra = if (stretch > 0 && total < l.units) (l.units - total) / stretch else 0f; var x = x0 + if (extra > 0f) 0f else (l.units - total * scale) / 2 * u
                for (k in row.keys) { val kw = (k.w * scale + if (k.stretch) extra else 0f) * u; out += Cell(k, x, y, x + kw, y + rh * row.h * k.rows, half); x += kw }
                y += rh * row.h
            }
        }
    }
}
