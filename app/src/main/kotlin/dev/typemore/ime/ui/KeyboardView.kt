package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.Lang
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.nextLang
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Screen
import kotlin.math.abs
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, var theme: Theme, private val overlay: Overlay, private val host: Host) : View(ctx), Ticker.Anim {
    /** Told where the fingers are. */
    interface Watcher { fun look(x: Float, y: Float, down: Boolean) }
    var watcher: Watcher? = null
    /** Where the letter was touched that is being handed over, in key widths and heights like a stroke, and only then. */
    var tapX = Float.NaN; private set
    var tapY = Float.NaN; private set
    /** Give this an array and it says of each point of a stroke when it was reached, in ms from the first. */
    var times: IntArray? = null
    interface Host {
        /** [near] packs up to four neighbouring letters: 8 bits letter + 8 bits cost (1/8 nat) each. */
        fun onKey(key: Key, text: String, near: Long)
        /** Picked from the menu that holding a key opens. */
        fun onPick(text: String)
        fun onHold(key: Key)
        fun onRepeat(key: Key, count: Int)
        fun onCursor(dx: Int)
        fun onDeleteDrag(chars: Int, done: Boolean)
        fun onGlide(path: FloatArray, points: Int, done: Boolean)
        fun onLetters(xy: FloatArray?)
        fun onSide(index: Int)
        fun onTouch(down: Boolean)
        /** Two taps on the empty space between the halves. */
        fun onGap(x: Float, y: Float) {}
        /** Up from the Enter key, see [setEnter]. */
        fun onEnterUp() {}
    }

    // ---- content
    private var layout: Layout? = null; private var geo: Geometry? = null; private var old: Geometry? = null
    private var arr: Arrange? = null; private var screen: Screen? = null
    /** Changing hands: the keys start from where they were and slide into place. */
    var slideX = 0f; set(v) { if (field != v) { field = v; invalidate() } }
    /** See [KeyBar.ctrl]. */ var ctrl = 0; set(v) { if (field != v) { field = v; relabel(false) } }
    var shift = 0; set(v) { if (field != v) { field = v; if (!Ticker.still && isShown) { turning = 0f; geo?.cells?.forEach { if (it.key.letter != 0) it.turn() }; Ticker.start(this) }; relabel(false) } }
    var lang = Lang.ZH; private set
    private var enterIcon = R.drawable.ic_keyboard_return; private var enterText = ""; private var enterUp = 0; private var enterHold = false
    /** Something is being spelled that can be cut into syllables, which is what the shift key is for then. Held, it still makes capitals. */
    var spelling = false; set(v) { if (field != v) { field = v; geo?.cells?.forEach { if (it.key.code == K.SHIFT) record(it) }; invalidate() } }
    private val cutting get() = spelling && shift == 0 && layout?.kind == Layout.Kind.QWERTY && Lang.han(lang)
    var side: Array<String> = emptyArray(); set(v) { if (!field.contentEquals(v)) { field = v; sideScroll = 0f; relabel(true) } }
    private var sideScroll = 0f
    var walking = false
    /** Assumed scatter of touches in key widths, tuned with `typemore-tools eval-tap`. */
    companion object { private const val SPREAD = .38f;
        /** As many as a stroke may have. */ const val POINTS = 1024
        /** Where the keys of [l] are on a view [w] wide. */
        fun shape(l: Layout, lang: Int, a: Arrange, s: Screen, w: Float): Geometry {
            val f = a.frames(s)
            // The view decides the width: rounding must not leave the last key short of the edge.
            val end = w - dp(a.width(s) - f.last().r); val from = if (s.mirror) w - end else dp(f[0].l); val to = if (s.mirror) w - dp(f[0].l) else end
            val extras = a.placed(s).flatMap { (k, r) -> val x = if (s.mirror) w - dp(r.r) else dp(r.l); val y = dp(r.t); if (k.code == K.PAD_NUM) { val u = dp(r.w) / 4; val v = dp(r.h) / 4; Layouts.pad.mapIndexed { j, row -> row.mapIndexed { i, d -> Cell(d, x + u * i, y + v * j, x + u * (i + 1), y + v * (j + 1), Cell.EXTRA) } }.flatten() }
                // The others are views of their own, see Stage.
                else if (k.wide) emptyList() else listOfNotNull(Layouts.extra(k, l, lang)?.let { Cell(it, x, y, x + dp(r.w), dp(r.b), Cell.EXTRA) }) }
            return Geometry.build(l, w, dp(a.flatH(s)), from, to, if (s.split) dp(a.gap) else 0f, Prefs.dupKeys, Prefs.splitSpace, extras, a.arches(s)?.map { it.scaled(density) })
        } }
    val touches = TouchModel()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG); private val text = textPaint(dp(23f)); private val small = textPaint(dp(10.5f)); private val fn = textPaint(dp(14.5f), medium)

    // ---- animation state
    private var morph = 1f; private var fade = 1f; /** Between small letters and capitals. */ private var turning = 1f
    private class Press { var cell: Cell? = null; var a = 0f; var down = false; val node = RenderNode("press") }
    private val presses = Array(10) { Press() }

    fun setKeys(l: Layout, language: Int, a: Arrange, s: Screen, animate: Boolean) {
        val was = screen; if (l === layout && language == lang && a === arr && s == was) return
        lang = language; layout = l; arr = a; screen = s; if (width > 0) rebuild(animate && !(s.hand && was != null && was.hand && was.mode != s.mode))
    }
    /** [up]: the icon of what a stroke upwards does, or 0 if nothing; [hold]: whether holding it does something, too. */
    fun setEnter(icon: Int, label: String, up: Int = 0, hold: Boolean = false) { enterUp = up; enterHold = hold; if (icon != enterIcon || label != enterText) { enterIcon = icon; enterText = label; relabel(true) } }
    fun restyle(t: Theme) { theme = t; geo?.cells?.forEach(::record); invalidate() }
    val geometry get() = geo
    val current get() = layout

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (w > 0 && (w != ow || geo == null)) rebuild(false) }

    private fun rebuild(animate: Boolean) {
        val l = layout ?: return; val a = arr ?: return; val s = screen ?: return; cancelTouches(); val prev = geo; val g = shape(l, lang, a, s, width.toFloat()); geo = g; for (c in g.cells) record(c)
        old = null; morph = 1f; fade = 1f; turning = 1f
        if (animate && prev != null && !Ticker.still) {
            if ((prev.layout === l || prev.layout.id == l.id) && !g.sameAs(prev)) { // same keys, new places: every key travels
                val used = BooleanArray(prev.cells.size)
                for (c in g.cells) { var bi = -1; var bd = Float.MAX_VALUE; for ((i, p) in prev.cells.withIndex()) if (p.key.code == c.key.code && p.key.text == c.key.text) { val d = abs(p.x - c.x) + if (used[i]) 1f else 0f; if (d < bd) { bd = d; bi = i } }
                    if (bi >= 0) { used[bi] = true; val p = prev.cells[bi]; c.fx = p.nx - c.nx; c.fy = p.ny - c.ny; c.fsx = p.dw / c.dw; c.fsy = p.dh / c.dh; c.frot = p.rot - c.rot } else { c.fx = 0f; c.fy = 0f; c.fsx = 1f; c.fsy = 1f; c.frot = 0f } }
                morph = 0f; mv = 0f
            } else { old = prev; fade = 0f }
            Ticker.start(this)
        }
        host.onLetters(g.letterCentres()); invalidate()
    }
    private var mv = 0f
    override fun tick(dt: Float): Boolean {
        var live = false
        if (morph < 1f || mv != 0f) { var left = dt; while (left > 0) { val h = minOf(left, .004f); mv += (520f * (1f - morph) - 42f * mv) * h; morph += mv * h; left -= h }; if (abs(1f - morph) < .002f && abs(mv) < .02f) { morph = 1f; mv = 0f } else live = true; if (morph == 1f) place() }
        if (fade < 1f) { fade = minOf(1f, fade + dt * 11f); if (fade < 1f) live = true else old = null }
        if (turning < 1f) { turning = minOf(1f, turning + dt * 11f); live = live || turning < 1f }
        for (p in presses) if (!p.down && p.a > 0f) { p.a = maxOf(0f, p.a - dt * 7f); if (p.a > 0f) live = true else p.cell = null }
        invalidate(); return live
    }
    private fun place() { geo?.cells?.forEach { it.node.scaleX = 1f; it.node.scaleY = 1f; it.node.translationX = it.nx; it.node.translationY = it.ny; it.node.rotationZ = it.rot } }

    // ---------------------------------------------------------------- drawing

    private fun relabel(all: Boolean) { geo?.cells?.forEach { if (all || it.key.letter != 0 || it.key.code == K.SHIFT) record(it) }; invalidate() }

    private fun record(c: Cell) {
        val n = c.node; val w = c.dw.toInt(); val h = c.dh.toInt(); seat(n, c, w, h)
        val cv = n.beginRecording(w, h); try { drawCell(cv, c) } finally { n.endRecording() }
    }
    /** A turned key is not clipped: it draws nothing outside of itself, and a slanted clip costs the GPU more than the key. */
    private fun seat(n: RenderNode, c: Cell, w: Int, h: Int) { n.setPosition(0, 0, w, h); n.pivotX = 0f; n.pivotY = 0f; n.translationX = c.nx; n.translationY = c.ny; n.rotationZ = c.rot; n.clipToBounds = c.rot == 0f }
    /** Empty space around a key's face, on each side. */
    private fun padX(c: Cell) = minOf(dp(arr?.padX ?: 3f), c.dw * .25f)
    private fun padY(c: Cell) = minOf(dp(arr?.padY ?: 5f), c.dh * .25f)
    /** The visible part of a key, before it is turned around its middle. */
    fun face(c: Cell): RectF { val w = c.dw / 2 - padX(c); val h = c.dh / 2 - padY(c); return RectF(c.x - w, c.y - h, c.x + w, c.y + h) }
    /** Draws one key anywhere. */
    fun paint(cv: Canvas, k: Key, r: RectF) { cv.save(); cv.translate(r.left, r.top); drawCell(cv, Cell(k, 0f, 0f, r.width(), r.height(), Cell.EXTRA)); cv.restore() }
    /** Draws all keys of [g] anywhere, as they would look on this keyboard. */
    fun paint(cv: Canvas, g: Geometry) { for (c in g.cells) { cv.save(); cv.translate(c.nx, c.ny); cv.rotate(c.rot); drawCell(cv, c); cv.restore() } }
    private val glyph = Rect()
    /** Characters of [base] dp at the size chosen for this arrangement, as long as they fit into [room]. */
    private fun type(base: Float, room: Float) = minOf(dp(base * (arr?.font ?: 1f)), room)
    private fun plain(k: Key) = k.label.length == 1 && k.flick.size < 4
    /** How large the character of a letter key is drawn on a face [room] high. */
    private fun letter(k: Key, s: String, room: Float, rose: Boolean) = if (rose) type(23f, room * .47f) else if (layout?.kind == Layout.Kind.ZHUYIN && k.near != 0) type(22f, room * .64f) else if (k.tone) type(34f, room) else type(if (s.length > 1) 20f else when (layout?.kind) { Layout.Kind.NUMBER -> 27.5f; Layout.Kind.KANA -> 26f; else -> 25.5f }, room * if (Prefs.hints && k.hint.isNotEmpty()) .78f else .86f)
    /** What the character on [c] covers before it is turned, for a frame around it. Null for keys that show more than one. */
    fun ink(c: Cell): RectF? { val k = c.key; if (k.code != K.TEXT || !plain(k)) return null; val room = c.dh - padY(c) * 2; text.textSize = letter(k, k.label, room, false); text.getTextBounds(k.label, 0, 1, glyph); val y = text.baseline(c.y + lower(k)); val w = glyph.width() / 2f; return RectF(c.x - w, y + glyph.top, c.x + w, y + glyph.bottom) }
    /** A character moves down a little for the hint above it, and the sign of a tone, which stands high, to the middle. */
    private fun lower(k: Key) = if (k.tone) dp(10f * (arr?.font ?: 1f)) else if (Prefs.hints && k.hint.isNotEmpty()) dp(if (layout?.kind == Layout.Kind.T9 || layout?.kind == Layout.Kind.ZHUYIN) 4f else 2f) else 0f
    /** Coloured like a function key. With borders the comma and the full stop are too, while the language key and what takes its place among the symbols look like letters. That is how Gboard has it. */
    fun toned(k: Key) = when (k.code) { K.TEXT -> Prefs.keyBorders && layout?.mark(k) == true; K.SPACE, K.SIDE, K.LANG -> false; K.NUM -> layout?.kind != Layout.Kind.SYMBOL; else -> true }
    private fun drawCell(cv: Canvas, c: Cell) {
        val k = c.key; if (k.code == K.HOLE) return
        val ix = padX(c); val iy = padY(c); val w = c.dw; val h = c.dh; val r = dp(theme.radius); val room = h - iy * 2; val toned = toned(k)
        val accent = k.code == K.ENTER || k.code == K.SHIFT && shift == 2 || k.code == K.CTRL && ctrl > 0
        bgPaint.color = if (accent) theme.accent else if (toned) theme.keyFn else if (k.code == K.SPACE) theme.space else theme.key
        if (!c.ghost && (Prefs.keyBorders || toned || k.code == K.SPACE)) { val rr = if (k.code == K.ENTER && h < w * 1.3f && theme.radius >= 8f) minOf(w, h) / 2 - iy else minOf(r, room / 2, w / 2 - ix); cv.drawRoundRect(ix, iy, w - ix, h - iy, rr, rr, bgPaint) }
        val fg = if (accent) theme.onAccent else if (toned) theme.onFn else theme.onKey; val dim = if (toned) theme.fnDim else theme.keyDim; val cx = w / 2; val cy = h / 2
        val icon = when (k.code) {
            K.SHIFT -> if (shift == 2) R.drawable.ic_shift_lock else R.drawable.ic_shift; K.DEL -> R.drawable.ic_backspace; K.ENTER -> if (enterText.isEmpty()) enterIcon else 0; K.EMOJI -> R.drawable.ic_emoji; K.CLIP -> R.drawable.ic_content_paste
            K.TRANSLATE -> R.drawable.ic_translate; K.LEFT -> R.drawable.ic_chevron_left; K.RIGHT -> R.drawable.ic_chevron_right; K.UP -> R.drawable.ic_expand_less; K.DOWN -> R.drawable.ic_expand_more; K.UNDO -> R.drawable.ic_undo; K.REDO -> R.drawable.ic_redo; K.SEND -> R.drawable.ic_send; K.SETTINGS -> R.drawable.ic_settings; K.HIDE -> R.drawable.ic_keyboard_hide; K.HAND -> when (screen?.mode) { dev.typemore.ime.Mode.RIGHT -> R.drawable.ic_chevron_left; dev.typemore.ime.Mode.LEFT -> R.drawable.ic_chevron_right; else -> R.drawable.ic_back_hand }; K.FULL -> R.drawable.ic_open_in_full; else -> 0 }
        if (k.code == K.SIDE) { drawSide(cv, c, ix, iy); return }
        if (k.wide) { val z = minOf(dp(26f), room * .42f); val y = iy + room * .4f; if (k.code == K.PAD_NUM) { fn.color = fg; fn.textSize = z * .7f; cv.drawText("123", cx, fn.baseline(y), fn) } else Icons.draw(cv, context, if (k.code == K.PAD_CLIP) R.drawable.ic_content_paste else R.drawable.ic_gesture, fg, cx, y, z * .85f)
            small.color = dim; small.textSize = minOf(dp(11f), room * .24f); val s = K.name(k.code); val fit = (w - ix * 2 - dp(4f)) / small.measureText(s); if (fit < 1f) small.textSize *= fit; cv.drawText(s, cx, small.baseline(iy + room * .8f), small); return }
        if (k.code == K.SHIFT && cutting && k.label.isEmpty()) { // the mark it puts between two syllables, and what for
            fn.color = dim; fn.textSize = type(17f, room * .7f); val s = if (lang == Lang.HANT) "‘詞" else "‘词"; val fit = (w - ix * 2 - dp(4f)) / fn.measureText(s); if (fit < 1f) fn.textSize *= fit; cv.drawText(s, cx, fn.baseline(cy), fn); return }
        if (k.code == K.HANT && k.label.isEmpty()) { // the kind of Chinese in use, then the other one
            val old = lang == Lang.HANT; val s = if (old) "繁" else "简"; val o = if (old) "簡" else "繁"; fn.color = fg; fn.textSize = type(16f, room * .7f); small.textSize = type(11.5f, room * .5f); small.color = dim; var a = fn.measureText(s); var b = small.measureText(o)
            val fit = (w - ix * 2 - dp(5f)) / (a + b); if (fit < 1f) { fn.textSize *= fit; small.textSize *= fit; a *= fit; b *= fit }; val x = cx - (a + b) / 2; cv.drawText(s, x + a / 2, fn.baseline(cy), fn); cv.drawText(o, x + a + b / 2, small.baseline(cy + dp(5f)), small); return }
        if (icon != 0 && k.label.isEmpty()) { Icons.draw(cv, context, icon, if (k.code == K.SHIFT && shift == 1) theme.link else if (c.ghost) theme.textDim else fg, cx, cy, if (c.ghost && k.code == K.HAND) dp(30f) else minOf(dp(23f * (arr?.font ?: 1f).coerceIn(.8f, 1.4f)), room * .8f, (w - ix * 2) * .8f)); return }
        if (k.code == K.LANG && k.label.isEmpty()) { // current language, then the one a tap leads to, centred together
            val nx = nextLang(lang); fn.color = fg; fn.textSize = type(16f, room * .7f); small.textSize = type(11.5f, room * .5f); small.color = dim; var a = fn.measureText(Lang.short[lang]); var b = if (nx == lang) 0f else small.measureText(Lang.short[nx])
            val fit = (w - ix * 2 - dp(5f)) / (a + b); if (fit < 1f) { fn.textSize *= fit; small.textSize *= fit; a *= fit; b *= fit }; val x = cx - (a + b) / 2
            cv.drawText(Lang.short[lang], x + a / 2, fn.baseline(cy), fn); if (b > 0) cv.drawText(Lang.short[nx], x + a + b / 2, small.baseline(cy + dp(5f)), small); return }
        if (k.code == K.SPACE) { fn.color = theme.onSpace; fn.textSize = type(14f, room * .7f); lines(cv, k.label.ifEmpty { if (w > dp(70f)) Lang.names[lang] else "␣" }, cx, cy, fn, w - ix * 2 - dp(4f)); return }
        val s = if (k.code == K.ENTER) enterText else if (shift != 0 && k.letter != 0) k.label.uppercase() else k.label.ifEmpty { K.name(k.code) }
        if (k.code != K.TEXT) { fn.color = fg; fn.textSize = type(16f, room * .7f); lines(cv, s, cx, cy, fn, w - ix * 2 - dp(4f)) }
        else { text.color = fg; val big = layout?.kind; val hs = Prefs.hints && k.hint.isNotEmpty(); val corner = big != Layout.Kind.T9; val y = cy + lower(k); val rose = big == Layout.Kind.KANA && k.flick.size >= 4 && Prefs.hints; text.textSize = letter(k, s, room, rose)
            lines(cv, s, cx, y, text, w - ix * 2 - dp(if (rose) 26f else 2f))
            if (hs) { small.color = dim; small.textSize = type(11.5f, room * .28f); val up = small.textSize; val off = small.nudge(k.hint); if (corner) cv.drawText(k.hint, off + w - ix - maxOf(dp(3f) + up * .36f, small.measureText(k.hint) / 2 + dp(2f)), iy + dp(3f) + up * .73f, small) else cv.drawText(k.hint, cx + off, iy + dp(4f) + up * .73f, small) }
            if (rose) { small.color = dim; small.textSize = type(10.5f, room * .24f); val fx = ix + minOf(small.textSize * .95f, w * .13f); cv.drawText(k.flick[0], fx + small.nudge(k.flick[0]), small.baseline(cy), small); cv.drawText(k.flick[1], cx + small.nudge(k.flick[1]), iy + small.textSize * .95f, small); cv.drawText(k.flick[2], w - fx + small.nudge(k.flick[2]), small.baseline(cy), small); cv.drawText(k.flick[3], cx + small.nudge(k.flick[3]), h - iy - dp(2f), small) } }
    }
    private fun lines(cv: Canvas, s: String, cx: Float, cy: Float, p: Paint, max: Float) {
        val i = s.indexOf('\n'); if (i >= 0) { p.textSize *= .82f; cv.drawText(s, 0, i, cx, p.baseline(cy - p.textSize * .58f), p); cv.drawText(s, i + 1, s.length, cx, p.baseline(cy + p.textSize * .58f), p); return }
        val w = p.measureText(s); if (w > max) p.textSize *= max / w; cv.drawText(s, cx + p.nudge(s), p.baseline(cy), p)
    }
    private val sideDefault = arrayOf("，", "。", "？", "！", "、")
    private val sideItems get() = if (side.isEmpty()) sideDefault else side
    private fun sideStep(c: Cell) = (c.dh - dp(8f)) / 4.4f
    private fun drawSide(cv: Canvas, c: Cell, ix: Float, iy: Float) {
        cv.save(); cv.clipRect(ix, iy, c.dw - ix, c.dh - iy); val st = sideStep(c); text.color = if (side.isEmpty()) theme.onKey else theme.link
        for ((i, s) in sideItems.withIndex()) { val y = iy + st * (i + .5f) - sideScroll; if (y < -st || y > c.dh + st) continue; text.textSize = type(if (side.isEmpty()) 21.5f else 18.5f, st * .8f); val w = text.measureText(s); if (w > c.dw - ix * 2 - dp(4f)) text.textSize *= (c.dw - ix * 2 - dp(4f)) / w; cv.drawText(s, c.dw / 2 + text.nudge(s), text.baseline(y), text) }
        cv.restore()
    }

    override fun onDraw(c: Canvas) {
        val g = geo ?: return
        val dx = slideX; val apart = 1f - minOf(1f, abs(dx) / dp(50f)) // extra keys do not travel: they fade in on their new side
        if (!c.isHardwareAccelerated) { for (k in g.cells) { if (k.extra && (apart <= 0f || covered > .5f && under(k))) continue; c.save(); c.translate(k.nx + if (k.extra) 0f else dx, k.ny); c.rotate(k.rot); drawCell(c, k); c.restore() }; return }
        // Hiding the window frees its drawing resources, and what was recorded in these nodes goes with them.
        for (k in g.cells) if (!k.node.hasDisplayList()) record(k)
        val o = old
        if (o != null && fade < 1f) for (k in o.cells) { if (!k.node.hasDisplayList()) continue; /* A key that another one covers stays until that is there, so that nothing shines through. */ k.node.alpha = if (g.covers(k)) 1f else 1f - fade; c.drawRenderNode(k.node) }
        if (morph != 1f || mv != 0f) for (k in g.cells) { val q = 1f - morph; val n = k.node; n.translationX = k.nx + k.fx * q; n.translationY = k.ny + k.fy * q; n.rotationZ = k.rot + k.frot * q; n.scaleX = 1f + (k.fsx - 1f) * q; n.scaleY = 1f + (k.fsy - 1f) * q }
        if (dx != 0f) { c.save(); c.translate(dx, 0f) }
        for (k in g.cells) { if (k.extra) break; if (turning < 1f && k.key.letter != 0 && k.back.hasDisplayList()) { k.back.alpha = 1f; c.drawRenderNode(k.back); k.node.alpha = turning } else if (o != null) k.node.alpha = fade else if (k.node.alpha != 1f) k.node.alpha = 1f; c.drawRenderNode(k.node) }
        if (dx != 0f) c.restore()
        for (i in g.cells.indices.reversed()) { val k = g.cells[i]; if (!k.extra) break; val a = (if (o != null) fade else 1f) * apart * if (under(k)) 1f - covered else 1f; if (k.node.alpha != a) k.node.alpha = a; c.drawRenderNode(k.node) }
        for (p in presses) if (p.a > 0f) { p.node.alpha = p.a; c.drawRenderNode(p.node) }
    }

    private fun press(cell: Cell): Press {
        val p = presses.firstOrNull { it.cell === cell } ?: presses.firstOrNull { it.cell == null } ?: presses.first { !it.down || it === presses[9] }
        p.cell = cell; p.a = 1f; p.down = true; val w = cell.dw.toInt(); val h = cell.dh.toInt(); val n = p.node; seat(n, cell, w, h)
        val cv = n.beginRecording(w, h); val ix = padX(cell); val iy = padY(cell); val r = if (cell.key.code == K.ENTER && cell.dh < cell.dw * 1.3f && theme.radius >= 8f) minOf(cell.dw, cell.dh) / 2 - iy else minOf(dp(theme.radius), cell.dh / 2 - iy, cell.dw / 2 - ix); bgPaint.color = theme.press; if (cell.key.code != K.SIDE) cv.drawRoundRect(ix, iy, w - ix, h - iy, r, r, bgPaint); n.endRecording()
        invalidate(); return p
    }
    private fun release(p: Press?) { if (p != null && p.down) { p.down = false; Ticker.start(this) } }

    // ---------------------------------------------------------------- touch

    private val ui = Handler(Looper.getMainLooper())
    private enum class M { IDLE, TAP, GLIDE, MENU, CURSOR, DELETE, REPEAT, SHIFT, SIDE, DEAD }
    private inner class Touch : Runnable {
        var id = -1; var cell: Cell? = null; var x0 = 0f; var y0 = 0f; var x = 0f; var y = 0f; var mode = M.IDLE; var press: Press? = null; var bubble = 0; var reps = 0; var steps = 0; var flick = -1; var used = false; /** Lifted now, it cuts what is being spelled. */ var cut = false; var scroll0 = 0f; var t0 = 0L
        override fun run() {
            val c = cell ?: return
            when (mode) {
                M.TAP -> if (c.key.code == K.DEL) { mode = M.REPEAT; reps = 0; ui.postDelayed(this, 40) } else {
                    val more = c.key.more.let { m -> if (shift != 0 && c.key.letter != 0) m.map { if (it.length == 1) it.uppercase() else it } else m }
                    if (more.isNotEmpty() && c.key.code == K.TEXT || c.key.code == K.SPACE && more.isNotEmpty() || c.key.code == K.SEP) { overlay.hide(bubble); if (overlay.openMenu(ox + c.x, oy + c.y - c.dh / 2, c.dw, c.dh, more)) { mode = M.MENU; tap(HapticFeedbackConstants.LONG_PRESS) } }
                    else if (c.key.code != K.TEXT) { mode = M.DEAD; tap(HapticFeedbackConstants.LONG_PRESS); host.onHold(c.key) } }
                M.SHIFT -> if (cut) { cut = false; shift = 1; lastShift = 0L; tap(HapticFeedbackConstants.LONG_PRESS) }
                M.REPEAT -> { reps++; host.onRepeat(c.key, reps); if (reps % 2 == 1) tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE); ui.postDelayed(this, if (reps < 12) 60 else 38) }
                else -> {}
            }
        }
    }
    private val pool = Array(10) { Touch() }
    private val ox get() = left.toFloat(); private val oy get() = top.toFloat()
    private val path = FloatArray(2 * POINTS); private var points = 0; private var at = 0L; private var from = 0L; private var lastSent = 0L; private var glider: Touch? = null
    private var lastShift = 0L
    val isTouched: Boolean get() = pool.any { it.mode != M.IDLE }

    private fun tap(kind: Int) { if (Prefs.haptic > 0) performHapticFeedback(kind) }
    private fun find(id: Int) = pool.firstOrNull { it.id == id && it.mode != M.IDLE }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        at = e.eventTime
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { val i = e.actionIndex; down(e.getPointerId(i), e.getX(i), e.getY(i)); host.onTouch(true); watcher?.look(left + e.getX(i), top + e.getY(i), true) }
            MotionEvent.ACTION_MOVE -> { watcher?.look(left + e.x, top + e.y, false); for (i in 0 until e.pointerCount) { val t = find(e.getPointerId(i)) ?: continue
                if (t.mode == M.GLIDE) { for (h in 0 until e.historySize) { if (times != null) at = e.getHistoricalEventTime(h); add(e.getHistoricalX(i, h), e.getHistoricalY(i, h)) }; at = e.eventTime }
                move(t, e.getX(i), e.getY(i)) } }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> { val i = e.actionIndex; find(e.getPointerId(i))?.let { it.x = e.getX(i); it.y = e.getY(i); up(it) }; if (e.actionMasked == MotionEvent.ACTION_UP) { cancelTouches(); host.onTouch(false) } }
            MotionEvent.ACTION_CANCEL -> { cancelTouches(); host.onTouch(false) }
        }
        return true
    }
    fun cancelTouches() { for (t in pool) if (t.mode != M.IDLE) { if (t.mode == M.DELETE) host.onDeleteDrag(0, true); if (t.mode == M.MENU) overlay.closeMenu(); if (t.mode == M.GLIDE) { overlay.trailEnd(); glider = null }; end(t) } }
    private fun end(t: Touch) { ui.removeCallbacks(t); overlay.hide(t.bubble); release(t.press); t.press = null; t.mode = M.IDLE; t.id = -1; t.cell = null }

    private fun down(id: Int, x: Float, y: Float) {
        if (glider != null) return
        // Two-thumb typing: the next finger landing completes the previous key.
        for (t in pool) if (t.mode == M.TAP) up(t) else if (t.mode == M.SHIFT) { t.used = true; if (t.cut) { t.cut = false; shift = 1 } }
        val c = geo?.hit(x, y)?.takeIf { !gap(it, x, y) } ?: run { between(x, y); return }; gapAt = 0L; val t = pool.first { it.mode == M.IDLE }; val k = c.key
        t.id = id; t.t0 = at; t.cell = c; t.x0 = x; t.y0 = y; t.x = x; t.y = y; t.mode = M.TAP; t.steps = 0; t.flick = -1; t.used = false; t.cut = false; t.bubble = 0; t.press = press(c); tap(HapticFeedbackConstants.KEYBOARD_TAP); if (Prefs.sound) playSoundEffect(0)
        when (k.code) {
            K.SHIFT -> if (cutting) { t.mode = M.SHIFT; t.cut = true; ui.postDelayed(t, Prefs.longPressMs.toLong()) } else { t.mode = M.SHIFT; val now = SystemClock.uptimeMillis(); t.steps = shift; shift = if (shift == 0) 1 else if (shift == 1 && now - lastShift < 320) 2 else 0; lastShift = now }
            K.SIDE -> { t.mode = M.SIDE; t.scroll0 = sideScroll }
            K.DEL -> { host.onKey(k, "", 0); ui.postDelayed(t, 340) }
            K.ENTER -> if (enterHold) ui.postDelayed(t, Prefs.longPressMs.toLong())
            else -> { if (k.code == K.TEXT && Prefs.preview) t.bubble = overlay.show(ox + c.x, oy + c.y - c.dh / 2, c.dw, c.dh, shown(k)); ui.postDelayed(t, Prefs.longPressMs.toLong()) }
        }
    }
    // The touchpad between the halves, see Pad. While it is there, the keys somebody put into that space are gone.
    private var cover: RectF? = null; private var covered = 0f
    /** Keys in the empty space under [r] fade away as [a] goes to 1. */
    fun cover(r: RectF?, a: Float) { cover = r; covered = a; invalidate() }
    private fun under(c: Cell): Boolean { val r = cover ?: return false; return c.extra && covered > 0f && c.l < r.right && c.r > r.left && c.t < r.bottom && c.b > r.top }
    /** What is between the halves, in px of this view, without the space bar when that bridges them. */
    fun gap(): RectF? { val a = arr ?: return null; val s = screen ?: return null; if (!s.split) return null; val z = a.zones(s)[2]; return RectF(dp(z.l), dp(z.t), dp(z.r), dp(z.b)) }
    private var gapAt = 0L; private var gapX = 0f; private var gapY = 0f
    /** Keys also take what lands beside them. In a narrow gap that would be all of it, so there they leave the middle to the touchpad. */
    private fun gap(c: Cell, x: Float, y: Float): Boolean { if (under(c)) return true; if (!Prefs.pad || c.extra) return false; val g = gap() ?: return false; val d = g.width() * .3f; return g.contains(x, y) && c.dist(x, y) > d * d }
    private fun between(x: Float, y: Float) {
        if (!Prefs.pad || gap()?.contains(x, y) != true) return; val now = SystemClock.uptimeMillis()
        if (gapAt != 0L && now - gapAt < 380 && hypot(x - gapX, y - gapY) < dp(48f)) { gapAt = 0L; host.onGap(x, y) } else { gapAt = now; gapX = x; gapY = y }
    }
    private fun shown(k: Key) = if (shift != 0 && k.letter != 0) k.text.uppercase() else k.text.takeIf { layout?.kind != Layout.Kind.T9 } ?: k.label

    private fun move(t: Touch, x: Float, y: Float) {
        t.x = x; t.y = y; val c = t.cell ?: return; val dx = x - t.x0; val dy = y - t.y0; val k = c.key
        when (t.mode) {
            M.TAP -> {
                val far = hypot(dx, dy); if (far > dp(12f) && k.flick.isEmpty()) ui.removeCallbacks(t)
                if (k.code == K.SPACE && abs(dx) > dp(14f)) { ui.removeCallbacks(t); t.mode = M.CURSOR; t.x0 = x; t.steps = 0; return }
                if (k.code == K.DEL && dx < -dp(18f)) { ui.removeCallbacks(t); t.mode = M.DELETE; t.steps = 0; return }
                // Up is where the key has its upper edge. The nine keys are mostly tapped, and in a hurry, so there it takes a clearer movement.
                val kx = c.across(dx, dy); val ky = c.down(dx, dy)
                if (k.flick.isNotEmpty()) { val f = if (far < minOf(c.w, c.h) * if (k.nine) .4f else .28f) -1 else if (abs(kx) > abs(ky)) (if (kx < 0) 0 else 2) else if (ky < 0) 1 else 3; if (f != t.flick) { t.flick = f; if (f >= 0) ui.removeCallbacks(t); overlay.retext(t.bubble, k.flick.getOrElse(f) { "" }.let { if (k.nine) it.uppercase() else it }.ifEmpty { shown(k) }) }; return }
                if (k.code == K.ENTER && enterUp != 0) { val on = ky < -c.h * .45f && abs(kx) < c.w * .8f; if (on != (t.flick == 9)) { t.flick = if (on) 9 else -1; tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE); if (on) t.bubble = overlay.show(ox + c.x, oy + c.y - c.dh / 2, maxOf(c.dw, dp(52f)), c.dh, "").also { overlay.picture(it, enterUp) } else overlay.hide(t.bubble) }; return }
                val g = geo ?: return
                if (Prefs.glide && g.layout.kind == Layout.Kind.QWERTY && k.letter != 0 && !c.extra && glider == null && canGlide) {
                    if (far > g.unit * .62f && g.hit(x, y).let { it !== c && it?.key?.letter != 0 }) { ui.removeCallbacks(t); overlay.hide(t.bubble); release(t.press); t.mode = M.GLIDE; glider = t; points = 0; lastSent = SystemClock.uptimeMillis(); overlay.trailStart(); val now = at; at = t.t0; from = at; add(t.x0, t.y0); at = now; add(x, y) }
                } else if (k.code == K.TEXT) {
                    if (!Prefs.glide && ky < -c.h * .45f && abs(kx) < c.w * .8f && k.hint.isNotEmpty()) { if (t.flick != 9) { t.flick = 9; overlay.retext(t.bubble, k.hint) }; return } else if (t.flick == 9) { t.flick = -1; overlay.retext(t.bubble, shown(k)) }
                    // Slid onto the neighbour before letting go: follow the finger.
                    val n = g.hit(x, y); if (n != null && n !== c && n.key.code == K.TEXT && n.dist(x, y) == 0f && c.dist(x, y) > dp(6f) * dp(6f)) { overlay.hide(t.bubble); release(t.press); t.cell = n; t.x0 = x; t.y0 = y; t.press = press(n); if (Prefs.preview) t.bubble = overlay.show(ox + n.x, oy + n.y - n.dh / 2, n.dw, n.dh, shown(n.key)); ui.removeCallbacks(t); ui.postDelayed(t, Prefs.longPressMs.toLong()) }
                }
            }
            M.GLIDE -> { add(x, y); val now = SystemClock.uptimeMillis(); if (now - lastSent > 75 && points > 5) { lastSent = now; host.onGlide(path, points, false) } }
            M.MENU -> if (overlay.moveMenu(ox + x, oy + y)) tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
            M.CURSOR -> { val s = (dx / dp(9f)).toInt(); if (s != t.steps) { host.onCursor(s - t.steps); t.steps = s; tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE) } }
            M.DELETE -> { val s = maxOf(0, ((-dx - dp(18f)) / dp(11f)).toInt()); if (s != t.steps) { t.steps = s; host.onDeleteDrag(s, false); tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE) } }
            M.SIDE -> { val max = maxOf(0f, sideItems.size * sideStep(c) - (c.dh - dp(9f))); if (abs(dy) > dp(6f)) t.used = true; val s = (t.scroll0 - dy).coerceIn(0f, max); if (s != sideScroll) { sideScroll = s; record(c); invalidate() } }
            else -> {}
        }
    }
    var canGlide = true

    private fun up(t: Touch) {
        val c = t.cell; val k = c?.key; val mode = t.mode
        val g = geo; if (c != null && k != null && g != null) when (mode) {
            M.TAP -> if (k.code == K.ENTER && t.flick == 9) host.onEnterUp() else if (k.code != K.DEL) { val s = when { t.flick == 9 -> k.hint; t.flick >= 0 -> k.flick.getOrElse(t.flick) { "" }.ifEmpty { k.text }; shift != 0 && k.letter != 0 -> k.text.uppercase(); else -> k.text }
                val near = if (k.near != 0 && t.flick < 0 && !c.extra) { val dx = t.x - c.x; val dy = t.y - c.y; touches.saw(k.near, c.across(dx, dy) / c.dw, c.down(dx, dy) / c.dh); near(c, t.x, t.y) } else 0L
                tapX = g.flatX(t.x) / g.unit; tapY = t.y / g.rowH; host.onKey(k, s, near); tapX = Float.NaN; tapY = Float.NaN; if (shift == 1 && k.code == K.TEXT) shift = 0 }
            M.SHIFT -> if (t.cut) host.onKey(Key(K.SEP), "", 0) else if (t.used && shift == 1) shift = 0
            M.MENU -> overlay.closeMenu()?.let { host.onPick(it); if (shift == 1) shift = 0 }
            M.GLIDE -> { add(t.x, t.y); overlay.trailEnd(); glider = null; host.onGlide(path, points, true) }
            M.DELETE -> host.onDeleteDrag(t.steps, true)
            M.SIDE -> if (!t.used) { val i = ((c.down(t.x - c.nx, t.y - c.ny) - dp(4.5f) + sideScroll) / sideStep(c)).toInt(); if (i in sideItems.indices) { if (side.isEmpty()) host.onKey(Key(text = sideItems[i]), sideItems[i], 0) else host.onSide(i) } }
            else -> {}
        }
        if (k?.code == K.DEL) touches.undo()
        end(t)
    }

    private fun add(x: Float, y: Float) {
        val g = geo ?: return; if (points >= path.size / 2) return
        val fx = g.flatX(x) / g.unit; val fy = y / g.rowH; if (points > 0 && hypot(fx - path[points * 2 - 2], fy - path[points * 2 - 1]) < .04f) return
        path[points * 2] = fx; path[points * 2 + 1] = fy; times?.set(points, (at - from).toInt()); points++; if (Prefs.trail) overlay.trailAdd(ox + x, oy + y)
    }

    /** How plausible it is that a neighbouring key was meant, given where the finger landed. */
    private fun near(hit: Cell, x: Float, y: Float): Long {
        val g = geo ?: return 0; val inv = 1f / (2 * SPREAD * SPREAD); val d0 = touches.dist(hit, x, y); var out = 0L; var n = 0
        // Chinese weighs every reading of every touch, so standing still it only gets the plausible ones; while walking it gets them all.
        val tight = Lang.han(lang) && !walking; val limit = if (tight) 5f else 31f; val cap = if (tight) 2 else 4; val best = FloatArray(4) { 99f }; val who = IntArray(4)
        for (c in g.cells) { if (c === hit || c.extra || c.key.near == 0 || c.key.near == hit.key.near || abs(c.x - x) > c.w * 1.6f || abs(c.y - y) > c.h * 1.6f) continue
            val cost = (.3f + (touches.dist(c, x, y) - d0) * inv).coerceIn(.25f, 31f); if (cost > limit) continue; var i = 3; if (cost >= best[3]) continue; while (i > 0 && best[i - 1] > cost) { best[i] = best[i - 1]; who[i] = who[i - 1]; i-- }; best[i] = cost; who[i] = c.key.near }
        while (n < cap && who[n] != 0) { out = out or ((who[n].toLong() or ((best[n] * 8).toLong() shl 8)) shl (n * 16)); n++ }
        return out
    }
}

/**
 * Where this person really hits each key. Thumbs land low and towards the palm, differently for each
 * hand; the running mean of the offset shifts key centres when judging ambiguous touches.
 */
class TouchModel {
    private var bucket = ""; /** a to z, then ㄅ to ㄩ. */ private val o = FloatArray((26 + 37) * 2); private fun slot(near: Int) = if (near < 0x80) near - 'a'.code else near - 0x80 + 26; private var pend = -1; private var px = 0f; private var py = 0f; private var dirty = false
    fun use(b: String) { if (b == bucket) return; save(); bucket = b; val s = Prefs.sp.getString("touch_$b", null)?.split(','); for (i in o.indices) o[i] = s?.getOrNull(i)?.toFloatOrNull() ?: 0f }
    fun saw(near: Int, dx: Float, dy: Float) { apply(); pend = slot(near); px = dx; py = dy }
    /** The user deleted it: that touch was a mistake and teaches nothing. */
    fun undo() { pend = -1 }
    private fun apply() { val i = pend; if (i < 0 || !Prefs.learn) return; pend = -1; dirty = true; o[i * 2] = (o[i * 2] + (px - o[i * 2]) * .03f).coerceIn(-.18f, .18f); o[i * 2 + 1] = (o[i * 2 + 1] + (py - o[i * 2 + 1]) * .03f).coerceIn(-.18f, .18f) }
    fun dist(c: Cell, x: Float, y: Float): Float { val i = slot(c.key.near); val ex = x - c.x; val ey = y - c.y; val dx = c.across(ex, ey) / c.dw - o[i * 2]; val dy = c.down(ex, ey) / c.dh - o[i * 2 + 1]; return dx * dx + dy * dy }
    fun forget() { o.fill(0f); pend = -1; dirty = false }
    /** What is stored was exchanged. */ fun reload() { dirty = false; val b = bucket; bucket = ""; use(b) }
    fun save() { if (!dirty || bucket.isEmpty()) return; dirty = false; Prefs.sp.edit().putString("touch_$bucket", o.joinToString(",") { "%.3f".format(java.util.Locale.ROOT, it) }).apply() }
}
