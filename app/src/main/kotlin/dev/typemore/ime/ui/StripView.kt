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
    interface Host { fun onPick(i: Int); /** Keys are to go to this syllable of what is being typed, or behind them all. */ fun onPoint(i: Int) {}; fun onCandHold(i: Int, text: String); /** The first [n] pieces of candidate [i] stay. */ fun onKeep(i: Int, n: Int); fun onForget(i: Int, text: String); fun onTool(t: Tool); fun onExpand(); fun onFillsClosed(); /** A tool was held: the user wants other ones. */ fun onTools() {}; fun onTakeBack() {} }
    /** Names are stored in the settings. One without an icon is drawn as characters. */
    enum class Tool(val icon: Int, val label: Int) { EMOJI(R.drawable.ic_emoji, S.key_emoji), CLIP(R.drawable.ic_content_paste, S.tool_clip), TRANSLATE(R.drawable.ic_translate, S.key_translate), HAND(R.drawable.ic_back_hand, S.tool_hand), MODES(R.drawable.ic_grid_view, S.tool_modes), SETTINGS(R.drawable.ic_settings, S.key_settings), HIDE(R.drawable.ic_keyboard_hide, S.key_hide),
        HANT(0, S.tool_hant), UNDO(R.drawable.ic_undo, S.key_undo), REDO(R.drawable.ic_redo, S.key_redo), ALL(R.drawable.ic_select_all, S.key_all), COPY(R.drawable.ic_content_copy, S.key_copy), CUT(R.drawable.ic_content_cut, S.key_cut), PASTE(R.drawable.ic_paste_in, S.key_paste);
        companion object { const val MOST = 8; val DEFAULT = listOf(EMOJI, CLIP, TRANSLATE, HAND, MODES, SETTINGS)
            /** Those chosen. [HIDE] is always there, at the end, and so is [MODES], which is the way to choose others. */
            var chosen: List<Tool> get() { val l = Prefs.tools.split(' ').mapNotNull { n -> entries.firstOrNull { it.name == n && it != HIDE } }.distinct().take(MOST); return if (l.isEmpty()) DEFAULT else if (MODES in l) l else l.take(MOST - 1) + MODES }
                set(v) { Prefs.tools = if (v == DEFAULT) "" else v.joinToString(" ") { it.name } } } }
    /** Something to do with the text that is selected. Held, it opens a [menu] of texts to slide to, or does [onHold]. */
    class Pick(val icon: Int, val text: String, val busy: Boolean = false, val menu: List<String> = emptyList(), val onMenu: (String) -> Unit = {}, val onHold: (() -> Unit)? = null, val run: () -> Unit)
    /** One with [onClose] is a question that stays until it is answered; others give way to candidates. */
    open class Prompt(val icon: Int, val text: String, val onText: (() -> Unit)?, val actions: List<Pair<String, () -> Unit>>, val onClose: (() -> Unit)? = null)
    /** With [shy] there is somebody beside it who does not look, see [Shy]. */ private var shyAt = 0L
    /** Something to paste, in the middle, or above the left half of a split keyboard, or above both. Stays until something is typed. */
    class Offer(icon: Int, text: String, onText: () -> Unit, val more: Pair<Int, () -> Unit>?, val onGone: () -> Unit) : Prompt(icon, text, onText, emptyList()) { var thumb: Bitmap? = null; var shy = false }

    private var snap: Snap? = null; private var prompt: Prompt? = null
    /** What the user asked for in place of what would be shown: 0 nothing, 1 the buttons, 2 [KeyBar], 3 anything but that. */ private var front = 0; private var toolsForced get() = front == 1; set(v) { front = if (v) 1 else 0 }
    /** All candidates are open below, in [CandFlow]. Here only the first [above] stay and nothing scrolls; the others go on there, so that none is on show twice. */
    var expanded = false; set(v) { if (field != v) { field = v; turn.to(if (v) 1f else 0f); scroller.abortAnimation(); home(); invalidate() } }
    /** How many candidates fit here whole before anything scrolls, and at least one. */
    var above = 0; private set(v) { if (field != v) { field = v; onAbove?.invoke(v) } }
    var onAbove: ((Int) -> Unit)? = null
    private val locked get() = expanded && cut == null
    private val shown get() = if (locked) minOf(above, n) else n
    private val turn = Spring(600f, .85f) { invalidate() }
    private val text = textPaint(dp(20f), align = Paint.Align.LEFT); private val label = textPaint(dp(14.5f), medium); private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var xs = FloatArray(64); private var ws = FloatArray(64); private var part = IntArray(64); private var n = 0; private var scroll = 0f; private val nodes = arrayOf(RenderNode("cands"), RenderNode("cands right")); private val scroller = OverScroller(ctx)
    private var hot = -1; private var hotA = 0f; private var down = false; private var appear = 1f
    /** Set by [Stage]: menus open there. */ var overlay: Overlay? = null
    private var calm = Tool.DEFAULT
    /** The app's editing shortcuts, selection and autofill do not belong to the search field. */
    internal var searching = false; set(v) { calm = tools.filter { it < Tool.UNDO }; field = v; front = 0; lay(); invalidate(); changed() }
    var tools = Tool.chosen
        get() = if (searching) calm else field
        set(v) { if (field != v) { field = v; invalidate(); changed() } }
    /** The buttons are elsewhere, see [Rail]. */
    var railed = false; set(v) { if (field != v) { field = v; toolsForced = false; lay(); invalidate() } }
    /** There is a [KeyBar] for this app that belongs here: while there are neither candidates nor predictions, and for selected text. */
    var keyed = false; set(v) { if (field != v) { field = v; front = 0; lay(); invalidate(); changed() } }
    val keying get() = keyed && cut == null && prompt == null && snap?.composing != true && (front == 2 || front == 0 && !filled && (picks.isNotEmpty() || snap?.cands.isNullOrEmpty()))
    /** Whether something is left of it that leads on to the others: from the keys to what is done with selected text, to the buttons and back. */ private val gate get() = if (keying) !railed || picks.isNotEmpty() else keyed || !railed
    /** The buttons are on show, with a way back to the keys before them. */ private val tooled get() = keyed && !railed && toolsForced && prompt == null && snap?.composing != true
    /** The two ends of the room for them, and between these the gap of a split keyboard. */ fun keyRoom() = floatArrayOf(if (lefty && undoable) back + side else if (gate) head + side else margin, right, if (apart) to(0) else 0f, if (apart) from(1) else 0f)
    /** For the selected text. They come before predictions and the entries of a password manager. */
    var picks: List<Pick> = emptyList(); set(v) { val was = field.isEmpty(); field = v; if (was != v.isEmpty()) { toolsForced = false; appear = .35f; Ticker.start(this) } else if (v.any { it.busy }) Ticker.start(this); invalidate(); changed() }
    /** Beside the last button there is one that takes back what just happened to the text. */
    var undoable = false; set(v) { if (field == v) return; kept = !v && lefty && showingCands; field = v; lay(); scroll = scroll.coerceIn(0f, max); invalidate(); changed() }
    /** The keyboard is at the left for one hand, so that button is at the left end, where the thumb is. */
    var lefty = false; set(v) { if (field != v) { field = v; kept = false; lay(); invalidate(); changed() } }
    /** The button at the left is gone, but the candidates stay where they are until there are others. */ private var kept = false
    private val side get() = dp(44f)

    /** There are entries of a password manager for this field. They come before predictions, but give way to what is being typed. */
    var filled = false; set(v) { if (field == v) return; field = v; if (v) toolsForced = false; appear = .35f; Ticker.start(this); invalidate(); changed() }
    /** [FillBar] has the room between the buttons to itself. */
    val filling get() = !searching && filled && cut == null && !keying && !choosing && prompt == null && !toolsForced && snap?.composing != true
    private val choosing get() = !searching && picks.isNotEmpty() && cut == null && !keying && prompt == null && !toolsForced && snap?.composing != true
    var onChanged: (() -> Unit)? = null
    private fun changed() { onChanged?.invoke() }
    /** Everything is above the halves right now, and nothing between them. */
    val hollow get() = apart && (prompt == null || prompt is Offer)
    /** That room: its two ends, and between them the two sides of the gap in a split keyboard. */
    fun room() = floatArrayOf(if (lefty && undoable) back + side else head + side, right, if (apart) to(0) else 0f, if (apart) from(1) else 0f)

    val showingCands get() = prompt == null && !keying && !toolsForced && !filling && !choosing && snap.let { it != null && it.cands.isNotEmpty() }
    /** The buttons at both ends may use some of the empty margin of a split keyboard, but never touch the edge of the screen. */
    private val head get() = maxOf(margin - dp(34f), minOf(margin, dp(8f))); private val tail get() = width - maxOf(margin - dp(18f), minOf(margin, dp(8f)))
    private val idle get() = showingCands && snap?.composing == false && (gate || cut != null)
    private val menued get() = gate && !(railed && (filling || prompt != null))
    /** The button that brings back the others. */ private fun drawMenu(c: Canvas) { if (menued) Icons.draw(c, context, if (tooled || keyed && (showingCands || railed && choosing)) R.drawable.ic_keyboard else R.drawable.ic_grid_view, theme.textDim, head + side / 2, height / 2f, dp(20f)) }
    private fun toTools() { if (!gate) return; val to = if (keying) (if (picks.isNotEmpty()) 3 else 1) else if (tooled || keyed && (showingCands || railed && choosing)) 2 else 1; if (to == 1 && railed) return; front = to; changed(); lay(); invalidate(); appear = .35f; Ticker.start(this) }
    private val left get() = if (lefty && (undoable || kept && showingCands)) maxOf(margin, back + side) else if (idle || tooled) maxOf(margin, head + side) else margin
    /** Where the button that takes something back begins: before the last one, or for the left hand first of all or behind [drawMenu]. */
    private val back get() = if (!lefty) right else if (idle || tooled || (keying || filling || choosing) && menued) head + side else head
    /** Where the last button begins, and what is before it ends. */
    private val edge get() = tail - side; private val right get() = edge - if (undoable && !lefty) side else 0f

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
    private val max get() = if (split) (if (locked) 0f else (pages - 1) * span(0)) else maxOf(0f, xs[shown] - (right - left))
    /** How far the candidates of one half have moved. The halves may differ in width but turn together. */
    private fun moved(p: Int) = if (split) scroll / span(0) * span(p) else scroll
    /** Where things other than candidates go: one stretch, or one above each half. */
    private val areas get() = if (apart) listOf(from(0) to to(0), from(1) to to(1)) else listOf(left to right)
    /** How many tools are above the first half. */
    private val near get() = if (areas.size == 1) tools.size else (tools.size + 1) / 2
    private fun toolX(i: Int): Float { val far = i >= near; val (a, b) = areas[if (far) 1 else 0]; return a + (b - a) / (if (far) tools.size - near else near) * (i - (if (far) near else 0) + .5f) }
    private fun toolAt(x: Float): Int { if (railed || keying) return -1; for ((p, q) in areas.withIndex()) { val (a, b) = q; val n = if (p == 0) near else tools.size - near; if (n > 0 && x >= a && x < b) return p * near + ((x - a) / ((b - a) / n)).toInt().coerceAtMost(n - 1) }; return -1 }
    /** Where each of the [picks] is, above one half or both. */
    private class Chip(val i: Int, val l: Float, val r: Float)
    private fun chips(): List<Chip> = (if (Prefs.twin) areas else areas.take(1)).flatMap { (from, b) ->
        val a = maxOf(from, margin, head + side); label.textSize = dp(14.5f); val w = picks.map { if (it.icon == 0) dp(62f) else minOf(label.measureText(it.text), dp(110f)) + dp(54f) }; val fit = minOf(1f, (b - a) / w.sum()); var x = a + (b - a - w.sum() * fit) / 2; picks.indices.map { val l = x; x += w[it] * fit; Chip(it, l + dp(3f), x - dp(3f)) } }
    private var spin = 0f; private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2f); strokeCap = Paint.Cap.ROUND }
    private fun drawPicks(c: Canvas) {
        val cy = height / 2f; val r = dp(17f); label.textAlign = Paint.Align.CENTER
        for (q in chips()) { val p = picks.getOrNull(q.i) ?: continue; val x = (q.l + q.r) / 2; fill.color = theme.chip; fill.alpha = (fill.alpha * appear).toInt(); c.drawRoundRect(q.l, cy - r, q.r, cy + r, r, r, fill)
            if (q.i == hot && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawRoundRect(q.l, cy - r, q.r, cy + r, r, r, fill) }
            if (p.icon != 0) { val i = q.l + dp(20f); if (p.busy) { ring.color = theme.accent; c.drawArc(i - dp(8f), cy - dp(8f), i + dp(8f), cy + dp(8f), spin, 250f, false, ring) } else Icons.draw(c, context, p.icon, theme.link, i, cy, dp(19f)); label.color = theme.text; c.drawText(label.fit(p.text, q.r - i - dp(24f)), (i + q.r) / 2, label.baseline(cy), label); label.textSize = dp(14.5f) } else { label.textSize = dp(16f); label.color = theme.text; val w = label.measureText(p.text); if (w > q.r - q.l - dp(10f)) label.textSize *= (q.r - q.l - dp(10f)) / w; c.drawText(p.text, x, label.baseline(cy), label); label.textSize = dp(14.5f) } }
    }

    /** One candidate taken apart, in place of all of them: a tap on the last piece that is right keeps everything up to there. */
    private class Parts(val i: Int, val text: String, val back: Snap?)
    private var cut: Parts? = null
    fun divide(i: Int, text: String, v: List<String>) {
        val s = snap ?: return; cut = Parts(i, text, cut?.back ?: s); snap = Snap(s.lang, false, false, "", v.size, v.toTypedArray(), s.side, -1)
        prompt = null; hot = -1; hotA = 0f; scroller.abortAnimation(); scroll = 0f; lay(); appear = .35f; Ticker.start(this); invalidate(); changed()
    }
    val dividing get() = cut != null
    private fun whole() { cut?.back?.let { show(it) } }

    fun show(s: Snap) {
        val was = showingCands; val past = snap; val from = scroll; cut = null; snap = s; kept = false; if (s.composing) toolsForced = false; if (prompt?.onClose == null && (s.composing || s.cands.isNotEmpty() && prompt !is Offer)) prompt = null
        scroller.abortAnimation(); scroll = 0f; lay(); home()
        // Another one of the same candidates: the mark goes there. While somebody types everything is where it belongs at once.
        markAt = if (past != null && was && past.hl >= 0 && s.hl >= 0 && past.hl < n && s.hl < n && past.hl != s.hl && part[past.hl] == part[s.hl] && past.cands.contentEquals(s.cands) && !Ticker.still) past.hl else -1
        if (markAt >= 0) { mark = 0f; if (from != scroll) { val to = scroll; scroll = from; scroller.startScroll(from.toInt(), 0, to.toInt() - from.toInt(), 0, 150) }; Ticker.start(this) }
        if (was != showingCands) { appear = .35f; Ticker.start(this) }; invalidate(); changed()
    }
    /** Scrolls to the highlighted candidate, or else to the first. */
    private fun home() { val i = snap?.hl ?: -1; scroll = if (locked || i !in 0 until n) 0f else if (split) (xs[i] / span(part[i])).toInt() * span(0) else (xs[i] - dp(40f)).coerceIn(0f, max) }
    fun prompt(p: Prompt?) { if (p != null) { whole(); undoable = false }; prompt = p; if (p is Offer && p.shy) { shyAt = android.os.SystemClock.uptimeMillis(); Shy.play(this) { invalidate() } }; appear = .35f; Ticker.start(this); invalidate(); changed() }
    val prompting get() = prompt != null; val offering get() = prompt is Offer; val asking get() = prompt?.onClose != null
    /** Where the parts of an offer are: the pill, and the round button next to it. */
    private class Pill(val l: Float, val r: Float, val text: String)
    private fun pills(o: Offer) = (if (Prefs.twin) areas else areas.take(1)).map { (from, b) ->
        val a = maxOf(from, margin, head + side); val extra = if (o.more != null) dp(44f) else 0f; val pad = dp(54f); text.textSize = dp(15.5f)
        val t = text.ellipsize(o.text, minOf(b - a - extra - pad, dp(300f))); val w = text.measureText(t) + pad; val l = a + (b - a - extra - w) / 2; text.textSize = dp(20f); Pill(l, l + w, t) }
    private val round = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private fun draw(c: Canvas, o: Offer) {
        val cy = height / 2f; val r = dp(17f); drawMenu(c); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, tail - side / 2, cy, dp(20f))
        for (p in pills(o)) { fill.color = theme.chip; fill.alpha = (fill.alpha * appear).toInt(); c.drawRoundRect(p.l, cy - r, p.r, cy + r, r, r, fill); val t = o.thumb; val x = p.l + r
        if (o.shy) Shy.draw(c, context, Shy.step(shyAt), x + dp(2f), cy) else if (t == null) Icons.draw(c, context, o.icon, theme.link, x + dp(2f), cy, dp(19f)) else { val q = dp(14f); val s = 2 * q / minOf(t.width, t.height); round.shader = BitmapShader(t, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(x - t.width * s / 2, cy - t.height * s / 2) }) }; c.drawCircle(x, cy, q, round) }
        text.textSize = dp(15.5f); text.color = theme.text; c.drawText(p.text, p.l + dp(38f), text.baseline(cy), text); text.textSize = dp(20f)
        if (o.more != null) { fill.color = theme.chip; fill.alpha = (fill.alpha * appear).toInt(); c.drawCircle(p.r + dp(27f), cy, r, fill); Icons.draw(c, context, o.more.first, theme.text, p.r + dp(27f), cy, dp(18f)) } }
    }
    private fun tapped(o: Offer, x: Float) {
        if (x > edge) { prompt(null); o.onGone() } else if (x < head + side) { if (!railed) prompt = null; toTools() }
        else for (p in pills(o)) if (x in p.l - dp(6f)..p.r + dp(4f)) { prompt(null); o.onText!!(); return } else if (o.more != null && x > p.r && x < p.r + dp(50f)) { prompt(null); o.more.second(); return }
    }
    fun restyle(t: Theme) { theme = t; lay(); invalidate() }

    /** What [Spelling] shows above the keyboard, if the user wants to see it, and between which ends. */
    val spelled get() = snap?.takeIf { it.composing && it.line.isNotEmpty() && prompt == null && Prefs.pinyinLine }
    val spellFrom get() = margin; val spellTo get() = if (split) to(0) else tail

    private fun lay() {
        val s = snap ?: return; n = s.cands.size; if (xs.size < n + 1) { xs = FloatArray(n * 2 + 2); ws = FloatArray(n * 2 + 2); part = IntArray(n * 2 + 2) }; text.textSize = dp(20f)
        if (n == 0 || height == 0) { nodes.forEach { it.discardDisplayList() }; return }
        if (split) { var g = 0; var x = 0f; var first = 0; var fit = n
            fun close(end: Int, fill: Boolean) { val p = g % 2; val more = if (fill) (span(p) - x) / (end - first) else 0f; var at = g / 2 * span(p); for (i in first until end) { xs[i] = at; ws[i] += more; part[i] = p; at += ws[i] } }
            for (i in 0 until n) { val w = maxOf(text.measureText(s.cands[i]) + dp(34f), dp(54f)); val m = span(g % 2); if (x > 0f && x + w > m) { close(i, true); g++; first = i; x = 0f; if (g == 2) fit = i }; ws[i] = minOf(w, span(g % 2)); x += ws[i] }
            close(n, false); pages = g / 2 + 1; if (cut == null) above = fit
        } else { var x = 0f; for (i in 0 until n) { xs[i] = x; ws[i] = maxOf(text.measureText(s.cands[i]) + dp(25f), dp(44f)); part[i] = 0; x += ws[i] }; xs[n] = x; pages = 1; if (cut == null) { var k = 1; while (k < n && xs[k + 1] <= right - left) k++; above = k } }
        record(s)
    }
    private fun record(s: Snap) { for (p in 0 until parts) { val w = (if (split) pages * span(p) else xs[n]).toInt() + 1; val k = nodes[p]; k.setPosition(0, 0, w, height); val c = k.beginRecording(w, height); try { drawCands(c, s, p) } finally { k.endRecording() } } }
    private fun marked(s: Snap) = if (s.hl >= 0) s.hl else if (s.composing && (s.lang != dev.typemore.ime.Lang.EN || s.willFix)) 0 else -1
    /** The mark on its way from [markAt]. */ private var markAt = -1; private var mark = 1f
    /** Behind the candidate that space will take. */
    private fun drawMark(c: Canvas, s: Snap, p: Int) { val i = marked(s); if (i !in 0 until n || part[i] != p) return; val j = if (markAt in 0 until n) markAt else i; val q = (1 - mark) * (1 - mark) * (1 - mark); val x = xs[i] + (xs[j] - xs[i]) * q; val w = ws[i] + (ws[j] - ws[i]) * q; fill.color = theme.chip; c.drawRoundRect(x + dp(3f), dp(6f), x + w - dp(3f), height - dp(6f), dp(10f), dp(10f), fill) }
    private fun drawCands(c: Canvas, s: Snap, p: Int) {
        val cy = height / 2f; val pick = marked(s)
        for (i in 0 until n) { if (part[i] != p) continue; val x = xs[i]; val w = ws[i]
            if (i > 0 && i != pick && i - 1 != pick && part[i - 1] == p) { fill.color = theme.divider; c.drawRect(x - .5f, cy - dp(9f), x + dp(.7f), cy + dp(9f), fill) }
            text.color = theme.text; val t = if (split) text.ellipsize(s.cands[i], w - dp(12f)) else s.cands[i]; c.drawText(t, x + (w - text.measureText(t)) / 2, text.baseline(cy), text) }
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
        if (undoable) { val x = back + side / 2; fill.color = theme.chip; c.drawCircle(x, cy, dp(17f), fill); Icons.draw(c, context, R.drawable.ic_undo, theme.link, x, cy, dp(20f)) }
        if (keying) { drawMenu(c); Icons.draw(c, context, R.drawable.ic_keyboard_hide, theme.textDim, tail - side / 2, cy, dp(21f)); return }
        if (filling) { drawMenu(c); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, tail - side / 2, cy, dp(20f)); return }
        if (choosing) { drawPicks(c); drawMenu(c); Icons.draw(c, context, R.drawable.ic_keyboard_hide, theme.textDim, tail - side / 2, cy, dp(21f)); return }
        if (showingCands) {
            if (snap?.composing == false) { if (cut != null) Icons.draw(c, context, R.drawable.ic_delete, theme.textDim, head + side / 2, cy, dp(20f)) else drawMenu(c) }
            if (c.isHardwareAccelerated && !nodes[parts - 1].hasDisplayList()) snap?.let { record(it) }
            for (p in 0 until parts) { c.save(); c.clipRect(from(p), 0f, if (locked && !split) minOf(to(p), from(p) + xs[shown] - moved(p) - 1f) else to(p), height.toFloat()); c.translate(from(p) - moved(p), 0f)
                snap?.let { drawMark(c, it, p) }
                // Everything that would stay lights up, not just the piece under the finger.
                if (cut != null && hot in 0 until n && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); for (k in 0..hot) if (part[k] == p) c.drawRect(xs[k], dp(6f), xs[k] + ws[k], height - dp(6f), fill) }
                else if (hot in 0 until n && part[hot] == p && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawRoundRect(xs[hot] + dp(3f), dp(6f), xs[hot] + ws[hot] - dp(3f), height - dp(6f), dp(10f), dp(10f), fill) }
                if (c.isHardwareAccelerated) { nodes[p].alpha = appear; c.drawRenderNode(nodes[p]) } else snap?.let { drawCands(c, it, p) }; c.restore() }
            // Half a word at the edge would read as another word.
            if (!split) { if (scroll < max - 1f) fade(c, right, 1f); if (scroll > 1f) fade(c, left, -1f) }
            val x = tail - side / 2; if (cut != null) { Icons.draw(c, context, R.drawable.ic_close, theme.textDim, x, cy, dp(20f)); return }
            c.save(); c.rotate(180f * turn.x, x, cy); Icons.draw(c, context, R.drawable.ic_expand_more, theme.textDim, x, cy, dp(24f)); c.restore()
        } else {
            if (tooled) drawMenu(c)
            if (!railed) for ((i, t) in tools.withIndex()) { val x = toolX(i); if (hot == i && hotA > 0f) { fill.color = theme.press; fill.alpha = (fill.alpha * hotA).toInt(); c.drawCircle(x, cy, dp(18f), fill) }
                draw(c, t, x, cy, dp(21f), theme.textDim, theme.textDim) }
            Icons.draw(c, context, R.drawable.ic_keyboard_hide, theme.textDim, tail - side / 2, cy, dp(21f))
        }
    }

    /** One of the tools; the kind of Chinese in use is the larger one of its two characters. */
    fun draw(c: Canvas, t: Tool, x: Float, cy: Float, size: Float, ink: Int, dim: Int) {
        if (t.icon != 0) { Icons.draw(c, context, t.icon, ink, x, cy, size); return }; val (a, b) = if (snap?.lang == dev.typemore.ime.Lang.HANT) "繁" to "簡" else "简" to "繁"; label.textAlign = Paint.Align.CENTER
        label.textSize = size * .78f; label.color = ink; val w = label.measureText(a); c.drawText(a, x - size * .27f, label.baseline(cy), label); label.textSize = size * .54f; label.color = dim; label.alpha = 170; c.drawText(b, x - size * .27f + w / 2 + size * .3f, label.baseline(cy + size * .2f), label); label.textSize = dp(14.5f)
    }

    private val fader = Paint(); private var faderBg = 0
    /** Candidates disappear softly at [x]; [dir] is the way out. */
    private fun fade(c: Canvas, x: Float, dir: Float) { val w = dp(26f); val bg = theme.bg; if (faderBg != bg || fader.shader == null) { faderBg = bg; fader.shader = LinearGradient(0f, 0f, w, 0f, bg and 0xffffff, bg or (255 shl 24), Shader.TileMode.CLAMP) }
        c.save(); c.translate(x - w * dir, 0f); c.scale(dir, 1f); c.drawRect(0f, 0f, w, height.toFloat(), fader); c.restore() }

    override fun tick(dt: Float): Boolean {
        var run = false; if (scroller.computeScrollOffset()) { scroll = scroller.currX.toFloat(); run = true }
        if (!down && hotA > 0f) { hotA = maxOf(0f, hotA - dt * 7f); run = run || hotA > 0f }
        if (choosing && isShown && picks.any { it.busy }) { spin = (spin + dt * 420f) % 360f; run = true }
        if (mark < 1f) { mark = minOf(1f, mark + dt / .15f); run = run || mark < 1f; if (mark == 1f) markAt = -1 }
        if (Ticker.still) appear = 1f
        if (appear < 1f) { appear = minOf(1f, appear + dt * 9f); run = run || appear < 1f }
        invalidate(); return run
    }

    private var x0 = 0f; private var s0 = 0f; private var drag = false; private var held = false; private var vt: VelocityTracker? = null
    /** The menu of a pick is open, and the finger slides over it. */ private var menu: Pick? = null
    private val hold = Runnable { val s = snap; if (down && !drag && choosing) { val p = picks.getOrNull(hot); val o = overlay; if (p != null && o != null && p.menu.isNotEmpty()) { val q = chips().first { it.i == hot && x0 < it.r + dp(3f) }; if (o.openMenu(left0 + (q.l + q.r) / 2, top.toFloat(), dp(44f), dp(46f), p.menu)) { menu = p; held = true } } else if (p?.onHold != null) { held = true; p.onHold.invoke() }; if (held) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); return@Runnable }
        if (down && prompt == null && !filling && !showingCands && hot in tools.indices) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); host.onTools(); return@Runnable }
        if (cut == null && down && !drag && showingCands && s != null && hot in s.cands.indices) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); host.onCandHold(hot, s.cands[hot]) } }
    /** Where the view begins on the overlay, which does not move with the hand. */ private val left0 get() = left + translationX
    private fun candAt(x: Float): Int { for (p in 0 until parts) if (x >= from(p) && x < to(p)) { val q = x - from(p) + moved(p); for (i in 0 until shown) if (part[i] == p && q >= xs[i] && q < xs[i] + ws[i]) return i }; return -1 }
    /** Comes to rest on a whole page. */
    private fun turnPage(v: Float) { val w = span(0); val at = scroll / w; val to = (if (abs(v) < dp(200f)) (at + .5f).toInt() else if (v > 0) at.toInt() + 1 else kotlin.math.ceil(at).toInt() - 1).coerceIn(0, if (locked) 0 else pages - 1); scroller.startScroll(scroll.toInt(), 0, (to * w).toInt() - scroll.toInt(), 0, if (Ticker.still) 0 else 180); Ticker.start(this) }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = vt ?: VelocityTracker.obtain().also { vt = it }; v.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { drag = !scroller.isFinished; scroller.abortAnimation(); x0 = e.x; s0 = scroll; down = true; held = false; hotA = 1f
                hot = if (prompt != null || filling || undoable && e.x in back..back + side) -1 else if (choosing) chips().firstOrNull { e.x >= it.l - dp(3f) && e.x < it.r + dp(3f) }?.i ?: -1 else if (showingCands) candAt(e.x) else toolAt(e.x); if (hot >= 0) postDelayed(hold, 420); if (Prefs.haptic > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }
            MotionEvent.ACTION_MOVE -> if (menu != null) { if (overlay!!.moveMenu(left0 + e.x, top + e.y)) performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE) } else if (showingCands) { if (!drag && abs(e.x - x0) > dp(7f)) { drag = true; x0 = e.x; s0 = scroll; down = false; removeCallbacks(hold); Ticker.start(this) }; if (drag) { scroll = (s0 + x0 - e.x).coerceIn(0f, max); invalidate() } }
            MotionEvent.ACTION_UP -> { removeCallbacks(hold); down = false; Ticker.start(this); menu?.let { m -> menu = null; overlay!!.closeMenu()?.let(m.onMenu) }
                if (drag) { v.computeCurrentVelocity(1000); if (showingCands && split) turnPage(-v.xVelocity) else if (showingCands) { scroller.fling(scroll.toInt(), 0, -v.xVelocity.toInt(), 0, 0, max.toInt(), 0, 0); Ticker.start(this) } } else if (!held) { tapped(e.x); changed() }; vt?.recycle(); vt = null }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); down = false; if (menu != null) { menu = null; overlay!!.closeMenu() }; if (drag && split && showingCands) turnPage(0f); Ticker.start(this); vt?.recycle(); vt = null }
        }
        return true
    }
    private fun tapped(x: Float) {
        val p = prompt; if (p is Offer) { tapped(p, x); return }
        if (p != null) { if (x > edge) { prompt(null); p.onClose?.invoke(); return }; var r = right; for (act in p.actions.reversed()) { val w = label.measureText(act.first) + dp(26f); if (x > r - w && x <= r) { prompt = null; invalidate(); act.second(); return }; r -= w }; if (x < r) p.onText?.let { prompt = null; invalidate(); it() }; return }
        if (undoable && x > back && x <= back + side) { undoable = false; host.onTakeBack(); return }
        val d = cut; if (d != null) { if (x > edge) whole() else if (x < head + side) { whole(); host.onForget(d.i, d.text) } else if (hot in 0 until n) { val k = hot; val all = k == n - 1; whole(); if (all) host.onPick(d.i) else host.onKeep(d.i, k + 1) }; return }
        if (keying) { if (x > edge) host.onTool(Tool.HIDE) else if (x < head + side) toTools(); return }
        if (choosing) { if (x > edge) host.onTool(Tool.HIDE) else if (x < head + side) toTools() else picks.getOrNull(hot)?.run?.invoke(); return }
        if (filling) { if (x > edge) host.onFillsClosed() else if (x < head + side) toTools(); return }
        if (showingCands) { if (x > edge) host.onExpand() else if (idle && x < head + side) toTools() else if (hot >= 0) host.onPick(hot) }
        else if (x > edge) host.onTool(Tool.HIDE) else if (tooled && x < head + side) toTools() else if (hot in tools.indices) host.onTool(tools[hot])
    }
}

/** Shows what is being typed while the app receives the translation. */
@SuppressLint("ViewConstructor")
class TranslateBar(ctx: Context, var theme: Theme, private val onTarget: () -> Unit, private val onClose: () -> Unit, private val onRetry: () -> Unit, private val onCursor: (Int) -> Unit) : View(ctx), Ticker.Anim {
    private var text = ""; /** Where the cursor is in it. */ private var at = 0; /** How far it is scrolled, below 0. */ private var shift = 0f; private var st = Outgoing.State.IDLE; private var msg = ""; private var spin = 0f
    /** What is being typed in, which decides what it is translated into. */
    var from = Langs.typed(Prefs.lang); private set
    private val p = textPaint(dp(16f), align = Paint.Align.LEFT); private val b = textPaint(dp(14f), medium); private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.2f); strokeCap = Paint.Cap.ROUND }
    fun set(t: String, i: Int, s: Outgoing.State, m: String, f: String) { from = f; text = t; at = i.coerceIn(0, t.length); st = s; msg = m; val l = flat(); follow(p.measureText(l), p.measureText(l, 0, at)); if (s == Outgoing.State.BUSY) Ticker.start(this); invalidate() }
    /** This many characters in front of the cursor are about to be deleted. */
    var marked = 0; set(v) { if (field != v) { field = v; invalidate() } }
    override fun tick(dt: Float): Boolean { spin = (spin + dt * 420f) % 360f; invalidate(); return st == Outgoing.State.BUSY && isShown }
    private val chipW get() = b.measureText(Into.of(from)) + dp(28f)
    /** Where the text begins, and how much of it can be seen. */ private val x0 = dp(40f); private val room get() = width - dp(42f) - chipW - dp(16f) - x0; private val EDGE = dp(24f)
    private fun flat() = text.replace('\n', ' ')
    /** Scrolls no further than it has to for the cursor to be in sight, along with what is next to it. Returns how far it can go. [w]: how wide all of the text is, [here]: up to the cursor. */
    private fun follow(w: Float, here: Float): Float { val least = minOf(0f, room - w - dp(2f)); shift = shift.coerceIn(minOf(EDGE, room / 2) - here, maxOf(room - EDGE, room / 2) - here).coerceIn(least, 0f); return least }
    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val close = width - dp(22f); val chipR = width - dp(42f); val chipL = chipR - chipW
        fill.color = theme.card; c.drawRoundRect(dp(6f), dp(4f), chipL - dp(6f), height - dp(4f), dp(12f), dp(12f), fill)
        if (st == Outgoing.State.BUSY) { ring.color = theme.accent; c.drawArc(dp(15f), cy - dp(8f), dp(31f), cy + dp(8f), spin, 250f, false, ring) } else Icons.draw(c, context, if (st == Outgoing.State.ERROR) R.drawable.ic_info else R.drawable.ic_translate, if (st == Outgoing.State.ERROR) theme.danger else theme.link, dp(23f), cy, dp(18f))
        val x = x0; val max = room; val err = st == Outgoing.State.ERROR
        if (err && marked == 0) { p.textSize = dp(13f); p.color = theme.danger; c.drawText(p.ellipsize(str(S.strip_retry, msg), max), x, p.baseline(cy), p); p.textSize = dp(16f) }
        else if (text.isEmpty()) { p.color = theme.textDim; c.drawText(p.ellipsize(str(S.strip_translate), max), x, p.baseline(cy), p) }
        else { val line = flat(); val w = p.measureText(line); val here = p.measureText(line, 0, at); p.color = theme.text; c.save(); c.clipRect(x, 0f, x + max, height.toFloat()); val m = marked.coerceIn(0, at); val gone = if (m == 0) 0f else p.measureText(line, at - m, at)
            val least = follow(w, here); /* What is marked stays in sight from where it begins. */ val dx = if (m == 0) shift else maxOf(shift, max * .35f - (here - gone)).coerceIn(least, 0f); val end = x + dx + here
            if (m > 0) { fill.color = theme.accent; fill.alpha = 70; c.drawRoundRect(end - gone, cy - dp(12f), end, cy + dp(12f), dp(4f), dp(4f), fill) }; c.drawText(line, x + dx, p.baseline(cy), p); fill.color = theme.accent; val o = if (at == text.length) dp(1f) else dp(-.9f); c.drawRect(maxOf(x, end + o), cy - dp(10f), maxOf(x, end + o) + dp(1.8f), cy + dp(10f), fill); c.restore() }
        fill.color = theme.chip; c.drawRoundRect(chipL, dp(7f), chipR, height - dp(7f), dp(16f), dp(16f), fill); b.color = theme.text; c.drawText(Into.of(from), (chipL + chipR) / 2, b.baseline(cy), b); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, close, cy, dp(20f))
    }
    /** The finger is on the text, and has moved. */ private var grip = false; private var sliding = false; private var downX = 0f; private var fx = 0f; private var last = -1; private val onward = Runnable { point() }
    /** Puts the cursor where the finger is. Near either end that brings more of the text into sight, and goes on for as long as there is more. */
    private fun point() {
        val line = flat(); val i = p.getOffsetForAdvance(line, 0, line.length, 0, line.length, false, fx.coerceIn(x0, x0 + room) - x0 - shift); removeCallbacks(onward)
        if (sliding && (fx < x0 + EDGE && shift < 0f || fx > x0 + room - EDGE && shift > room - p.measureText(line) - dp(1f))) postDelayed(onward, 60)
        if (i == last && i == at) return; last = i; if (Prefs.haptic > 0) performHapticFeedback(if (sliding) HapticFeedbackConstants.TEXT_HANDLE_MOVE else HapticFeedbackConstants.KEYBOARD_TAP); onCursor(i)
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        fx = e.x; val r = width - dp(42f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { grip = fx < r - chipW && text.isNotEmpty() && st != Outgoing.State.ERROR; sliding = false; downX = fx; last = -1; if (grip) point() }
            MotionEvent.ACTION_MOVE -> if (grip) { if (!sliding && abs(fx - downX) > dp(7f)) sliding = true; if (sliding) point() }
            MotionEvent.ACTION_UP -> if (grip) release() else { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); if (fx > r) onClose() else if (fx > r - chipW) onTarget() else if (st == Outgoing.State.ERROR) onRetry() }
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }
    private fun release() { grip = false; sliding = false; removeCallbacks(onward) }
}
