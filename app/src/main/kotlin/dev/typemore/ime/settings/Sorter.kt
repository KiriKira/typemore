package dev.typemore.ime.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp

/** Rows that change places by dragging them at a handle. A screen reader moves them by actions of the handle instead. */
class Sorter(ctx: Context, private val theme: Theme, /** Called with every place it passes. */ private val passed: () -> Unit, /** Called when it has been put down. */ private val moved: () -> Unit) : ViewGroup(ctx) {
    private val rows = ArrayList<View>(); private val tops = HashMap<View, Int>(); private val line = Paint().apply { color = theme.divider }
    private var held: View? = null; private var grip = 0f
    /** The rows from top to bottom, by what they were added with. */
    val order: List<Any?> get() = rows.map { it.tag }

    init { setWillNotDraw(false) }
    fun row(key: Any, v: View, handle: View) {
        v.tag = key; rows += v; addView(v); handle.setOnTouchListener { h, e -> drag(v, h, e) }
        handle.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, i: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, i); val at = rows.indexOf(v); if (at > 0) i.addAction(AccessibilityNodeInfo.AccessibilityAction(UP, str(S.move_up))); if (at < rows.size - 1) i.addAction(AccessibilityNodeInfo.AccessibilityAction(DOWN, str(S.move_down))) }
            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean { val at = rows.indexOf(v); val to = when (action) { UP -> at - 1; DOWN -> at + 1; else -> return super.performAccessibilityAction(host, action, args) }; if (to !in rows.indices) return false; swap(at, to); moved(); return true }
        }
    }

    private fun drag(v: View, h: View, e: MotionEvent): Boolean {
        val y = e.rawY
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (held != null) return false; held = v; grip = y - tops.getValue(v); v.animate().cancel(); v.translationY = 0f; parent.requestDisallowInterceptTouchEvent(true); v.background = GradientDrawable().apply { setColor(theme.chip); cornerRadius = dp(18f) }; v.translationZ = dp(4f); h.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
            MotionEvent.ACTION_MOVE -> if (held === v) {
                val top = (y - grip).coerceIn(0f, (height - v.height).toFloat())
                while (true) { val at = rows.indexOf(v); val up = rows.getOrNull(at - 1); val down = rows.getOrNull(at + 1)
                    val to = if (up != null && top < tops.getValue(up) + up.height / 2f) at - 1 else if (down != null && top + v.height > tops.getValue(down) + down.height / 2f) at + 1 else break
                    swap(at, to); h.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK) }
                v.translationY = top - tops.getValue(v); invalidate() }
            // Cancelled or not: what is seen is what was chosen.
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (held === v) { held = null; v.background = null; v.animate().translationY(0f).translationZ(0f).setDuration(MS).start(); invalidate(); moved() }
        }
        return true
    }
    private fun swap(a: Int, b: Int) { val other = rows[b]; val was = tops[other] ?: 0; java.util.Collections.swap(rows, a, b); place(); passed(); if (other !== held) { other.translationY += was - tops.getValue(other); other.animate().translationY(0f).setDuration(MS).start() } }

    /** Has the rows change to this order by themselves. */
    fun arrange(to: List<Any?>) { if (to == order) return; val was = HashMap(tops); rows.sortBy { to.indexOf(it.tag) }; place(); for (v in rows) { v.translationY += (was[v] ?: continue) - tops.getValue(v); v.animate().translationY(0f).setDuration(MS).start() } }

    private fun place() { var y = 0; for (v in rows) { tops[v] = y; v.layout(0, y, v.measuredWidth, y + v.measuredHeight); y += v.measuredHeight }; invalidate() }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place()
    override fun onMeasure(w: Int, h: Int) { val u = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED); val x = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w), MeasureSpec.EXACTLY); for (v in rows) v.measure(x, u); setMeasuredDimension(MeasureSpec.getSize(w), rows.sumOf { it.measuredHeight }) }
    override fun onDraw(c: Canvas) { val h = maxOf(1f, dp(.6f)); for (v in rows.drop(1)) { val y = tops[v] ?: continue; c.drawRect(dp(16f), y.toFloat(), width.toFloat(), y + h, line) } }

    // Ids of an action have to be those of a resource.
    private companion object { const val MS = 160L; const val UP = android.R.id.button1; const val DOWN = android.R.id.button2 }
}
