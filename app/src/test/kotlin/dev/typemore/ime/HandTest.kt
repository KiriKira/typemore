package dev.typemore.ime

import android.graphics.Region
import android.text.InputType
import dev.typemore.ime.layout.K
import dev.typemore.ime.sensor.HandLogic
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
    /** A hand movement along the screen's horizontal axis: [d] metres to the right in [len] seconds, starting at [at]. */
    private class Move(val at: Float, val d: Float, val len: Float) {
        fun acc(t: Float): Float { val s = (t - at) / len; return if (s <= 0f || s >= 1f) 0f else d / (len * len) * (60 * s - 180 * s * s + 120 * s * s * s) }
    }
    /** Which way the phone is held: pitch (0 flat on a table, 90 upright, 180 above the face when lying down) and roll of the right edge downwards, in degrees. */
    private class Pose(val pitch: Float, val roll: Float)
    private val poses = mapOf("standing" to Pose(45f, 0f), "flat" to Pose(0f, 0f), "on the back, phone overhead" to Pose(160f, 0f), "on the left side" to Pose(80f, -85f), "on the right side" to Pose(80f, 85f), "slouching" to Pose(70f, 25f))

    /** Feeds what the accelerometer would report 50 times a second and returns the flicks noticed. */
    private fun run(l: HandLogic, seconds: Float, moves: List<Move>, walk: Float = 0f, seed: Int = 7, t0: Long = 0, pose: (Float) -> Pose): List<Pair<Float, HandLogic.Side>> {
        val rnd = Random(seed); val out = ArrayList<Pair<Float, HandLogic.Side>>(); var i = 0
        while (i * .02f < seconds) {
            val t = i * .02f; val p = pose(t); val r = p.roll * PI / 180; val q = p.pitch * PI / 180; val g = 9.81; fun n() = rnd.nextDouble(-.15, .15)
            val sway = walk * .6 * sin(2 * PI * .95 * t); val bounce = walk * sin(2 * PI * 1.9 * t)
            l.feed((-g * sin(r) + moves.sumOf { it.acc(t).toDouble() } + sway + n()).toFloat(), ((g + bounce) * cos(r) * sin(q) + n()).toFloat(), ((g + bounce) * cos(r) * cos(q) + n()).toFloat(), t0 + 1 + (t * 1000).toLong())?.let { out += t to it }; i++
        }
        return out
    }
    private fun logic(force: Int = 1) = HandLogic { force }
    private val R = HandLogic.Side.RIGHT; private val L = HandLogic.Side.LEFT

    @Test fun flickWorksInEveryPose() { for ((name, p) in poses) for ((d, side) in listOf(.14f to R, -.14f to L)) for (seed in 1..20) {
        val r = run(logic(), 5f, listOf(Move(2f, d, .2f), Move(2.5f, -d, .5f)), seed = seed) { p }; assertEquals("$name $r", listOf(side), r.map { it.second }); assertTrue("follows the hand: $r", r[0].first < 2.2f) } }
    @Test fun thereAndBackAgain() { val r = run(logic(), 8f, listOf(Move(2f, .14f, .2f), Move(5f, -.14f, .2f))) { poses["standing"]!! }; assertEquals(listOf(R, L), r.map { it.second }) }
    @Test fun wristTurnsAlong() { for (deg in listOf(-30f, 30f)) { val r = run(logic(), 5f, listOf(Move(2f, .15f, .2f), Move(2.45f, -.15f, .5f))) { t -> Pose(45f, deg * ((t - 2f) / .2f).coerceIn(0f, 1f) * (1 - ((t - 2.45f) / .5f).coerceIn(0f, 1f))) }; assertEquals("$deg $r", listOf(R), r.map { it.second }) } }
    @Test fun runUpDoesNotCount() { val r = run(logic(), 5f, listOf(Move(1.85f, -.05f, .17f), Move(2.02f, .2f, .2f), Move(2.6f, -.15f, .5f))) { poses["standing"]!! }; assertEquals(r.toString(), R, r.last().second) }
    @Test fun whipBack() { val r = run(logic(), 5f, listOf(Move(2f, .15f, .18f), Move(2.18f, -.15f, .22f))) { poses["standing"]!! }; assertEquals(r.toString(), listOf(R), r.map { it.second }) }
    @Test fun shakingCountsOnce() { val r = run(logic(), 6f, List(12) { Move(2f + it * .2f, if (it % 2 == 0) .13f else -.13f, .2f) }) { poses["standing"]!! }; assertTrue(r.toString(), r.size <= 1) }
    @Test fun flickWhileWalking() { val l = logic(); val r = run(l, 9f, listOf(Move(6f, .17f, .2f), Move(6.5f, -.17f, .5f)), 3f) { poses["standing"]!! }; assertEquals(r.toString(), listOf(R), r.map { it.second }) }
    @Test fun lightAndStrong() { val soft = listOf(Move(2f, .08f, .22f)); val f = { force: Int -> run(logic(force), 4f, soft) { poses["standing"]!! }.size }; assertEquals(1, f(0)); assertEquals(0, f(2)) }

    @Test fun tiltingDoesNothing() { for ((name, p) in poses) for (deg in listOf(40f, -40f, 80f)) for (len in listOf(.2f, .4f, 1f)) { val r = run(logic(), 8f, emptyList()) { t -> Pose(p.pitch, p.roll + deg * (((t - 2f) / len).coerceIn(0f, 1f) - ((t - 5f) / len).coerceIn(0f, 1f))) }; assertEquals("$name $deg $len $r", 0, r.size) } }
    @Test fun turningOverInBedDoesNothing() { for (len in listOf(.6f, 1f, 2f)) { val r = run(logic(0), 10f, listOf(Move(2f, .4f, len))) { t -> val s = ((t - 2f) / len).coerceIn(0f, 1f); Pose(120f, -80f + 160f * s) }; assertEquals("$len $r", 0, r.size) } }
    @Test fun movingTheHandDoesNothing() { for ((name, p) in poses) for (m in listOf(Move(2f, .3f, .6f), Move(2f, -.4f, .7f), Move(2f, .15f, .4f))) { val r = run(logic(), 5f, listOf(m)) { p }; assertEquals("$name ${m.d} $r", 0, r.size) } }
    @Test fun wobbleDoesNothing() { assertEquals(emptyList<Any>(), run(logic(0), 60f, emptyList()) { t -> Pose(60f, 12f * sin(t * 2.3f)) }) }
    @Test fun typingDoesNothing() { val rnd = Random(3); val taps = List(200) { Move(1f + it * .17f, if (rnd.nextBoolean()) .004f else -.004f, .06f) }; assertEquals(emptyList<Any>(), run(logic(0), 36f, taps) { poses["standing"]!! }) }
    @Test fun walkingDoesNothing() { val l = logic(); assertEquals(emptyList<Any>(), run(l, 60f, emptyList(), 3f) { poses["standing"]!! }); assertTrue("walking is noticed", l.walking) }
    @Test fun oneFlickIsNotAWalk() { val l = logic(); run(l, 2.4f, listOf(Move(2f, .15f, .2f))) { poses["standing"]!! }; assertFalse(l.walking) }
    @Test fun standingStill() { val l = logic(); run(l, 20f, emptyList(), 3f) { poses["standing"]!! }; run(l, 10f, emptyList(), t0 = 20_100) { poses["standing"]!! }; assertFalse(l.walking) }
    @Test fun keyboardFliesOver() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.LEFT) }; val f = h.service.javaClass.getDeclaredMethod("flicked", HandLogic.Side::class.java, Float::class.javaPrimitiveType).apply { isAccessible = true }
        h.settle(500); f.invoke(h.service, R, 1.2f); assertEquals(Mode.RIGHT, Prefs.mode(Posture.OUTER_PORT)); h.settle(700); val card = h.keys.parent as android.view.View; assertEquals((h.stage.width - card.width).toFloat(), card.translationX, .5f); h.type("nihao "); assertEquals("你好", h.text); h.close() }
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
