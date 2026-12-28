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
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Screen

/**
 * The whole keyboard window. The window is taller than what is visible: the transparent space on top
 * lets previews, menus and the translation bar appear without resizing the window, which would make
 * the app underneath lay itself out again.
 */
@SuppressLint("ViewConstructor")
class Stage(ctx: Context, var theme: Theme, kbHost: KeyboardView.Host, stripHost: StripView.Host, private val host: Host) : ViewGroup(ctx) {
    interface Host { fun onInsetsChanged(); fun translateTarget(); fun translateClose(); fun translateRetry() }

    val overlay = Overlay(ctx, theme); val keyboard = KeyboardView(ctx, theme, overlay, kbHost); val strip = StripView(ctx, theme, stripHost)
    val translate = TranslateBar(ctx, theme, host::translateTarget, host::translateClose, host::translateRetry)
    /** The visible keyboard. Only a floating one is smaller than the window. */
    private val card = object : ViewGroup(ctx) { override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) = place(r - l, b - t) }
    private val bg = Paint()
    var panel: View? = null; private set
    private var leaving: View? = null

    var arrange: Arrange? = null; private set
    var screen = Screen(Mode.FULL, 400f, 4f, true, 400f); private set
    private val mode get() = screen.mode
    private var kbH = 0; private var chin = 0; private var bottom = 0; private var trOn = false
    private val headroom = dp(64); private val stripH = dp(STRIP); private val trH = dp(50)

    // One-handed, everything above the keys is as wide as the keys and moves with them between the hands.
    private var handX = 0f
    private val slide = Spring(430f, .86f, .3f) { handX = it; follow() }
    private fun follow() { strip.translationX = handX; fills?.translationX = handX; translate.translationX = handX; panel?.translationX = handX; leaving?.translationX = handX; keyboard.slideX = if (screen.hand) handX - handTarget() else 0f }
    private fun handTarget() = if (mode == Mode.RIGHT) (card.width - barW(card.width)).toFloat() else 0f
    private fun barW(w: Int) = if (screen.hand) minOf(w, dp(arrange!!.wide).toInt()) else w

    private val trSlide = Spring(620f, .92f) { val y = trH * (1 - it); translate.translationY = y; translate.alpha = it.coerceIn(0f, 1f); invalidate() }
    private val panelIn = Spring(560f, .95f) { v -> panel?.let { it.translationY = (1 - v) * dp(28f); it.alpha = v.coerceIn(0f, 1f) } }
    private val panelOut = Spring(900f, 1f) { v -> leaving?.let { it.alpha = v.coerceIn(0f, 1f); if (v <= .01f) { card.removeView(it); leaving = null } } }
    private var fx = -1f; private var fy = -1f; private var floatH = 0

    init {
        clipChildren = false; clipToPadding = false; card.clipChildren = false; setWillNotDraw(false); addView(card)
        for (v in listOf(translate, strip, keyboard, overlay)) card.addView(v); trSlide.snap(0f); translate.visibility = GONE; strip.overlay = overlay; strip.onChanged = { showFills(); fitPad() }
    }

    fun restyle(t: Theme) { theme = t; strip.restyle(t); fills?.refresh(); keyboard.restyle(t); board?.theme = t; overlay.theme = t; translate.theme = t; translate.invalidate(); adjust?.let { it.theme = t; it.invalidate() }; mascot?.let { it.theme = t; it.invalidate() }; pad?.restyle(t); invalidate(); when (val p = panel) { is CandPanel -> p.restyle(t); is EmojiPanel -> p.restyle(t); is ClipPanel -> p.restyle(t); is ResultPanel -> p.restyle(t); is ToolPanel -> p.restyle(t); is RowList -> { p.theme = t; p.reload(true) } } }

    fun configure(layout: Layout, lang: Int, a: Arrange, s: Screen, animate: Boolean) {
        val was = screen; val old = arrange; val h = (dp(a.height(s)) + .5f).toInt(); val sameHands = s.hand == was.hand && s.float == was.float
        val resize = h != kbH || !sameHands || (s.hand || s.float) && a.wide != old?.wide; arrange = a; overlay.font = a.font; screen = s; kbH = h; chin = dp(a.chin).toInt()
        // The window may keep its size while the keys inside move, so it is the card that has to ask.
        if (resize) { card.requestLayout(); if (adjust == null) host.onInsetsChanged() }
        val edge = if (s.split) dp(a.side) else dp(maxOf(a.side, 8f)); strip.bounds(edge, if (s.split) dp(a.gap) else 0f); halve(panel)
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

    fun openPanel(v: View) { if (panel === v) return; closePanel(); if (v === leaving) { panelOut.snap(0f) }; (v.parent as? ViewGroup)?.removeView(v); panel = v; halve(v); card.addView(v, card.indexOfChild(overlay)); v.translationX = handX; keyboard.cancelTouches(); panelIn.snap(0f); panelIn.to(1f); keyboard.visibility = INVISIBLE; pad?.let { it.cancel(); it.visibility = INVISIBLE }; mascot?.visibility = INVISIBLE; layBoard() }
    fun closePanel() { val p = panel ?: return; panel = null; panelOut.snap(0f); leaving = p; p.translationY = 0f; panelOut.snap(1f); panelOut.to(0f); keyboard.visibility = VISIBLE; pad?.visibility = VISIBLE; layBoard(); showMascot() }

    // What a password manager offers lies on the strip.
    var fills: FillBar? = null; private set
    fun fill(views: List<View>, pinned: List<View>) {
        if (views.isEmpty() && pinned.isEmpty()) { val f = fills ?: return; fills = null; strip.filled = false; card.removeView(f); return }
        val f = fills ?: FillBar(context, strip).also { fills = it; it.translationX = handX; card.addView(it, card.indexOfChild(strip) + 1) }; f.set(views, pinned); strip.filled = true; showFills()
    }
    private fun showFills() { fills?.visibility = if (strip.filling && strip.visibility == VISIBLE) VISIBLE else INVISIBLE }

    // A visitor between the halves of the keyboard.
    var mascot: Mascot? = null; private set
    private fun showMascot() { mascot?.visibility = if (panel == null && pad == null && !boarded) VISIBLE else INVISIBLE }
    fun summon() { if (!screen.split || panel != null || adjust != null || pad != null || boarded) return; mascot?.let { it.jump(); return }; val m = Mascot(context, theme); mascot = m; card.addView(m, card.indexOfChild(overlay)); m.layout(0, 0, card.width, card.height); keyboard.watcher = m; seat() }
    fun dismiss() { val m = mascot ?: return; mascot = null; keyboard.watcher = null; card.removeView(m) }
    /** Finds the mascot a place on the space bar, or on the ground when there is none in the middle, beside whatever keys were put there. Without enough room it leaves. */
    private fun seat() {
        val m = mascot ?: return; val a = arrange ?: return; if (!screen.split) { dismiss(); return }; if (keyboard.width == 0) return
        val z = a.zones(screen)[2]; val l = dp(z.l); val r = dp(z.r); val mid = (l + r) / 2; val bar = keyboard.geometry?.cells?.firstOrNull { !it.extra && it.l < mid && it.r > mid && it.t > 0f }; val floor = if (bar != null) keyboard.face(bar).top else dp(a.keysH(screen))
        val taken = a.placed(screen).map { it.second }.filter { it.common(z) > 0f && dp(it.t) < floor }.sortedBy { it.l }; var at = l; var best = l; var room = 0f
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
    fun dropPad() { val p = pad ?: return; pad = null; p.cancel(); p.stop(); card.removeView(p); keyboard.cover(null, 0f); showMascot() }
    // Or something from the clipboard to look at, which stays there until it is closed. As long as it has no place, on another screen or in another mode, it waits.
    var board: Sheet? = null; private set
    /** While the screen is locked it is nobody's business. */
    var hushed = false; set(v) { if (field != v) { field = v; layBoard(); showMascot() } }
    private val boarded get() = board?.visibility == VISIBLE
    private val rise = Spring(520f, .9f) { v -> board?.let { it.alpha = v.coerceIn(0f, 1f); it.scaleX = .9f + .1f * v; it.scaleY = it.scaleX } }
    /** Whether there is a place for it. */
    val roomy get() = screen.split && adjust == null && padRoom()
    fun openBoard(s: Sheet, animate: Boolean) { dropPad(); dropBoard(); board = s; fitPad(); card.addView(s, card.indexOfChild(overlay)); layBoard(); showMascot(); if (animate) { rise.snap(0f); rise.to(1f) } else rise.snap(1f) }
    fun dropBoard() { val s = board ?: return; board = null; Ticker.stop(rise); card.removeView(s); keyboard.cover(null, 0f); showMascot() }
    private fun layBoard() { val s = board ?: return; val on = !hushed && panel == null && roomy; s.visibility = if (on) VISIBLE else INVISIBLE; if (!on) { keyboard.cover(null, 0f); return }
        val w = padAt.width().toInt(); val h = padAt.height().toInt(); val l = padAt.left.toInt(); val t = keyboard.top + padAt.top.toInt(); s.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); s.layout(l, t, l + w, t + h); keyboard.cover(padAt, 1f) }

    private fun layPad() { layBoard(); val p = pad ?: return; if (!padRoom()) { dropPad(); return }; val w = padAt.width().toInt(); val h = padAt.height().toInt(); keyboard.geometry?.cells?.firstOrNull { !it.extra }?.let { p.figure = keyboard.face(it).height() * FIGURE }; p.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); val l = padAt.left.toInt(); val t = keyboard.top + padAt.top.toInt(); p.layout(l, t, l + w, t + h) }

    // While the keyboard is being adjusted its window fills the screen and the app underneath keeps the space it had, so that dragging moves nothing but keys.
    var adjust: Adjust? = null; private set
    private var frozen = 0
    fun startAdjust(v: Adjust) { if (adjust != null) return; closePanel(); dismiss(); dropPad(); keyboard.cancelTouches(); frozen = visibleH; adjust = v; layBoard(); addView(v); strip.visibility = INVISIBLE; showFills(); requestLayout(); host.onInsetsChanged() }
    fun stopAdjust() { val v = adjust ?: return; adjust = null; removeView(v); layBoard(); showMascot(); strip.visibility = VISIBLE; showFills(); requestLayout(); host.onInsetsChanged(); invalidate() }
    /** Picking a key takes the place of the keys for a moment. */
    fun pauseAdjust(on: Boolean) { val v = adjust ?: return; v.visibility = if (on) GONE else VISIBLE; strip.visibility = if (on) VISIBLE else INVISIBLE; showFills() }
    /** Where the keyboard view begins in the window. */
    val keysX get() = card.left + card.translationX; val keysY get() = card.top + card.translationY + keyboard.top

    private val visibleH get() = (if (trOn) trH else 0) + stripH + kbH + bottom
    private val fullH get() = headroom + trH + stripH + kbH + bottom
    private val tall get() = screen.float || adjust != null
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val limit = MeasureSpec.getSize(hs).let { if (it == 0 || MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else it }; val h = if (tall) (if (limit == Int.MAX_VALUE) resources.displayMetrics.heightPixels else limit) else minOf(fullH, limit); setMeasuredDimension(w, h)
        val cw = if (screen.float) minOf(w, dp(arrange?.wide ?: 380f).toInt()) else w; val bw = barW(cw)
        fun ex(v: Int) = MeasureSpec.makeMeasureSpec(maxOf(0, v), MeasureSpec.EXACTLY)
        val ch = if (screen.float) fullH - bottom + dp(18) else h; card.measure(ex(cw), ex(ch)); adjust?.measure(ex(w), ex(h)); val ph = ex(kbH - chin)
        translate.measure(ex(bw), ex(trH)); strip.measure(ex(bw), ex(stripH)); fills?.measure(ex(bw), ex(stripH)); keyboard.measure(ex(cw), ex(kbH)); overlay.measure(ex(cw), ex(ch)); panel?.measure(ex(bw), ph); leaving?.measure(ex(bw), ph)
    }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t; val cw = card.measuredWidth
        if (screen.float) { val ch = card.measuredHeight; card.layout(0, 0, cw, ch); if (fx < 0) { fx = (w - cw) / 2f; fy = h - ch - dp(60f) } else if (floatH != 0) fy -= ch - floatH; floatH = ch; moveFloat(0f, 0f); if (slide.x != 0f) slide.snap(0f) }
        else { card.layout(0, 0, cw, h); card.translationX = 0f; card.translationY = 0f; val x = handTarget(); if (slide.target != x || c) slide.snap(x) }
        adjust?.layout(0, 0, w, h); if (adjust == null) host.onInsetsChanged()
    }
    private fun place(w: Int, h: Int) { val b = if (screen.float) h - dp(18) else h - bottom; val k = b - kbH; val bw = barW(w); keyboard.layout(0, k, w, b); panel?.layout(0, k, bw, b - chin); leaving?.layout(0, k, bw, b - chin); strip.layout(0, k - stripH, bw, k); fills?.layout(0, k - stripH, bw, k); translate.layout(0, k - stripH - trH, bw, k - stripH); overlay.layout(0, 0, w, h); mascot?.let { it.layout(0, 0, w, h); seat() }; layPad() }
    private fun moveFloat(dx: Float, dy: Float) { fx = (fx + dx).coerceIn(0f, maxOf(0f, (width - card.width).toFloat())); fy = (fy + dy).coerceIn(-(headroom + trH).toFloat(), maxOf(0f, (height - card.height - bottom).toFloat())); card.translationX = fx; card.translationY = fy; invalidate() }

    /** Space the app must give up, and the area that takes touches. */
    fun insets(content: IntArray, region: Region) {
        if (adjust != null) { content[0] = if (screen.float) height else maxOf(0, height - frozen); region.set(0, 0, width, height) }
        else if (screen.float) { content[0] = height; val t = (fy + headroom + if (trOn) 0 else trH).toInt(); region.set(fx.toInt(), t, fx.toInt() + card.width, fy.toInt() + card.height) }
        else { val t = height - visibleH; content[0] = maxOf(0, t); region.set(0, maxOf(0, t), width, height) }
    }

    override fun onDraw(c: Canvas) {
        bg.color = theme.bg; if (adjust != null) c.drawColor(0x59000000)
        if (screen.float) { val t = fy + headroom + trH - trH * trSlide.x; bg.isAntiAlias = true; bg.setShadowLayer(dp(8f), 0f, dp(3f), 0x55000000); c.drawRoundRect(fx, t, fx + card.width, fy + card.height, dp(18f), dp(18f), bg); bg.clearShadowLayer(); bg.color = theme.textDim; c.drawRoundRect(fx + card.width / 2f - dp(22f), fy + card.height - dp(11f), fx + card.width / 2f + dp(22f), fy + card.height - dp(7f), dp(2f), dp(2f), bg) }
        else c.drawRect(0f, height - bottom - kbH - stripH - trH * trSlide.x, width.toFloat(), height.toFloat(), bg)
    }

    // Dragging the handle under a floating keyboard.
    private var lx = 0f; private var ly = 0f; private var dragging = false
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean { if (screen.float && e.actionMasked == MotionEvent.ACTION_DOWN && e.x >= fx && e.x < fx + card.width && e.y > fy + card.height - dp(18f)) { dragging = true; return true }; return false }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; dragging = screen.float && e.y > fy + card.height - dp(18f) }; MotionEvent.ACTION_MOVE -> if (dragging) { moveFloat(e.x - lx, e.y - ly); lx = e.x; ly = e.y }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; requestLayout() } }; return true }

    companion object { const val STRIP = 46; /** How tall the mascot is, in keys, wherever she stands. */ private const val FIGURE = 1.35f }
    fun visibleRect(out: Rect) { val r = Region(); insets(IntArray(1), r); out.set(r.bounds) }
}
