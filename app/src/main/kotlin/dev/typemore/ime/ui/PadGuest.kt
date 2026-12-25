package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.View

/**
 * A figure on the touchpad. It is told what the finger does and never asked: the pad works the same without one. It covers the whole
 * pad, gets no touches, and draws nothing until [stand]. All calls come on the UI thread, and in this order:
 *
 *     stand, then any number of ( tap | sentence | swim … swim, rest ), then leave
 */
@SuppressLint("ViewConstructor")
abstract class PadGuest(ctx: Context, var theme: Theme) : View(ctx) {
    enum class Side(val x: Int, val y: Int) { LEFT(-1, 0), UP(0, -1), RIGHT(1, 0), DOWN(0, 1) }

    /** Its place, in px of this view: feet at [cx], [floor], and no taller than [size]. Called when the pad opens and again whenever its size changes. */
    abstract fun stand(cx: Float, floor: Float, size: Float)
    /** One step to this side. Taps may follow each other faster than any gesture is over. */
    abstract fun tap(side: Side)
    /** The cursor is on its way, and goes on until [rest], even while the finger keeps still. [x] and [y] are the direction, of length 1 and with y pointing down; [force] is how fast, 0 to 1. Called at first and whenever one of them changes, up to once a frame. */
    abstract fun swim(x: Float, y: Float, force: Float)
    /** The finger was lifted after [swim]. */
    abstract fun rest()
    /** A sentence was selected. */
    open fun sentence() {}
    /** The pad closes, and is gone 0.2 s later. */
    open fun leave() {}

    companion object {
        /** Who stands on a new pad, if anybody. */
        fun make(ctx: Context, theme: Theme): PadGuest? = PadMascot(ctx, theme)
    }
}
