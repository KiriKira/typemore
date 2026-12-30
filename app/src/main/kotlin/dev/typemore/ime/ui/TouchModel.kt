package dev.typemore.ime.ui

import dev.typemore.ime.Prefs
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Geometry
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Where this person really hits each key. Thumbs land low and towards the palm, differently for each hand; the running mean of the offset shifts key centres
 * when judging ambiguous touches, and the borders between keys a little. A finger that slides is off in other ways than one that taps, so that is kept apart and
 * tells the engine where to look for the letters of a stroke. Everything is told in key widths and heights, and none of it says what was written.
 */
class TouchModel {
    /** What is known about one way of holding the phone. A key is a to z, then ㄅ to ㄩ. */
    class Marks(s: String?, /** No key is off by more, of its size. */ private val most: Float = MOST) {
        /** Mean offsets, right and down. */ @JvmField val o = FloatArray(KEYS * 2); /** How far around it they scatter, squared. */ @JvmField val v = FloatArray(KEYS * 2); /** How many touches there were. */ @JvmField val n = IntArray(KEYS)
        /** Of strokes: how loosely and how fast they are drawn, see `Moves` in glide.rs. */ @JvmField val moves = FloatArray(MOVES)
        init { val p = s?.split(';') ?: emptyList(); fun each(i: Int, f: (Int, String) -> Unit) { p.getOrNull(i)?.split(',')?.forEachIndexed(f) }
            each(0) { i, x -> if (i < o.size) o[i] = x.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-most, most) ?: 0f }
            each(1) { i, x -> if (i < n.size) n[i] = maxOf(0, x.toIntOrNull() ?: 0) }; each(2) { i, x -> if (i < v.size) v[i] = x.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f }
            val w = p.getOrNull(3)?.split(',')?.mapNotNull { x -> x.toFloatOrNull()?.takeIf { it.isFinite() } }; if (w?.size == MOVES && w.take(7).all { it >= 0f }) w.forEachIndexed { i, x -> moves[i] = x } }
        /** What one or more strokes add to that, the first number being how many. */
        fun moved(w: FloatArray) { val keep = KEEP.pow(w[0]); for (i in moves.indices) moves[i] = moves[i] * keep + w[i] }
        /** [quick]: the first few count in full. */
        fun saw(i: Int, dx: Float, dy: Float, quick: Boolean = false) { n[i]++; for ((k, d) in arrayOf(i * 2 to dx, i * 2 + 1 to dy)) { val e = d - o[k]; o[k] = (o[k] + e * if (quick) maxOf(QUICK, 1f / n[i]) else RATE).coerceIn(-most, most); val r = maxOf(RATE, 1f / n[i]); v[k] += (e * e - v[k]) * r } }
        override fun toString() = o.joinToString(",") { "%.3f".format(Locale.ROOT, it) } + ";" + n.joinToString(",") + ";" + v.joinToString(",") { "%.4f".format(Locale.ROOT, it) } + if (moves[0] > 0f) ";" + moves.joinToString(",") { "%.3f".format(Locale.ROOT, it) } else ""
        val empty get() = n.all { it == 0 }
    }
    private var bucket = ""; private var m = Marks(null); private var sl = Marks(null, SLID); private var others: List<Pair<Int, Marks>> = emptyList(); private var fresh: FloatArray? = null; private var sent: FloatArray? = null; private var pend = -1; private var px = 0f; private var py = 0f; private var dirty = false
    /** Nothing is learned from passwords, and from nothing at all in private mode. */ var quiet = false
    fun use(b: String) { if (b == bucket) return; save(); bucket = b; m = read(b); sl = read(b + SLIDE); others = known().filter { it.endsWith(SLIDE) && it != b + SLIDE }.map { whose(b, it.removeSuffix(SLIDE)) to read(it) }; fresh = null; sent = null; last = null; wrong = null }

    // A key that is taken back at once for the one beside it was hit by mistake.
    private var last: Cell? = null; private var lastAt = 0L; private var wrong: Cell? = null; private var wrongAt = 0L; private var slips: HashMap<Int, Int>? = null
    /** [c] was typed, [x] and [y] on the screen, at the time [now]. */
    fun saw(c: Cell, x: Float, y: Float, now: Long) {
        apply(); if (quiet || !Prefs.learn) { last = null; wrong = null; return }
        pend = slot(c.key.near); val ex = x - c.x; val ey = y - c.y; px = c.across(ex, ey) / c.dw; py = c.down(ex, ey) / c.dh
        val w = wrong; if (w != null && now - wrongAt < SOON && beside(w, c)) { val s = slips ?: slips().also { slips = it }; s.merge(slot(w.key.near) * KEYS + pend, 1, Int::plus); dirty = true }
        wrong = null; last = c; lastAt = now
    }
    /** What the strokes of a word showed that was just written: [MOVES] numbers about how they were drawn, then letter, right and down in keys, and so on. Like a touch it counts when the next one comes. */
    fun slid(v: FloatArray) { settle(); if (!quiet && Prefs.learn) fresh = v }
    private fun settle() { val v = fresh ?: return; fresh = null; sl.moved(v); for (i in MOVES..v.size - 3 step 3) { val k = v[i].toInt(); if (k in 0 until 26) sl.saw(k, v[i + 1], v[i + 2], true) }; dirty = true; sent = null }
    /** How far off the letters of strokes are, how often that was seen, and how the strokes are drawn: what the engine wants to know. Then the same of the other ways to hold the phone, each after whose hand that is, to start from. The same array as long as nothing changes. */
    fun lean(): FloatArray { if (!Prefs.adapt) return NONE; settle(); return sent ?: others.fold(told(sl)) { a, (who, m) -> a + who.toFloat() + told(m) }.also { sent = it } }
    private fun told(m: Marks) = FloatArray(78 + MOVES) { if (it < 52) m.o[it] else if (it < 78) m.n[it - 52].toFloat() else m.moves[it - 78] }
    /** Something else came in between. */ fun other() { last = null; wrong = null }
    /** The user deleted it: that touch was a mistake and teaches nothing about its key. */
    fun undo(now: Long) { pend = -1; fresh = null; wrong = last?.takeIf { now - lastAt < SOON }; wrongAt = now; last = null }
    private fun beside(a: Cell, b: Cell) = a.key.near != b.key.near && abs(a.x - b.x) < (a.dw + b.dw) * .65f && abs(a.y - b.y) < (a.dh + b.dh) * .65f
    private fun apply() { val i = pend; if (i < 0) return; pend = -1; dirty = true; m.saw(i, px, py) }

    /** Squared distance to where [c] is really hit, in keys. */
    fun dist(c: Cell, x: Float, y: Float): Float { val i = slot(c.key.near); val ex = x - c.x; val ey = y - c.y; val dx = c.across(ex, ey) / c.dw - m.o[i * 2]; val dy = c.down(ex, ey) / c.dh - m.o[i * 2 + 1]; return dx * dx + dy * dy }
    /** How far the touches of this person scatter, in key widths and a little wider, as it takes to judge which key was meant. Until there are enough of them, [usual] is taken into account. */
    fun spread(usual: Float): Float { var n = 0f; var v = 0f; for (i in 0 until 26) { n += m.n[i]; v += m.n[i] * (m.v[i * 2] + m.v[i * 2 + 1]) }; if (n == 0f) return usual
        // The height of a key counts less: fingers scatter by three quarters as much there.
        val u = usual / WIDER; return (WIDER * sqrt((v + SOME * u * u * BOTH) / (n + SOME) / BOTH)).coerceIn(.25f, .5f) }
    /** [c] was hit at [x], [y]. Close to the border with another letter, that one may be meant: the border lies where the two are really hit, but never further off than [BAND]. */
    fun aim(g: Geometry, c: Cell, x: Float, y: Float): Cell {
        if (c.key.near == 0 || c.extra) return c; val ex = x - c.x; val ey = y - c.y; val u = c.across(ex, ey) / c.dw; val v = c.down(ex, ey) / c.dh
        other(g, c, u, v, 0, if (u < 0) -1 else 1)?.let { return it }; return other(g, c, u, v, 1, if (v < 0) -1 else 1) ?: c
    }
    /** The key across the border on one side, if the touch belongs to it. [axis]: 0 beside, 1 above or below. */
    private fun other(g: Geometry, c: Cell, u: Float, v: Float, axis: Int, way: Int): Cell? {
        val at = if (axis == 0) u else v; val size = if (axis == 0) c.dw else c.dh; val band = minOf(BAND, dp(NEAREST) / size); val d = .5f - at * way; if (d < 0f || d >= band) return null
        val over = way * (.5f + BAND); val x = if (axis == 0) over else u; val y = if (axis == 0) v else over; val px = c.px(x, y); val py = c.py(x, y)
        val o = g.cells.firstOrNull { it.key.near != 0 && !it.extra && it !== c && it.dist(px, py) == 0f } ?: return null
        // Where the border moves to, away from the middle of c when it is more than 0.
        val shift = (m.o[slot(c.key.near) * 2 + axis] + m.o[slot(o.key.near) * 2 + axis]) / 2 * way; return if (-shift.coerceAtLeast(-band) > d) o else null
    }
    fun forget() { m = Marks(null); sl = Marks(null, SLID); others = emptyList(); fresh = null; sent = null; pend = -1; dirty = false; slips = null; last = null; wrong = null }
    /** What is stored was exchanged. */ fun reload() { dirty = false; slips = null; val b = bucket; bucket = ""; use(b) }
    fun save() { settle(); if (!dirty || bucket.isEmpty()) return; dirty = false; val e = Prefs.sp.edit().putString("touch_$bucket", m.toString()); if (!sl.empty) e.putString("touch_$bucket$SLIDE", sl.toString()); slips?.let { s -> e.putString(SLIPS, s.entries.joinToString(",") { "${it.key}:${it.value}" }) }; e.apply() }

    companion object {
        const val KEYS = 26 + 37; private const val RATE = .03f; private const val MOST = .18f; private const val QUICK = .02f; private const val SLID = .35f; /** Behind the name of a way of holding the phone: strokes, not touches. */ const val SLIDE = "~"; private val NONE = FloatArray(78 + MOVES); const val MOVES = 18; private const val KEEP = .99f; /** Of a key: how far a border may move. */ const val BAND = .12f; /** In dp, which matters for large keys. */ private const val NEAREST = 5f; private const val SOON = 2000L; private const val WIDER = 1.45f; private const val BOTH = 1.58f; /** So many touches weigh as much as what is usual. */ private const val SOME = 300f; private const val SLIPS = "touch_slips"
        /** The number of a key by what the engine calls it, and back to what is written on it. */
        fun slot(near: Int) = if (near < 0x80) near - 'a'.code else near - 0x80 + 26
        fun name(slot: Int) = if (slot < 26) ('a' + slot).toString() else ('ㄅ' + (slot - 26)).toString()
        fun read(bucket: String) = Marks(Prefs.sp.getString("touch_$bucket", null), if (bucket.endsWith(SLIDE)) SLID else MOST)
        /** Whose hand it is that slides when the phone is held like [b], next to [a]: 0 the same, 1 the other one, 2 nobody knows. */
        fun whose(a: String, b: String): Int { val x = a.drop(2).replace('b', 's'); val y = b.drop(2).replace('b', 's'); return if (x == y && x != "") 0 else if (x + y == "lr" || x + y == "rl") 1 else 2 }
        /** How often one key was taken back for another beside it: the first times [KEYS] plus the second. */
        fun slips(): HashMap<Int, Int> { val m = HashMap<Int, Int>(); Prefs.sp.getString(SLIPS, null)?.split(',')?.forEach { val (a, b) = it.split(':').takeIf { p -> p.size == 2 } ?: return@forEach; val k = a.toIntOrNull() ?: return@forEach; val n = b.toIntOrNull() ?: return@forEach; if (k in 0 until KEYS * KEYS && n > 0) m[k] = n }; return m }
        /** Every way of holding the phone that something is known about. */
        fun known() = Prefs.sp.all.keys.filter { it.startsWith("touch_") && it != SLIPS && it != "touch_days" && it != "touch_sounds" }.map { it.removePrefix("touch_") }.filter { !read(it).empty }
    }
}
