package dev.typemore.ime.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.View
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import kotlin.math.roundToInt

/** 文乃's head, as small as an icon, hiding her eyes from a password: with [Prefs.moe] it takes the place of the picture beside one. She raises her hands once and keeps them there. */
object Shy {
    private const val SIZE = 20; private const val STEPS = 4; /** Between two steps, in ms. */ const val EACH = 100L
    private var sheet: Bitmap? = null; private val src = Rect(); private val dst = Rect(); private val paint = Paint()
    private fun sheet(c: Context) = sheet ?: BitmapFactory.decodeResource(c.resources, R.drawable.shy, BitmapFactory.Options().apply { inScaled = false }).also { sheet = it }
    /** In whole pixels of the screen for each of hers. */
    private val each get() = maxOf(1, (dp(20f) / SIZE).roundToInt()); val size get() = each * SIZE
    /** What she does now if a password came at [since]. */
    fun step(since: Long) = if (Ticker.still) STEPS - 1 else ((SystemClock.uptimeMillis() - since) / EACH).toInt().coerceIn(0, STEPS - 1)
    /** Has [again] called whenever there is something new to see. */
    fun play(v: View, again: () -> Unit) { if (!Ticker.still) for (i in 1 until STEPS) v.postDelayed(again, EACH * i) }
    private fun cut(s: Int) { val y = Girls.now.ordinal * SIZE; src.set(s * SIZE, y, (s + 1) * SIZE, y + SIZE) }
    fun draw(c: Canvas, ctx: Context, s: Int, cx: Float, cy: Float) { cut(s); val l = (cx - size / 2f).roundToInt(); val t = (cy - size / 2f).roundToInt(); dst.set(l, t, l + size, t + size); c.drawBitmap(sheet(ctx), src, dst, paint) }
    /** The same for a view that shows a picture. */
    fun picture(ctx: Context) = AnimationDrawable().apply { isOneShot = true; for (s in (if (Ticker.still) STEPS - 1 else 0) until STEPS) { val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); draw(Canvas(b), ctx, s, size / 2f, size / 2f); addFrame(BitmapDrawable(ctx.resources, b), EACH.toInt()) }; start() }
}
