package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ScrollView
import android.widget.TextView
import dev.typemore.ime.R

/** What a [Sheet] shows: either words or a picture. [id] is the entry of the clipboard that it came from. */
class Shown(val id: Long, val text: String?, val picture: Bitmap?)

/** An entry of the clipboard to look at while typing. A line on top has the buttons, everything below is the text, which scrolls, or the picture, which two fingers enlarge. */
@SuppressLint("ViewConstructor")
class Sheet(ctx: Context, theme: Theme, val what: Shown, private val host: Host) : ViewGroup(ctx) {
    interface Host { fun onSheetClosed(s: Sheet); fun onSheetCopied(text: String) }
    /** For one that is a window of its own: how far a finger has gone with it, or with its lower right corner. */
    interface Mover { fun move(dx: Int, dy: Int); fun size(dx: Int, dy: Int) }
    var mover: Mover? = null
    var theme = theme; set(v) { field = v; words?.setTextColor(v.text); invalidate() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val words = what.text?.let { TextView(ctx).apply { text = if (it.length > MOST) it.take(MOST) + "…\n（太长了，后面没有显示）" else it; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f); setLineSpacing(0f, 1.12f); setPadding(dp(12), 0, dp(12), dp(12)) } }
    private val body: View = words?.let { w -> ScrollView(ctx).apply { isVerticalScrollBarEnabled = true; addView(w) } } ?: Picture(ctx, what.picture!!) { x, y -> mover?.move(x, y) }

    init {
        setWillNotDraw(false); addView(body); this.theme = theme; clipToOutline = true; contentDescription = "展示的内容"
        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(14f)) }
    }
    /** How high it would like to be with this width. */
    fun wish(w: Int): Int { val b = what.picture; return dp(TOP) + if (b != null) (w.toFloat() * b.height / b.width).toInt() else { words!!.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), 0); words.measuredHeight } }
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs); setMeasuredDimension(w, h); body.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxOf(0, h - dp(TOP)), MeasureSpec.EXACTLY)) }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) = body.layout(0, dp(TOP), r - l, b - t)

    override fun onDraw(c: Canvas) {
        fill.color = theme.card; c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dp(14f), dp(14f), fill); val cy = dp(TOP) / 2f; if (words != null) Icons.draw(c, context, R.drawable.ic_content_copy, theme.textDim, dp(20f), cy, dp(16f)); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, width - dp(20f), cy, dp(18f))
        if (mover != null) { fill.color = theme.textDim; fill.alpha = 110; c.drawRoundRect(width / 2f - dp(14f), cy - dp(2f), width / 2f + dp(14f), cy + dp(2f), dp(2f), dp(2f), fill) }
    }
    /** The corner that changes its size lies on what it shows, so it has to be seen on a picture, too. */
    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c); if (mover == null) return; val x = width - dp(7f); val y = height - dp(7f)
        for ((color, w) in listOf(theme.card to dp(4f), theme.textDim to dp(1.8f))) { line.color = color; line.strokeWidth = w; for (k in 1..2) c.drawLine(x - dp(6f) * k, y, x, y - dp(6f) * k, line) }
    }

    private enum class On { NOTHING, COPY, CLOSE, MOVE, SIZE }
    private var on = On.NOTHING; private var x = 0f; private var y = 0f
    override fun onInterceptTouchEvent(e: MotionEvent) = mover != null && e.actionMasked == MotionEvent.ACTION_DOWN && e.x > width - dp(30f) && e.y > height - dp(30f)
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; on = if (e.y > dp(TOP)) (if (mover != null && e.x > width - dp(30f)) On.SIZE else On.NOTHING) else if (e.x > width - dp(44f)) On.CLOSE else if (words != null && e.x < dp(44f)) On.COPY else On.MOVE }
            MotionEvent.ACTION_MOVE -> { val dx = e.rawX - x; val dy = e.rawY - y; if (on == On.COPY || on == On.CLOSE) { if (kotlin.math.hypot(dx, dy) > dp(8f)) on = On.MOVE else return true }
                // Windows go by whole pixels. What is left of a slow finger's way counts the next time.
                val nx = dx.toInt(); val ny = dy.toInt(); x += nx; y += ny; if (on == On.MOVE) mover?.move(nx, ny) else if (on == On.SIZE) mover?.size(nx, ny) }
            MotionEvent.ACTION_UP -> { val was = on; on = On.NOTHING; if (was == On.CLOSE) host.onSheetClosed(this) else if (was == On.COPY) host.onSheetCopied(what.text!!) }
            MotionEvent.ACTION_CANCEL -> on = On.NOTHING
        }
        return true
    }
    companion object { /** The line on top, in dp. */ const val TOP = 32; /** Characters that are shown: laying out a whole book would hold up the keyboard. */ const val MOST = 20_000 }
}

/** A picture that fits, until two fingers or two taps make it larger. One finger moves it then, and otherwise tells [drag] where it goes. */
@SuppressLint("ViewConstructor")
private class Picture(ctx: Context, private val b: Bitmap, private val drag: (Int, Int) -> Unit) : View(ctx) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val m = Matrix()
    /** How much larger than what fits, and how far its middle is from the middle of the view. */ private var z = 1f; private var ox = 0f; private var oy = 0f
    private val fit get() = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
    private fun keep() { val s = fit * z; val x = maxOf(0f, (b.width * s - width) / 2); val y = maxOf(0f, (b.height * s - height) / 2); ox = ox.coerceIn(-x, x); oy = oy.coerceIn(-y, y); invalidate() }
    private fun zoom(to: Float, x: Float, y: Float) { val n = to.coerceIn(1f, maxOf(4f, 2 * width / (b.width * fit))); val k = n / z; val dx = x - width / 2f; val dy = y - height / 2f; ox = dx - (dx - ox) * k; oy = dy - (dy - oy) * k; z = n; keep() }
    private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { zoom(z * d.scaleFactor, d.focusX, d.focusY); return true } }).apply { isQuickScaleEnabled = false }
    /** A long one becomes as wide as there is room. */
    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() { override fun onDoubleTap(e: MotionEvent): Boolean { if (z > 1.05f) { z = 1f; keep() } else zoom(maxOf(2f, width / (b.width * fit)), e.x, e.y); return true } })
    private var x = 0f; private var y = 0f; private var id = -1
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = keep()
    override fun onDraw(c: Canvas) { val s = fit * z; m.setScale(s, s); m.postTranslate((width - b.width * s) / 2 + ox, (height - b.height * s) / 2 + oy); c.clipRect(0, 0, width, height); c.drawBitmap(b, m, p) }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e); taps.onTouchEvent(e)
        when (e.actionMasked) {
            // On the screen, not in the view: that one may go along.
            MotionEvent.ACTION_DOWN -> { id = e.getPointerId(0); x = e.rawX; y = e.rawY }
            MotionEvent.ACTION_POINTER_DOWN -> id = -1
            MotionEvent.ACTION_MOVE -> if (id >= 0) { val dx = e.rawX - x; val dy = e.rawY - y; if (z > 1.01f) { x = e.rawX; y = e.rawY; ox += dx; oy += dy; keep() } else { x += dx.toInt(); y += dy.toInt(); drag(dx.toInt(), dy.toInt()) } }
        }
        return true
    }
}
