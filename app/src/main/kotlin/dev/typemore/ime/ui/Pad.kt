package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.widget.FrameLayout
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.ui.PadGuest.Side
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow

/**
 * A touchpad for the cursor between the halves of a split keyboard. A tap near one of the four edges is one step to that side. A finger
 * that slides holds a stick: the cursor goes where it points, in any direction, faster the further it is pulled, until it is lifted. Two taps in the
 * middle select the sentence; at the edges two taps are two steps. Grows out of the point where it was called, and shrinks into its × again.
 */
@SuppressLint("ViewConstructor")
class Pad(ctx: Context, var theme: Theme, private val host: Host, /** How far it is open, 0 to 1. */ private val onOpen: Spring.OnValue, private val onGone: () -> Unit) : FrameLayout(ctx), Ticker.Anim {
    interface Host {
        /** Characters and lines to go, and whether more will follow. Zero and no more: stop at once. */
        fun onPad(dx: Int, dy: Int, on: Boolean)
        fun onPadSentence()
    }
    val guest: PadGuest? = PadGuest.make(ctx, theme)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }; private val words = textPaint(dp(12.5f))

    init { setWillNotDraw(false); clipChildren = false; contentDescription = "光标触摸板"; guest?.let { addView(it, LayoutParams(-1, -1)); it.alpha = 0f } }
    fun restyle(t: Theme) { theme = t; guest?.let { it.theme = t; it.invalidate() }; invalidate() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { guest?.stand(w / 2f, h - dp(24f), minOf(h * .55f, dp(90f))) }

    // ---- opening and closing
    /** Where it comes from, and where it goes. */
    private var fromX = 0f; private var fromY = 0f
    var closing = false; private set
    private val spring = Spring(420f, .8f, .002f) { shown(it) }; private val shrink = Spring(700f, 1f, .01f) { shown(it); if (closing && it <= .01f) post(gone) }
    private val gone = Runnable { if (closing) onGone() }
    private var size = 0f
    private fun shown(v: Float) { size = v; onOpen(v.coerceIn(0f, 1f)); guest?.alpha = inner(); invalidate() }
    /** What lies on the pad comes once there is a pad, and goes first. */
    private fun inner() = ((size - .6f) / .35f).coerceIn(0f, 1f)
    fun open(x: Float, y: Float) { fromX = x; fromY = y; hint = if (Prefs.padKnown) 0f else 1f; spring.snap(0f); spring.to(1f); buzz(HapticFeedbackConstants.CONTEXT_CLICK) }
    fun close() { if (closing) return; cancel(); closing = true; guest?.leave(); fromX = width - corner() / 2; fromY = corner() / 2; Ticker.stop(spring); shrink.snap(minOf(1f, size)); shrink.to(0f) }
    fun stop() { closing = false; removeCallbacks(gone); Ticker.stop(spring); Ticker.stop(shrink); Ticker.stop(this) }

    // ---- touch
    private enum class M { IDLE, TOUCH, SLIDE, HOLD }
    private var mode = M.IDLE; private var id = -1; private var x0 = 0f; private var y0 = 0f; private var x = 0f; private var y = 0f; private var since = 0L; private var cross = false
    private var midAt = 0L; private var lastBuzz = 0L
    /** Where the stick points, how far, for how long already, and parts of steps not taken yet. */
    private var ux = 0f; private var uy = 0f; private var force = 0f; private var held = 0f; private var restX = 0f; private var restY = 0f
    private var toldX = 0f; private var toldY = 0f; private var told = -1f

    /** The edge that [x], [y] belongs to; null in the middle. */
    fun side(x: Float, y: Float): Side? { val nx = x * 2 / width - 1; val ny = y * 2 / height - 1; return if (hypot(nx, ny) < .42f) null else if (abs(nx) > abs(ny)) (if (nx < 0) Side.LEFT else Side.RIGHT) else if (ny < 0) Side.UP else Side.DOWN }
    private fun corner() = minOf(dp(CROSS), width * .36f)
    private fun onCross(x: Float, y: Float) = x > width - corner() && y < corner()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (closing) return false; val m = midAt; cancel(); midAt = m; id = e.getPointerId(0); x0 = e.x; y0 = e.y; x = x0; y = y0; since = SystemClock.uptimeMillis(); mode = M.TOUCH; cross = onCross(x, y); hinting = false; Ticker.start(this) }
            MotionEvent.ACTION_MOVE -> { val i = e.findPointerIndex(id); if (i >= 0 && mode != M.IDLE) { x = e.getX(i); y = e.getY(i); if (mode != M.SLIDE && hypot(x - x0, y - y0) > dp(SLOP)) slide(); if (mode == M.SLIDE) aim() } }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == id && mode != M.IDLE) lift()
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }
    private fun slide() { val was = mode; mode = M.SLIDE; cross = false; midAt = 0L; if (was != M.HOLD) { held = 0f; knobX = x0; knobY = y0 }; aim(); if (was != M.HOLD) begin() }
    /** The first step does not wait. */
    private fun begin() { restX = 0f; restY = 0f; if (abs(ux) >= abs(uy)) restX = if (ux < 0) -1f else 1f else restY = if (uy < 0) -1f else 1f }
    private fun aim() {
        var dx = x - x0; var dy = y - y0; val d = hypot(dx, dy); val r = reach(); if (d < 1f) return
        // The stick's foot comes along, so turning back takes effect at once.
        if (d > r) { x0 = x - dx / d * r; y0 = y - dy / d * r; dx = x - x0; dy = y - y0 }
        val l = minOf(d, r); steer(dx, dy); force = ((l - dp(SLOP) * .6f) / (r - dp(SLOP) * .6f)).coerceIn(0f, 1f)
    }
    /** Nearly straight is straight: nobody who goes up wants to drift sideways. */
    private fun steer(dx: Float, dy: Float) { val d = hypot(dx, dy); fun f(v: Float): Float { val a = abs(v / d); return if (a < STRAIGHT) 0f else if (v < 0) -(a - STRAIGHT) else a - STRAIGHT }
        val a = f(dx); val b = f(dy); val n = hypot(a, b); val wx = ux; val wy = uy; ux = a / n; uy = b / n; if (ux * wx <= 0f) restX = 0f; if (uy * wy <= 0f) restY = 0f }
    private fun reach() = minOf(dp(56f), minOf(width, height) * .42f)

    private fun lift() {
        val m = mode; val now = SystemClock.uptimeMillis(); mode = M.IDLE; id = -1
        if (m != M.TOUCH) { halt(); return }
        if (cross) { if (onCross(x, y)) { buzz(HapticFeedbackConstants.KEYBOARD_TAP); close() }; return }
        val s = side(x0, y0); ping(x, y)
        if (s != null) { midAt = 0L; glow[s.ordinal] = 1f; push[s.ordinal] = 1f; host.onPad(s.x, s.y, false); guest?.tap(s) }
        else if (midAt != 0L && since - midAt < TWICE) { midAt = 0L; host.onPadSentence() } else midAt = now
    }
    private fun halt() { host.onPad(0, 0, false); told = -1f; force = 0f; guest?.rest() }
    /** As if the finger had been lifted, but not as a tap. */
    fun cancel() { val m = mode; mode = M.IDLE; id = -1; midAt = 0L; if (m == M.SLIDE || m == M.HOLD) halt() }

    /** The cursor took a step. */
    fun moved() { val now = SystemClock.uptimeMillis(); if (now - lastBuzz >= 45) { lastBuzz = now; buzz(HapticFeedbackConstants.TEXT_HANDLE_MOVE) } }
    fun selected() { if (!Prefs.padKnown) Prefs.padKnown = true; buzz(HapticFeedbackConstants.CONTEXT_CLICK); wave = .01f; guest?.sentence(); Ticker.start(this) }
    private fun buzz(kind: Int) { if (Prefs.haptic > 0) performHapticFeedback(kind) }

    // ---- time
    private val glow = FloatArray(4); private val push = FloatArray(4); private var knobX = 0f; private var knobY = 0f; private var footX = 0f; private var footY = 0f; private var stick = 0f
    private var pingX = 0f; private var pingY = 0f; private var ping = 0f; /** From the middle over the whole pad when a sentence is selected. */ private var wave = 0f; private var hint = 0f; private var hinting = true
    private fun ping(x: Float, y: Float) { pingX = x; pingY = y; ping = .01f; Ticker.start(this) }

    override fun tick(dt: Float): Boolean {
        if (mode == M.TOUCH && !cross && SystemClock.uptimeMillis() - since > HOLD) side(x0, y0)?.let { mode = M.HOLD; held = 0f; ux = it.x.toFloat(); uy = it.y.toFloat(); force = .3f; begin() }
        val on = mode == M.SLIDE || mode == M.HOLD
        if (on) {
            // Slow at first, so that a short pull is a few steps and not half a page; after a second it gets faster still.
            held += dt; val rate = (7f + 41f * force.pow(1.7f)) * (.3f + .7f * (held / .6f).coerceIn(0f, 1f) + .8f * ((held - 1f) / 1.5f).coerceIn(0f, 1f))
            // A line is about as high as one and a half characters are wide: this way the cursor goes where the finger points.
            restX += ux * rate * dt; restY += uy * rate / 1.6f * dt; val sx = restX.toInt(); val sy = restY.toInt(); restX -= sx; restY -= sy; if (sx != 0 || sy != 0) host.onPad(sx, sy, true)
            if (told < 0f || abs(told - force) > .02f || abs(toldX - ux) + abs(toldY - uy) > .02f) { told = force; toldX = ux; toldY = uy; guest?.swim(ux, uy, force) }
        }
        var live = mode != M.IDLE; val soft = 1f - exp(-dt * 20f)
        for (s in SIDES) { val i = s.ordinal; val to = if (on) maxOf(0f, s.x * ux + s.y * uy) * (.55f + .45f * force) else 0f; glow[i] += (to - glow[i]) * (if (on) soft else 1f - exp(-dt * 7f)); push[i] += (to - push[i]) * (if (on) soft else 1f - exp(-dt * 11f)); if (glow[i] > .01f) live = true else if (!on) { glow[i] = 0f; push[i] = 0f } }
        val slid = mode == M.SLIDE; if (slid) { footX = x0; footY = y0 }; knobX += ((if (slid) x else footX) - knobX) * (1f - exp(-dt * 34f)); knobY += ((if (slid) y else footY) - knobY) * (1f - exp(-dt * 34f))
        stick += ((if (slid) 1f else 0f) - stick) * (1f - exp(-dt * 16f)); if (!slid && stick < .01f) stick = 0f else live = true
        if (ping > 0f) { ping += dt / .32f; if (ping >= 1f) ping = 0f else live = true }; if (wave > 0f) { wave += dt / .45f; if (wave >= 1f) wave = 0f else live = true }
        if (!hinting && hint > 0f) { hint = maxOf(0f, hint - dt * 5f); live = true }
        invalidate(); return live
    }

    // ---- drawing
    private fun ink(p: Paint, color: Int, a: Float) { p.color = color; p.alpha = (a.coerceIn(0f, 1f) * (color ushr 24)).toInt() }
    override fun onDraw(c: Canvas) {
        if (size <= 0f) return; val w = width.toFloat(); val h = height.toFloat(); val s = size; val dot = dp(20f) * minOf(1f, s * 4)
        // From a dot under the finger to the whole pad, and a little beyond before it settles.
        val l = (fromX - dot) * (1 - s); val t = (fromY - dot) * (1 - s); val r = w + (fromX + dot - w) * (1 - s); val b = h + (fromY + dot - h) * (1 - s); val round = minOf(dp(theme.radius * 2), (b - t) / 2, (r - l) / 2); val q = (1 - s).coerceIn(0f, 1f)
        ink(fill, theme.card, minOf(1f, s * 5)); val corner = round + (minOf(b - t, r - l) / 2 - round) * q; c.drawRoundRect(l, t, r, b, corner, corner, fill)
        val a = inner(); if (a <= 0f) return; val cx = w / 2; val cy = h / 2
        if (ping > 0f) { val e = 1 - (1 - ping) * (1 - ping); ink(fill, theme.accent, .2f * (1 - ping) * a); c.drawCircle(pingX, pingY, dp(8f) + dp(20f) * e, fill) }
        if (wave > 0f) { val e = 1 - (1 - wave).pow(3); ink(fill, theme.accent, .22f * (1 - wave) * a); val rx = dp(16f) + (cx - dp(16f)) * e; val ry = dp(8f) + (cy - dp(8f)) * e; val k = minOf(round, ry); c.drawRoundRect(cx - rx, cy - ry, cx + rx, cy + ry, k, k, fill) }
        // These keep to the edges while the edges move.
        for (i in SIDES) arrow(c, i, (l + r) / 2 + i.x * ((r - l) / 2 - dp(17f)), (t + b) / 2 + i.y * ((b - t) / 2 - dp(14f)), a)
        val k = corner() / 2 - dp(3f); Icons.get(context, R.drawable.ic_close, theme.textDim).let { val z = dp(8.5f); it.setBounds((r - k - z).toInt(), (t + k - z).toInt(), (r - k + z).toInt(), (t + k + z).toInt()); it.alpha = (a * 255).toInt(); it.draw(c); it.alpha = 255 }
        if (hint > 0f && w > dp(150f)) { ink(words, theme.textDim, hint * a); c.drawText("双击选中这一句", cx, words.baseline(cy), words) }
        if (stick > 0f) { val z = stick * a; val ring = reach() * (.75f + .25f * stick); ink(fill, theme.accent, .09f * z); c.drawCircle(footX, footY, ring, fill); ink(line, theme.accent, .28f * z); line.strokeWidth = dp(1.5f); c.drawCircle(footX, footY, ring, line)
            ink(fill, theme.accent, .92f * z); c.drawCircle(knobX, knobY, dp(9f) + dp(4f) * stick, fill) }
    }
    private fun arrow(c: Canvas, s: Side, x0: Float, y0: Float, a: Float) {
        val g = glow[s.ordinal]; val x = x0 + s.x * dp(4f) * push[s.ordinal]; val y = y0 + s.y * dp(4f) * push[s.ordinal]; val d = dp(5.5f) * (1 + .2f * g); ink(line, Theme.mix(theme.card, Theme.mix(theme.textDim, theme.link, g), (.6f + .4f * g) * a), 1f); line.strokeWidth = dp(2f) + dp(1f) * g
        // Two strokes from the tip backwards.
        val bx = x - s.x * d / 2; val by = y - s.y * d / 2; val tx = x + s.x * d / 2; val ty = y + s.y * d / 2; c.drawLine(bx + s.y * d, by + s.x * d, tx, ty, line); c.drawLine(tx, ty, bx - s.y * d, by - s.x * d, line)
    }

    companion object {
        /** The smallest it can be used at, in dp, and the corner that closes it. */
        const val LEAST = 72f; private const val CROSS = 40f
        private const val SLOP = 10f; private const val STRAIGHT = .24f; /** ms until a finger that keeps still goes on, and between two taps. */ private const val HOLD = 380L; private const val TWICE = 320L
        private val SIDES = Side.entries.toTypedArray()
    }
}
