package dev.typemore.ime

import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Extra
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.ui.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class MascotTest {
    private val code = "wwssadadba"
    /** Robolectric makes a new Choreographer for every test, but objects live on. */
    private fun still() {
        val t = dev.typemore.ime.ui.Ticker
        fun f(n: String) = t.javaClass.getDeclaredField(n).apply { isAccessible = true }
        f("posted").setBoolean(t, false); (f("active").get(t) as MutableCollection<*>).clear()
    }
    @Before fun fresh() { Arranges.forget(); still() }
    /** From here on frames come every 16 ms of the test's own clock; otherwise every animation is over at once. */
    private fun open(prefs: Prefs.() -> Unit = {}): Harness { ShadowChoreographer.setPaused(false); val h = Harness(prefs = prefs); h.settle(50); ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16)); return h }
    @After fun back() { ShadowChoreographer.setPaused(false); still() }
    private val Harness.guest get() = stage.mascot

    /** One frame after the other; a single leap in time would be a single frame. */
    private fun Harness.run(ms: Long) = repeat((ms / 16).toInt() + 1) { settle(16) }
    @Test fun comesOutOfTheSpaceBar() {
        val h = open(); h.type("nihao "); h.type(code.dropLast(1)); assertNull(h.guest); h.type("x "); assertNull("not the code", h.guest); h.edit.setText("你好"); h.edit.setSelection(2); h.settle()
        h.type(code.dropLast(1)); h.tap(h.code(K.DEL)); h.type("d"); h.tap(h.code(K.DEL)); h.type(" "); assertNull("something in between", h.guest); h.edit.setText("你好"); h.edit.setSelection(2); h.settle()
        h.type(code); assertNull("not yet", h.guest); h.type(" "); val m = h.guest!!; assertTrue(m.airborne); assertEquals("neither code nor space is typed", "你好", h.text); h.run(150); h.shot("egg_rising", 0); h.run(700); assertTrue(!m.airborne); assertEquals(0f, m.lift, 0f); assertTrue(m.waving); h.shot("egg_waving", 0)
        val space = h.code(K.SPACE); assertEquals("on the space bar", h.keys.top + space.t, m.standsOn, dp(8f)); assertEquals("in the middle", h.keys.width / 2f, m.centre, 2f); val key = h.keys.face(h.cell("q")).height(); assertTrue("the size of a key: ${m.tall} for $key", m.tall in key * .9f..key * 1.5f)
        // Eyes go with the keys, and forward again after a while.
        h.tap(h.cell("q")); assertTrue(!m.waving); assertEquals(-1, m.lookX); assertEquals(-1, m.lookY); h.run(400); assertTrue("the head follows: ${m.head}", m.head < -.8f); h.shot("egg_left", 0)
        h.tap(h.cell("y")); assertEquals("the eyes are enough for a near one", 2, m.lookX); h.run(400); assertTrue("${m.head}", m.head in 0f..0.4f); h.tap(h.cell("p")); assertEquals("the eyes go first", 1, m.lookX); assertTrue(m.head < .5f); h.run(400); assertTrue(m.head > .8f); h.shot("egg_right", 0)
        h.run(1300); assertEquals(0, m.lookX); assertEquals(0, m.lookY); h.run(300); assertEquals(0f, m.head, .1f); assertTrue(!m.sitting); h.shot("egg_standing", 0)
        // Every space is a hop, and typing goes on as always.
        repeat(3) { h.tap(h.code(K.DEL)); h.settle() }; h.edit.setText(""); h.edit.setSelection(0); h.settle(); h.type("nihao"); h.tap(h.code(K.SPACE)); assertTrue("hops ${h.guest === m} ${m.lift}", m.airborne); h.run(200); assertTrue("${m.lift}", m.lift > dp(10f)); h.shot("egg_hop", 0); h.run(200); h.shot("egg_falling", 0); h.run(600); assertTrue("back down ${m.lift}", !m.airborne); assertEquals("你好", h.text)
        // Other pages change nothing about it; hiding the keyboard does.
        h.tap(h.code(K.SYM)); h.settle(); assertNotNull(h.guest); h.tap(h.code(K.ABC)); h.settle(); h.service.onFinishInputView(false); h.settle(); assertNull("gone with the keyboard", h.guest); h.start(); assertNull(h.guest); h.close() }

    /** Left alone she sits down on the edge of the space bar, goes on watching from there, and gets up with the next space. */
    @Test fun sitsDown() { val h = open(); h.type("$code "); val m = h.guest!!; h.run(2600); assertTrue(!m.sitting); h.run(1600); assertTrue(m.sitting); assertTrue(!m.airborne); assertEquals(0f, m.lift, 0f); h.shot("egg_sitting", 0); h.run(420); h.shot("egg_swinging", 0)
        h.tap(h.cell("w")); h.run(400); assertTrue("typing leaves her where she is", m.sitting); assertTrue(m.head < -.7f); h.shot("egg_sitting_left", 0); h.tap(h.cell("o")); h.run(400); assertTrue(m.sitting && m.head > .7f); h.shot("egg_sitting_right", 0)
        repeat(2) { h.tap(h.code(K.DEL)); h.settle() }; h.tap(h.code(K.SPACE)); assertTrue(m.airborne); assertTrue(!m.sitting); h.run(200); assertTrue("${m.lift}", m.lift > dp(8f)); h.run(700); assertTrue(!m.airborne && !m.sitting); h.run(2600); assertTrue("and down again", m.sitting); h.close() }

    @Test fun onlyBetweenTwoHalves() { val h = open { setMode(Posture.INNER_LAND, Mode.FULL) }; h.type("$code "); assertNull(h.guest); h.close(); val g = open { setMode(Posture.INNER_LAND, Mode.SPLIT) }; g.type("$code "); assertNotNull(g.guest); g.stripTap(dp(60f)); g.close() }
    @Test fun leavesWithTheGap() { val h = open(); h.type("$code "); h.run(1500); assertNotNull(h.guest); h.service.adjust(); h.run(50); assertNull(h.guest); h.close() }
    @Test fun fallsWithoutASpaceBar() { val h = open { jaRomaji = false }; h.type("$code "); h.run(1500); val m = h.guest!!; val high = m.standsOn; h.tap(h.code(K.LANG)); h.settle(); h.tap(h.code(K.LANG)); h.run(32); assertEquals(Lang.JA, Prefs.lang); assertTrue("the kana keyboard has no bar in the middle", m.standsOn > high + dp(30f)); h.run(1200); assertEquals(0f, m.lift, 0f); h.shot("egg_kana", 0); h.close() }
    @Test fun standsBesideExtraKeys() { val h = open(); val a = h.stage.arrange!!; val z = a.zones(h.stage.screen)[2]; Arranges.put(Posture.INNER_LAND, Mode.SPLIT, a.copy(extras = listOf(a.extra(Key(K.DEL), dev.typemore.ime.layout.Area(z.l, z.b - 54, z.l + 90, z.b), h.stage.screen)))); h.service.onStartInputView(h.info, false); h.settle()
        h.type("$code "); h.run(1500); val m = h.guest!!; assertTrue(m.centre > dp(z.l + 90) + dp(40f)); h.shot("egg_beside", 0); h.close() }
    @Test fun dark() { val h = open { theme = 2 }; h.type("$code "); h.run(5000); h.shot("egg_dark", 0); h.close() }
    @Test fun takesNoTouches() { val h = open(); h.type("$code "); h.run(1500); val m = h.guest!!; val e = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, m.centre, m.standsOn - dp(40f), 0); assertTrue(!m.dispatchTouchEvent(e)); assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, m.importantForAccessibility); h.close() }
    /** Sitting there takes 25 small pictures a second instead of a full frame rate, and after a minute and a half nearly nothing. */
    @Test fun restsWhenIdle() { val h = open(); h.type("$code "); h.run(5000); val m = h.guest!!; val c = android.graphics.Canvas(android.graphics.Bitmap.createBitmap(m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888)); val fresh = m.javaClass.getDeclaredField("fresh").apply { isAccessible = true }
        fun pictures(): Int { var n = 0; repeat(188) { h.settle(16); if (!fresh.getBoolean(m)) { n++; m.draw(c) } }; return n }
        var n = pictures(); assertTrue("$n pictures in 3 s", n in 30..80)
        repeat(1000) { h.settle(100) }; n = pictures(); assertTrue("$n pictures in 3 s", n <= 8); h.tap(h.cell("q")); h.run(500); assertTrue("wakes up", m.head < -.8f); h.close() }
}
