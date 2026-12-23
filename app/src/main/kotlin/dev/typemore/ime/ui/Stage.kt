package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import dev.typemore.ime.Mode
import dev.typemore.ime.R

/**
 * The whole keyboard window. The window is taller than what is visible: the transparent space on top
 * lets previews, menus and the translation bar appear without resizing the window, which would make
 * the app underneath lay itself out again.
 */
@SuppressLint("ViewConstructor")
class Stage(ctx: Context, var theme: Theme, kbHost: KeyboardView.Host, stripHost: StripView.Host, private val host: Host) : ViewGroup(ctx) {
    interface Host { fun onHand(mode: Int); fun onLeaveOneHand(); fun onInsetsChanged(); fun translateTarget(); fun translateClose(); fun translateRetry() }

    val overlay = Overlay(ctx, theme); val keyboard = KeyboardView(ctx, theme, overlay, kbHost); val strip = StripView(ctx, theme, stripHost)
    val translate = TranslateBar(ctx, theme, host::translateTarget, host::translateClose, host::translateRetry)
    /** Everything that moves together between the hands. */
    private val card = object : ViewGroup(ctx) { override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) = place(r - l, b - t) }
    private val bg = Paint(); private val rail = Rail(ctx)
    var panel: View? = null; private set
    private var leaving: View? = null

    var mode = Mode.FULL; private set
    private var kbH = 0; private var share = 100; private var bottom = 0; private var trOn = false
    private val headroom = dp(64); private val stripH = dp(46); private val trH = dp(50)
    private var handX = 0f
    private val slide = Spring(430f, .86f, .3f) { handX = it; card.translationX = it; railSide(); invalidate() }
    /** The rail lives on whichever side the keyboard is not. */
    private fun railSide() { val span = width - card.width; val x = if (handX > span / 2f) 0f else card.width.toFloat(); if (rail.translationX != x) rail.translationX = x; rail.invalidate() }
    private val trSlide = Spring(620f, .92f) { val y = trH * (1 - it); translate.translationY = y; translate.alpha = it.coerceIn(0f, 1f); invalidate() }
    private val panelIn = Spring(560f, .95f) { v -> panel?.let { it.translationY = (1 - v) * dp(28f); it.alpha = v.coerceIn(0f, 1f) } }
    private val panelOut = Spring(900f, 1f) { v -> leaving?.let { it.alpha = v.coerceIn(0f, 1f); if (v <= .01f) { card.removeView(it); leaving = null } } }
    private var fx = -1f; private var fy = -1f

    init {
        clipChildren = false; clipToPadding = false; card.clipChildren = false; setWillNotDraw(false); addView(rail); addView(card)
        for (v in listOf(translate, strip, keyboard, overlay)) card.addView(v); trSlide.snap(0f); translate.visibility = GONE
    }

    fun restyle(t: Theme) { theme = t; strip.restyle(t); keyboard.restyle(t); overlay.theme = t; translate.theme = t; translate.invalidate(); rail.invalidate(); invalidate(); when (val p = panel) { is EmojiPanel -> p.restyle(t); is ClipPanel -> p.restyle(t); is ResultPanel -> p.restyle(t); is RowList -> { p.theme = t; p.reload(true) } } }

    /** @param height of the key area in px */
    fun configure(m: Int, height: Int, widthShare: Int, animate: Boolean) {
        val was = mode; val resize = height != kbH || widthShare != share || m != was && (float(m) || float(was) || one(m) != one(was)); mode = m; kbH = height; share = widthShare
        rail.visibility = if (one(m)) VISIBLE else GONE; if (resize) { requestLayout(); host.onInsetsChanged() }
        if (width > 0 && !float(m)) slideTo(animate && !resize) else if (!one(m) && !float(m)) slide.snap(0f)
        invalidate()
    }
    private fun one(m: Int) = m == Mode.LEFT || m == Mode.RIGHT
    private fun float(m: Int) = m == Mode.FLOAT
    private fun cardWidth(w: Int) = if (one(mode)) w * share / 100 else if (float(mode)) minOf(w, dp(380)) else w
    private fun slideTo(animate: Boolean) { val x = if (mode == Mode.RIGHT) (width - cardWidth(width)).toFloat() else 0f; if (animate) { if (push != 0f) slide.v = push; slide.to(x) } else slide.snap(x); push = 0f }
    /** Speed in px/s that the next change of sides starts with: a flicked keyboard flies, a tapped one glides. */
    var push = 0f

    fun setBottomInset(px: Int) { if (px != bottom) { bottom = px; requestLayout(); host.onInsetsChanged() } }
    fun showTranslate(on: Boolean) { if (on == trOn) return; trOn = on; translate.visibility = VISIBLE; trSlide.to(if (on) 1f else 0f); host.onInsetsChanged(); if (!on) translate.postDelayed({ if (!trOn) translate.visibility = GONE }, 260) }

    fun openPanel(v: View) { if (panel === v) return; closePanel(); if (v === leaving) { panelOut.snap(0f) }; (v.parent as? ViewGroup)?.removeView(v); panel = v; card.addView(v, card.indexOfChild(overlay)); keyboard.cancelTouches(); panelIn.snap(0f); panelIn.to(1f); keyboard.visibility = INVISIBLE }
    fun closePanel() { val p = panel ?: return; panel = null; panelOut.snap(0f); leaving = p; p.translationY = 0f; panelOut.snap(1f); panelOut.to(0f); keyboard.visibility = VISIBLE }

    private val visibleH get() = (if (trOn) trH else 0) + stripH + kbH + bottom
    private val fullH get() = headroom + trH + stripH + kbH + bottom
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val limit = MeasureSpec.getSize(hs).let { if (it == 0 || MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else it }; val h = if (float(mode)) (if (limit == Int.MAX_VALUE) resources.displayMetrics.heightPixels else limit) else minOf(fullH, limit); setMeasuredDimension(w, h)
        val cw = cardWidth(w)
        fun ex(v: Int) = MeasureSpec.makeMeasureSpec(maxOf(0, v), MeasureSpec.EXACTLY)
        val ch = if (float(mode)) fullH - bottom + dp(18) else h; card.measure(ex(cw), ex(ch)); rail.measure(ex(w - cw), ex(kbH))
        translate.measure(ex(cw), ex(trH)); strip.measure(ex(cw), ex(stripH)); keyboard.measure(ex(cw), ex(kbH)); overlay.measure(ex(cw), ex(ch)); panel?.measure(ex(cw), ex(kbH)); leaving?.measure(ex(cw), ex(kbH))
    }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t; val cw = card.measuredWidth
        if (float(mode)) { card.layout(0, 0, cw, card.measuredHeight); if (fx < 0) { fx = (w - cw) / 2f; fy = h - card.measuredHeight - dp(60f) }; moveFloat(0f, 0f) }
        else { card.layout(0, 0, cw, h); card.translationY = 0f; val x = if (mode == Mode.RIGHT) (w - cw).toFloat() else 0f; if (slide.target != x || c) slide.snap(x); val y = h - bottom - kbH; rail.layout(0, y, w - cw, y + kbH); railSide() }
        host.onInsetsChanged()
    }
    private fun place(w: Int, h: Int) { val b = if (float(mode)) h - dp(18) else h - bottom; val k = b - kbH; keyboard.layout(0, k, w, b); panel?.layout(0, k, w, b); leaving?.layout(0, k, w, b); strip.layout(0, k - stripH, w, k); translate.layout(0, k - stripH - trH, w, k - stripH); overlay.layout(0, 0, w, h) }
    private fun moveFloat(dx: Float, dy: Float) { fx = (fx + dx).coerceIn(0f, maxOf(0f, (width - card.width).toFloat())); fy = (fy + dy).coerceIn(-(headroom + trH).toFloat(), maxOf(0f, (height - card.height - bottom).toFloat())); card.translationX = fx; card.translationY = fy; invalidate() }

    /** Space the app must give up, and the area that takes touches. */
    fun insets(content: IntArray, region: Region) {
        if (float(mode)) { content[0] = height; val t = (fy + headroom + if (trOn) 0 else trH).toInt(); region.set(fx.toInt(), t, fx.toInt() + card.width, fy.toInt() + card.height) }
        else { val t = height - visibleH; content[0] = maxOf(0, t); region.set(0, maxOf(0, t), width, height) }
    }

    override fun onDraw(c: Canvas) {
        bg.color = theme.bg
        if (float(mode)) { val t = fy + headroom + trH - trH * trSlide.x; bg.isAntiAlias = true; bg.setShadowLayer(dp(8f), 0f, dp(3f), 0x55000000); c.drawRoundRect(fx, t, fx + card.width, fy + card.height, dp(18f), dp(18f), bg); bg.clearShadowLayer(); bg.color = theme.textDim; c.drawRoundRect(fx + card.width / 2f - dp(22f), fy + card.height - dp(11f), fx + card.width / 2f + dp(22f), fy + card.height - dp(7f), dp(2f), dp(2f), bg) }
        else c.drawRect(0f, height - bottom - kbH - stripH - trH * trSlide.x, width.toFloat(), height.toFloat(), bg)
    }

    // Dragging the handle under a floating keyboard.
    private var lx = 0f; private var ly = 0f; private var dragging = false
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean { if (float(mode) && e.actionMasked == MotionEvent.ACTION_DOWN && e.y > fy + card.height - dp(18f)) { dragging = true; return true }; return false }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; dragging = float(mode) && e.y > fy + card.height - dp(18f) }; MotionEvent.ACTION_MOVE -> if (dragging) { moveFloat(e.x - lx, e.y - ly); lx = e.x; ly = e.y }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; requestLayout() } }; return true }

    /** The strip of space beside a one-handed keyboard. */
    @SuppressLint("ViewConstructor")
    private inner class Rail(ctx: Context) : View(ctx) {
        override fun onDraw(c: Canvas) {
            val span = (this@Stage.width - card.width).toFloat(); if (span <= 0) return
            Icons.draw(c, context, if (handX > span / 2) R.drawable.ic_chevron_left else R.drawable.ic_chevron_right, theme.textDim, width / 2f, height * .5f, dp(30f)); Icons.draw(c, context, R.drawable.ic_open_in_full, theme.textDim, width / 2f, height * .18f, dp(20f))
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN) { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); if (e.y < height * .32f) host.onLeaveOneHand() else host.onHand(if (mode == Mode.RIGHT) Mode.LEFT else Mode.RIGHT) }; return true }
    }
    fun visibleRect(out: Rect) { val r = Region(); insets(IntArray(1), r); out.set(r.bounds) }
}
