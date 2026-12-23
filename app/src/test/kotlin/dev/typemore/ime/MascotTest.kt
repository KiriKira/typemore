package dev.typemore.ime

import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Extra
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.ui.Mascot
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
        val h = open(); h.type("nihao "); h.type(code.dropLast(1)); assertNull(h.guest); h.type("x"); assertNull("not the code", h.guest); repeat(12) { h.tap(h.code(K.DEL)); h.run(16) }; h.edit.setText("你好"); h.edit.setSelection(2); h.settle()
        h.type(code); val m = h.guest!!; assertTrue(m.airborne); assertEquals("the code itself is not typed", "你好", h.text); h.run(150); h.shot("egg_rising", 0); h.run(1500); assertTrue(!m.airborne); assertEquals(0f, m.lift, 0f)
        val space = h.code(K.SPACE); assertEquals("on the space bar", h.keys.top + space.t, m.standsOn, dp(8f)); assertEquals("in the middle", h.keys.width / 2f, m.centre, 2f); val key = h.keys.face(h.cell("q")).height(); assertTrue("the size of a key: ${m.tall} for $key", m.tall in key * .9f..key * 1.6f); h.shot("egg_standing", 0)
        // Eyes go with the keys, and forward again after a while.
        h.tap(h.cell("q")); assertEquals(-2, m.lookX); assertEquals(-1, m.lookY); h.shot("egg_left", 0); h.tap(h.cell("p")); assertEquals(2, m.lookX); h.tap(h.cell("m")); assertTrue("level with the row beside her", m.lookX > 0 && m.lookY == 0); m.look(m.centre - dp(90f), m.standsOn + dp(20f), false); assertTrue(m.lookX < 0 && m.lookY == 1); h.run(3000); assertEquals(0, m.lookX); assertEquals(0, m.lookY)
        // Every space is a hop, and typing goes on as always.
        repeat(3) { h.tap(h.code(K.DEL)); h.settle() }; h.edit.setText(""); h.edit.setSelection(0); h.settle(); h.type("nihao"); h.tap(h.code(K.SPACE)); assertTrue("hops ${h.guest === m} ${m.lift}", m.airborne); h.run(200); assertTrue("${m.lift}", m.lift > dp(10f)); h.shot("egg_hop", 0); h.run(800); assertTrue("back down ${m.lift}", !m.airborne); assertEquals("你好", h.text)
        // A swipe across the figure's own place and other pages change nothing about it.
        h.tap(h.code(K.SYM)); h.settle(); assertNotNull(h.guest); h.tap(h.code(K.ABC)); h.settle(); h.service.onFinishInputView(false); h.settle(); assertNull("gone with the keyboard", h.guest); h.start(); assertNull(h.guest); h.close() }

    @Test fun onlyBetweenTwoHalves() { val h = open { setMode(Posture.INNER_LAND, Mode.FULL) }; h.type(code); assertNull(h.guest); h.close(); val g = open { setMode(Posture.INNER_LAND, Mode.SPLIT) }; g.type(code); assertNotNull(g.guest); g.stripTap(dp(60f)); g.close() }
    @Test fun leavesWithTheGap() { val h = open(); h.type(code); h.run(1500); assertNotNull(h.guest); h.service.adjust(); h.run(50); assertNull(h.guest); h.close() }
    @Test fun fallsWithoutASpaceBar() { val h = open { jaRomaji = false }; h.type(code); h.run(1500); val m = h.guest!!; val high = m.standsOn; h.tap(h.code(K.LANG)); h.settle(); h.tap(h.code(K.LANG)); h.run(32); assertEquals(Lang.JA, Prefs.lang); assertTrue("the kana keyboard has no bar in the middle", m.standsOn > high + dp(30f)); h.run(1200); assertEquals(0f, m.lift, 0f); h.shot("egg_kana", 0); h.close() }
    @Test fun standsBesideExtraKeys() { val h = open(); val a = h.stage.arrange!!; val z = a.zones(h.stage.screen)[2]; Arranges.put(Posture.INNER_LAND, Mode.SPLIT, a.copy(extras = listOf(a.extra(Key(K.DEL), dev.typemore.ime.layout.Area(z.l, z.b - 54, z.l + 90, z.b), h.stage.screen)))); h.service.onStartInputView(h.info, false); h.settle()
        h.type(code); h.run(1500); val m = h.guest!!; assertTrue(m.centre > dp(z.l + 90) + dp(40f)); h.shot("egg_beside", 0); h.close() }
    @Test fun dark() { val h = open { theme = 2 }; h.type(code); h.run(1500); h.shot("egg_dark", 0); h.close() }
    @Test fun takesNoTouches() { val h = open(); h.type(code); h.run(1500); val m = h.guest!!; val e = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, m.centre, m.standsOn - dp(40f), 0); assertTrue(!m.dispatchTouchEvent(e)); assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, m.importantForAccessibility); h.close() }
    /** Several keys in a row on one side turn her there; one on the other side, or a rest, turns her back. */
    @Test fun turnsToTheTyping() { val h = open(); h.type(code); h.run(1500); val m = h.guest!!; for (k in "qwe") { h.tap(h.cell(k.toString())); assertEquals("only the eyes", 0, m.facing) }; h.tap(h.cell("r")); assertEquals(-1, m.facing); assertEquals(Mascot.LEFT, m.frame); h.shot("egg_facing", 0)
        h.tap(h.cell("p")); assertEquals(0, m.facing); assertEquals(2, m.lookX); repeat(4) { h.tap(h.cell("o")) }; assertEquals(1, m.facing); assertEquals(Mascot.RIGHT, m.frame); h.run(2600); assertEquals(0, m.facing); assertTrue(m.frame <= 1); h.close() }
    /** Lands, turns once around, and later does this and that, but not for ever, and never while someone types. */
    @Test fun keepsBusy() { val h = open(); h.type(code); val m = h.guest!!; val seen = LinkedHashSet<Int>(); repeat(110) { h.settle(16); seen += m.frame }; assertTrue("$seen", seen.containsAll(listOf(Mascot.JUMP, Mascot.SQUASH, Mascot.LEFT, Mascot.BACK, Mascot.RIGHT))); assertEquals(-1, m.pose)
        val home = m.centre; var far = 0f; val shots = HashSet<Int>(); seen.clear(); repeat(5000) { h.settle(16); if (m.pose >= 0) { seen += m.pose; if (shots.add(m.pose)) h.shot("egg_pose${m.pose}", 0) }; far = maxOf(far, kotlin.math.abs(m.centre - home)) }
        assertTrue("$seen", seen.size >= 3); assertTrue("stays in the gap: $far", far < h.keys.width * .12f); assertEquals("and comes back", home, m.centre, 1f); h.run(2000); assertEquals("rests in the end", -1, m.pose)
        h.tap(h.cell("q")); h.run(7000); var n = 0; while (m.pose < 0 && n++ < 900) h.settle(16); assertTrue(m.pose >= 0); h.tap(h.cell("p")); assertEquals("typing comes first", -1, m.pose); assertEquals(2, m.lookX); h.close() }
    /** Standing still costs a couple of drawings a second, not sixty. */
    @Test fun restsWhenIdle() { val h = open(); h.type(code); h.run(3000); var n = 0; val l = android.view.ViewTreeObserver.OnPreDrawListener { n++; true }; h.stage.viewTreeObserver.addOnPreDrawListener(l); h.run(3000); assertTrue("$n frames in 3 s", n <= 12); h.close() }
}
