package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import kotlin.math.abs
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, var theme: Theme, private val overlay: Overlay, private val host: Host) : View(ctx), Ticker.Anim {
    interface Host {
        /** [near] packs up to four neighbouring letters: 8 bits letter + 8 bits cost (1/8 nat) each. */
        fun onKey(key: Key, text: String, near: Long)
        fun onHold(key: Key)
        fun onRepeat(key: Key, count: Int)
        fun onCursor(dx: Int)
        fun onDeleteDrag(chars: Int, done: Boolean)
        fun onGlide(path: FloatArray, points: Int, done: Boolean)
        fun onLetters(xy: FloatArray?)
        fun onSide(index: Int)
        fun onTouch(down: Boolean)
    }

    // ---- content
    private var layout: Layout? = null; private var geo: Geometry? = null; private var old: Geometry? = null
    private var split = false; private var gap = 0f
    var shift = 0; set(v) { if (field != v) { field = v; relabel(false) } }
    var lang = Lang.ZH; private set
    private var enterIcon = R.drawable.ic_keyboard_return; private var enterText = ""
    var side: Array<String> = emptyArray(); set(v) { if (!field.contentEquals(v)) { field = v; sideScroll = 0f; relabel(true) } }
    private var sideScroll = 0f
    var walking = false
    /** Assumed scatter of touches in key widths, tuned with `typemore-tools eval-tap`. */
    private companion object { const val SPREAD = .38f }
    val touches = TouchModel()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG); private val text = textPaint(dp(23f)); private val small = textPaint(dp(10.5f)); private val fn = textPaint(dp(14.5f), medium)

    // ---- animation state
    private var morph = 1f; private var fade = 1f
    private class Press { var cell: Cell? = null; var a = 0f; var down = false; val node = RenderNode("press") }
    private val presses = Array(10) { Press() }

    fun setKeys(l: Layout, language: Int, isSplit: Boolean, gapPx: Float, animate: Boolean) {
        if (l === layout && language == lang && isSplit == split && gapPx == gap) return
        lang = language; layout = l; split = isSplit; gap = gapPx; if (width > 0 && height > 0) rebuild(animate)
    }
    fun setEnter(icon: Int, label: String) { if (icon != enterIcon || label != enterText) { enterIcon = icon; enterText = label; relabel(true) } }
    fun restyle(t: Theme) { theme = t; geo?.cells?.forEach(::record); invalidate() }
    val geometry get() = geo
    val current get() = layout

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (w > 0 && h > 0) rebuild(false) }

    private fun rebuild(animate: Boolean) {
        val l = layout ?: return; cancelTouches(); val prev = geo
        val g = Geometry.build(l, width.toFloat(), height.toFloat(), split, gap, Prefs.dupKeys, Prefs.splitSpace); geo = g; for (c in g.cells) record(c)
        old = null; morph = 1f; fade = 1f
        if (animate && prev != null) {
            if (prev.layout === l || prev.layout.id == l.id) { // same keys, new places: every key travels
                val used = BooleanArray(prev.cells.size)
                for (c in g.cells) { var bi = -1; var bd = Float.MAX_VALUE; for ((i, p) in prev.cells.withIndex()) if (p.key.code == c.key.code && p.key.text == c.key.text) { val d = abs(p.cx - c.cx) + if (used[i]) 1f else 0f; if (d < bd) { bd = d; bi = i } }
                    if (bi >= 0) { used[bi] = true; val p = prev.cells[bi]; c.fx = p.l - c.l; c.fy = p.t - c.t; c.fsx = p.w / c.w; c.fsy = p.h / c.h } else { c.fx = 0f; c.fy = 0f; c.fsx = 1f; c.fsy = 1f } }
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
        for (p in presses) if (!p.down && p.a > 0f) { p.a = maxOf(0f, p.a - dt * 7f); if (p.a > 0f) live = true else p.cell = null }
        invalidate(); return live
    }
    private fun place() { geo?.cells?.forEach { it.node.scaleX = 1f; it.node.scaleY = 1f; it.node.translationX = it.l; it.node.translationY = it.t } }

    // ---------------------------------------------------------------- drawing

    private fun relabel(all: Boolean) { geo?.cells?.forEach { if (all || it.key.letter != 0 || it.key.code == K.SHIFT) record(it) }; invalidate() }

    private fun record(c: Cell) {
        val n = c.node; val w = c.w.toInt(); val h = c.h.toInt(); n.setPosition(0, 0, w, h); n.pivotX = 0f; n.pivotY = 0f; n.translationX = c.l; n.translationY = c.t
        val cv = n.beginRecording(w, h); try { drawCell(cv, c) } finally { n.endRecording() }
    }
    private val fnKey get() = dp(if (geo?.layout?.kind == Layout.Kind.QWERTY) 2.6f else 3f)
    private fun drawCell(cv: Canvas, c: Cell) {
        val k = c.key; if (k.code == K.HOLE) return
        val ix = fnKey; val iy = minOf(dp(4.5f), c.h * .09f); val w = c.w; val h = c.h; val r = dp(8f); val func = k.code != K.TEXT && k.code != K.SPACE && k.code != K.SIDE
        val accent = k.code == K.ENTER || k.code == K.SHIFT && shift == 2
        bgPaint.color = if (accent) theme.accent else if (func) theme.keyFn else theme.key
        if (Prefs.keyBorders || func || k.code == K.SPACE) { val rr = if (k.code == K.ENTER && c.h < c.w * 1.3f) minOf(w, h) / 2 - iy else r; cv.drawRoundRect(ix, iy, w - ix, h - iy, rr, rr, bgPaint) }
        val fg = if (accent) theme.onAccent else theme.text; val cx = w / 2; val cy = h / 2
        val icon = when (k.code) {
            K.SHIFT -> if (shift == 2) R.drawable.ic_shift_lock else R.drawable.ic_shift; K.DEL -> R.drawable.ic_backspace; K.ENTER -> if (enterText.isEmpty()) enterIcon else 0; K.EMOJI -> R.drawable.ic_emoji; K.CLIP -> R.drawable.ic_content_paste
            K.TRANSLATE -> R.drawable.ic_translate; K.LEFT -> R.drawable.ic_chevron_left; K.RIGHT -> R.drawable.ic_chevron_right; K.UNDO -> R.drawable.ic_undo; K.REDO -> R.drawable.ic_redo; K.SETTINGS -> R.drawable.ic_settings; K.HIDE -> R.drawable.ic_keyboard_hide; K.HAND -> R.drawable.ic_swap_horiz; else -> 0 }
        if (k.code == K.SIDE) { drawSide(cv, c, ix, iy); return }
        if (icon != 0 && k.label.isEmpty()) { Icons.draw(cv, context, icon, if (k.code == K.SHIFT && shift == 1) theme.accent else fg, cx, cy, dp(22f)); return }
        if (k.code == K.LANG && k.label.isEmpty()) { // current language, then the one a tap leads to, centred together
            val nx = nextLang(lang); fn.color = fg; fn.textSize = dp(15f); small.textSize = dp(10.5f); small.color = theme.textDim; val a = fn.measureText(Lang.short[lang]); val b = if (nx == lang) 0f else small.measureText(Lang.short[nx]); val x = cx - (a + b) / 2
            cv.drawText(Lang.short[lang], x + a / 2, fn.baseline(cy), fn); if (b > 0) cv.drawText(Lang.short[nx], x + a + b / 2, small.baseline(cy + dp(5f)), small); return }
        if (k.code == K.SPACE) { fn.color = theme.textDim; fn.textSize = dp(13f); cv.drawText(k.label.ifEmpty { if (c.w > dp(70f)) Lang.names[lang] else "␣" }, cx, fn.baseline(cy), fn); return }
        val s = if (k.code == K.ENTER) enterText else if (shift != 0 && k.letter != 0) k.label.uppercase() else k.label.ifEmpty { K.names[k.code] ?: "" }
        if (func) { fn.color = fg; fn.textSize = dp(15f); lines(cv, s, cx, cy, fn, w - ix * 2 - dp(4f)) }
        else { text.color = fg; val big = layout?.kind; text.textSize = dp(if (s.length > 1) 18f else if (big == Layout.Kind.NUMBER) 25f else if (big == Layout.Kind.KANA) 24f else 23f); val hs = Prefs.hints && k.hint.isNotEmpty(); val y = if (hs && k.letter == 0) cy + dp(4f) else cy + if (hs) dp(2f) else 0f; val rose = big == Layout.Kind.KANA && k.flick.size >= 4 && Prefs.hints; if (rose) text.textSize = minOf(dp(21f), h * .37f); lines(cv, s, cx, y, text, w - ix * 2 - dp(if (rose) 32f else 2f))
            if (hs) { small.color = theme.textDim; small.textSize = dp(10.5f); if (k.letter != 0) cv.drawText(k.hint, w - ix - dp(7f), iy + dp(11f), small) else cv.drawText(k.hint, cx, iy + dp(12f), small) }
            if (rose) { small.color = theme.textDim; small.textSize = dp(9.5f); cv.drawText(k.flick[0], ix + dp(9f), small.baseline(cy), small); cv.drawText(k.flick[1], cx, iy + dp(9f), small); cv.drawText(k.flick[2], w - ix - dp(9f), small.baseline(cy), small); cv.drawText(k.flick[3], cx, h - iy - dp(2f), small) } }
    }
    private fun lines(cv: Canvas, s: String, cx: Float, cy: Float, p: Paint, max: Float) {
        val i = s.indexOf('\n'); if (i >= 0) { p.textSize *= .82f; cv.drawText(s, 0, i, cx, p.baseline(cy - p.textSize * .58f), p); cv.drawText(s, i + 1, s.length, cx, p.baseline(cy + p.textSize * .58f), p); return }
        val w = p.measureText(s); if (w > max) p.textSize *= max / w; cv.drawText(s, cx, p.baseline(cy), p)
    }
    private val sideDefault = arrayOf("，", "。", "？", "！", "、")
    private val sideItems get() = if (side.isEmpty()) sideDefault else side
    private fun sideStep(c: Cell) = (c.h - dp(8f)) / 4.4f
    private fun drawSide(cv: Canvas, c: Cell, ix: Float, iy: Float) {
        cv.save(); cv.clipRect(ix, iy, c.w - ix, c.h - iy); val st = sideStep(c); text.color = if (side.isEmpty()) theme.text else theme.accent
        for ((i, s) in sideItems.withIndex()) { val y = iy + st * (i + .5f) - sideScroll; if (y < -st || y > c.h + st) continue; text.textSize = dp(if (side.isEmpty()) 20f else 17f); val w = text.measureText(s); if (w > c.w - ix * 2 - dp(4f)) text.textSize *= (c.w - ix * 2 - dp(4f)) / w; cv.drawText(s, c.w / 2, text.baseline(y), text) }
        cv.restore()
    }

    override fun onDraw(c: Canvas) {
        val g = geo ?: return
        if (!c.isHardwareAccelerated) { for (k in g.cells) { c.save(); c.translate(k.l, k.t); drawCell(c, k); c.restore() }; return }
        // Hiding the window frees its drawing resources, and what was recorded in these nodes goes with them.
        for (k in g.cells) if (!k.node.hasDisplayList()) record(k)
        val o = old
        if (o != null && fade < 1f) for (k in o.cells) { k.node.alpha = 1f - fade; c.drawRenderNode(k.node) }
        if (morph != 1f || mv != 0f) for (k in g.cells) { val q = 1f - morph; val n = k.node; n.translationX = k.l + k.fx * q; n.translationY = k.t + k.fy * q; n.scaleX = 1f + (k.fsx - 1f) * q; n.scaleY = 1f + (k.fsy - 1f) * q }
        for (k in g.cells) { if (o != null) k.node.alpha = fade else if (k.node.alpha != 1f) k.node.alpha = 1f; c.drawRenderNode(k.node) }
        for (p in presses) if (p.a > 0f) { p.node.alpha = p.a; c.drawRenderNode(p.node) }
    }

    private fun press(cell: Cell): Press {
        val p = presses.firstOrNull { it.cell === cell } ?: presses.firstOrNull { it.cell == null } ?: presses.first { !it.down || it === presses[9] }
        p.cell = cell; p.a = 1f; p.down = true; val w = cell.w.toInt(); val h = cell.h.toInt(); val n = p.node; n.setPosition(0, 0, w, h); n.translationX = cell.l; n.translationY = cell.t
        val cv = n.beginRecording(w, h); val iy = minOf(dp(4.5f), cell.h * .09f); val r = if (cell.key.code == K.ENTER && cell.h < cell.w * 1.3f) minOf(cell.w, cell.h) / 2 - iy else dp(8f); bgPaint.color = theme.press; if (cell.key.code != K.SIDE) cv.drawRoundRect(fnKey, iy, w - fnKey, h - iy, r, r, bgPaint); n.endRecording()
        invalidate(); return p
    }
    private fun release(p: Press?) { if (p != null && p.down) { p.down = false; Ticker.start(this) } }

    // ---------------------------------------------------------------- touch

    private val ui = Handler(Looper.getMainLooper())
    private enum class M { IDLE, TAP, GLIDE, MENU, CURSOR, DELETE, REPEAT, SHIFT, SIDE, DEAD }
    private inner class Touch : Runnable {
        var id = -1; var cell: Cell? = null; var x0 = 0f; var y0 = 0f; var x = 0f; var y = 0f; var mode = M.IDLE; var press: Press? = null; var bubble = 0; var reps = 0; var steps = 0; var flick = -1; var used = false; var scroll0 = 0f
        override fun run() {
            val c = cell ?: return
            when (mode) {
                M.TAP -> if (c.key.code == K.DEL) { mode = M.REPEAT; reps = 0; ui.postDelayed(this, 40) } else {
                    val more = c.key.more.let { m -> if (shift != 0 && c.key.letter != 0) m.map { if (it.length == 1) it.uppercase() else it } else m }
                    if (more.isNotEmpty() && c.key.code == K.TEXT || c.key.code == K.SPACE && more.isNotEmpty() || c.key.code == K.SEP) { overlay.hide(bubble); if (overlay.openMenu(ox + c.cx, oy + c.t, c.w, c.h, more)) { mode = M.MENU; tap(HapticFeedbackConstants.LONG_PRESS) } }
                    else if (c.key.code != K.TEXT) { mode = M.DEAD; tap(HapticFeedbackConstants.LONG_PRESS); host.onHold(c.key) } }
                M.REPEAT -> { reps++; host.onRepeat(c.key, reps); if (reps % 2 == 1) tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE); ui.postDelayed(this, if (reps < 12) 60 else 38) }
                else -> {}
            }
        }
    }
    private val pool = Array(10) { Touch() }
    private val ox get() = left.toFloat(); private val oy get() = top.toFloat()
    private val path = FloatArray(2 * 1024); private var points = 0; private var lastSent = 0L; private var glider: Touch? = null
    private var lastShift = 0L
    val isTouched: Boolean get() = pool.any { it.mode != M.IDLE }

    private fun tap(kind: Int) { if (Prefs.haptic > 0) performHapticFeedback(kind) }
    private fun find(id: Int) = pool.firstOrNull { it.id == id && it.mode != M.IDLE }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { val i = e.actionIndex; down(e.getPointerId(i), e.getX(i), e.getY(i)); host.onTouch(true) }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) { val t = find(e.getPointerId(i)) ?: continue
                if (t.mode == M.GLIDE) for (h in 0 until e.historySize) add(e.getHistoricalX(i, h), e.getHistoricalY(i, h))
                move(t, e.getX(i), e.getY(i)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> { val i = e.actionIndex; find(e.getPointerId(i))?.let { it.x = e.getX(i); it.y = e.getY(i); up(it) }; if (e.actionMasked == MotionEvent.ACTION_UP) { cancelTouches(); host.onTouch(false) } }
            MotionEvent.ACTION_CANCEL -> { cancelTouches(); host.onTouch(false) }
        }
        return true
    }
    fun cancelTouches() { for (t in pool) if (t.mode != M.IDLE) { if (t.mode == M.MENU) overlay.closeMenu(); if (t.mode == M.GLIDE) { overlay.trailEnd(); glider = null }; end(t) } }
    private fun end(t: Touch) { ui.removeCallbacks(t); overlay.hide(t.bubble); release(t.press); t.press = null; t.mode = M.IDLE; t.id = -1; t.cell = null }

    private fun down(id: Int, x: Float, y: Float) {
        if (glider != null) return
        // Two-thumb typing: the next finger landing completes the previous key.
        for (t in pool) if (t.mode == M.TAP) up(t) else if (t.mode == M.SHIFT) t.used = true
        val c = geo?.hit(x, y) ?: return; val t = pool.first { it.mode == M.IDLE }; val k = c.key
        t.id = id; t.cell = c; t.x0 = x; t.y0 = y; t.x = x; t.y = y; t.mode = M.TAP; t.steps = 0; t.flick = -1; t.used = false; t.bubble = 0; t.press = press(c); tap(HapticFeedbackConstants.KEYBOARD_TAP); if (Prefs.sound) playSoundEffect(0)
        when (k.code) {
            K.SHIFT -> { t.mode = M.SHIFT; val now = SystemClock.uptimeMillis(); t.steps = shift; shift = if (shift == 0) 1 else if (shift == 1 && now - lastShift < 320) 2 else 0; lastShift = now }
            K.SIDE -> { t.mode = M.SIDE; t.scroll0 = sideScroll }
            K.DEL -> { host.onKey(k, "", 0); ui.postDelayed(t, 340) }
            else -> { if (k.code == K.TEXT && Prefs.preview) t.bubble = overlay.show(ox + c.cx, oy + c.t, c.w, c.h, shown(k)); ui.postDelayed(t, Prefs.longPressMs.toLong()) }
        }
    }
    private fun shown(k: Key) = if (shift != 0 && k.letter != 0) k.text.uppercase() else k.text.takeIf { layout?.kind != Layout.Kind.T9 } ?: k.label

    private fun move(t: Touch, x: Float, y: Float) {
        t.x = x; t.y = y; val c = t.cell ?: return; val dx = x - t.x0; val dy = y - t.y0; val k = c.key
        when (t.mode) {
            M.TAP -> {
                val far = hypot(dx, dy); if (far > dp(12f) && k.flick.isEmpty()) ui.removeCallbacks(t)
                if (k.code == K.SPACE && abs(dx) > dp(14f)) { ui.removeCallbacks(t); t.mode = M.CURSOR; t.x0 = x; t.steps = 0; return }
                if (k.code == K.DEL && dx < -dp(18f)) { ui.removeCallbacks(t); t.mode = M.DELETE; t.steps = 0; return }
                if (k.flick.isNotEmpty()) { val f = if (far < minOf(c.w, c.h) * .28f) -1 else if (abs(dx) > abs(dy)) (if (dx < 0) 0 else 2) else if (dy < 0) 1 else 3; if (f != t.flick) { t.flick = f; if (f >= 0) ui.removeCallbacks(t); overlay.retext(t.bubble, if (f < 0) shown(k) else k.flick.getOrElse(f) { "" }.ifEmpty { k.text }) }; return }
                val g = geo ?: return
                if (Prefs.glide && g.layout.kind == Layout.Kind.QWERTY && k.letter != 0 && glider == null && canGlide) {
                    if (far > g.unit * .62f && g.hit(x, y).let { it !== c && it?.key?.letter != 0 }) { ui.removeCallbacks(t); overlay.hide(t.bubble); release(t.press); t.mode = M.GLIDE; glider = t; points = 0; lastSent = SystemClock.uptimeMillis(); overlay.trailStart(); add(t.x0, t.y0); add(x, y) }
                } else if (k.code == K.TEXT) {
                    if (!Prefs.glide && dy < -c.h * .45f && abs(dx) < c.w * .8f && k.hint.isNotEmpty()) { if (t.flick != 9) { t.flick = 9; overlay.retext(t.bubble, k.hint) }; return } else if (t.flick == 9) { t.flick = -1; overlay.retext(t.bubble, shown(k)) }
                    // Slid onto the neighbour before letting go: follow the finger.
                    val n = g.hit(x, y); if (n != null && n !== c && n.key.code == K.TEXT && n.dist(x, y) == 0f && c.dist(x, y) > dp(6f) * dp(6f)) { overlay.hide(t.bubble); release(t.press); t.cell = n; t.x0 = x; t.y0 = y; t.press = press(n); if (Prefs.preview) t.bubble = overlay.show(ox + n.cx, oy + n.t, n.w, n.h, shown(n.key)); ui.removeCallbacks(t); ui.postDelayed(t, Prefs.longPressMs.toLong()) }
                }
            }
            M.GLIDE -> { add(x, y); val now = SystemClock.uptimeMillis(); if (now - lastSent > 75 && points > 5) { lastSent = now; host.onGlide(path, points, false) } }
            M.MENU -> if (overlay.moveMenu(ox + x, oy + y)) tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
            M.CURSOR -> { val s = (dx / dp(9f)).toInt(); if (s != t.steps) { host.onCursor(s - t.steps); t.steps = s; tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE) } }
            M.DELETE -> { val s = maxOf(0, ((-dx - dp(18f)) / dp(11f)).toInt()); if (s != t.steps) { t.steps = s; host.onDeleteDrag(s, false); tap(HapticFeedbackConstants.TEXT_HANDLE_MOVE) } }
            M.SIDE -> { val max = maxOf(0f, sideItems.size * sideStep(c) - (c.h - dp(9f))); if (abs(dy) > dp(6f)) t.used = true; val s = (t.scroll0 - dy).coerceIn(0f, max); if (s != sideScroll) { sideScroll = s; record(c); invalidate() } }
            else -> {}
        }
    }
    var canGlide = true

    private fun up(t: Touch) {
        val c = t.cell; val k = c?.key; val mode = t.mode
        if (c != null && k != null) when (mode) {
            M.TAP -> if (k.code != K.DEL) { val s = when { t.flick == 9 -> k.hint; t.flick >= 0 -> k.flick.getOrElse(t.flick) { "" }.ifEmpty { k.text }; shift != 0 && k.letter != 0 -> k.text.uppercase(); else -> k.text }
                val near = if (k.letter != 0 && t.flick < 0) { touches.saw(k.letter, (t.x - c.cx) / c.w, (t.y - c.cy) / c.h); near(c, t.x, t.y) } else 0L
                host.onKey(k, s, near); if (shift == 1 && k.code == K.TEXT) shift = 0 }
            M.SHIFT -> if (t.used && shift == 1) shift = 0
            M.MENU -> overlay.closeMenu()?.let { host.onKey(Key(text = it), it, 0); if (shift == 1) shift = 0 }
            M.GLIDE -> { add(t.x, t.y); overlay.trailEnd(); glider = null; host.onGlide(path, points, true) }
            M.DELETE -> host.onDeleteDrag(t.steps, true)
            M.SIDE -> if (!t.used) { val i = ((t.y - c.t - dp(4.5f) + sideScroll) / sideStep(c)).toInt(); if (i in sideItems.indices) { if (side.isEmpty()) host.onKey(Key(text = sideItems[i]), sideItems[i], 0) else host.onSide(i) } }
            else -> {}
        }
        if (k?.code == K.DEL) touches.undo()
        end(t)
    }

    private fun add(x: Float, y: Float) {
        val g = geo ?: return; if (points >= path.size / 2) return
        val fx = g.flatX(x) / g.unit; val fy = y / g.rowH; if (points > 0 && hypot(fx - path[points * 2 - 2], fy - path[points * 2 - 1]) < .04f) return
        path[points * 2] = fx; path[points * 2 + 1] = fy; points++; if (Prefs.trail) overlay.trailAdd(ox + x, oy + y)
    }

    /** How plausible it is that a neighbouring key was meant, given where the finger landed. */
    private fun near(hit: Cell, x: Float, y: Float): Long {
        val g = geo ?: return 0; val inv = 1f / (2 * SPREAD * SPREAD); val d0 = touches.dist(hit, x, y); var out = 0L; var n = 0
        // Chinese weighs every reading of every touch, so standing still it only gets the plausible ones; while walking it gets them all.
        val tight = lang == Lang.ZH && !walking; val limit = if (tight) 5f else 31f; val cap = if (tight) 2 else 4; val best = FloatArray(4) { 99f }; val who = IntArray(4)
        for (c in g.cells) { if (c === hit || c.key.letter == 0 || c.key.letter == hit.key.letter || abs(c.cx - x) > c.w * 1.6f || abs(c.cy - y) > c.h * 1.6f) continue
            val cost = (.3f + (touches.dist(c, x, y) - d0) * inv).coerceIn(.25f, 31f); if (cost > limit) continue; var i = 3; if (cost >= best[3]) continue; while (i > 0 && best[i - 1] > cost) { best[i] = best[i - 1]; who[i] = who[i - 1]; i-- }; best[i] = cost; who[i] = c.key.letter }
        while (n < cap && who[n] != 0) { out = out or ((who[n].toLong() or ((best[n] * 8).toLong() shl 8)) shl (n * 16)); n++ }
        return out
    }
}

/**
 * Where this person really hits each key. Thumbs land low and towards the palm, differently for each
 * hand; the running mean of the offset shifts key centres when judging ambiguous touches.
 */
class TouchModel {
    private var bucket = ""; private val o = FloatArray(52); private var pend = -1; private var px = 0f; private var py = 0f; private var dirty = false
    fun use(b: String) { if (b == bucket) return; save(); bucket = b; val s = Prefs.sp.getString("touch_$b", null)?.split(','); for (i in 0 until 52) o[i] = s?.getOrNull(i)?.toFloatOrNull() ?: 0f }
    fun saw(letter: Int, dx: Float, dy: Float) { apply(); pend = letter - 'a'.code; px = dx; py = dy }
    /** The user deleted it: that touch was a mistake and teaches nothing. */
    fun undo() { pend = -1 }
    private fun apply() { val i = pend; if (i < 0 || !Prefs.learn) return; pend = -1; dirty = true; o[i * 2] = (o[i * 2] + (px - o[i * 2]) * .03f).coerceIn(-.18f, .18f); o[i * 2 + 1] = (o[i * 2 + 1] + (py - o[i * 2 + 1]) * .03f).coerceIn(-.18f, .18f) }
    fun dist(c: Cell, x: Float, y: Float): Float { val i = c.key.letter - 'a'.code; val dx = (x - c.cx) / c.w - o[i * 2]; val dy = (y - c.cy) / c.h - o[i * 2 + 1]; return dx * dx + dy * dy }
    fun forget() { o.fill(0f); pend = -1; dirty = false }
    fun save() { if (!dirty || bucket.isEmpty()) return; dirty = false; Prefs.sp.edit().putString("touch_$bucket", o.joinToString(",") { "%.3f".format(java.util.Locale.ROOT, it) }).apply() }
}
