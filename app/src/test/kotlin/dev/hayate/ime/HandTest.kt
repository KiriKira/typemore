package dev.hayate.ime

import android.graphics.Region
import android.text.InputType
import dev.hayate.ime.layout.K
import dev.hayate.ime.sensor.HandLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class HandTest {
    /** Feeds 16 Hz accelerometer data: held at 45° pitch, rolled by [roll] degrees (right edge down is positive), with walking bounce. */
    private fun run(l: HandLogic, seconds: Float, walk: Float = 0f, t0: Long = 0, roll: (Float) -> Float): List<Pair<Float, HandLogic.Side>> {
        val rnd = Random(7); val out = ArrayList<Pair<Float, HandLogic.Side>>(); var i = 0
        while (i * .06f < seconds) { val t = i * .06f; val r = (roll(t) + if (walk > 0) 5f * sin(2 * PI * .95 * t).toFloat() else 0f) * PI / 180; val g = 9.81 + walk * sin(2 * PI * 1.9 * t) + rnd.nextDouble(-.15, .15)
            val x = -g * sin(r); val yz = g * cos(r); l.feed(x.toFloat(), (yz * .7071).toFloat(), (yz * .7071).toFloat(), t0 + 1 + (t * 1000).toLong())?.let { out += t to it }; i++ }
        return out
    }
    private fun logic(rev: Boolean = false) = HandLogic({ 22f }, { rev })

    @Test fun tiltMovesOnce() { val r = run(logic(), 6f) { t -> if (t in 2f..3f) 34f else 0f }; assertEquals(r.toString(), 1, r.size); assertEquals(HandLogic.Side.RIGHT, r[0].second); assertTrue("reacts within half a second: $r", r[0].first < 2.55f) }
    @Test fun otherWayAndReverse() { assertEquals(HandLogic.Side.LEFT, run(logic(), 4f) { t -> if (t > 2f) -34f else 0f }[0].second); assertEquals(HandLogic.Side.RIGHT, run(logic(true), 4f) { t -> if (t > 2f) -34f else 0f }[0].second) }
    @Test fun thereAndBackAgain() { val r = run(logic(), 9f) { t -> if (t in 2f..3f) 34f else if (t in 5f..6f) -34f else 0f }; assertEquals(listOf(HandLogic.Side.RIGHT, HandLogic.Side.LEFT), r.map { it.second }) }
    @Test fun ordinaryWobbleDoesNothing() { assertEquals(emptyList<Any>(), run(logic(), 60f) { t -> 9f * sin(t * 1.3f) }) }
    @Test fun walkingDoesNothing() { val l = logic(); assertEquals(emptyList<Any>(), run(l, 60f, 3f) { 0f }); assertTrue("walking is noticed", l.walking) }
    @Test fun tiltWhileWalking() { val r = run(logic(), 8f, 3f) { t -> if (t in 4f..5.2f) 40f else 0f }; assertEquals(r.toString(), 1, r.size); assertEquals(HandLogic.Side.RIGHT, r[0].second) }
    @Test fun slowDriftDoesNothing() { assertEquals(emptyList<Any>(), run(logic(), 40f) { t -> minOf(35f, t * 1.2f) }) }
    @Test fun standingStill() { val l = logic(); run(l, 20f, 3f) { 0f }; run(l, 10f, 0f, 20_100) { 0f }; assertFalse(l.walking) }
    @Test fun lyingOnSideIsIgnored() { val l = logic(); for (i in 0..50) assertNull(l.feed(0f, 2f, -9.5f, i * 60L + 1)) }

    @Test fun oneHandedLayout() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.RIGHT) }; val w = h.stage.width; val r = IntArray(2)
        assertEquals(w * 82 / 100, h.keys.width); h.type("nihao "); assertEquals("你好", h.text); h.service.onHand(Mode.LEFT); h.settle(700); assertEquals(Mode.LEFT, Prefs.mode(Posture.OUTER_PORT)); assertEquals(0f, (h.keys.parent as android.view.View).translationX, .5f); h.shot("outer_onehand_left"); h.service.onHand(Mode.RIGHT); h.settle(700); assertEquals((w - w * 82 / 100).toFloat(), (h.keys.parent as android.view.View).translationX, .5f); h.shot("outer_onehand_right"); h.service.onLeaveOneHand(); h.settle(500); assertEquals(w, h.keys.width); r[0]; h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun splitHasBothKeys() { val h = Harness(); val g = h.keys.geometry!!; assertTrue(g.split); for (s in listOf("g", "v")) { val c = g.cells.filter { it.key.text == s }; assertEquals(2, c.size); assertTrue(c[0].cx < g.w / 2 && c[1].cx > g.w / 2) }
        val gs = g.cells.filter { it.key.text == "g" }; h.type("ni"); h.tap(gs[0]); h.settle(); h.tap(gs[1]); h.settle(); assertTrue(h.text, h.text.replace("'", "").startsWith("nigg")); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun glideAcrossTheGap() { val h = Harness(); h.glide("shijie"); h.type(" "); assertEquals("世界", h.text); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun kanaSplitHasTwoPads() { val h = Harness { lang = Lang.JA }; assertEquals(2, h.keys.geometry!!.cells.count { it.key.text == "あ" }); h.shot("inner_kana"); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun floating() { val h = Harness { setMode(Posture.INNER_LAND, Mode.FLOAT) }; val c = IntArray(1); val r = Region(); h.stage.insets(c, r); assertEquals("a floating keyboard does not push the app", h.stage.height, c[0]); assertTrue(r.bounds.width() < h.stage.width); h.type("nihao "); assertEquals("你好", h.text); h.shot("inner_float"); h.close() }
    @Test fun insets() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.FULL) }; val c = IntArray(1); val r = Region(); h.stage.insets(c, r); assertTrue("room for previews is not part of the keyboard", c[0] > 0); assertEquals(c[0], r.bounds.top); assertEquals(h.stage.height, r.bounds.bottom); h.close() }
    @Test fun numberRow() { val h = Harness { numberRow = true }; assertTrue(h.keys.geometry!!.cells.count { it.key.text == "1" } == 1); h.type("ni1"); h.close() }
    @Test fun phoneField() { val h = Harness(InputType.TYPE_CLASS_PHONE); assertTrue(h.keys.geometry!!.cells.none { it.key.code == K.SHIFT }); h.close() }
}
