package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.abs

/** Key previews, long-press menus and the glide trail. Sits above everything and never takes touches. */
@SuppressLint("ViewConstructor")
class Overlay(ctx: Context, var theme: Theme) : View(ctx), Ticker.Anim {
    private class Bubble { var on = false; var a = 0f; var s = 1f; var cx = 0f; var top = 0f; var w = 0f; var h = 0f; var text = ""; var icon = 0; var since = 0L; var token = 0 }
    private val bubbles = Array(6) { Bubble() }
    private var tokens = 0
    /** Size of the characters on the keys: what pops up above them is never smaller. */
    var font = 1f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val label = textPaint(dp(26f)); private val shade = Paint(Paint.ANTI_ALIAS_FLAG)

    // menu
    private var items: List<String> = emptyList(); private var sel = 0; private var menuA = 0f; private var menuOn = false
    private var mx = 0f; private var my = 0f; private var cw = 0f; private var ch = 0f; private var cols = 1; /** Where the mark of what is chosen is on its way to that. */ private var sx = 0f; private var sy = 0f

    // something that is dragged, and where it can go
    class Drop(val area: RectF, val label: String)
    private var load: String? = null; private var lx = 0f; private var ly = 0f; private var drops = emptyList<Drop>(); private var over = -1; private val card = textPaint(dp(14f), align = Paint.Align.LEFT)
    /** Returns whether it came over another place than before. */
    fun carry(text: String, x: Float, y: Float, to: List<Drop>, at: Int): Boolean { val new = at != over && at >= 0; load = text; lx = x; ly = y; drops = to; over = at; invalidate(); return new }
    fun land() { if (load == null) return; load = null; drops = emptyList(); over = -1; invalidate() }
    private fun drawLoad(c: Canvas) {
        val s = load ?: return; val r = dp(14f)
        for ((i, d) in drops.withIndex()) { val on = i == over; fill.color = if (on) theme.chip else theme.card; fill.alpha = 225; c.drawRoundRect(d.area, r, r, fill); fill.alpha = 255; line.color = theme.accent; line.alpha = if (on) 255 else 110; line.strokeWidth = dp(if (on) 2f else 1f); c.drawRoundRect(d.area, r, r, line)
            card.color = if (on) theme.text else theme.textDim; card.textAlign = Paint.Align.CENTER; c.drawText(d.label, d.area.centerX(), card.baseline(d.area.centerY()), card); card.textAlign = Paint.Align.LEFT }
        val w = minOf(card.measureText(s) + dp(28f), dp(190f)); val h = dp(40f); val l = (lx - w / 2).coerceIn(0f, maxOf(0f, width - w)); val t = maxOf(0f, ly - h - dp(14f)); shade.color = theme.chip; c.drawRoundRect(l, t, l + w, t + h, r, r, shade); card.color = theme.text; c.drawText(card.fit(s, w - dp(26f)), l + dp(14f), card.baseline(t + h / 2), card); card.textSize = dp(14f)
    }

    // trail: ring buffer of points with time stamps
    private val n = 96; private val px = FloatArray(n); private val py = FloatArray(n); private val pt = LongArray(n); private var head = 0; private var count = 0; private var trailing = false
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }

    init { setWillNotDraw(false); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(cx: Float, top: Float, keyW: Float, keyH: Float, text: String): Int {
        val b = bubbles.firstOrNull { !it.on && it.a == 0f } ?: bubbles.minBy { it.since }
        b.on = true; b.a = 1f; b.s = .86f; b.w = maxOf(keyW * 1.12f, dp(40f)); b.h = keyH * 1.02f; b.cx = cx.coerceIn(b.w / 2, maxOf(b.w / 2, width - b.w / 2)); b.top = maxOf(top - b.h + dp(2f), 0f); b.text = text; b.icon = 0; b.since = SystemClock.uptimeMillis(); b.token = ++tokens
        Ticker.start(this); invalidate(); return b.token
    }
    fun retext(token: Int, text: String) { for (b in bubbles) if (b.token == token && b.on) { if (b.text != text) { b.text = text; invalidate() }; return } }
    /** Shows [icon] in place of the text. */
    fun picture(token: Int, icon: Int) { for (b in bubbles) if (b.token == token) { b.icon = icon; invalidate() } }
    fun hide(token: Int) { for (b in bubbles) if (b.token == token) { b.on = false; Ticker.start(this) } }

    /** The first item opens right above the key, where lifting the finger picks it; the others follow in order of distance. */
    fun openMenu(cx: Float, top: Float, keyW: Float, keyH: Float, list: List<String>): Boolean {
        if (list.isEmpty()) return false
        cols = minOf(list.size, maxOf(4, minOf(8, (width / maxOf(keyW, dp(36f))).toInt()))); if (list.size > cols) cols = (list.size + 1) / 2
        cw = minOf(maxOf(keyW, dp(38f)), width.toFloat() / cols); ch = minOf(keyH, dp(48f)); val rows = (list.size + cols - 1) / cols
        val start = if (cx > width / 2f) minOf(cols, list.size) - 1 else 0
        mx = (cx - cw * (start + .5f)).coerceIn(0f, maxOf(0f, width - cw * cols)); my = maxOf(top - ch * rows - dp(6f), 0f)
        val key = ((cx - mx) / cw).toInt().coerceIn(0, cols - 1); val inward = if (start > 0) -1 else 1; val cells = arrayOfNulls<String>(rows * cols)
        val order = cells.indices.sortedBy { i -> val d = (i % cols - key) * inward; (rows - 1 - i / cols) * 1000 + abs(d) * 2 + if (d < 0) 1 else 0 }; for ((n, s) in list.withIndex()) cells[order[n]] = s
        items = cells.map { it ?: "" }; sel = order[0]; sx = (sel % cols).toFloat(); sy = (sel / cols).toFloat(); menuOn = true; menuA = .4f; Ticker.start(this); invalidate(); return true
    }
    fun moveMenu(x: Float, y: Float): Boolean { val rows = (items.size + cols - 1) / cols; val c = ((x - mx) / cw).toInt().coerceIn(0, cols - 1); val r = if (rows == 1) 0 else if (y < my + ch * rows + dp(10f)) ((y - my) / ch).toInt().coerceIn(0, rows - 1) else sel / cols
        val s = (r * cols + c).coerceIn(0, items.size - 1); if (s != sel && items[s].isNotEmpty()) { sel = s; Ticker.start(this); invalidate(); return true }; return false }
    fun closeMenu(): String? { if (!menuOn) return null; menuOn = false; Ticker.start(this); return items.getOrNull(sel) }

    fun trailStart() { count = 0; trailing = true }
    fun trailAdd(x: Float, y: Float) { px[head] = x; py[head] = y; pt[head] = SystemClock.uptimeMillis(); head = (head + 1) % n; if (count < n) count++; Ticker.start(this) }
    fun trailEnd() { trailing = false; Ticker.start(this) }

    override fun tick(dt: Float): Boolean {
        var live = false
        for (b in bubbles) { if (b.on) { if (b.s < 1f) { b.s = minOf(1f, b.s + dt * 5f); live = true } } else if (b.a > 0f) { b.a = maxOf(0f, b.a - dt * 11f); live = live || b.a > 0f } }
        if (menuOn) { val tx = (sel % cols).toFloat(); val ty = (sel / cols).toFloat(); if (sx != tx || sy != ty) { val q = if (Ticker.still) 1f else minOf(1f, dt * 32f); sx += (tx - sx) * q; sy += (ty - sy) * q; if (abs(tx - sx) + abs(ty - sy) < .02f) { sx = tx; sy = ty } else live = true } }
        if (menuOn) { if (menuA < 1f) { menuA = minOf(1f, menuA + dt * 9f); live = true } } else if (menuA > 0f) { menuA = maxOf(0f, menuA - dt * 12f); live = live || menuA > 0f }
        if (count > 0) { val now = SystemClock.uptimeMillis(); while (count > 0 && now - pt[(head - count + n) % n] > TRAIL_MS) count--; live = live || count > 0 }
        invalidate(); return live
    }

    override fun onDraw(c: Canvas) {
        if (count > 1) {
            val now = SystemClock.uptimeMillis(); line.color = theme.trail; var i = (head - count + n) % n
            for (k in 1 until count) { val j = (i + 1) % n; val f = 1f - (now - pt[j]).toFloat() / TRAIL_MS; if (f > 0f) { line.strokeWidth = dp(1.5f) + dp(6.5f) * f; line.alpha = (210 * f).toInt(); c.drawLine(px[i], py[i], px[j], py[j], line) }; i = j }
        }
        for (b in bubbles) if (b.a > 0f) {
            val a = (b.a * 255).toInt(); c.save(); c.scale(b.s, b.s, b.cx, b.top + b.h); val r = dp(10f); val l = b.cx - b.w / 2
            shade.color = 0; shade.setShadowLayer(dp(3f), 0f, dp(1f), 0x40000000); fill.color = theme.bubble; fill.alpha = a
            if (b.a == 1f) { shade.color = theme.bubble; c.drawRoundRect(l, b.top, l + b.w, b.top + b.h, r, r, shade) } else c.drawRoundRect(l, b.top, l + b.w, b.top + b.h, r, r, fill)
            if (b.icon != 0) { Icons.draw(c, context, b.icon, theme.onBubble and 0xFFFFFF or (a shl 24), b.cx, b.top + b.h / 2, minOf(dp(26f), b.h * .6f)); c.restore(); continue }
            label.color = theme.onBubble; label.alpha = a; label.textSize = minOf(dp((if (b.text.length > 2) 19f else 29f) * maxOf(1f, font)), b.h * .72f); val tw = label.measureText(b.text); if (tw > b.w - dp(4f)) label.textSize *= (b.w - dp(4f)) / tw; c.drawText(b.text, b.cx + label.nudge(b.text), label.baseline(b.top + b.h / 2), label); c.restore()
        }
        if (menuA > 0f) {
            val a = (menuA * 255).toInt(); val rows = (items.size + cols - 1) / cols; val r = dp(14f); c.save(); c.translate(0f, (1 - menuA) * dp(8f))
            shade.color = theme.bubble; shade.alpha = a; shade.setShadowLayer(dp(5f), 0f, dp(2f), 0x50000000); c.drawRoundRect(mx, my, mx + cw * cols, my + ch * rows, r, r, shade)
            val hx = mx + cw * sx; val hy = my + ch * sy; fill.color = theme.accent; fill.alpha = a; c.drawRoundRect(hx + dp(3f), hy + dp(3f), hx + cw - dp(3f), hy + ch - dp(3f), r - dp(3f), r - dp(3f), fill)
            for (i in items.indices) { val x = mx + cw * (i % cols); val y = my + ch * (i / cols); val on = i == sel
                val s = items[i]; label.color = if (on) theme.onAccent else theme.onBubble; label.alpha = a; label.textSize = dp(22f); val w = label.measureText(s); if (w > cw - dp(6f)) label.textSize = dp(22f) * (cw - dp(6f)) / w; c.drawText(s, x + cw / 2 + label.nudge(s), label.baseline(y + ch / 2), label) }
            c.restore()
        }
        drawLoad(c)
    }
    fun reset() { land(); for (b in bubbles) { b.on = false; b.a = 0f }; menuOn = false; menuA = 0f; count = 0; invalidate() }
    companion object { private const val TRAIL_MS = 260f; fun near(a: Float, b: Float) = abs(a - b) < .5f }
}
