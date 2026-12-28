package dev.typemore.ime.ui

import android.view.Choreographer
import kotlin.math.abs

/**
 * One frame callback for every running animation. Nothing here allocates while a frame is being
 * produced, and when nothing moves the callback is not registered at all.
 */
object Ticker : Choreographer.FrameCallback {
    interface Anim { /** @return false when finished. */ fun tick(dt: Float): Boolean }

    /** The user has switched animations off for the whole phone: then nothing here moves from one place to another, it is there at once. */
    val still get() = !android.animation.ValueAnimator.areAnimatorsEnabled()
    private val active = ArrayList<Anim>(16)
    private var last = 0L
    private var posted = false

    fun start(a: Anim) {
        if (!active.contains(a)) active.add(a)
        if (!posted) { posted = true; last = 0; Choreographer.getInstance().postFrameCallback(this) }
    }
    fun stop(a: Anim) { active.remove(a) }

    override fun doFrame(now: Long) {
        // The first frame moves too: waiting for a second timestamp would cost one frame of latency.
        val dt = if (last == 0L) 1 / 120f else ((now - last) / 1e9f).coerceIn(0f, 0.034f); last = now
        var i = 0
        while (i < active.size) { val a = active[i]; if (a.tick(dt)) i++ else if (i < active.size && active[i] === a) active.removeAt(i) }
        if (active.isEmpty()) posted = false else Choreographer.getInstance().postFrameCallback(this)
    }
}

/** Interruptible spring: retargeting keeps the velocity. Integrated exactly enough with fixed substeps. */
class Spring(private val stiffness: Float = 700f, dampingRatio: Float = 0.9f, private val rest: Float = 0.004f, private val onChange: OnValue) : Ticker.Anim {
    /** A plain (Float) -> Unit would box the value on every frame. */
    fun interface OnValue { operator fun invoke(v: Float) }
    private val damping = 2f * dampingRatio * kotlin.math.sqrt(stiffness)
    var x = 0f; private set
    var target = 0f; private set
    var v = 0f

    fun to(t: Float) { if (t == target && x == t && v == 0f) return; if (Ticker.still) { snap(t); return }; target = t; if (x != t || v != 0f) Ticker.start(this) }
    fun snap(t: Float) { target = t; x = t; v = 0f; Ticker.stop(this); onChange(t) }
    override fun tick(dt: Float): Boolean {
        var left = dt
        while (left > 0f) { val h = minOf(left, 0.004f); v += (stiffness * (target - x) - damping * v) * h; x += v * h; left -= h }
        val done = abs(target - x) < rest && abs(v) < rest * 20
        if (done) { x = target; v = 0f }
        onChange(x); return !done
    }
}

/** From one value to another in [ms], fast at first. */
class Tween(private val ms: Float, private val onChange: Spring.OnValue) : Ticker.Anim {
    var x = 0f; private set
    private var from = 0f; private var target = 0f; private var t = 1f
    fun to(v: Float) { if (Ticker.still || v == x) { snap(v); return }; from = x; target = v; t = 0f; Ticker.start(this) }
    fun snap(v: Float) { target = v; x = v; t = 1f; Ticker.stop(this); onChange(v) }
    override fun tick(dt: Float): Boolean { t = minOf(1f, t + dt * 1000 / ms); val q = 1 - t; x = if (t == 1f) target else from + (target - from) * (1 - q * q * q); onChange(x); return t < 1f }
}
