package dev.typemore.ime.ui

import android.graphics.Bitmap
import kotlin.math.ceil
import kotlin.math.floor

/** Enlarges a picture of [w] x [h] pixels, opaque or 0, by any factor, with sharp edges between its pixels instead of blurred ones. */
class Enlarger(private val w: Int, private val h: Int) {
    var bitmap: Bitmap? = null; private set
    /** The size of the bitmap; and the row of it where the row given to [draw] begins. */
    var wide = 0; private set
    var high = 0; private set
    var foot = 0; private set
    private var scale = 1f; private var out = IntArray(0); private var colAt = IntArray(0); private var colPart = IntArray(0)

    /** From now on [scale] pixels of the screen for each of the picture. What lies at [mid] in the picture comes to the middle of the bitmap. */
    fun fit(scale: Float, mid: Float) { this.scale = scale; wide = ceil(w * scale).toInt() + 2; high = ceil(h * scale).toInt() + 2; out = IntArray(wide * high); bitmap = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888); colAt = IntArray(wide); colPart = IntArray(wide); for (i in 0 until wide) axis(i, mid - wide / 2f / scale) { a, n -> colAt[i] = a; colPart[i] = n } }
    /** Which pixels of the picture lie under pixel [i], and how much of it, of 256, belongs to the first of the two. */
    private inline fun axis(i: Int, from: Float, use: (Int, Int) -> Unit) { val a = from + i / scale; val k = floor(a); val n = ((k + 1 - a) * scale * 256).toInt(); use(k.toInt(), minOf(256, n)) }

    /** Puts [s] into the bitmap; [row] of it begins exactly with a pixel of the screen. */
    fun draw(s: IntArray, row: Int) {
        foot = ceil(row * scale).toInt(); val top = row - foot / scale; var lastA = Int.MIN_VALUE; val bw = wide
        for (j in 0 until high) { var a = 0; var w = 0; axis(j, top) { k, q -> a = k; w = q }; val o = j * bw; if (w == 256 && a == lastA) { System.arraycopy(out, o - bw, out, o, bw); continue }; lastA = if (w == 256) a else Int.MIN_VALUE
            for (i in 0 until bw) { val x = colAt[i]; val u = colPart[i]; val c0 = at(s, x, a); val c1 = if (u < 256) at(s, x + 1, a) else c0; val c2 = if (w < 256) at(s, x, a + 1) else c0; val c3 = if (w == 256) c1 else if (u < 256) at(s, x + 1, a + 1) else c2
                out[o + i] = if (c0 == c1 && c0 == c2 && c0 == c3) c0 else { val w0 = u * w shr 8; val w1 = (256 - u) * w shr 8; val w2 = u * (256 - w) shr 8; val w3 = 256 - w0 - w1 - w2; var al = 0; var r = 0; var g = 0; var b = 0
                    if (c0 != 0) { al += w0; r += (c0 shr 16 and 255) * w0; g += (c0 shr 8 and 255) * w0; b += (c0 and 255) * w0 }; if (c1 != 0) { al += w1; r += (c1 shr 16 and 255) * w1; g += (c1 shr 8 and 255) * w1; b += (c1 and 255) * w1 }
                    if (c2 != 0) { al += w2; r += (c2 shr 16 and 255) * w2; g += (c2 shr 8 and 255) * w2; b += (c2 and 255) * w2 }; if (c3 != 0) { al += w3; r += (c3 shr 16 and 255) * w3; g += (c3 shr 8 and 255) * w3; b += (c3 and 255) * w3 }
                    if (al == 0) 0 else (minOf(255, al) shl 24) or (r / al shl 16) or (g / al shl 8) or (b / al) } } }
        bitmap!!.setPixels(out, 0, bw, 0, 0, bw, high)
    }
    private fun at(s: IntArray, x: Int, y: Int) = if (x in 0 until w && y in 0 until h) s[y * w + x] else 0
}
