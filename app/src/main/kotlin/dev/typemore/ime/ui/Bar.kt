package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.Prefs

/** Something that keeps to the two halves of a split keyboard: [margin] is what stays empty at the sides, [gap] what is between them, 0 for none. */
interface Halves { fun bounds(margin: Float, gap: Float) }

/** One button of a [Bar]; without anything to [run] it is only words. */
class Act(val icon: Int, val label: String, val look: Look = Look.PLAIN, val run: (() -> Unit)?) { enum class Look { PLAIN, MAIN, DANGER } }

/** The buttons below a panel. With enough room their icon is beside the word, otherwise above it. */
@SuppressLint("ViewConstructor")
class Bar(ctx: Context, private var theme: Theme, private val acts: () -> List<Act>) : View(ctx), Halves, Ticker.Anim {
    private var list: List<Act> = emptyList(); private var ls = FloatArray(0); private var rs = FloatArray(0)
    private var margin = 0f; private var gap = 0f; /** All of them look alike. */ private var beside = false; private var hot = -1; private var hotA = 0f; private var down = false
    private val p = textPaint(dp(13.5f), medium); private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fun restyle(t: Theme) { theme = t; invalidate() }
    override fun bounds(margin: Float, gap: Float) { if (margin == this.margin && gap == this.gap) return; this.margin = margin; this.gap = gap; reload() }
    /** Asks again which buttons there are. */
    fun reload() { list = acts(); hot = -1; lay(); invalidate() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = lay()
    private fun lay() {
        val n = list.size; ls = FloatArray(n); rs = FloatArray(n); if (n == 0 || width == 0) return; val apart = gap > 0f && Prefs.splitBar && n > 1; val edge = if (apart) maxOf(margin, dp(5f)) else dp(5f); val left = if (apart) (n + 1) / 2 else n
        fun row(from: Int, to: Int, a: Float, b: Float) { var sum = 0f; for (i in from until to) sum += weight(list[i]); var x = a; for (i in from until to) { ls[i] = x; x += (b - a) * weight(list[i]) / sum; rs[i] = x } }
        row(0, left, edge, if (apart) (width - gap) / 2 else width - edge); if (apart) row(left, n, (width + gap) / 2, width - edge)
        p.textSize = dp(13.5f); beside = list.indices.all { list[it].run == null || p.measureText(list[it].label) + dp(42f) <= rs[it] - ls[it] - dp(4f) }
    }
    private fun weight(a: Act) = if (a.run == null) 1.8f else 1f
    override fun onDraw(c: Canvas) {
        val t = dp(4f); val b = height - dp(5f); val cy = (t + b) / 2; val r = dp(14f)
        for ((i, a) in list.withIndex()) { val l = ls[i] + dp(2f); val e = rs[i] - dp(2f); val cx = (l + e) / 2; val w = e - l; p.textSize = dp(13.5f)
            if (a.run == null) { p.color = theme.text; c.drawText(p.ellipsize(a.label, w), cx, p.baseline(cy), p); continue }
            fill.color = if (a.look == Act.Look.MAIN) theme.accent else theme.card; c.drawRoundRect(l, t, e, b, r, r, fill)
            if (i == hot && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawRoundRect(l, t, e, b, r, r, fill) }
            val ink = when (a.look) { Act.Look.MAIN -> theme.onAccent; Act.Look.DANGER -> theme.danger; else -> theme.text }; p.color = ink
            if (beside) { val tw = p.measureText(a.label); val x = cx - (tw + dp(24f)) / 2; Icons.draw(c, context, a.icon, ink, x + dp(9f), cy, dp(18f)); c.drawText(a.label, x + dp(24f) + tw / 2, p.baseline(cy), p) }
            else { p.textSize = dp(10.5f); val m = p.measureText(a.label); if (m > w - dp(2f)) p.textSize *= (w - dp(2f)) / m; Icons.draw(c, context, a.icon, ink, cx, cy - dp(7f), dp(18f)); c.drawText(a.label, cx, p.baseline(cy + dp(11.5f)), p) } }
    }
    private fun at(x: Float) = list.indices.firstOrNull { list[it].run != null && x >= ls[it] && x < rs[it] } ?: -1
    override fun tick(dt: Float): Boolean { if (!down) hotA = maxOf(0f, hotA - dt * 7f); invalidate(); return !down && hotA > 0f }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { hot = at(e.x); hotA = 1f; down = true; invalidate() }
            // A finger that has left its button does not press it any more.
            MotionEvent.ACTION_MOVE -> if (down && hot >= 0 && at(e.x) != hot) { down = false; Ticker.start(this) }
            MotionEvent.ACTION_UP -> { val i = if (down && e.y > -dp(12f)) hot else -1; down = false; Ticker.start(this); if (i >= 0) { if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); list[i].run?.invoke() } }
            MotionEvent.ACTION_CANCEL -> { down = false; Ticker.start(this) }
        }
        return true
    }
    companion object { /** In dp. */ const val HEIGHT = 52 }
}
