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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 文乃 in pixels, for those who know the code. Jumps out of the space bar, stands between the halves of the keyboard, keeps
 * an eye on the typing fingers, turns to the side where all the typing is, and hops along with every space. Left alone, she
 * looks around, waves the pen or goes for a few steps, and after a while just stands there. Takes no touches, and draws only
 * when something changes: twice a second while standing still. Artwork: scripts/pixel.py.
 */
@SuppressLint("ViewConstructor")
class Mascot(ctx: Context, var theme: Theme) : View(ctx), Ticker.Anim, KeyboardView.Watcher {
    private val sheet: Bitmap? = BitmapFactory.decodeResource(resources, R.drawable.ayano, BitmapFactory.Options().apply { inScaled = false })
    private val art = Paint().apply { isFilterBitmap = false }; private val rim = Paint().apply { isFilterBitmap = false }; private val dot = Paint(); private val from = Rect(); private val to = Rect()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Screen pixels per pixel of the artwork, where the left side of the figure is, and what it stands on. */
    private var px = 0; private var left = 0; private var ground = 0f
    /** Steps taken away from the place in the middle, and how far they may go, in pixels of the artwork. */
    private var away = 0; private var reach = 0
    /** Height above the ground; below zero while still inside the space bar. */
    private var y = 0f; private var v = 0f
    var airborne = false; private set
    private var again = false; private var entering = false; private var squash = 0; private var squashed = 0f
    private var beat = 0; private var shut = false; private var lookedAt = 0L; private var nextAct = 0L; private var act = 0
    /** Where the eyes are turned, in pixels of the artwork. */
    var lookX = 0; private set
    var lookY = 0; private set
    /** The side she has turned to, after several keys in a row there: -1 left, 1 right. */
    var facing = 0; private set
    private var side = 0; private var streak = 0
    val standsOn get() = ground; val centre get() = left + (W / 2f + away) * px; val lift get() = y; val tall get() = H * px.toFloat()
    // Sparks: x, y, vx, vy, seconds left, colour.
    private val sparks = FloatArray(6 * 18)

    // What she does on her own is a list of pictures: frame, step to the side, milliseconds.
    private var script: IntArray? = null; private var at = 0
    /** The frame a script shows now; -1 while there is none. */
    var pose = -1; private set
    private val turnPage = Runnable { page() }
    private fun play(s: IntArray) { cancel(); script = s; at = 0; page() }
    private fun page() {
        val s = script ?: return; if (at >= s.size) { cancel(); return }
        pose = s[at]; away = (away + s[at + 1]).coerceIn(-reach, reach); if (pose == CAST) spray(); postDelayed(turnPage, s[at + 2].toLong()); at += 3; invalidate()
    }
    private fun cancel() { if (script == null) return; removeCallbacks(turnPage); script = null; pose = -1; invalidate() }
    /** A few steps to one side, a look around, and back; or only back, when something interrupted the last walk. */
    private fun stroll(): IntArray {
        val n = if (away != 0) (abs(away) + 2) / 3 else minOf(reach / 3, 8 + Random.nextInt(12)); val dir = if (away > 0) -1 else if (away < 0) 1 else if (Random.nextBoolean()) 1 else -1
        val out = ArrayList<Int>(); fun walk(d: Int) { val f = if (d < 0) LEFT else RIGHT; for (i in 0 until n) { out += f + 1 - (i and 1); out += 3 * d; out += 110 }; out += f; out += 0; out += 200 }
        val back = away != 0; walk(dir); if (!back) { out += FRONT; out += 0; out += 900; walk(-dir) }; return out.toIntArray()
    }

    /** Stands at [cx] on [floor], [scale] screen pixels per pixel, with [room] around. The first time that is an entrance; later a changed floor means a fall. */
    fun stand(cx: Float, floor: Float, scale: Int, room: Float) {
        reach = ((room - W * scale) / 2 / scale).toInt().coerceIn(0, 80); away = away.coerceIn(-reach, reach)
        val first = px == 0; if (scale == px && floor == ground && (cx - W * scale / 2f).roundToInt() == left) return
        if (!first) y = maxOf(0f, y + (floor - ground)); px = scale; left = (cx - W * scale / 2f).roundToInt(); ground = floor; cancel()
        if (first) { y = -H * px.toFloat(); v = sqrt(2 * G * px * H * px * 1.3f); airborne = true; entering = true; lookedAt = SystemClock.uptimeMillis(); burst(18, 1f); Ticker.start(this) } else if (y > 0f && !airborne) { v = 0f; airborne = true; Ticker.start(this) }
        invalidate()
    }
    fun jump() { if (px == 0) return; cancel(); if (airborne) { again = y >= 0f; return }; v = sqrt(2 * G * px * HOP * px); airborne = true; squash = 0; burst(5, .55f); Ticker.start(this) }
    /** Look towards a finger at [x], [y] of this view; [down] when it has just touched. */
    override fun look(x: Float, y: Float, down: Boolean) {
        if (px == 0) return; val dx = x - centre; val dy = y - (ground - this.y - (H - EYES) * px); val d = maxOf(1f, hypot(dx, dy)); val nx = (dx / d * 2.4f).roundToInt().coerceIn(-2, 2); val ny = if (dy > 9 * px) 1 else if (dy < -9 * px) -1 else 0; lookedAt = SystemClock.uptimeMillis()
        entering = false; cancel(); val s = if (nx > 1) 1 else if (nx < -1) -1 else 0; if (s != side) { side = s; streak = 0 }; if (down) streak++; val f = if (s != 0 && (streak >= 4 || facing == s)) s else 0
        if (nx != lookX || ny != lookY || f != facing) { lookX = nx; lookY = ny; facing = f; invalidate() }
    }
    private fun spark(x: Float, y: Float, vx: Float, vy: Float) { for (i in 0 until sparks.size / 6) { val k = i * 6; if (sparks[k + 4] > 0f) continue; sparks[k] = x; sparks[k + 1] = y; sparks[k + 2] = vx; sparks[k + 3] = vy; sparks[k + 4] = .5f + Random.nextFloat() * .35f; sparks[k + 5] = Random.nextInt(COLORS.size).toFloat(); return } }
    private fun burst(n: Int, power: Float) { repeat(n) { val x = Random.nextFloat() * 32 - 16; spark(W / 2f + away + x, 0f, x * 3.2f * power, (70f + Random.nextFloat() * 90f) * power) } }
    /** From the tip of the pen. */
    private fun spray() { repeat(10) { spark(W - 3f + away, H - 15f, Random.nextFloat() * 50 - 25, 10f + Random.nextFloat() * 50f) }; Ticker.start(this) }
    override fun tick(dt: Float): Boolean {
        var run = false
        if (airborne) { run = true; v -= G * px * dt; y += v * dt; if (v < 0f && y <= 0f) { y = 0f; airborne = false; squash = 2; squashed = 0f; if (again) { again = false; jump() } } }
        if (squash > 0) { run = true; squashed += dt; if (squashed > .07f) { squashed = 0f; squash--; if (squash == 0 && entering) { entering = false; play(SPIN) } } }
        for (i in 0 until sparks.size / 6) { val k = i * 6; if (sparks[k + 4] <= 0f) continue; run = true; sparks[k + 4] -= dt; sparks[k + 3] -= 220f * dt; sparks[k] += sparks[k + 2] * dt; sparks[k + 1] += sparks[k + 3] * dt }
        invalidate(); return run
    }
    /** Breathing, blinking, looking ahead again when nobody types, and then finding something to do. */
    private val idle = object : Runnable { override fun run() { if (shut) { shut = false; invalidate(); postDelayed(this, 480); return }
        beat++; val now = SystemClock.uptimeMillis(); val calm = now - lookedAt; if (calm > 1600) { lookX = 0; lookY = 0; facing = 0; streak = 0 }; shut = beat % 6 == 0 || Random.nextInt(14) == 0
        if (calm in 6500..75_000 && now >= nextAct && script == null && !airborne) { nextAct = now + 6000 + Random.nextInt(6000); val n = if (reach >= 6) 3 else 2; act = (act + 1 + Random.nextInt(n - 1)) % n; play(if (away != 0) stroll() else when (act) { 0 -> SPIN; 1 -> WAVE; else -> stroll() }) }
        invalidate(); postDelayed(this, if (shut) 120 else 600) } }
    override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); removeCallbacks(idle); if (visible) postDelayed(idle, 600) else rest() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(idle); rest() }
    private fun rest() { Ticker.stop(this); cancel(); if (airborne || squash > 0) { airborne = false; again = false; squash = 0; y = 0f }; entering = false; facing = 0; streak = 0; sparks.fill(0f) }

    /** The picture to show now. */
    val frame get() = if (airborne) JUMP else if (pose >= 0) pose else if (squash > 0) squash else if (facing != 0) (if (facing < 0) LEFT else RIGHT) else beat and 1
    private fun draw(c: Canvas, i: Int, edge: Boolean) { val s = sheet ?: return; val t = if (edge) H else 0; from.set(i * W, t, (i + 1) * W, t + H); to.set(0, 0, W, H); c.drawBitmap(s, from, to, if (edge) rim else art) }
    private fun box(c: Canvas, x: Int, y: Int, w: Int, h: Int, color: Int) { dot.color = color; c.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), dot) }
    override fun onDraw(c: Canvas) {
        if (px == 0) return; val f = frame
        c.save(); c.clipRect(0f, 0f, width.toFloat(), ground); c.translate((left + away * px).toFloat(), (ground - y).roundToInt() - H * px.toFloat()); c.scale(px.toFloat(), px.toFloat())
        if (theme.dark) { if (rim.colorFilter == null) rim.colorFilter = PorterDuffColorFilter(0xFF7779A8.toInt(), PorterDuff.Mode.SRC_IN); draw(c, f, true) }
        draw(c, f, false)
        // Plain ovals, as on the icon, that slide over the face. Only seen from the front; the head sinks a pixel per frame there.
        if (f <= SQUASH) for (e in EYE) { if (shut) box(c, e - 1, EYES + f, 4, 1, INK) else { box(c, e + lookX, EYES - 2 + f + lookY, 2, 3, INK); box(c, e + lookX, EYES + 1 + f + lookY, 2, 2, INK2) } }
        c.restore()
        c.save(); c.clipRect(0f, 0f, width.toFloat(), ground); c.translate(left.toFloat(), ground); for (i in 0 until sparks.size / 6) { val k = i * 6; if (sparks[k + 4] <= 0f || sparks[k + 1] <= 0f) continue; dot.color = COLORS[sparks[k + 5].toInt()]; val x = sparks[k].roundToInt() * px.toFloat(); val b = -sparks[k + 1].roundToInt() * px.toFloat(); c.drawRect(x, b - px, x + px, b, dot) }; c.restore()
    }

    companion object {
        /** Size of a frame in its own pixels, and the row of the eyes in it. */
        const val W = 63; const val H = 64; private const val EYES = 29
        /** Frames of the sheet: from the front (also breathing out, and landing), the back, each side standing and in mid-step, a hop, a wave of the pen. */
        const val FRONT = 0; const val SQUASH = 2; const val BACK = 3; const val LEFT = 4; const val RIGHT = 6; const val JUMP = 8; const val CAST = 9
        private val SPIN = intArrayOf(LEFT, 0, 130, BACK, 0, 150, RIGHT, 0, 130); private val WAVE = intArrayOf(CAST, 0, 1100)
        /** Pull and height of a hop, in pixels of the artwork. */
        private const val G = 680f; private const val HOP = 21f
        private val EYE = intArrayOf(26, 35); private const val INK = 0xFF2A2230.toInt(); private const val INK2 = 0xFF40384A.toInt()
        private val COLORS = intArrayOf(0xFFE8B84A.toInt(), 0xFFB02C42.toInt(), 0xFFA287CB.toInt(), 0xFFF3D089.toInt())
    }
}
