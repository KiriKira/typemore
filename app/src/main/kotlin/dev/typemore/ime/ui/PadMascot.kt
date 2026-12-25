package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 文乃 stands at the lower edge of the touchpad, points to where a tap goes and swims to where the finger pulls; how she looks: [Swimmer]. She is
 * a sprite and gets a new picture [PACE] ms after the last one, not with every frame of the screen, but at once when she is told something new.
 */
@SuppressLint("ViewConstructor")
class PadMascot(ctx: Context, theme: Theme, val girl: Girls = Girls.now) : PadGuest(ctx, theme) {
    private val her = girl.parts(resources)?.let { Swimmer(it, girl) }; private val large = Enlarger(Swimmer.W, Swimmer.H)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Screen pixels per pixel of the artwork, her middle, and what she stands on. */
    var scale = 0f; private set
    private var centre = 0f; private var ground = 0f
    val fishing get() = her?.fishing == true; val swimming get() = her?.swimming == true
    /** Whether the bitmap shows her as she is now, and the line around her there. */
    private var fresh = false; private var rim = 0

    private var size = 0f
    override fun stand(cx: Float, floor: Float, size: Float) { centre = cx; ground = floor; this.size = size; place(); wake() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = place()
    /** The pad says where she stands before this view knows how wide it is. */
    private fun place() {
        val her = her ?: return; if (width == 0 || size <= 0f) return
        // On a narrow pad she is smaller, and there is no room for the fish.
        val room = minOf(centre, width - centre); var s = minOf(maxOf(1f, size / Puppet.TALL), room / Swimmer.REACH); if (abs(s - s.roundToInt()) < .06f) s = s.roundToInt().toFloat(); if (s <= 0f) return
        her.fishing = room >= Swimmer.FISH_REACH * s; if (s != scale) { scale = s; large.fit(s, Swimmer.CX + .5f) }; redraw()
    }
    override fun tap(side: Side) { wake(); her?.point(side.x, side.y); begin() }
    override fun swim(x: Float, y: Float, force: Float) { val new = !swimming; wake(); her?.swim(x, y, force); if (new) begin() }
    override fun rest() { wake(); her?.rest() }
    override fun sentence() { wake(); her?.cheer(); begin() }

    // ---- time
    private var last = 0L; /** When she was last told something. */ private var toldAt = 0L; private var asleep = false
    private val next = Runnable { step() }
    private fun wake() { toldAt = SystemClock.uptimeMillis(); if (asleep) { asleep = false; last = toldAt; again(0L) } }
    /** Shows the beginning of something new without waiting for the next picture. */
    private fun begin() { if (!isShown) return; pass(); her?.advance(.016f); redraw(); again(PACE) }
    private fun again(ms: Long) { removeCallbacks(next); postDelayed(next, ms) }
    private fun redraw() { fresh = false; invalidate() }
    /** Catches up with the clock. */
    private fun pass() { val now = SystemClock.uptimeMillis(); her?.advance(minOf(.1f, (now - last) / 1000f)); last = now }
    private fun step() {
        val her = her ?: return; if (scale == 0f) { again(PACE); return }
        if (asleep) { val shut = her.blink(); redraw(); again(if (shut) 130L else Random.nextLong(2500, 6000)); return }
        // Left alone for long she stops swaying, and then only blinks now and then.
        val quiet = her.idle && SystemClock.uptimeMillis() - toldAt > REST; her.awake = if (quiet) maxOf(0f, her.awake - .05f) else 1f
        pass(); redraw(); if (her.awake == 0f && !her.blinking) { asleep = true; again(3000L) } else again(PACE)
    }
    override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); removeCallbacks(next); if (visible) { last = SystemClock.uptimeMillis(); postDelayed(next, PACE) } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(next) }

    override fun onDraw(c: Canvas) {
        val her = her ?: return; val b = large.bitmap ?: return; if (!fresh || rim != theme.rim) { rim = theme.rim; her.compose(rim); large.draw(her.px, Puppet.FEET + Swimmer.OY); fresh = true }
        // Bubbles and fish end where the pad does.
        c.save(); c.clipRect(0, 0, width, height); c.drawBitmap(b, (centre - large.wide / 2f).roundToInt().toFloat(), (ground.roundToInt() - large.foot).toFloat(), null); c.restore()
    }

    companion object { /** ms between two pictures, and without anything to do until she falls still. */ const val PACE = 66L; private const val REST = 90_000L }
}
