package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import dev.typemore.ime.R
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 文乃 in pixels, for those who know the code. Jumps out of the space bar, stands between the halves of the keyboard, keeps
 * an eye on the typing fingers and hops along with every space. Takes no touches, and draws only when something changes:
 * twice a second while standing still. Artwork: scripts/pixel.py.
 */
@SuppressLint("ViewConstructor")
class Mascot(ctx: Context, var theme: Theme) : View(ctx), Ticker.Anim, KeyboardView.Watcher {
    private val sheet: Bitmap? = BitmapFactory.decodeResource(resources, R.drawable.ayano, BitmapFactory.Options().apply { inScaled = false })
    private val art = Paint().apply { isFilterBitmap = false }; private val rim = Paint().apply { isFilterBitmap = false }; private val dot = Paint(); private val from = Rect(); private val to = Rect()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Screen pixels per pixel of the artwork, where the left side of the figure is, and what it stands on. */
    private var px = 0; private var left = 0; private var ground = 0f
    /** Height above the ground; below zero while still inside the space bar. */
    private var y = 0f; private var v = 0f
    var airborne = false; private set
    private var again = false; private var squash = 0; private var squashed = 0f
    private var beat = 0; private var shut = false; private var lookedAt = 0L
    /** Where the eyes are turned, in pixels of the artwork. */
    var lookX = 0; private set
    var lookY = 0; private set
    val standsOn get() = ground; val centre get() = left + W * px / 2f; val lift get() = y
    // Sparks: x, y, vx, vy, seconds left, colour.
    private val sparks = FloatArray(6 * 18)

    /** Stands at [cx] on [floor], [scale] screen pixels per pixel. The first time that is an entrance; later a changed floor means a fall. */
    fun stand(cx: Float, floor: Float, scale: Int) {
        val first = px == 0; if (scale == px && floor == ground && (cx - W * scale / 2f).roundToInt() == left) return
        if (!first) y = maxOf(0f, y + (floor - ground)); px = scale; left = (cx - W * scale / 2f).roundToInt(); ground = floor
        if (first) { y = -H * px.toFloat(); v = sqrt(2 * G * px * H * px * 1.3f); airborne = true; burst(18, 1f); Ticker.start(this) } else if (y > 0f && !airborne) { v = 0f; airborne = true; Ticker.start(this) }
        invalidate()
    }
    fun jump() { if (px == 0) return; if (airborne) { again = y >= 0f; return }; v = sqrt(2 * G * px * HOP * px); airborne = true; squash = 0; burst(5, .55f); Ticker.start(this) }
    /** Look towards a finger at [x], [y] of this view. */
    override fun look(x: Float, y: Float) {
        if (px == 0) return; val dx = x - centre; val dy = y - (ground - this.y - (H - EYES) * px); val d = maxOf(1f, hypot(dx, dy)); val nx = (dx / d * 2.4f).roundToInt().coerceIn(-2, 2); val ny = if (dy > 11 * px) 1 else if (dy < -11 * px) -1 else 0; lookedAt = SystemClock.uptimeMillis()
        if (nx != lookX || ny != lookY) { lookX = nx; lookY = ny; invalidate() }
    }
    private fun burst(n: Int, power: Float) { var left = n; for (i in 0 until sparks.size / 6) { val k = i * 6; if (left == 0) break; if (sparks[k + 4] > 0f) continue; left--; sparks[k] = W / 2f + Random.nextFloat() * 32 - 16; sparks[k + 1] = 0f; sparks[k + 2] = (sparks[k] - W / 2f) * 3.2f * power; sparks[k + 3] = (80f + Random.nextFloat() * 110f) * power; sparks[k + 4] = .5f + Random.nextFloat() * .35f; sparks[k + 5] = Random.nextInt(COLORS.size).toFloat() } }

    override fun tick(dt: Float): Boolean {
        var run = false
        if (airborne) { run = true; v -= G * px * dt; y += v * dt; if (v < 0f && y <= 0f) { y = 0f; airborne = false; squash = 2; squashed = 0f; if (again) { again = false; jump() } } }
        if (squash > 0) { run = true; squashed += dt; if (squashed > .07f) { squashed = 0f; squash-- } }
        for (i in 0 until sparks.size / 6) { val k = i * 6; if (sparks[k + 4] <= 0f) continue; run = true; sparks[k + 4] -= dt; sparks[k + 3] -= 280f * dt; sparks[k] += sparks[k + 2] * dt; sparks[k + 1] += sparks[k + 3] * dt }
        invalidate(); return run
    }
    /** Breathing, blinking, and looking ahead again when nobody types. */
    private val idle = object : Runnable { override fun run() { if (shut) { shut = false; invalidate(); postDelayed(this, 480); return }
        beat++; if (SystemClock.uptimeMillis() - lookedAt > 1600) { lookX = 0; lookY = 0 }; shut = beat % 6 == 0 || Random.nextInt(14) == 0; invalidate(); postDelayed(this, if (shut) 120 else 600) } }
    override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); removeCallbacks(idle); if (visible) postDelayed(idle, 600) else rest() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(idle); rest() }
    private fun rest() { Ticker.stop(this); if (airborne || squash > 0) { airborne = false; again = false; squash = 0; y = 0f }; sparks.fill(0f) }

    private fun frame(c: Canvas, i: Int, dy: Int, edge: Boolean) { val s = sheet ?: return; val t = if (edge) H else 0; from.set(i * W, t, (i + 1) * W, t + H); to.set(0, dy, W, dy + H); c.drawBitmap(s, from, to, if (edge) rim else art) }
    private fun box(c: Canvas, x: Int, y: Int, w: Int, h: Int, color: Int) { dot.color = color; c.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), dot) }
    override fun onDraw(c: Canvas) {
        if (px == 0) return
        val sway = beat and 1; val drop = squash + if (!airborne && squash == 0) sway else 0; val body = if (airborne && y > 0f) 1 else 0; val head = if (airborne && v < 0f) 4 else 2 + sway
        c.save(); c.clipRect(0f, 0f, width.toFloat(), ground); c.translate(left.toFloat(), (ground - y).roundToInt() - H * px.toFloat()); c.scale(px.toFloat(), px.toFloat())
        if (theme.dark) { if (rim.colorFilter == null) rim.colorFilter = PorterDuffColorFilter(0xFF7779A8.toInt(), PorterDuff.Mode.SRC_IN); frame(c, body, 0, true); frame(c, head, drop, true) }
        frame(c, body, 0, false); frame(c, head, drop, false)
        // Two plain ovals and no mouth, as on the icon. They slide over the face, which follows them a little.
        val turn = lookX.coerceIn(-1, 1); val glad = airborne && y > 0f; val t = drop
        for (e in EYE) { val x = e + turn
            if (glad) { box(c, x, 41 + t, 2, 1, INK); box(c, x - 1, 42 + t, 1, 1, INK); box(c, x + 2, 42 + t, 1, 1, INK) } else if (shut) box(c, x - 1, 43 + t, 4, 1, INK) else box(c, e + lookX, 40 + t + lookY, 2, 5, INK) }
        box(c, 15 + turn, 46 + t, 3, 1, BLUSH); box(c, 31 + turn, 46 + t, 3, 1, BLUSH)
        c.restore()
        c.save(); c.clipRect(0f, 0f, width.toFloat(), ground); c.translate(left.toFloat(), ground); for (i in 0 until sparks.size / 6) { val k = i * 6; if (sparks[k + 4] <= 0f || sparks[k + 1] <= 0f) continue; dot.color = COLORS[sparks[k + 5].toInt()]; val x = sparks[k].roundToInt() * px.toFloat(); val b = -sparks[k + 1].roundToInt() * px.toFloat(); c.drawRect(x, b - px, x + px, b, dot) }; c.restore()
    }

    companion object {
        /** Size of the artwork in its own pixels, and the height of the eyes in it. */
        const val W = 50; const val H = 74; private const val EYES = 43
        /** Pull and height of a hop, in pixels of the artwork. */
        private const val G = 860f; private const val HOP = 19f
        private val EYE = intArrayOf(18, 29); private const val INK = 0xFF2A2230.toInt(); private const val BLUSH = 0xFFFFC0B2.toInt()
        private val COLORS = intArrayOf(0xFFE8B84A.toInt(), 0xFFB02C42.toInt(), 0xFF8D88BD.toInt(), 0xFFF3D089.toInt())
    }
}
