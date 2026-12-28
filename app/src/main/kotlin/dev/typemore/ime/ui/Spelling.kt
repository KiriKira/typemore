package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.Prefs
import dev.typemore.ime.ime.Snap

/** What is being typed, syllable by syllable, on a tab that sticks out above the keyboard, so that nothing on the keyboard has to move for it. Touching a syllable types it anew. */
@SuppressLint("ViewConstructor")
class Spelling(ctx: Context, var theme: Theme, private val onPoint: (Int) -> Unit) : View(ctx) {
    private val text = textPaint(dp(14f), align = Paint.Align.LEFT); private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val shape = Path()
    private var snap: Snap? = null; private var ends = FloatArray(32); private var hot = -1
    /** The left edge is that of the screen. */ private var flush = false

    /** Returns how wide it has to be, [most] at most. */
    fun set(s: Snap, most: Float, flush: Boolean): Float {
        val k = s.line; if (ends.size < k.size) ends = FloatArray(k.size * 2); var x = 0f; for (i in k.indices) { x += text.measureText(k[i]) + if (i + 1 < s.chosen) dp(1f) else GAP; ends[i] = x }
        snap = s; this.flush = flush; invalidate(); return minOf(most, x - GAP + PAD * 2 + if (s.place >= 0) END else 0f)
    }
    /** Where the text begins: what does not fit is hidden in front, unless keys go there. */
    private fun origin(s: Snap): Float { val w = width - PAD * 2; val all = ends[s.line.size - 1] - GAP + if (s.place >= 0) END else 0f; val at = if (s.place in 1 until s.line.size) ends[s.place - 1] else if (s.place == 0) 0f else all; return PAD - if (all <= w + 1f) 0f else (at - w * if (s.place < 0) 1f else .6f).coerceIn(0f, all - w) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { val r = dp(10f); val l = if (flush) 0f else r; shape.rewind(); shape.addRoundRect(0f, 0f, w.toFloat(), h + r, floatArrayOf(l, l, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW) }
    override fun onDraw(c: Canvas) {
        val s = snap ?: return; val cy = height / 2f + dp(1f); val o = origin(s); c.clipRect(0, 0, width, height); fill.color = theme.bg; c.drawPath(shape, fill); c.clipRect(PAD - dp(5f), 0f, width - PAD + dp(5f), height.toFloat())
        for (i in s.line.indices) { val l = o + if (i == 0) 0f else ends[i - 1]; val on = s.anew && i == s.place - 1; val w = text.measureText(s.line[i])
            if (on || i == hot) { fill.color = if (on) theme.accent else theme.press; c.drawRoundRect(l - dp(4f), cy - dp(9.5f), l + w + dp(4f), cy + dp(9.5f), dp(6f), dp(6f), fill) }
            text.color = if (on) theme.onAccent else if (i < s.chosen) theme.text else theme.textDim; c.drawText(s.line[i], l, text.baseline(cy), text) }
        if (s.place >= 0 && !s.anew) { val x = o + if (s.place == 0) -dp(4f) else ends[s.place - 1] - GAP / 2; fill.color = theme.accent; c.drawRect(x - dp(.8f), cy - dp(8f), x + dp(.8f), cy + dp(8f), fill) }
    }
    /** The piece under the finger, or how many there are behind them. */
    private fun pieceAt(x: Float): Int { val s = snap ?: return -1; val q = x - origin(s) + GAP / 2; val i = s.line.indices.firstOrNull { q < ends[it] }; return i ?: if (s.place >= 0) s.line.size else s.line.size - 1 }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { hot = pieceAt(e.x); if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }
            MotionEvent.ACTION_MOVE -> if (hot >= 0 && (e.y < -dp(12f) || e.y > height + dp(12f) || pieceAt(e.x) != hot)) { hot = -1; invalidate() }
            MotionEvent.ACTION_UP -> { val i = hot; hot = -1; invalidate(); if (i >= 0) onPoint(i) }
            MotionEvent.ACTION_CANCEL -> { hot = -1; invalidate() }
        }
        return true
    }
    companion object { const val TALL = 27f; private val GAP get() = dp(8f); private val PAD get() = dp(12f); /** Room to touch behind the last syllable while keys go to another one. */ private val END get() = dp(26f) }
}
