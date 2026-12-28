package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.str
import kotlin.math.abs

/** Keys for the kind of app that is typed into: a few rows between the halves of the keyboard, or one on the strip in the place of its buttons, which moves sideways if it is too long. */
@SuppressLint("ViewConstructor")
class KeyBar(ctx: Context, var theme: Theme, val keys: List<Key>, private val strip: StripView, private val onKey: (Key) -> Unit) : View(ctx), Ticker.Anim {
    /** How many are beside each other between the halves, 0 on the strip. */ var cols = 0; set(v) { if (field != v) { field = v; off = 0f; shown = order(); invalidate() } }
    /** The keys as they are on show. */ var shown = keys; private set
    /** Between the halves the arrows begin a row of their own if they fit into one, and shorter keys come before them. */
    private fun order(): List<Key> { val a = keys.indexOfFirst { it.code in ARROWS }; if (cols < 4 || a < 0) return keys; val arrows = keys.filter { it.code in ARROWS }; val rest = keys.drop(a) - arrows.toSet(); val n = (cols - a % cols) % cols; return keys.take(a) + rest.take(n) + arrows + rest.drop(n) }
    /** As many as there is room for between the halves. */ var most = keys.size; set(v) { if (field != v) { field = v; invalidate() } }
    /** [K.CTRL] is on for the next key (1) or until it is tapped again (2). */ var ctrl = 0; set(v) { if (field != v) { field = v; invalidate() } }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val label = textPaint(dp(14.5f), medium); private val at = RectF()
    private var off = 0f; private val scroller = OverScroller(ctx); private var vt: VelocityTracker? = null
    private var hot = -1; private var hotA = 0f; private var down = false; private var drag = false; private var held = false; private var x0 = 0f; private var off0 = 0f
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES; contentDescription = str(S.key_bar) }

    private val count get() = if (cols > 0) minOf(most, keys.size) else keys.size
    /** Its ends on the strip, and between them those of the gap if it goes around one. */ private val room get() = strip.keyRoom()
    private val wide get() = room.let { maxOf(dp(LEAST), (it[1] - it[0]) / keys.size) }
    private val max get() = room.let { if (cols > 0 || it[3] > it[2]) 0f else maxOf(0f, wide * keys.size - (it[1] - it[0])) }
    /** Where key [i] is. */
    fun cell(i: Int): RectF {
        if (cols > 0) { val rows = (count + cols - 1) / cols; val w = width.toFloat() / cols; val h = height.toFloat() / rows; at.set(w * (i % cols), h * (i / cols), w * (i % cols + 1), h * (i / cols + 1)); return at }
        val r = room; if (r[3] > r[2]) { val near = (keys.size + 1) / 2; val far = i >= near; val a = if (far) r[3] else r[0]; val b = if (far) r[1] else r[2]; val w = (b - a) / if (far) keys.size - near else near; val k = if (far) i - near else i; at.set(a + w * k, 0f, a + w * (k + 1), height.toFloat()); return at }
        val x = r[0] + wide * i - off; at.set(x, 0f, x + wide, height.toFloat()); return at
    }
    override fun onDraw(c: Canvas) {
        val r = room; c.save(); if (cols == 0) c.clipRect(r[0], 0f, r[1], height.toFloat())
        for (i in 0 until count) { val q = cell(i); if (cols == 0 && (q.right < r[0] || q.left > r[1])) continue; val k = shown[i]; val m = dp(2f); val y = if (cols > 0) dp(3f) else dp(6f); val on = k.code == K.CTRL && ctrl > 0
            fill.color = if (on) theme.accent else theme.keyFn; c.drawRoundRect(q.left + m, q.top + y, q.right - m, q.bottom - y, dp(8f), dp(8f), fill); if (i == hot && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawRoundRect(q.left + m, q.top + y, q.right - m, q.bottom - y, dp(8f), dp(8f), fill) }
            val ink = if (on) theme.onAccent else theme.onFn; val icon = when (k.code) { K.LEFT -> R.drawable.ic_chevron_left; K.RIGHT -> R.drawable.ic_chevron_right; K.UP -> R.drawable.ic_expand_less; K.DOWN -> R.drawable.ic_expand_more; else -> 0 }
            if (icon != 0) Icons.draw(c, context, icon, ink, q.centerX(), q.centerY(), dp(20f)) else { label.color = ink; label.textSize = dp(if (k.label.length > 1) 13.5f else 17f); val fit = (q.width() - m * 2 - dp(4f)) / label.measureText(k.label); if (fit < 1f) label.textSize *= fit; c.drawText(k.label, q.centerX(), label.baseline(q.centerY()), label) }
            // Until it is tapped again.
            if (k.code == K.CTRL && ctrl == 2) { fill.color = ink; c.drawRect(q.centerX() - dp(8f), q.bottom - y - dp(5f), q.centerX() + dp(8f), q.bottom - y - dp(3.5f), fill) } }
        c.restore()
    }
    override fun tick(dt: Float): Boolean { var run = false; if (scroller.computeScrollOffset()) { off = scroller.currX.toFloat().coerceIn(0f, max); run = true }; if (!down && hotA > 0f) { hotA = maxOf(0f, hotA - dt * 7f); run = run || hotA > 0f }; invalidate(); return run }
    private fun find(e: MotionEvent): Int { val r = room; if (cols == 0 && (e.x < r[0] || e.x >= r[1])) return -1; return (0 until count).firstOrNull { cell(it).contains(e.x, e.y) } ?: -1 }
    /** The arrows go on for as long as they are held. */
    private val again: Runnable = object : Runnable { override fun run() { val k = shown.getOrNull(hot) ?: return; if (down && !drag && k.code in ARROWS) { held = true; onKey(k); postDelayed(this, 55) } } }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = vt ?: VelocityTracker.obtain().also { vt = it }; v.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { drag = !scroller.isFinished; scroller.abortAnimation(); x0 = e.x; off0 = off; held = false; hot = if (drag) -1 else find(e); down = true; if (hot >= 0) { hotA = 1f; postDelayed(again, 380); if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }; parent.requestDisallowInterceptTouchEvent(true); invalidate() }
            MotionEvent.ACTION_MOVE -> { if (!drag && !held && max > 0f && abs(e.x - x0) > dp(8f)) { drag = true; x0 = e.x; down = false; removeCallbacks(again); Ticker.start(this) }; if (drag) { off = (off0 + x0 - e.x).coerceIn(0f, max); invalidate() } }
            MotionEvent.ACTION_UP -> { removeCallbacks(again); down = false; if (drag) { v.computeCurrentVelocity(1000); scroller.fling(off.toInt(), 0, -v.xVelocity.toInt(), 0, 0, max.toInt(), 0, 0) } else if (!held && hot >= 0 && find(e) == hot) onKey(shown[hot]); Ticker.start(this); vt?.recycle(); vt = null }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(again); down = false; Ticker.start(this); vt?.recycle(); vt = null }
        }
        return true
    }
    companion object { /** Width of a key on the strip, in dp. */ const val LEAST = 41f; /** Between the halves. */ const val CELL = 50f; const val LOW = 38f; private val ARROWS = setOf(K.LEFT, K.RIGHT, K.UP, K.DOWN) }
}
