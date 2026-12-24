package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import dev.typemore.ime.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 文乃 in pixels, for those who know the code: one of [Girls]. Jumps out of the space bar, waves her pen and, when nothing happens for a
 * moment, sits down on the space bar and lets her legs dangle over it. Eyes follow the typing fingers at once and the head
 * a little later, the further away the key the more; every space is a hop. Takes no touches. How she is drawn: [Puppet].
 */
@SuppressLint("ViewConstructor")
class Mascot(ctx: Context, var theme: Theme, val girl: Girls = Girls.now) : View(ctx), Ticker.Anim, KeyboardView.Watcher {
    private val puppet: Puppet? = BitmapFactory.decodeResource(resources, girl.sheet, BitmapFactory.Options().apply { inScaled = false })?.let { b -> val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); b.recycle(); girl.puppet(p) }
    private val paint = Paint().apply { isFilterBitmap = true }; private val dot = Paint()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Screen pixels per pixel of the artwork, the middle of the figure, and what it stands on. */
    private var scale = 0f; private var ground = 0f; var centre = 0f; private set
    /** Height above the ground; below zero while still inside the space bar. */
    private var y = 0f; private var v = 0f
    /** In the air because of a jump; sitting down is a small drop as well, but nothing to cheer about. */
    var airborne = false; private set
    private var dropping = false; private var again = false; private var entering = false
    /** Squeezed by a landing: above zero stretched, below flattened. */
    private var sq = 0f; private var sqV = 0f
    var sitting = false; private set
    var waving = false; private set
    private var clock = 0f; private var waveEnd = 0f; private var sparkAt = 0f; private var aimAt = 0f; private var liveUntil = 0f; private var shutUntil = 0f; private var winkUntil = 0f; private var gladUntil = 0f; private var blinkAt = 2f; private var glanceAt = 0f; private var glanceEnd = 0f; private var awake = 1f
    private var lookedAt = 0L
    /** Where the eyes are turned: -2 to 2 across, -1 to 1 down. */
    var lookX = 0; private set
    var lookY = 0; private set
    /** Where the head is going to point, and where it does, -1 to 1. */
    private var want = 0f; private var aim = 0f; private var nod = 0f; private var turnV = 0f
    val head get() = puppet?.turn ?: 0f
    val standsOn get() = ground; val lift get() = y; val tall get() = Puppet.TALL * scale
    // Sparks: x from the middle, height, speeds, seconds left, colour, weight.
    private val sparks = FloatArray(7 * 18)

    /** Stands at [cx] on [floor], [size] tall. The first time that is an entrance; later a changed floor means a fall. */
    fun stand(cx: Float, floor: Float, size: Float) {
        val p = puppet ?: return; var s = maxOf(1f, size / Puppet.TALL); if (abs(s - s.roundToInt()) < .06f) s = s.roundToInt().toFloat(); if (s == scale && floor == ground && cx == centre) return
        val first = scale == 0f; if (!first) y = maxOf(0f, y + (floor - ground)); if (s != scale) { scale = s; fit() }; centre = cx; ground = floor; lookedAt = SystemClock.uptimeMillis()
        if (first) { y = -tall; v = sqrt(2 * PULL * tall * tall * 1.3f); airborne = true; entering = true; p.lift = y / scale; p.step(0f); burst(18, 1f) } else if (y > 0f && !airborne) { rise(); v = 0f; airborne = true }
        live(1.5f)
    }
    private fun rise() { if (sitting) { sitting = false; y -= DROP * scale }; dropping = false; waving = false }
    fun jump() { if (scale == 0f) return; lookedAt = SystemClock.uptimeMillis(); if (airborne) { again = !entering; return }; rise(); v = sqrt(2 * PULL * tall * (tall * HOP - minOf(0f, y))); airborne = true; want = 0f; nod = 0f; lookX = 0; lookY = 0; burst(5, .55f); live(1.5f) }
    /** Sits down with a small hop: she is as high as before for a moment, only with bent knees. */
    private fun sit() { sitting = true; dropping = true; y += DROP * scale; v = sqrt(2 * PULL * tall * tall * .03f); live(1f) }

    /** Look towards a finger at [x], [y] of this view; [down] when it has just touched. */
    override fun look(x: Float, y: Float, down: Boolean) {
        if (scale == 0f || width == 0) return; lookedAt = SystemClock.uptimeMillis(); val dx = (x - centre) / width; val dy = (y - (ground - this.y - ((if (sitting) Puppet.LEDGE else Puppet.FEET) - (puppet?.eyes ?: 0)) * scale)) / tall
        // The eyes manage what is near; the head comes along for the rest.
        val h = ((abs(dx) - .13f) / .26f).coerceIn(0f, 1f) * sign(dx); val ex = (if (abs(dx) < .03f) 0 else if (abs(h) > .5f) 1 else 2) * sign(dx).toInt(); val ey = if (dy > .3f) 1 else if (dy < -.3f) -1 else 0
        if (down) { waving = false; glanceEnd = 0f }; if (ex == lookX && ey == lookY && h == want) return
        if (abs(h - want) > .1f || (h > 0) != (want > 0)) aimAt = clock + .07f; lookX = ex; lookY = ey; want = h; nod = (dy * .7f).coerceIn(-1f, 1f); live(.6f)
    }
    private fun spark(x: Float, y: Float, vx: Float, vy: Float, g: Float = 300f) { for (i in 0 until sparks.size / 7) { val k = i * 7; if (sparks[k + 4] > 0f) continue; sparks[k] = x; sparks[k + 1] = y; sparks[k + 2] = vx; sparks[k + 3] = vy; sparks[k + 4] = .5f + Random.nextFloat() * .35f; sparks[k + 5] = Random.nextInt(puppet!!.glitter.size).toFloat(); sparks[k + 6] = g; return } }
    private fun burst(n: Int, power: Float) { repeat(n) { val x = Random.nextFloat() * 44 - 22; spark(x, 0f, x * 3.2f * power, (95f + Random.nextFloat() * 120f) * power) } }

    // ------------------------------------------------------------------------------------------ time

    /** Every frame counts for the next [s] seconds; after that 25 a second are enough. */
    private fun live(s: Float) { liveUntil = maxOf(liveUntil, clock + s); Ticker.start(this); fresh = false; invalidate() }
    override fun tick(dt: Float): Boolean { advance(dt); return airborne || dropping || clock < liveUntil }
    private fun advance(dt: Float) {
        val p = puppet ?: return; if (scale == 0f) return; clock += dt; val now = SystemClock.uptimeMillis(); val calm = now - lookedAt
        if (airborne || dropping) { v -= PULL * tall * dt; y += v * dt; if (v < 0f && y <= 0f) land() }
        sqV += (-sq * 900f - sqV * 24f) * dt; sq += sqV * dt
        if (waving) { if (clock > waveEnd) waving = false else if (clock > sparkAt) { sparkAt = clock + .09f; if (p.stars) spark(p.tipX - p.MID + Random.nextFloat() * 14 - 5, Puppet.FEET - p.tipY + Random.nextFloat() * 16 - 9, Random.nextFloat() * 36 - 8, 4f + Random.nextFloat() * 22f, 26f) else spark(p.tipX - p.MID, (Puppet.FEET - p.tipY).toFloat(), Random.nextFloat() * 60 - 20, 20f + Random.nextFloat() * 60f) } }
        if (!airborne && !dropping) idle(calm)
        if (clock >= aimAt) aim = want; turnV += ((aim - p.turn) * 210f - turnV * 25f) * dt; p.turn = (p.turn + turnV * dt).coerceIn(-1.15f, 1.15f); p.nod += (nod - p.nod) * minOf(1f, dt * 14f)
        awake += ((if (calm < REST) 1f else 0f) - awake) * minOf(1f, dt * 2f)
        // Far away from the middle of the face there is no room for the eyes to go further than the head does.
        p.lookX = if (lookX * p.turn > .5f) sign(p.turn).toInt() else lookX; p.lookY = lookY; p.sitting = sitting; p.leaping = airborne; p.waving = waving; p.shut = clock < shutUntil; p.wink = clock < winkUntil; p.glad = clock < gladUntil; p.breeze = awake; p.swing = awake * (.62f + .38f * sin(clock * .8f)); p.lift = y / scale - if (sitting) DROP else 0
        p.step(dt)
        for (i in 0 until sparks.size / 7) { val k = i * 7; if (sparks[k + 4] <= 0f) continue; sparks[k + 4] -= dt; sparks[k + 3] -= sparks[k + 6] * dt; sparks[k] += sparks[k + 2] * dt; sparks[k + 1] += sparks[k + 3] * dt }
        fresh = false; invalidate()
    }
    private fun land() {
        val hit = (-v / tall).coerceIn(0f, 5f); val hop = airborne; y = 0f; v = 0f; sqV = -hit * .85f; lookedAt = maxOf(lookedAt, SystemClock.uptimeMillis() - (if (dropping) 60_000 else 0)); airborne = false; dropping = false
        if (again) { again = false; entering = false; jump() } else if (entering) { entering = false; waving = true; waveEnd = clock + 1.1f; sparkAt = clock + .1f; live(1.3f) } else { if (hop) gladUntil = clock + .7f; live(.8f) }
    }
    /** What she does on her own: blinks, looks ahead again, sits down, and now and then looks around or at her feet. */
    private fun idle(calm: Long) {
        if (clock > blinkAt) { if (calm > 1500 && Random.nextInt(7) == 0) winkUntil = clock + .6f else shutUntil = clock + .13f; blinkAt = clock + if (Random.nextInt(5) == 0) .3f else 2f + Random.nextFloat() * 3.5f }
        if (waving) return; if (calm > 1500 && clock > glanceEnd && (want != 0f || nod != 0f || lookX != 0 || lookY != 0)) { want = 0f; nod = 0f; lookX = 0; lookY = 0 }
        if (!sitting && calm > 2200) { sit(); glanceAt = clock + 5f } else if (sitting && calm in 4000..REST && clock > glanceAt) { glanceAt = clock + 5f + Random.nextFloat() * 5f; glanceEnd = clock + 1.6f; val k = Random.nextInt(3) - 1; want = k * .75f; lookX = k; lookY = if (k == 0) 1 else 0; nod = if (k == 0) 1f else 0f }
    }
    private val calm = object : Runnable { override fun run() { val rests = awake < .02f && SystemClock.uptimeMillis() - lookedAt > REST; if (!(airborne || dropping || clock < liveUntil)) { if (!rests) advance(.04f) else { clock += .6f; idle(REST + 1L); val s = clock < shutUntil; if (s != puppet?.shut) { puppet?.shut = s; fresh = false; invalidate() } } }; postDelayed(this, if (!rests) 40 else if (puppet?.shut == true) 130 else 600) } }
    override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); removeCallbacks(calm); if (visible) postDelayed(calm, 40) else rest() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(calm); rest() }
    private fun rest() { Ticker.stop(this); if (airborne || dropping) { airborne = false; dropping = false; again = false; y = 0f; v = 0f }; entering = false; waving = false; sq = 0f; sqV = 0f; liveUntil = 0f; sparks.fill(0f) }

    // ------------------------------------------------------------------------------------------ drawing

    private var bmp: Bitmap? = null; private var out = IntArray(0); private var bw = 0; private var bh = 0; private var fresh = false; private var foot = 0
    private var colAt = IntArray(0); private var colPart = IntArray(0)
    private fun fit() { bw = ceil(puppet!!.W * scale).toInt() + 2; bh = ceil(Puppet.H * scale).toInt() + 2; out = IntArray(bw * bh); bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888); colAt = IntArray(bw); colPart = IntArray(bw); for (i in 0 until bw) axis(i, (puppet.OX + puppet.MID) - bw / 2f / scale) { a, w -> colAt[i] = a; colPart[i] = w } }
    /** Which pixels of the artwork lie under screen pixel [i], and how much of it, of 256, belongs to the first of the two. */
    private inline fun axis(i: Int, from: Float, use: (Int, Int) -> Unit) { val a = from + i / scale; val k = floor(a); val w = ((k + 1 - a) * scale * 256).toInt(); use(k.toInt(), minOf(256, w)) }
    /** Enlarges the picture by any factor, with sharp edges between its pixels instead of blurred ones. */
    private fun enlarge(p: Puppet) {
        val row = (if (sitting) Puppet.LEDGE else Puppet.FEET) + Puppet.OY; foot = ceil(row * scale).toInt(); val top = row - foot / scale; var lastA = Int.MIN_VALUE; val s = p.px; val wide = p.W
        for (j in 0 until bh) { var a = 0; var w = 0; axis(j, top) { k, q -> a = k; w = q }; val o = j * bw; if (w == 256 && a == lastA) { System.arraycopy(out, o - bw, out, o, bw); continue }; lastA = if (w == 256) a else Int.MIN_VALUE
            for (i in 0 until bw) { val x = colAt[i]; val u = colPart[i]; val c0 = at(s, wide, x, a); val c1 = if (u < 256) at(s, wide, x + 1, a) else c0; val c2 = if (w < 256) at(s, wide, x, a + 1) else c0; val c3 = if (w == 256) c1 else if (u < 256) at(s, wide, x + 1, a + 1) else c2
                out[o + i] = if (c0 == c1 && c0 == c2 && c0 == c3) c0 else { val w0 = u * w shr 8; val w1 = (256 - u) * w shr 8; val w2 = u * (256 - w) shr 8; val w3 = 256 - w0 - w1 - w2; var al = 0; var r = 0; var g = 0; var b = 0
                    if (c0 != 0) { al += w0; r += (c0 shr 16 and 255) * w0; g += (c0 shr 8 and 255) * w0; b += (c0 and 255) * w0 }; if (c1 != 0) { al += w1; r += (c1 shr 16 and 255) * w1; g += (c1 shr 8 and 255) * w1; b += (c1 and 255) * w1 }
                    if (c2 != 0) { al += w2; r += (c2 shr 16 and 255) * w2; g += (c2 shr 8 and 255) * w2; b += (c2 and 255) * w2 }; if (c3 != 0) { al += w3; r += (c3 shr 16 and 255) * w3; g += (c3 shr 8 and 255) * w3; b += (c3 and 255) * w3 }
                    if (al == 0) 0 else (minOf(255, al) shl 24) or (r / al shl 16) or (g / al shl 8) or (b / al) } } }
        bmp!!.setPixels(out, 0, bw, 0, 0, bw, bh)
    }
    private fun at(s: IntArray, w: Int, x: Int, y: Int) = if (x in 0 until w && y in 0 until Puppet.H) s[y * w + x] else 0

    override fun onDraw(c: Canvas) {
        val p = puppet ?: return; val b = bmp ?: return; if (!fresh) { p.compose(if (theme.dark) 0xFF7779A8.toInt() else 0); enlarge(p); fresh = true }
        c.save(); if (entering) c.clipRect(0f, 0f, width.toFloat(), ground); c.translate((centre - bw / 2f).roundToInt().toFloat(), ground.roundToInt() - foot - y.roundToInt().toFloat())
        if (abs(sq) > .004f) c.scale(1 - sq * .6f, 1 + sq, bw / 2f, foot.toFloat()); c.drawBitmap(b, 0f, 0f, paint); c.restore()
        for (i in 0 until sparks.size / 7) { val k = i * 7; if (sparks[k + 4] <= 0f || sparks[k + 1] <= 0f) continue; val n = sparks[k + 5].toInt(); dot.color = p.glitter[n]; val x = (centre + sparks[k] * scale).roundToInt().toFloat(); val h = (ground - sparks[k + 1] * scale).roundToInt().toFloat()
            if (!p.stars) { c.drawRect(x, h - scale * 1.7f, x + scale * 1.7f, h, dot); continue }
            // Four rays that grow and shrink around a bright middle.
            val d = maxOf(1f, (scale * 1.15f).roundToInt().toFloat()); val t = sparks[k + 4]; val a = d * (if (t > .5f || t < .16f) 1 else if (n == 0 && t > .3f) 3 else 2); c.drawRect(x - a, h, x + a + d, h + d, dot); c.drawRect(x, h - a, x + d, h + a + d, dot); dot.color = 0xFFFFF8D8.toInt(); c.drawRect(x, h, x + d, h + d, dot) }
    }

    companion object {
        /** Gravity and the height of a hop, for a figure one tall. */
        private const val PULL = 10.6f; private const val HOP = .36f
        /** How much lower she is when she sits, in pixels of the artwork, and after how much quiet, in ms, she stops moving. */
        private const val DROP = Puppet.FEET - Puppet.LEDGE; private const val REST = 90_000
    }
}
