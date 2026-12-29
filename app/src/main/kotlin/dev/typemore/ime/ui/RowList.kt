package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderNode
import android.util.SparseArray
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import dev.typemore.ime.Prefs
import kotlin.math.abs

/**
 * Scrolling list used by every panel. Each visible row is recorded once; scrolling only moves the
 * recordings, so a fling costs the same no matter how complicated the rows are.
 */
abstract class RowList(ctx: Context, var theme: Theme) : View(ctx), Ticker.Anim {
    abstract fun rows(): Int
    abstract fun rowHeight(i: Int): Int
    abstract fun drawRow(c: Canvas, i: Int, w: Int)
    /** What to highlight under the finger, in row coordinates. Null where there is nothing: a tap there does nothing and is not felt either. */
    open fun hot(i: Int, x: Float, y: Float): RectF? = null
    open fun onTap(i: Int, x: Float, y: Float) {}
    open fun onHold(i: Int, x: Float, y: Float): Boolean = false
    /** The finger that held something moves on without having been lifted. If this returns true, it says where to and at last that it is up, and the list stays where it is. */
    open fun onCarry(e: MotionEvent): Boolean = false
    /** Width is known or changed: recompute rows here. */
    open fun arrange(w: Int) {}
    open fun onScrolled(first: Int, last: Int) {}

    private var tops = IntArray(1); private var off = 0f; private val scroller = OverScroller(ctx); private var vt: VelocityTracker? = null
    private val live = SparseArray<RenderNode>(); private val pool = ArrayList<RenderNode>()
    private var y0 = 0f; private var x0 = 0f; private var off0 = 0f; private var drag = false; private var downRow = -1; private var hotRect: RectF? = null; private var hotA = 0f; private var down = false; private var held = false; private var carrying = false
    private val hotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hold = Runnable { if (down && !drag && downRow >= 0 && onHold(downRow, x0, y0 + off - tops[downRow])) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); down = false; Ticker.start(this) } }

    val total get() = tops[tops.size - 1]
    private val max get() = maxOf(0f, (total - height).toFloat())
    fun reload(keep: Boolean = false) { if (width == 0) return; arrange(width); val n = rows(); tops = IntArray(n + 1); for (i in 0 until n) tops[i + 1] = tops[i] + rowHeight(i); drop(); if (!keep) { scroller.abortAnimation(); off = 0f } else off = off.coerceIn(0f, max); downRow = -1; hotRect = null; invalidate() }
    fun refresh(i: Int) { live.get(i)?.let { pool += it; live.remove(i) }; invalidate() }
    fun rowTop(i: Int) = tops[i]
    /** Where it is in the view now. */ fun rowY(i: Int) = tops[i] - off
    fun scrollToRow(i: Int) { scroller.abortAnimation(); scroller.startScroll(0, off.toInt(), 0, (tops[i].toFloat().coerceAtMost(max) - off).toInt(), 260); Ticker.start(this) }
    /** Row [i] at the top, or as far up as it gets, without any movement to see. */
    fun show(i: Int) { if (i in 1 until tops.size) { off = tops[i].toFloat().coerceAtMost(max); invalidate() } }
    fun firstVisible() = find(off)
    private fun drop() { for (i in 0 until live.size()) pool += live.valueAt(i); live.clear() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (w != ow) reload(ow != 0) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); drop(); for (n in pool) n.discardDisplayList(); pool.clear() }

    private fun find(y: Float): Int { var lo = 0; var hi = tops.size - 2; while (lo < hi) { val m = (lo + hi + 1) / 2; if (tops[m] <= y) lo = m else hi = m - 1 }; return maxOf(0, lo) }
    override fun onDraw(c: Canvas) {
        val n = tops.size - 1; if (n == 0) return; val a = find(off); var b = a; while (b < n - 1 && tops[b + 1] < off + height) b++
        val hw = c.isHardwareAccelerated
        if (hw) { var i = 0; while (i < live.size()) { val k = live.keyAt(i); if (k < a - 3 || k > b + 3) { pool += live.valueAt(i); live.removeAt(i) } else i++ } }
        for (i in a..b) { val y = tops[i] - off
            if (!hw) { c.save(); c.translate(0f, y); drawRow(c, i, width); c.restore(); continue }
            var node = live.get(i); if (node == null || !node.hasDisplayList()) { if (node == null) node = if (pool.isEmpty()) RenderNode("row") else pool.removeAt(pool.size - 1); val h = tops[i + 1] - tops[i]; node.setPosition(0, 0, width, h); val cv = node.beginRecording(width, h); try { drawRow(cv, i, width) } finally { node.endRecording() }; live.put(i, node) }
            node.translationY = y; c.drawRenderNode(node) }
        val r = hotRect; if (r != null && hotA > 0f && downRow in 0 until n) { hotPaint.color = theme.press; hotPaint.alpha = (hotPaint.alpha * hotA).toInt(); val y = tops[downRow] - off; c.drawRoundRect(r.left, r.top + y, r.right, r.bottom + y, dp(10f), dp(10f), hotPaint) }
        onScrolled(a, b)
    }
    override fun tick(dt: Float): Boolean {
        var run = false; if (scroller.computeScrollOffset()) { off = scroller.currY.toFloat().coerceIn(0f, max); run = true }
        if (!down && hotA > 0f) { hotA = maxOf(0f, hotA - dt * 6f); run = run || hotA > 0f }
        invalidate(); return run
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = vt ?: VelocityTracker.obtain().also { vt = it }; v.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { val moving = !scroller.isFinished; scroller.abortAnimation(); y0 = e.y; x0 = e.x; off0 = off; drag = moving; down = true; held = false; downRow = if (e.y + off < total) find(e.y + off) else -1
                if (!moving && downRow >= 0) { hotRect = hot(downRow, e.x, e.y + off - tops[downRow]); hotA = 1f; postDelayed(hold, 380); invalidate() }; parent.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> { if (carrying) { onCarry(e); return true }; if (held && !drag && maxOf(abs(e.y - y0), abs(e.x - x0)) > dp(7f) && onCarry(e)) { carrying = true; return true }; if (!drag && abs(e.y - y0) > dp(7f)) { drag = true; y0 = e.y; off0 = off; removeCallbacks(hold); down = false; Ticker.start(this) }; if (drag) { off = (off0 + y0 - e.y).coerceIn(0f, max); invalidate() } }
            MotionEvent.ACTION_UP -> { removeCallbacks(hold); down = false; Ticker.start(this); if (carrying) { carrying = false; onCarry(e) } else
                if (drag) { v.computeCurrentVelocity(1000); if (abs(v.yVelocity) > dp(60f)) { scroller.fling(0, off.toInt(), 0, -v.yVelocity.toInt(), 0, 0, 0, max.toInt()); Ticker.start(this) } }
                else if (!held && downRow >= 0 && hot(downRow, e.x, e.y + off - tops[downRow]) != null) { if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onTap(downRow, e.x, e.y + off - tops[downRow]) }; vt?.recycle(); vt = null }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); down = false; if (carrying) { carrying = false; onCarry(e) }; Ticker.start(this); vt?.recycle(); vt = null }
        }
        return true
    }
}
