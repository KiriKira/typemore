package dev.hayate.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RenderNode
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import dev.hayate.ime.Prefs
import dev.hayate.ime.R
import dev.hayate.ime.ime.Snap
import dev.hayate.ime.llm.Outgoing
import kotlin.math.abs

@SuppressLint("ViewConstructor")
class StripView(ctx: Context, var theme: Theme, private val host: Host) : View(ctx), Ticker.Anim {
    interface Host { fun onPick(i: Int); fun onCandHold(i: Int, text: String); fun onTool(t: Tool); fun onExpand() }
    enum class Tool(val icon: Int, val title: String) { EMOJI(R.drawable.ic_star, "表情"), CLIP(R.drawable.ic_content_paste, "剪贴板"), TRANSLATE(R.drawable.ic_translate, "翻译"), HAND(R.drawable.ic_back_hand, "单手"), MODES(R.drawable.ic_grid_view, "键盘模式"), SETTINGS(R.drawable.ic_settings, "设置"), HIDE(R.drawable.ic_keyboard_hide, "收起") }
    class Prompt(val icon: Int, val text: String, val onText: (() -> Unit)?, val actions: List<Pair<String, () -> Unit>>)

    private var snap: Snap? = null; private var prompt: Prompt? = null; private var toolsForced = false
    var expanded = false; set(v) { if (field != v) { field = v; turn.to(if (v) 1f else 0f) } }
    private val turn = Spring(600f, .85f) { invalidate() }
    private val text = textPaint(dp(20f), align = Paint.Align.LEFT); private val label = textPaint(dp(14.5f), medium); private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var xs = FloatArray(64); private var n = 0; private var scroll = 0f; private val node = RenderNode("cands"); private val scroller = OverScroller(ctx)
    private var hot = -1; private var hotA = 0f; private var down = false; private var appear = 1f
    private val tools = listOf(Tool.EMOJI, Tool.CLIP, Tool.TRANSLATE, Tool.HAND, Tool.MODES, Tool.SETTINGS)
    private val side get() = dp(44f)

    val showingCands get() = prompt == null && !toolsForced && snap.let { it != null && it.cands.isNotEmpty() }
    private val left get() = if (showingCands && snap?.composing == false) side else dp(4f)
    private val right get() = width - side

    fun show(s: Snap) {
        val was = showingCands; snap = s; if (s.composing) { toolsForced = false; prompt = null } else if (s.cands.isNotEmpty() && prompt != null) prompt = null
        scroller.abortAnimation(); scroll = 0f; lay(); if (s.hl >= 0 && s.hl < n) scroll = (xs[s.hl] - dp(40f)).coerceIn(0f, maxOf(0f, xs[n] - (right - left)))
        if (was != showingCands) { appear = .35f; Ticker.start(this) }; invalidate()
    }
    fun prompt(p: Prompt?) { prompt = p; appear = .35f; Ticker.start(this); invalidate() }
    val prompting get() = prompt != null
    fun restyle(t: Theme) { theme = t; lay(); invalidate() }

    private fun lay() {
        val s = snap ?: return; n = s.cands.size; if (xs.size < n + 1) xs = FloatArray(n * 2 + 2); text.textSize = dp(20f); var x = 0f
        for (i in 0 until n) { xs[i] = x; x += maxOf(text.measureText(s.cands[i]) + dp(25f), dp(44f)) }; xs[n] = x
        if (n == 0 || height == 0) return
        node.setPosition(0, 0, x.toInt() + 1, height); val c = node.beginRecording(x.toInt() + 1, height); try { drawCands(c, s) } finally { node.endRecording() }
    }
    private fun drawCands(c: Canvas, s: Snap) {
        val cy = height / 2f; val pick = if (s.hl >= 0) s.hl else if (s.composing && (s.lang != dev.hayate.ime.Lang.EN || s.willFix)) 0 else -1
        for (i in 0 until n) { val w = xs[i + 1] - xs[i]
            if (i == pick) { fill.color = theme.chip; c.drawRoundRect(xs[i] + dp(3f), dp(6f), xs[i] + w - dp(3f), height - dp(6f), dp(10f), dp(10f), fill) }
            else if (i > 0 && i - 1 != pick) { fill.color = theme.divider; c.drawRect(xs[i] - .5f, cy - dp(9f), xs[i] + dp(.7f), cy + dp(9f), fill) }
            text.color = theme.text; c.drawText(s.cands[i], xs[i] + (w - text.measureText(s.cands[i])) / 2, text.baseline(cy), text) }
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { lay() }

    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val p = prompt; val a = (appear * 255).toInt()
        if (p != null) {
            var x = width - side; label.textAlign = Paint.Align.CENTER; Icons.draw(c, context, R.drawable.ic_close, theme.textDim, width - side / 2, cy, dp(20f))
            for ((i, act) in p.actions.withIndex().reversed()) { val w = label.measureText(act.first) + dp(26f); fill.color = if (i == 0) theme.accent else theme.chip; c.drawRoundRect(x - w, dp(7f), x - dp(4f), height - dp(7f), dp(16f), dp(16f), fill); label.color = if (i == 0) theme.onAccent else theme.text; c.drawText(act.first, x - w / 2 - dp(2f), label.baseline(cy), label); x -= w }
            if (p.onText != null) { fill.color = theme.key; c.drawRoundRect(dp(6f), dp(6f), x - dp(4f), height - dp(6f), dp(18f), dp(18f), fill) }
            Icons.draw(c, context, p.icon, theme.accent, dp(24f), cy, dp(18f)); text.textSize = dp(15f); text.color = theme.text; c.drawText(text.ellipsize(p.text, x - dp(52f)), dp(40f), text.baseline(cy), text); text.textSize = dp(20f); return
        }
        if (showingCands) {
            val l = left; if (l > dp(10f)) Icons.draw(c, context, R.drawable.ic_grid_view, theme.textDim, l / 2, cy, dp(20f))
            c.save(); c.clipRect(l, 0f, right, height.toFloat()); c.translate(l - scroll, 0f)
            if (hot in 0 until n && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawRoundRect(xs[hot] + dp(3f), dp(6f), xs[hot + 1] - dp(3f), height - dp(6f), dp(10f), dp(10f), fill) }
            if (c.isHardwareAccelerated) { node.alpha = appear; c.drawRenderNode(node) } else snap?.let { drawCands(c, it) }
            c.restore(); c.save(); c.rotate(180f * turn.x, right + side / 2, cy); Icons.draw(c, context, R.drawable.ic_expand_more, theme.textDim, right + side / 2, cy, dp(24f)); c.restore()
        } else {
            val w = right / tools.size; for ((i, t) in tools.withIndex()) { val x = w * (i + .5f); if (hot == i && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawCircle(x, cy, dp(18f), fill) }
                if (t == Tool.EMOJI) { label.color = theme.textDim; label.textSize = dp(22f); label.alpha = a; label.textAlign = Paint.Align.CENTER; c.drawText("☺", x, label.baseline(cy), label); label.textSize = dp(14.5f) } else Icons.draw(c, context, t.icon, theme.textDim, x, cy, dp(21f)) }
            Icons.draw(c, context, R.drawable.ic_keyboard_hide, theme.textDim, right + side / 2, cy, dp(21f))
        }
    }

    override fun tick(dt: Float): Boolean {
        var run = false; if (scroller.computeScrollOffset()) { scroll = scroller.currX.toFloat(); run = true }
        if (!down && hotA > 0f) { hotA = maxOf(0f, hotA - dt * 7f); run = run || hotA > 0f }
        if (appear < 1f) { appear = minOf(1f, appear + dt * 9f); run = run || appear < 1f }
        invalidate(); return run
    }

    private var x0 = 0f; private var s0 = 0f; private var drag = false; private var held = false; private var vt: VelocityTracker? = null
    private val hold = Runnable { val s = snap; if (down && !drag && showingCands && s != null && hot in s.cands.indices) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); host.onCandHold(hot, s.cands[hot]) } }
    private fun candAt(x: Float): Int { val p = x - left + scroll; for (i in 0 until n) if (p >= xs[i] && p < xs[i + 1]) return i; return -1 }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = vt ?: VelocityTracker.obtain().also { vt = it }; v.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { drag = !scroller.isFinished; scroller.abortAnimation(); x0 = e.x; s0 = scroll; down = true; held = false; hotA = 1f
                hot = if (prompt != null) -1 else if (showingCands) (if (e.x in left..right) candAt(e.x) else -1) else (e.x / (right / tools.size)).toInt().let { if (e.x < right) it else -1 }; if (hot >= 0 && showingCands) postDelayed(hold, 420); if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }
            MotionEvent.ACTION_MOVE -> if (showingCands) { if (!drag && abs(e.x - x0) > dp(7f)) { drag = true; x0 = e.x; s0 = scroll; down = false; removeCallbacks(hold); Ticker.start(this) }; if (drag) { scroll = (s0 + x0 - e.x).coerceIn(0f, maxOf(0f, xs[n] - (right - left))); invalidate() } }
            MotionEvent.ACTION_UP -> { removeCallbacks(hold); down = false; Ticker.start(this)
                if (drag) { v.computeCurrentVelocity(1000); if (showingCands) { scroller.fling(scroll.toInt(), 0, -v.xVelocity.toInt(), 0, 0, maxOf(0f, xs[n] - (right - left)).toInt(), 0, 0); Ticker.start(this) } } else if (!held) tapped(e.x); vt?.recycle(); vt = null }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); down = false; Ticker.start(this); vt?.recycle(); vt = null }
        }
        return true
    }
    private fun tapped(x: Float) {
        val p = prompt
        if (p != null) { if (x > width - side) { prompt(null); return }; var r = width - side; for (act in p.actions.reversed()) { val w = label.measureText(act.first) + dp(26f); if (x > r - w && x <= r) { prompt = null; invalidate(); act.second(); return }; r -= w }; if (x < r) p.onText?.let { prompt = null; invalidate(); it() }; return }
        if (showingCands) { if (x > right) host.onExpand() else if (x < left && left > dp(10f)) { toolsForced = true; appear = .35f; Ticker.start(this) } else if (hot >= 0) host.onPick(hot) }
        else if (x > right) host.onTool(Tool.HIDE) else if (hot in tools.indices) host.onTool(tools[hot])
    }
}

/** Shows what is being typed while the app receives the translation. */
@SuppressLint("ViewConstructor")
class TranslateBar(ctx: Context, var theme: Theme, private val onTarget: () -> Unit, private val onClose: () -> Unit, private val onRetry: () -> Unit) : View(ctx), Ticker.Anim {
    private var text = ""; private var st = Outgoing.State.IDLE; private var msg = ""; private var spin = 0f
    private val p = textPaint(dp(16f), align = Paint.Align.LEFT); private val b = textPaint(dp(14f), medium); private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.2f); strokeCap = Paint.Cap.ROUND }
    fun set(t: String, s: Outgoing.State, m: String) { text = t; st = s; msg = m; if (s == Outgoing.State.BUSY) Ticker.start(this); invalidate() }
    override fun tick(dt: Float): Boolean { spin = (spin + dt * 420f) % 360f; invalidate(); return st == Outgoing.State.BUSY && isShown }
    private val chipW get() = b.measureText(Prefs.trTarget) + dp(28f)
    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val close = width - dp(22f); val chipR = width - dp(42f); val chipL = chipR - chipW
        fill.color = theme.key; c.drawRoundRect(dp(6f), dp(4f), chipL - dp(6f), height - dp(4f), dp(12f), dp(12f), fill)
        if (st == Outgoing.State.BUSY) { ring.color = theme.accent; c.drawArc(dp(15f), cy - dp(8f), dp(31f), cy + dp(8f), spin, 250f, false, ring) } else Icons.draw(c, context, if (st == Outgoing.State.ERROR) R.drawable.ic_info else R.drawable.ic_translate, if (st == Outgoing.State.ERROR) theme.danger else theme.accent, dp(23f), cy, dp(18f))
        val x = dp(40f); val max = chipL - dp(16f) - x; val err = st == Outgoing.State.ERROR
        if (err) { p.textSize = dp(13f); p.color = theme.danger; c.drawText(p.ellipsize("$msg（点此重试）", max), x, p.baseline(cy), p); p.textSize = dp(16f) }
        else if (text.isEmpty()) { p.color = theme.textDim; c.drawText(p.ellipsize("输入要翻译的内容", max), x, p.baseline(cy), p) }
        else { val line = text.replace('\n', ' '); val w = p.measureText(line); p.color = theme.text; c.save(); c.clipRect(x, 0f, x + max, height.toFloat()); val dx = minOf(0f, max - w - dp(2f)); c.drawText(line, x + dx, p.baseline(cy), p); fill.color = theme.accent; c.drawRect(x + dx + w + dp(1f), cy - dp(10f), x + dx + w + dp(2.8f), cy + dp(10f), fill); c.restore() }
        fill.color = theme.chip; c.drawRoundRect(chipL, dp(7f), chipR, height - dp(7f), dp(16f), dp(16f), fill); b.color = theme.text; c.drawText(Prefs.trTarget, (chipL + chipR) / 2, b.baseline(cy), b); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, close, cy, dp(20f))
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) { val r = width - dp(42f); performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); if (e.x > r) onClose() else if (e.x > r - chipW) onTarget() else if (st == Outgoing.State.ERROR) onRetry() }; return true }
}
