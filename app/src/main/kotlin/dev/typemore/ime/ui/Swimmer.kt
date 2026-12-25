package dev.typemore.ime.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/**
 * 文乃 on the touchpad: she points to where a tap goes, and on one foot she swims to where the finger slides, in one of eight directions, her eyes
 * squeezed shut and singing, after a fish that stays just out of reach. Her head is made of the parts [Puppet] uses. Trunk, limbs and clothes bend too
 * far for that: each is a shape between a few points that follow her pose, filled pixel by pixel, with a line around it. Her hands are too small
 * for a computed shape and are drawn by hand, see [Hands].
 *
 * x counts from her middle, y down as in the parts; she stands on row [Puppet.FEET]. A pose is a set of springs, so whatever she is told, she goes there from
 * where she is. Nothing here allocates while a frame is made.
 */
class Swimmer(sheet: IntArray, private val girl: Girls) {
    private val o = if (girl == Girls.GOLD) Outfit.GOLD else Outfit.SILVER; private val gold = girl == Girls.GOLD
    private val parts = Puppet.cuts(sheet, if (gold) 61 else 79); private val mid = if (gold) 30 else 39
    private val silk = parts.last().row(0); private val hair = parts.last().row(1)

    /** The picture, [W] x [H]: opaque pixels, or 0. */
    val px = IntArray(W * H)
    /** Which shape a pixel belongs to: they are counted as they are drawn. */
    private val id = ShortArray(W * H); private var no = 0

    // ------------------------------------------------------------------------------------------ what she does

    private enum class M { IDLE, POINT, SWIM, AFTER, CHEER }
    private var mode = M.IDLE; private var since = 9f; private var t = 0f
    /** Where she points, where she swims and which eighth of the circle that is, how hard, and to which side she looks: -1 or 1. */
    private var toX = 0; private var toY = 0; private var dirX = 0f; private var dirY = 0f; private var eighth = 0; private var power = 0f; private var face = 1f
    /** Whether she is stretched out, or puts her hands together before it: only the first time, not on a turn. And whether that is to a side, seen from the side. */
    private var go = false; private var wind = false; private var first = false; private var level = false
    private var blinkAt = 2f; private var shut = 0f; private var song = 0f; /** Seconds left of being content. */ private var bliss = 0f
    /** 1 while she is in use, 0 when nothing has happened for long: then hair and breath rest too. */
    var awake = 1f
    /** Whether there is room for the fish and its bubbles. */
    var fishing = true
    val swimming get() = mode == M.SWIM; val idle get() = mode == M.IDLE; val blinking get() = shut > 0f

    /** Points to one side: [x] or [y] is -1 or 1, the other 0. */
    fun point(x: Int, y: Int) { if (mode == M.POINT) jab.v = 9f; mode = M.POINT; since = 0f; toX = x; toY = y; bliss = 0f }
    /** Swims towards [x], [y], a direction of length 1. Without any [force] she stays stretched out, but calmly. */
    fun swim(x: Float, y: Float, force: Float) {
        if (mode != M.SWIM) { mode = M.SWIM; since = 0f; song = 0f; bliss = 0f; first = s.x < .3f; if (abs(x) > .2f) face = sign(x); if (first) crouch.v = 8f }
        // One of eight. She keeps the one she has for a little longer than its share, and does not tremble between two.
        val at = atan2(y, x); var off = at - eighth * TURN / 8; off -= round(off / TURN) * TURN; val fresh = first && since == 0f; if (fresh || abs(off) > .52f) eighth = round(at / (TURN / 8)).toInt()
        dirX = EIGHTHS[eighth and 7]; dirY = EIGHTHS[eighth + 6 and 7]; if (fresh) { dx.x = dirX; dy.x = dirY }; power = force.coerceIn(0f, 1f); if (dirX != 0f) face = sign(dirX)
    }
    fun rest() { if (mode == M.SWIM) { mode = M.AFTER; since = 0f; bliss = 0f } }
    /** A hop, with both arms up. */
    fun cheer() { mode = M.CHEER; since = 0f; bliss = 0f }
    /** For when even breathing has stopped: shuts her eyes, or opens them again, and tells which. */
    fun blink(): Boolean { shut = if (shut > 0f) 0f else .12f; return shut > 0f }

    // ------------------------------------------------------------------------------------------ what moves

    /** A value on a spring. */
    private class Soft(var k: Float, var d: Float, var x: Float = 0f) { var v = 0f; fun go(to: Float, h: Float): Float { v += ((to - x) * k - v * d) * h; x += v * h; return x } }
    /**
     * A string of links. Each has an angle, 0 hanging down and π/2 pointing right, and follows the one that is wanted of it, the later ones
     * more slowly. None bends much further against the one before it than at rest, so there are curves but no corners.
     */
    private class Chain(at: FloatArray, private val k0: Float, private val k1: Float, var drag: Float) {
        val n = at.size / 2; val p = at.copyOf(); val rootX = at[0]; val rootY = at[1]; var stiff = 1f
        val len = FloatArray(n - 1) { hypot(at[it * 2 + 2] - at[it * 2], at[it * 2 + 3] - at[it * 2 + 1]) }; val rest = FloatArray(n - 1) { atan2(at[it * 2 + 2] - at[it * 2], at[it * 2 + 3] - at[it * 2 + 1]) }
        val a = rest.copyOf(); private val v = FloatArray(n - 1)
        /** Moves on, from a root at [x0], [y0] that gets faster by [ax], [ay]; [want] is the angle for a link. */
        inline fun go(x0: Float, y0: Float, h: Float, ax: Float, ay: Float, want: (Int) -> Float) {
            var x = x0; var y = y0; p[0] = x; p[1] = y
            for (i in 0 until n - 1) {
                val f = i / maxOf(1f, n - 2f); val push = -(ax * cos(a[i]) - ay * sin(a[i])) * .055f * (.4f + f); turn(i, want(i), (k0 + (k1 - k0) * f) * stiff, push, h)
                x += sin(a[i]) * len[i]; y += cos(a[i]) * len[i]; p[i * 2 + 2] = x; p[i * 2 + 3] = y
            }
        }
        fun turn(i: Int, to: Float, k: Float, push: Float, h: Float) { v[i] = (v[i] + ((to - a[i]) * k - v[i] * drag + push) * h).coerceIn(-40f, 40f); a[i] += v[i] * h; if (i > 0) { val r = rest[i] - rest[i - 1]; a[i] = a[i - 1] + (a[i] - a[i - 1]).coerceIn(r - BEND, r + BEND) } }
    }
    /** An arm: where its shoulder is beside the chest, angles in degrees and lengths of upper arm and forearm, the angle of the hand, and how long the sleeve is; see [Pose]. */
    private class Arm(w: Float) {
        val sx = Soft(420f, 36f, w * 9.6f); val sy = Soft(420f, 36f, 2.6f); val a1 = Soft(420f, 36f, w * 38); val l1 = Soft(420f, 36f, 4.4f); val a2 = Soft(420f, 36f, w * 28); val l2 = Soft(420f, 36f, 4.2f); val a3 = Soft(420f, 36f, w * 24); val cut = Soft(420f, 36f, 1.9f)
        private val all = arrayOf(sx, sy, a1, l1, a2, l2, a3, cut); fun pace(k: Float, d: Float) { for (q in all) { q.k = k; q.d = d } }
        /** Shoulder, elbow and wrist; where the hand points; and which hand it is: [FLAT], [FINGER] or [FIST]. */
        var shX = 0f; var shY = 0f; var elX = 0f; var elY = 0f; var wrX = 0f; var wrY = 0f; var dirX = 0f; var dirY = 1f; var kind = FIST
        /** Where the hand is drawn, and the numbers of the shapes this arm has become. */
        var atX = 0f; var atY = 0f; var skin = 0; var palm = 0; var sleeve = 0
    }

    /** How much she swims, 0 to 1; to which side, -1 to 1; the direction; hands together; knees bent. */
    private val s = Soft(260f, 27f); private val f = Soft(230f, 26f); private val dx = Soft(130f, 20f); private val dy = Soft(130f, 20f); private val clasp = Soft(420f, 36f); private val crouch = Soft(420f, 24f); private val pull = Soft(520f, 30f); /** A foot off the ground while she is seen from the front. */ private val lift = Soft(300f, 24f)
    private val turn = Soft(230f, 25f); private val nod = Soft(230f, 25f); private val tilt = Soft(150f, 13f); private val aim = Soft(330f, 26f); private val jab = Soft(420f, 22f); private val lean = Soft(300f, 23f)
    /** Each leg's angle, in degrees, to the right; planted at 0. */
    private val legs = arrayOf(Soft(260f, 22f), Soft(260f, 22f)); private val arms = arrayOf(Arm(-1f), Arm(1f))
    private val cape = pair(o.cape, 210f, 90f, 11f); private val ribbons = pair(o.ribbon, 170f, 60f, 9f)
    private val braid = Chain(floatArrayOf(-11.7f, 37f, -13.3f, 40.4f, -14.1f, 44.2f, -13.7f, 48f, -12.3f, 51.6f, -10.7f, 55f, -9.9f, 58.6f), 300f, 140f, 13f)
    private val tassel = Chain(floatArrayOf(.5f, 4f, 2.5f, 6.4f, 3.1f, 9.4f, 2.9f, 12.6f, 2.7f, 16f), 150f, 80f, 6f)
    private val roll = Soft(170f, 13f); private val flap = Soft(230f, 11f); private val curl = Soft(150f, 6f); private val ring = Soft(190f, 7f); private val dropX = Array(HANGS.size) { Soft(130f, 4.5f) }; private var ripple = 0f
    private fun pair(a: FloatArray, k0: Float, k1: Float, d: Float) = arrayOf(Chain(a, k0, k1, d), Chain(FloatArray(a.size) { if (it % 2 == 0) -a[it] else a[it] }, k0, k1, d))

    private var beat = 0f; private var flutter = 0f; private var air = 0f; private var hipX = 0f; private var hipY = 72f; private var chestX = 0f; private var chestY = 57f; private var headX = 0f; private var headY = 0f
    /** The lean of her trunk, and its sine and cosine. */
    private var la = 0f; private var ls = 0f; private var lc = 1f
    private var headVX = 0f; private var headVY = 0f

    /** How far up she goes, from -90° to 90°; and which two of five poses, for -90, -45, 0, 45 and 90, that is between. */
    private var e = 0f; private var ei = 2; private var ef = 0f
    private fun elevation(v: Float) { e = v; val u = ((v + 90) / 45).coerceIn(0f, 4f); ei = minOf(3, u.toInt()); ef = ease(u - ei) }
    private fun five(a: Float, b: Float, c: Float, d: Float, g: Float) = when (ei) { 0 -> mix(a, b, ef); 1 -> mix(b, c, ef); 2 -> mix(c, d, ef); else -> mix(d, g, ef) }

    /** The point the last of the functions below has found. */
    private var ox = 0f; private var oy = 0f
    /** [x], [y] beside and below the middle of her chest, as it leans. */
    private fun chest(x: Float, y: Float) { ox = chestX + x * lc - y * ls; oy = chestY + x * ls + y * lc }

    /** Moves on by [dt] seconds. */
    fun advance(dt: Float) { if (dt <= 0f) return; val n = maxOf(1, ceil(dt * 240 - .01f).toInt()); for (k in 0 until n) move(dt / n) }

    private fun move(h: Float) {
        t += h; since += h; val m = mode
        if (m == M.POINT && since > .42f) { mode = M.IDLE; since = 0f }; if (m == M.AFTER && since > HOLD) { mode = M.IDLE; bliss = 1f }; if (m == M.CHEER && since > .62f) { mode = M.IDLE; bliss = .5f }
        bliss = maxOf(0f, bliss - h); if (t > blinkAt) { shut = .12f; blinkAt = t + 1.8f + Random.nextFloat() * 3f }; shut = maxOf(0f, shut - h)
        val pt = m == M.POINT; val px = if (pt) toX else 0; val py = if (pt) toY else 0; wind = m == M.SWIM && first && since < WIND; val voice = m == M.SWIM && !wind; go = voice || m == M.AFTER; level = dirX != 0f
        val pace = (1.15f + .75f * power) * (if (!voice) .4f else if (power > 0f) 1f else .5f); beat += h * pace; if (voice) song += h
        val s = s.go(if (go) 1f else 0f, h); val f = f.go(if (go) (if (level) face else 0f) else if (wind) face * .35f else 0f, h); elevation(atan2(-dy.go(dirY, h), maxOf(.001f, abs(dx.go(dirX, h)))) * DEG)
        clasp.go(if (wind) 1f else 0f, h); val pull = pull.go(if (wind && since > WIND * .4f) 1f else 0f, h); crouch.go(if (wind) 1f else 0f, h); jab.go(0f, h); val aim = aim.go(if (pt) 1f else 0f, h)
        val wave = sin(beat * TURN); val late = sin(beat * TURN - 1.1f)
        if (m == M.CHEER) { val u = since / .46f; air = if (u < 1f) 4 * u * (1 - u) * 17f else 0f } else air *= exp(-h * 30)

        // The trunk: a hip above the foot she stands on, a chest that leans to where she wants to go, and the head in front of it.
        val sway = if (px != 0) px.toFloat() else if (wind) face else if (abs(f) > .02f) f else 0f; val low = crouch.x * 3 + if (py > 0) aim * 2 else 0f; val tall = if (py < 0) aim * 1.5f else five(0f, .6f, 1f, 1.4f, 1f) * s; val breath = if (awake > .3f && s < .3f && sin(t * 2.4f) > .1f) 1f else 0f
        val bow = lean.go((if (go) five(0f, 50f, 44f, 8f, 0f) + (if (level) wave * 1.5f else 0f) else 0f) + (if (px != 0) 7f else 0f), h) / DEG
        hipX = -f * s * (five(0f, 4.4f, 4f, 1f, 0f) - wave * (.4f + .6f * power)) - face * pull * 1.2f - px * aim * .8f; hipY = 72 + low - tall + s * late * .9f - air
        val long = 15 + s * 1.2f; chestX = hipX + sin(bow) * long * sway; chestY = hipY - cos(bow) * long; la = bow * sway; ls = sin(la); lc = cos(la); val wasX = headX; val wasY = headY
        headX = chestX + f * s * five(0f, 1f, 1f, .5f, 0f) + px * aim * 1.5f; headY = chestY - 57 + s * five(0f, -.6f, -1f, .3f, 0f) + (if (air > 1f) 0f else breath) + s * late * .6f
        turn.go(if (go) (if (level) face else 0f) else if (pt) px * .95f + (if (py != 0) .28f else 0f) else if (wind) face * .5f else 0f, h); nod.go(if (go) five(1.4f, .8f, 0f, -1f, -1.4f) else if (pt) py * 1.3f else if (wind) 1f else 0f, h)

        // The leg behind goes up like a tail, and beats.
        for (i in 0..1) { val w = side(i); legs[i].go(if (go && face * w < 0) (if (level) w * (five(98f, 98f, 88f, 62f, 62f) + late * (6 + 5 * power)) else 0f) else if (px * w < 0) w * 26f else if (m == M.CHEER && air > 2f) w * 24f else 0f, h) }
        lift.go(if (go && !level) 4.5f + late else 0f, h)

        flutter = sin(beat * 2 * TURN) * (.6f + .4f * power); val poke = jab.x * 1.4f
        for (i in 0..1) {
            val w = side(i); val q = arms[i]; val far = w * face > 0; val sideways = go && level; val front = go && !level; val one = pt && points(i)
            val pose = if (wind) Pose.PRAY else if (sideways) (if (dirY < 0) (if (far) Pose.RISE_FAR else Pose.RISE) else if (dirY > 0) (if (far) Pose.DIVE_FAR else Pose.DIVE) else if (far) Pose.AHEAD_FAR else Pose.AHEAD)
                else if (front) (if (dirY < 0) Pose.UP else Pose.DOWN) else if (one) (if (px != 0) Pose.SIDE else if (py < 0) Pose.ABOVE else Pose.BELOW) else if (mode == M.CHEER) Pose.CHEER else Pose.REST
            q.kind = if (go || wind) FLAT else if (one) FINGER else FIST; if (wind) q.pace(1100f, 60f) else if (voice && since < .4f) q.pace(800f, 46f) else q.pace(420f, 36f)
            val out = if (sideways) face else w; val more = if (one) poke else 0f; val stroke = if (sideways) wave * 2.5f else if (front) wave * 1.5f else 0f
            q.shX = chestX + q.sx.go(out * pose.x, h); q.shY = chestY + q.sy.go(pose.y + if (pose == Pose.REST) breath * .5f else 0f, h)
            val a1 = swing(q.a1, out * (pose.a1 + stroke), h); val l1 = q.l1.go(pose.l1 + more, h); val a2 = swing(q.a2, out * (pose.a2 + stroke), h); val l2 = q.l2.go(pose.l2 + more, h); val a3 = swing(q.a3, out * (pose.a3 + stroke), h); q.cut.go(pose.cut, h)
            q.elX = q.shX + sin(a1) * l1; q.elY = q.shY + cos(a1) * l1; q.wrX = q.elX + sin(a2) * l2; q.wrY = q.elY + cos(a2) * l2; q.dirX = sin(a3); q.dirY = cos(a3)
        }

        // What hangs loose. The stream comes from where she goes.
        val away = -f * five(140f, 118f, 88f, 42f, 6f) / DEG * s; val vx = (headX - wasX) / h; val vy = (headY - wasY) / h; val ax = ((vx - headVX) / h).coerceIn(-9000f, 9000f) * .5f; val ay = ((vy - headVY) / h).coerceIn(-9000f, 9000f) * .5f; headVX = vx; headVY = vy
        val seen = s * abs(f)
        for (i in 0..1) { val w = side(i)
            val c = cape[i]; c.stiff = if (go) 1.2f else 2.6f; c.drag = if (go) 12f else 19f; chest(c.rootX, if (gold) -4f else -3f); c.go(ox, oy, h, ax * .3f, ay * .3f) { flow(it, c.rest[it], .14f, 1f, away * .58f + w * .2f * abs(f), seen, w, .3f) }
            val r = ribbons[i]; r.go(r.rootX + headX + turn.x * 1.1f - w * abs(turn.x) * 1.8f, r.rootY + headY + nod.x * .8f, h, ax, ay) { flow(it, r.rest[it], .5f, 1.25f, away * 1.04f + w * .1f, seen, w, 1f) } }
        if (gold) {
            // The plait stays off her face, wherever the stream goes.
            braid.go(braid.rootX + headX + turn.x * 2.7f, braid.rootY + headY, h, ax * .5f, ay * .5f) { minOf(flow(it, braid.rest[it], .2f, 1f, away * .5f, s, 0f, .4f), if (it < 3) -.02f else .1f + s * .12f) }
            tassel.go(tassel.rootX + headX + turn.x * 1.1f + tilt.x, tassel.rootY + headY, h, ax, ay) { flow(it, tassel.rest[it], .4f, 1f, away * 1.1f, s, 0f, .5f) }
        } else {
            val fall = (-vy / 200).coerceIn(-1f, 1f); roll.go(-turn.x * 1.7f + f * s * 1.5f, h); flap.go(fall * 2 + s * wave * .8f, h); curl.go(fall * 2 + .5f * awake * sin(t * 1.6f) + s * late * 1.4f, h); ring.go(-f * s * 2.6f + s * wave * .8f + .5f * awake * sin(t * 1.9f), h)
            ripple = (ripple + h * (2.1f + s * pace * 5)) % TURN; val b = -f * s * 2.6f * five(.6f, .8f, 1f, .7f, .2f); for (i in dropX.indices) dropX[i].go(b + (.8f * awake + s * .7f) * sin(ripple - i * .62f), h)
        }
        sea(h, voice); tilt.go(-f * s * five(5f, 6f, 6.5f, 3.5f, 1f) + s * wave * .9f - px * 2f, h)
    }
    /** Turns [q] to the angle [to], the short way round. The angle it has now, for sine and cosine. */
    private fun swing(q: Soft, to: Float, h: Float): Float { var d = (to - q.x) % 360; if (d > 180) d -= 360 else if (d < -180) d += 360; return q.go(q.x + d, h) / DEG }
    /** The angle for link [i]: [rest] when she stands, [to] in the stream as far as [much] says, with waves going along it. */
    private fun flow(i: Int, rest: Float, amp: Float, pace: Float, to: Float, much: Float, w: Float, calm: Float): Float { val s = s.x; return mix(rest, to, much.coerceIn(0f, 1f)) + amp * s * sin(beat * TURN * pace - i * .85f + w) * (.35f + i * .13f) + calm * awake * sin(t * 2 - i * .7f + w) * .08f * (1 - s) }
    private fun points(i: Int) = mode == M.POINT && if (toX != 0) (i == 1) == (toX > 0) else i == 1

    // Bubbles: x, y, speeds, seconds left. And the fish: how far ahead of her hands, and where it heads.
    private val bubbles = FloatArray(16 * 5); private var bubbleAt = 0f; private val ahead = Soft(120f, 15f, 46f); private var headingX = 1f; private var headingY = 0f; private var tipX = 0f; private var tipY = 0f
    private fun sea(h: Float, voice: Boolean) { val b = bubbles
        if (go && abs(f.x) < .3f) { if (dy.x < 0) { tipX = headX; tipY = -3f } else { tipX = hipX + 13 * face; tipY = 80f } } else { val q = arms[if (f.x < 0) 1 else 0]; tipX = q.wrX + q.dirX * 7; tipY = q.wrY + q.dirY * 7 }
        if (voice && fishing && power > 0f && t > bubbleAt) { bubbleAt = t + .24f - .1f * power; val sings = Random.nextFloat() < .55f; for (k in b.indices step 5) if (b[k + 4] <= 0f) { b[k] = (if (sings) headX + turn.x * 6 else tipX) + Random.nextFloat() * 6 - 3; b[k + 1] = (if (sings) headY + 48 else tipY) + Random.nextFloat() * 4 - 2; b[k + 2] = -dx.x * (24 + 40 * power) * (.6f + Random.nextFloat() * .6f); b[k + 3] = -dy.x * 26 - 10 - Random.nextFloat() * 8; b[k + 4] = .7f + Random.nextFloat() * .7f; break } }
        for (k in b.indices step 5) if (b[k + 4] > 0f) { b[k + 4] -= h; b[k] += (b[k + 2] + sin(t * 7 + k) * 6) * h; b[k + 1] += b[k + 3] * h; b[k + 2] *= 1 - 1.6f * h; b[k + 3] += (-22 - b[k + 3]) * h * 2 }
        // There is no room below her hands: there it flees along the ground.
        ahead.go(if (voice && since > .3f) 10 + 3.5f * sin(t * 3.1f) else 46f, h); val low = e < -50; val x = if (low) (if (f.x < 0) -.93f else .93f) else dx.x; val y = if (low) .1f else dy.x; val l = maxOf(.1f, hypot(x, y)); val m = minOf(1f, h * 9); headingX += (x / l - headingX) * m; headingY += (y / l - headingY) * m
    }

    // ------------------------------------------------------------------------------------------ pixels

    private fun set(x: Int, y: Int, c: Int) { val u = x + CX; val v = y + OY; if (u in 0 until W && v in 0 until H) { px[v * W + u] = c; id[v * W + u] = no.toShort() } }
    private var bl = 0; private var bt = 0; private var br = 0; private var bb = 0
    /** Begins a shape, made of [dot]s. */
    private fun open() { no++; bl = W; bt = H; br = -1; bb = -1 }
    private fun dot(x: Int, y: Int, c: Int) { val q = y * W + x; px[q] = c; id[q] = no.toShort(); if (x < bl) bl = x; if (x > br) br = x; if (y < bt) bt = y; if (y > bb) bb = y }
    /** Ends it with a [line] along its rim, except where [keep] says so. */
    private inline fun close(line: Int, keep: (Int, Int) -> Boolean) { val n = no.toShort(); for (y in bt..bb) for (x in bl..br) { val q = y * W + x; if (id[q] == n && (x == 0 || x == W - 1 || y == 0 || y == H - 1 || id[q - 1] != n || id[q + 1] != n || id[q - W] != n || id[q + W] != n) && !keep(x - CX, y - OY)) px[q] = line } }
    private fun close(line: Int) = close(line) { _, _ -> false }

    private val net = FloatArray(11 * 13 * 2)
    /** A cloth of [nu] by [nv] pieces: [at] finds the point for how far across and how far down, 0 to 1, and [tone] the colour there. */
    private inline fun cloth(nu: Int, nv: Int, at: (Float, Float) -> Unit, tone: (Float, Float) -> Int) {
        val g = net; for (j in 0..nv) for (i in 0..nu) { at(i / nu.toFloat(), j / nv.toFloat()); val q = (j * (nu + 1) + i) * 2; g[q] = ox + CX + .5f; g[q + 1] = oy + OY }
        for (j in 0 until nv) for (i in 0 until nu) for (half in 0..1) {
            val a = (j * (nu + 1) + i) * 2; val c = a + (nu + 2) * 2; val b = if (half == 0) a + 2 else c; val d = if (half == 0) c else c - 2
            val ax = g[a]; val ay = g[a + 1]; val bx = g[b] - ax; val by = g[b + 1] - ay; val dx = g[d] - ax; val dy = g[d + 1] - ay; val area = bx * dy - dx * by; if (abs(area) < 1e-6f) continue
            val l = maxOf(0, floor(ax + minOf(0f, bx, dx)).toInt()); val r = minOf(W - 1, ceil(ax + maxOf(0f, bx, dx)).toInt()); val t = maxOf(0, floor(ay + minOf(0f, by, dy)).toInt()); val u = minOf(H - 1, ceil(ay + maxOf(0f, by, dy)).toInt())
            for (y in t..u) for (x in l..r) { val qx = x + .5f - ax; val qy = y + .5f - ay; val v = (qx * dy - dx * qy) / area; val w = (bx * qy - qx * by) / area; if (v < -1e-4f || w < -1e-4f || v + w > 1.0001f) continue
                dot(x, y, if (half == 0) tone((i + v + w) / nu, (j + w) / nv) else tone((i + v) / nu, (j + v + w) / nv)) }
        }
    }
    /** A line one pixel wide without filled corners, only over shape [on]: [at] finds the point for 0 to 1, and [ink] the colour of a pixel. */
    private inline fun thread(on: Int, n: Int, at: (Float) -> Unit, ink: (Int, Int) -> Int) {
        var x1 = NONE; var y1 = 0; var x0 = NONE; var y0 = 0
        for (i in 0..n + 1) { val x: Int; val y: Int; if (i <= n) { at(i / n.toFloat()); x = floor(ox + CX + .5f).toInt(); y = floor(oy + OY).toInt(); if (x == x1 && y == y1) continue } else { x = NONE; y = NONE }
            if (x1 != NONE && !(x0 != NONE && abs(x0 - x) == 1 && abs(y0 - y) == 1) && x1 in 0 until W && y1 in 0 until H) { val q = y1 * W + x1; if (id[q].toInt() == on) px[q] = ink(x1, y1) }
            x0 = x1; y0 = y1; x1 = x; y1 = y }
    }
    // A closed curve through a few points. A corner is a point it goes straight into and out of.
    private val knots = FloatArray(12 * 2); private val sharp = BooleanArray(12); private var knot = 0; private val curve = FloatArray(12 * 6 * 2)
    private fun add(x: Float, y: Float, corner: Boolean) { knots[knot * 2] = x; knots[knot * 2 + 1] = y; sharp[knot++] = corner }
    /** Fills it, with tones for how far across and how far down, and forgets its points. */
    private inline fun fill(tone: (Float, Float) -> Int) {
        val n = knot; val c = curve; val p = knots; knot = 0; var l = 1e9f; var r = -1e9f; var t = 1e9f; var b = -1e9f
        for (i in 0 until n) { val a = i * 2; val d = (i + 1) % n * 2; val z = if (sharp[i]) a else (i + n - 1) % n * 2; val y = if (sharp[(i + 1) % n]) d else (i + 2) % n * 2
            for (k in 0..5) { val u = k / 6f; val q = (i * 6 + k) * 2; val vx = bent(p[z], p[a], p[d], p[y], u) + CX + .5f; val vy = bent(p[z + 1], p[a + 1], p[d + 1], p[y + 1], u) + OY; c[q] = vx; c[q + 1] = vy; l = minOf(l, vx); r = maxOf(r, vx); t = minOf(t, vy); b = maxOf(b, vy) } }
        for (y in maxOf(0, floor(t).toInt())..minOf(H - 1, floor(b).toInt())) for (x in maxOf(0, floor(l).toInt())..minOf(W - 1, floor(r).toInt())) { val qx = x + .5f; val qy = y + .5f; var inside = false; var j = n * 12 - 2
            for (i in 0 until n * 12 step 2) { if ((c[i + 1] > qy) != (c[j + 1] > qy) && qx < (c[j] - c[i]) * (qy - c[i + 1]) / (c[j + 1] - c[i + 1]) + c[i]) inside = !inside; j = i }
            if (inside) dot(x, y, tone((qx - l) / (r - l + .01f), (qy - t) / (b - t + .01f))) }
    }
    private val spine = FloatArray(20)
    /** A sleeve or a leg along the bent line a, b, c, as wide as [wide] says for 0 to 1. Tones for how far along, and how far across: -1 is the upper side. */
    private inline fun tube(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, wide: (Float) -> Float, tone: (Float, Float) -> Int) {
        val p = spine; var l = 1e9f; var r = -1e9f; var t = 1e9f; var b = -1e9f
        for (i in 0..9) { val v = i / 9f; val u = 1 - v; val x = u * u * ax + 2 * u * v * bx + v * v * cx + CX + .5f; val y = u * u * ay + 2 * u * v * by + v * v * cy + OY; p[i * 2] = x; p[i * 2 + 1] = y; l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y) }
        for (y in maxOf(0, floor(t - 5).toInt())..minOf(H - 1, floor(b + 5).toInt())) for (x in maxOf(0, floor(l - 5).toInt())..minOf(W - 1, floor(r + 5).toInt())) {
            var best = 1e9f; var at = 0f; var off = 0f
            for (i in 0..8) { val q = i * 2; val ux = p[q + 2] - p[q]; val uy = p[q + 3] - p[q + 1]; val len = maxOf(1e-6f, ux * ux + uy * uy); val qx = x + .5f - p[q]; val qy = y + .5f - p[q + 1]; val k = (qx * ux + qy * uy) / len; if (i == 8 && k > 1 || i == 0 && k * sqrt(len) < -1.5f) continue
                val z = k.coerceIn(0f, 1f); val ex = qx - ux * z; val ey = qy - uy * z; val d = ex * ex + ey * ey; if (d >= best) continue; best = d; at = (i + z) / 9; off = if (ey * ux - ex * uy < 0) -sqrt(d) else sqrt(d); if (ux < 0 || ux == 0f && uy > 0) off = -off }
            if (best > 1e8f) continue; val w = wide(at); if (best <= w * w) dot(x, y, tone(at, off / w))
        }
    }
    // An arm: shoulder, before and behind the elbow, wrist; and how far along each of them is.
    private val joints = FloatArray(8); private val marks = FloatArray(4)
    /** Puts the arm between these three points. The elbow is round, not a corner. */
    private fun lay(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) { val j = joints; j[0] = ax; j[1] = ay; j[6] = cx; j[7] = cy
        val k = minOf(.5f, 2 / maxOf(1e-6f, hypot(ax - bx, ay - by))); j[2] = mix(bx, ax, k); j[3] = mix(by, ay, k); val l = minOf(.5f, 2 / maxOf(1e-6f, hypot(cx - bx, cy - by))); j[4] = mix(bx, cx, l); j[5] = mix(by, cy, l)
        for (i in 1..3) marks[i] = marks[i - 1] + hypot(j[i * 2] - j[i * 2 - 2], j[i * 2 + 1] - j[i * 2 - 1]) }
    /** That arm, up to [end], as wide as [wide] says for a distance from the shoulder. Tones for that distance, and for how far across: -1 is the lit side. */
    private inline fun limb(end: Float, wide: (Float) -> Float, tone: (Float, Float) -> Int) {
        val j = joints; val l = minOf(j[0], j[2], minOf(j[4], j[6])); val r = maxOf(j[0], j[2], maxOf(j[4], j[6])); val t = minOf(j[1], j[3], minOf(j[5], j[7])); val b = maxOf(j[1], j[3], maxOf(j[5], j[7]))
        for (y in maxOf(0, floor(t + OY - 5).toInt())..minOf(H - 1, floor(b + OY + 5).toInt())) for (x in maxOf(0, floor(l + CX - 5).toInt())..minOf(W - 1, floor(r + CX + 5).toInt())) {
            var best = 0f; var at = 0f; var off = 0f
            for (i in 1..3) { val q = i * 2; val len = maxOf(1e-6f, marks[i] - marks[i - 1]); val ux = (j[q] - j[q - 2]) / len; val uy = (j[q + 1] - j[q - 1]) / len; val qx = x - CX - j[q - 2]; val qy = y + .5f - OY - j[q - 1]; val k = qx * ux + qy * uy; if (marks[i - 1] + k > end) continue
                val z = k.coerceIn(0f, len); val a = marks[i - 1] + z; val w = wide(a); val m = w - hypot(qx - ux * z, qy - uy * z); if (m <= best) continue; best = m; at = a; off = (qy * ux - qx * uy) / w; if (ux < 0 || ux < .2f && uy > 0) off = -off }
            if (best > 0f) dot(x, y, tone(at, off))
        }
    }
    /** The point at [v], 0 to 1, of the curve through [n] points of [p]. */
    private fun along(p: FloatArray, n: Int, v: Float) { val i = minOf(n - 2, (v * (n - 1)).toInt()); val u = v * (n - 1) - i; val a = i * 2; val b = a + 2; val z = if (i > 0) a - 2 else a; val y = if (i + 2 < n) b + 2 else b; ox = bent(p[z], p[a], p[b], p[y], u); oy = bent(p[z + 1], p[a + 1], p[b + 1], p[y + 1], u) }
    /** A point of a cloth held by the curves [p] and [q]: [u] from the one to the other, [v] along the first and [w] along the second. */
    private fun between(p: FloatArray, q: FloatArray, n: Int, u: Float, v: Float, w: Float = v) { along(p, n, v); val x = ox; val y = oy; along(q, n, w); ox = mix(x, ox, u); oy = mix(y, oy, u) }

    /** A part of the sheet, moved by [dx], [dy]; below row [from] it leans and widens more and more over [over] rows. */
    private fun stamp(i: Int, dx: Int, dy: Int, bow: Float = 0f, from: Float = 0f, over: Float = 1f, widen: Float = 0f) {
        val p = parts[i]; val x0 = p.x - mid; no++
        for (y in 0 until p.h) { val f = ((p.y + y - from) / over).coerceIn(0f, 1.2f); val m = bow * f * f; val w = 1 + widen * f; val row = y * p.w
            if (w == 1f) { val k = r(m); for (x in 0 until p.w) { val c = p.p[row + x]; if (c != 0) set(x0 + x + dx + k, p.y + y + dy, c) } }
            else for (x in floor(x0 * w + m).toInt()..ceil((x0 + p.w) * w + m).toInt()) { val u = floor((x + .5f - m) / w + .001f).toInt() - x0; if (u in 0 until p.w) { val c = p.p[row + u]; if (c != 0) set(x + dx, p.y + y + dy, c) } } }
    }
    /** Something small, a letter for each pixel. */
    private fun bits(x: Int, y: Int, rows: Array<String>) { for (v in rows.indices) { val l = rows[v]; for (u in l.indices) { val c = when (l[u]) { 'o' -> o.ink[2]; 'O' -> LIP; 't' -> o.ink[4]; 'T' -> o.ink[3]; '=' -> o.ink[0]; else -> continue }; set(x + u, y + v, c) } } }

    // ------------------------------------------------------------------------------------------ body

    private fun trim(x: Int, y: Int) = o.trim[if ((x + y) % 5 == 0) 0 else 2]
    private fun cape(s: Float) {
        val l = cape[0]; val q = cape[1]; val f = f.x; val wave = beat * TURN; val turned = abs(f) * s; val back = turned > .35f; val sag = 1 + 1.5f * s; val le = if (f < 0) 1 - .38f * turned else 1f; val ri = if (f > 0) 1 - .38f * turned else 1f; val sx = sin(l.a[4]) * .8f; val sy = cos(l.a[4])
        fun at(u: Float, v: Float) { between(l.p, q.p, l.n, u, v * le, v * ri); val k = 4 * u * (1 - u) * v * v * sag; ox += sx * k; oy += sy * k }
        // From the front its lining is seen, from the side its outside, in folds.
        open(); cloth(10, 12, { u, v -> at(u, v) }) { u, v -> if (!back) o.coat[if (abs(u - .5f) > .5f - .11f * v) (if (u < .5f) 1 else 3) else if (gold) 4 else 5] else { val w = sin(u * 13 + v * 2.4f - wave * .6f); o.coat[(if (w > .55f) 1 else if (w > -.45f) 2 else 3) + (if ((if (f < 0) u else 1 - u) < .3f) 1 else 0)] } }
        val on = no; close(o.coat[6])
        if (back) { for (u in FOLDS) thread(on, 40, { at(u, .3f + it * .7f) }) { _, _ -> o.coat[4] }; thread(on, 60, { at(.04f + it * .92f, .93f) }, ::trim) }
        for (i in 0..1) thread(on, 60, { at(if (i == 0) .09f else .91f, .12f + it * .84f) }) { _, y -> o.trim[if (y % 5 == 2) 1 else 2] }
    }
    private fun leg(i: Int, s: Float) {
        val w = side(i); val f = f.x; val g = legs[i].x; val a = g / DEG; val up = (abs(g) / 80).coerceIn(0f, 1f); val planted = 1 - ease((abs(g) - 6) / 24); val turned = abs(f) * s
        val hx = hipX + w * o.leg * (1 - turned * .75f); val hy = hipY + 1; val long = mix(o.ankle - 73, five(21f, 22.5f, 22.5f, 20f, 17f), ease(up * 1.1f)); val sx = sin(a); val sy = cos(a); val toe = turned * (e / 90).coerceIn(0f, 1f) * 2
        // The ankle: on the ground, or at the end of a leg with a bent knee.
        val raised = (lift.x / 4.5f).coerceIn(0f, 1f); val gx = w * o.leg * (1 - turned) + (if (i == 1) 1 else 3) * raised; val gy = o.ankle - air - (if (up < .3f) toe else 0f) - if (i == 1) maxOf(0f, lift.x) else 0f; val knee = five(-6f, -4f, 4f, 22f, 44f) / DEG * s * up; val b = a + w * knee; val free = planted < 1f && knee != 0f; val bx = if (free) sin(b) else sx; val by = if (free) cos(b) else sy; val half = long * .5f
        val ax = mix(hx + (sx + bx) * half, gx, planted); val ay = mix(hy + (sy + by) * half, gy, planted); val kx = if (free) hx + sx * half else (hx + ax) / 2; val ky = if (free) hy + sy * half else (hy + ay) / 2; val dark = if (i == 1 && !gold) 1 else 0
        open(); tube(hx, hy, kx, ky, ax, ay, { 2.75f }) { t, x -> o.skin[(if (t < .35f && up < .4f) 3 else 1) + (if (x > .35f) 1 else 0) + dark] }; close(o.skin[6])
        // The boot: from the front, or from the side with its toe to the front of the leg.
        val on = planted > .5f; val k = if (f != 0f) f else -w; val dx = if (on) 0f else bx; val dy = if (on) 1f else by; val fx = if (on) sign(k) else if (k < 0) -dy else dy; val fy = if (on) 0f else if (k < 0) dx else -dx
        val seen = maxOf(turned, up * .8f).coerceIn(0f, 1f); val sole = if (on) .175f * toe else -.32f; val c = cos(sole); val z = sin(sole)
        open(); for (n in 0..7) { val m = mix(FRONT[n * 2], ASIDE[n * 2], seen); val v = mix(FRONT[n * 2 + 1] + (if (n < 3) -o.boot else if (n > 4) o.boot else 0f), ASIDE[n * 2 + 1] - (if (n < 3) o.boot else 0f), seen); val m2 = m * c - v * z * .9f; val v2 = v * c + m * z * .5f; add(ax + dx * m2 + fx * v2, ay + dy * m2 + fy * v2, n == 0 || n == 7) }
        fill { u, v -> o.shoe[if (v < .28f) 3 else if (u > .2f && u < .6f) 1 else 2] }; close(o.shoe[5])
    }
    private val hem = arrayOf(FloatArray(10), FloatArray(10))
    private fun dress(s: Float) {
        val f = f.x; val turned = abs(f) * s
        for (i in 0..1) { val w = side(i); val p = hem[i]; val a = legs[i].x / DEG * w; val lifted = ease(a * DEG / 75); val ahead = ease(s * w * f); val sx = sin(a) * w; val sy = cos(a); val ux = cos(a) * w; val uy = -sin(a)
            chest(w * o.top, o.neck); p[0] = ox; p[1] = oy; chest(w * o.waist, 6f); p[2] = ox; p[3] = oy
            // Down to the hem as she stands, hanging straight in front as she swims, and drawn along by the leg that goes up.
            for (n in 0..2) { val q = n * 2; val d = if (n == 2) -flutter * .5f else 0f; val x = mix(o.hem[q], AHEAD[q] + (if (n == 2) sin(beat * TURN) * .6f else 0f), ahead); val y = mix(o.hem[q + 1], AHEAD[q + 1], ahead)
                p[q + 4] = hipX + mix(w * x, sx * LIFTED[q] + ux * (LIFTED[q + 1] + d), lifted); p[q + 5] = hipY + mix(y, 1 + sy * LIFTED[q] + uy * (LIFTED[q + 1] + d), lifted) } }
        val sag = mix(1.2f, 2.6f, turned); val ph = if (f < 0) 1f else 2.4f
        fun at(u: Float, v: Float) { between(hem[0], hem[1], 5, u, v); oy += 4 * u * (1 - u) * v * v * v * sag }
        open(); cloth(10, 12, { u, v -> at(u, v) }) { u, v -> val a = abs(u * 2 - 1); o.dress[minOf(4, (if (a >= .9f) 3 else if (a >= .68f) 2 else if (a >= .42f) 1 else 0) + (if (v < .12f) 1 else 0) + (if (u > .72f) 1 else 0) + (if (turned > .4f && v > .45f && sin(u * 15 + ph) < -.5f) 1 else 0))] }
        // No line where it goes on under the cape.
        val on = no; close(o.dress[6]) { x, y -> val qx = x - chestX; val qy = y + .5f - chestY; qy * lc - qx * ls < 9 && abs(qx * lc + qy * ls) < 7 }
        val pleats = if (turned > .4f) PLEATS_SWIM else PLEATS; for (n in pleats.indices) { val from = if (n == 3 || n == 0 && turned <= .4f) .74f else .55f; thread(on, 40, { at(pleats[n], from + it * (.95f - from)) }) { _, _ -> o.dress[4] } }
        if (!gold) { val c = parts[CORSET]; no++; for (y in 0 until c.h) for (x in 0 until c.w) { val k = c.p[y * c.w + x]; if (k != 0) { chest((c.x - mid + x).toFloat(), c.y + y - 57f); set(r(ox), r(oy), k) } } }
    }
    private val outer = FloatArray(6); private val inner = FloatArray(6)
    /** The short front of the cape. */
    private fun flaps(s: Float) {
        val f = f.x; val turned = abs(f) * s
        for (i in 0..1) { val w = side(i); val near = w * f < 0; val blow = (-f * s * 5 + sin(beat * TURN + i) * s) * (if (near) 1.2f else .5f); val narrow = 1 - turned * (if (near) .5f else .22f); val short = 1 - turned * (if (near) .3f else .12f)
            for (n in 0..5) { val y = o.flap[n * 2 + 1] - 57; val v = y / 15; chest(w * o.flap[n * 2] * narrow + blow * v * v, y * short); val p = if (n < 3) outer else inner; val q = (if (n < 3) n else 5 - n) * 2; p[q] = ox; p[q + 1] = oy }
            open(); cloth(5, 8, { u, v -> between(outer, inner, 3, u, v) }) { u, v -> o.coat[(if (i == 1) (if (u > .55f) 2 else if (u > .2f) 3 else 4) else if (u < .28f) 2 else if (u < .5f && v > .3f) 1 else if (u < .8f) 2 else 3) + (if (gold) 0 else 1)] }
            val on = no; close(o.coat[6]); thread(on, 40, { between(outer, inner, 3, .84f, it * .9f) }, ::trim); thread(on, 40, { between(outer, inner, 3, .1f + it * .74f, .9f) }, ::trim) }
    }
    /** Something that lies on her shoulders: slanted in both directions, so that it stays whole. With [over], 0 or 1, only where it covers the shoulder of that raised arm; [both] when the other one is up as well. */
    private fun shoulders(i: Int, over: Int = -1, both: Boolean = false) { val c = parts[i]; val k = tan(la.coerceIn(-.62f, .62f)); val y0 = r(chestY); no++
        for (y in 0 until c.h) { val v = c.y + y - 57; val slide = r(chestX - v * k * .8f); for (x in 0 until c.w) { val d = c.p[y * c.w + x]; if (d == 0) continue; val u = c.x - mid + x; val drop = r(u * k * .32f); if (over >= 0 && !tucks(u + slide, y0 + v + drop, over, both)) continue
            set(u + slide, y0 + v + drop, d); if (y < c.h - 1 && (r((u + 1) * k * .32f) > drop || r((u - 1) * k * .32f) > drop)) set(u + slide, y0 + v + drop + 1, d) } } }
    private fun collar(over: Int = -1, both: Boolean = false) { shoulders(o.collarPart, over, both); if (gold) shoulders(TIE, over, both) }
    /** Whether [x], [y] is on an arm, and near enough to the shoulder of arm [i] for the short cape to lie over it. */
    private fun tucks(x: Int, y: Int, i: Int, both: Boolean): Boolean { val u = x + CX; val v = y + OY; if (u !in 0 until W || v !in 0 until H) return false; val n = id[v * W + u].toInt(); if (n == 0) return false; val a = arms[0]; val b = arms[1]
        if (n != a.skin && n != a.palm && n != a.sleeve && n != b.skin && n != b.palm && n != b.sleeve) return false; if (both) return x * side(i) > 4; val q = arms[i]; val at = q.a1.x / DEG; return (x - q.shX) * sin(at) + (y - q.shY) * cos(at) < 4 }

    /** Skin from shoulder to fingertips in one piece, bent at the elbow and narrow at the wrist; then the sleeve over it. [last]: the other arm is drawn already. */
    private fun arm(i: Int, s: Float, last: Boolean) {
        val w = side(i); val q = arms[i]; val p = arms[1 - i]; val far = w * f.x > 0 && abs(f.x) * s > .4f; val dark = if (far) 1 else 0; val l1 = maxOf(1f, q.l1.x); val l2 = maxOf(1f, q.l2.x); val all = l1 + l2
        // Side by side the hand behind ends where the one in front is, or their lines would tangle.
        q.atX = q.wrX; q.atY = q.wrY; var hidden = false
        if (far && q.kind == FLAT && p.kind == FLAT && level) { val x = p.wrX + if (dirY < 0) face else 0f; val y = p.wrY + if (dirY < 0) 2f else if (dirY > 0) -2.2f else -1.8f; if (hypot(x - q.wrX, y - q.wrY) < 9) { q.atX = x; q.atY = y; hidden = true } }
        if (hidden) lay(q.shX, q.shY, mix(q.shX, q.atX, .45f), mix(q.shY, q.atY, .45f), q.atX, q.atY) else lay(q.shX, q.shY, q.elX, q.elY, q.wrX, q.wrY)
        val big = ((all - 9) / 12).coerceIn(0f, 1f); val end = if (q.cut.x < 1) q.cut.x * l1 else l1 + (q.cut.x - 1) * l2
        fun thick(a: Float): Float { if (a < l1) return mix(2.9f, 3.3f, big); val u = ((a - l1) / l2).coerceIn(0f, 1f); return mix(mix(2.9f, 3.25f, big), 2.6f, u * u) }
        open(); limb(1e9f, { thick(it) }) { a, x -> o.skin[(if (a < end + 2.2f) 3 else if (x > .35f) 2 else 1) + dark] }; q.skin = no; close(o.skin[6]); hand(i, el(q), dark, hidden, last); q.palm = no
        // The sleeve hangs loose and opens at its end.
        val cuff = o.cuff; val loose = if (gold) .35f else .45f; open()
        limb(end, { thick(minOf(it, all)) + loose + if (end - it < 3) .55f * (1 - (end - it) / 3) else 0f }) { a, x ->
            if (cuff != null && a > end - 2.6f) cuff[(if (a > end - 1.4f) 0 else 1) + dark + (if (x > .3f) 1 else 0)]
            else o.sleeve[minOf(5, dark + (if (gold) (if (x < .05f) 0 else if (x < .55f) 1 else 2) + (if (a > end - 1.6f) 1 else 0) else if (x < -.3f) 1 else if (x < .3f) 2 else 3) + (if (all > 14 && x > -.2f && abs(a - l1 + 1 - x * 1.2f) < .6f) 2 else 0))] }
        close(o.sleeve[6]); q.sleeve = no
    }
    /** How far up a hand points, in degrees. */
    private fun el(q: Arm) = -asin(q.dirY.coerceIn(-1f, 1f)) * DEG
    /** The hand of arm [i] at the angle [el]. Of a [hidden] one at most the thumb's side shows; two that are together, up or down, are one picture, drawn with the [last]. */
    private fun hand(i: Int, el: Float, dark: Int, hidden: Boolean, last: Boolean) {
        val q = arms[i]; val p = arms[1 - i]; val w = side(i); val k = r(el / 40); val steep = abs(k) == 2; var x = q.atX; var y = q.atY; var left = if (steep || q.kind == FIST) w < 0 else q.dirX < 0; val h: Hands
        if (q.kind == FIST) h = if (k > 0) Hands.FLAT_UP else Hands.FIST
        else if (q.kind == FINGER) h = if (k == 2 || el > 40) Hands.POINT_UP else if (k == -2 || el < -40) Hands.POINT_DOWN else Hands.POINT
        else if (steep && p.kind == FLAT && hypot(q.wrX - p.wrX, q.wrY - p.wrY) < 8) { if (!last) return; h = if (k > 0) Hands.JOINED_UP else Hands.JOINED_DOWN; x = (x + p.wrX) / 2; y = (y + p.wrY) / 2; left = false }
        else h = when (k) { 2 -> Hands.FLAT_UP; 1 -> Hands.RISE; 0 -> Hands.FLAT; -1 -> Hands.DIVE; else -> Hands.FLAT_DOWN }
        if (hidden && h != Hands.RISE) return; val x0 = r(x); val y0 = r(y - .5f) - floor(h.y).toInt(); no++
        for (v in h.rows.indices) { val row = h.rows[v]; for (u in row.indices) { val c = when (row[u]) { '#' -> 6; 'c' -> 4; 'a' -> 1 + dark; 'b' -> 2 + dark; else -> continue }; set(if (left) x0 + ceil(h.x).toInt() - 1 - u else x0 + u - floor(h.x).toInt(), y0 + v, o.skin[c]) } }
    }

    // ------------------------------------------------------------------------------------------ head

    private enum class Eyes { OPEN, SHUT, JOY, TIGHT }
    private fun eyes() = if (go || wind) Eyes.TIGHT else if (bliss > 0f || mode == M.CHEER) Eyes.JOY else if (shut > 0f) Eyes.SHUT else Eyes.OPEN
    /** The column that is [k] outwards from the inner side of eye [i]. */
    private fun out(i: Int, k: Int) = if (gold) (if (i == 1) 5 + k else -5 - k) else (if (i == 1) 7 + k else -7 - k)
    private fun face(dx: Int, dy: Int) {
        val eyes = eyes(); val y = dy + if (gold) 0 else -1; val pt = mode == M.POINT; val lx = if (pt) toX else 0; val ly = if (pt) (if (toY > 0) 2 else toY) else 0; val ink = o.ink; val n0 = if (gold) -1 else -2
        stamp(o.blushPart, dx, dy); no++
        for (i in 0..1) when (eyes) {
            Eyes.OPEN -> if (gold) for (k in 0..5) for (u in 0..1) set((if (i == 1) 5 else -6) + u + dx + lx, 38 + k + dy + ly, ink[if (k < 3) 0 else 1]) else for (k in 0..6) for (u in -1..1) set((if (i == 1) 7 else -7) + u + dx + lx, 37 + k + dy + ly, ink[if (k < 3) 0 else 1])
            Eyes.SHUT -> for (k in n0..2) set(out(i, k) + dx, (if (k == n0 || k == 2) 42 else 43) + y, ink[0])
            Eyes.JOY -> for (k in n0..2) { val end = k == n0 || k == 2; set(out(i, k) + dx, 41 + y, ink[if (end) 1 else 0]); if (end) set(out(i, k) + dx, 42 + y, ink[0]) }
            // Straight up they come a little closer.
            Eyes.TIGHT -> { val near = if (go && !level && dirY < 0) 1 else 0; if (i == 1) bits(dx + 4 - near, 38 + y, TIGHT_R) else bits(dx - 7 + near, 38 + y, TIGHT_L) }
        }
        val x = dx - 2 + if (turn.x < 0) 0 else 1
        if (mode == M.SWIM && !wind && power > 0f) { if (song % .5f < .36f) bits(x, 44 + y, SING) else bits(x, 45 + y, HALF) }
        else if (go || wind) bits(dx - 1, 47 + y, SMALL) else if (bliss > 0f) bits(dx - 2, 46 + y, CONTENT) else if (mode == M.CHEER) bits(dx - 2, 46 + y, LAUGH) else if (pt && toY < 0) bits(dx - 1, 45 + y, OH) else if (pt && toX != 0) (if (turn.x > 0) bits(dx - 1, 46 + y, SMIRK_R) else bits(dx - 2, 46 + y, SMIRK_L)) else bits(dx - 1, 47 + y, SMALL)
    }

    /** Whether ribbon [i] is on its way across the head: then it goes behind it. */
    private fun crosses(i: Int): Boolean { val p = ribbons[i].p; val w = side(i); return (p[0] - p[6]) * w > 2.5f || (p[0] - p[10]) * w > 5f }
    private fun ribbon(i: Int) {
        val c = ribbons[i]; val p = c.p; val n = c.n; val w0 = if (gold) 1.7f else 2f; val w1 = if (gold) 2.9f else 3.15f; val notch = if (gold) 2.4f else 2.3f; var l = 1e9f; var r = -1e9f; var t = 1e9f; var b = -1e9f
        for (k in 0 until n) { l = minOf(l, p[k * 2]); r = maxOf(r, p[k * 2]); t = minOf(t, p[k * 2 + 1]); b = maxOf(b, p[k * 2 + 1]) }; open()
        for (y in maxOf(0, floor(t + OY - w1 - 1).toInt())..minOf(H - 1, floor(b + OY + w1 + 1).toInt())) for (x in maxOf(0, floor(l + CX - w1 - 1).toInt())..minOf(W - 1, floor(r + CX + w1 + 2).toInt())) {
            var best = 1e9f; var at = 0f; var off = 0f
            for (k in 1 until n) { val q = k * 2; val len = c.len[k - 1]; val ux = (p[q] - p[q - 2]) / len; val uy = (p[q + 1] - p[q - 1]) / len; val qx = x - p[q - 2] - CX; val qy = y + .5f - p[q - 1] - OY; val a = qx * ux + qy * uy; if (a > len && k == n - 1) continue; val z = a.coerceIn(0f, len); val ex = qx - ux * z; val ey = qy - uy * z; val d = ex * ex + ey * ey
                if (d < best) { val v = k - 1 + z / len; val wide = mix(w0, w1, v / (n - 1)); val o = (qy * ux - qx * uy) / wide; if (d > wide * wide || k == n - 1 && len - z < notch * (1 - abs(o))) continue; best = d; at = v; off = o } }
            if (best > 1e8f) continue; val k = minOf(n - 2, at.toInt()) * 2; val bend = p[k + 2] - p[k]; val lit = if (i == 1) off else -off; val turned = if (abs(bend) > 2.6f && off * bend < 0) 1 else 0
            dot(x, y, silk[if (gold) ((if (lit > .25f) 1 else if (lit > -.3f) 2 else 3) + (if (at < 1f) 2 else if (at > 5.6f && at < 6.3f) 1 else 0) - turned).coerceIn(0, 5) else ((if (lit > .3f) 0 else if (lit > -.35f) 1 else 2) + (if (at < .9f) 3 else if (at < 1.7f || at > 5.5f && at < 6.2f && abs(off) < .5f) 1 else 0) - turned).coerceIn(0, 4)])
        }
        close(silk[6])
    }
    /** A lobe of the plait: an ellipse of [a] across and [b] along the direction [ux], [uy]. */
    private fun lobe(x0: Float, cy: Float, a: Float, b: Float, ux: Float, uy: Float) { val cx = x0 + .5f
        fun d(x: Float, y: Float): Float { val qx = x - cx; val qy = y - cy; val m = (qy * ux - qx * uy) / a; val n = (qx * ux + qy * uy) / b; return m * m + n * n }
        for (y in floor(cy - a - 1).toInt()..floor(cy + a + 1).toInt()) for (x in floor(cx - a - 1).toInt()..floor(cx + a + 1).toInt()) { val mx = x + .5f; val my = y + .5f; if (d(mx, my) > 1f) continue; val rim = d(mx + 1, my) > 1f || d(mx - 1, my) > 1f || d(mx, my + 1) > 1f || d(mx, my - 1) > 1f; val s = (mx - cx) * .5f + (my - cy) * .9f; set(x, y, hair[if (rim) (if (s < -.6f) 5 else 6) else if (s < -.5f) 1 else if (s < .7f) 2 else 4]) } }
    private fun plait() { val c = braid; val p = c.p; no++
        for (k in 9 downTo 0) { val v = k * (c.n - 1f) / 9; val i = minOf(c.n - 2, v.toInt()); val x = mix(p[i * 2], p[i * 2 + 2], v - i); val y = mix(p[i * 2 + 1], p[i * 2 + 3], v - i); val ux = sin(c.a[i]); val uy = cos(c.a[i]); if (k == 9) { lobe(x + ux * 1.4f, y + uy * 1.4f, 1.9f, 3f, ux, uy); continue }
            val z = if (k % 2 == 0) 1f else -1f; val big = if (k < 7) 1f else .88f; val ca = cos(.42f); val sa = sin(.42f) * z; lobe(x - uy * z * .95f, y + ux * z * .95f, 2.7f * big, 2.15f * big, ux * ca - uy * sa, uy * ca + ux * sa) } }
    private fun cord() { val c = tassel; val p = c.p; val g = o.trim; no++
        for (i in 0..1) for (k in 0..4) { val x = floor(mix(p[i * 2], p[i * 2 + 2], k / 4f) + .5f).toInt(); val y = floor(mix(p[i * 2 + 1], p[i * 2 + 3], k / 4f)).toInt(); set(x, y, g[2]); set(x + 1, y, g[4]) }
        open(); for (k in 0..8) { val v = 2 + k / 4f; val i = minOf(c.n - 2, v.toInt()); val w = 1.2f + k * .24f; val x0 = mix(p[i * 2], p[i * 2 + 2], v - i) + CX + .5f; val y0 = mix(p[i * 2 + 1], p[i * 2 + 3], v - i) + OY
            for (y in maxOf(0, floor(y0 - w).toInt())..minOf(H - 1, floor(y0 + w).toInt())) for (x in maxOf(0, floor(x0 - w).toInt())..minOf(W - 1, floor(x0 + w).toInt())) if (hypot(x + .5f - x0, y + .5f - y0) <= w) dot(x, y, g[if (x + .5f < x0) 1 else 2]) }
        close(g[4]) }
    /** The tall hat, its point drawn aside, and with [on] what lies on it: then it is only drawn over that shape. */
    private fun hat(i: Int, dx: Int, dy: Int, on: Int) { val p = parts[i]; no++
        for (y in 0 until p.h) { val f = ((28f - p.y - y) / 26).coerceIn(0f, 1.2f); val m = r(tilt.x * f * f); for (x in 0 until p.w) { val c = p.p[y * p.w + x]; if (c == 0) continue; val u = p.x - mid + x + dx + m; val v = p.y + y + dy; if (on == 0) set(u, v, c) else over(u, v, c, on, on) } } }
    private fun over(x: Int, y: Int, c: Int, from: Int, to: Int) { val u = x + CX; val v = y + OY; if (u !in 0 until W || v !in 0 until H) return; val q = v * W + u; if (id[q] in from..to && px[q] != o.edge) px[q] = c }
    /** How much lower the wide hat is in column [x] of the parts: its brim is one bent plate. */
    private fun bend(x: Int): Int { val u = (x - 39) / 34f; return r(roll.x * u + flap.x * u * u) }
    private fun worn(i: Int, dx: Int, dy: Int, on: Int = 0) { val p = parts[i]; no++
        for (sx in 0 until p.w) { val x = p.x + sx; val b = bend(x) + if (i == CROWN && x > 52) r(curl.x * (x - 52) / 12) else 0
            for (sy in 0 until p.h) { val c = p.p[sy * p.w + sx]; if (c == 0) continue; val y = p.y + sy + b; val f = (22 - y) / 22f; val u = x - mid + dx + if (f > 0) r(tilt.x * f * f) else 0; if (on == 0) set(u, y + dy, c) else over(u, y + dy, c, on, no) } } }
    private fun drops(from: Int, to: Int, dx: Int, dy: Int) { val p = parts[DROP]; no++; for (i in from until to) { val x = HANGS[i]; val y = ROWS[i] + bend(x) + dy; for (sy in 0 until p.h) { val u = x - 1 - mid + r(dropX[i].x * sy / 6) + dx; for (sx in 0 until p.w) { val c = p.p[sy * p.w + sx]; if (c != 0) set(u + sx, y + sy, c) } } } }

    private fun water() { val b = bubbles; no++
        for (k in b.indices step 5) { val l = b[k + 4]; if (l <= 0f) continue; val x = r(b[k]); val y = r(b[k + 1])
            if (l < .25f) set(x, y, WATER) else if (k % 3 != 0 && l > .5f) { for (n in 1..2) { set(x + n, y, WATER); set(x + n, y + 3, WATER); set(x, y + n, WATER); set(x + 3, y + n, WATER) }; set(x + 1, y + 1, FOAM) } else { set(x, y, FOAM); set(x + 1, y, WATER); set(x, y + 1, WATER); set(x + 1, y + 1, WATER) } }
    }
    /** The fish is drawn last: a wide hat would hide it. */
    private fun fish() {
        val far = ahead.x; if (!fishing || far > 40) return; val l = maxOf(.1f, hypot(headingX, headingY)); val ax = headingX / l; val ay = headingY / l; val x0 = tipX + ax * (far - 1); val y0 = minOf(82f, tipY) + ay * (far - 1) + sin(t * 4.3f) * 1.3f; val wag = sin(t * 17) * 1.5f
        open(); for (n in TAIL.indices step 2) { val v = TAIL[n + 1] + if (n == 0) 0f else if (n == 4) wag * .7f else wag; add(x0 + ax * TAIL[n] - ay * v, y0 + ay * TAIL[n] + ax * v, n == 2 || n == 6) }; fill { _, _ -> WATER }
        for (n in FISH.indices step 2) add(x0 + ax * FISH[n] - ay * FISH[n + 1], y0 + ay * FISH[n] + ax * FISH[n + 1], false); fill { _, v -> if (v < .55f) SCALES else BELLY }; close(FIN)
        no++; set(r(x0 + ax * 8 + ay * .5f), floor(y0 + ay * 8 - ax * .5f).toInt(), EYE)
    }

    /** Draws her as she is now. [rim] is a line around her, for dark keyboards; 0 for none. */
    fun compose(rim: Int) {
        px.fill(0); id.fill(0); no = 0; val tr = turn.x; val s = s.x.coerceIn(0f, 1f); val f = f.x; val turned = abs(f) * s; val hx = r(headX + tr * 1.1f); val hy = r(headY + nod.x * .8f); val far = if (tr > .4f) 1 else if (tr < -.4f) 0 else -1; val closer = r(abs(tr) * 1.8f); val near = if (f < 0) 1 else 0
        /** Arms in front of the head; and in front of her, but behind the short cape. */ val high = s > .4f && e > 28 || mode == M.CHEER || aim.x > .3f && toY < 0; val under = s > .3f && turned <= .4f && !high; val praying = wind || clasp.x >= .3f; val left = far == 0 || crosses(0) || !gold && far < 0; val right = far == 1 || crosses(1) || !gold && far < 0
        water(); if (gold) cord(); for (i in 0..1) if (if (i == 0) left else right) { ribbon(i); if (gold) stamp(BOW + i, hx + if (i == 0) closer else -closer, hy) }
        val hat = r(headX + tr * 1.3f); if (!gold) worn(UNDER, hat, hy); stamp(if (gold) BACK_HAIR else BACK_HAIR_S, r(hx - tr * .7f), hy, -f * s * five(6f, 6f, 6f, 4f, 1f) + s * sin(beat * TURN - 1) * 1.1f, 34f, 18f, s * .06f)
        cape(s); val up = if (abs(legs[0].x) > abs(legs[1].x)) 0 else 1; leg(up, s); leg(1 - up, s); dress(s)
        val sideways = turned > .4f && !high; if (sideways) arm(1 - near, s, false); flaps(s); if (sideways) arm(near, s, true); if (under) both(0, s); collar(); val front = !sideways && !under && !high; if (front && !praying) { both(0, s); if (aim.x > .3f) for (i in 0..1) collar(i, true) }
        if (!gold) { if (!left) ribbon(0); if (!right) ribbon(1); drops(HANGS_FRONT, HANGS.size, hat, hy); for (i in 0..1) stamp(RING + i, r(headX + tr * .8f), hy, ring.x, 41f, 12f) }
        stamp(o.facePart, r(headX + tr * 1.9f), hy); face(r(headX + tr * 3.8f), hy + r(nod.x * .9f)); stamp(o.fringePart, r(headX + tr * 2.7f), hy)
        if (gold) { hat(HAT, hx, hy, 0); hat(PANEL, r(headX + tr * 3.5f), hy, no); stamp(BAND, hx, hy); plait(); for (i in 0..1) if (i != far) { if (!(if (i == 0) left else right)) ribbon(i); stamp(BOW + i, hx + if (i == 0) closer else -closer, hy) } }
        else { worn(CROWN, hat, hy); val on = no; worn(BRIM, hat, hy); worn(BEADS, r(headX + tr * 2.7f), hy, on); drops(0, HANGS_FRONT, hat, hy) }
        if (front && praying) both(0, s); if (high) { both(1 - near, s); if (turned > .4f) collar(near) else for (i in 0..1) collar(i, true) }
        fish()
        if (rim != 0) for (y in 0 until H) for (x in 0 until W) { val q = y * W + x; if (px[q] == 0 && (x > 0 && solid(px[q - 1], rim) || x < W - 1 && solid(px[q + 1], rim) || y > 0 && solid(px[q - W], rim) || y < H - 1 && solid(px[q + W], rim))) px[q] = rim }
    }
    private fun both(i: Int, s: Float) { arm(i, s, false); arm(1 - i, s, true) }
    private fun solid(c: Int, rim: Int) = c != 0 && c != rim

    init { advance(1 / 60f) }

    /** What the two of them wear, and where: colours from light to dark, the last one for lines, and points on the one side, from the middle of the chest or the hip. */
    private class Outfit(/** The line around her hat. */ val edge: Int, val coat: IntArray, val dress: IntArray, val sleeve: IntArray, val cuff: IntArray?, val trim: IntArray, val skin: IntArray, val shoe: IntArray, val ink: IntArray,
        val cape: FloatArray, val ribbon: FloatArray, val flap: FloatArray, val hem: FloatArray, /** Where the dress begins, and how wide it is there and at the waist. */ val neck: Float, val top: Float, val waist: Float,
        /** Of a leg from the middle, half a boot's width, and the row of the ankle. */ val leg: Float, val boot: Float, val ankle: Float, val collarPart: Int, val facePart: Int, val blushPart: Int, val fringePart: Int) {
        companion object {
            private fun tones(vararg c: Int) = IntArray(c.size) { c[it] or (0xFF shl 24) }
            private val LINEN = tones(0xfffefa, 0xfbf5ea, 0xefe5da, 0xdccfc8, 0xbfb0b2, 0x94868f, 0x4a3f55); private val GILT = tones(0xf3dba0, 0xd6b67e, 0xb39263, 0x86694f, 0x3a2b34); private val NIGHT = tones(0xa3b8e0, 0x7b92c4, 0x5a70a6, 0x4b5e94, 0x3d4d80, 0x2d3561, 0x1f1d40)
            val GOLD = Outfit(0xFF211E4B.toInt(), tones(0x8fa8e6, 0x6c88d0, 0x5170ba, 0x4260a6, 0x354d8c, 0x2a3a70, 0x1d1f48), LINEN, LINEN, null, tones(0xfff0b8, 0xf7d987, 0xe0b45a, 0xb98a3f, 0x86602e), tones(0xfff7ee, 0xffeddd, 0xfee0cb, 0xf9c9b0, 0xeaa88f, 0xb9775f, 0x7b4a42), tones(0x9c8982, 0x7a6761, 0x5c4b49, 0x463839, 0x33282c, 0x221a20),
                tones(0x2a2230, 0x463a4e, 0x96605a, 0xc9525f, 0xf0918f), floatArrayOf(-11.9f, 53f, -14.7f, 58f, -18.1f, 63.6f, -21.1f, 69f, -23f, 73.6f, -22.4f, 78.4f),
                floatArrayOf(-15.9f, 33f, -17.1f, 37.2f, -19.3f, 41.2f, -22.1f, 44.8f, -24.5f, 48.8f, -25.9f, 53.2f, -26.1f, 57.8f, -25.3f, 62.2f), floatArrayOf(10.1f, 58.4f, 11.9f, 64f, 12.9f, 70.2f, 7.7f, 71.2f, 3.7f, 65.4f, 2f, 58f), floatArrayOf(8.1f, -3.4f, 12.6f, 2f, 10.4f, 5f), 0f, 3.5f, 4.9f, 5f, 3.2f, 80f, 8, 15, 16, 17)
            val SILVER = Outfit(0xFF1F1E42.toInt(), NIGHT, tones(0xfffef6, 0xf8f4e8, 0xe8e3d6, 0xd2ccc1, 0xb3aca6, 0x8b8384, 0x4d434f), NIGHT, GILT, GILT, tones(0xfff8ec, 0xffeedb, 0xfde2ca, 0xf6caae, 0xe2a48c, 0xb07566, 0x6b3f42), tones(0xa3938c, 0x85766f, 0x6b5d59, 0x514543, 0x3b2f33, 0x231a22),
                tones(0x241a24, 0x4a2f36, 0xa5705f, 0xc9525f, 0xf0918f), floatArrayOf(-12.5f, 54f, -15.1f, 58.4f, -19f, 63.4f, -22.4f, 69f, -24.8f, 74.6f, -23.8f, 79.6f),
                floatArrayOf(-19.9f, 38f, -22.5f, 42.2f, -24.9f, 46.2f, -26.9f, 50.2f, -28.3f, 54.2f, -29.1f, 58.2f, -29.3f, 62f, -29.1f, 65.8f), floatArrayOf(13.9f, 57f, 14.3f, 66f, 14.5f, 73f, 8.9f, 74f, 4.4f, 66f, 2.7f, 57f), floatArrayOf(8f, -2f, 15.2f, 2.8f, 12.4f, 6.4f), 3f, 3f, 4.4f, 5.6f, 3.5f, 81.4f, 12, 18, 19, 20)
        }
    }

    /**
     * Her arms: the shoulder's place beside the middle of the chest, upper arm and forearm with an angle and a length each, the angle of the hand, and the
     * end of the sleeve: 1 at the elbow, 2 at the wrist. 0 hangs down, what is positive goes outwards, or to where she swims.
     */
    private enum class Pose(val x: Float, val y: Float, val a1: Float, val l1: Float, val a2: Float, val l2: Float, val a3: Float, val cut: Float) {
        REST(9.6f, 2.6f, 38f, 4.4f, 28f, 4.2f, 24f, 1.9f), PRAY(8.4f, 3f, 18f, 8.2f, -100f, 7.6f, -176f, 1.7f), CHEER(10f, 2f, 143f, 10f, 164f, 9.4f, 170f, 1f),
        AHEAD(2.5f, 2.8f, 86f, 9f, 93f, 11.4f, 92f, 1f), AHEAD_FAR(4f, .4f, 88f, 8.4f, 93f, 10.9f, 92f, 1f), RISE(2f, 3.2f, 118f, 10.5f, 125f, 14.5f, 127f, .85f), RISE_FAR(7.6f, 4.8f, 124f, 8.5f, 130f, 13f, 129f, .85f), DIVE(2f, 3f, 50f, 9.5f, 59f, 13f, 56f, .9f), DIVE_FAR(8f, .4f, 38f, 8f, 47f, 12f, 50f, .9f),
        UP(9.4f, 0f, 170.5f, 17.6f, 215f, 16.2f, 180f, .56f), DOWN(8.6f, 2.6f, -8f, 6.6f, -37f, 7.4f, -5f, 1f), SIDE(9f, 3.4f, 76f, 7.4f, 103f, 8f, 92f, 1.45f), ABOVE(10f, 1f, 148f, 11f, 168f, 10.5f, 178f, 1.05f), BELOW(9.6f, 2.6f, 46f, 7f, 36f, 7f, 20f, 1.6f)
    }

    /** Her hands, for the right side; the left is their mirror image. '#' is the line, a and b are skin in light and shade, c is the line between fingers. The middle of the wrist is at [x], [y]. */
    private enum class Hands(val x: Float, val y: Float, vararg val rows: String) {
        FLAT(-.5f, 4.5f,
            "...##......",
            "..#aa#.....",
            "###aa#####.",
            "aaaaaaaaaa#",
            "aaaaaaacca#",
            "aaaaaaaaaa#",
            "aabbbaaaa#.",
            "##bbbbbb#..",
            "..######..."),
        RISE(1f, 6.9f,
            "........###.",
            "..##..##aaa#",
            ".#aa##aaaaa#",
            ".#aaaaaaaaa#",
            "..#aaaaaaa#.",
            ".#aaaaaaa#..",
            "#aaaaaab#...",
            "aaaaabb#....",
            "aaabb##....."),
        FLAT_UP(4.5f, 8f,
            "...###..",
            "..#aaa#.",
            "..#aca#.",
            ".##aca#.",
            "#a#aca#.",
            "#aaaaaa#",
            ".#aaaaa#",
            "..#aaab#",
            "..#aaab#"),
        DIVE(0f, 4.4f,
            "....##.....",
            "...#aa#....",
            "##.#aa#....",
            "aa##aaa##..",
            "aaaaaaaaa#.",
            "aaaaaaaaaa#",
            "#baaaaacca#",
            ".##baaaaaa#",
            "...##bbaa#.",
            ".....####.."),
        FLAT_DOWN(4.5f, 0f,
            "..#aaab#",
            "..#aaab#",
            ".#aaaaa#",
            "#aaaaaa#",
            "#a#aca#.",
            ".##aca#.",
            "..#aca#.",
            "..#aaa#.",
            "...###.."),
        POINT(-.5f, 4f,
            "..###......",
            "##aaa#####.",
            "aaaaaaaaaa#",
            "aaaaaaaaaa#",
            "aaaaaa####.",
            "aaaacc#....",
            "abbbb#.....",
            "#####......"),
        POINT_UP(3.5f, 9f,
            "..##....",
            ".#aa#...",
            ".#aa#...",
            ".#aa#...",
            ".#aa###.",
            "#aaacaa#",
            "#aaacaa#",
            "#aaaaab#",
            ".#aaab#.",
            ".#aaab#."),
        POINT_DOWN(3.5f, 0f,
            ".#aaab#.",
            ".#aaab#.",
            "#aaaaab#",
            "#aaacaa#",
            "#aaacaa#",
            ".#aa###.",
            ".#aa#...",
            ".#aa#...",
            ".#aa#...",
            "..##...."),
        FIST(2.5f, 0f,
            ".aaaa.",
            "#aaaa#",
            "#aaaab#",
            "#aacab#",
            ".#acb#.",
            "..###.."),
        JOINED_UP(5.5f, 9f,
            "...##.##...",
            "..#aa#aa#..",
            "..#aa#aa#..",
            ".#aca#aca#.",
            ".#aca#aca#.",
            ".#aca#aca#.",
            "#aaaa#aaaa#",
            "#aaaa#aaaa#",
            "#aaab#baaa#",
            "aaab#.#baaa",
            "aab#...#baa"),
        JOINED_DOWN(5.5f, 1f,
            "aaa#...#aaa",
            "#aaa#.#aaa#",
            "#aaaa#aaaa#",
            ".#aaa#aaa#.",
            ".#aaa#aaa#.",
            ".#aaa#aaa#.",
            "..#ac#ca#..",
            "..#ac#ca#..",
            "...#a#a#...",
            "....###....")
    }

    companion object {
        /** The picture; column [CX] is her middle, and the parts begin in row [OY]. */
        const val W = 161; const val H = 136; const val CX = 80; const val OY = 40
        /** How far she reaches to either side, and with the fish. */
        const val REACH = 50f; const val FISH_REACH = 66f
        /** Seconds with her hands together before she goes, and seconds she stays stretched out when the finger is gone. */
        private const val WIND = .2f; private const val HOLD = .3f; private const val BEND = .55f; private const val NONE = 1 shl 20; private const val DEG = 57.29578f; private const val TURN = (2 * PI).toFloat()
        /** What a hand does: both flat, one finger out, or nothing. */
        private const val FLAT = 0; private const val FINGER = 1; private const val FIST = 2
        private const val SLANT = .70710677f; private val EIGHTHS = floatArrayOf(1f, SLANT, 0f, -SLANT, -1f, -SLANT, 0f, SLANT)
        private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
        private fun ease(v: Float): Float { val t = v.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
        private fun r(v: Float) = floor(v + .5f).toInt()
        private fun side(i: Int) = if (i == 0) -1f else 1f
        /** A smooth curve from [a] to [b], coming from [z] and going on to [y]. */
        private fun bent(z: Float, a: Float, b: Float, y: Float, u: Float) = .5f * (2 * a + (b - z) * u + (2 * z - 5 * a + 4 * b - y) * u * u + (3 * a - z - 3 * b + y) * u * u * u)

        // Parts, in the order of PARTS in scripts/pixel.py and pixel_silver.py.
        private const val BACK_HAIR = 0; private const val TIE = 9; private const val HAT = 18; private const val PANEL = 19; private const val BAND = 20; private const val BOW = 21
        private const val UNDER = 0; private const val BACK_HAIR_S = 1; private const val RING = 2; private const val CORSET = 11; private const val CROWN = 21; private const val BRIM = 22; private const val BEADS = 23; private const val DROP = 24
        private val HANGS = Silver.HANGS; private val ROWS = Silver.ROWS; private const val HANGS_FRONT = Silver.FRONT

        // Shapes. Boots: along the leg, and to the front, there without half their width.
        private val FRONT = floatArrayOf(-.4f, 0f, 3.6f, -.2f, 6f, .2f, 7.5f, -1.6f, 7.5f, 1.6f, 6f, -.2f, 3.6f, .2f, -.4f, 0f); private val ASIDE = floatArrayOf(-.4f, .1f, 4f, -.1f, 7f, .1f, 7.7f, -1.4f, 7.7f, 2.6f, 7.4f, 5.6f, 5.4f, 6.2f, 3f, 3.4f)
        private val AHEAD = floatArrayOf(5.4f, -2f, 6.6f, 3f, 7.6f, 6.6f); private val LIFTED = floatArrayOf(4f, 5.4f, 11f, 4.4f, 12.6f, -3.6f)
        private val FOLDS = floatArrayOf(.3f, .55f, .78f); private val PLEATS = floatArrayOf(.2f, .37f, .63f, .8f); private val PLEATS_SWIM = floatArrayOf(.24f, .44f, .62f, .8f)
        private val TAIL = floatArrayOf(1.5f, 0f, -3.4f, -3.6f, -1.8f, 0f, -3.4f, 3.8f); private val FISH = floatArrayOf(0f, -.6f, 4f, -3.4f, 8f, -2.6f, 10.6f, 0f, 8f, 2.8f, 4f, 3.4f, 0f, .8f)
        private const val WATER = 0xFF6FB4E6.toInt(); private const val FOAM = 0xFFD8F1FF.toInt(); private const val SCALES = 0xFF8FD0F0.toInt(); private const val BELLY = 0xFFEAFAFF.toInt(); private const val FIN = 0xFF2F6290.toInt(); private const val EYE = 0xFF1F2A44.toInt()
        private const val LIP = 0xFF7C3A40.toInt()
        private val SMALL = arrayOf("ooo"); private val CONTENT = arrayOf("o...o", ".ooo."); private val SMIRK_R = arrayOf("...o", "ooo."); private val SMIRK_L = arrayOf("o...", ".ooo"); private val OH = arrayOf(".oo.", "oTTo", "oTTo", ".oo."); private val LAUGH = arrayOf("ooooo", "oTTTo", ".ttt.")
        private val SING = arrayOf(".OO.", "OttO", "OttO", "OttO", ".OO."); private val HALF = arrayOf(".OO.", "OttO", ".OO."); private val TIGHT_R = arrayOf("..==", ".==.", "==..", ".==.", "..=="); private val TIGHT_L = arrayOf("==..", ".==.", "..==", ".==.", "==..")
    }
}
