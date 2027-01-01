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
import dev.typemore.ime.R.string as S
import dev.typemore.ime.ime.Leap
import dev.typemore.ime.str
import dev.typemore.ime.ui.PadGuest.Side
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow

/**
 * A touchpad for the cursor between the halves of a split keyboard. A tap near one of the four edges is one step to that side. A finger
 * that slides pulls the cursor along: it goes that way, in any direction, the faster the further the finger is from where it began, until it is lifted. In an app that
 * lets it float the cursor goes exactly as the finger does, and on and on while that is pushed over the edge. Two taps in the
 * middle select the sentence, close to the left or right edge and with none before or after them they go to that end of the line, in the upper left corner to the beginning of the text and in the lower right one to its end. Grows out of the point where it was called, and shrinks into its × again.
 */
@SuppressLint("ViewConstructor")
class Pad(ctx: Context, var theme: Theme, private val host: Host, /** How far it is open, 0 to 1. */ private val onOpen: Spring.OnValue, /** Always there: it cannot be closed. */ private val fixed: Boolean = false, private val onGone: () -> Unit) : FrameLayout(ctx), Ticker.Anim {
    interface Host {
        /** Characters and lines to go, and whether more will follow. Zero and no more: stop at once. */
        fun onPad(dx: Int, dy: Int, on: Boolean)
        /** Instead of that [onDrift] is told how the finger goes, in dp, and whether it is still down. */
        val drifts: Boolean
        fun onDrift(dx: Float, dy: Float, on: Boolean)
        fun onPadSentence()
        /** Follows the step that the first of two taps was. */
        fun onPadLeap(to: Leap)
    }
    val guest: PadGuest? = PadGuest.make(ctx, theme)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val words = textPaint(dp(12.5f))

    init { setWillNotDraw(false); clipChildren = false; contentDescription = str(S.pad_what); guest?.let { addView(it, LayoutParams(-1, -1)); it.alpha = 0f } }
    fun restyle(t: Theme) { theme = t; guest?.let { it.theme = t; it.invalidate() }; invalidate() }
    /** How tall somebody on it is, in px. */
    var figure = dp(54f); set(v) { if (v != field) { field = v; if (height > 0) stand() } }
    private fun stand() { guest?.stand(width / 2f, height - dp(10f), minOf(height * .55f, figure)) }
    // Where the finger was is no longer where it seemed to be.
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { cancel(); stand() }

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
    /** Without growing. */ fun rest() { hint = if (Prefs.padKnown) 0f else 1f; spring.snap(1f) }
    fun close() { if (closing) return; cancel(); closing = true; guest?.leave(); fromX = width - corner() / 2; fromY = corner() / 2; Ticker.stop(spring); shrink.snap(minOf(1f, size)); shrink.to(0f) }
    fun stop() { closing = false; removeCallbacks(gone); Ticker.stop(spring); Ticker.stop(shrink); Ticker.stop(this) }

    // ---- touch
    private enum class M { IDLE, TOUCH, SLIDE, HOLD }
    private var mode = M.IDLE; private var id = -1; private var x0 = 0f; private var y0 = 0f; private var x = 0f; private var y = 0f; private var since = 0L; /** When the finger really came, which may be a while before a busy keyboard gets to know. */ private var downAt = 0L; private var cross = false
    /** The last tap that may become one of two, and where it was. */ private var tapAt = 0L; private var tapIn = Zone.MIDDLE; private var tapOn: Side? = null; /** How many there were on one side without a pause. */ private var row = 0; private var lastBuzz = 0L
    /** Where the finger pulls, how far, for how long already, and parts of steps not taken yet. */
    private var ux = 0f; private var uy = 0f; private var force = 0f; private var held = 0f; private var restX = 0f; private var restY = 0f
    private var toldX = 0f; private var toldY = 0f; private var told = -1f

    /** The edge that [x], [y] belongs to; null in the middle. */
    fun side(x: Float, y: Float): Side? { val nx = x * 2 / width - 1; val ny = y * 2 / height - 1; return if (hypot(nx, ny) < .42f) null else if (abs(nx) > abs(ny)) (if (nx < 0) Side.LEFT else Side.RIGHT) else if (ny < 0) Side.UP else Side.DOWN }
    /** Places where two taps mean something, if there are fewer ms than that [within] between them. */
    private enum class Zone(val leap: Leap?, val within: Long) { MIDDLE(null, 320L), LEFT(Leap.LINE_START, 160L), RIGHT(Leap.LINE_END, 160L), FIRST(Leap.START, 240L), LAST(Leap.END, 240L), OTHER(null, 0L) }
    private fun zone(x: Float, y: Float): Zone { val a = minOf(dp(CORNER), width * .34f); val b = minOf(dp(CORNER), height * .34f); val rim = (width * .16f).coerceIn(dp(20f), dp(40f))
        return if (x < a && y < b) Zone.FIRST else if (x > width - a && y > height - b) Zone.LAST else when (side(x, y)) { null -> Zone.MIDDLE; Side.LEFT -> if (x < rim) Zone.LEFT else Zone.OTHER; Side.RIGHT -> if (x > width - rim) Zone.RIGHT else Zone.OTHER; else -> Zone.OTHER } }
    private fun corner() = minOf(dp(CROSS), width * .36f)
    private fun onCross(x: Float, y: Float) = !fixed && x > width - corner() && y < corner()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (closing) return false; val m = tapAt; cancel(); tapAt = m; id = e.getPointerId(0); x0 = e.x; y0 = e.y; x = x0; y = y0; since = SystemClock.uptimeMillis(); downAt = e.eventTime; mode = M.TOUCH; cross = onCross(x, y); hinting = false; Ticker.start(this) }
            MotionEvent.ACTION_MOVE -> { val i = e.findPointerIndex(id); if (i >= 0 && mode != M.IDLE) { x = e.getX(i); y = e.getY(i); if (mode != M.SLIDE && hypot(x - x0, y - y0) > dp(SLOP)) slide(); if (mode == M.SLIDE) aim() } }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == id && mode != M.IDLE) lift(e.eventTime)
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }
    private fun slide() { val was = mode; mode = M.SLIDE; cross = false; tapAt = 0L; if (was != M.HOLD) { held = 0f; tipX = x0; tipY = y0 }; drift = if (was != M.HOLD && host.drifts) Drift() else null; startX = x0; startY = y0; atX = x; atY = y; aim(); if (was != M.HOLD) begin() }
    /** Set while the finger carries the cursor itself. It began at [startX], [startY], and [atX], [atY] is how far that has been told. */
    private var drift: Drift? = null; private var startX = 0f; private var startY = 0f; private var atX = 0f; private var atY = 0f
    private fun carry(d: Drift, dt: Float) {
        d.step((x - atX) / density, (y - atY) / density, dt); atX = x; atY = y; val ox = over(x, startX, width); val oy = over(y, startY, height); val p = maxOf(abs(ox), abs(oy))
        val dx = d.dx + ox * PUSH * dt; val dy = d.dy + oy * PUSH * .7f * dt; if (dx != 0f || dy != 0f) host.onDrift(dx, dy, true)
        force = maxOf(p, (d.speed / 500f).coerceAtMost(1f)); if (p > 0f) { val n = hypot(ox, oy); ux = ox / n; uy = oy / n } else if (d.speed > 20f) { ux = d.vx / d.speed; uy = d.vy / d.speed }
    }
    /** How far the finger is pushed over the edge, -1 to 1. Where it only began there it does not count. */
    private fun over(v: Float, from: Float, size: Int): Float { val rim = dp(8f); val far = dp(56f); return if (v < rim && v < from - dp(SLOP)) -((rim - v) / far).coerceAtMost(1f) else if (v > size - rim && v > from + dp(SLOP)) ((v - size + rim) / far).coerceAtMost(1f) else 0f }
    /** The first step does not wait. */
    private fun begin() { restX = 0f; restY = 0f; if (abs(ux) >= abs(uy)) restX = if (ux < 0) -1f else 1f else restY = if (uy < 0) -1f else 1f }
    private fun aim() {
        var dx = x - x0; var dy = y - y0; val d = hypot(dx, dy); val r = reach(); if (d < 1f) { force = 0f; return }
        // Beyond that the beginning comes along, so that turning back slows down at once.
        if (d > r) { x0 = x - dx / d * r; y0 = y - dy / d * r; dx = x - x0; dy = y - y0 }
        // Back at the beginning it stands still.
        val l = minOf(d, r); val still = dp(SLOP) * .6f; force = ((l - still) / (r - still)).coerceIn(0f, 1f); if (force > 0f) steer(dx, dy)
    }
    /** Nearly straight is straight: nobody who goes up wants to drift sideways. */
    private fun steer(dx: Float, dy: Float) { val d = hypot(dx, dy); fun f(v: Float): Float { val a = abs(v / d); return if (a < STRAIGHT) 0f else if (v < 0) -(a - STRAIGHT) else a - STRAIGHT }
        val a = f(dx); val b = f(dy); val n = hypot(a, b); val wx = ux; val wy = uy; ux = a / n; uy = b / n; if (ux * wx <= 0f) restX = 0f; if (uy * wy <= 0f) restY = 0f }
    private fun reach() = dp(REACH)

    private fun lift(now: Long) {
        val m = mode; mode = M.IDLE; id = -1
        if (m != M.TOUCH) { halt(); return }
        if (cross) { if (onCross(x, y)) { buzz(HapticFeedbackConstants.KEYBOARD_TAP); close() }; return }
        val s = side(x0, y0); val z = zone(x0, y0); val gap = if (tapAt == 0L) Long.MAX_VALUE else downAt - tapAt
        // Many taps are many steps, however quick they are: only the second of a row can be more than that.
        row = if (s != null && (s == tapOn || z == tapIn && z != Zone.OTHER) && gap < ROW) row + 1 else 1; val twice = z == tapIn && gap < z.within && (s == null || row == 2); tapIn = z; tapOn = s; tapAt = now
        if (s == null) { ping(x, y, false); if (twice) { tapAt = 0L; host.onPadSentence() }; return }
        val corner = z == Zone.FIRST || z == Zone.LAST; if (twice && corner) { leap(z); return }
        ping(x, y, false); host.onPad(s.x, s.y, false); guest?.tap(s); if (twice) postDelayed(later, ALONE)
    }
    /** At the edges it takes a moment to be sure that no third tap follows. */
    private val later = Runnable { leap(tapIn) }
    private fun leap(z: Zone) { host.onPadLeap(z.leap ?: return); ping(x0, y0, true); guest?.tap(when (z) { Zone.FIRST -> Side.UP; Zone.LAST -> Side.DOWN; Zone.LEFT -> Side.LEFT; else -> Side.RIGHT }); buzz(HapticFeedbackConstants.CONTEXT_CLICK) }
    private fun halt() { val d = drift; if (d != null) { /* A flick may be over before the next frame. */ carry(d, .016f); drift = null; host.onDrift(0f, 0f, false) } else host.onPad(0, 0, false); told = -1f; force = 0f; guest?.rest() }
    /** As if the finger had been lifted, but not as a tap. */
    fun cancel() { val m = mode; mode = M.IDLE; id = -1; tapAt = 0L; removeCallbacks(later); if (m == M.SLIDE || m == M.HOLD) halt() }

    /** The cursor took a step. */
    fun moved() { val now = SystemClock.uptimeMillis(); if (now - lastBuzz >= 45) { lastBuzz = now; buzz(HapticFeedbackConstants.TEXT_HANDLE_MOVE) } }
    fun selected() { if (!Prefs.padKnown) Prefs.padKnown = true; buzz(HapticFeedbackConstants.CONTEXT_CLICK); wave = .01f; guest?.sentence(); Ticker.start(this) }
    private fun buzz(kind: Int) { if (Prefs.haptic > 0) performHapticFeedback(kind) }

    // ---- time
    private var tipX = 0f; private var tipY = 0f; private var footX = 0f; private var footY = 0f; private var pull = 0f
    private var pingX = 0f; private var pingY = 0f; private var ping = 0f; /** From the middle over the whole pad when a sentence is selected. */ private var wave = 0f; private var hint = 0f; private var hinting = true
    /** Wider for more than a step. */ private var far = false
    private fun ping(x: Float, y: Float, wide: Boolean) { pingX = x; pingY = y; ping = .01f; far = wide; Ticker.start(this) }

    override fun tick(dt: Float): Boolean {
        if (mode == M.TOUCH && !cross && SystemClock.uptimeMillis() - since > HOLD) side(x0, y0)?.let { mode = M.HOLD; held = 0f; ux = it.x.toFloat(); uy = it.y.toFloat(); force = .4f; begin() }
        val on = mode == M.SLIDE || mode == M.HOLD
        if (on) {
            // Only the distance decides: right beside the beginning a character at a time, at full reach half a page a second. It takes a moment to get there, so that a quick flick is a step and not a leap.
            val d = drift; if (d != null) carry(d, maxOf(dt, .001f)) else { held += dt; val rate = if (force <= 0f) 0f else (SLOWEST + (FASTEST - SLOWEST) * force * force) * (.4f + .6f * (held / .25f).coerceIn(0f, 1f))
            // A line is about as high as one and a half characters are wide: this way the cursor goes where the finger points.
            restX += ux * rate * dt; restY += uy * rate / 1.6f * dt; val sx = restX.toInt(); val sy = restY.toInt(); restX -= sx; restY -= sy; if (sx != 0 || sy != 0) host.onPad(sx, sy, true) }
            if (told < 0f || abs(told - force) > .02f || abs(toldX - ux) + abs(toldY - uy) > .02f) { told = force; toldX = ux; toldY = uy; guest?.swim(ux, uy, force) }
        }
        var live = mode != M.IDLE
        val slid = mode == M.SLIDE; if (slid) { footX = if (drift != null) tipX else x0; footY = if (drift != null) tipY else y0; val k = 1f - exp(-dt * 34f); tipX += (x - tipX) * k; tipY += (y - tipY) * k }
        pull += ((if (slid) 1f else 0f) - pull) * (1f - exp(-dt * 14f)); if (!slid && pull < .01f) pull = 0f else live = true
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
        c.save(); c.clipRect(l, t, r, b)
        if (ping > 0f) { val e = 1 - (1 - ping) * (1 - ping); ink(fill, theme.accent, .14f * (1 - ping) * a); c.drawCircle(pingX, pingY, dp(8f) + dp(if (far) 72f else 20f) * e, fill) }
        if (wave > 0f) { val e = 1 - (1 - wave).pow(3); ink(fill, theme.accent, .22f * (1 - wave) * a); val rx = dp(16f) + (cx - dp(16f)) * e; val ry = dp(8f) + (cy - dp(8f)) * e; val k = minOf(round, ry); c.drawRoundRect(cx - rx, cy - ry, cx + rx, cy + ry, k, k, fill) }
        // It keeps to the corner while the corner moves.
        if (!fixed) { val k = corner() / 2 - dp(3f); Icons.get(context, R.drawable.ic_close, theme.textDim).let { val z = dp(8.5f); it.setBounds((r - k - z).toInt(), (t + k - z).toInt(), (r - k + z).toInt(), (t + k + z).toInt()); it.alpha = (a * 255).toInt(); it.draw(c); it.alpha = 255 } }
        if (hint > 0f && w > dp(150f)) { ink(words, theme.textDim, hint * a); val y = if (guest == null) cy else h * .2f; val say = listOf(str(S.pad_hint_move), str(S.pad_hint_pick)); words.textSize = dp(12.5f); val most = say.maxOf(words::measureText); words.textSize *= minOf(1f, (w - dp(16f)) / most); for ((i, s) in say.withIndex()) c.drawText(s, cx, words.baseline(y + dp(if (i == 0) -10f else 10f)), words) }
        if (pull > 0f) trace(c, pull * a)
        c.restore()
    }
    /** From where the finger began to where it is: a row of dots, the more and the clearer the faster it goes, and a breath of colour around the finger. */
    private fun trace(c: Canvas, a: Float) {
        val dx = tipX - footX; val dy = tipY - footY; val d = hypot(dx, dy); val gap = dp(11f); val far = (d / reach()).coerceIn(0f, 1f)
        ink(fill, theme.accent, (.05f + .07f * far) * a); c.drawCircle(tipX, tipY, dp(20f), fill); var at = 0f; var i = 0
        while (at < d - dp(8f)) { val t = at / reach(); val near = ((d - dp(8f) - at) / gap).coerceIn(0f, 1f); ink(fill, theme.accent, (if (i == 0) .3f else .14f + .3f * t) * near * a); c.drawCircle(footX + dx / d * at, footY + dy / d * at, dp(if (i == 0) 2.2f else 1.4f + 1.4f * t), fill); at += gap; i++ }
    }

    companion object {
        /** The smallest it can be used at, in dp, and the corner that closes it. */
        const val LEAST = 72f; private const val CROSS = 40f; /** How far the corners reach that two taps lead to either end of the text from. */ private const val CORNER = 56f
        /** How far a finger pulls for full speed, in dp, and characters a second there and right at the beginning. */ private const val REACH = 100f; private const val FASTEST = 56f; private const val SLOWEST = 2.5f
        private const val SLOP = 10f; private const val STRAIGHT = .24f; /** How many dp a second the cursor goes on with the finger over the edge. */ private const val PUSH = 640f; /** ms until a finger that keeps still goes on. */ private const val HOLD = 380L; /** ms without a tap that end a row of steps, and after two quick ones until they are taken for more than steps. */ private const val ROW = 500L; private const val ALONE = 200L
    }
}
