package dev.typemore.ime.layout

import dev.typemore.ime.Form
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** A rectangle in dp. */
data class Area(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l; val h get() = b - t; val cx get() = (l + r) / 2; val cy get() = (t + b) / 2
    fun has(x: Float, y: Float) = x >= l && x < r && y >= t && y < b
    fun common(o: Area) = maxOf(0f, minOf(r, o.r) - maxOf(l, o.l)) * maxOf(0f, minOf(b, o.b) - maxOf(t, o.t))
    fun hits(o: Area) = l < o.r - .5f && r > o.l + .5f && t < o.b - .5f && b > o.t + .5f
    /** Made to fit into [z], as large and as close to where it was as possible. */
    fun into(z: Area): Area { val nw = minOf(w, z.w); val nh = minOf(h, z.h); val x = l.coerceIn(z.l, z.r - nw); val y = t.coerceIn(z.t, z.b - nh); return Area(x, y, x + nw, y + nh) }
}

/** What the keys are arranged on. Sizes in dp; [rows] is the height of the main layout in rows; the space bar may [bridge] the gap of a split keyboard. */
data class Screen(val mode: Int, val width: Float, val rows: Float, val bridge: Boolean, val maxH: Float) {
    val split get() = mode == Mode.SPLIT; val hand get() = mode == Mode.LEFT || mode == Mode.RIGHT; val float get() = mode == Mode.FLOAT; val mirror get() = mode == Mode.RIGHT
}

/** A key put into empty space. [y] is the distance of its lower edge from the bottom row's, so it keeps its place beside the rows; below them it is negative. */
class Extra(val key: Key, val x: Float, val y: Float, val w: Float, val h: Float)
/** An extra key where it fits; [i] is its number in [Arrange.keys]. */
data class Placed(val key: Key, val area: Area, val i: Int)

enum class Edge { TOP, BOTTOM, OUTER, INNER }

/**
 * Where the keys are on one screen in one mode: the size of the key area, the empty space around it, the space between
 * keys, and keys someone put into the empty space. Everything in dp. People change it by dragging the keyboard itself.
 * One-handed, x is measured from the edge the hand is on, so that both hands get mirrored versions of the same thing.
 */
data class Arrange(val row: Float, /** Empty space below the keys. */ val chin: Float, val side: Float, /** Between the halves. */ val gap: Float,
    /** One-handed: how far the keys reach in. Floating: width of the window. */ val wide: Float, val padX: Float, val padY: Float, val extras: List<Extra>? = null,
    /** Size of the characters on the keys, 1 for the usual. */ val font: Float = 1f,
    /** How the two halves of a split keyboard are bent. Bent, neither has the space bar of the other: each thumb gets its own. */ val left: Bend = Bend.NONE, val right: Bend = Bend.NONE) {
    fun width(s: Screen) = if (s.float) wide else s.width
    /** Height of the keys, [flatH] before they are bent. */
    fun keysH(s: Screen) = arches(s)?.let { it[0].h } ?: flatH(s)
    fun flatH(s: Screen) = row * s.rows
    private var archesOn: Screen? = null; private var archesAre: List<Arch>? = null
    /** The two bent halves, equally high; null when the rows are straight. */
    fun arches(s: Screen): List<Arch>? { if (!s.split || left.flat && right.flat) return null; if (archesOn == s) return archesAre
        val h = flatH(s); val half = (s.width - side * 2 - gap) / 2; val at = listOf(side, s.width - side - half); val a = listOf(left, right).mapIndexed { i, b -> Arch.of(b, at[i], half, h, row, i == 1, s.maxH - chin) }
        archesAre = if (a.all { it == null }) null else { val all = a.mapIndexed { i, x -> x ?: Arch.level(at[i], half, h, i == 1) }; val top = all.maxOf { it.h }; all.map { it.lowered((top - it.h) / 2, top) } }; archesOn = s; return archesAre }
    fun height(s: Screen) = keysH(s) + chin
    private fun right(s: Screen) = if (s.hand) wide else width(s) - side
    /** The key area; two of them when split. */
    fun frames(s: Screen): List<Area> { val r = right(s); val h = keysH(s); if (!s.split) return listOf(Area(side, 0f, r, h)); val half = (r - side - gap) / 2; return listOf(Area(side, 0f, side + half, h), Area(r - half, 0f, r, h)) }
    /** Where there is room for more keys: left, right, between the halves, below. Always these four, some of them empty. */
    fun zones(s: Screen): List<Area> { val f = frames(s); val w = width(s); val h = height(s); val k = keysH(s)
        return listOf(Area(0f, 0f, side, h), Area(right(s), 0f, w, h), if (s.split) Area(f[0].r, 0f, f[1].l, if (s.bridge && arches(s) == null) k - row else k) else Area(0f, 0f, 0f, 0f), Area(0f, k, w, h)) }
    fun rect(e: Extra, s: Screen): Area { val b = keysH(s) - e.y; return Area(e.x, b - e.h, e.x + e.w, b) }
    fun extra(k: Key, a: Area, s: Screen) = Extra(k, a.l, keysH(s) - a.b, a.w, a.h)
    /** One-handed, the empty side starts out with a key to change hands and one to leave, low enough for the buttons of the strip above them, see ui/Rail. */
    fun keys(s: Screen): List<Extra> = extras ?: if (!s.hand) emptyList() else { val w = minOf(s.width - wide, BESIDE); listOf(Extra(Key(K.FULL), wide, 0f, w, row * .9f), Extra(Key(K.HAND), wide, row * .9f, w, row * 1.2f)) }
    private fun zone(a: Area, z: List<Area>): Int { var best = -1; var m = 0f; for ((i, x) in z.withIndex()) { val c = a.common(x); if (c > m) { m = c; best = i } }; return best }
    /** The extra keys as they fit right now: a changed screen may leave less room than when they were placed. */
    fun placed(s: Screen): List<Placed> { val z = zones(s); return keys(s).mapIndexedNotNull { n, e -> val a = rect(e, s); val i = zone(a, z); val m = least(e.key); if (i < 0 || z[i].w < m || z[i].h < m) null else Placed(e.key, a.into(z[i]), n) } }

    /** Moves one edge of the key area so that the area grows by [d]. Null when something in the empty space is in the way. */
    fun drag(edge: Edge, d: Float, s: Screen): Arrange? {
        val w = width(s); fun Float.within(lo: Float, hi: Float) = coerceIn(lo, maxOf(lo, hi))
        val n = when (edge) {
            Edge.TOP -> { val r = (row + d / s.rows).within(34f, (s.maxH - chin) / s.rows); val q = r / row; copy(row = r, extras = extras?.map { if (it.y > -1f) Extra(it.key, it.x, it.y * q, it.w, maxOf(least(it.key), it.h * q)) else it }) }
            Edge.BOTTOM -> copy(chin = (chin - d).within(0f, minOf(140f, s.maxH - keysH(s))))
            Edge.OUTER -> if (s.float) copy(wide = (wide + d).within(KEYS + side * 2, s.width)) else copy(side = (side - d).within(0f, if (s.hand) wide - KEYS else (w - KEYS - if (s.split) gap else 0f) / 2))
            Edge.INNER -> if (s.split) copy(gap = (gap - d * 2).within(28f, w - side * 2 - KEYS)) else if (s.hand) copy(wide = (wide + d).within(side + KEYS, s.width - RAIL)) else this }
        return refit(n, s)
    }
    /** Bends the halves, as far as there is room. Null when something in the empty space is in the way. */
    fun bent(l: Bend, r: Bend, s: Screen): Arrange? { val n = copy(left = l, right = r); val a = n.arches(s); return refit(copy(left = a?.get(0)?.bend ?: Bend.NONE, right = a?.get(1)?.bend ?: Bend.NONE), s) }
    /** [n] with the extra keys moved to where they fit. */
    private fun refit(n: Arrange, s: Screen): Arrange? {
        if (extras == null) return n
        val old = zones(s); val new = n.zones(s); val at = ArrayList<Area>(); val out = ArrayList<Extra>()
        for ((i, e) in extras.withIndex()) { val z = zone(rect(e, s), old); if (z < 0) { out += e; continue }; val m = least(e.key); if (new[z].w < m || new[z].h < m) return null; val a = n.rect(n.extras!![i], s).into(new[z]); if (at.any { it.hits(a) }) return null; at += a; out += n.extra(e.key, a, s) }
        return n.copy(extras = out)
    }

    class Place(val area: Area, /** Lines it was drawn to. */ val gx: Float?, val gy: Float?)
    /** The best spot for a key of this size near [want] inside empty space [z]: lined up with rows, middle and other keys, and never on top of another one. */
    fun place(want: Area, z: Area, s: Screen, others: List<Area>): Place? {
        if (z.w < MIN || z.h < MIN) return null
        val a = want.into(z); val k = keysH(s); val rows = List(s.rows.toInt() + 2) { k - it * row } + listOf(z.t, z.b)
        val (x, gx) = snap(a.l, a.w, listOf(z.l, z.r) + others.flatMap { listOf(it.l, it.r) }, listOf(z.cx) + others.map { it.cx }, z.l, z.r); val (y, gy) = snap(a.t, a.h, rows + others.flatMap { listOf(it.t, it.b) }, listOf(z.cy), z.t, z.b)
        val b = Area(x, y, x + a.w, y + a.h); if (others.none { it.hits(b) }) return Place(b, gx, gy)
        val free = others.flatMap { o -> listOf(o.r to b.t, o.l - b.w to b.t, b.l to o.b, b.l to o.t - b.h, o.l to o.b, o.l to o.t - b.h) }.map { (l, t) -> Area(l, t, l + b.w, t + b.h) }.filter { q -> q.l >= z.l - .1f && q.r <= z.r + .1f && q.t >= z.t - .1f && q.b <= z.b + .1f && others.none { it.hits(q) } }
        return free.minByOrNull { val dx = it.cx - want.cx; val dy = it.cy - want.cy; dx * dx + dy * dy }?.let { Place(it, null, null) }
    }
    private fun snap(p: Float, size: Float, edges: List<Float>, mids: List<Float>, lo: Float, hi: Float): Pair<Float, Float?> {
        var best = p; var d = SNAP; var line: Float? = null
        fun offer(q: Float, l: Float) { if (q >= lo - .01f && q + size <= hi + .01f && abs(q - p) < d) { d = abs(q - p); best = q; line = l } }
        for (e in edges) { offer(e, e); offer(e - size, e) }; for (m in mids) offer(m - size / 2, m); return best to line
    }
    /** The lower corner of an extra key, the one towards the middle of the screen, pulled to [x], [y]. */
    fun resize(a: Area, x: Float, y: Float, z: Area, s: Screen, others: List<Area>, least: Float = MIN): Area? {
        val k = keysH(s); var b = y.coerceIn(a.t + least, maxOf(a.t + least, z.b)); for (i in 0..s.rows.toInt()) { val e = k - i * row; if (abs(e - b) < SNAP && e - a.t >= least && e <= z.b) b = e }
        val n = Area(a.l, a.t, x.coerceIn(a.l + least, maxOf(a.l + least, z.r)), b); return if (others.any { it.hits(n) }) null else n
    }
    fun spaced(x: Float, y: Float, unit: Float) = copy(padX = x.coerceIn(.5f, minOf(10f, unit * .22f)), padY = y.coerceIn(.5f, minOf(14f, row * .2f)))

    fun lettered(f: Float) = copy(font = (Math.round(f * 20) / 20f).coerceIn(SMALLEST, LARGEST))

    /** Within what [s] allows: a stored arrangement may meet a different display size. */
    fun sane(s: Screen): Arrange { val w = if (s.float) wide.coerceIn(KEYS, maxOf(KEYS, s.width)) else if (s.hand) wide.coerceIn(KEYS, maxOf(KEYS, s.width - RAIL)) else wide
        val g = if (s.split) gap.coerceIn(28f, maxOf(28f, s.width - KEYS)) else gap; val sd = side.coerceIn(0f, maxOf(0f, if (s.hand) w - KEYS else (width(s) - KEYS - if (s.split) g else 0f) / 2)); val r = row.coerceIn(30f, maxOf(30f, (s.maxH - chin) / s.rows))
        return if (w == wide && g == gap && sd == side && r == row) this else copy(row = r, side = sd, gap = g, wide = w) }

    fun toJson(): JSONObject = JSONObject().put("row", row.toDouble()).put("chin", chin.toDouble()).put("side", side.toDouble()).put("gap", gap.toDouble()).put("wide", wide.toDouble()).put("px", padX.toDouble()).put("py", padY.toDouble()).put("font", font.toDouble()).also { j ->
        if (!left.flat || !right.flat) j.put("bend", JSONArray().also { b -> for (v in listOf(left.from, left.to, right.from, right.to)) b.put(v.toDouble()) })
        if (extras != null) j.put("keys", JSONArray().also { a -> for (e in extras) a.put(JSONObject().put("x", e.x.toDouble()).put("y", e.y.toDouble()).put("w", e.w.toDouble()).put("h", e.h.toDouble()).put("key", e.key.toJson())) }) }

    companion object {
        /** How wide what is right beside the keys of one hand is at most. */ const val BESIDE = 84f
        /** Smallest extra key, narrowest key area, and what one-handed mode always leaves free beside the keys. */
        const val MIN = 26f; /** The same for [K.WIDGETS]. */ const val WIDGET = 150f; fun least(k: Key) = if (k.wide) WIDGET else MIN
        const val KEYS = 220f; const val RAIL = 40f; const val SMALLEST = .7f; const val LARGEST = 1.5f; private const val SNAP = 6f
        fun fromJson(j: JSONObject): Arrange {
            fun JSONObject.f(k: String, lo: Double, hi: Double): Float { val v = getDouble(k); require(v in lo..hi) { k }; return v.toFloat() }
            return Arrange(j.f("row", 20.0, 200.0), j.f("chin", 0.0, 400.0), j.f("side", 0.0, 2000.0), j.f("gap", 0.0, 3000.0), j.f("wide", 0.0, 4000.0), j.f("px", 0.0, 20.0), j.f("py", 0.0, 30.0),
                j.optJSONArray("keys")?.let { a -> List(minOf(a.length(), 60)) { i -> val e = a.getJSONObject(i); Extra(keyFromJson(e.getJSONObject("key")), e.f("x", -100.0, 4000.0), e.f("y", -400.0, 2000.0), e.f("w", 1.0, 2000.0), e.f("h", 1.0, 2000.0)) } },
                if (j.has("font")) j.f("font", .1, 5.0).coerceIn(SMALLEST, LARGEST) else 1f).let { a -> val b = j.optJSONArray("bend"); if (b == null) a else { fun v(i: Int): Float { val x = b.getDouble(i); require(x in -90.0..90.0) { "bend" }; return x.toFloat() }; a.copy(left = Bend.of(v(0), v(1)), right = Bend.of(v(2), v(3))) } }
        }
    }
}

/** Every screen and mode has its own arrangement; the hands share one. With [Prefs.perForm] a [Form] that was arranged has one as well, and the others go by the common one. */
object Arranges {
    private val cache = HashMap<String, Arrange?>()
    private fun own(k: String, f: Form?) = if (Prefs.perForm && f != null) "${k}_${f.id}" else k
    private fun name(p: Posture, mode: Int) = "arr_${p.id}_${when (mode) { Mode.SPLIT -> "s"; Mode.LEFT, Mode.RIGHT -> "h"; Mode.FLOAT -> "p"; else -> "f" }}"
    private fun kept(k: String): Arrange? { if (k !in cache) cache[k] = Prefs.sp.getString(k, null)?.let { runCatching { Arrange.fromJson(JSONObject(it)) }.getOrNull() }; return cache[k] }
    fun get(p: Posture, s: Screen, inset: Float, f: Form? = null): Arrange { val n = name(p, s.mode)
        val c = kept(own(n, f)) ?: kept(n); if (c != null) return c.sane(s); val d = name(p, s.mode) + s + inset + Prefs.height(p); if (d != defaultFor) { default = default(p, s, inset); defaultFor = d }; return default!! }
    private var default: Arrange? = null; private var defaultFor = ""
    fun put(p: Posture, mode: Int, a: Arrange?, f: Form? = null) { val k = own(name(p, mode), f); cache[k] = a; Prefs.sp.edit().apply { if (a == null) remove(k) else putString(k, a.toJson().toString()) }.apply() }
    fun changed(p: Posture, mode: Int) = Prefs.sp.contains(name(p, mode))
    fun clear() { cache.clear(); defaultFor = ""; Prefs.sp.edit().apply { for (k in Prefs.sp.all.keys) if (k.startsWith("arr_") || k.startsWith("height_") || k.startsWith("hand_w_") || k == "split_gap") remove(k) }.apply() }
    fun forget() { cache.clear(); defaultFor = "" }

    /** Unfolded, one hand gets about as much as one half of the split keyboard: that is how far a thumb reaches. Spacing measured on the keyboard most people come from. [inset] is what the system already keeps free below. */
    fun default(p: Posture, s: Screen, inset: Float): Arrange {
        val low = p == Posture.OUTER_LAND; val w = s.width; val wideScreen = w >= 760
        return Arrange(row = (when (p) { Posture.OUTER_LAND -> 40f; Posture.INNER_LAND -> 54f; else -> 58f }) * Prefs.height(p) / 100, chin = if (low) maxOf(4f, 8f - inset) else maxOf(6f, 18f - inset),
            side = if (s.split) w * (if (wideScreen) .05f else .02f) else if (s.hand) (if (p.inner) 10f else 5f) else if (s.float) 3f else 1.5f, gap = if (s.split) w * Prefs.sp.getInt("split_gap", if (wideScreen) 32 else 22) / 100 else 0f,
            wide = if (s.hand) (if (p.inner) (w * .36f).coerceIn(310f, 380f) else w * Prefs.oneHandWidth(p) / 100) else if (s.float) minOf(w, 380f) else 0f, padX = if (s.split) 3.9f else if (s.hand && p.inner) 2.6f else 3f, padY = if (low) 4f else 5.8f).sane(s).let { a ->
            // Unfolded there is room for more than the keys of one hand: the other one gets digits, at its own edge.
            val from = a.wide + Arrange.BESIDE + 6f; val w = minOf(270f, s.width - from - a.side); val k = a.keysH(s); if (!s.hand || !p.inner || w < Arrange.WIDGET || k < Arrange.WIDGET) a else a.copy(extras = a.keys(s) + Extra(Key(K.PAD_NUM), s.width - a.side - w, 0f, w, k)) }
    }
}

/** Keyboards without the keys to undo and redo, for where there is nothing to undo. Remembers the last ones, so that the same keys stay the same object. */
object Bare {
    private val Key.gone get() = code == K.UNDO || code == K.REDO
    private var layout: Pair<Layout, Layout>? = null; private var arrange: Pair<Arrange, Arrange>? = null
    /** Within the rows their places stay empty, so that no other key moves. */
    fun of(l: Layout): Layout = if (l.rows.none { r -> r.keys.any { it.gone } }) l else layout?.takeIf { it.first === l }?.second
        ?: Layout(l.id, l.name, l.kind, l.rows.map { r -> Row(r.keys.map { if (it.gone) it.copy(code = K.HOLE, text = "", label = "") else it }, r.split, r.h, r.tuck) }, l.units, l.custom, l.halves).also { layout = l to it }
    fun of(a: Arrange): Arrange = if (a.extras?.any { it.key.gone } != true) a else arrange?.takeIf { it.first === a }?.second ?: a.copy(extras = a.extras.filter { !it.key.gone }).also { arrange = a to it }
}
