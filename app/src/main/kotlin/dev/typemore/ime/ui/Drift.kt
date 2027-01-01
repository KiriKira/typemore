package dev.typemore.ime.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/** How a finger carries the cursor in an app that lets it float, see docs/development.md: a slow one wants the next character, a quick one the other end of the page. */
class Drift {
    /** How far the cursor goes now, in dp. */ var dx = 0f; private set
    var dy = 0f; private set
    /** Where the finger is heading, in dp a second. */ var vx = 0f; private set
    var vy = 0f; private set
    val speed get() = hypot(vx, vy)

    /** The finger went [x], [y] dp further within [dt] seconds. */
    fun step(x: Float, y: Float, dt: Float) {
        // Nearly straight is straight: nobody who goes along a line wants to end up in the next one. A single frame is too short to tell.
        val k = 1f - exp(-dt * 24f); vx += (x / dt - vx) * k; vy += (y / dt - vy) * k; val g = GAIN + FLING * (speed / 900f).coerceAtMost(1f)
        dx = if (abs(vx) < abs(vy) * LEVEL) 0f else x * g; dy = if (abs(vy) < abs(vx) * LEVEL) 0f else y * g
    }
    private companion object { const val LEVEL = .4f; /** How much further than the finger the cursor goes, and what a quick one adds. */ const val GAIN = 1.5f; const val FLING = 1.7f }
}
