package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.Prefs
import dev.typemore.ime.str

/** The buttons of the strip in the empty space beside the keys of one hand, in one column or two. The strip itself is left to the candidates then. */
@SuppressLint("ViewConstructor")
class Rail(ctx: Context, var theme: Theme, private val strip: StripView, private val host: StripView.Host) : View(ctx), Ticker.Anim {
    var cols = 1; private val tools get() = strip.tools; private val rows get() = (tools.size + cols - 1) / cols
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private var hot = -1; private var hotA = 0f; private var down = false; private var held = false
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES; contentDescription = str(dev.typemore.ime.R.string.tool_modes) }
    private fun x(i: Int) = width / cols * (i % cols + .5f); private fun y(i: Int) = height.toFloat() / rows * (i / cols + .5f)
    override fun onDraw(c: Canvas) { val size = minOf(dp(21f), width * .8f / cols); for ((i, t) in tools.withIndex()) {
        if (i == hot && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawCircle(x(i), y(i), minOf(dp(18f), width / 2f / cols), fill) }; strip.draw(c, t, x(i), y(i), size, theme.textDim, theme.textDim) } }
    override fun tick(dt: Float): Boolean { if (!down) hotA = maxOf(0f, hotA - dt * 7f); invalidate(); return !down && hotA > 0f }
    private val hold = Runnable { if (down) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); host.onTools() } }
    private fun at(e: MotionEvent) = if (e.x < 0 || e.x >= width || e.y < 0 || e.y >= height) -1 else ((e.y * rows / height).toInt() * cols + (e.x * cols / width).toInt()).takeIf { it in tools.indices } ?: -1
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { hot = at(e); down = true; held = false; if (hot >= 0) { hotA = 1f; postDelayed(hold, 420); if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }; invalidate() }
            MotionEvent.ACTION_UP -> { removeCallbacks(hold); down = false; Ticker.start(this); if (!held && hot >= 0 && at(e) == hot) host.onTool(tools[hot]) }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); down = false; Ticker.start(this) }
        }
        return true
    }
}
