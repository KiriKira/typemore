package dev.typemore.ime

import android.text.InputType
import dev.typemore.ime.layout.Arranges
import org.junit.After
import org.junit.Before
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** For tests of what moves: every frame comes when the test says so. */
abstract class Frames {
    /** Robolectric makes a new Choreographer for every test, but objects live on. */
    private fun still() {
        val t = dev.typemore.ime.ui.Ticker
        fun f(n: String) = t.javaClass.getDeclaredField(n).apply { isAccessible = true }
        f("posted").setBoolean(t, false); (f("active").get(t) as MutableCollection<*>).clear()
    }
    @Before fun fresh() { Arranges.forget(); still() }
    /** From here on frames come every 16 ms of the test's own clock; otherwise every animation is over at once. */
    protected fun open(type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, prefs: Prefs.() -> Unit = {}): Harness { ShadowChoreographer.setPaused(false); val h = Harness(type, prefs = prefs); h.settle(50); ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16)); return h }
    @After fun back() { ShadowChoreographer.setPaused(false); still() }
    /** One frame after the other; a single leap in time would be a single frame. */
    protected fun Harness.run(ms: Long) = repeat((ms / 16).toInt() + 1) { settle(16) }
}
