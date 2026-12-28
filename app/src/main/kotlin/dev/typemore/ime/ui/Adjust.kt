package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.Mode
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.layout.Area
import dev.typemore.ime.layout.Arch
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Bend
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Circle
import dev.typemore.ime.layout.Edge
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.str
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Lies over the real keyboard while its owner rearranges it. Everything is changed by dragging the thing itself: the
 * edges of the key area, the corner of a key for the space between keys, the corner of a letter for its size, and keys into the empty space or back out of it.
 * What is on the screen is always the result, and every change can be undone. The rows of a split keyboard bend when their inner end is pulled down, or
 * along the arcs that its owner draws with both thumbs.
 */
@SuppressLint("ViewConstructor")
class Adjust(ctx: Context, var theme: Theme, private val stage: Stage, private val host: Host) : View(ctx) {
    interface Host {
        /** Show [a] now; [keep] it once the finger is up. */
        fun arranged(a: Arrange, keep: Boolean); fun startingArrange(): Arrange; fun asExtra(k: Key): Key; /** [wide]: there is room for one of [K.WIDGETS]. */ fun pickKey(wide: Boolean = false, then: (Key) -> Unit); /** Opens the editor at one of the keys of the layout. */ fun editKey(k: Key); fun adjusted()
        /** Changes to mode [m] on this screen, and says which screen that is. */
        fun shape(m: Int): String
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.8f) }; private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val dashes = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
    private val label = textPaint(dp(14f), medium); private val note = TextPaint(textPaint(dp(12.5f), align = Paint.Align.LEFT))
    /** What to go back to: another mode, or in that mode another arrangement. */
    private class Step(val mode: Int, val a: Arrange?)
    private val undo = ArrayList<Step>(); /** The number of an extra key in [Arrange.keys]. */ private var sel = -1; private var hint = ""; /** One of the layout's own keys that was tapped. */ private var own: Key? = null

    // ---- places. "Dp" is the arrangement's own space: x counts from the edge the hand is on.
    private val a get() = stage.arrange!!; private val s get() = stage.screen
    private fun toDp(x: Float, y: Float): Pair<Float, Float> { val u = (x - stage.keysX) / density; return (if (s.mirror) a.width(s) - u else u) to (y - stage.keysY) / density }
    private fun toView(r: Area): RectF { val x = if (s.mirror) a.width(s) - r.r else r.l; val l = stage.keysX + x * density; val t = stage.keysY + r.t * density; return RectF(l, t, l + r.w * density, t + r.h * density) }
    private val barTop get() = stage.keysY - dp(46f)

    private class Grip(val edge: Edge, /** Which way growing goes. */ val dir: Int, val r: RectF, val upright: Boolean) { val x get() = if (upright) (if (dir < 0) r.left else r.right) else r.centerX(); val y get() = if (!upright) (if (dir < 0) r.top else r.bottom) else r.centerY() }
    private fun grips(): List<Grip> { val f = a.frames(s).map(::toView); val out = ArrayList<Grip>(); val m = s.mirror
        for ((i, r) in f.withIndex()) { out += Grip(Edge.TOP, -1, r, false); out += Grip(Edge.BOTTOM, 1, r, false)
            if (s.split) { out += Grip(if (i == 0) Edge.OUTER else Edge.INNER, -1, r, true); out += Grip(if (i == 0) Edge.INNER else Edge.OUTER, 1, r, true) }
            else if (s.hand) { out += Grip(if (m) Edge.INNER else Edge.OUTER, -1, r, true); out += Grip(if (m) Edge.OUTER else Edge.INNER, 1, r, true) }
            else { if (!s.float) out += Grip(Edge.OUTER, -1, r, true); out += Grip(Edge.OUTER, 1, r, true) } }
        return out }
    /** The key whose corner sets the space between keys. */
    private fun sample(): Cell? { val g = stage.keyboard.geometry ?: return null; val f = toView(a.frames(s)[0]); val x = f.centerX() - stage.keysX; val y = f.top + f.height() * .4f - stage.keysY; return g.cells.filter { !it.extra && it.key.code == K.TEXT }.minByOrNull { hypot(it.x - x, it.y - y) } }
    private fun corner(): Pair<Float, Float>? { val c = sample() ?: return null; val r = stage.keyboard.face(c).apply { offset(stage.keysX, stage.keysY) }; return turned(c, r.right, r.bottom) }
    /** Where a point of [c], given as if the key were upright, is on the slanted key. */
    private fun turned(c: Cell, x: Float, y: Float): Pair<Float, Float> { val ox = stage.keysX + c.x; val oy = stage.keysY + c.y; val a = Math.toRadians(c.rot.toDouble()).toFloat(); return ox + (x - ox) * cos(a) - (y - oy) * sin(a) to oy + (x - ox) * sin(a) + (y - oy) * cos(a) }
    private fun outline(c: Canvas, k: Cell, r: RectF, round: Float) { c.save(); c.rotate(k.rot, stage.keysX + k.x, stage.keysY + k.y); c.drawRoundRect(r, round, round, line); c.restore(); val (x, y) = turned(k, r.right, r.bottom); knob(c, x, y) }

    /** The letter whose corner sets the size of all characters: well away from the key above. */
    private fun spelled(): Cell? { val g = stage.keyboard.geometry ?: return null; val f = toView(a.frames(s).last()); val x = f.left + f.width() * (if (s.split) .3f else .22f) - stage.keysX; val y = f.top + f.height() * .4f - stage.keysY; val o = sample()
        return g.cells.filter { !it.extra && it !== o && stage.keyboard.ink(it) != null }.minByOrNull { hypot(it.x - x, it.y - y) } }
    private fun frame(c: Cell) = stage.keyboard.ink(c)!!.apply { inset(-dp(3.5f), -dp(3.5f)); offset(stage.keysX, stage.keysY) }

    /** The upper edge of the keys on one half from its outer end, 0, to its inner one, 1, in dp. */
    private fun crest(i: Int, t: Float): Pair<Float, Float> { val f = a.frames(s)[i]; val x = if (i == 0) f.l + f.w * t else f.r - f.w * t; val h = a.arches(s)?.get(i) ?: return x to 0f; h.place(x, 0f); return h.x to h.y }
    /** Pulls the inner end of the rows down. */
    private fun bow(i: Int): Pair<Float, Float> { val (x, y) = crest(i, 1f); return stage.keysX + x * density to stage.keysY + y * density }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        val z = a.zones(s); val placed = a.placed(s); val carrying = act == Act.CARRY
        // empty space: this is where keys can go
        for ((i, r) in z.withIndex()) { if (r.w < Arrange.MIN || r.h < Arrange.MIN) continue; val v = toView(r).apply { inset(dp(3f), dp(3f)) }
            if (carrying) { fill.color = theme.accent; fill.alpha = if (i == over) 60 else 26; c.drawRoundRect(v, dp(12f), dp(12f), fill) }
            else if (!sweeping && r.w >= 40f && r.h >= 40f) spot(r, placed.map { it.area })?.let { p -> val q = toView(p); fill.color = theme.text; fill.alpha = 26; c.drawCircle(q.centerX(), q.centerY(), dp(15f), fill); Icons.draw(c, context, R.drawable.ic_add, theme.textDim, q.centerX(), q.centerY(), dp(20f)) } }
        line.color = theme.link; line.pathEffect = null; for (f in a.frames(s)) c.drawRoundRect(toView(f), dp(12f), dp(12f), line)
        for (p in placed) { line.color = if (p.i == sel) theme.link else theme.textDim; line.pathEffect = if (p.i == sel) null else dashes; val v = toView(p.area); v.inset(dp(1.5f), dp(2f)); c.drawRoundRect(v, dp(10f), dp(10f), line) }; line.pathEffect = null
        if (s.split) for (i in 0..1) arc(c, i)
        if (sweeping) { guides(c); bar(c); return }
        for (g in grips()) { val on = act == Act.EDGE && grip?.edge == g.edge; val w = dp(if (g.upright) 7f else 40f) / 2; val h = dp(if (g.upright) 40f else 7f) / 2; val o = dp(2f); fill.color = theme.bg; c.drawRoundRect(g.x - w - o, g.y - h - o, g.x + w + o, g.y + h + o, dp(6f), dp(6f), fill); fill.color = if (on) theme.text else theme.link; c.drawRoundRect(g.x - w, g.y - h, g.x + w, g.y + h, dp(4f), dp(4f), fill) }
        sample()?.let { k -> val r = stage.keyboard.face(k); r.offset(stage.keysX, stage.keysY); line.color = theme.link; outline(c, k, r, dp(8f)) }
        spelled()?.let { k -> val r = frame(k); line.color = theme.link; line.strokeWidth = dp(1.2f); outline(c, k, r, dp(3f)); line.strokeWidth = dp(1.8f) }
        placed.firstOrNull { it.i == sel && !carrying }?.let { q -> val v = toView(q.area); fill.color = theme.danger; val (bx, by) = badge(v); c.drawCircle(bx, by, dp(11f), fill); Icons.draw(c, context, R.drawable.ic_close, -1, bx, by, dp(15f)); val (kx, ky) = pull(v); knob(c, kx, ky) }
        own?.let { k -> for (q in stage.keyboard.geometry?.cells.orEmpty()) if (q.key === k) { val r = stage.keyboard.face(q); r.offset(stage.keysX, stage.keysY); line.color = theme.link; line.strokeWidth = dp(2.6f); c.save(); c.rotate(q.rot, stage.keysX + q.x, stage.keysY + q.y); c.drawRoundRect(r, dp(8f), dp(8f), line); c.restore(); line.strokeWidth = dp(1.8f) } }
        if (carrying) { line.color = theme.link; val f = toView(Area(0f, 0f, a.width(s), a.height(s))); guideX?.let { val x = toView(Area(it, 0f, it, 0f)).left; c.drawLine(x, f.top, x, f.bottom, line) }; guideY?.let { val y = toView(Area(0f, it, 0f, it)).top; c.drawLine(f.left, y, f.right, y, line) }
            if (over < 0) loose?.let { v -> stage.keyboard.paint(c, carried!!, v); line.color = if (from >= 0) theme.danger else theme.link; val o = RectF(v); o.inset(dp(1.5f), dp(3f)); c.drawRoundRect(o, dp(9f), dp(9f), line) } }
        bar(c); if (s.split) for (i in 0..1) { val (x, y) = bow(i); knob(c, x, y) }
        if (value.isNotEmpty()) { val w = label.measureText(value) + dp(24f); val letters = act == Act.FONT /* right above the finger it would hide them */; val x = (if (letters) stage.keysX + a.width(s) * density / 2 else lx).coerceIn(w / 2 + dp(4f), maxOf(w / 2 + dp(4f), width - w / 2 - dp(4f))); val y = maxOf(if (letters) barTop + dp(22f) else ly - dp(58f), dp(20f)); fill.color = theme.text; c.drawRoundRect(x - w / 2, y - dp(16f), x + w / 2, y + dp(16f), dp(16f), dp(16f), fill); label.color = theme.bg; c.drawText(value, x, label.baseline(y), label) }
    }
    private val path = Path()
    private fun arc(c: Canvas, i: Int) { if ((if (i == 0) a.left else a.right).flat) return; path.rewind(); for (k in 0..ARC) { val (x, y) = crest(i, k / ARC.toFloat()); val vx = stage.keysX + x * density; val vy = stage.keysY + y * density; if (k == 0) path.moveTo(vx, vy) else path.lineTo(vx, vy) }; line.color = theme.link; c.drawPath(path, line) }
    private fun knob(c: Canvas, x: Float, y: Float) { fill.color = theme.bg; c.drawCircle(x, y, dp(9f), fill); fill.color = theme.link; c.drawCircle(x, y, dp(7f), fill) }
    private fun badge(v: RectF) = v.right.coerceAtMost(width - dp(12f)) to v.top.coerceAtLeast(dp(12f))
    /** Extra keys grow towards the middle of the screen. */
    private fun pull(v: RectF) = (if (s.mirror) v.left.coerceAtLeast(dp(11f)) else v.right.coerceAtMost(width - dp(11f))) to v.bottom.coerceAtMost(height - dp(11f))
    /** The largest stretch of [z] without keys. */
    private fun spot(z: Area, taken: List<Area>): Area? { val tall = z.h > z.w; val cuts = taken.filter { it.common(z) > 0f }.map { if (tall) it.t to it.b else it.l to it.r }.sortedBy { it.first }; var at = if (tall) z.t else z.l; val end = if (tall) z.b else z.r; var best = 0f to 0f
        for ((p, q) in cuts + (end to end)) { if (p - at > best.second - best.first) best = at to p; at = maxOf(at, q) }; return if (best.second - best.first < 40f) null else if (tall) Area(z.l, best.first, z.r, best.second) else Area(best.first, z.t, best.second, z.b) }

    private class Btn(val text: String, val on: Boolean, val main: Boolean, /** One of the modes to choose from. */ val part: Boolean = false, val run: () -> Unit) { var l = 0f; var r = 0f; var cy = 0f; fun has(x: Float, y: Float, reach: Float) = x >= l && x < r && abs(y - cy) < reach }
    private fun buttons(): List<Btn> { val cy = barTop + dp(23f)
        val b = if (sweeping) listOf(Btn(str(S.look_undo), undo.isNotEmpty(), false) { back() }, Btn(str(S.arr_straight), !a.left.flat || !a.right.flat, false) { level() }) else if (sel >= 0) listOf(Btn(str(S.arr_swap), true, false) { swap() }) else if (own != null) listOf(Btn(str(S.arr_edit), true, false) { own?.let(host::editKey) })
            else listOf(Btn(str(S.look_undo), undo.isNotEmpty(), false) { back() }, Btn(str(S.arr_reset), true, false) { fresh() }) + if (s.split) listOf(Btn(str(S.arr_arcs), true, false) { sweep(true) }) else emptyList()
        var x = stage.keysX + dp(8f); for (q in b) { q.l = x; q.r = x + label.measureText(q.text) + dp(24f); x = q.r + dp(6f) }; val e = if (sweeping) Btn(str(S.arr_drawn), true, true) { sweep(false) } else Btn(str(S.done), true, true) { host.adjusted() }; e.r = minOf(width.toFloat(), stage.keysX + a.width(s) * density) - dp(8f); e.l = e.r - label.measureText(e.text) - dp(32f); for (q in b + e) q.cy = cy; if (sweeping) return b + e
        // The modes are in the middle of the bar, or above it where that is too short.
        val m = MODES.map { (n, k) -> val on = s.mode == k || k == Mode.LEFT && s.hand; Btn(str(n), true, on, true) { if (!on) shape(if (k == Mode.LEFT) Prefs.lastHand else k) else if (s.hand) shape(if (s.mirror) Mode.LEFT else Mode.RIGHT) } }
        val each = m.maxOf { label.measureText(it.text) } + dp(22f); val all = each * m.size; val gap = dp(10f); val room = e.l - x - gap >= all; val mid = stage.keysX + a.width(s) * density / 2; var p = (mid - all / 2).let { if (room) it.coerceIn(x, e.l - gap - all) else it }
        for (q in m) { q.l = p; q.r = p + each; q.cy = if (room) cy else cy - dp(44f); p += each }; return b + m + e }
    private fun bar(c: Canvas) {
        val t = barTop; val cy = t + dp(23f); fill.color = theme.bg; c.drawRect(stage.keysX, t, stage.keysX + a.width(s) * density, t + dp(44f), fill); val b = buttons(); val m = b.filter { it.part }
        if (m.isNotEmpty()) { val y = m[0].cy; val o = dp(3f); if (y < t) { fill.color = theme.bg; c.drawRoundRect(m[0].l - o, y - dp(19f), m.last().r + o, y + dp(19f), dp(19f), dp(19f), fill) }; fill.color = theme.chip; c.drawRoundRect(m[0].l, y - dp(16f), m.last().r, y + dp(16f), dp(16f), dp(16f), fill) }
        for (q in b) { val cy = q.cy; if (q.part && !q.main) { label.color = theme.text; c.drawText(q.text, (q.l + q.r) / 2, label.baseline(cy), label); continue }
             fill.color = if (q.main) theme.accent else theme.chip; if (!q.on) fill.alpha = 90; c.drawRoundRect(q.l, cy - dp(16f), q.r, cy + dp(16f), dp(16f), dp(16f), fill); label.color = if (q.main) theme.onAccent else theme.text; if (!q.on) label.alpha = 90; c.drawText(q.text, (q.l + q.r) / 2, label.baseline(cy), label) }
        // Said once above the keyboard, where there is room for a whole sentence.
        val say = hint.ifEmpty { str(if (sweeping) S.arr_sweep else S.arr_tip) }; note.color = theme.text; val room = (width - dp(40f)).toInt(); if (room <= 0) return
        val text = StaticLayout.Builder.obtain(say, 0, say.length, note, room).setAlignment(Layout.Alignment.ALIGN_CENTER).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).build()
        val w = (0 until text.lineCount).maxOf(text::getLineWidth) + dp(24f); val x = (stage.keysX + a.width(s) * density / 2).coerceIn(w / 2 + dp(4f), width - w / 2 - dp(4f)); val low = (if (m.isNotEmpty()) minOf(t, m[0].cy - dp(20f)) else t) - dp(6f); val top = low - text.height - dp(12f)
        fill.color = theme.bg; c.drawRoundRect(x - w / 2, top, x + w / 2, low, dp(14f), dp(14f), fill); c.save(); c.translate(x - room / 2f, top + dp(6f)); text.draw(c); c.restore()
    }

    // ---------------------------------------------------------------- what the buttons do

    private fun commit(from: Arrange) { if (a !== from) { did(Step(s.mode, from)); host.arranged(a, true) } }
    private fun did(p: Step) { undo += p; if (undo.size > 50) undo.removeAt(0) }
    private fun back() { if (undo.isEmpty()) return; sel = -1; val p = undo.removeAt(undo.size - 1); drawn.fill(null); if (p.mode != s.mode) host.shape(p.mode); p.a?.let { host.arranged(it, true) }; if (!s.split) sweeping = false }
    private fun shape(m: Int) { val was = s.mode; sel = -1; val on = host.shape(m); did(Step(was, null)); hint = str(S.arr_mode, on, Mode.names[m]); invalidate() }
    private fun level() { val b = a; drawn.fill(null); val n = b.bent(Bend.NONE, Bend.NONE, s); if (n == null) hint = str(S.arr_blocked) else { host.arranged(n, false); commit(b) } }
    private fun fresh() { val b = a; host.arranged(host.startingArrange(), false); commit(b) }
    private fun swap() { val i = sel; val b = a; val e = b.keys(s).getOrNull(i) ?: return; host.pickKey(e.key.wide) { k -> val x = b.keys(s).toMutableList(); x[i] = dev.typemore.ime.layout.Extra(k, e.x, e.y, e.w, e.h); host.arranged(b.copy(extras = x), false); commit(b) } }
    /** Puts [k] near [x], [y] in empty space. */
    private fun add(k: Key, x: Float, y: Float) { val b = a; val z = b.zones(s).firstOrNull { it.has(x, y) } ?: return; val others = b.placed(s).map { it.area }; val q = if (k.wide) spot(z, others) else null; val (w, h) = if (q != null) minOf(q.w, if (k.code == K.PAD_CLIP) 320f else 270f) to minOf(q.h, a.keysH(s)) else size(k); val cx = q?.cx ?: x; val cy = q?.cy ?: y
        val p = if (k.wide && (w < Arrange.WIDGET || h < Arrange.WIDGET)) null else b.place(Area(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), z, s, others); if (p == null) { hint = str(S.arr_full); invalidate(); return }
        host.arranged(b.copy(extras = b.keys(s) + b.extra(k, p.area, s)), false); sel = a.keys(s).size - 1; commit(b) }
    private fun size(k: Key): Pair<Float, Float> { val f = a.frames(s)[0]; val u = f.w / (if (s.split) 5f else 10f); return (if (k.code == K.SPACE) u * 1.8f else if (k.flick.size >= 4 && !k.nine) u * 1.3f else u) to a.row }

    // ---------------------------------------------------------------- drawing arcs with the thumbs

    /** The arc one finger draws, in px of this view. */
    private class Sweep(val id: Int, val half: Int) { var p = FloatArray(256); var n = 0; fun add(x: Float, y: Float) { if (n * 2 == p.size) p = p.copyOf(n * 4); p[n * 2] = x; p[n * 2 + 1] = y; n++ } }
    private var sweeping = false; private val sweeps = ArrayList<Sweep>(2); /** The last one on each half. */ private val drawn = arrayOfNulls<Sweep>(2)
    private fun sweep(on: Boolean) { sweeping = on; sel = -1; sweeps.clear(); drawn.fill(null); hint = ""; invalidate() }
    private fun sweeps(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { val i = e.actionIndex; val half = if (e.getX(i) < stage.keysX + a.width(s) * density / 2) 0 else 1; if (sweeps.none { it.half == half }) { hint = ""; drawn[half] = Sweep(e.getPointerId(i), half).also { it.add(e.getX(i), e.getY(i)); sweeps += it } } }
            MotionEvent.ACTION_MOVE -> for (q in sweeps) { val i = e.findPointerIndex(q.id); if (i < 0) continue; for (h in 0 until e.historySize) q.add(e.getHistoricalX(i, h), e.getHistoricalY(i, h)); q.add(e.getX(i), e.getY(i)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> { val id = e.getPointerId(e.actionIndex); sweeps.firstOrNull { it.id == id }?.let { sweeps -= it; follow(it) } }
            MotionEvent.ACTION_CANCEL -> { sweeps.clear(); drawn.fill(null) }
        }
        invalidate()
    }
    /** Bends one half along the arc that was drawn on it. */
    private fun follow(q: Sweep) {
        var len = 0f; for (i in 1 until q.n) len += hypot(q.p[i * 2] - q.p[i * 2 - 2], q.p[i * 2 + 1] - q.p[i * 2 - 1]); if (len < dp(70f)) { drawn[q.half] = null; hint = str(S.arr_short); return }
        val dps = FloatArray(q.n * 2) { if (it % 2 == 0) (q.p[it] - stage.keysX) / density else (q.p[it] - stage.keysY) / density }
        val m = q.half == 1; val f = a.frames(s)[q.half]; val c = Circle.through(dps, q.n); val b = if (c == null || c.r > STRAIGHT) Bend.NONE else {
            // The joint is below the arc and towards the edge of the screen, or it was no thumb.
            val x = dps[q.n / 2 * 2] - c.x; val at = Bend.degrees(atan2(if (m) -x else x, c.y - dps[q.n / 2 * 2 + 1])); if (at !in -40f..120f) { hint = str(S.arr_wrong); return }
            Bend.around(c, if (m) f.r else f.l, if (m) f.l else f.r, a.keysH(s) - a.flatH(s) / 2, m) }
        val was = a; val n = if (m) was.bent(was.left, b, s) else was.bent(b, was.right, s); if (n == null) { hint = str(S.arr_blocked); return }
        host.arranged(n, false); commit(was); tick(); val got = if (m) n.right else n.left; hint = if (got.flat) str(S.arr_flat) else str(S.arr_again, listOf(S.arr_left to n.left, S.arr_right to n.right).filter { !it.second.flat }.joinToString(str(S.sep_part)) { (w, v) -> "${str(w)} ${Math.round(v.turn)}°" })
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    /** What was drawn; where nothing was yet, about what is meant. */
    private fun guides(c: Canvas) {
        val h = a.flatH(s); val low = a.keysH(s)
        for ((i, f) in a.frames(s).withIndex()) { val q = drawn[i]; path.rewind(); ink.color = theme.link
            if (q != null) { if (q.n < 2) continue; path.moveTo(q.p[0], q.p[1]); for (k in 1 until q.n) path.lineTo(q.p[k * 2], q.p[k * 2 + 1]); ink.strokeWidth = dp(6f); ink.alpha = 190; ink.pathEffect = null }
            else { for (k in 0..ARC) { val t = Math.toRadians(5.0 + 80.0 * k / ARC); val x = f.w * (.3f + .62f * sin(t).toFloat()); val r = toView(Area(if (i == 0) f.l + x else f.r - x, low - h * .08f - h * .84f * cos(t).toFloat(), 0f, 0f)); if (k == 0) path.moveTo(r.left, r.top) else path.lineTo(r.left, r.top) }; ink.strokeWidth = dp(5f); ink.alpha = 120; ink.pathEffect = dots }
            c.drawPath(path, ink) }
    }
    private val dots = DashPathEffect(floatArrayOf(dp(1f), dp(11f)), 0f)

    // ---------------------------------------------------------------- touch

    private enum class Act { NONE, BUTTON, BEND, EDGE, SPACING, FONT, SIZE, CARRY, EMPTY }
    private var act = Act.NONE; private var x0 = 0f; private var y0 = 0f; private var lx = 0f; private var ly = 0f; private var start: Arrange? = null; private var moved = false; private var value = ""
    private var grip: Grip? = null; private var press: Btn? = null; private var pad0 = 0f to 0f; private var stuck = false; private var half = 0
    // A key in the hand: a copy of one on the keyboard ([from] < 0) or an extra one.
    private var carried: Key? = null; private var tapped: Key? = null; private var from = -1; private var rest: Arrange? = null; private var cw = 0f; private var ch = 0f; private var gx = 0f; private var gy = 0f; private var over = -1; private var loose: RectF? = null; private var guideX: Float? = null; private var guideY: Float? = null
    private fun tick() { performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (sweeping && act == Act.NONE && !(e.actionMasked == MotionEvent.ACTION_DOWN && e.y >= barTop && buttons().any { it.has(e.x, e.y, dp(23f)) })) { sweeps(e); return true }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; lx = e.x; ly = e.y; moved = false; start = a; stuck = false; hint = ""; act = grab(e.x, e.y); if (act != Act.BUTTON && act != Act.CARRY || act == Act.CARRY && from >= 0) own = null; if (act != Act.NONE) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }
            MotionEvent.ACTION_MOVE -> { lx = e.x; ly = e.y; if (!moved && hypot(e.x - x0, e.y - y0) > dp(6f)) moved = true; if (moved) { if (act == Act.CARRY) own = null; move(e.x, e.y) }; invalidate() }
            MotionEvent.ACTION_UP -> { lx = e.x; ly = e.y; up(e.x, e.y); act = Act.NONE; value = ""; carried = null; guideX = null; guideY = null; over = -1; loose = null; invalidate() }
            MotionEvent.ACTION_CANCEL -> { start?.let { if (it !== a) host.arranged(it, false) }; act = Act.NONE; value = ""; carried = null; over = -1; loose = null; guideX = null; guideY = null; invalidate() }
        }
        return true
    }

    private fun grab(x: Float, y: Float): Act {
        fun near(p: Pair<Float, Float>, r: Float) = hypot(p.first - x, p.second - y) < dp(r)
        val placed = a.placed(s); placed.firstOrNull { it.i == sel }?.let { q -> val v = toView(q.area); if (near(badge(v), 18f)) { val b = a; val i = sel; sel = -1; press = Btn("", true, false) { host.arranged(b.copy(extras = b.keys(s).filterIndexed { j, _ -> j != i }), false); commit(b) }.apply { l = x - dp(24f); r = x + dp(24f) }; return Act.BUTTON }; if (near(pull(v), 20f)) return Act.SIZE }
        buttons().firstOrNull { it.part && it.cy < barTop && it.has(x, y, dp(20f)) }?.let { press = it; return Act.BUTTON }
        if (s.split) for (i in 0..1) if (near(bow(i), 20f) && y > stage.keysY - dp(10f)) { half = i; return Act.BEND }
        val gs = grips(); val g = gs.minBy { hypot(it.x - x, it.y - y) }
        if (y >= barTop && y < stage.keysY - (if (abs(g.x - x) < dp(30f)) dp(10f) else 0f)) { press = buttons().firstOrNull { x >= it.l && x < it.r }; return if (press != null) Act.BUTTON else Act.NONE }
        corner()?.let { if (near(it, 16f)) { pad0 = a.padX to a.padY; return Act.SPACING } }
        spelled()?.let { val r = frame(it); if (near(turned(it, r.right, r.bottom), 16f)) return Act.FONT }
        if (near(g.x to g.y, 24f)) { grip = g; return Act.EDGE }
        val (u, v) = toDp(x, y); val q = placed.firstOrNull { it.area.has(u, v) }
        if (q != null) { val r = q.area; take(q.key, q.i, r.w, r.h, u - r.cx, v - r.cy); return Act.CARRY }
        gs.firstOrNull { if (it.upright) abs(it.x - x) < dp(9f) && y > it.r.top && y < it.r.bottom else abs(it.y - y) < dp(9f) && x > it.r.left && x < it.r.right }?.let { grip = it; return Act.EDGE }
        val c = stage.keyboard.geometry?.cells?.firstOrNull { !it.extra && it.key.code != K.HOLE && it.key.code != K.SIDE && it.dist(x - stage.keysX, y - stage.keysY) == 0f }
        if (c != null) { tapped = c.key; take(host.asExtra(c.key), -1, minOf(c.w / density, a.row * 1.7f), a.row, 0f, 0f); return Act.CARRY }
        return if (a.zones(s).any { it.has(u, v) && it.w >= Arrange.MIN && it.h >= Arrange.MIN }) Act.EMPTY else Act.NONE
    }
    private fun take(k: Key, i: Int, w: Float, h: Float, dx: Float, dy: Float) { carried = k; from = i; cw = w; ch = h; gx = dx; gy = dy; over = -1; loose = null; rest = if (i < 0) a else a.copy(extras = a.keys(s).filterIndexed { j, _ -> j != i }) }

    private fun move(x: Float, y: Float) {
        val b = start ?: return
        when (act) {
            Act.EDGE -> { val g = grip!!; val d = g.dir * (if (g.upright) x - x0 else y - y0) / density; val n = b.drag(g.edge, d, s); if (n == null) { if (!stuck) { stuck = true; tick(); hint = str(S.arr_blocked) } } else { stuck = false; hint = ""; host.arranged(n, false) }
                value = when (g.edge) { Edge.TOP -> str(S.arr_row, a.row.show()); Edge.BOTTOM -> str(S.arr_below, a.chin.show()); Edge.OUTER -> if (s.float) str(S.arr_wide, a.wide.show()) else str(if (s.hand) S.arr_edge else S.arr_sides, a.side.show()); Edge.INNER -> if (s.split) str(S.arr_middle, a.gap.show()) else str(S.arr_board, (a.wide - a.side).show()) } }
            // About as far as the finger goes, the inner end comes down beside the outer one.
            Act.BEND -> { val d = (y - y0) / density / (b.frames(s)[half].w * .29f) * Bend.MOST; val n = b.bent(b.left.more(d), b.right.more(d), s); if (n == null) { if (!stuck) { stuck = true; tick(); hint = str(S.arr_blocked) } } else { if (stuck) hint = ""; stuck = false; host.arranged(n, false) }; val v = if (half == 0) a.left else a.right; value = if (v.flat) str(S.arr_flat_now) else str(S.arr_bend, Math.round(v.turn)) }
            Act.SPACING -> { val c = sample(); val dx = c?.across(x - x0, y - y0) ?: (x - x0); val dy = c?.down(x - x0, y - y0) ?: (y - y0); host.arranged(b.spaced(pad0.first - dx / density, pad0.second - dy / density, (c?.dw ?: dp(40f)) / density), false); value = str(S.arr_gaps, (a.padX * 2).show(), (a.padY * 2).show()) }
            // A letter is small and a finger is not: the corner moves less than the finger does.
            Act.FONT -> { val n = b.lettered(b.font + (x - x0 + y - y0) / density / 140f); if (n.font != a.font) { tick(); host.arranged(n, false) }; value = str(S.arr_font, Math.round(a.font * 100)) }
            Act.SIZE -> { val p = b.placed(s); val r = p.firstOrNull { it.i == sel }?.area ?: return; val z = b.zones(s).maxByOrNull { it.common(r) }!!; val (u, v) = toDp(x, y); val n = b.resize(r, u, v, z, s, p.filter { it.i != sel }.map { it.area }, Arrange.least(b.keys(s)[sel].key)); if (n != null) { val k = b.keys(s).toMutableList(); k[sel] = b.extra(k[sel].key, n, s); host.arranged(b.copy(extras = k), false); value = "${n.w.show()} × ${n.h.show()}" } }
            Act.CARRY -> { val r = rest!!; val (u, v) = toDp(x, y); val cx = u - gx; val cy = v - gy; val z = r.zones(s); val i = z.indices.firstOrNull { z[it].has(u, v) && z[it].w >= Arrange.least(carried!!) && z[it].h >= Arrange.least(carried!!) } ?: -1
                val p = if (i < 0) null else r.place(Area(cx - cw / 2, cy - ch / 2, cx + cw / 2, cy + ch / 2), z[i], s, r.placed(s).map { it.area }); val was = over; over = if (p == null) -1 else i
                if (p != null) { if (was < 0 || p.gx != null && p.gx != guideX || p.gy != null && p.gy != guideY) tick(); guideX = p.gx; guideY = p.gy; sel = r.keys(s).size; host.arranged(r.copy(extras = r.keys(s) + r.extra(carried!!, p.area, s)), false); hint = "" }
                else { guideX = null; guideY = null; sel = -1; if (r !== a) host.arranged(r, false); val w = cw * density / 2; val h = ch * density / 2; val ox = (if (s.mirror) gx else -gx) * density; loose = RectF(x + ox - w, y - gy * density - h, x + ox + w, y - gy * density + h); hint = if (i >= 0) str(S.arr_not_here) else if (from >= 0) str(S.arr_let_go) else str(S.arr_to_space) } }
            else -> {}
        }
    }

    private fun up(x: Float, y: Float) {
        val b = start ?: return; val (u, v) = toDp(x, y)
        when (act) {
            Act.BUTTON -> press?.let { if (it.on && x >= it.l && x < it.r) it.run() }
            Act.EDGE, Act.BEND, Act.SPACING, Act.FONT, Act.SIZE -> { hint = ""; commit(b) }
            Act.CARRY -> if (!moved) { if (from >= 0) sel = if (sel == from) -1 else from else { sel = -1; own = if (own === tapped) null else tapped; hint = str(S.arr_hold) } }
                else if (over >= 0) commit(b) else if (from >= 0 && b.zones(s).none { it.has(u, v) }) { hint = ""; commit(b) } else { hint = ""; host.arranged(b, false) }
            Act.EMPTY -> { sel = -1; if (!moved) host.pickKey(a.zones(s).firstOrNull { it.has(u, v) }?.let { z -> spot(z, a.placed(s).map { it.area }) }?.let { it.w >= Arrange.WIDGET && it.h >= Arrange.WIDGET } == true) { add(it, u, v) } }
            else -> sel = -1
        }
    }
    private fun Float.show() = if (abs(this - Math.round(this)) < .05f) Math.round(this).toString() else "%.1f".format(java.util.Locale.ROOT, this)
    private companion object { val MODES = listOf(S.mode_full to Mode.FULL, S.arr_split to Mode.SPLIT, S.arr_hand to /* whichever hand was last */ Mode.LEFT); /** Pieces an arc is drawn in. */ const val ARC = 24
        /** An arc wider than this, in dp, is a line. */ const val STRAIGHT = 2500f }
}
