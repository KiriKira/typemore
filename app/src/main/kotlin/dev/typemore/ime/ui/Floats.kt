package dev.typemore.ime.ui

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout

/**
 * Entries of the clipboard in small windows above all apps, which stay when the keyboard goes. They live as long as the input method is the one in use, and need the permission to be shown there.
 * The keyboard covers such windows, so while it is there they keep above it, and afterwards return to where they were put.
 */
class Floats(private val app: Context, private val copy: (String) -> Unit) : Sheet.Host {
    private class One(val sheet: Sheet, val root: View, val lp: LayoutParams, /** Where it goes when nothing is in the way. */ var y: Int)
    private val all = ArrayList<One>()
    val count get() = all.size
    private val wm: WindowManager by lazy { (if (Build.VERSION.SDK_INT >= 30) app.createDisplayContext(app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)).createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null) else app).getSystemService(WindowManager::class.java) }
    /** Upper edge of the keyboard on the screen. */
    private var ceiling = Int.MAX_VALUE

    /** The screen without the bars of the system. */
    private fun room(): Rect = if (Build.VERSION.SDK_INT >= 30) { val m = wm.currentWindowMetrics; val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); m.bounds.run { Rect(left + i.left, top + i.top, right - i.right, bottom - i.bottom) } }
        else { val p = android.graphics.Point(); @Suppress("DEPRECATION") wm.defaultDisplay.getSize(p); Rect(0, dp(24), p.x, p.y) }

    /** How large the window for [s] is at first. */
    private fun size(s: Sheet, r: Rect): Pair<Int, Int> {
        val b = s.what.picture; var w = minOf((r.width() * if (b != null) .72f else .62f).toInt(), dp(if (b != null) 360 else 280)); val most = minOf((r.height() * if (b != null) .45f else .4f).toInt(), dp(if (b != null) 420 else 340)); var h = s.wish(w)
        // A tall picture becomes narrower, a long text scrolls.
        if (h > most) { if (b != null) w = maxOf(dp(LEAST_W), (most.toFloat() * b.width / b.height).toInt()); h = most }; return minOf(w, r.width() - dp(EDGE) * 2) to minOf(maxOf(h, dp(LEAST_H)), r.height() - dp(EDGE) * 2)
    }
    /** Lets [f] look like the window that [what] would get, held where the finger has it, and never behind the keyboard. */
    fun preview(f: Flight, what: Shown, theme: Theme) {
        // More than this does not fit into a new window.
        val s = Sheet(app, theme, Shown(what.id, what.text?.take(4000), what.picture), this); s.mover = object : Sheet.Mover { override fun move(dx: Int, dy: Int) {}; override fun size(dx: Int, dy: Int) {} }; val r = room(); val (w, h) = size(s, r); val e = dp(EDGE)
        f.asWindow(s, w, h) { x, y, out -> val l = (x - f.gripX * w).toInt().coerceIn(r.left + e, r.right - e - w); val t = minOf((y - f.gripY * h).toInt().coerceAtMost(r.bottom - e - h), ceiling - e - h).coerceAtLeast(r.top + e); out.set(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat()) }
    }

    /** Null if the system does not let it. An entry that is there already comes to the front. [at] is where it goes, if that was chosen. */
    fun show(what: Shown, theme: Theme, at: Rect? = null): View? {
        val old = all.find { it.sheet.what.id == what.id }; if (old != null) remove(old) else if (all.size >= MOST) remove(all[0])
        val s = Sheet(app, theme, what, this); val root = FrameLayout(app).apply { clipToPadding = false; clipChildren = false; setPadding(dp(EDGE), dp(EDGE), dp(EDGE), dp(EDGE)); addView(s, FrameLayout.LayoutParams(-1, -1)) }; s.elevation = dp(4f)
        val r = room(); val b = what.picture; val (w, h) = if (at != null) at.width() to at.height() else size(s, r)
        val lp = LayoutParams(w + dp(EDGE) * 2, h + dp(EDGE) * 2, LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.LEFT; lp.title = "Typemore"; lp.windowAnimations = if (at != null) 0 else android.R.style.Animation_Toast; if (Build.VERSION.SDK_INT >= 30) { lp.fitInsetsTypes = 0; lp.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        val step = dp(22) * (if (old != null) all.size + 1 else all.size); val one = One(s, root, lp, r.top + dp(10) + step); lp.x = r.right - lp.width - dp(6) - step; if (at != null) { lp.x = at.left - dp(EDGE); one.y = at.top - dp(EDGE) }; place(one, r)
        s.mover = object : Sheet.Mover {
            override fun move(dx: Int, dy: Int) { lp.x += dx; one.y = lp.y + dy; fit(one) }
            override fun size(dx: Int, dy: Int) { val a = room(); val e = dp(EDGE) * 2; val nw = (lp.width + dx).coerceIn(dp(LEAST_W) + e, maxOf(dp(LEAST_W) + e, a.right - lp.x))
                // A picture keeps its shape: whichever way the finger goes further decides.
                if (b != null) { val k = b.height.toFloat() / b.width; val x = if (kotlin.math.abs(dx) * k >= kotlin.math.abs(dy)) nw - e else ((lp.height + dy - e) / k).toInt(); val least = maxOf(dp(LEAST_W), (dp(LEAST_H) / k).toInt()); lp.width = x.coerceIn(least, maxOf(least, minOf(a.right - lp.x - e, ((a.height() - e) / k).toInt()))) + e; lp.height = ((lp.width - e) * k).toInt() + e }
                else { lp.width = nw; lp.height = (lp.height + dy).coerceIn(dp(LEAST_H) + e, maxOf(dp(LEAST_H) + e, a.bottom - lp.y)) }; fit(one) }
        }
        if (runCatching { wm.addView(root, lp) }.isFailure) return null; all += one; return s
    }
    private fun place(o: One, r: Rect) { val lp = o.lp; lp.width = minOf(lp.width, r.width()); lp.height = minOf(lp.height, r.height()); lp.x = lp.x.coerceIn(r.left, r.right - lp.width); o.y = o.y.coerceIn(r.top, r.bottom - lp.height); lp.y = minOf(o.y, ceiling - lp.height).coerceAtLeast(r.top) }
    private fun fit(o: One) { place(o, room()); runCatching { wm.updateViewLayout(o.root, o.lp) } }
    /** The keyboard has come up to [top], or is gone. */
    fun keyboard(top: Int) { if (top == ceiling) return; ceiling = top; refit() }
    /** The screen may be another one. */
    fun refit() { for (o in all) fit(o) }
    fun restyle(t: Theme) { for (o in all) o.sheet.theme = t }
    private fun remove(o: One) { all -= o; runCatching { wm.removeView(o.root) } }
    fun clear() { for (o in all.toList()) remove(o) }
    override fun onSheetClosed(s: Sheet) { all.find { it.sheet === s }?.let(::remove) }
    override fun onSheetCopied(text: String) = copy(text)

    companion object {
        /** Room for the shadow, and the smallest it can be, in dp. */ private const val EDGE = 6; private const val LEAST_W = 130; private const val LEAST_H = 84
        /** At once. */ private const val MOST = 5
        fun allowed(c: Context) = Settings.canDrawOverlays(c)
    }
}
