package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import dev.typemore.ime.Mode
import dev.typemore.ime.Prefs
import dev.typemore.ime.layout.Area
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Screen

/**
 * The whole keyboard window. The window is taller than what is visible: the transparent space on top
 * lets previews, menus and the translation bar appear without resizing the window, which would make
 * the app underneath lay itself out again.
 */
@SuppressLint("ViewConstructor")
class Stage(ctx: Context, var theme: Theme, kbHost: KeyboardView.Host, private val stripHost: StripView.Host, private val host: Host) : ViewGroup(ctx) {
    interface Host { fun onInsetsChanged(); fun translateTarget(); fun translateClose(); fun translateRetry(); /** Somebody pointed at a place in the text that is being translated. */ fun translateCursor(at: Int)
        /** What lies beside the keys for one of [K.WIDGETS]. It is asked for again after [dropWidgets]. */ fun widget(code: Int): View? = null }

    val overlay = Overlay(ctx, theme); val keyboard = KeyboardView(ctx, theme, overlay, kbHost); val strip = StripView(ctx, theme, stripHost)
    val translate = TranslateBar(ctx, theme, host::translateTarget, host::translateClose, host::translateRetry, host::translateCursor); val spelling = Spelling(ctx, theme) { stripHost.onPoint(it) }
    /** The visible keyboard. Only a floating one is smaller than the window. */
    private val card = object : ViewGroup(ctx) { override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) = place(r - l, b - t) }
    private val bg = Paint()
    var panel: View? = null; private set
    private var leaving: View? = null

    var arrange: Arrange? = null; private set
    var screen = Screen(Mode.FULL, 400f, 4f, true, 400f); private set
    private val mode get() = screen.mode
    private var kbH = 0; private var chin = 0; private var bottom = 0; private var trOn = false
    private val headroom = dp(64); private val stripH = dp(STRIP); private val trH = dp(50); private val searchH = dp(EmojiSearch.HEIGHT)
    // Search occupies the translation bar and some of the space normally kept for previews.
    var search: EmojiSearch? = null; private set
    fun showSearch(v: EmojiSearch?) {
        search?.let { card.removeView(it) }; search = v
        if (v != null) { dropPad(); v.translationX = handX; card.addView(v, card.indexOfChild(overlay)) }
        translate.visibility = if (trOn && v == null) VISIBLE else GONE
        strip.searching = v != null; spell(); layPad(); showFills(); requestLayout(); invalidate(); host.onInsetsChanged()
    }

    // One-handed, everything above the keys is as wide as the keys and moves with them between the hands.
    private var handX = 0f
    private val slide = Spring(430f, .86f, .3f) { handX = it; follow() }
    private fun follow() { strip.translationX = handX; fills?.translationX = handX; if (keys?.cols == 0) keys?.translationX = handX; translate.translationX = handX; search?.translationX = handX; spelling.translationX = handX; panel?.translationX = handX; leaving?.translationX = handX; keyboard.slideX = if (screen.hand) handX - handTarget() else 0f; val a = apart(); rail?.alpha = a; for (v in widgets.values) v.alpha = a }
    /** What is beside the keys does not travel, it fades in on its new side. */ private fun apart() = 1f - minOf(1f, kotlin.math.abs(keyboard.slideX) / dp(50f))
    private fun handTarget() = if (mode == Mode.RIGHT) (card.width - barW(card.width)).toFloat() else 0f
    private fun barW(w: Int) = if (screen.hand) minOf(w, dp(arrange!!.wide).toInt()) else w

    private val trSlide = Spring(620f, .92f) { val y = trH * (1 - it); translate.translationY = y; spelling.translationY = -trH * it; translate.alpha = it.coerceIn(0f, 1f); invalidate() }
    // The keys and a panel take turns: one fades while the other comes, and whatever is on its way out no longer takes touches.
    private var keysA = 1f; private var leftA = 1f
    private val panelIn = Tween(160f) { v -> panel?.let { it.translationY = (1 - v) * dp(28f); it.alpha = v; keyboard.alpha = keysA * (1 - v); if (v == 1f) keyboard.visibility = INVISIBLE } }
    private val panelOut = Tween(130f) { v -> leaving?.let { it.alpha = v * leftA; if (panel == null) keyboard.alpha = 1 - v * (1 - keysA); if (v == 0f) { card.removeView(it); leaving = null } } }
    private var fx = -1f; private var fy = -1f; private var floatH = 0

    init {
        clipChildren = false; clipToPadding = false; card.clipChildren = false; setWillNotDraw(false); addView(card)
        for (v in listOf(translate, spelling, strip, keyboard, overlay)) card.addView(v); trSlide.snap(0f); translate.visibility = GONE; spelling.visibility = INVISIBLE; strip.overlay = overlay; strip.onChanged = { spell(); showFills(); fitPad(); layRail(); layKeys() }
    }

    fun restyle(t: Theme) { theme = t; strip.restyle(t); search?.restyle(t); fills?.refresh(); keys?.let { it.theme = t; it.invalidate() }; keyboard.restyle(t); board?.theme = t; overlay.theme = t; translate.theme = t; translate.invalidate(); spelling.theme = t; spelling.invalidate(); adjust?.let { it.theme = t; it.invalidate() }; mascot?.let { it.theme = t; it.invalidate() }; pad?.restyle(t); rail?.let { it.theme = t; it.invalidate() }; for (v in widgets.values) if (v is Pad) v.restyle(t) else if (v is ClipPanel) v.restyle(t); invalidate(); when (val p = panel) { is CandPanel -> p.restyle(t); is EmojiPanel -> p.restyle(t); is ClipPanel -> p.restyle(t); is ResultPanel -> p.restyle(t); is ToolPanel -> p.restyle(t); is RowList -> { p.theme = t; p.reload(true) } } }

    fun configure(layout: Layout, lang: Int, a: Arrange, s: Screen, animate: Boolean) {
        val was = screen; val old = arrange; val h = (dp(a.height(s)) + .5f).toInt(); val sameHands = s.hand == was.hand && s.float == was.float
        val resize = h != kbH || !sameHands || (s.hand || s.float) && a.wide != old?.wide; arrange = a; overlay.font = a.font; screen = s; kbH = h; chin = dp(a.chin).toInt()
        // The window may keep its size while the keys inside move, so it is the card that has to ask.
        if (resize) { card.requestLayout(); if (adjust == null) host.onInsetsChanged() }
        val edge = if (s.split) dp(a.side) else dp(maxOf(a.side, 8f)); strip.bounds(edge, if (s.split) dp(a.gap) else 0f); strip.lefty = mode == Mode.LEFT; halve(panel)
        fills?.requestLayout(); keyboard.setKeys(layout, lang, a, s, animate); seat(); fitPad(); layPad()
        if (card.width > 0) { val x = handTarget(); if (animate && s.hand && was.hand) { if (push != 0f) slide.v = push; slide.to(x) } else slide.snap(x); push = 0f; follow() }
        invalidate()
    }
    /** Some panels keep to the two halves, too. */
    private fun halve(p: View?) { val a = arrange ?: return; val split = screen.split; (p as? Halves)?.bounds(if (split) dp(a.side) else dp(maxOf(a.side, 8f)), if (split) dp(a.gap) else 0f) }
    /** Speed in px/s that the next change of sides starts with: a flicked keyboard flies, a tapped one glides. */
    var push = 0f

    fun setBottomInset(px: Int): Boolean { if (px == bottom) return false; bottom = px; requestLayout(); host.onInsetsChanged(); return true }
    fun showTranslate(on: Boolean) { if (on == trOn) return; trOn = on; translate.visibility = VISIBLE; trSlide.to(if (on) 1f else 0f); host.onInsetsChanged(); if (!on) translate.postDelayed({ if (!trOn) translate.visibility = GONE }, 260) }

    fun openPanel(v: View) { if (panel === v) return; val at = keyboard.alpha.takeIf { panel == null } ?: 0f; closePanel(); if (v === leaving) { panelOut.snap(0f) }; keysA = at; v.translationZ = 0f; (v.parent as? ViewGroup)?.removeView(v); panel = v; halve(v); card.addView(v, card.indexOfChild(overlay)); v.translationX = handX; keyboard.cancelTouches(); panelIn.snap(0f); panelIn.to(1f); pad?.let { it.cancel(); it.visibility = INVISIBLE }; mascot?.visibility = INVISIBLE; layPad() }
    fun closePanel() { val p = panel ?: return; val a = p.alpha; val k = if (keyboard.visibility == VISIBLE) keyboard.alpha else 0f; Ticker.stop(panelIn); panel = null; peek.snap(0f); panelOut.snap(0f); leaving = p; leftA = a; keysA = k; p.translationZ = -1f; keyboard.visibility = VISIBLE; panelOut.snap(1f); panelOut.to(0f); pad?.visibility = VISIBLE; layPad(); showMascot() }

    // What a password manager offers lies on the strip.
    var fills: FillBar? = null; private set
    fun fill(views: List<View>, pinned: List<View>) {
        if (views.isEmpty() && pinned.isEmpty()) { val f = fills ?: return; fills = null; strip.filled = false; card.removeView(f); return }
        val f = fills ?: FillBar(context, strip).also { fills = it; it.translationX = handX; card.addView(it, card.indexOfChild(strip) + 1) }; f.set(views, pinned); strip.filled = true; showFills()
    }
    private fun showFills() { fills?.visibility = if (strip.filling && strip.visibility == VISIBLE) VISIBLE else INVISIBLE }

    // The pinyin sticks out above everything else. The app is told of no other height, only touches there are for the keyboard.
    private fun spell() {
        val s = strip.spelled.takeIf { search == null && adjust == null && strip.width > 0 }; val v = spelling; if (s == null) { if (v.visibility == VISIBLE) { v.visibility = INVISIBLE; host.onInsetsChanged() }; return }
        val flush = !screen.split && !screen.float && handTarget() == 0f; val l = if (flush) 0f else if (screen.float) maxOf(strip.spellFrom, dp(18f)) else strip.spellFrom; val w = (v.set(s, strip.spellTo - l, flush) + .5f).toInt(); val x = l.toInt(); val h = dp(Spelling.TALL).toInt(); val y = strip.top - h
        if (v.visibility == VISIBLE && v.left == x && v.top == y && v.width == w) return
        v.visibility = VISIBLE; v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); v.layout(x, y, x + w, y + h); host.onInsetsChanged()
    }

    // A visitor between the halves of the keyboard.
    var mascot: Mascot? = null; private set
    private fun showMascot() { mascot?.visibility = if (panel == null && pad == null && !boarded) VISIBLE else INVISIBLE }
    fun summon() { if (!screen.split || panel != null || adjust != null || pad != null || boarded) return; mascot?.let { it.jump(); return }; val m = Mascot(context, theme); mascot = m; card.addView(m, card.indexOfChild(overlay)); m.layout(0, 0, card.width, card.height); keyboard.watcher = m; seat() }
    fun dismiss() { val m = mascot ?: return; mascot = null; keyboard.watcher = null; card.removeView(m) }
    /** Finds the mascot a place on the space bar, or on the ground when there is none in the middle, beside whatever keys were put there. Without enough room it leaves. */
    private fun seat() {
        val m = mascot ?: return; val a = arrange ?: return; if (!screen.split) { dismiss(); return }; if (keyboard.width == 0) return
        val z = a.zones(screen)[2]; val l = dp(z.l); val r = dp(z.r); val mid = (l + r) / 2; val bar = keyboard.geometry?.cells?.firstOrNull { !it.extra && it.l < mid && it.r > mid && it.t > 0f }; val floor = if (bar != null) keyboard.face(bar).top else dp(a.keysH(screen))
        val taken = a.placed(screen).map { it.area }.filter { it.common(z) > 0f && dp(it.t) < floor }.sortedBy { it.l }; var at = l; var best = l; var room = 0f
        for (t in taken) { if (dp(t.l) - at > room) { room = dp(t.l) - at; best = at }; at = maxOf(at, dp(t.r)) }; if (r - at > room) { room = r - at; best = at }
        // A little taller than a key.
        val key = keyboard.geometry?.cells?.firstOrNull { !it.extra }?.let { keyboard.face(it).height() } ?: return; if (room < key) dismiss() else m.stand(best + room / 2, keyboard.top + floor, key * FIGURE)
    }

    // A touchpad for the cursor in the same place. It covers the mascot and keys put there for as long as it is open.
    var pad: Pad? = null; private set
    private val padAt = RectF()
    /** 1 when it goes up between the two parts of the strip, 0 when it ends with the keys because the strip needs its middle. */
    private val crown: Spring = Spring(520f, 1f) { layPad() }
    fun fitPad() { val v = if (strip.hollow) 1f else 0f; if (pad == null && board == null) crown.snap(v) else crown.to(v) }
    /** Between the faces of the keys around it. False when there is too little room. */
    private fun padRoom(): Boolean { val g = keyboard.gap() ?: return false; val a = arrange ?: return false; val low = g.top + dp(a.padY); padAt.set(g.left + dp(6f), low + (dp(6f) - stripH - low) * crown.x, g.right - dp(6f), g.bottom - dp(a.padY)); return padAt.width() >= dp(Pad.LEAST) && padAt.height() >= dp(Pad.LEAST) }
    /** Opens it out of the point [x], [y] of the keyboard. */
    fun openPad(x: Float, y: Float, h: Pad.Host) {
        if (panel != null || adjust != null || boarded) return; if (pad == null) fitPad(); if (!padRoom()) return; pad?.let { if (!it.closing) return; dropPad() }
        val p = Pad(context, theme, h, { keyboard.cover(padAt, it) }) { dropPad() }; pad = p; mascot?.visibility = INVISIBLE; card.addView(p, card.indexOfChild(overlay)); layPad(); p.open(x - padAt.left, y - padAt.top)
    }
    fun closePad() { pad?.close() }
    fun dropPad() { val p = pad ?: return; pad = null; p.cancel(); p.stop(); card.removeView(p); keyboard.cover(null, 0f); layWidgets(); showMascot() }
    // Or something from the clipboard to look at, which stays there until it is closed. As long as it has no place, on another screen or in another mode, it waits.
    var board: Sheet? = null; private set
    /** While the screen is locked it is nobody's business. */
    var hushed = false; set(v) { if (field != v) { field = v; layPad(); showMascot() } }
    private val boarded get() = board?.visibility == VISIBLE
    private val rise = Spring(520f, .9f) { v -> board?.let { it.alpha = v.coerceIn(0f, 1f); it.scaleX = .9f + .1f * v; it.scaleY = it.scaleX } }
    /** Whether there is a place for it. */
    val roomy get() = screen.split && adjust == null && padRoom()
    fun openBoard(s: Sheet, animate: Boolean) { dropPad(); dropBoard(); board = s; fitPad(); card.addView(s, card.indexOfChild(overlay)); layPad(); showMascot(); if (animate) { rise.snap(0f); rise.to(1f) } else rise.snap(1f) }
    fun dropBoard() { val s = board ?: return; board = null; Ticker.stop(rise); card.removeView(s); keyboard.cover(null, 0f); layWidgets(); showMascot() }
    // Something from the clipboard is dragged out of the panel: the keys are back at once, to show where it can go.
    private val spot = IntArray(2)
    private val peek = Tween(150f) { v -> panel?.let { it.alpha = 1 - v; it.translationY = v * dp(20f); keyboard.alpha = v; keyboard.visibility = if (v == 0f) INVISIBLE else VISIBLE } }
    fun peek(on: Boolean) { if (panel != null) { if (Ticker.still || panelIn.x == 1f) peek.to(if (on) 1f else 0f) } }
    /** The place between the halves on the screen, if something can go there, and the upper edge of the keyboard. */
    fun gap(): RectF? { if (hushed || !roomy) return null; getLocationOnScreen(spot); return RectF(padAt).apply { offset(spot[0] + keysX, spot[1] + keysY) } }
    val edge: Float get() { getLocationOnScreen(spot); return spot[1] + card.top + card.translationY + strip.top }
    /** Above everything, over all of the window. */
    fun guest(v: View) { addView(v); v.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)); v.layout(0, 0, width, height) }
    private fun layBoard() { val s = board ?: return; val on = search == null && !hushed && panel == null && roomy; s.visibility = if (on) VISIBLE else INVISIBLE; if (!on) { keyboard.cover(null, 0f); return }
        val w = padAt.width().toInt(); val h = padAt.height().toInt(); val l = padAt.left.toInt(); val t = keyboard.top + padAt.top.toInt(); s.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); s.layout(l, t, l + w, t + h); keyboard.cover(padAt, 1f) }

    // One-handed, the buttons of the strip are beside the keys, where all of them fit between what else is there.
    var rail: Rail? = null; private set
    private class Track(val cols: Int, val area: Area)
    private fun track(): Track? {
        val a = arrange ?: return null; if (!screen.hand || adjust != null || !Prefs.rail) return null; val w = minOf(screen.width - a.wide, Arrange.BESIDE); if (w < Arrange.RAIL) return null
        val cols = if (w >= 60f) 2 else 1; val rows = (strip.tools.size + cols - 1) / cols; val col = Area(a.wide, -STRIP + 2f, a.wide + w, a.height(screen)); var at = col.t; var from = at; var room = 0f
        for (p in a.placed(screen).map { it.area }.filter { it.common(col) > 0f }.sortedBy { it.t } + Area(0f, col.b, 0f, col.b)) { if (p.t - at > room) { room = p.t - at; from = at }; at = maxOf(at, p.b) }
        val h = minOf(46f, room / rows); return if (h < 36f) null else Track(cols, Area(a.wide, from, a.wide + w, from + h * rows))
    }
    private fun layRail() {
        val t = track(); strip.railed = t != null; if (t == null) { rail?.let { card.removeView(it) }; rail = null; return }
        val v = rail ?: Rail(context, theme, strip, stripHost).also { rail = it; card.addView(it, card.indexOfChild(overlay)); it.alpha = apart() }
        val r = t.area; val w = dp(r.w).toInt(); val h = dp(r.h).toInt(); val l = if (screen.mirror) card.width - dp(r.r).toInt() else dp(r.l).toInt(); val y = keyboard.top + dp(r.t).toInt(); v.cols = t.cols; v.invalidate()
        if (v.left == l && v.top == y && v.width == w && v.height == h) return; v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); v.layout(l, y, l + w, y + h)
    }

    // Keys for the app that is typed into, in what is left free between the halves, or else on the strip.
    var keys: KeyBar? = null; private set
    fun setKeys(k: KeyBar?) { keys?.let { card.removeView(it) }; keys = k; if (k != null) card.addView(k, card.indexOfChild(overlay)); layKeys() }
    private fun layKeys() {
        val k = keys; if (k == null || search != null) { k?.visibility = INVISIBLE; strip.keyed = false; return }; val g = if (screen.split && adjust == null && !(board != null && !hushed)) niche(k) else null; strip.keyed = g == null
        val l: Int; val t: Int; val w: Int; val h: Int; k.cols = if (g == null) 0 else maxOf(1, (g.width() / dp(KeyBar.CELL)).toInt()); k.translationX = if (g == null) handX else 0f
        if (g == null) { l = strip.left; t = strip.top; w = strip.width; h = strip.height; k.visibility = if (strip.keying && strip.visibility == VISIBLE) VISIBLE else INVISIBLE }
        else { l = g.left.toInt(); t = keyboard.top + g.top.toInt(); w = g.width().toInt(); h = g.height().toInt(); k.visibility = if (panel == null && pad == null) VISIBLE else INVISIBLE }
        k.invalidate(); if (k.left == l && k.top == t && k.width == w && k.height == h) return; k.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); k.layout(l, t, l + w, t + h)
    }
    /** The largest free piece of the gap, at its top. Null if not even the more important half of the keys fits. */
    private fun niche(k: KeyBar): RectF? {
        val a = arrange ?: return null; if (!padRoom()) return null; val cols = (padAt.width() / dp(KeyBar.CELL)).toInt(); if (cols < 1) return null; val z = Area(padAt.left, maxOf(0f, padAt.top), padAt.right, padAt.bottom); var at = z.t; var from = at; var room = 0f
        for (p in a.placed(screen).map { it.area }.map { Area(dp(it.l), dp(it.t), dp(it.r), dp(it.b)) }.filter { it.common(z) > 0f }.sortedBy { it.t } + Area(z.l, z.b, z.r, z.b)) { if (p.t - at > room) { room = p.t - at; from = at }; at = maxOf(at, p.b) }
        val rows = minOf((k.keys.size + cols - 1) / cols, (room / dp(KeyBar.LOW)).toInt()); if (rows * cols < (k.keys.size + 1) / 2) return null; k.most = rows * cols; return RectF(z.l, from, z.r, from + minOf(room / rows, dp(44f)) * rows)
    }

    // Large things that somebody put beside the keys, or between them. What opens between the halves covers them.
    private val widgets = HashMap<Int, View>()
    fun widget(code: Int): View? = widgets[code]?.takeIf { it.visibility == VISIBLE }
    fun dropWidgets() { for (v in widgets.values) card.removeView(v); widgets.clear() }
    private fun layWidgets() {
        val a = arrange ?: return; if (keyboard.width == 0) return; val on = a.placed(screen).filter { it.key.wide && it.key.code != K.PAD_NUM }.distinctBy { it.key.code }
        if (widgets.isNotEmpty()) for (k in widgets.keys.toList()) if (on.none { it.key.code == k }) card.removeView(widgets.remove(k))
        for ((k, r) in on) { val v = widgets[k.code] ?: (host.widget(k.code) ?: continue).also { widgets[k.code] = it; card.addView(it, card.indexOfChild(keyboard) + 1) }
            val w = dp(r.w).toInt(); val h = (dp(r.h) - dp(a.padY) * 2).toInt(); val l = if (screen.mirror) card.width - dp(r.r).toInt() else dp(r.l).toInt(); val t = keyboard.top + dp(r.t + a.padY).toInt(); val m = dp(3f).toInt()
            v.visibility = if (search == null && panel == null && !(hushed && k.code == K.PAD_CLIP) && !((pad != null || boarded) && RectF(padAt).apply { offset(0f, keyboard.top.toFloat()) }.intersects(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat()))) VISIBLE else INVISIBLE
            if (v is Pad) figure()?.let { v.figure = it }; v.measure(MeasureSpec.makeMeasureSpec(w - m * 2, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); v.layout(l + m, t, l + w - m, t + h) }
    }
    private fun figure() = keyboard.geometry?.cells?.firstOrNull { !it.extra }?.let { keyboard.face(it).height() * FIGURE }

    private fun layPad() { layBoard(); layWidgets(); layRail(); layKeys(); val p = pad ?: return; if (!padRoom()) { dropPad(); return }; val w = padAt.width().toInt(); val h = padAt.height().toInt(); figure()?.let { p.figure = it }; p.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); val l = padAt.left.toInt(); val t = keyboard.top + padAt.top.toInt(); p.layout(l, t, l + w, t + h) }

    // While the keyboard is being adjusted its window fills the screen and the app underneath keeps the space it had, so that dragging moves nothing but keys.
    var adjust: Adjust? = null; private set
    private var frozen = 0
    fun startAdjust(v: Adjust) { if (adjust != null) return; closePanel(); dismiss(); dropPad(); keyboard.cancelTouches(); frozen = visibleH; adjust = v; spell(); layBoard(); layRail(); addView(v); strip.visibility = INVISIBLE; showFills(); requestLayout(); host.onInsetsChanged() }
    fun stopAdjust() { val v = adjust ?: return; adjust = null; removeView(v); layPad(); showMascot(); strip.visibility = VISIBLE; showFills(); requestLayout(); host.onInsetsChanged(); invalidate() }
    /** Picking a key takes the place of the keys for a moment. */
    fun pauseAdjust(on: Boolean) { val v = adjust ?: return; v.visibility = if (on) GONE else VISIBLE; strip.visibility = if (on) VISIBLE else INVISIBLE; showFills() }
    /** Where the keyboard view begins in the window. */
    val keysX get() = card.left + card.translationX; val keysY get() = card.top + card.translationY + keyboard.top

    private val above get() = if (search != null) searchH else if (trOn) trH else 0
    private val drawnAbove get() = if (search != null) searchH.toFloat() else trH * trSlide.x
    private val visibleH get() = above + stripH + kbH + bottom
    private val fullH get() = headroom + trH + stripH + kbH + bottom
    private val tall get() = screen.float || adjust != null
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val limit = MeasureSpec.getSize(hs).let { if (it == 0 || MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else it }; val h = if (tall) (if (limit == Int.MAX_VALUE) resources.displayMetrics.heightPixels else limit) else minOf(fullH, limit); setMeasuredDimension(w, h)
        val cw = if (screen.float) minOf(w, dp(arrange?.wide ?: 380f).toInt()) else w; val bw = barW(cw)
        fun ex(v: Int) = MeasureSpec.makeMeasureSpec(maxOf(0, v), MeasureSpec.EXACTLY)
        val ch = if (screen.float) fullH - bottom + dp(18) else h; card.measure(ex(cw), ex(ch)); adjust?.measure(ex(w), ex(h)); val ph = ex(kbH - chin)
        search?.measure(ex(bw), ex(searchH)); translate.measure(ex(bw), ex(trH)); strip.measure(ex(bw), ex(stripH)); fills?.measure(ex(bw), ex(stripH)); keyboard.measure(ex(cw), ex(kbH)); overlay.measure(ex(cw), ex(ch)); panel?.measure(ex(bw), ph); leaving?.measure(ex(bw), ph)
    }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t; val cw = card.measuredWidth
        if (screen.float) { val ch = card.measuredHeight; card.layout(0, 0, cw, ch); if (fx < 0) { fx = (w - cw) / 2f; fy = h - ch - dp(60f) } else if (floatH != 0) fy -= ch - floatH; floatH = ch; moveFloat(0f, 0f); if (slide.x != 0f) slide.snap(0f) }
        else { card.layout(0, 0, cw, h); card.translationX = 0f; card.translationY = 0f; val x = handTarget(); if (slide.target != x || c) slide.snap(x) }
        adjust?.layout(0, 0, w, h); if (adjust == null) host.onInsetsChanged()
    }
    private fun place(w: Int, h: Int) { val b = if (screen.float) h - dp(18) else h - bottom; val k = b - kbH; val bw = barW(w); keyboard.layout(0, k, w, b); panel?.layout(0, k, bw, b - chin); leaving?.layout(0, k, bw, b - chin); strip.layout(0, k - stripH, bw, k); fills?.layout(0, k - stripH, bw, k); translate.layout(0, k - stripH - trH, bw, k - stripH); search?.layout(0, k - stripH - searchH, bw, k - stripH); overlay.layout(0, 0, w, h); mascot?.let { it.layout(0, 0, w, h); seat() }; layPad(); spell() }
    private fun moveFloat(dx: Float, dy: Float) { fx = (fx + dx).coerceIn(0f, maxOf(0f, (width - card.width).toFloat())); fy = (fy + dy).coerceIn(-(headroom + trH - above).toFloat(), maxOf(0f, (height - card.height - bottom).toFloat())); card.translationX = fx; card.translationY = fy; invalidate() }

    /** Space the app must give up, and the area that takes touches. */
    fun insets(content: IntArray, region: Region) {
        space(content, region); if (spelling.visibility != VISIBLE) return
        val x = (card.left + card.translationX + spelling.left + handTarget()).toInt(); val y = (card.top + card.translationY + spelling.top).toInt() - if (trOn) trH else 0; region.op(x, maxOf(0, y), x + spelling.width, y + spelling.height, Region.Op.UNION)
    }
    private fun space(content: IntArray, region: Region) {
        if (adjust != null) { content[0] = if (screen.float) height else maxOf(0, height - frozen); region.set(0, 0, width, height) }
        else if (screen.float) { content[0] = height; val t = (fy + headroom + trH - above).toInt(); region.set(fx.toInt(), t, fx.toInt() + card.width, fy.toInt() + card.height) }
        else { val t = height - visibleH; content[0] = maxOf(0, t); region.set(0, maxOf(0, t), width, height) }
    }

    override fun onDraw(c: Canvas) {
        bg.color = theme.bg; if (adjust != null) c.drawColor(0x59000000)
        if (screen.float) { val t = fy + headroom + trH - drawnAbove; bg.isAntiAlias = true; bg.setShadowLayer(dp(8f), 0f, dp(3f), 0x55000000); c.drawRoundRect(fx, t, fx + card.width, fy + card.height, dp(18f), dp(18f), bg); bg.clearShadowLayer(); bg.color = theme.textDim; c.drawRoundRect(fx + card.width / 2f - dp(22f), fy + card.height - dp(11f), fx + card.width / 2f + dp(22f), fy + card.height - dp(7f), dp(2f), dp(2f), bg) }
        else c.drawRect(0f, height - bottom - kbH - stripH - drawnAbove, width.toFloat(), height.toFloat(), bg)
    }

    // Dragging the handle under a floating keyboard.
    private var lx = 0f; private var ly = 0f; private var dragging = false
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean { if (screen.float && e.actionMasked == MotionEvent.ACTION_DOWN && e.x >= fx && e.x < fx + card.width && e.y > fy + card.height - dp(18f)) { dragging = true; return true }; return false }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; dragging = screen.float && e.y > fy + card.height - dp(18f) }; MotionEvent.ACTION_MOVE -> if (dragging) { moveFloat(e.x - lx, e.y - ly); lx = e.x; ly = e.y }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; requestLayout() } }; return true }

    companion object { const val STRIP = 46; /** How tall the mascot is, in keys, wherever she stands. */ private const val FIGURE = 1.35f }
    fun visibleRect(out: Rect) { val r = Region(); space(IntArray(1), r); out.set(r.bounds) }
}
