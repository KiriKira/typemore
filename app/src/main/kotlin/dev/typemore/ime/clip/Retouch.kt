package dev.typemore.ime.clip

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import java.security.SecureRandom
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * A picture that is being edited. Its own pixels stay as they are: how it is turned, what is cut off and what was drawn on it, in the picture's own coordinates, is only put together
 * in [result]. So every step can be undone, and nothing gets blurred by being turned.
 */
class Retouch(@JvmField val base: Bitmap) {
    /** Turned clockwise by [turn] quarters, after it was mirrored if it is a [flip]. */
    class State(@JvmField val turn: Int, @JvmField val flip: Boolean, @JvmField val crop: Rect, @JvmField val marks: List<Mark>)
    /** Something drawn, which does not change any more once it is in a [State]. */
    class Mark(@JvmField val path: Path, private val paint: Paint) { fun draw(c: Canvas) = c.drawPath(path, paint) }

    private val means = Means(base); private val plain = Paint().apply { isFilterBitmap = false }; private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    val whole get() = Rect(0, 0, base.width, base.height)
    var now = State(0, false, whole, emptyList()); private set
    private val past = ArrayList<State>(); private val ahead = ArrayList<State>()
    val undoable get() = past.isNotEmpty(); val redoable get() = ahead.isNotEmpty()
    val changed get() = now.turn != 0 || now.flip || now.crop != whole || now.marks.isNotEmpty()
    private fun change(s: State) { past += now; ahead.clear(); now = s }
    fun undo() { val s = past.removeLastOrNull() ?: return; ahead += now; now = s }
    fun redo() { val s = ahead.removeLastOrNull() ?: return; past += now; now = s }

    fun crop(r: Rect) { if (r != now.crop) change(State(now.turn, now.flip, r, now.marks)) }
    fun turn(quarters: Int) = change(State(now.turn + quarters and 3, now.flip, now.crop, now.marks))
    /** As it is seen now: left for right, or top for bottom. */
    fun mirror(over: Boolean) = change(State((if (over) 2 else 0) - now.turn and 3, !now.flip, now.crop, now.marks))
    fun add(m: Mark) = change(State(now.turn, now.flip, now.crop, now.marks + m))

    /** From the picture's own coordinates to where [area] of it is shown, with its corner at 0, 0. */
    fun matrix(area: Rect, s: State = now) = Matrix().apply { if (s.flip) setScale(-1f, 1f); postRotate(90f * s.turn); val r = RectF(area); mapRect(r); postTranslate(-r.left, -r.top) }
    fun draw(c: Canvas, s: State = now, exact: Boolean = false) { c.drawBitmap(base, 0f, 0f, if (exact) plain else smooth); for (m in s.marks) m.draw(c) }
    /** A picture of its own, in which nothing is left of what was cut off or covered. */
    fun result(s: State = now): Bitmap {
        val odd = s.turn and 1 == 1; val r = s.crop; val b = Bitmap.createBitmap(if (odd) r.height() else r.width(), if (odd) r.width() else r.height(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.concat(matrix(r, s)); draw(c, s, true); if (!base.hasAlpha()) b.setHasAlpha(false); return b
    }

    fun pen(color: Int, width: Float) = Mark(Path(), stroke(width).apply { this.color = color })
    /** Covers what its path goes over. A wide brush is for something large, which needs larger cells. */
    fun brush(width: Float, strength: Float): Mark { val cell = maxOf(grain(strength), width / 3); return Mark(Path(), stroke(width).apply { shader = veil(0f, 0f, cell, base.width.toFloat(), base.height.toFloat()) }) }
    /** Covers all of [r]. */
    fun cover(r: RectF, strength: Float): Mark { val cell = maxOf(grain(strength), minOf(r.width(), r.height()) / 8); return Mark(Path().apply { addRect(r, Path.Direction.CW) }, Paint().apply { isFilterBitmap = false; shader = veil(r.left, r.top, cell, r.width(), r.height()) }) }
    private fun stroke(w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = false; style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    /** Larger than the letters of a screenshot, and than any that can still be read in a small picture. */
    private fun grain(strength: Float) = maxOf(12f, minOf(base.width, base.height) / 20f) * strength
    private fun veil(x: Float, y: Float, cell: Float, w: Float, h: Float): Shader { val nx = ceil(w / cell).toInt().coerceAtLeast(1); val ny = ceil(h / cell).toInt().coerceAtLeast(1)
        return BitmapShader(Bitmap.createBitmap(means.veil(x, y, cell, nx, ny), nx, ny, Bitmap.Config.ARGB_8888), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(cell, cell); postTranslate(x, y) }) } }
}

/** What colour a picture has on average, in any part of it: sums over small tiles, each with everything above and left of it. */
class Means(b: Bitmap) {
    private val q = maxOf(1, minOf(b.width, b.height) / 200, sqrt(b.width.toDouble() * b.height / 400_000).toInt()); private val w = (b.width + q - 1) / q; private val h = (b.height + q - 1) / q
    private val sums = Array(3) { IntArray((w + 1) * (h + 1)) }
    init {
        val px = IntArray(b.width * q); val line = IntArray(3)
        for (y in 0 until h) { val top = y * q; val n = minOf(q, b.height - top); b.getPixels(px, 0, b.width, 0, top, b.width, n); line.fill(0)
            for (x in 0 until w) { val l = x * q; val e = minOf(l + q, b.width); var red = 0; var green = 0; var blue = 0
                // What can be seen through is white.
                for (j in 0 until n) for (i in l until e) { val p = px[j * b.width + i]; val a = p ushr 24; if (a == 255) { red += p shr 16 and 255; green += p shr 8 and 255; blue += p and 255 } else { val o = 255 - a; red += (p shr 16 and 255) * a / 255 + o; green += (p shr 8 and 255) * a / 255 + o; blue += (p and 255) * a / 255 + o } }
                val k = n * (e - l); line[0] += red / k; line[1] += green / k; line[2] += blue / k; val at = (y + 1) * (w + 1) + x + 1; for (c in 0..2) sums[c][at] = sums[c][at - w - 1] + line[c] } }
    }
    /**
     * The colours of [nx] by [ny] cells, the first with its corner at [x], [y], to cover what is there. That a cell has the average colour of what is under it is not enough: whoever
     * knows the font can try which letters give the same averages. So each takes its colour from a larger piece somewhere around it, and then it is changed some more, both by chance.
     * With that, telling which digit was there is down to guessing (RetouchTest.nobodyCanTell).
     */
    fun veil(x: Float, y: Float, cell: Float, nx: Int, ny: Int): IntArray {
        // From the system's own source: what java.util.Random gives could be worked out from a few cells.
        val r = ByteArray(nx * ny * 8).also { SecureRandom().nextBytes(it) }; var k = 0
        fun part() = r[k++] / 128f
        fun far() = ((r[k++].toInt() shl 8 or (r[k++].toInt() and 255)) / 32768f) * AWAY * cell
        val half = cell * WIDE / 2
        return IntArray(nx * ny) { i -> val cx = x + (i % nx + .5f) * cell + far(); val cy = y + (i / nx + .5f) * cell + far()
            val a = (((cx - half) / q).toInt()).coerceIn(0, w - 1); val e = (((cx + half) / q).toInt()).coerceIn(a + 1, w); val t = (((cy - half) / q).toInt()).coerceIn(0, h - 1); val u = (((cy + half) / q).toInt()).coerceIn(t + 1, h); val n = (e - a) * (u - t); val all = part() * LIGHT
            fun of(c: Int): Int { val s = sums[c]; val m = (s[u * (w + 1) + e] - s[t * (w + 1) + e] - s[u * (w + 1) + a] + s[t * (w + 1) + a]) / n.toFloat(); val edge = LIGHT + TINT; return (edge + m * (255 - 2 * edge) / 255 + all + part() * TINT).toInt().coerceIn(0, 255) }
            Color.rgb(of(0), of(1), of(2)) }
    }
    private companion object {
        /** How far away at most, and how large that piece is, in cells. */ const val AWAY = 2.5f; const val WIDE = 1.5f
        /** By how much at most all three colours change together, and each of them alone. */ const val LIGHT = 26f; const val TINT = 8f
    }
}
