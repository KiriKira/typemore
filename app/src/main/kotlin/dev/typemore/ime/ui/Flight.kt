package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as Window

/**
 * An entry of the clipboard under a finger. The card itself comes out of the list and follows the finger, above the keyboard it takes the shape of the window it would become, between the halves that of what would stay there.
 * So letting go changes nothing any more: what is there then stays there, and otherwise the card returns to its place in the list.
 *
 * It has a window over the whole screen, because that of the keyboard ends a little above the keys. All places are in pixels of the screen.
 */
@SuppressLint("ViewConstructor")
class Flight(ctx: Context, private val theme: Theme, /** What it looks like in the list, and where it is there. */ private val card: View, /** A picture, which looks much the same everywhere. */ private val picture: Boolean, private val home: RectF, /** Where the finger is on it. */ x: Float, y: Float,
    /** Between the halves of the keyboard, if there is room. */ val gap: RectF?, /** Everything above this is the app. */ private val edge: Float, private val host: Host) : ViewGroup(ctx) {
    interface Host { /** It can be seen now, and the list no longer has to show it. */ fun onLifted(); /** The list has it again, or it is where it was let go. */ fun onLanded() }
    enum class Place { APP, GAP }
    /** How it looks somewhere else: [view], [w] times [h] large, and [at] says where it is with the finger at a point. */
    private class Form(val view: View, val w: Int, val h: Int, val at: (Float, Float, RectF) -> Unit)
    private var app: Form? = null; private var mid: Form? = null

    private var fx = x; private var fy = y; private val x0 = x; private val y0 = y
    /** Where the finger holds it, as a part of its size: there it stays, however large it becomes. */
    val gripX = ((x - home.left) / home.width()).coerceIn(0f, 1f); val gripY = ((y - home.top) / home.height()).coerceIn(0f, 1f)
    /** Where it would go now. */ var over: Place? = null; private set

    // Each of these goes from 0 to 1 by itself, and the shape is always made from all of them: whatever changes on the way, nothing jumps.
    private val lift = Spring(480f, .8f, .001f) { pose() }; private val open = Spring(420f, .88f, .001f) { pose() }; private val sink = Spring(420f, .82f, .001f) { pose() }
    /** Let go of, it fills its place without a rim. */ private val rest = Spring(520f, 1f, .001f) { pose() }
    /** The place between the halves lights up. */ private val glow = Tween(160f) { invalidate() }
    private val fade = Tween(90f) { v -> box.alpha = 1 - v; if (v == 1f) gone() }
    private var ending = false; private var then: (() -> Unit)? = null; private var there = false; private var lifted = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val spot = IntArray(2); private val r = RectF(); private val t = RectF()
    private var round = dp(12f)
    private val box = object : ViewGroup(ctx) {
        init { clipToOutline = true; setBackgroundColor(theme.card); outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, round) } }
        /** What is in it keeps its size and is only drawn larger or smaller. */ override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {}
    }

    init { setWillNotDraw(false); clipChildren = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS; addView(box); put(card, home.width().toInt(), home.height().toInt()) }
    private fun put(v: View, w: Int, h: Int) { box.addView(v); v.measure(ex(w), ex(h)); v.layout(0, 0, w, h); v.pivotX = 0f; v.pivotY = 0f }
    private fun ex(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY)

    /** As a window above the apps, once that is known. */
    fun asWindow(v: View, w: Int, h: Int, at: (Float, Float, RectF) -> Unit) { app = Form(v, w, h, at); put(v, w, h); steer() }
    /** The window it would become if it were let go now. */
    fun window(): Rect? { val a = app ?: return null; val o = RectF(); a.at(fx, fy, o); return Rect(o.left.toInt(), o.top.toInt(), o.right.toInt(), o.bottom.toInt()) }
    /** Between the halves. */
    fun asBoard(v: View) { val g = gap ?: return; mid = Form(v, g.width().toInt(), g.height().toInt()) { _, _, o -> o.set(g); val m = dp(5f) * (1 - rest.x); o.inset(m, m) }.also { put(v, it.w, it.h) }; steer() }

    /** Returns whether it came over another place than before. */
    fun move(x: Float, y: Float): Boolean {
        if (ending) return false; fx = x; fy = y; val was = over; val g = gap
        // Many cards lie where the gap is, so one has to have been moved for that to mean something. Once there it does not leave at the first tremble.
        over = if (y < edge) Place.APP else if (g != null && (was == Place.GAP || kotlin.math.hypot(x - x0, y - y0) > dp(36f)) && r.apply { set(g); if (was == Place.GAP) inset(-dp(14f), -dp(14f)) }.contains(x, y)) Place.GAP else null
        steer(); pose(); return over != was && over != null
    }
    private fun steer() { open.to(if (over == Place.APP && app != null) 1f else 0f); sink.to(if (over == Place.GAP && mid != null) 1f else 0f) }

    /** Lets it stay where it is; [done] shows there what it has become. */
    fun land(done: () -> Unit) = end(done)
    /** Back into the list. */
    fun back() { over = null; end {}  }
    private fun end(done: () -> Unit) { if (ending) return; ending = true; then = done; steer(); lift.to(if (over != null) 1f else 0f); if (over != null) rest.to(1f); glow.to(0f); settle() }
    private fun still(s: Spring) = s.x == s.target && s.v == 0f
    private fun settle() { if (!ending || there || !(still(lift) && still(open) && still(sink) && still(rest))) return; there = true; arrived(); fade.to(1f) }
    private fun arrived() { then?.invoke(); then = null; host.onLanded() }
    /** At once, whatever it was doing. */
    fun drop() { if (!ending || !there) { ending = true; there = true; arrived() }; gone() }

    private fun mix(a: RectF, b: RectF, k: Float) { a.left += (b.left - a.left) * k; a.top += (b.top - a.top) * k; a.right += (b.right - a.right) * k; a.bottom += (b.bottom - a.bottom) * k }
    private fun pose() {
        val w = home.width() * LIFTED; val h = home.height() * LIFTED; r.set(fx - gripX * w, fy - gripY * h, fx + (1 - gripX) * w, fy + (1 - gripY) * h)
        app?.let { if (open.x != 0f) { it.at(fx, fy, t); mix(r, t, open.x) } }; mid?.let { if (sink.x != 0f) { it.at(fx, fy, t); mix(r, t, sink.x) } }
        t.set(r); r.set(home); mix(r, t, lift.x)
        val bw = maxOf(1, (r.width() + .5f).toInt()); val bh = maxOf(1, (r.height() + .5f).toInt()); round = dp(12f) + dp(2f) * maxOf(open.x, sink.x).coerceIn(0f, 1f); if (box.width != bw || box.height != bh) box.layout(0, 0, bw, bh)
        box.translationX = r.left - spot[0]; box.translationY = r.top - spot[1]; box.elevation = dp(9f) * lift.x.coerceIn(0f, 1f) * (1 - rest.x * if (over == Place.GAP) 1f else .55f)
        val a = open.x.coerceIn(0f, 1f); val m = sink.x.coerceIn(0f, 1f); 
        // Words are gone before the others come, or neither could be read. One picture simply turns into the other.
        show(card, home.width(), bw, if (picture) 1f else 1 - maxOf(a, m) * 2.4f); app?.let { show(it.view, it.w.toFloat(), bw, if (picture) a * 1.8f else (a * 1.6f - .6f) * (1 - m)) }; mid?.let { show(it.view, it.w.toFloat(), bw, if (picture) m * 1.8f else m * 1.6f - .6f) }
        settle()
    }
    private fun show(v: View, w: Float, now: Int, a: Float) { val k = now / w; v.scaleX = k; v.scaleY = k; v.alpha = a.coerceIn(0f, 1f) }

    override fun onMeasure(ws: Int, hs: Int) = setMeasuredDimension(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs))
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { getLocationOnScreen(spot); pose() }
    /** The place between the halves needs no words: it lights up a little while something can go there, and more when it is about to. */
    override fun onDraw(c: Canvas) {
        val g = gap ?: return; val a = glow.x; if (a <= 0f) return; r.set(g); r.offset(-spot[0].toFloat(), -spot[1].toFloat()); val s = dp(10f) * (1 - a); r.inset(s, s); val on = sink.x.coerceIn(0f, 1f); val e = dp(14f)
        fill.style = Paint.Style.FILL; fill.color = theme.bg; fill.alpha = (235 * a).toInt(); c.drawRoundRect(r, e, e, fill); fill.color = theme.accent; fill.alpha = ((26 + 34 * on) * a).toInt(); c.drawRoundRect(r, e, e, fill)
        fill.style = Paint.Style.STROKE; fill.strokeWidth = dp(1.5f); fill.alpha = ((70 + 150 * on) * a).toInt(); val i = dp(.75f); r.inset(i, i); c.drawRoundRect(r, e, e, fill)
    }

    // ---- its window
    private var wm: WindowManager? = null; private var rooted = false
    /** Above the keyboard [s]. If the system does not let it, it stays inside that. */
    fun start(s: Stage) {
        val lp = Window(Window.MATCH_PARENT, Window.MATCH_PARENT, Window.TYPE_APPLICATION_PANEL, Window.FLAG_NOT_FOCUSABLE or Window.FLAG_NOT_TOUCHABLE or Window.FLAG_LAYOUT_IN_SCREEN or Window.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)
        lp.token = s.windowToken; lp.title = "Typemore"; lp.windowAnimations = 0; if (Build.VERSION.SDK_INT >= 30) { lp.fitInsetsTypes = 0; lp.layoutInDisplayCutoutMode = Window.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS } else lp.layoutInDisplayCutoutMode = Window.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        val m = s.context.getSystemService(WindowManager::class.java); if (runCatching { m.addView(this, lp) }.isSuccess) wm = m else { rooted = true; s.guest(this) }
        // The list may only let go of the card when it can be seen here, or it would blink.
        viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener { override fun onPreDraw(): Boolean { viewTreeObserver.removeOnPreDrawListener(this); postOnAnimation(::up); return true } })
    }
    private fun up() { if (lifted || ending) return; lifted = true; host.onLifted(); lift.to(1f); glow.to(1f) }
    private fun gone() { for (a in listOf(lift, open, sink, rest)) Ticker.stop(a); Ticker.stop(glow); Ticker.stop(fade); if (rooted) (parent as? ViewGroup)?.removeView(this) else wm?.let { runCatching { it.removeViewImmediate(this) } }; wm = null }
    private companion object { /** How much larger it is in the hand. */ const val LIFTED = 1.03f }
}
