package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.OverScroller
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import kotlin.math.abs

/** The search field in the picker, and the buttons at either end of it when typing. */
@SuppressLint("ViewConstructor")
internal class EmojiButton(ctx: Context, private var theme: Theme, private val icon: Int, private val label: Int, run: () -> Unit) : View(ctx) {
    private val p = textPaint(dp(16f), align = Paint.Align.LEFT)
    init { restyle(theme); setOnClickListener { if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); run() } }
    fun restyle(t: Theme) { theme = t; contentDescription = str(label); invalidate() }
    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val entry = icon == R.drawable.ic_search; val x = if (entry) dp(28f) else width / 2f
        if (entry) { p.color = theme.card; c.drawRoundRect(dp(7f), dp(4f), width - dp(7f), height - dp(4f), dp(18f), dp(18f), p); p.color = theme.textDim; c.drawText(contentDescription.toString(), dp(48f), p.baseline(cy), p) }
        if (isPressed) { p.color = theme.press; if (entry) c.drawRoundRect(dp(7f), dp(4f), width - dp(7f), height - dp(4f), dp(18f), dp(18f), p) else c.drawCircle(x, cy, dp(18f), p) }
        Icons.draw(c, context, icon, if (entry) theme.textDim else theme.text, x, cy, dp(if (icon == R.drawable.ic_chevron_left) 26f else 20f))
    }
}

/** The keyboard types into this line, not an EditText. The results below it stay put between insertions. */
@SuppressLint("ViewConstructor")
class EmojiSearch(ctx: Context, private var theme: Theme, private val catalog: List<String>, private val insert: (String) -> Unit, clear: () -> Unit, back: () -> Unit) : ViewGroup(ctx) {
    companion object { const val HEIGHT = 88 }
    private val left = EmojiButton(ctx, theme, R.drawable.ic_chevron_left, S.back, back)
    private val right = EmojiButton(ctx, theme, R.drawable.ic_close, S.clear, clear)
    private val results = Results(ctx); private val p = textPaint(dp(16f), align = Paint.Align.LEFT)
    private var query = ""; private var at = 0
    init { setWillNotDraw(false); addView(left); addView(right); addView(results); right.visibility = INVISIBLE }
    fun restyle(t: Theme) { theme = t; left.restyle(t); right.restyle(t); results.invalidate(); invalidate() }
    fun show(query: String, at: Int, rows: List<String>) {
        if (query != this.query || rows != results.rows) results.set(rows)
        this.query = query; this.at = at; right.visibility = if (query.isEmpty()) INVISIBLE else VISIBLE; invalidate()
    }
    override fun onMeasure(ws: Int, hs: Int) {
        val h = dp(HEIGHT); val side = MeasureSpec.makeMeasureSpec(dp(44), MeasureSpec.EXACTLY); setMeasuredDimension(MeasureSpec.getSize(ws), h)
        left.measure(side, side); right.measure(side, side); results.measure(ws, MeasureSpec.makeMeasureSpec(h - dp(44), MeasureSpec.EXACTLY))
    }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { val w = r - l; val a = dp(44); left.layout(0, 0, a, a); right.layout(w - a, 0, w, a); results.layout(0, a, w, b - t) }
    override fun onDraw(c: Canvas) {
        val cy = dp(22f); p.color = theme.card; c.drawRoundRect(dp(44f), dp(4f), width - dp(5f), dp(40f), dp(18f), dp(18f), p)
        val start = dp(56f); val room = width - start - dp(46f); val all = p.measureText(query); val cursor = if (at == query.length) all else p.measureText(query, 0, at)
        // Keep the cursor in view, with a little of what comes after it when editing in the middle.
        val x = start - (cursor - room * .7f).coerceIn(0f, maxOf(0f, all - room))
        c.save(); c.clipRect(start - dp(2f), 0f, start + room + dp(2f), dp(44f))
        if (query.isEmpty()) { p.color = theme.textDim; c.drawText(str(S.emoji_search), start + dp(4f), p.baseline(cy), p) }
        else { p.color = theme.text; c.drawText(query, x, p.baseline(cy), p) }
        p.color = theme.link; c.drawRect(x + cursor - dp(1f), cy - dp(10f), x + cursor + dp(1f), cy + dp(10f), p); c.restore()
    }

    /** A hold replaces the row with the variants and a close button. Keep its scroll position underneath. */
    private inner class Results(ctx: Context) : View(ctx), Ticker.Anim {
        var rows = emptyList<String>(); private set
        private var variants: List<String>? = null; private val emoji = textPaint(dp(28f)); private val hint = textPaint(dp(14f))
        private val cell = dp(48f); private var off = 0f; private val max get() = maxOf(0f, rows.size * cell - width)
        private val scroller = OverScroller(ctx); private var vt: VelocityTracker? = null
        private var x0 = 0f; private var y0 = 0f; private var off0 = 0f; private var hot = -1; private var drag = false
        fun set(items: List<String>) { reset(); rows = items }
        private fun reset() { cancel(); variants = null; off = 0f; scroller.abortAnimation(); Ticker.stop(this) }
        override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); if (!visible) reset() }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { off = minOf(off, max) }
        override fun onDraw(c: Canvas) {
            val cy = height / 2f
            if (rows.isEmpty()) { if (query.isNotEmpty()) { hint.color = theme.textDim; c.drawText(str(S.emoji_no_match), width / 2f, hint.baseline(cy), hint) }; return }
            val v = variants; val items = v ?: rows; val w = if (v == null) cell else width.toFloat() / (v.size + 1); val shift = if (v == null) off else 0f
            if (v != null) { hint.color = theme.chip; c.drawRoundRect(dp(2f), dp(2f), width - dp(2f), height - dp(2f), dp(14f), dp(14f), hint); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, width - w / 2, cy, dp(20f)) }
            emoji.color = theme.text; emoji.textSize = minOf(dp(28f), w - dp(6f)); val y = emoji.baseline(cy)
            for (i in (shift / w).toInt()..minOf(items.lastIndex, ((shift + width) / w).toInt())) {
                val s = items[i]; val tab = s.indexOf('\t'); c.drawText(s, 0, if (tab < 0) s.length else tab, (i + .5f) * w - shift, y, emoji)
            }
            if (hot >= 0) { val l = hot * w - shift; hint.color = theme.press; c.drawRoundRect(l + dp(2f), dp(2f), l + w - dp(2f), height - dp(2f), dp(10f), dp(10f), hint) }
        }
        private fun hit(e: MotionEvent): Int {
            if (e.x < 0 || e.x >= width || e.y < 0 || e.y >= height) return -1
            val v = variants; if (v != null) return (e.x / (width.toFloat() / (v.size + 1))).toInt()
            val i = ((e.x + off) / cell).toInt(); return if (i in rows.indices) i else -1
        }
        private val hold = Runnable {
            val item = rows[hot]
            // Recents store the exact shade picked, not the family. Look it up only on a hold.
            val family = if ('\t' in item) item else catalog.firstOrNull { '\t' in it && item in it && item in it.split('\t') } ?: return@Runnable
            variants = family.split('\t'); cancel(); if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        private fun unpress() { removeCallbacks(hold); hot = -1; invalidate() }
        private fun cancel() { unpress(); drag = false; vt?.recycle(); vt = null }
        private fun pick(i: Int) {
            if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val v = variants; if (v == null) insert(rows[i].substringBefore('\t')) else { variants = null; v.getOrNull(i)?.let(insert) }
        }
        override fun tick(dt: Float): Boolean { if (!scroller.computeScrollOffset()) return false; off = scroller.currX.toFloat().coerceIn(0f, max); invalidate(); return true }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drag = !scroller.isFinished; scroller.abortAnimation(); x0 = e.x; y0 = e.y; off0 = off; hot = if (drag) -1 else hit(e)
                    if (variants == null && hot >= 0 && ('\t' in rows[hot] || query.isBlank())) postDelayed(hold, 380)
                    if (variants == null && max > 0f) vt = VelocityTracker.obtain().also { it.addMovement(e) }
                    parent.requestDisallowInterceptTouchEvent(true); invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    if (!drag && vt != null && abs(e.x - x0) > dp(7f)) { drag = true; unpress() }
                    if (drag) { off = (off0 + x0 - e.x).coerceIn(0f, max); invalidate() }
                    else if (hot >= 0 && (hit(e) != hot || maxOf(abs(e.x - x0), abs(e.y - y0)) > dp(7f))) unpress()
                }
                MotionEvent.ACTION_UP -> {
                    val i = hot; val v = vt
                    if (drag && v != null) { v.addMovement(e); v.computeCurrentVelocity(1000); if (abs(v.xVelocity) > dp(60f)) { scroller.fling(off.toInt(), 0, -v.xVelocity.toInt(), 0, 0, max.toInt(), 0, 0); Ticker.start(this) } }
                    cancel(); if (i >= 0 && hit(e) == i) pick(i)
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancel()
            }
            return true
        }
    }
}
