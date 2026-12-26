package dev.typemore.ime.ui

import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable

val density: Float get() = Resources.getSystem().displayMetrics.density
fun dp(v: Float) = v * density
fun dp(v: Int) = (v * density + .5f).toInt()

/** Tinted icons, decoded once. */
object Icons {
    private val cache = HashMap<Long, Drawable>()
    fun get(ctx: Context, id: Int, color: Int): Drawable = (if (cache.size > 200) cache.also { it.clear() } /* colours being tried out */ else cache).getOrPut(id.toLong() shl 32 or (color.toLong() and 0xFFFFFFFFL)) { ctx.getDrawable(id)!!.mutate().apply { setTint(color); isAutoMirrored = false } }
    fun draw(c: Canvas, ctx: Context, id: Int, color: Int, cx: Float, cy: Float, size: Float) { val d = get(ctx, id, color); val h = size / 2; d.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt()); d.draw(c) }
    fun clear() = cache.clear()
}

val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
fun textPaint(size: Float, face: Typeface = Typeface.DEFAULT, align: Paint.Align = Paint.Align.CENTER) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = size; typeface = face; textAlign = align }
/** Baseline that centres capital-height text on [cy]. */
fun Paint.baseline(cy: Float) = cy - (ascent() + descent()) / 2
private val glyph = Rect()
/** Full-width punctuation sits in one corner or half of its square: how far right to draw it so that what is visible of it is centred. For paints that centre their text. */
fun Paint.nudge(s: String): Float { if (s.length != 1 || s[0] !in '\u3001'..'\u301B' && s[0] !in '\uFF01'..'\uFF64') return 0f; getTextBounds(s, 0, 1, glyph); return measureText(s) / 2 - glyph.exactCenterX() }
fun Paint.ellipsize(s: String, max: Float): String { if (measureText(s) <= max) return s; val n = breakText(s, true, max - measureText("…"), null); return s.substring(0, n) + "…" }
/** Makes [s] up to a fifth smaller before anything is cut off, because the same words are longer in some languages. */
fun Paint.fit(s: String, max: Float): String { val w = measureText(s); if (w > max) textSize *= ((max - 1f) / w).coerceAtLeast(.8f) * .995f; return ellipsize(s, max) }
