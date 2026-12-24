package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.R
import dev.typemore.ime.layout.Area
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Edge
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Lies over the real keyboard while its owner rearranges it. Everything is changed by dragging the thing itself: the
 * edges of the key area, the corner of a key for the space between keys, the corner of a letter for its size, and keys into the empty space or back out of it.
 * What is on the screen is always the result, and every change can be undone.
 */
@SuppressLint("ViewConstructor")
class Adjust(ctx: Context, var theme: Theme, private val stage: Stage, private val host: Host) : View(ctx) {
    interface Host {
        /** Show [a] now; [keep] it once the finger is up. */
        fun arranged(a: Arrange, keep: Boolean); fun startingArrange(): Arrange; fun asExtra(k: Key): Key; fun pickKey(then: (Key) -> Unit); fun adjusted()
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.8f) }; private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val dashes = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
    private val label = textPaint(dp(14f), medium); private val note = textPaint(dp(12.5f))
    private val undo = ArrayList<Arrange>(); private var sel = -1; private var hint = ""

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
    private fun sample(): Cell? { val g = stage.keyboard.geometry ?: return null; val f = toView(a.frames(s)[0]); val x = f.centerX() - stage.keysX; val y = f.top + f.height() * .4f - stage.keysY; return g.cells.filter { !it.extra && it.key.code == K.TEXT }.minByOrNull { hypot(it.cx - x, it.cy - y) } }
    private fun corner(): Pair<Float, Float>? { val c = sample() ?: return null; val r = stage.keyboard.face(c); return stage.keysX + r.right to stage.keysY + r.bottom }

    /** The letter whose corner sets the size of all characters: well away from the key above. */
    private fun spelled(): Cell? { val g = stage.keyboard.geometry ?: return null; val f = toView(a.frames(s).last()); val x = f.left + f.width() * (if (s.split) .3f else .22f) - stage.keysX; val y = f.top + f.height() * .4f - stage.keysY; val o = sample()
        return g.cells.filter { !it.extra && it !== o && stage.keyboard.ink(it) != null }.minByOrNull { hypot(it.cx - x, it.cy - y) } }
    private fun frame(c: Cell) = stage.keyboard.ink(c)!!.apply { inset(-dp(3.5f), -dp(3.5f)); offset(stage.keysX, stage.keysY) }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        val z = a.zones(s); val placed = a.placed(s); val carrying = act == Act.CARRY
        // empty space: this is where keys can go
        for ((i, r) in z.withIndex()) { if (r.w < Arrange.MIN || r.h < Arrange.MIN) continue; val v = toView(r).apply { inset(dp(3f), dp(3f)) }
            if (carrying) { fill.color = theme.accent; fill.alpha = if (i == over) 60 else 26; c.drawRoundRect(v, dp(12f), dp(12f), fill) }
            else if (r.w >= 40f && r.h >= 40f) spot(r, placed.map { it.second })?.let { p -> val q = toView(p); fill.color = theme.text; fill.alpha = 26; c.drawCircle(q.centerX(), q.centerY(), dp(15f), fill); Icons.draw(c, context, R.drawable.ic_add, theme.textDim, q.centerX(), q.centerY(), dp(20f)) } }
        line.color = theme.accent; line.pathEffect = null; for (f in a.frames(s)) c.drawRoundRect(toView(f), dp(12f), dp(12f), line)
        for ((i, p) in placed.withIndex()) { line.color = if (i == sel) theme.accent else theme.textDim; line.pathEffect = if (i == sel) null else dashes; val v = toView(p.second); v.inset(dp(1.5f), dp(2f)); c.drawRoundRect(v, dp(10f), dp(10f), line) }; line.pathEffect = null
        for (g in grips()) { val on = act == Act.EDGE && grip?.edge == g.edge; val w = dp(if (g.upright) 7f else 40f) / 2; val h = dp(if (g.upright) 40f else 7f) / 2; val o = dp(2f); fill.color = theme.bg; c.drawRoundRect(g.x - w - o, g.y - h - o, g.x + w + o, g.y + h + o, dp(6f), dp(6f), fill); fill.color = if (on) theme.text else theme.accent; c.drawRoundRect(g.x - w, g.y - h, g.x + w, g.y + h, dp(4f), dp(4f), fill) }
        sample()?.let { k -> val r = stage.keyboard.face(k); r.offset(stage.keysX, stage.keysY); line.color = theme.accent; c.drawRoundRect(r, dp(8f), dp(8f), line); knob(c, r.right, r.bottom) }
        spelled()?.let { k -> val r = frame(k); line.color = theme.accent; line.strokeWidth = dp(1.2f); c.drawRoundRect(r, dp(3f), dp(3f), line); line.strokeWidth = dp(1.8f); knob(c, r.right, r.bottom) }
        if (sel in placed.indices && !carrying) { val v = toView(placed[sel].second); fill.color = theme.danger; val (bx, by) = badge(v); c.drawCircle(bx, by, dp(11f), fill); Icons.draw(c, context, R.drawable.ic_close, -1, bx, by, dp(15f)); val (kx, ky) = pull(v); knob(c, kx, ky) }
        if (carrying) { line.color = theme.accent; val f = toView(Area(0f, 0f, a.width(s), a.height(s))); guideX?.let { val x = toView(Area(it, 0f, it, 0f)).left; c.drawLine(x, f.top, x, f.bottom, line) }; guideY?.let { val y = toView(Area(0f, it, 0f, it)).top; c.drawLine(f.left, y, f.right, y, line) }
            if (over < 0) loose?.let { v -> stage.keyboard.paint(c, carried!!, v); line.color = if (from >= 0) theme.danger else theme.accent; val o = RectF(v); o.inset(dp(1.5f), dp(3f)); c.drawRoundRect(o, dp(9f), dp(9f), line) } }
        bar(c)
        if (value.isNotEmpty()) { val w = label.measureText(value) + dp(24f); val letters = act == Act.FONT /* right above the finger it would hide them */; val x = (if (letters) stage.keysX + a.width(s) * density / 2 else lx).coerceIn(w / 2 + dp(4f), maxOf(w / 2 + dp(4f), width - w / 2 - dp(4f))); val y = maxOf(if (letters) barTop + dp(22f) else ly - dp(58f), dp(20f)); fill.color = theme.text; c.drawRoundRect(x - w / 2, y - dp(16f), x + w / 2, y + dp(16f), dp(16f), dp(16f), fill); label.color = theme.bg; c.drawText(value, x, label.baseline(y), label) }
    }
    private fun knob(c: Canvas, x: Float, y: Float) { fill.color = theme.bg; c.drawCircle(x, y, dp(9f), fill); fill.color = theme.accent; c.drawCircle(x, y, dp(7f), fill) }
    private fun badge(v: RectF) = v.right.coerceAtMost(width - dp(12f)) to v.top.coerceAtLeast(dp(12f))
    /** Extra keys grow towards the middle of the screen. */
    private fun pull(v: RectF) = (if (s.mirror) v.left.coerceAtLeast(dp(11f)) else v.right.coerceAtMost(width - dp(11f))) to v.bottom.coerceAtMost(height - dp(11f))
    /** The largest stretch of [z] without keys. */
    private fun spot(z: Area, taken: List<Area>): Area? { val tall = z.h > z.w; val cuts = taken.filter { it.common(z) > 0f }.map { if (tall) it.t to it.b else it.l to it.r }.sortedBy { it.first }; var at = if (tall) z.t else z.l; val end = if (tall) z.b else z.r; var best = 0f to 0f
        for ((p, q) in cuts + (end to end)) { if (p - at > best.second - best.first) best = at to p; at = maxOf(at, q) }; return if (best.second - best.first < 40f) null else if (tall) Area(z.l, best.first, z.r, best.second) else Area(best.first, z.t, best.second, z.b) }

    private class Btn(val text: String, val on: Boolean, val main: Boolean, val run: () -> Unit) { var l = 0f; var r = 0f }
    private fun buttons(): List<Btn> { val b = if (sel >= 0) listOf(Btn("换成别的键", true, false) { swap() }) else listOf(Btn("撤销", undo.isNotEmpty(), false) { back() }, Btn("恢复默认", true, false) { fresh() })
        var x = stage.keysX + dp(8f); for (q in b) { q.l = x; q.r = x + label.measureText(q.text) + dp(24f); x = q.r + dp(6f) }; val e = Btn("完成", true, true) { host.adjusted() }; e.r = minOf(width.toFloat(), stage.keysX + a.width(s) * density) - dp(8f); e.l = e.r - label.measureText(e.text) - dp(32f); return b + e }
    private fun bar(c: Canvas) {
        val t = barTop; val cy = t + dp(23f); fill.color = theme.bg; c.drawRect(stage.keysX, t, stage.keysX + a.width(s) * density, t + dp(44f), fill); val b = buttons()
        for (q in b) { fill.color = if (q.main) theme.accent else theme.chip; if (!q.on) fill.alpha = 90; c.drawRoundRect(q.l, cy - dp(16f), q.r, cy + dp(16f), dp(16f), dp(16f), fill); label.color = if (q.main) theme.onAccent else theme.text; if (!q.on) label.alpha = 90; c.drawText(q.text, (q.l + q.r) / 2, label.baseline(cy), label) }
        // Said once above the keyboard, where there is room for a whole sentence.
        val h = hint.ifEmpty { TIP }; val w = note.measureText(h) + dp(24f); val x = stage.keysX + a.width(s) * density / 2; val y = t - dp(20f); if (w < width) { fill.color = theme.bg; c.drawRoundRect(x - w / 2, y - dp(14f), x + w / 2, y + dp(14f), dp(14f), dp(14f), fill); note.color = theme.text; c.drawText(h, x, note.baseline(y), note) }
    }

    // ---------------------------------------------------------------- what the buttons do

    private fun commit(from: Arrange) { if (a !== from) { undo += from; if (undo.size > 50) undo.removeAt(0); host.arranged(a, true) } }
    private fun back() { if (undo.isNotEmpty()) { sel = -1; host.arranged(undo.removeAt(undo.size - 1), true) } }
    private fun fresh() { val b = a; host.arranged(host.startingArrange(), false); commit(b) }
    private fun swap() { val i = sel; val b = a; val e = b.keys(s).getOrNull(i) ?: return; host.pickKey { k -> val x = b.keys(s).toMutableList(); x[i] = dev.typemore.ime.layout.Extra(k, e.x, e.y, e.w, e.h); host.arranged(b.copy(extras = x), false); commit(b) } }
    /** Puts [k] near [x], [y] in empty space. */
    private fun add(k: Key, x: Float, y: Float) { val b = a; val z = b.zones(s).firstOrNull { it.has(x, y) } ?: return; val (w, h) = size(k); val others = b.placed(s).map { it.second }
        val p = b.place(Area(x - w / 2, y - h / 2, x + w / 2, y + h / 2), z, s, others); if (p == null) { hint = "这里放不下了，先拖边框腾出一点地方"; invalidate(); return }
        host.arranged(b.copy(extras = b.keys(s) + b.extra(k, p.area, s)), false); sel = a.keys(s).size - 1; commit(b) }
    private fun size(k: Key): Pair<Float, Float> { val f = a.frames(s)[0]; val u = f.w / (if (s.split) 5f else 10f); return (if (k.code == K.SPACE) u * 1.8f else if (k.flick.size >= 4) u * 1.3f else u) to a.row }

    // ---------------------------------------------------------------- touch

    private enum class Act { NONE, BUTTON, EDGE, SPACING, FONT, SIZE, CARRY, EMPTY }
    private var act = Act.NONE; private var x0 = 0f; private var y0 = 0f; private var lx = 0f; private var ly = 0f; private var start: Arrange? = null; private var moved = false; private var value = ""
    private var grip: Grip? = null; private var press: Btn? = null; private var pad0 = 0f to 0f; private var stuck = false
    // A key in the hand: a copy of one on the keyboard ([from] < 0) or an extra one.
    private var carried: Key? = null; private var from = -1; private var rest: Arrange? = null; private var cw = 0f; private var ch = 0f; private var gx = 0f; private var gy = 0f; private var over = -1; private var loose: RectF? = null; private var guideX: Float? = null; private var guideY: Float? = null
    private fun tick() { performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; lx = e.x; ly = e.y; moved = false; start = a; stuck = false; hint = ""; act = grab(e.x, e.y); if (act != Act.NONE) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); invalidate() }
            MotionEvent.ACTION_MOVE -> { lx = e.x; ly = e.y; if (!moved && hypot(e.x - x0, e.y - y0) > dp(6f)) moved = true; if (moved) move(e.x, e.y); invalidate() }
            MotionEvent.ACTION_UP -> { lx = e.x; ly = e.y; up(e.x, e.y); act = Act.NONE; value = ""; carried = null; guideX = null; guideY = null; over = -1; loose = null; invalidate() }
            MotionEvent.ACTION_CANCEL -> { start?.let { if (it !== a) host.arranged(it, false) }; act = Act.NONE; value = ""; carried = null; over = -1; loose = null; guideX = null; guideY = null; invalidate() }
        }
        return true
    }

    private fun grab(x: Float, y: Float): Act {
        fun near(p: Pair<Float, Float>, r: Float) = hypot(p.first - x, p.second - y) < dp(r)
        val placed = a.placed(s); if (sel in placed.indices) { val v = toView(placed[sel].second); if (near(badge(v), 18f)) { val b = a; val i = sel; sel = -1; press = Btn("", true, false) { host.arranged(b.copy(extras = b.keys(s).filterIndexed { j, _ -> j != i }), false); commit(b) }.apply { l = x - dp(24f); r = x + dp(24f) }; return Act.BUTTON }; if (near(pull(v), 20f)) return Act.SIZE }
        val gs = grips(); val g = gs.minBy { hypot(it.x - x, it.y - y) }
        if (y >= barTop && y < stage.keysY - (if (abs(g.x - x) < dp(30f)) dp(10f) else 0f)) { press = buttons().firstOrNull { x >= it.l && x < it.r }; return if (press != null) Act.BUTTON else Act.NONE }
        corner()?.let { if (near(it, 16f)) { pad0 = a.padX to a.padY; return Act.SPACING } }
        spelled()?.let { val r = frame(it); if (near(r.right to r.bottom, 16f)) return Act.FONT }
        if (near(g.x to g.y, 24f)) { grip = g; return Act.EDGE }
        val (u, v) = toDp(x, y); val i = placed.indexOfFirst { it.second.has(u, v) }
        if (i >= 0) { val r = placed[i].second; take(a.keys(s)[i].key, i, r.w, r.h, u - r.cx, v - r.cy); return Act.CARRY }
        gs.firstOrNull { if (it.upright) abs(it.x - x) < dp(9f) && y > it.r.top && y < it.r.bottom else abs(it.y - y) < dp(9f) && x > it.r.left && x < it.r.right }?.let { grip = it; return Act.EDGE }
        val c = stage.keyboard.geometry?.cells?.firstOrNull { !it.extra && it.key.code != K.HOLE && it.key.code != K.SIDE && it.dist(x - stage.keysX, y - stage.keysY) == 0f }
        if (c != null) { take(host.asExtra(c.key), -1, minOf(c.w / density, a.row * 1.7f), a.row, 0f, 0f); return Act.CARRY }
        return if (a.zones(s).any { it.has(u, v) && it.w >= Arrange.MIN && it.h >= Arrange.MIN }) Act.EMPTY else Act.NONE
    }
    private fun take(k: Key, i: Int, w: Float, h: Float, dx: Float, dy: Float) { carried = k; from = i; cw = w; ch = h; gx = dx; gy = dy; over = -1; loose = null; rest = if (i < 0) a else a.copy(extras = a.keys(s).filterIndexed { j, _ -> j != i }) }

    private fun move(x: Float, y: Float) {
        val b = start ?: return
        when (act) {
            Act.EDGE -> { val g = grip!!; val d = g.dir * (if (g.upright) x - x0 else y - y0) / density; val n = b.drag(g.edge, d, s); if (n == null) { if (!stuck) { stuck = true; tick(); hint = "被放在空白处的键挡住了" } } else { stuck = false; hint = ""; host.arranged(n, false) }
                value = when (g.edge) { Edge.TOP -> "键高 ${a.row.show()}"; Edge.BOTTOM -> "底部留空 ${a.chin.show()}"; Edge.OUTER -> if (s.float) "宽度 ${a.wide.show()}" else "两侧留空 ${a.side.show()}".let { if (s.hand) "靠边留空 ${a.side.show()}" else it }; Edge.INNER -> if (s.split) "中间留空 ${a.gap.show()}" else "键盘宽度 ${(a.wide - a.side).show()}" } }
            Act.SPACING -> { val c = sample(); host.arranged(b.spaced(pad0.first - (x - x0) / density, pad0.second - (y - y0) / density, (c?.w ?: dp(40f)) / density), false); value = "键距 横 ${(a.padX * 2).show()} 竖 ${(a.padY * 2).show()}" }
            // A letter is small and a finger is not: the corner moves less than the finger does.
            Act.FONT -> { val n = b.lettered(b.font + (x - x0 + y - y0) / density / 140f); if (n.font != a.font) { tick(); host.arranged(n, false) }; value = "字号 ${Math.round(a.font * 100)}%" }
            Act.SIZE -> { val p = b.placed(s).map { it.second }; val r = p[sel]; val z = b.zones(s).maxByOrNull { it.common(r) }!!; val (u, v) = toDp(x, y); val n = b.resize(r, u, v, z, s, p.filterIndexed { i, _ -> i != sel }); if (n != null) { val k = b.keys(s).toMutableList(); k[sel] = b.extra(k[sel].key, n, s); host.arranged(b.copy(extras = k), false); value = "${n.w.show()} × ${n.h.show()}" } }
            Act.CARRY -> { val r = rest!!; val (u, v) = toDp(x, y); val cx = u - gx; val cy = v - gy; val z = r.zones(s); val i = z.indices.firstOrNull { z[it].has(u, v) && z[it].w >= Arrange.MIN && z[it].h >= Arrange.MIN } ?: -1
                val p = if (i < 0) null else r.place(Area(cx - cw / 2, cy - ch / 2, cx + cw / 2, cy + ch / 2), z[i], s, r.placed(s).map { it.second }); val was = over; over = if (p == null) -1 else i
                if (p != null) { if (was < 0 || p.gx != null && p.gx != guideX || p.gy != null && p.gy != guideY) tick(); guideX = p.gx; guideY = p.gy; sel = r.keys(s).size; host.arranged(r.copy(extras = r.keys(s) + r.extra(carried!!, p.area, s)), false); hint = "" }
                else { guideX = null; guideY = null; sel = -1; if (r !== a) host.arranged(r, false); val w = cw * density / 2; val h = ch * density / 2; val ox = (if (s.mirror) gx else -gx) * density; loose = RectF(x + ox - w, y - gy * density - h, x + ox + w, y - gy * density + h); hint = if (i >= 0) "这里放不下" else if (from >= 0) "松手就去掉这个键" else "拖到空白处，多放一个" } }
            else -> {}
        }
    }

    private fun up(x: Float, y: Float) {
        val b = start ?: return; val (u, v) = toDp(x, y)
        when (act) {
            Act.BUTTON -> press?.let { if (it.on && x >= it.l && x < it.r) it.run() }
            Act.EDGE, Act.SPACING, Act.FONT, Act.SIZE -> { hint = ""; commit(b) }
            Act.CARRY -> if (!moved) { if (from >= 0) sel = if (sel == from) -1 else from else { sel = -1; hint = "按住往空白处拖，就能多放一个" } }
                else if (over >= 0) commit(b) else if (from >= 0 && b.zones(s).none { it.has(u, v) }) { hint = ""; commit(b) } else { hint = ""; host.arranged(b, false) }
            Act.EMPTY -> { sel = -1; if (!moved) host.pickKey { add(it, u, v) } }
            else -> sel = -1
        }
    }
    private fun Float.show() = if (abs(this - Math.round(this)) < .05f) Math.round(this).toString() else "%.1f".format(java.util.Locale.ROOT, this)
    private companion object { const val TIP = "拖边框改大小，拖圆点改键距和字号，按键可拖到空白处" }
}
