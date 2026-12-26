package dev.typemore.ime.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import dev.typemore.ime.ui.dp

/** A field of all shades of one hue, and a bar of all hues below it. [live] while the finger moves, [done] when it is lifted. */
@SuppressLint("ViewConstructor")
class ColorPick(ctx: Context, private val line: Int, private val live: (Int) -> Unit, private val done: () -> Unit) : View(ctx) {
    private val hsv = floatArrayOf(0f, 0f, 1f); private val field = RectF(); private val bar = RectF(); private var grab = 0
    private val a = Paint(); private val b = Paint(); private val h = Paint(Paint.ANTI_ALIAS_FLAG); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var hue = -1f
    val color get() = Color.HSVToColor(hsv)
    init { isFocusable = true; contentDescription = str(S.look_color) }

    /** Greys have no hue and black has no strength: keep what was there, or the handles would jump. */
    fun set(c: Int) { if (c == color) return; val n = FloatArray(3); Color.colorToHSV(c, n); if (n[2] == 0f) n[1] = hsv[1]; if (n[1] == 0f || n[2] == 0f) n[0] = hsv[0]; n.copyInto(hsv); invalidate() }

    override fun onMeasure(w: Int, hs: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(222))
    override fun onSizeChanged(w: Int, h0: Int, ow: Int, oh: Int) { val m = dp(14f); bar.set(m, h0 - dp(34f), w - m, h0 - dp(10f)); field.set(m, m, w - m, bar.top - dp(18f)); hue = -1f
        b.shader = LinearGradient(0f, field.top, 0f, field.bottom, 0, Color.BLACK, Shader.TileMode.CLAMP); h.shader = LinearGradient(bar.left, 0f, bar.right, 0f, IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f % 360, 1f, 1f)) }, null, Shader.TileMode.CLAMP) }
    override fun onDraw(c: Canvas) {
        if (hue != hsv[0]) { hue = hsv[0]; a.shader = LinearGradient(field.left, 0f, field.right, 0f, Color.WHITE, Color.HSVToColor(floatArrayOf(hue, 1f, 1f)), Shader.TileMode.CLAMP) }
        c.drawRoundRect(field, dp(10f), dp(10f), a); c.drawRoundRect(field, dp(10f), dp(10f), b); c.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, h)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = line; c.drawRoundRect(field, dp(10f), dp(10f), p)
        knob(c, field.left + field.width() * hsv[1], field.top + field.height() * (1 - hsv[2]), color); knob(c, bar.left + bar.width() * hsv[0] / 360, bar.centerY(), Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f)))
    }
    private fun knob(c: Canvas, x: Float, y: Float, fill: Int) { p.style = Paint.Style.FILL; p.color = 0x55000000; c.drawCircle(x, y, dp(13f), p); p.color = -1; c.drawCircle(x, y, dp(12f), p); p.color = fill or (0xFF shl 24); c.drawCircle(x, y, dp(9.5f), p) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { grab = if (e.y > (field.bottom + bar.top) / 2) 2 else 1; parent.requestDisallowInterceptTouchEvent(true); move(e.x, e.y) }
            MotionEvent.ACTION_MOVE -> move(e.x, e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { grab = 0; done() }
        }
        return true
    }
    private fun move(x: Float, y: Float) { if (grab == 2) hsv[0] = (((x - bar.left) / bar.width()).coerceIn(0f, 1f) * 360).coerceAtMost(359.9f) else { hsv[1] = ((x - field.left) / field.width()).coerceIn(0f, 1f); hsv[2] = 1 - ((y - field.top) / field.height()).coerceIn(0f, 1f) }; invalidate(); live(color) }
    /** Arrow keys move the shade, with Shift the hue. */
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        val d = when (code) { KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN -> -1; KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP -> 1; else -> return super.onKeyDown(code, e) }
        if (e.isShiftPressed) hsv[0] = (hsv[0] + d * 4 + 360) % 360 else { val i = if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else 2; hsv[i] = (hsv[i] + d * .02f).coerceIn(0f, 1f) }; invalidate(); live(color); done(); return true }
}
