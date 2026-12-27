package dev.typemore.ime.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderNode
import dev.typemore.ime.Lang
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Bend
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Screen
import dev.typemore.ime.ui.KeyboardView
import dev.typemore.ime.ui.Overlay
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.baseline
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.textPaint
import kotlin.math.abs

/**
 * The real keyboard on the phone in the wizard, drawn and never touched. When its form changes, every key travels to its new place.
 * All sizes are those of a screen [w] by [h] dp large, whatever that is scaled to in the end.
 */
class GuideBoard(private val ctx: Context, private val theme: Theme, private val on: Posture) {
    val w = if (on.inner) 780f else 392f; /** The screen is as tall as there is room for; the keys stay at its lower end. */ var h = LOW
    private val keys = KeyboardView(ctx, theme, Overlay(ctx, theme), LookPreview.Quiet)
    private var geo: Geometry? = null; private var was = FloatArray(0)
    /** Lower edge of the keys to lower edge of the screen, and the height of the keys, both now and before. */
    private var tall = 0f; private var wasTall = 0f; private var gapNow = RectF()
    /** How far the keys have come, 1 when they are there. */
    private var way = 1f; private var speed = 0f
    /** Another kind of keyboard is not reached by moving keys: this one goes first, and what [then] makes comes after it. */
    private var seen = 1f; private var then: (() -> Unit)? = null
    var lang = Lang.ZH; private set
    var mode = -1; private set
    private var bend = Bend.NONE; private var made: List<Any>? = null
    val moving get() = way != 1f || then != null || seen < 1f

    /** Puts the keyboard into another form; the first time, and without [animate], at once. */
    fun set(lang: Int, mode: Int, bend: Bend, animate: Boolean) {
        val l = Layouts.main(ctx, lang, on); val want = listOf(l, lang, mode, bend, Prefs.zhuyin(lang), Prefs.languages); if (want == made) return; made = want
        val old = geo; val go = { shape(l, lang, mode, bend, animate) }
        if (animate && old != null && old.layout.kind != l.kind) then = go else { then = null; seen = 1f; go() }
    }
    private fun shape(l: Layout, lang: Int, mode: Int, bend: Bend, animate: Boolean) {
        val s = screen(l, mode, w, 900f); val a = arrange(s, bend); val g = KeyboardView.shape(l, lang, a, s, dp(w)); val old = geo; val near = old != null && old.layout.kind == l.kind && animate
        val from = FloatArray(g.cells.size * 5)
        for ((i, c) in g.cells.withIndex()) { val p = if (near) old!!.cells.filter { it.key.code == c.key.code && it.key.text == c.key.text }.minByOrNull { abs(it.x - c.x) } else null; val q = p ?: c; from[i * 5] = q.x; from[i * 5 + 1] = q.y; from[i * 5 + 2] = q.rot; from[i * 5 + 3] = q.dw; from[i * 5 + 4] = q.dh }
        wasTall = if (near) height() else a.height(s); tall = a.height(s); was = from; there = FloatArray(from.size).also { for ((i, c) in g.cells.withIndex()) { it[i * 5] = c.x; it[i * 5 + 1] = c.y; it[i * 5 + 2] = c.rot; it[i * 5 + 3] = c.dw; it[i * 5 + 4] = c.dh } }
        keys.setKeys(l, lang, a, s, false); geo = g; this.lang = lang; this.mode = mode; this.bend = bend; drawn = false
        val f = a.frames(s); gapNow = if (f.size < 2) RectF() else RectF(f[0].r, 0f, f[1].l, a.keysH(s) - if (s.bridge && a.arches(s) == null) a.row else 0f); halves = if (f.size < 2) listOf(f[0].l to f[0].r) else f.map { it.l to it.r }
        way = if (near) 0f else 1f; speed = 0f; if (near) seat()
    }
    private var there = FloatArray(0)
    private fun arrange(s: Screen, bend: Bend): Arrange { val a = Arranges.default(on, s, 0f); return if (bend.flat) a else a.bent(bend, bend, s) ?: a }
    private fun height() = wasTall + (tall - wasTall) * way
    /** Every key as far on its way as [way] says. */
    private fun seat() { val g = geo ?: return; for ((i, c) in g.cells.withIndex()) { val k = i * 5; fun at(n: Int): Float { return was[k + n] + (there[k + n] - was[k + n]) * way }; c.put(at(0), at(1), at(2), at(3), at(4)) }; drawn = false }

    fun step(dt: Float) {
        val t = then; if (t != null) { seen = maxOf(0f, seen - dt * 8f); if (seen == 0f) { then = null; t() } } else if (seen < 1f) seen = minOf(1f, seen + dt * 6f)
        if (way != 1f || speed != 0f) { var left = dt; while (left > 0) { val q = minOf(left, .004f); speed += (190f * (1f - way) - 21f * speed) * q; way += speed * q; left -= q }; if (abs(1f - way) < .001f && abs(speed) < .01f) { way = 1f; speed = 0f }; seat() }
    }
    /** At once where it is going. */
    fun settle() { then?.invoke(); then = null; seen = 1f; if (way != 1f) { way = 1f; speed = 0f; seat() } }

    // ---- where things are, in dp on the screen
    /** Upper edge of the keys. */
    val top get() = h - height()
    /** Left and right end of the keys, for each half. */
    var halves: List<Pair<Float, Float>> = listOf(0f to w); private set
    /** The empty space between the halves; empty without them. */
    fun gap(): RectF { val y = top; return RectF(gapNow).apply { offset(0f, y) } }
    val split get() = halves.size > 1
    /** The key that types [s] on the half [half], or on any: a letter, one of the nine keys that has it, or a code like "#-5". */
    fun key(s: String, half: Int = -1): Cell? { val all = geo?.cells?.filter { c -> val k = c.key; if (s.startsWith("#")) k.code == s.substring(1).toInt() else k.code == K.TEXT && (k.text == s || k.nine && k.label.contains(s, true)) } ?: return null; return all.firstOrNull { it.half == half } ?: all.firstOrNull() }
    fun x(c: Cell) = c.x / dp(1f); fun y(c: Cell) = top + c.y / dp(1f)

    // ---- drawing
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val label = textPaint(dp(29f)); private val node = RenderNode("guide keys"); private var drawn = false
    fun draw(c: Canvas, alpha: Float = 1f) {
        val g = geo ?: return; val a = alpha * seen; if (a <= 0f) return; c.save(); c.translate(0f, dp(top))
        if (c.isHardwareAccelerated) {
            if (!drawn || !node.hasDisplayList()) { val m = dp(12f).toInt(); node.setPosition(0, 0, dp(w).toInt(), dp(tall).toInt() + m * 2); val r = node.beginRecording(); try { r.translate(0f, m.toFloat()); keys.paint(r, g) } finally { node.endRecording() }; node.translationY = -m.toFloat(); node.clipToBounds = false; drawn = true }
            node.alpha = a; c.drawRenderNode(node)
        } else { if (a < 1f) c.saveLayerAlpha(0f, -dp(12f), dp(w), dp(tall + 12), (a * 255).toInt()); keys.paint(c, g); if (a < 1f) c.restore() }
        c.restore()
    }
    /** [k] under a finger, [a] of the way down, and above it what it types. */
    fun press(c: Canvas, k: Cell, a: Float) {
        if (a <= 0f || moving) return; c.save(); c.translate(0f, dp(top)); val f = keys.face(k); c.save(); c.rotate(k.rot, k.x, k.y); fill.color = theme.press; fill.alpha = (fill.alpha * a).toInt(); val r = minOf(dp(theme.radius), f.height() / 2); c.drawRoundRect(f, r, r, fill); c.restore()
        if (k.key.letter != 0 || k.key.near != 0) { val s = .8f + .2f * a; val bw = f.width() * 1.15f / 2; val bh = f.height() * 1.05f; val b = f.top - dp(4f); c.scale(s, s, k.x, b); fill.color = theme.bubble; fill.alpha = (255 * a).toInt(); c.drawRoundRect(k.x - bw, b - bh, k.x + bw, b, dp(10f), dp(10f), fill); label.color = theme.onBubble; label.alpha = (255 * a).toInt(); c.drawText(k.key.label, k.x, label.baseline(b - bh / 2), label) }
        c.restore()
    }

    companion object {
        /** What the keys of [l] are arranged on. */
        fun screen(l: Layout, mode: Int, w: Float, most: Float) = Screen(mode, w, maxOf(4f, l.heightUnits), !Prefs.splitSpace, most)
        /** How tall the screen is at least, and at most. */ const val LOW = 620f; const val HIGH = 820f
        /** Halves bent as most thumbs move. */
        val ARC = Bend.NONE.more(26f)
    }
}
