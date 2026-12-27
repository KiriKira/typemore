package dev.typemore.ime.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.R
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Screen
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import dev.typemore.ime.ui.Icons
import dev.typemore.ime.ui.KeyboardView
import dev.typemore.ime.ui.Overlay
import dev.typemore.ime.ui.Part
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.baseline
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.textPaint

/** The keyboard in someone's colours, drawn by the real one. With [second], the right half shows other colours. Touching something says which part it is. */
@SuppressLint("ViewConstructor")
class LookPreview(ctx: Context, first: Theme, private var second: Theme? = null, private val full: Boolean = false, private val pick: ((Part) -> Unit)? = null) : View(ctx) {
    private var theme = first
    private val layout = Layouts.main(ctx, Lang.ZH, Posture.of(ctx.resources.configuration)).let { if (it.kind == Layout.Kind.QWERTY) it else Layouts.builtin[0] }
    private val arr = Arrange(52f, 6f, 1.5f, 0f, 0f, 3f, 5.4f); private val screen = Screen(Mode.FULL, W, layout.heightUnits, true, 900f)
    private val keys = KeyboardView(ctx, first, Overlay(ctx, first), Quiet).apply { setKeys(layout, Lang.ZH, arr, screen, false) }
    private val g = Geometry.build(layout, dp(W), dp(arr.keysH(screen)), dp(1.5f), dp(W - 1.5f), 0f, true, false)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }; private val text = textPaint(dp(20f)); private val cells = ArrayList<RectF>()
    /** What is being coloured, marked with a ring. */
    var part: Part? = null; set(v) { field = v; if (touched != null && v != null && places(v).none { it === touched }) touched = null; invalidate() }
    private var touched: Cell? = null
    init { clipToOutline = true; outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(14f)) }; contentDescription = str(S.look_preview) }

    fun set(a: Theme, b: Theme? = second) { theme = a; second = b; invalidate() }
    private val h get() = STRIP + arr.height(screen)
    override fun onMeasure(w: Int, hs: Int) { val x = MeasureSpec.getSize(w); setMeasuredDimension(x, (x * h / W).toInt()) }

    override fun onDraw(c: Canvas) {
        val s = width / dp(W); c.save(); c.scale(s, s); val b = second
        if (b == null) half(c, theme) else { val m = dp(W / 2); c.save(); c.clipRect(0f, 0f, m, dp(h)); half(c, theme); c.restore(); c.save(); c.clipRect(m, 0f, m * 2, dp(h)); half(c, b); c.restore() }
        part?.let { mark(c, it) }; c.restore()
    }
    private fun half(c: Canvas, t: Theme) {
        c.drawColor(t.bg); val cy = dp(STRIP / 2); var x = dp(6f); cells.clear()
        for ((i, w) in WORDS.withIndex()) { val m = text.apply { textSize = dp(20f) }.measureText(w) + dp(28f); val r = RectF(x, dp(5f), x + m, dp(STRIP - 5)); cells += r
            if (i == 0) { fill.color = t.chip; c.drawRoundRect(r, dp(10f), dp(10f), fill) } else if (i > 1) { fill.color = t.divider; c.drawRect(x, cy - dp(9f), x + dp(1f), cy + dp(9f), fill) }
            text.color = t.text; c.drawText(w, r.centerX(), text.baseline(cy), text); x += m }
        Icons.draw(c, context, R.drawable.ic_expand_more, t.textDim, dp(W - 22), cy, dp(24f))
        c.save(); c.translate(0f, dp(STRIP)); keys.theme = t; keys.paint(c, g)
        if (full) { bubble(c, t); trail(c, t) }; c.restore()
    }
    /** Over the o, where the finger would have it. */
    private fun popped() = g.cells.first { it.key.text == "j" }.let { k -> val f = keys.face(k); RectF(f.left - dp(3f), f.top - f.height() - dp(6f), f.right + dp(3f), f.top - dp(2f)) }
    private fun bubble(c: Canvas, t: Theme) { val r = popped(); fill.color = t.bubble; fill.setShadowLayer(dp(3f), 0f, dp(1f), 0x50000000); c.drawRoundRect(r, dp(10f), dp(10f), fill); fill.clearShadowLayer(); text.textSize = dp(29f); text.color = t.onBubble; c.drawText("j", r.centerX(), text.baseline(r.centerY()), text) }
    private fun trail(c: Canvas, t: Theme) { val a = g.cells.first { it.key.text == "x" }; val b = g.cells.first { it.key.text == "v" }; ring.color = t.trail; ring.alpha = 200; ring.strokeCap = Paint.Cap.ROUND; val n = 24
        for (i in 0 until n) { fun at(j: Int) = a.cx + (b.cx - a.cx) * j / n to a.cy + dp(9f) - kotlin.math.sin(j * 3.1416f / n) * dp(12f)
            val (x0, y0) = at(i); val (x1, y1) = at(i + 1); ring.strokeWidth = dp(1.5f + 5.5f * i / n); c.drawLine(x0, y0, x1, y1, ring) }; ring.alpha = 255 }

    private fun of(k: Key) = when { k.code == K.ENTER -> Part.ACCENT; k.code == K.SPACE -> Part.SPACE; keys.toned(k) -> Part.FN; else -> Part.KEY }
    private fun word(k: Part) = when (k) { Part.ENTER -> Part.ACCENT; Part.TEXT, Part.HINT -> Part.KEY; Part.FNTEXT -> Part.FN; else -> k }
    private fun places(k: Part) = g.cells.filter { of(it.key) == word(k) }
    private fun mark(c: Canvas, k: Part) {
        val r: RectF; var round = dp(theme.radius)
        when (k) { Part.BG -> { r = RectF(dp(2f), dp(2f), dp(W - 2), dp(h - 2)); round = dp(15f) }; Part.CHIP -> { r = RectF(cells[0]); round = dp(10f) }; Part.INK -> r = RectF(cells[2]).apply { inset(dp(6f), dp(3f)) }; Part.POP -> { r = popped().apply { offset(0f, dp(STRIP)) }; round = dp(10f) }
            Part.TRAIL -> { val a = g.cells.first { it.key.text == "x" }; val b = g.cells.first { it.key.text == "v" }; r = RectF(a.cx - dp(8f), a.cy - dp(12f), b.cx + dp(8f), a.cy + dp(18f)).apply { offset(0f, dp(STRIP)) } }
            else -> { val all = places(k); val x = touched ?: all.firstOrNull { it.key.text == "g" } ?: all.first(); r = keys.face(x).apply { offset(0f, dp(STRIP)) }; if (word(k) == Part.ACCENT && theme.radius >= 8f) round = r.height() / 2
                if (k == Part.HINT) { r.left = r.right - dp(15f); r.bottom = r.top + dp(17f); round = dp(4f) } else if (k.text) { val m = minOf(r.width(), r.height()) * .16f; r.inset(m, m); round = dp(5f) } } }
        // Seen on any colour.
        r.inset(-dp(1f), -dp(1f)); ring.color = -1; ring.strokeWidth = dp(4f); c.drawRoundRect(r, round, round, ring); ring.color = 0xFF111111.toInt(); ring.strokeWidth = dp(1.6f); c.drawRoundRect(r, round, round, ring)
    }

    /** What is at a point; again on the same spot, what is written on it. */
    private fun at(x: Float, y: Float): Part {
        val s = width / dp(W); val u = x / s; val v = y / s - dp(STRIP); val now = part
        if (v < 0) return if (cells.isNotEmpty() && cells[0].contains(u, y / s)) { if (now == Part.CHIP) Part.INK else Part.CHIP } else if (cells.isNotEmpty() && u < cells.last().right) Part.INK else Part.BG
        if (full && popped().contains(u, v)) return Part.POP
        val k = g.cells.firstOrNull { keys.face(it).contains(u, v) } ?: return Part.BG; val same = touched === k; touched = k
        return when (val p = of(k.key)) { Part.KEY -> if (same && now == Part.KEY) Part.TEXT else if (same && now == Part.TEXT && k.key.hint.isNotEmpty()) Part.HINT else p; Part.FN -> if (same && now == Part.FN) Part.FNTEXT else p; Part.ACCENT -> if (same && now == Part.ACCENT) Part.ENTER else p; else -> p }
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { val f = pick ?: return super.onTouchEvent(e); if (e.actionMasked == MotionEvent.ACTION_UP) f(at(e.x, e.y)); return true }

    /** For a keyboard that is only looked at. */
    internal object Quiet : KeyboardView.Host {
        override fun onKey(key: Key, text: String, near: Long) {}
        override fun onPick(text: String) {}
        override fun onHold(key: Key) {}
        override fun onRepeat(key: Key, count: Int) {}
        override fun onCursor(dx: Int) {}
        override fun onDeleteDrag(chars: Int, done: Boolean) {}
        override fun onGlide(path: FloatArray, points: Int, done: Boolean) {}
        override fun onLetters(xy: FloatArray?) {}
        override fun onSide(index: Int) {}
        override fun onTouch(down: Boolean) {}
    }
    private companion object { /** Drawn as on a phone this wide, whatever its own size. */ const val W = 392f; const val STRIP = 46f; val WORDS = listOf("文乃", "问你", "稳", "文", "闻") }
}
