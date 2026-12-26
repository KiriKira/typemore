package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.ime.Snap
import dev.typemore.ime.llm.Into
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Outgoing
import dev.typemore.ime.str
import kotlin.math.abs

@SuppressLint("ViewConstructor")
class StripView(ctx: Context, var theme: Theme, private val host: Host) : View(ctx), Ticker.Anim {
    interface Host { fun onPick(i: Int); fun onCandHold(i: Int, text: String); /** The first [n] pieces of candidate [i] stay. */ fun onKeep(i: Int, n: Int); fun onForget(i: Int, text: String); fun onTool(t: Tool); fun onExpand(); fun onFillsClosed() }
    enum class Tool(val icon: Int) { EMOJI(R.drawable.ic_emoji), CLIP(R.drawable.ic_content_paste), TRANSLATE(R.drawable.ic_translate), HAND(R.drawable.ic_back_hand), MODES(R.drawable.ic_grid_view), SETTINGS(R.drawable.ic_settings), HIDE(R.drawable.ic_keyboard_hide) }
    /** One with [onClose] is a question that stays until it is answered; others give way to candidates. */
    open class Prompt(val icon: Int, val text: String, val onText: (() -> Unit)?, val actions: List<Pair<String, () -> Unit>>, val onClose: (() -> Unit)? = null)
    /** Something to paste, in the middle, or above the left half of a split keyboard, or above both. Stays until something is typed. */
    class Offer(icon: Int, text: String, onText: () -> Unit, val more: Pair<Int, () -> Unit>?, val onGone: () -> Unit) : Prompt(icon, text, onText, emptyList()) { var thumb: Bitmap? = null }

    private var snap: Snap? = null; private var prompt: Prompt? = null; private var toolsForced = false
    var expanded = false; set(v) { if (field != v) { field = v; turn.to(if (v) 1f else 0f) } }
    private val turn = Spring(600f, .85f) { invalidate() }
    private val text = textPaint(dp(20f), align = Paint.Align.LEFT); private val label = textPaint(dp(14.5f), medium); private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var xs = FloatArray(64); private var ws = FloatArray(64); private var part = IntArray(64); private var n = 0; private var scroll = 0f; private val nodes = arrayOf(RenderNode("cands"), RenderNode("cands right")); private val scroller = OverScroller(ctx)
    private var hot = -1; private var hotA = 0f; private var down = false; private var appear = 1f
    private val tools = listOf(Tool.EMOJI, Tool.CLIP, Tool.TRANSLATE, Tool.HAND, Tool.MODES, Tool.SETTINGS)
    private val side get() = dp(44f)

    /** There are entries of a password manager for this field. They come before predictions, but give way to what is being typed. */
    var filled = false; set(v) { if (field == v) return; field = v; if (v) toolsForced = false; appear = .35f; Ticker.start(this); invalidate(); changed() }
    /** [FillBar] has the room between the buttons to itself. */
    val filling get() = filled && prompt == null && !toolsForced && snap?.composing != true
    var onChanged: (() -> Unit)? = null
    private fun changed() { onChanged?.invoke() }
    /** Everything is above the halves right now, and nothing between them. */
    val hollow get() = apart && (prompt == null || prompt is Offer)
    /** That room: its two ends, and between them the two sides of the gap in a split keyboard. */
    fun room() = floatArrayOf(head + side, right, if (apart) to(0) else 0f, if (apart) from(1) else 0f)

    val showingCands get() = prompt == null && !toolsForced && !filling && snap.let { it != null && it.cands.isNotEmpty() }
    /** The buttons at both ends may use some of the empty margin of a split keyboard, but never touch the edge of the screen. */
    private val head get() = maxOf(margin - dp(34f), minOf(margin, dp(8f))); private val tail get() = width - maxOf(margin - dp(18f), minOf(margin, dp(8f)))
    private val idle get() = showingCands && snap?.composing == false
    private val left get() = if (idle) maxOf(margin, head + side) else margin
    private val right get() = tail - side

    // Split keyboard: everything stays above the two halves. Candidates fill the left one, then the right one, and
    // a swipe turns both to the next page; nothing ever stops in the middle, where neither thumb reaches.
    private var margin = 0f; private var hole = 0f; private var pages = 1
    private val split get() = hole > 0f
    /** Whether everything else stays above the halves too, or takes the whole width. */
    private val apart get() = split && Prefs.splitBar
    fun bounds(m: Float, gap: Float) { if (m == margin && gap == hole) return; margin = m; hole = gap; scroller.abortAnimation(); scroll = 0f; lay(); invalidate() }
    private fun from(p: Int) = if (p == 0) left else (width + hole) / 2
    private fun to(p: Int) = if (split && p == 0) (width - hole) / 2 else right
    private fun span(p: Int) = to(p) - from(p)
    private val parts get() = if (split) 2 else 1
    private val max get() = if (split) (pages - 1) * span(0) else maxOf(0f, xs[n] - (right - left))
    /** How far the candidates of one half have moved. The halves may differ in width but turn together. */
    private fun moved(p: Int) = if (split) scroll / span(0) * span(p) else scroll
    /** Where things other than candidates go: one stretch, or one above each half. */
    private val areas get() = if (apart) listOf(from(0) to to(0), from(1) to to(1)) else listOf(left to right)
    private fun toolX(i: Int): Float { val r = areas; val per = tools.size / r.size; val (a, b) = r[i / per]; return a + (b - a) / per * (i % per + .5f) }
    private fun toolAt(x: Float): Int { val r = areas; val per = tools.size / r.size; for ((p, q) in r.withIndex()) { val (a, b) = q; if (x >= a && x < b) return p * per + ((x - a) / ((b - a) / per)).toInt().coerceAtMost(per - 1) }; return -1 }

    /** One candidate taken apart, in place of all of them: a tap on the last piece that is right keeps everything up to there. */
    private class Parts(val i: Int, val text: String, val back: Snap?)
    private var cut: Parts? = null; private val hint = textPaint(dp(10f))
    fun divide(i: Int, text: String, v: List<String>) {
        val s = snap ?: return; cut = Parts(i, text, cut?.back ?: s); snap = Snap(s.lang, false, false, "", v.size, v.toTypedArray(), s.side, -1)
        prompt = null; hot = -1; hotA = 0f; scroller.abortAnimation(); scroll = 0f; lay(); appear = .35f; Ticker.start(this); invalidate(); changed()
    }
    val dividing get() = cut != null
    private fun whole() { cut?.back?.let { show(it) } }

    fun show(s: Snap) {
        val was = showingCands; cut = null; snap = s; if (s.composing) toolsForced = false; if (prompt?.onClose == null && (s.composing || s.cands.isNotEmpty() && prompt !is Offer)) prompt = null
        scroller.abortAnimation(); scroll = 0f; lay(); if (s.hl >= 0 && s.hl < n) scroll = if (split) (xs[s.hl] / span(part[s.hl])).toInt() * span(0) else (xs[s.hl] - dp(40f)).coerceIn(0f, max)
        if (was != showingCands) { appear = .35f; Ticker.start(this) }; invalidate(); changed()
    }
    fun prompt(p: Prompt?) { if (p != null) whole(); prompt = p; appear = .35f; Ticker.start(this); invalidate(); changed() }
    val prompting get() = prompt != null; val offering get() = prompt is Offer; val asking get() = prompt?.onClose != null
    /** Where the parts of an offer are: the pill, and the round button next to it. */
    private class Pill(val l: Float, val r: Float, val text: String)
    private fun pills(o: Offer) = (if (Prefs.twin) areas else areas.take(1)).map { (from, b) ->
        val a = maxOf(from, margin, head + side); val extra = if (o.more != null) dp(44f) else 0f; val pad = dp(54f); text.textSize = dp(15.5f)
        val t = text.ellipsize(o.text, minOf(b - a - extra - pad, dp(300f))); val w = text.measureText(t) + pad; val l = a + (b - a - extra - w) / 2; text.textSize = dp(20f); Pill(l, l + w, t) }
    private val round = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private fun draw(c: Canvas, o: Offer) {
        val cy = height / 2f; val r = dp(17f); Icons.draw(c, context, R.drawable.ic_grid_view, theme.textDim, head + side / 2, cy, dp(20f)); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, tail - side / 2, cy, dp(20f))
        for (p in pills(o)) { fill.color = theme.chip; fill.alpha = (fill.alpha * appear).toInt(); c.drawRoundRect(p.l, cy - r, p.r, cy + r, r, r, fill); val t = o.thumb; val x = p.l + r
        if (t == null) Icons.draw(c, context, o.icon, theme.link, x + dp(2f), cy, dp(19f)) else { val q = dp(14f); val s = 2 * q / minOf(t.width, t.height); round.shader = BitmapShader(t, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(x - t.width * s / 2, cy - t.height * s / 2) }) }; c.drawCircle(x, cy, q, round) }
        text.textSize = dp(15.5f); text.color = theme.text; c.drawText(p.text, p.l + dp(38f), text.baseline(cy), text); text.textSize = dp(20f)
        if (o.more != null) { fill.color = theme.chip; fill.alpha = (fill.alpha * appear).toInt(); c.drawCircle(p.r + dp(27f), cy, r, fill); Icons.draw(c, context, o.more.first, theme.text, p.r + dp(27f), cy, dp(18f)) } }
    }
    private fun tapped(o: Offer, x: Float) {
        if (x > right) { prompt(null); o.onGone() } else if (x < head + side) { prompt = null; toolsForced = true; appear = .35f; Ticker.start(this) }
        else for (p in pills(o)) if (x in p.l - dp(6f)..p.r + dp(4f)) { prompt(null); o.onText!!(); return } else if (o.more != null && x > p.r && x < p.r + dp(50f)) { prompt(null); o.more.second(); return }
    }
    fun restyle(t: Theme) { theme = t; lay(); invalidate() }

    private fun lay() {
        val s = snap ?: return; n = s.cands.size; if (xs.size < n + 1) { xs = FloatArray(n * 2 + 2); ws = FloatArray(n * 2 + 2); part = IntArray(n * 2 + 2) }; text.textSize = dp(20f)
        if (n == 0 || height == 0) { nodes.forEach { it.discardDisplayList() }; return }
        if (split) { var g = 0; var x = 0f; var first = 0
            fun close(end: Int, fill: Boolean) { val p = g % 2; val more = if (fill) (span(p) - x) / (end - first) else 0f; var at = g / 2 * span(p); for (i in first until end) { xs[i] = at; ws[i] += more; part[i] = p; at += ws[i] } }
            for (i in 0 until n) { val w = maxOf(text.measureText(s.cands[i]) + dp(34f), dp(54f)); val m = span(g % 2); if (x > 0f && x + w > m) { close(i, true); g++; first = i; x = 0f }; ws[i] = minOf(w, span(g % 2)); x += ws[i] }
            close(n, false); pages = g / 2 + 1
        } else { var x = 0f; for (i in 0 until n) { xs[i] = x; ws[i] = maxOf(text.measureText(s.cands[i]) + dp(25f), dp(44f)); part[i] = 0; x += ws[i] }; xs[n] = x; pages = 1 }
        record(s)
    }
    private val hinting get() = cut != null && !Prefs.divideKnown
    private fun record(s: Snap) { for (p in 0 until parts) { val w = (if (split) pages * span(p) else xs[n]).toInt() + 1; val k = nodes[p]; k.setPosition(0, 0, w, height); val c = k.beginRecording(w, height); try { drawCands(c, s, p) } finally { k.endRecording() } } }
    private fun drawCands(c: Canvas, s: Snap, p: Int) {
        val cy = height / 2f; val pick = if (s.hl >= 0) s.hl else if (s.composing && (s.lang != dev.typemore.ime.Lang.EN || s.willFix)) 0 else -1
        for (i in 0 until n) { if (part[i] != p) continue; val x = xs[i]; val w = ws[i]
            if (i == pick) { fill.color = theme.chip; c.drawRoundRect(x + dp(3f), dp(6f), x + w - dp(3f), height - dp(6f), dp(10f), dp(10f), fill) }
            else if (i > 0 && i - 1 != pick && part[i - 1] == p) { fill.color = theme.divider; c.drawRect(x - .5f, cy - dp(9f), x + dp(.7f), cy + dp(9f), fill) }
            text.color = theme.text; val t = if (split) text.ellipsize(s.cands[i], w - dp(12f)) else s.cands[i]; c.drawText(t, x + (w - text.measureText(t)) / 2, text.baseline(if (hinting) cy - dp(6f) else cy), text) }
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { lay() }

    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val p = prompt
        if (p is Offer) { draw(c, p); return }
        if (p != null) {
            var x = right; label.textAlign = Paint.Align.CENTER; Icons.draw(c, context, R.drawable.ic_close, theme.textDim, tail - side / 2, cy, dp(20f)); val o = head
            for ((i, act) in p.actions.withIndex().reversed()) { val w = label.measureText(act.first) + dp(26f); fill.color = if (i == 0) theme.accent else theme.chip; c.drawRoundRect(x - w, dp(7f), x - dp(4f), height - dp(7f), dp(16f), dp(16f), fill); label.color = if (i == 0) theme.onAccent else theme.text; c.drawText(act.first, x - w / 2 - dp(2f), label.baseline(cy), label); x -= w }
            if (p.onText != null) { fill.color = theme.card; c.drawRoundRect(o, dp(6f), x - dp(4f), height - dp(6f), dp(18f), dp(18f), fill) }
            Icons.draw(c, context, p.icon, theme.link, o + dp(18f), cy, dp(18f)); text.textSize = dp(15f); text.color = theme.text; c.drawText(text.fit(p.text, x - o - dp(46f)), o + dp(34f), text.baseline(cy), text); text.textSize = dp(20f); return
        }
        if (filling) { Icons.draw(c, context, R.drawable.ic_grid_view, theme.textDim, head + side / 2, cy, dp(20f)); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, tail - side / 2, cy, dp(20f)); return }
        if (showingCands) {
            if (snap?.composing == false) Icons.draw(c, context, if (cut != null) R.drawable.ic_delete else R.drawable.ic_grid_view, theme.textDim, head + side / 2, cy, dp(20f))
            if (c.isHardwareAccelerated && !nodes[parts - 1].hasDisplayList()) snap?.let { record(it) }
            for (p in 0 until parts) { c.save(); c.clipRect(from(p), 0f, to(p), height.toFloat()); c.translate(from(p) - moved(p), 0f)
                // Everything that would stay lights up, not just the piece under the finger.
                if (cut != null && hot in 0 until n && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); for (k in 0..hot) if (part[k] == p) c.drawRect(xs[k], dp(6f), xs[k] + ws[k], height - dp(6f), fill) }
                else if (hot in 0 until n && part[hot] == p && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawRoundRect(xs[hot] + dp(3f), dp(6f), xs[hot] + ws[hot] - dp(3f), height - dp(6f), dp(10f), dp(10f), fill) }
                if (c.isHardwareAccelerated) { nodes[p].alpha = appear; c.drawRenderNode(nodes[p]) } else snap?.let { drawCands(c, it, p) }; c.restore() }
            // Half a word at the edge would read as another word.
            if (!split) { if (scroll < max - 1f) fade(c, right, 1f); if (scroll > 1f) fade(c, left, -1f) }
            if (hinting) { hint.color = theme.textDim; val a = maxOf(areas[0].first, left); val b = areas[0].second; val t = str(S.divide_hint); hint.textSize = dp(10f); hint.textSize *= minOf(1f, (b - a) / hint.measureText(t)); c.drawText(t, (a + b) / 2, height - dp(5f), hint) }
            val x = tail - side / 2; if (cut != null) { Icons.draw(c, context, R.drawable.ic_close, theme.textDim, x, cy, dp(20f)); return }
            c.save(); c.rotate(180f * turn.x, x, cy); Icons.draw(c, context, R.drawable.ic_expand_more, theme.textDim, x, cy, dp(24f)); c.restore()
        } else {
            for ((i, t) in tools.withIndex()) { val x = toolX(i); if (hot == i && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawCircle(x, cy, dp(18f), fill) }
                Icons.draw(c, context, t.icon, theme.textDim, x, cy, dp(21f)) }
            Icons.draw(c, context, R.drawable.ic_keyboard_hide, theme.textDim, tail - side / 2, cy, dp(21f))
        }
    }

    private val fader = Paint(); private var faderBg = 0
    /** Candidates disappear softly at [x]; [dir] is the way out. */
    private fun fade(c: Canvas, x: Float, dir: Float) { val w = dp(26f); val bg = theme.bg; if (faderBg != bg || fader.shader == null) { faderBg = bg; fader.shader = LinearGradient(0f, 0f, w, 0f, bg and 0xffffff, bg or (255 shl 24), Shader.TileMode.CLAMP) }
        c.save(); c.translate(x - w * dir, 0f); c.scale(dir, 1f); c.drawRect(0f, 0f, w, height.toFloat(), fader); c.restore() }

    override fun tick(dt: Float): Boolean {
        var run = false; if (scroller.computeScrollOffset()) { scroll = scroller.currX.toFloat(); run = true }
        if (!down && hotA > 0f) { hotA = maxOf(0f, hotA - dt * 7f); run = run || hotA > 0f }
        if (appear < 1f) { appear = minOf(1f, appear + dt * 9f); run = run || appear < 1f }
        invalidate(); return run
    }

    private var x0 = 0f; private var s0 = 0f; private var drag = false; private var held = false; private var vt: VelocityTracker? = null
    private val hold = Runnable { val s = snap; if (cut == null && down && !drag && showingCands && s != null && hot in s.cands.indices) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); host.onCandHold(hot, s.cands[hot]) } }
    private fun candAt(x: Float): Int { for (p in 0 until parts) if (x >= from(p) && x < to(p)) { val q = x - from(p) + moved(p); for (i in 0 until n) if (part[i] == p && q >= xs[i] && q < xs[i] + ws[i]) return i }; return -1 }
    /** Comes to rest on a whole page. */
    private fun turnPage(v: Float) { val w = span(0); val at = scroll / w; val to = (if (abs(v) < dp(200f)) (at + .5f).toInt() else if (v > 0) at.toInt() + 1 else kotlin.math.ceil(at).toInt() - 1).coerceIn(0, pages - 1); scroller.startScroll(scroll.toInt(), 0, (to * w).toInt() - scroll.toInt(), 0, 220); Ticker.start(this) }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = vt ?: VelocityTracker.obtain().also { vt = it }; v.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { drag = !scroller.isFinished; scroller.abortAnimation(); x0 = e.x; s0 = scroll; down = true; held = false; hotA = 1f
                hot = if (prompt != null || filling) -1 else if (showingCands) candAt(e.x) else toolAt(e.x); if (hot >= 0 && showingCands) postDelayed(hold, 420); if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }
            MotionEvent.ACTION_MOVE -> if (showingCands) { if (!drag && abs(e.x - x0) > dp(7f)) { drag = true; x0 = e.x; s0 = scroll; down = false; removeCallbacks(hold); Ticker.start(this) }; if (drag) { scroll = (s0 + x0 - e.x).coerceIn(0f, max); invalidate() } }
            MotionEvent.ACTION_UP -> { removeCallbacks(hold); down = false; Ticker.start(this)
                if (drag) { v.computeCurrentVelocity(1000); if (showingCands && split) turnPage(-v.xVelocity) else if (showingCands) { scroller.fling(scroll.toInt(), 0, -v.xVelocity.toInt(), 0, 0, max.toInt(), 0, 0); Ticker.start(this) } } else if (!held) { tapped(e.x); changed() }; vt?.recycle(); vt = null }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); down = false; if (drag && split && showingCands) turnPage(0f); Ticker.start(this); vt?.recycle(); vt = null }
        }
        return true
    }
    private fun tapped(x: Float) {
        val p = prompt; if (p is Offer) { tapped(p, x); return }
        if (p != null) { if (x > right) { prompt(null); p.onClose?.invoke(); return }; var r = right; for (act in p.actions.reversed()) { val w = label.measureText(act.first) + dp(26f); if (x > r - w && x <= r) { prompt = null; invalidate(); act.second(); return }; r -= w }; if (x < r) p.onText?.let { prompt = null; invalidate(); it() }; return }
        if (filling) { if (x > right) host.onFillsClosed() else if (x < head + side) { toolsForced = true; appear = .35f; Ticker.start(this) }; return }
        val d = cut; if (d != null) { if (x > right) whole() else if (x < head + side) { whole(); host.onForget(d.i, d.text) } else if (hot in 0 until n) { val k = hot; val all = k == n - 1; if (!all) Prefs.divideKnown = true; whole(); if (all) host.onPick(d.i) else host.onKeep(d.i, k + 1) }; return }
        if (showingCands) { if (x > right) host.onExpand() else if (idle && x < head + side) { toolsForced = true; appear = .35f; Ticker.start(this) } else if (hot >= 0) host.onPick(hot) }
        else if (x > right) host.onTool(Tool.HIDE) else if (hot in tools.indices) host.onTool(tools[hot])
    }
}

/** Shows what is being typed while the app receives the translation. */
@SuppressLint("ViewConstructor")
class TranslateBar(ctx: Context, var theme: Theme, private val onTarget: () -> Unit, private val onClose: () -> Unit, private val onRetry: () -> Unit) : View(ctx), Ticker.Anim {
    private var text = ""; private var st = Outgoing.State.IDLE; private var msg = ""; private var spin = 0f
    /** What is being typed in, which decides what it is translated into. */
    var from = Langs.typed(Prefs.lang); private set
    private val p = textPaint(dp(16f), align = Paint.Align.LEFT); private val b = textPaint(dp(14f), medium); private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.2f); strokeCap = Paint.Cap.ROUND }
    fun set(t: String, s: Outgoing.State, m: String, f: String) { from = f; text = t; st = s; msg = m; if (s == Outgoing.State.BUSY) Ticker.start(this); invalidate() }
    override fun tick(dt: Float): Boolean { spin = (spin + dt * 420f) % 360f; invalidate(); return st == Outgoing.State.BUSY && isShown }
    private val chipW get() = b.measureText(Into.of(from)) + dp(28f)
    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val close = width - dp(22f); val chipR = width - dp(42f); val chipL = chipR - chipW
        fill.color = theme.card; c.drawRoundRect(dp(6f), dp(4f), chipL - dp(6f), height - dp(4f), dp(12f), dp(12f), fill)
        if (st == Outgoing.State.BUSY) { ring.color = theme.accent; c.drawArc(dp(15f), cy - dp(8f), dp(31f), cy + dp(8f), spin, 250f, false, ring) } else Icons.draw(c, context, if (st == Outgoing.State.ERROR) R.drawable.ic_info else R.drawable.ic_translate, if (st == Outgoing.State.ERROR) theme.danger else theme.link, dp(23f), cy, dp(18f))
        val x = dp(40f); val max = chipL - dp(16f) - x; val err = st == Outgoing.State.ERROR
        if (err) { p.textSize = dp(13f); p.color = theme.danger; c.drawText(p.ellipsize(str(S.strip_retry, msg), max), x, p.baseline(cy), p); p.textSize = dp(16f) }
        else if (text.isEmpty()) { p.color = theme.textDim; c.drawText(p.ellipsize(str(S.strip_translate), max), x, p.baseline(cy), p) }
        else { val line = text.replace('\n', ' '); val w = p.measureText(line); p.color = theme.text; c.save(); c.clipRect(x, 0f, x + max, height.toFloat()); val dx = minOf(0f, max - w - dp(2f)); c.drawText(line, x + dx, p.baseline(cy), p); fill.color = theme.accent; c.drawRect(x + dx + w + dp(1f), cy - dp(10f), x + dx + w + dp(2.8f), cy + dp(10f), fill); c.restore() }
        fill.color = theme.chip; c.drawRoundRect(chipL, dp(7f), chipR, height - dp(7f), dp(16f), dp(16f), fill); b.color = theme.text; c.drawText(Into.of(from), (chipL + chipR) / 2, b.baseline(cy), b); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, close, cy, dp(20f))
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) { val r = width - dp(42f); performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); if (e.x > r) onClose() else if (e.x > r - chipW) onTarget() else if (st == Outgoing.State.ERROR) onRetry() }; return true }
}
