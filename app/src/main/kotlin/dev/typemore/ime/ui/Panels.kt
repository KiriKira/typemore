package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Shots
import dev.typemore.ime.count
import dev.typemore.ime.layout.Key
import dev.typemore.ime.llm.Incoming
import dev.typemore.ime.llm.Into
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.str

/** All candidates, and beside them what their characters may be read as, one after the other: a tap there leaves only what is read like that. */
@SuppressLint("ViewConstructor")
class CandPanel(ctx: Context, t: Theme, more: (Int) -> Unit, pick: (Int) -> Unit, hold: (Int, String) -> Unit, first: (Int) -> Unit) : ViewGroup(ctx), Halves {
    val flow = CandFlow(ctx, t, more, pick, hold); val firsts = FirstList(ctx, t, first)
    private var margin = 0f
    init { addView(flow); addView(firsts); firsts.visibility = GONE }
    fun restyle(t: Theme) { if (t === flow.theme) return; flow.theme = t; firsts.theme = t; flow.reload(true); firsts.reload(true) }
    override fun bounds(margin: Float, gap: Float) { if (margin != this.margin) { this.margin = margin; requestLayout() }; flow.bounds(margin, gap) }
    fun set(all: Int, anew: Boolean = false) = flow.set(all, anew)
    fun add(from: Int, a: Array<String>) = flow.add(from, a)
    /** [room]: there will be some in a moment. */
    fun firsts(v: Array<String>, picked: Int, room: Boolean = false) { val on = v.isNotEmpty() || room; firsts.visibility = if (on) VISIBLE else GONE; flow.lead = if (on) dp(LEAD).toFloat() else 0f; firsts.set(v, picked) }
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs); setMeasuredDimension(w, h); val eh = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY); flow.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), eh); firsts.measure(MeasureSpec.makeMeasureSpec(dp(LEAD) - dp(6), MeasureSpec.EXACTLY), eh) }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { flow.layout(0, 0, r - l, b - t); val x = margin.toInt(); firsts.layout(x, 0, x + firsts.measuredWidth, b - t) }
    private companion object { const val LEAD = 72 }
}

/** The syllables that were picked, marked, and behind them what the next character may be read as. [picked] is the last of the marked ones. */
@SuppressLint("ViewConstructor")
class FirstList(ctx: Context, t: Theme, private val pick: (Int) -> Unit) : RowList(ctx, t) {
    private var items = emptyArray<String>(); private var picked = -1; private val p = textPaint(dp(17f)); private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fun set(v: Array<String>, at: Int) { if (v.contentEquals(items) && at == picked) return; val same = v.contentEquals(items); items = v; picked = at; reload(same); if (!same) show(at - 1) }
    override fun rows() = items.size
    override fun rowHeight(i: Int) = dp(42)
    override fun drawRow(c: Canvas, i: Int, w: Int) {
        val on = i <= picked; fill.color = if (on) theme.accent else theme.card; c.drawRoundRect(dp(2f), dp(3f), w - dp(2f), dp(39f), dp(10f), dp(10f), fill)
        p.color = if (on) theme.onAccent else theme.text; p.textSize = dp(17f); val m = p.measureText(items[i]); val max = w - dp(12f); if (m > max) p.textSize *= max / m; c.drawText(items[i], w / 2f, p.baseline(dp(21f)), p)
    }
    override fun hot(i: Int, x: Float, y: Float) = RectF(dp(2f), dp(3f), width - dp(2f), dp(39f))
    override fun onTap(i: Int, x: Float, y: Float) = pick(i)
}

/** Candidates, flowing over as many rows as needed. The first [skip] are above it already, on the [StripView]. */
@SuppressLint("ViewConstructor")
class CandFlow(ctx: Context, t: Theme, private val more: (Int) -> Unit, private val pick: (Int) -> Unit, private val hold: (Int, String) -> Unit) : RowList(ctx, t) {
    private var items = ArrayList<String>(); private var starts = IntArray(1); /** The [skip] that goes with [items]. */ private var first = 0; private var xs = FloatArray(0); private var size = 0; private var asked = 0
    private val p = textPaint(dp(20f)); private val line = Paint()
    /** Empty space at the sides; on a split keyboard only the columns above the two halves are used. */
    private var margin = 0f; private var hole = 0f
    fun bounds(m: Float, gap: Float) { if (m != margin || gap != hole) { margin = m; hole = gap; reload(true) } }
    /** Taken by something else at the left. */
    var lead = 0f; set(v) { if (field != v) { field = v; reload(true) } }
    private val parts get() = if (hole > 0f) 2 else 1
    /** The candidates come in segments: as much as fits in a row, or above one half of the keyboard. */
    private fun span(seg: Int) = (if (hole > 0f) (width - hole) / 2 - margin else width - margin * 2) - if (seg % parts == 0) lead else 0f
    private fun from(seg: Int) = if (seg % parts == 1) (width + hole) / 2 else margin + lead
    var skip = 0; set(v) { if (field != v) { field = v; if (!stale) reload(true) } }
    /** What is shown belongs to the past; it only stays until its successors are here. */
    private var stale = false
    fun set(all: Int, anew: Boolean) { size = all; asked = 0; if (anew || all == 0) { items = ArrayList(); stale = false; reload(); ask() } else { stale = true; more(0) } }
    private fun ask() { if (!stale && items.size >= asked && items.size < size) { asked = items.size + 1; more(items.size) } }
    fun add(from: Int, a: Array<String>) { if (stale && from == 0) { stale = false; items = ArrayList(a.asList()); reload(); return }; if (stale || from != items.size) return; items.addAll(a); if (a.isEmpty()) size = items.size; reload(true) }
    override fun arrange(w: Int) {
        xs = FloatArray(items.size + 1); val st = ArrayList<Int>(); var x = 0f; if (!stale) first = skip; st += first
        for (i in first until items.size) { val cw = wide(i); if (x + cw > span(st.size - 1) && x > 0) { st += i; x = 0f }; xs[i] = x; x += cw }
        st += items.size; starts = st.toIntArray(); if (items.size <= first) starts = IntArray(1)
    }
    override fun rows() = (starts.size - 1 + parts - 1) / parts
    override fun rowHeight(i: Int) = dp(46)
    private fun wide(i: Int) = maxOf(p.measureText(items[i]) + dp(if (hole > 0f) 34f else 26f), dp(50f)).coerceAtMost(span(0))
    /** Left edge of candidate [k] in segment [g]; [k] may be one past the last. */
    private fun x(g: Int, k: Int): Float { val a = starts[g]; val b = starts[g + 1]; val last = g == starts.size - 2; val end = if (b == a) 0f else xs[b - 1] + wide(b - 1); val slack = if (last) 0f else (span(g) - end) / (b - a); return from(g) + if (k == b) (if (last) end else span(g)) else xs[k] + slack * (k - a) }
    private fun segments(i: Int) = i * parts until minOf((i + 1) * parts, starts.size - 1)
    override fun drawRow(c: Canvas, i: Int, w: Int) { p.color = theme.text; line.color = theme.divider
        for (g in segments(i)) { for (k in starts[g] until starts[g + 1]) { val l = x(g, k); val r = x(g, k + 1); val s = p.ellipsize(items[k], span(0) - dp(20f)); c.drawText(s, (l + r) / 2, p.baseline(dp(23f)), p); if (k > starts[g]) c.drawRect(l, dp(14f), l + dp(.7f), dp(32f), line) }; c.drawRect(from(g) + dp(8f), dp(46f) - dp(.7f), from(g) + span(g) - dp(8f), dp(46f), line) } }
    internal fun row(i: Int) = starts[i * parts] until starts[minOf((i + 1) * parts, starts.size - 1)]
    internal fun at(i: Int, px: Float): Int { if (!stale) for (g in segments(i)) for (k in starts[g] until starts[g + 1]) if (px >= x(g, k) && px < x(g, k + 1)) return k; return -1 }
    override fun hot(i: Int, x: Float, y: Float): RectF? { val k = at(i, x); if (k < 0) return null; val g = segments(i).first { k < starts[it + 1] }; return RectF(x(g, k) + dp(2f), dp(3f), x(g, k + 1) - dp(2f), dp(43f)) }
    override fun onTap(i: Int, x: Float, y: Float) { val k = at(i, x); if (k >= 0) pick(k) }
    override fun onHold(i: Int, x: Float, y: Float): Boolean { val k = at(i, x); if (k >= 0) hold(k, items[k]); return k >= 0 }
    override fun onScrolled(first: Int, last: Int) { if (last > rows() - 4) ask() }
}

internal fun rememberEmoji(s: String) { val r = Prefs.emojiRecent.split('\n').filter { it.isNotEmpty() && it != s }; Prefs.emojiRecent = (listOf(s) + r).take(48).joinToString("\n") }

/** Emoji and kaomoji. The bottom bar jumps between groups. */
@SuppressLint("ViewConstructor")
class EmojiPanel(ctx: Context, private var theme: Theme, private val overlay: Overlay, private val insert: (String) -> Unit, private val delete: () -> Unit, private val back: () -> Unit, private val search: () -> Unit) : ViewGroup(ctx) {
    private class Group(val icon: String, val items: List<String>, val wide: Boolean)
    private val groups = load(ctx); private val rowGroup = ArrayList<Int>(); private val rowStart = ArrayList<Int>(); private var cols = 8; private var active = 0
    /** The same glyphs as in the grid, with their variants, without recents or kaomoji. */
    val rows: List<String> = buildList { for (i in 1 until groups.size) if (!groups[i].wide) addAll(groups[i].items) }
    internal val index by lazy(LazyThreadSafetyMode.NONE) { EmojiIndex(context, rows) }
    private fun recents() = Group("🕘", Prefs.emojiRecent.split('\n').filter { it.isNotEmpty() }, false)
    private fun load(ctx: Context): ArrayList<Group> {
        val p = Paint(); val out = ArrayList<Group>(); out += recents()
        ctx.assets.open("emoji.txt").bufferedReader().useLines { ls -> var icon = ""; var list = ArrayList<String>(); fun flush() { if (icon.isNotEmpty()) out += Group(icon, list, icon == "(^^)"); list = ArrayList() }
            for (l in ls) if (l.startsWith("@@")) { flush(); icon = l.substring(2) } else if (l.isNotEmpty() && (icon == "(^^)" || p.hasGlyph(l.substringBefore('\t')))) list += l; flush() }
        return out
    }
    private val grid: RowList = object : RowList(ctx, theme) {
        val p = textPaint(dp(28f)); val q = textPaint(dp(15f)); val h = textPaint(dp(12f), medium, Paint.Align.LEFT)
        override fun arrange(w: Int) { rowGroup.clear(); rowStart.clear(); cols = maxOf(6, w / dp(46)); for ((g, x) in groups.withIndex()) { if (x.items.isEmpty()) continue; val n = if (x.wide) maxOf(2, w / dp(120)) else cols; for (i in x.items.indices step n) { rowGroup += g; rowStart += i } } }
        private fun per(i: Int) = if (groups[rowGroup[i]].wide) maxOf(2, width / dp(120)) else cols
        override fun rows() = rowGroup.size
        override fun rowHeight(i: Int) = dp(if (groups[rowGroup[i]].wide) 40 else 44)
        override fun drawRow(c: Canvas, i: Int, w: Int) { val g = groups[rowGroup[i]]; val n = per(i); val cw = w.toFloat() / n; val pt = if (g.wide) q else p; pt.color = theme.text; val y = pt.baseline(rowHeight(i) / 2f); for (k in 0 until n) { val s = g.items.getOrNull(rowStart[i] + k)?.substringBefore('\t') ?: break; if (g.wide) { q.textSize = dp(15f); val m = q.measureText(s); if (m > cw - dp(8f)) q.textSize *= (cw - dp(8f)) / m }; c.drawText(s, cw * (k + .5f), y, pt) } }
        override fun hot(i: Int, x: Float, y: Float): RectF? { if (item(i, x) == null) return null; val cw = width.toFloat() / per(i); val k = (x / cw).toInt(); return RectF(cw * k + dp(2f), dp(2f), cw * (k + 1) - dp(2f), rowHeight(i) - dp(2f)) }
        private fun item(i: Int, x: Float) = groups[rowGroup[i]].items.getOrNull(rowStart[i] + (x / (width.toFloat() / per(i))).toInt())
        override fun onTap(i: Int, x: Float, y: Float) { val s = item(i, x)?.substringBefore('\t') ?: return; insert(s); if (!groups[rowGroup[i]].wide) rememberEmoji(s) }
        override fun onHold(i: Int, x: Float, y: Float): Boolean { val v = item(i, x)?.split('\t') ?: return false; if (v.size < 2) return false; variants = v; bar.invalidate(); return true }
        override fun onScrolled(first: Int, last: Int) { val g = rowGroup.getOrNull(first) ?: return; if (g != active) { active = g; bar.invalidate() } }
    }
    private var variants: List<String>? = null
    private val entry = EmojiButton(ctx, theme, R.drawable.ic_search, S.emoji_search, search)
    private val bar: View = object : View(ctx) {
        val p = textPaint(dp(17f)); val f = textPaint(dp(13f), medium); val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) { val cy = height / 2f; val side = dp(52f); val v = variants
            if (v != null) { val w = width.toFloat() / (v.size + 1); p.textSize = dp(26f); for ((i, s) in v.withIndex()) c.drawText(s, w * (i + .5f), p.baseline(cy), p); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, width - w / 2, cy, dp(20f)); p.textSize = dp(17f); return }
            f.color = theme.text; c.drawText("ABC", side / 2, f.baseline(cy), f); Icons.draw(c, context, R.drawable.ic_backspace, theme.text, width - side / 2, cy, dp(21f)); val w = (width - side * 2) / groups.size
            for ((i, g) in groups.withIndex()) { val x = side + w * (i + .5f); if (i == active) { fill.color = theme.chip; c.drawRoundRect(x - w / 2 + dp(1f), dp(5f), x + w / 2 - dp(1f), height - dp(5f), dp(14f), dp(14f), fill) }; p.color = theme.textDim; p.textSize = if (g.wide) dp(12f) else dp(17f); c.drawText(g.icon, x, p.baseline(cy), p) } }
        private val rep = object : Runnable { override fun run() { delete(); postDelayed(this, 55) } }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { val side = dp(52f)
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { if (Prefs.haptic > 0) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); val v = variants; if (v != null) { val i = (e.x / (width.toFloat() / (v.size + 1))).toInt(); variants = null; v.getOrNull(i)?.let { insert(it); rememberEmoji(it) }; invalidate() } else if (e.x < side) back() else if (e.x > width - side) { delete(); postDelayed(rep, 350) } else { val g = ((e.x - side) / ((width - side * 2) / groups.size)).toInt(); val r = rowGroup.indexOf(g); if (r >= 0) grid.scrollToRow(r) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(rep) }; return true }
    }
    init { addView(grid); addView(bar); addView(entry) }
    fun opened() { groups[0] = recents(); grid.reload(); variants = null; bar.invalidate() }
    fun restyle(t: Theme) { theme = t; grid.theme = t; grid.reload(true); bar.invalidate(); entry.restyle(t) }
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs); setMeasuredDimension(w, h); val a = dp(44); val b = dp(42); entry.measure(ws, MeasureSpec.makeMeasureSpec(a, MeasureSpec.EXACTLY)); grid.measure(ws, MeasureSpec.makeMeasureSpec(maxOf(0, h - a - b), MeasureSpec.EXACTLY)); bar.measure(ws, MeasureSpec.makeMeasureSpec(b, MeasureSpec.EXACTLY)) }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { val y = b - t - dp(42); entry.layout(0, 0, r - l, dp(44)); grid.layout(0, dp(44), r - l, y); bar.layout(0, y, r - l, b - t) }
}

/** Clipboard history as cards. */
@SuppressLint("ViewConstructor")
class ClipPanel(ctx: Context, private var theme: Theme, private val store: ClipStore, private val host: Host, /** Beside the keys: narrower, and without buttons until an entry is held. */ private val slim: Boolean = false) : ViewGroup(ctx), Halves {
    interface Host { fun paste(c: Clip, plain: Boolean); fun original(c: Clip); fun translate(c: Clip); fun edit(c: Clip); /** In a window of its own. */ fun float(c: Clip); /** Between the halves of the keyboard, if [roomy]. */ fun between(c: Clip); val roomy: Boolean; /** It is being dragged to one of these two places: [card] looks like it, [at] is where it is on the screen, and it is to be [hidden] there for as long as it is on its way. */ fun lift(c: Clip, card: View, at: RectF, e: MotionEvent, hidden: (Boolean) -> Unit); fun carry(e: MotionEvent); fun closePanel(); fun openClipSettings(); fun askForShots() }
    private var clips: List<Clip> = emptyList(); private var chosen: Clip? = null; private var confirm = false
    /** One line on top, until it is answered, about something that needs a permission. */
    private var hint = false; private val o get() = if (hint) 1 else 0
    private val thumbs = object : LruCache<String, Bitmap>(6 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private var cols = 2; /** What is being dragged and leaves its place empty. */ private var away = -1L
    private val grid: RowList = object : RowList(ctx, theme) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(14f) }; val m = textPaint(dp(10.5f), align = Paint.Align.LEFT); val fill = Paint(Paint.ANTI_ALIAS_FLAG); val bmp = Paint(Paint.FILTER_BITMAP_FLAG); 
        override fun arrange(w: Int) { cols = maxOf(if (slim) 1 else 2, w / dp(190)) }
        override fun rows() = o + (clips.size + cols - 1) / cols
        override fun rowHeight(i: Int) = if (i < o) dp(50) else dp(92)
        private fun drawHint(c: Canvas, w: Int) { val cy = dp(26f); fill.color = theme.card; c.drawRoundRect(dp(7f), dp(4f), w - dp(7f), dp(47f), dp(12f), dp(12f), fill); Icons.draw(c, context, R.drawable.ic_image, theme.link, dp(26f), cy, dp(19f)); Icons.draw(c, context, R.drawable.ic_close, theme.textDim, w - dp(26f), cy, dp(18f))
            fill.color = theme.accent; c.drawRoundRect(w - dp(104f), dp(11f), w - dp(46f), dp(40f), dp(15f), dp(15f), fill); m.textAlign = Paint.Align.CENTER; m.textSize = dp(13.5f); m.color = theme.onAccent; c.drawText(str(S.turn_on), w - dp(75f), m.baseline(dp(25.5f)), m); m.textAlign = Paint.Align.LEFT; m.textSize = dp(10.5f); p.color = theme.text; c.drawText(p.ellipsize(str(S.clip_shots_ask), w - dp(154f)), dp(44f), p.baseline(cy), p) }
        override fun drawRow(c: Canvas, at: Int, w: Int) {
            if (at < o) { drawHint(c, w); return }; val i = at - o; val cw = (w - dp(8f)) / cols
            for (k in 0 until cols) { val x = clips.getOrNull(i * cols + k) ?: break; val l = dp(4f) + cw * k + dp(3f); val r = l + cw - dp(6f); val t = dp(3f); val b = dp(89f); fill.color = if (x === chosen) theme.chip else theme.card; if (x.id == away) fill.alpha = 90; c.drawRoundRect(l, t, r, b, dp(12f), dp(12f), fill); if (x.id != away) drawClip(c, x, l, t, r, b, i + o) }
        }
        /** All but the card it is on. */
        fun drawClip(c: Canvas, x: Clip, l: Float, t: Float, r: Float, b: Float, row: Int) {
                if (x.image) { val bm = thumbs.get(x.file); if (bm == null) store.thumb(x, dp(180)) { g -> if (g != null) { thumbs.put(x.file, g); refresh(row) } } else { c.save(); c.clipRect(l + dp(6f), t + dp(6f), r - dp(6f), b - dp(20f)); val s = maxOf((r - l - dp(12f)) / bm.width, dp(60f) / bm.height); val bw = bm.width * s; val bh = bm.height * s; val cx = (l + r) / 2; val cy = t + dp(36f); c.drawBitmap(bm, null, RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2), bmp); c.restore() } }
                else if (x.secret) { val a = if (Prefs.moe) dp(28f) else 0f; if (a > 0f) Shy.draw(c, context, Shy.step(shyAt), l + dp(20f), t + dp(21f)); p.color = theme.text; p.textSize = dp(17f); c.drawText(DOTS, l + a + dp(10f), t + dp(27f), p); p.textSize = dp(14f) }
                else { p.color = theme.text; val tw = (r - l - dp(20f)).toInt(); val s = StaticLayout.Builder.obtain(x.text, 0, x.text.length, p, maxOf(1, tw)).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build(); c.save(); c.translate(l + dp(10f), t + dp(8f)); s.draw(c); c.restore() }
                m.color = theme.textDim; val about = if (x.brief) listOf(if (x.secret) str(S.clip_hidden) else x.name, left(x.time)) else listOfNotNull(ago(x.time), if (x.image) x.name else null, if (x.html != null) str(S.clip_rich) else null, if (x.raw != null) str(S.clip_cleaned) else null); c.drawText(m.ellipsize(about.joinToString(" · "), r - l - dp(if (x.pinned) 34f else 18f)), l + dp(10f), b - dp(7f), m); if (x.pinned) Icons.draw(c, context, R.drawable.ic_keep, theme.link, r - dp(14f), b - dp(11f), dp(14f))
        }
        fun at(i: Int, x: Float) = if (i < o) null else clips.getOrNull((i - o) * cols + ((x - dp(4f)) / ((width - dp(8f)) / cols)).toInt().coerceIn(0, cols - 1))
        /** The line on top can be tapped, but does not light up. */
        override fun hot(i: Int, x: Float, y: Float): RectF? { if (i < o) return RectF(); if (at(i, x) == null) return null; val cw = (width - dp(8f)) / cols; val k = ((x - dp(4f)) / cw).toInt().coerceIn(0, cols - 1); return RectF(dp(7f) + cw * k, dp(3f), dp(1f) + cw * (k + 1), dp(89f)) }
        override fun onTap(i: Int, x: Float, y: Float) { if (i < o) { if (x > width - dp(44f)) { Prefs.shotsHint = false; hint = false; reload(true) } else host.askForShots(); return }; val c = at(i, x) ?: return; if (chosen != null) { drop(); return }; host.paste(c, false) }
        override fun onHold(i: Int, x: Float, y: Float): Boolean { chosen = at(i, x) ?: return false; confirm = false; reload(true); rebar(); return true }
        private var carried = false
        /** Dragged on, it needs no buttons any more. */
        override fun onCarry(e: MotionEvent): Boolean {
            if (!carried) { val c = chosen?.takeIf { !it.secret } ?: return false; val n = clips.indexOfFirst { it.id == c.id }; if (n < 0) return false; val row = o + n / cols; drop(); val cw = (width - dp(8f)) / cols; val at = RectF(0f, 0f, cw - dp(6f), dp(86f)); val s = IntArray(2); getLocationOnScreen(s); at.offsetTo(s[0] + dp(7f) + cw * (n % cols), s[1] + rowY(row) + dp(3f)); carried = true
                host.lift(c, object : View(context) { override fun onDraw(v: Canvas) = drawClip(v, c, 0f, 0f, width.toFloat(), height.toFloat(), row) }, at, e) { away = if (it) c.id else -1L; refresh(row) } }
            host.carry(e); if (e.actionMasked != MotionEvent.ACTION_MOVE) carried = false; return true
        }
        override fun onDraw(c: Canvas) { super.onDraw(c); if (clips.isEmpty() && height > dp(130)) { m.color = theme.textDim; m.textSize = dp(14f); m.textAlign = Paint.Align.CENTER; c.drawText(if (Prefs.clip) str(S.clip_empty) else str(S.clip_is_off), width / 2f, height / 2f, m); m.textSize = dp(10.5f); m.textAlign = Paint.Align.LEFT } }
    }
    private val bar: Bar = Bar(ctx, theme) { val c = chosen
        /** Whatever is done with an entry, it is not the chosen one afterwards. */
        fun on(icon: Int, label: String, look: Act.Look = Act.Look.PLAIN, f: () -> Unit) = Act(icon, label, look) { drop(); f() }
        if (c != null) { val text = !c.image && !c.secret && !slim; listOfNotNull(if (c.secret) null else on(if (c.pinned) R.drawable.ic_keep_off else R.drawable.ic_keep, if (c.pinned) str(S.unpin) else str(S.pin)) { store.pin(c.id, !c.pinned) }, if (text) on(R.drawable.ic_translate, str(S.page_translate)) { host.translate(c) } else null, if (text || c.image && !slim) on(R.drawable.ic_edit, str(S.edit)) { host.edit(c) } else null,
            if (c.secret) null else on(R.drawable.ic_picture_in_picture_alt, str(S.clip_float)) { host.float(c) }, if (c.secret || slim || !host.roomy) null else on(R.drawable.ic_show_between, str(S.clip_between)) { host.between(c) },
            if (c.html == null || slim) null else on(R.drawable.ic_text_fields, str(S.clip_plain)) { host.paste(c, true) }, if (c.raw == null || slim) null else on(R.drawable.ic_history, str(S.clip_original)) { host.original(c); host.closePanel() }, on(R.drawable.ic_delete, str(S.delete), Act.Look.DANGER) { store.delete(c.id) }, on(R.drawable.ic_close, str(S.done)) {}) }
        else if (confirm) listOf(Act(0, str(S.clip_clear_short), run = null), on(R.drawable.ic_delete, str(S.clear), Act.Look.DANGER) { store.clearUnpinned() }, on(R.drawable.ic_close, str(S.cancel)) {})
        else listOf(Act(R.drawable.ic_keyboard, str(S.keyboard)) { host.closePanel() }, Act(R.drawable.ic_delete, str(S.clear)) { confirm = true; rebar() }, Act(R.drawable.ic_settings, str(S.settings)) { host.openClipSettings() }) }
    private fun rebar() { bar.reload(); if (barred != had && width > 0) { sized(width, height); placed(width, height) } }
    private val barred get() = !slim || chosen != null
    private var had = true; private val low get() = if (had) dp(Bar.HEIGHT) else 0
    private fun sized(w: Int, h: Int) { had = barred; bar.visibility = if (had) VISIBLE else INVISIBLE; val ws = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY); grid.measure(ws, MeasureSpec.makeMeasureSpec(h - low, MeasureSpec.EXACTLY)); bar.measure(ws, MeasureSpec.makeMeasureSpec(dp(Bar.HEIGHT), MeasureSpec.EXACTLY)) }
    private fun placed(w: Int, h: Int) { val y = h - low; grid.layout(0, 0, w, y); bar.layout(0, y, w, y + dp(Bar.HEIGHT)) }
    private fun drop() { val was = chosen != null; chosen = null; confirm = false; if (was) grid.reload(true); rebar() }
    override fun bounds(margin: Float, gap: Float) = bar.bounds(margin, gap)
    init { addView(grid); addView(bar) }
    private var shyAt = 0L
    fun opened() { shyAt = android.os.SystemClock.uptimeMillis(); if (Prefs.moe) Shy.play(this) { clips.indices.filter { clips[it].secret }.forEach { grid.refresh(it / cols + o) } }; chosen = null; confirm = false; hint = !slim && Prefs.clip && Prefs.clipImages && Prefs.clipShots && Prefs.shotsHint && !Shots.allowed(context); rebar(); load(false) }
    /** What is chosen stays so, unless it is gone. */
    fun load(keep: Boolean) { store.list("") { clips = it; val c = chosen; if (c != null) chosen = it.find { x -> x.id == c.id }; grid.reload(keep); rebar() } }
    fun closed() { thumbs.evictAll(); clips = emptyList(); grid.reload() }
    fun restyle(t: Theme) { theme = t; grid.theme = t; grid.reload(true); bar.restyle(t) }
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs); setMeasuredDimension(w, h); sized(w, h) }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) = placed(r - l, b - t)
    /** When something that does not stay goes. */
    private fun left(t: Long): String { val m = ((t + Prefs.clipBrief * 60_000L - ClipStore.now()) / 60_000f).let { kotlin.math.ceil(it).toInt() }.coerceAtLeast(1); return if (m > 60) str(S.clip_left_h, (m + 30) / 60) else str(S.clip_left_min, m) }
    private fun ago(t: Long): String { val s = (ClipStore.now() - t) / 1000; return when { s < 60 -> str(S.ago_now); s < 3600 -> str(S.ago_min, s / 60); s < 86400 -> str(S.ago_h, s / 3600); s < 86400 * 30 -> count(R.plurals.ago_days, (s / 86400).toInt()); else -> android.text.format.DateFormat.format("yyyy-MM-dd", t).toString() } }
    /** Always as many, so that not even the length shows. */
    companion object { const val DOTS = "••••••••••" }
}

/** Grid of big buttons: modes, quick switches, input schemes, target languages. */
@SuppressLint("ViewConstructor")
class TilePanel(ctx: Context, t: Theme) : RowList(ctx, t) {
    class Tile(val icon: Int, val label: String, val on: Boolean, val run: () -> Unit)
    private var tiles: List<Tile> = emptyList(); private var cols = 4; private val p = textPaint(dp(12.5f)); private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Whether it is showing a list to pick one from, instead of switches. */
    val menu get() = tiles.firstOrNull()?.icon == 0; private var roomy = false
    /** [roomy]: for long names. All rows are full then. */
    fun set(t: List<Tile>, keep: Boolean = false, roomy: Boolean = false) { tiles = t; this.roomy = roomy; reload(keep) }
    override fun arrange(w: Int) { cols = if (roomy) (tiles.size downTo 3).firstOrNull { tiles.size % it == 0 && w / it >= dp(150) } ?: 2 else maxOf(4, w / dp(110)) }
    override fun rows() = (tiles.size + cols - 1) / cols
    /** One more row of switches is better squeezed in than cut in half. */
    override fun rowHeight(i: Int) = if (tiles[0].icon == 0) dp(52) else if (rows() * dp(54) <= height) (height / rows()).coerceAtMost(dp(74)) else dp(74)
    override fun drawRow(c: Canvas, i: Int, w: Int) { val cw = w.toFloat() / cols; val h = rowHeight(i).toFloat(); for (k in 0 until cols) { val t = tiles.getOrNull(i * cols + k) ?: break; val x = cw * (k + .5f); f.color = if (t.on) theme.accent else theme.card; c.drawRoundRect(cw * k + dp(4f), dp(4f), cw * (k + 1) - dp(4f), h - dp(4f), dp(16f), dp(16f), f); val fg = if (t.on) theme.onAccent else theme.text; p.color = fg; p.textSize = dp(12.5f); val s = p.fit(t.label, cw - dp(14f)); if (t.icon != 0) { Icons.draw(c, context, t.icon, fg, x, h * .365f, dp(22f)); c.drawText(s, x, h * .743f, p) } else c.drawText(s, x, p.baseline(h / 2), p) } }
    private fun at(i: Int, x: Float) = tiles.getOrNull(i * cols + (x / (width.toFloat() / cols)).toInt())
    override fun hot(i: Int, x: Float, y: Float): RectF? { if (at(i, x) == null) return null; val cw = width.toFloat() / cols; val k = (x / cw).toInt(); return RectF(cw * k + dp(4f), dp(4f), cw * (k + 1) - dp(4f), rowHeight(i) - dp(4f)) }
    override fun onTap(i: Int, x: Float, y: Float) { at(i, x)?.run?.invoke() }
}

/** Copied words, translated for the user. On top is from what and into what: a tap there picks another language. The original is beside the translation, or above it where that is too narrow. */
@SuppressLint("ViewConstructor")
class ResultPanel(ctx: Context, private var theme: Theme, private val insert: (String) -> Unit, private val copy: (String) -> Unit, private val close: () -> Unit) : ViewGroup(ctx), Halves {
    private val src = TextView(ctx); private val dst = TextView(ctx); private val left = ScrollView(ctx); private val right = ScrollView(ctx); private val langs = TilePanel(ctx, theme)
    private var call: Llm.Call? = null; private var round = 0; private var result = ""; private var source = ""; private var copied = false; private var failed = false
    private val ui = android.os.Handler.createAsync(android.os.Looper.getMainLooper())
    /** What was picked as the language of the original, or null, and then what it seems to be, if that can be told. [back] is only for when it cannot. */
    private var from: String? = null; private var found: String? = null; private var to = ""; private var back: String? = null
    private val bar: Bar = Bar(ctx, theme) { listOf(Act(R.drawable.ic_keyboard_return, str(S.insert), if (result.isEmpty()) Act.Look.PLAIN else Act.Look.MAIN) { if (result.isNotEmpty()) insert(result) }, Act(if (copied) R.drawable.ic_check else R.drawable.ic_content_copy, if (copied) str(S.copied) else str(S.key_copy)) { if (result.isNotEmpty()) { copy(result); copied = true; redo() } },
        Act(R.drawable.ic_redo, str(S.retry), if (failed) Act.Look.MAIN else Act.Look.PLAIN) { translate() }, Act(R.drawable.ic_close, str(S.close)) { close() }) }
    private fun redo() { bar.reload() }
    private val route: View = object : View(ctx) {
        val p = textPaint(dp(14f), medium); val fill = Paint(Paint.ANTI_ALIAS_FLAG); val mid = dp(26f)
        override fun onDraw(c: Canvas) { val cy = dp(22f); val m = width / 2f
            fun chip(l: Float, r: Float, s: String, open: Boolean) { fill.color = if (open) theme.accent else theme.chip; val ink = if (open) theme.onAccent else theme.text; c.drawRoundRect(l, cy - dp(17f), r, cy + dp(17f), dp(17f), dp(17f), fill); p.color = ink; val t = p.ellipsize(s, r - l - dp(44f)); c.drawText(t, (l + r) / 2 - dp(9f), p.baseline(cy), p); Icons.draw(c, context, if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more, ink, (l + r) / 2 + p.measureText(t) / 2 + dp(3f), cy, dp(18f)) }
            chip(dp(7f), m - mid, from ?: found?.let { str(S.tr_found, it) } ?: str(S.tr_detect), picking == 1); chip(m + mid, width - dp(7f), to, picking == 2); Icons.draw(c, context, R.drawable.ic_swap_horiz, theme.link, m, cy, dp(22f)) }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) { if (Prefs.haptic > 0) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); if (e.x < width / 2f - mid) pick(1) else if (e.x > width / 2f + mid) pick(2) else swap() }; return true }
    }
    /** Which of the two languages is being picked, 0 for none. */
    private var picking = 0
    private fun pick(which: Int) { picking = if (picking == which) 0 else which; langs.visibility = if (picking == 0) GONE else VISIBLE; for (v in listOf(left, right, bar)) v.visibility = if (picking == 0) VISIBLE else INVISIBLE; route.invalidate()
        if (picking == 1) langs.set(listOf(TilePanel.Tile(0, str(S.tr_detect), from == null) { source(null) }) + Langs.ALL.map { l -> TilePanel.Tile(0, l, l == from) { source(l) } }) else if (picking == 2) langs.set(Langs.ALL.map { l -> TilePanel.Tile(0, l, l == to) { target(l) } }) }
    private fun source(l: String?) { pick(0); from = l; found = null; back = null; if (l == null) seek() else if (l == to) to = Into.of(l); translate() }
    private fun seek() { val w = Incoming.way(source); found = w.from; to = w.to; back = w.back }
    private fun target(l: String) { pick(0); Into.keep(from ?: found, source, l); to = l; back = null; if (from == l) from = null; translate() }
    /** The other way around, which also tells how good a translation is. */
    private fun swap() { if (picking != 0) pick(0); val f = from ?: found; from = to; to = if (f != null && f != from) f else Into.of(to); found = null; back = null; if (result.isNotEmpty()) source = result; translate() }

    init {
        for (v in listOf(src, dst)) { v.setPadding(dp(12), dp(9), dp(12), dp(9)); v.setLineSpacing(0f, 1.12f) }; src.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); src.ellipsize = TextUtils.TruncateAt.END; dst.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f); left.addView(src); right.addView(dst)
        for (v in listOf(route, left, right, bar, langs)) addView(v); langs.visibility = GONE; for (v in listOf(left, right)) { v.isVerticalScrollBarEnabled = false; v.clipToOutline = true; v.background = GradientDrawable().apply { cornerRadius = dp(14f) } }; restyle(theme)
    }
    override fun bounds(margin: Float, gap: Float) = bar.bounds(margin, gap)
    fun restyle(t: Theme) { theme = t; ink(); src.setTextColor(t.textDim); for (v in listOf(left, right)) (v.background as GradientDrawable).setColor(t.card); bar.restyle(t); route.invalidate(); langs.theme = t; langs.reload(true) }
    private fun ink() = dst.setTextColor(if (failed) theme.danger else if (result.isEmpty()) theme.textDim else theme.text)
    fun start(text: String) { if (picking != 0) pick(0); source = text; from = null; seek(); translate() }
    private fun translate() {
        call?.cancel(); result = ""; copied = false; failed = false; src.text = source.take(SHOWN); dst.text = str(S.tr_busy); ink(); left.scrollTo(0, 0); right.scrollTo(0, 0); route.invalidate(); redo(); val g = ++round
        fun now(f: () -> Unit) { ui.post { if (g == round) f() } }
        call = Incoming.start(source, object : Llm.Listener {
            override fun onSwitch(note: String) = Incoming.notice(context, note)
            override fun onText(soFar: String) = now { dst.setTextColor(theme.text); dst.text = soFar }
            override fun onDone(text: String) = now { result = text; dst.text = text; ink(); redo() }
            override fun onError(message: String) = now { failed = true; dst.text = message; ink(); redo() }
        }, Incoming.Way(from ?: found?.takeIf { it != to }, to, back))
    }
    fun closed() { round++; call?.cancel(); call = null }
    private fun ex(v: Int) = MeasureSpec.makeMeasureSpec(maxOf(0, v), MeasureSpec.EXACTLY)
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs); setMeasuredDimension(w, h); val m = dp(7); val body = h - dp(TOP) - dp(Bar.HEIGHT); val beside = w >= dp(560); src.maxLines = if (beside) Int.MAX_VALUE else if (body > dp(170)) 3 else 2
        route.measure(ex(w), ex(dp(TOP))); bar.measure(ex(w), ex(dp(Bar.HEIGHT))); langs.measure(ex(w), ex(h - dp(TOP)))
        if (beside) { val cw = (w - m * 3) / 2; left.measure(ex(cw), ex(body)); right.measure(ex(cw), ex(body)) } else { left.measure(ex(w - m * 2), MeasureSpec.makeMeasureSpec(body / 2, MeasureSpec.AT_MOST)); right.measure(ex(w - m * 2), ex(body - left.measuredHeight - dp(5))) }
    }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        fun put(v: View, x: Int, y: Int) = v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        val m = dp(7); val top = dp(TOP)
        put(route, 0, 0); put(langs, 0, top); put(left, m, top); if (left.measuredHeight == right.measuredHeight && left.measuredWidth < width - m * 2) put(right, m * 2 + left.measuredWidth, top) else put(right, m, top + left.measuredHeight + dp(5)); put(bar, 0, b - t - bar.measuredHeight)
    }
    private companion object { /** In dp. */ const val TOP = 44; /** Characters of the original. */ const val SHOWN = 4000 }
}

/** Tiles for the mode panel. */
fun modeTiles(p: Posture, set: (Int) -> Unit, toggle: (String) -> Unit, schemes: () -> Unit, tools: () -> Unit, adjust: () -> Unit, open: () -> Unit, incognito: Boolean): List<TilePanel.Tile> { val m = Prefs.mode(p); fun t(i: Int, l: String, on: Boolean, f: () -> Unit) = TilePanel.Tile(i, l, on, f)
    return listOfNotNull(t(R.drawable.ic_keyboard, str(S.mode_full), m == Mode.FULL) { set(Mode.FULL) }, t(R.drawable.ic_splitscreen_right, str(S.mode_split), m == Mode.SPLIT) { set(Mode.SPLIT) }, t(R.drawable.ic_dock_to_left, str(S.tile_left), m == Mode.LEFT) { set(Mode.LEFT) }, t(R.drawable.ic_dock_to_right, str(S.tile_right), m == Mode.RIGHT) { set(Mode.RIGHT) },
        t(R.drawable.ic_picture_in_picture_alt, str(S.mode_float), m == Mode.FLOAT) { set(Mode.FLOAT) }, if (Prefs.languages.any { Lang.han(it) && !Prefs.zhuyin(it) }) t(R.drawable.ic_text_fields, str(S.scheme), false) { schemes() } else null, t(R.drawable.ic_tune, str(S.tile_adjust), false) { adjust() }, t(R.drawable.ic_more_horiz, str(S.tools_title), false) { tools() }, t(R.drawable.ic_swipe, str(S.tile_flick), Prefs.flickHand) { toggle("flick") },
        t(R.drawable.ic_gesture, str(S.glide), Prefs.glide) { toggle("glide") }, t(R.drawable.ic_grid_view, str(S.number_row), Prefs.numberRow) { toggle("numrow") }, t(R.drawable.ic_history, str(S.tile_incognito), incognito) { toggle("incognito") }, t(R.drawable.ic_settings, str(S.settings), false) { open() }) }

/** Which buttons are above the keys: those that are on top, the others below. A tap moves one over, and any can be dragged to its place. */
@SuppressLint("ViewConstructor")
class ToolPanel(ctx: Context, private var theme: Theme, private val strip: StripView, private val full: () -> Unit) : View(ctx) {
    private var on = StripView.Tool.chosen; private val off get() = StripView.Tool.entries.filter { it != StripView.Tool.HIDE && it !in on && it != held }
    private val p = textPaint(dp(11f)); private val head = textPaint(dp(12.5f), medium, Paint.Align.LEFT); private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var held: StripView.Tool? = null; private var moved = false; private var told = false; private var x0 = 0f; private var y0 = 0f; private var x = 0f; private var y = 0f
    fun restyle(t: Theme) { theme = t; invalidate() }
    fun reset() { keep(StripView.Tool.DEFAULT) }
    private fun keep(l: List<StripView.Tool>) { if (l == on) return; on = l; StripView.Tool.chosen = l; invalidate() }

    private val title = dp(25f); private val cw get() = minOf((width - dp(12f)) / StripView.Tool.MOST, dp(96f)); private val left0 get() = (width - cw * StripView.Tool.MOST) / 2
    private val ch get() = minOf(dp(60f), (height - title * 2 - dp(6f)) / 3); private val low get() = title + ch
    private fun cell(i: Int, top: Float) = RectF(left0 + cw * (i % StripView.Tool.MOST), top + ch * (i / StripView.Tool.MOST), left0 + cw * (i % StripView.Tool.MOST + 1), top + ch * (i / StripView.Tool.MOST + 1))
    private fun places() = on.mapIndexed { i, t -> t to cell(i, title) } + off.mapIndexed { i, t -> t to cell(i, low + title) }
    override fun onDraw(c: Canvas) {
        head.color = theme.textDim; c.drawText(str(S.tools_title), left0 + dp(8f), head.baseline(title / 2), head); c.drawText(str(S.tools_more), left0 + dp(8f), head.baseline(low + title / 2), head)
        for ((t, r) in places()) if (t !== held || !moved) draw(c, t, r, 1f) else { fill.color = theme.card; fill.alpha = 90; c.drawRoundRect(r.left + dp(3f), r.top + dp(3f), r.right - dp(3f), r.bottom - dp(3f), dp(12f), dp(12f), fill) }
        held?.takeIf { moved }?.let { draw(c, it, RectF(x - cw / 2, y - ch / 2, x + cw / 2, y + ch / 2), 1.12f) }
    }
    private fun draw(c: Canvas, t: StripView.Tool, r: RectF, s: Float) {
        c.save(); c.scale(s, s, r.centerX(), r.centerY()); val g = dp(3f); fill.color = if (s > 1f) theme.chip else theme.card; c.drawRoundRect(r.left + g, r.top + g, r.right - g, r.bottom - g, dp(12f), dp(12f), fill); val say = ch > dp(44f)
        strip.draw(c, t, r.centerX(), if (say) r.top + ch * .4f else r.centerY(), dp(21f), theme.text, theme.textDim); if (say) { p.color = theme.textDim; p.textSize = dp(11f); c.drawText(p.fit(str(t.label), cw - g * 2 - dp(4f)), r.centerX(), p.baseline(r.bottom - ch * .23f), p) }
        if (t != StripView.Tool.MODES && s == 1f) Icons.draw(c, context, if (t in on) R.drawable.ic_close else R.drawable.ic_add, theme.textDim, r.right - dp(10f), r.top + dp(10f), dp(10f)); c.restore()
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        x = e.x; y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { held = places().firstOrNull { it.second.contains(x, y) }?.first; moved = false; told = false; x0 = x; y0 = y; if (held != null && Prefs.haptic > 0) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP) }
            MotionEvent.ACTION_MOVE -> { val t = held ?: return true; if (!moved && kotlin.math.hypot(x - x0, y - y0) > dp(8f)) moved = true; if (moved) carry(t) }
            MotionEvent.ACTION_UP -> { val t = held; held = null; if (t != null && !moved) { if (t !in on) add(t, on.size) else if (t != StripView.Tool.MODES) keep(on - t) }; moved = false; invalidate() }
            MotionEvent.ACTION_CANCEL -> { held = null; moved = false; invalidate() }
        }
        return true
    }
    private fun carry(t: StripView.Tool) { if (y > low + title / 2) { if (t != StripView.Tool.MODES) keep(on - t) } else add(t, ((x - left0) / cw).toInt()); invalidate() }
    private fun add(t: StripView.Tool, at: Int) { val l = on - t; if (l.size >= StripView.Tool.MOST) { if (!told) { told = true; full() }; return }; keep(l.take(at.coerceIn(0, l.size)) + t + l.drop(at.coerceIn(0, l.size))) }
}

/** Keys to put into empty space, drawn the way they will look. */
@SuppressLint("ViewConstructor")
class KeyPicker(ctx: Context, t: Theme, private val paint: (Canvas, Key, RectF) -> Unit) : RowList(ctx, t) {
    private var groups: List<Pair<String, List<Key>>> = emptyList(); private var pick: (Key) -> Unit = {}; private var cols = 6; private val lines = ArrayList<Any>(); private val p = textPaint(dp(12.5f), medium, Paint.Align.LEFT)
    fun set(g: List<Pair<String, List<Key>>>, f: (Key) -> Unit) { groups = g; pick = f; reload() }
    override fun arrange(w: Int) { cols = maxOf(5, w / dp(64)); lines.clear(); for ((t, k) in groups) { lines += t; lines.addAll(k.chunked(cols)) } }
    override fun rows() = lines.size
    override fun rowHeight(i: Int) = dp(if (lines[i] is String) 30 else 52)
    @Suppress("UNCHECKED_CAST") private fun keys(i: Int) = lines[i] as? List<Key> ?: emptyList()
    private fun cell(k: Int): RectF { val m = dp(10f); val w = (width - m * 2) / cols; return RectF(m + w * k, 0f, m + w * (k + 1), dp(52f)) }
    override fun drawRow(c: Canvas, i: Int, w: Int) { val s = lines[i]; if (s is String) { p.color = theme.textDim; c.drawText(s, dp(14f), p.baseline(dp(17f)), p) } else for ((k, x) in keys(i).withIndex()) paint(c, x, cell(k)) }
    private fun at(x: Float) = ((x - dp(10f)) / ((width - dp(20f)) / cols)).toInt()
    override fun hot(i: Int, x: Float, y: Float): RectF? = if (at(x) in keys(i).indices) cell(at(x)).apply { inset(dp(3f), dp(5f)) } else null
    override fun onTap(i: Int, x: Float, y: Float) { keys(i).getOrNull(at(x))?.let(pick) }
}
