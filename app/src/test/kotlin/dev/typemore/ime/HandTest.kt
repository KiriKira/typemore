package dev.typemore.ime

import android.graphics.Region
import android.text.InputType
import dev.typemore.ime.layout.K
import dev.typemore.ime.sensor.HandLogic
import dev.typemore.ime.ui.dp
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

/** Where the setting starts. */
private const val USUAL = .17f

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class HandTest {
    /** Rotation matrix whose columns are the phone's axes in the room (x right, y ahead, z up), and where the phone is. */
    private class At(val r: DoubleArray, val p: DoubleArray)
    private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i -> (0..2).sumOf { k -> a[i / 3 * 3 + k] * b[k * 3 + i % 3] } }
    private fun app(a: DoubleArray, v: DoubleArray) = DoubleArray(3) { i -> (0..2).sumOf { a[i * 3 + it] * v[it] } }
    private fun rot(ax: DoubleArray, deg: Double): DoubleArray { val l = kotlin.math.sqrt(ax.sumOf { it * it }); val (x, y, z) = ax.map { it / l }; val a = deg * PI / 180; val c = cos(a); val s = sin(a); val d = 1 - c
        return doubleArrayOf(c + x * x * d, x * y * d - z * s, x * z * d + y * s, y * x * d + z * s, c + y * y * d, y * z * d - x * s, z * x * d - y * s, z * y * d + x * s, c + z * z * d) }
    private val X = doubleArrayOf(1.0, 0.0, 0.0); private val Y = doubleArrayOf(0.0, 1.0, 0.0); private val Z = doubleArrayOf(0.0, 0.0, 1.0)
    /** Progress of a natural movement from 0 to 1 that starts at [at] and takes [len] seconds. */
    private fun ease(t: Double, at: Double, len: Double): Double { val s = ((t - at) / len).coerceIn(0.0, 1.0); return s * s * s * (10 - 15 * s + 6 * s * s) }

    /** A hand movement along the screen's horizontal axis: [d] metres to the right in [len] seconds, starting at [at]. */
    private class Move(val at: Float, val d: Float, val len: Float)
    /** Which way the phone is held: pitch (0 flat on a table, 90 upright, 180 above the face when lying down) and roll of the right edge downwards, in degrees. */
    private class Pose(val pitch: Float, val roll: Float)
    private val poses = mapOf("standing" to Pose(45f, 0f), "flat" to Pose(0f, 0f), "on the back, phone overhead" to Pose(160f, 0f), "on the left side" to Pose(80f, -85f), "on the right side" to Pose(80f, 85f), "slouching" to Pose(70f, 25f))

    /** Feeds what the sensors would report every [step] seconds and returns the flicks noticed. */
    private fun sense(l: HandLogic, seconds: Float, walk: Float = 0f, seed: Int = 7, t0: Double = 0.0, gyro: Boolean = true, step: Double = .02, body: (Double) -> At): List<Pair<Float, HandLogic.Side>> {
        val rnd = Random(seed); val out = ArrayList<Pair<Float, HandLogic.Side>>(); val h = .002; val off = List(6) { rnd.nextDouble(-1.0, 1.0) }; var i = 1; val soft = 1 - kotlin.math.exp(-2 * PI * 25 * step); val sg = DoubleArray(3); val sa = DoubleArray(3)
        fun n(a: Double) = rnd.nextDouble(-a, a)
        fun inv(m: DoubleArray, v: DoubleArray) = DoubleArray(3) { k -> (0..2).sumOf { m[it * 3 + k] * v[it] } }
        while (i * step < seconds) {
            val t = i++ * step; val a = body(t - h); val b = body(t); val c = body(t + h); val sway = walk * .6 * sin(2 * PI * .95 * t); val bounce = walk * sin(2 * PI * 1.9 * t)
            val f = DoubleArray(3) { (c.p[it] - 2 * b.p[it] + a.p[it]) / (h * h) }; f[0] += sway; f[2] += 9.81 + bounce
            if (gyro) { val u = t - .007; val p = body(u - h); val q = body(u + h); val d = mul(DoubleArray(9) { p.r[it % 3 * 3 + it / 3] }, q.r); val w = doubleArrayOf(d[7] - d[5], d[2] - d[6], d[3] - d[1]).map { it / (4 * h) }.toDoubleArray(); for (k in 0..2) { sg[k] += (w[k] - sg[k]) * soft; w[k] = sg[k] }; l.turn((w[0] + off[0] * .015 + n(.015)).toFloat(), (w[1] + off[1] * .015 + n(.015)).toFloat(), (w[2] + off[2] * .015 + n(.015)).toFloat(), t0 + u) }
            val r = inv(b.r, f); for (k in 0..2) { if (i == 2) sa[k] = r[k]; sa[k] += (r[k] - sa[k]) * soft; r[k] = sa[k] }; l.feed((r[0] + off[3] * .1 + n(.15)).toFloat(), (r[1] + off[4] * .1 + n(.15)).toFloat(), (r[2] + off[5] * .1 + n(.15)).toFloat(), t0 + t)?.let { out += t.toFloat() to it }
        }
        return out
    }
    private fun run(l: HandLogic, seconds: Float, moves: List<Move>, walk: Float = 0f, seed: Int = 7, t0: Double = 0.0, gyro: Boolean = true, pose: (Float) -> Pose): List<Pair<Float, HandLogic.Side>> {
        fun turned(t: Double) = pose(t.toFloat()).let { mul(rot(Y, it.roll.toDouble()), rot(X, it.pitch.toDouble())) }
        val x = app(turned(0.0), X)
        return sense(l, seconds, walk, seed, t0, gyro) { t -> val d = moves.sumOf { it.d * ease(t, it.at.toDouble(), it.len.toDouble()) }; At(turned(t), DoubleArray(3) { x[it] * d }) }
    }
    private fun logic(level: Float = USUAL) = HandLogic { level }
    private val R = HandLogic.Side.RIGHT; private val L = HandLogic.Side.LEFT

    /** How somebody swings a phone about the elbow: how far and fast, how the forearm and the screen stand, how crooked the phone lies in the hand, and what the wrist adds. */
    private class Swing(val deg: Double, val len: Double, val raised: Double, val pitch: Double, val inwards: Double, val crooked: Double, val wrist: Double, val twist: Double, val level: Boolean, val back: Double)
    private fun swing(r: Random, len: ClosedFloatingPointRange<Double>) = Swing(r.nextDouble(20.0, 60.0), r.nextDouble(len.start, len.endInclusive), r.nextDouble(0.0, 75.0), r.nextDouble(25.0, 85.0), r.nextDouble(-40.0, 40.0), r.nextDouble(-35.0, 35.0), r.nextDouble(-10.0, 30.0), r.nextDouble(-30.0, 30.0), r.nextBoolean(), r.nextDouble(1.4, 2.5))
    private fun Swing.at(t: Double, dir: Int): At {
        val q = ease(t, 2.0, len) - ease(t, 2.1 + len, len * back); val z = rot(Z, inwards); val e = raised * PI / 180; val fore = app(z, doubleArrayOf(0.0, cos(e), sin(e))); val about = if (level) Z else app(z, doubleArrayOf(0.0, -sin(e), cos(e)))
        val held = mul(rot(X, pitch), rot(Z, crooked)); val a = rot(about, -dir * deg * q); val b = rot(app(a, fore), twist * q); val w = rot(app(held, Z), -dir * wrist * q)
        return At(mul(b, mul(a, mul(w, held))), app(a, fore).map { it * .33 }.toDoubleArray())
    }

    // ---- An arm that holds a phone. The three ways to flick differ in what stays where it is: the elbow, the wrist, or nothing.
    private enum class Way { ELBOW, KNOB, WIPER, WHOLE }
    /** Everything in the phone's own axes. [side] 1 = right hand. [enter]: how far from below the forearm comes in, [bent]: how far it points away behind the screen; [sensor]: where the accelerometer sits. */
    private class Grip(val held: DoubleArray, val side: Int, enter: Double, bent: Double, val sensor: DoubleArray, reach: Double, deep: Double) {
        val hand = doubleArrayOf(-side * sin(enter), cos(enter), 0.0); val fore = doubleArrayOf(-side * sin(enter) * cos(bent), cos(enter) * cos(bent), -sin(bent))
        val wrist = doubleArrayOf(-hand[0] * reach, -hand[1] * reach, -deep); val elbow = DoubleArray(3) { wrist[it] - fore[it] * .25 }
    }
    private fun grip(r: Random, p: Pose? = null): Grip { val pose = p ?: Pose(r.nextDouble(20.0, 85.0).toFloat(), r.nextDouble(-15.0, 15.0).toFloat())
        return Grip(mul(rot(Y, pose.roll.toDouble()), mul(rot(X, pose.pitch.toDouble()), rot(Z, r.nextDouble(-12.0, 12.0)))), if (r.nextBoolean()) 1 else -1, r.nextDouble(.15, .9), r.nextDouble(0.0, .8), doubleArrayOf(r.nextDouble(-.025, .025), r.nextDouble(-.02, .06), 0.0), r.nextDouble(.03, .11), r.nextDouble(.0, .04)) }
    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    /** One movement to the right (or left): turns about joints, one after the other from the hand to the arm, and a shift. */
    private inner class Act(r: Random, val g: Grip, way: Way, dir: Int, size: ClosedFloatingPointRange<Double>, val len: Double, back: Boolean = true) {
        private val turns = ArrayList<Triple<DoubleArray, DoubleArray, Double>>(); private val shift: DoubleArray; private val runUp = if (back && r.nextInt(5) < 2) r.nextDouble(.1, .25) else 0.0; private val before = r.nextDouble(.12, .2)
        private val rest = r.nextDouble(0.0, .12); private val home = if (back) len * r.nextDouble(1.2, 2.5) else 0.0
        init { val a = r.nextDouble(size.start, size.endInclusive); val s = dir.toDouble(); fun n(x: Double) = r.nextDouble(-x, x)
            // Which way each joint has to go to take the phone to the right.
            val turn = g.fore; val lean = doubleArrayOf(0.0, 0.0, -1.0)
            when (way) {
                Way.KNOB -> { turns += Triple(lean, g.wrist, s * r.nextDouble(-.1, .5) * a); turns += Triple(X, g.wrist, n(.25) * a); turns += Triple(turn, g.wrist, s * a) }
                Way.WIPER -> { turns += Triple(lean, g.wrist, s * a); turns += Triple(X, g.wrist, n(.25) * a); turns += Triple(turn, g.wrist, s * r.nextDouble(-.2, .5) * a) }
                Way.ELBOW -> { turns += Triple(turn, g.wrist, n(.3) * a); turns += Triple(lean, g.wrist, s * r.nextDouble(-.1, .35) * a); val arm = DoubleArray(3) { -g.elbow[it] }; val k = cross(arm, X); turns += Triple(DoubleArray(3) { k[it] / kotlin.math.sqrt(k.sumOf { v -> v * v }) + n(.25) }, g.elbow, s * a) }
                Way.WHOLE -> { turns += Triple(Z, g.wrist, n(12.0)); turns += Triple(Y, g.wrist, n(12.0)) }
            }
            shift = if (way == Way.WHOLE) doubleArrayOf(s * a, a * n(.35), a * n(.35)) else doubleArrayOf(0.0, 0.0, 0.0) }
        private fun q(t: Double) = ease(t, 2.0, len) * (1 + runUp) - runUp * ease(t, 2.0 - before, before) - if (home > 0) ease(t, 2.0 + len + rest, home) else 0.0
        fun at(t: Double): At { val q = q(t); var m = rot(X, 0.0); var o = DoubleArray(3)
            for ((ax, about, deg) in turns) { val k = rot(ax, deg * q); m = mul(k, m); val d = app(k, DoubleArray(3) { o[it] - about[it] }); o = DoubleArray(3) { d[it] + about[it] } }
            val s = app(m, g.sensor); return At(mul(g.held, m), app(g.held, DoubleArray(3) { o[it] + s[it] + shift[it] * q })) }
    }
    /** Out of [n] movements, how many are taken for a flick the right way and how many for one the wrong way. A run-up may count on its own, as long as the flick itself has the last word. */
    private fun rate(way: Way, size: ClosedFloatingPointRange<Double>, len: ClosedFloatingPointRange<Double>, back: Boolean, level: Float = USUAL, n: Int = 300, step: Double = .01, p: Pose? = null): Pair<Double, Double> { val r = Random(11); var hit = 0; var wrong = 0
        repeat(n) { i -> val dir = if (i % 2 == 0) 1 else -1; val a = Act(r, grip(r, p), way, dir, size, r.nextDouble(len.start, len.endInclusive), back); val f = sense(logic(level), if (back) 4f else 5f, seed = i, step = step) { t -> a.at(t) }.map { it.second }; if (f.lastOrNull() == (if (dir > 0) R else L)) hit++ else if (f.isNotEmpty()) wrong++ }
        println("FLICK $way $size $len level=$level back=$back: ${hit * 100 / n}% right, ${wrong * 100 / n}% wrong"); return hit.toDouble() / n to wrong.toDouble() / n }
    /** The elbow stays: the forearm swings. */
    @Test fun fromTheElbow() { for (step in listOf(.01, .02)) rate(Way.ELBOW, 15.0..45.0, .16.. .32, true, step = step).let { (a, b) -> assertTrue("$a", a > .97); assertTrue("$b", b < .02) } }
    /** Only the wrist moves: like a door knob, or like a wiper. Lightly, as one does with a big phone in one hand. */
    @Test fun fromTheWrist() { for (step in listOf(.01, .02)) { rate(Way.KNOB, 20.0..45.0, .18.. .32, true, step = step).let { (a, b) -> assertTrue("$a", a > .94); assertTrue("$b", b < .02) }; rate(Way.KNOB, 30.0..70.0, .1.. .22, true, step = step).let { (a, b) -> assertTrue("$a", a > .98); assertTrue("$b", b < .01) }; rate(Way.WIPER, 12.0..30.0, .12.. .28, true, step = step).let { (a, b) -> assertTrue("$a", a > .9); assertTrue("$b", b < .01) } }
        // A quick one counts without coming back.
        rate(Way.KNOB, 35.0..70.0, .1.. .2, false).let { (a, b) -> assertTrue("$a", a > .9); assertTrue("$b", b < .01) } }
    /** Nothing turns: the whole hand is thrown sideways. */
    @Test fun asAWhole() { for (step in listOf(.01, .02)) rate(Way.WHOLE, .06.. .2, .15.. .28, true, step = step).let { (a, b) -> assertTrue("$a", a > .98); assertTrue("$b", b < .01) } }
    @Test fun everyWayInEveryPose() { for ((name, p) in poses) for ((way, size) in listOf(Way.ELBOW to 20.0..45.0, Way.KNOB to 25.0..55.0, Way.WHOLE to .08.. .2)) rate(way, size, .15.. .26, true, n = 60, p = p).let { (a, b) -> assertTrue("$name $way $a", a > .94); assertTrue("$name $way $b", b < .04) } }
    /** The same movements without the hurry, and staying there. */
    @Test fun takingItsTimeIsNoFlick() { rate(Way.ELBOW, 20.0..60.0, .55..1.1, false).let { (a, b) -> assertTrue("$a", a + b < .03) }; rate(Way.KNOB, 30.0..90.0, .45..1.0, false).let { (a, b) -> assertTrue("$a", a + b < .02) }; rate(Way.WIPER, 10.0..35.0, .4..1.0, false).let { (a, b) -> assertTrue("$a", a + b < .02) }; rate(Way.WHOLE, .1.. .5, .5..1.0, false).let { (a, b) -> assertTrue("$a", a + b < .08) }
        // Quickly turned to show somebody something: without the way back it takes more than that.
        rate(Way.KNOB, 30.0..50.0, .35.. .5, false).let { (a, b) -> assertTrue("$a", a + b < .05) } }
    /** Nodding, tilting it towards oneself and away. */
    @Test fun noddingDoesNothing() { val r = Random(4); var n = 0; repeat(200) { i -> val g = grip(r); val deg = r.nextDouble(15.0, 45.0) * if (i % 2 == 0) 1 else -1; val len = r.nextDouble(.15, .4); if (sense(logic(), 4f, seed = i, step = .01) { t -> val m = rot(X, deg * (ease(t, 2.0, len) - ease(t, 2.05 + len, len * 1.5))); val o = app(m, DoubleArray(3) { g.sensor[it] - g.wrist[it] }); At(mul(g.held, m), app(g.held, DoubleArray(3) { o[it] + g.wrist[it] })) }.isNotEmpty()) n++ }; println("NOD $n of 200"); assertTrue("$n of 200", n <= 6) }
    /** A thumb that reaches across the screen makes the phone rock in the hand. */
    @Test fun rockingUnderTheThumbDoesNothing() { val r = Random(9); val g = grip(r, Pose(45f, 0f)); val taps = List(220) { Triple(1.0 + it * .16, r.nextDouble(-5.0, 5.0), r.nextDouble(-2.0, 2.0)) }
        val f = sense(logic(.31f), 36f, step = .01) { t -> var a = 0.0; var b = 0.0; for ((at, x, y) in taps) { if (t < at) break; if (t > at + .2) continue; val q = ease(t, at, .07) - ease(t, at + .09, .1); a += x * q; b += y * q }; val m = mul(rot(g.fore, a), rot(X, b)); val o = app(m, DoubleArray(3) { g.sensor[it] - g.wrist[it] }); At(mul(g.held, m), app(g.held, DoubleArray(3) { o[it] + g.wrist[it] })) }; assertEquals(emptyList<Any>(), f) }

    /** People swing the forearm about the elbow, hold the phone crookedly and add the wrist. Both directions have to be equally easy. */
    @Test fun swingAboutTheElbow() { for (dir in listOf(1, -1)) { val r = Random(5); var hit = 0; var wrong = 0; val n = 250
        repeat(n) { i -> val s = swing(r, .18.. .36); val f = sense(logic(), 5f, seed = i) { t -> s.at(t, dir) }.map { it.second }; if (f == listOf(if (dir > 0) R else L)) hit++ else if (f.isNotEmpty()) wrong++ }
        println("SWING $dir: $hit of $n, $wrong wrong"); assertTrue("$dir: $hit of $n", hit >= n * .95); assertTrue("$dir: $wrong wrong", wrong <= n * .01) } }
    /** The same arc without the hurry is just an arm that moves. */
    @Test fun slowArcDoesNothing() { val r = Random(6); val n = 250; var hit = 0; repeat(n) { i -> val s = swing(r, .55..1.1); if (sense(logic(), 6f, seed = i) { t -> s.at(t, 1) }.isNotEmpty()) hit++ }; println("SLOW: $hit of $n"); assertTrue("$hit of $n", hit <= n * .05) }
    @Test fun harderSwingsReadHigher() { val f = listOf(.36, .28, .22, .17).map { len -> val l = logic(0f); val s = Swing(40.0, len, 40.0, 50.0, 20.0, -20.0, 10.0, 0.0, false, 2.0); assertEquals(listOf(R), sense(l, 5f) { t -> s.at(t, 1) }.map { it.second }); l.force }; assertEquals("$f", f.sorted(), f); assertTrue("$f", f[0] > .1f && f[3] - f[0] > .25f) }

    @Test fun flickWorksInEveryPose() { for (gyro in listOf(true, false)) for ((name, p) in poses) for ((d, side) in listOf(.14f to R, -.14f to L)) for (seed in 1..20) {
        val r = run(logic(), 5f, listOf(Move(2f, d, .2f), Move(2.5f, -d, .5f)), seed = seed, gyro = gyro) { p }; assertEquals("$name $gyro $r", listOf(side), r.map { it.second }); assertTrue("follows the hand: $r", r[0].first < 2.2f) } }
    @Test fun thereAndBackAgain() { val r = run(logic(), 8f, listOf(Move(2f, .14f, .2f), Move(5f, -.14f, .2f))) { poses["standing"]!! }; assertEquals(listOf(R, L), r.map { it.second }) }
    @Test fun wristTurnsAlong() { for (deg in listOf(-30f, 30f)) { val r = run(logic(), 5f, listOf(Move(2f, .15f, .2f), Move(2.45f, -.15f, .5f))) { t -> Pose(45f, deg * (ease(t.toDouble(), 2.0, .2) - ease(t.toDouble(), 2.45, .5)).toFloat()) }; assertEquals("$deg $r", listOf(R), r.map { it.second }) } }
    @Test fun runUpDoesNotCount() { val r = run(logic(), 5f, listOf(Move(1.85f, -.05f, .17f), Move(2.02f, .2f, .2f), Move(2.6f, -.15f, .5f))) { poses["standing"]!! }; assertEquals(r.toString(), R, r.last().second) }
    @Test fun whipBack() { val r = run(logic(), 5f, listOf(Move(2f, .15f, .18f), Move(2.18f, -.15f, .22f))) { poses["standing"]!! }; assertEquals(r.toString(), listOf(R), r.map { it.second }) }
    @Test fun shakingCountsOnce() { val r = run(logic(), 6f, List(12) { Move(2f + it * .2f, if (it % 2 == 0) .13f else -.13f, .2f) }) { poses["standing"]!! }; assertTrue(r.toString(), r.size <= 1) }
    @Test fun flickWhileWalking() { val l = logic(); val r = run(l, 9f, listOf(Move(6f, .17f, .2f), Move(6.5f, -.17f, .5f)), 3f) { poses["standing"]!! }; assertEquals(r.toString(), listOf(R), r.map { it.second }) }
    /** Some phones report 100 or 200 times a second whatever was asked for. */
    @Test fun anySensorRate() { for (step in listOf(.005, .01, .0167)) { val r = Random(8); val n = 60; var hit = 0; repeat(n) { i -> val dir = if (i % 2 == 0) 1 else -1; val s = swing(r, .18.. .32); if (sense(logic(), 5f, seed = i, step = step) { t -> s.at(t, dir) }.map { it.second } == listOf(if (dir > 0) R else L)) hit++ }; assertTrue("$step: $hit of $n", hit >= n * .93) } }
    /** Twenty degrees at the elbow, a dozen centimetres, are enough; with the lightest setting, a flick of the wrist. */
    @Test fun aSmallFlickIsEnough() { for (dir in listOf(1, -1)) for (seed in 1..20) { val p = Swing(20.0, .2, 30.0, 50.0, 10.0, -10.0, 5.0, 0.0, false, 2.0); assertEquals(listOf(if (dir > 0) R else L), sense(logic(), 4f, seed = seed) { t -> p.at(t, dir) }.map { it.second })
        val w = Swing(8.0, .18, 30.0, 50.0, 0.0, 0.0, 30.0, 0.0, false, 2.0); assertEquals(listOf(if (dir > 0) R else L), sense(logic(0f), 4f, seed = seed) { t -> w.at(t, dir) }.map { it.second }) } }
    @Test fun lightAndStrong() { val soft = listOf(Move(2f, .07f, .2f)); val f = { level: Float -> run(logic(level), 4f, soft) { poses["standing"]!! }.size }; assertEquals(1, f(0f)); assertEquals(0, f(.4f)) }

    @Test fun tiltingDoesNothing() { for ((name, p) in poses) for (deg in listOf(40f, -40f, 80f)) for (len in listOf(.35, .5, 1.0)) { val r = run(logic(), 8f, emptyList()) { t -> Pose(p.pitch, p.roll + deg * (ease(t.toDouble(), 2.0, len) - ease(t.toDouble(), 5.0, len)).toFloat()) }; assertEquals("$name $deg $len $r", 0, r.size) } }
    @Test fun turningOverInBedDoesNothing() { for (len in listOf(.9f, 1.2f, 2f)) { val r = run(logic(), 10f, listOf(Move(2f, .4f, len))) { t -> Pose(120f, -80f + 160f * ease(t.toDouble(), 2.0, len.toDouble()).toFloat()) }; assertEquals("$len $r", 0, r.size) } }
    @Test fun movingTheHandDoesNothing() { for (gyro in listOf(true, false)) for ((name, p) in poses) for (m in listOf(Move(2f, .3f, .6f), Move(2f, -.4f, .7f), Move(2f, .15f, .4f), Move(2f, .1f, .35f), Move(2f, .6f, .9f), Move(2f, 1f, 1.4f))) { val r = run(logic(), 5f, listOf(m), gyro = gyro) { p }; assertEquals("$name ${m.d} $r", 0, r.size) } }
    @Test fun wobbleDoesNothing() { assertEquals(emptyList<Any>(), run(logic(), 60f, emptyList()) { t -> Pose(60f, 12f * sin(t * 2.3f)) }) }
    /** With the lightest setting a heavy tap may read as a light flick, so the keyboard asks for .31 at least while it is being typed on. */
    @Test fun typingDoesNothing() { val rnd = Random(3); val taps = List(200) { Move(1f + it * .17f, if (rnd.nextBoolean()) .004f else -.004f, .06f) }; for (gyro in listOf(true, false)) { assertEquals(emptyList<Any>(), run(logic(), 36f, taps, gyro = gyro) { poses["standing"]!! }); assertEquals(emptyList<Any>(), run(logic(.31f), 36f, taps, gyro = gyro) { poses["standing"]!! }) } }
    @Test fun walkingDoesNothing() { for (gyro in listOf(true, false)) { val l = logic(); assertEquals(emptyList<Any>(), run(l, 60f, emptyList(), 3f, gyro = gyro) { poses["standing"]!! }); assertTrue("walking is noticed", l.walking) } }
    @Test fun oneFlickIsNotAWalk() { val l = logic(); run(l, 2.4f, listOf(Move(2f, .15f, .2f))) { poses["standing"]!! }; assertFalse(l.walking) }
    @Test fun standingStill() { val l = logic(); run(l, 20f, emptyList(), 3f) { poses["standing"]!! }; run(l, 10f, emptyList(), t0 = 20.1) { poses["standing"]!! }; assertFalse(l.walking) }
    /** A flick of the given strength, delivered to the running keyboard. */
    private fun Harness.flick(side: HandLogic.Side, len: Float) { val l = logic(0f); run(l, 3f, listOf(Move(2f, if (side == R) .14f else -.14f, len))) { poses["standing"]!! }; service.javaClass.getDeclaredMethod("flicked", HandLogic.Side::class.java, HandLogic::class.java).apply { isAccessible = true }.invoke(service, side, l) }
    @Test fun thumbOnTheKeyboard() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.LEFT) }; h.settle(500); val c = h.cell("n")
        h.touch(android.view.MotionEvent.ACTION_DOWN, c.cx, c.cy); h.flick(R, .3f); assertEquals("typing shakes the phone", Mode.LEFT, Prefs.mode(Posture.OUTER_PORT)); h.flick(R, .15f); assertEquals("nobody types like that", Mode.RIGHT, Prefs.mode(Posture.OUTER_PORT)); h.settle(700)
        h.touch(android.view.MotionEvent.ACTION_UP, c.cx, c.cy); h.settle(); assertEquals("the key under the thumb was not meant", "", h.text); h.close() }
    @Test fun keyboardFliesOver() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.LEFT) }; h.settle(500); h.flick(R, .2f); assertEquals(Mode.RIGHT, Prefs.mode(Posture.OUTER_PORT)); h.settle(700); assertEquals("the strip goes along", (h.stage.width - h.stage.strip.width).toFloat(), h.stage.strip.translationX, .5f); assertEquals("nothing is left of the slide", 0f, h.keys.slideX, .5f); assertTrue(h.cell("p").r > h.stage.width - dp(8f)); h.type("nihao "); assertEquals("你好", h.text); h.close() }
    @Test fun oneHandedLayout() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.RIGHT) }; val w = h.stage.width.toFloat(); val span = { h.cell("q").l to h.cell("p").r }
        assertEquals(w * .18f, span().first, 2f); assertEquals(w - dp(5f), span().second, 2f); assertEquals(w * .82f, h.stage.strip.width.toFloat(), 2f); h.type("nihao "); assertEquals("你好", h.text)
        h.tap(h.code(K.HAND)); h.settle(700); assertEquals(Mode.LEFT, Prefs.mode(Posture.OUTER_PORT)); assertEquals(dp(5f), span().first, 2f); assertEquals(w * .82f, span().second, 2f); assertEquals(0f, h.stage.strip.translationX, .5f); h.shot("outer_onehand_left")
        // Anywhere on the empty side changes hands, except on the key that leaves one-handed mode.
        h.touch(android.view.MotionEvent.ACTION_DOWN, w - dp(6f), h.cell("m").cy); h.touch(android.view.MotionEvent.ACTION_UP, w - dp(6f), h.cell("m").cy); h.settle(700); assertEquals(Mode.RIGHT, Prefs.mode(Posture.OUTER_PORT)); h.shot("outer_onehand_right")
        h.tap(h.code(K.FULL)); h.settle(700); assertEquals(Mode.FULL, Prefs.mode(Posture.OUTER_PORT)); assertTrue(h.keys.geometry!!.cells.none { it.extra }); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun oneHandedUnfolded() { val split = Harness().let { h -> h.cell("t").r.also { h.close() } }; val h = Harness { setMode(Posture.INNER_LAND, Mode.LEFT) }
        val reach = h.cell("p").r; assertTrue("$reach against $split", reach > split && reach < split * 1.2f); h.type("nihao "); assertEquals("你好", h.text); h.shot("inner_onehand")
        h.touch(android.view.MotionEvent.ACTION_DOWN, h.stage.width - dp(20f), h.cell("m").cy); h.touch(android.view.MotionEvent.ACTION_UP, h.stage.width - dp(20f), h.cell("m").cy); h.settle(700); assertEquals("the hand holding the other side changes nothing", Mode.LEFT, Prefs.mode(Posture.INNER_LAND)); h.tap(h.code(K.HAND)); h.settle(700); assertEquals(Mode.RIGHT, Prefs.mode(Posture.INNER_LAND)); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun splitHasBothKeys() { val h = Harness(); val g = h.keys.geometry!!; assertTrue(g.split); for (s in listOf("g", "v")) { val c = g.cells.filter { it.key.text == s }; assertEquals(2, c.size); assertTrue(c[0].cx < g.w / 2 && c[1].cx > g.w / 2) }
        val gs = g.cells.filter { it.key.text == "g" }; h.type("ni"); h.tap(gs[0]); h.settle(); h.tap(gs[1]); h.settle(); assertTrue(h.text, h.text.replace("'", "").startsWith("nigg")); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun glideAcrossTheGap() { val h = Harness(); h.glide("shijie"); h.type(" "); assertEquals("世界", h.text); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun kanaSplitHasTwoPads() { val h = Harness { lang = Lang.JA; jaRomaji = false }; assertEquals(2, h.keys.geometry!!.cells.count { it.key.text == "あ" }); h.shot("inner_kana"); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun floating() { val h = Harness { setMode(Posture.INNER_LAND, Mode.FLOAT) }; val c = IntArray(1); val r = Region(); h.stage.insets(c, r); assertEquals("a floating keyboard does not push the app", h.stage.height, c[0]); assertTrue(r.bounds.width() < h.stage.width); h.type("nihao "); assertEquals("你好", h.text); h.shot("inner_float"); h.close() }
    @Test fun insets() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.FULL) }; val c = IntArray(1); val r = Region(); h.stage.insets(c, r); assertTrue("room for previews is not part of the keyboard", c[0] > 0); assertEquals(c[0], r.bounds.top); assertEquals(h.stage.height, r.bounds.bottom); h.close() }
    @Test fun numberRow() { val h = Harness { numberRow = true }; assertTrue(h.keys.geometry!!.cells.count { it.key.text == "1" } == 1); h.type("ni1"); h.close() }
    @Test fun phoneField() { val h = Harness(InputType.TYPE_CLASS_PHONE); assertTrue(h.keys.geometry!!.cells.none { it.key.code == K.SHIFT }); h.close() }
}
