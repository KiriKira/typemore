package dev.typemore.ime.ui

import android.graphics.Color
import dev.typemore.ime.Prefs
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str

/** A colour by lightness, strength and hue as the eye sees them (OKLab), so that equal steps look equal whatever the hue. */
class Tone(val l: Float, val c: Float, val h: Float) {
    /** The closest colour a screen can show: too strong ones lose strength, never lightness or hue. */
    fun argb(): Int { val l = l.coerceIn(0f, 1f); rgb(l, c)?.let { return it }; var lo = 0f; var hi = c; repeat(12) { val m = (lo + hi) / 2; if (rgb(l, m) != null) lo = m else hi = m }; return rgb(l, lo) ?: if (l > .5f) Color.WHITE else Color.BLACK }
    private fun rgb(l: Float, c: Float): Int? {
        val a = c * cos(h); val b = c * sin(h); fun cube(x: Float) = x * x * x
        val p = cube(l + .3963377774f * a + .2158037573f * b); val q = cube(l - .1055613458f * a - .0638541728f * b); val r = cube(l - .0894841775f * a - 1.2914855480f * b)
        val x = floatArrayOf(4.0767416621f * p - 3.3077115913f * q + .2309699292f * r, -1.2684380046f * p + 2.6097574011f * q - .3413193965f * r, -.0041960863f * p - .7034186147f * q + 1.7076147010f * r)
        if (x.any { it < -.002f || it > 1.002f }) return null
        val (u, v, w) = x.map { val y = it.coerceIn(0f, 1f); Math.round((if (y <= .0031308f) y * 12.92f else 1.055f * y.pow(1 / 2.4f) - .055f) * 255) }; return Color.rgb(u, v, w)
    }

    companion object {
        private fun linear(v: Int): Float { val x = v / 255f; return if (x <= .04045f) x / 12.92f else ((x + .055f) / 1.055f).pow(2.4f) }
        fun of(x: Int): Tone { val r = linear(Color.red(x)); val g = linear(Color.green(x)); val b = linear(Color.blue(x))
            val p = cbrt(.4122214708f * r + .5363325363f * g + .0514459929f * b); val q = cbrt(.2119034982f * r + .6806995451f * g + .1073969566f * b); val s = cbrt(.0883024619f * r + .2817188376f * g + .6299787005f * b)
            val u = 1.9779984951f * p - 2.4285922050f * q + .4505937099f * s; val v = .0259040371f * p + .7827717662f * q - .8086757660f * s
            return Tone(.2104542553f * p + .7936177850f * q - .0040720468f * s, hypot(u, v), atan2(v, u)) }
        /** How well one can be read on the other: 1 not at all, 21 black on white. */
        fun contrast(a: Int, b: Int): Float { fun y(x: Int) = .2126f * linear(Color.red(x)) + .7152f * linear(Color.green(x)) + .0722f * linear(Color.blue(x))
            val p = y(a) + .05f; val q = y(b) + .05f; return maxOf(p, q) / minOf(p, q) }
        /** [c], made only as much lighter or darker as it takes to be read on all of [on]. */
        fun readable(c: Int, min: Float, vararg on: Int): Int {
            fun worst(x: Int) = on.minOf { contrast(x, it) }
            var best = c; var w = worst(c); if (w >= min) return c; val t = of(c)
            for (i in 1..50) for (d in floatArrayOf(.02f, -.02f)) { val l = t.l + d * i; if (l < -.019f || l > 1.019f) continue; val x = Tone(l.coerceIn(0f, 1f), t.c, t.h).argb(); val v = worst(x); if (v >= min) return x; if (v > w) { w = v; best = x } }
            return best
        }
        fun dark(x: Int) = of(x).l < .58f
    }
}

/** What someone can colour. */
enum class Part(val id: String, private val label: Int) {
    BG("bg", S.part_bg), KEY("key", S.part_key), FN("fn", S.part_fn), SPACE("space", S.part_space), ACCENT("accent", S.part_accent), CHIP("chip", S.part_chip), POP("pop", S.part_pop), TRAIL("trail", S.part_trail),
    INK("ink", S.part_ink), TEXT("text", S.part_text), HINT("hint", S.part_hint), FNTEXT("fntext", S.part_fntext), ENTER("enter", S.part_enter);
    val title get() = str(label)
    /** What it is read on, for those that are text, and how clear it has to be. */
    val on get() = when (this) { INK -> listOf(BG, CHIP); TEXT, HINT -> listOf(KEY); FNTEXT -> listOf(FN); ENTER -> listOf(ACCENT); else -> emptyList() }
    val clear get() = if (this == HINT || this == ENTER) 3f else 4.5f
    val text get() = this >= INK
}

/**
 * A set of colours, light and dark. One half is designed, starting in whatever mode the phone was in; the other half follows from it,
 * so it keeps up with every change, except for what was changed there by hand ([tweak]). Within the designed half, parts nobody
 * chose a colour for follow from those that were chosen ([own]).
 */
class Look(val id: String, private val given: String, /** The designed half. */ val dark: Boolean, val own: Map<Part, Int>, val tweak: Map<Part, Int> = emptyMap(), /** Of the keys' corners, in dp. */ val radius: Float = 8f, /** Its name in the resources, for those that came with the app. */ private val label: Int = 0) {
    val name get() = if (label != 0) str(label) else given
    private val base by lazy { fill(own, dark) }
    /** What was chosen is carried over, and the rest finds its colours anew: so it suits what was changed by hand there as well. */
    private val made by lazy { val t = turn(base, !dark); val p = fill((own.keys + Part.BG).associateWith { t[it.ordinal] } + tweak, !dark); settle(p, tweak.keys); p }
    /** Nothing but the background was chosen, everything else follows from it. */
    val plain get() = tweak.isEmpty() && own.keys == setOf(Part.BG)
    /** All of it from [c], the background of the half [d]. */
    fun from(c: Int, d: Boolean) = copy(dark = d, own = mapOf(Part.BG to c), tweak = emptyMap())
    /** Every part's colour in the light or the dark half, by ordinal. */
    fun half(d: Boolean): IntArray = if (d == dark) base else made
    /** The colours chosen by hand in this half. */
    fun chosen(d: Boolean) = if (d == dark) own else tweak
    /** With [c] for a part, or with a colour of its own for it again. */
    fun with(k: Part, c: Int?, d: Boolean): Look { fun Map<Part, Int>.set() = if (c == null) this - k else this + (k to c)
        return if (d == dark) copy(own = own.set()) else copy(tweak = tweak.set()) }
    /** The half [d] with a background as light as [l], 0 to 1, and everything that lies on it moved along. */
    fun shade(l: Float, d: Boolean): Look {
        val p = half(d).copyOf(); val b = Tone.of(p[0]); val set = chosen(d).toMutableMap(); val by = l - b.l
        for (k in Part.entries) { if (k.text || k == Part.ACCENT || k == Part.TRAIL || k != Part.BG && k !in own && k !in tweak) continue
            // Where there is no room left above the background, the same distance below it does.
            val t = Tone.of(p[k.ordinal]); val far = t.l - b.l; val to = t.l + by; val c = Tone(if (to > 1f) l - abs(far) else if (to < 0f) l + abs(far) else to, t.c, t.h).argb(); p[k.ordinal] = c; set[k] = c }
        if (Part.CHIP in set) { calm(p, null); set[Part.CHIP] = p[Part.CHIP.ordinal] }
        fun made() = if (d == dark) copy(own = set) else copy(tweak = set)
        if (Part.INK in set) set[Part.INK] = Tone.readable(p[Part.INK.ordinal], Part.INK.clear, p[0])
        val q = made().half(d); for (k in Part.entries) if (k.text && k in set) set[k] = Tone.readable(set[k]!!, k.clear, *k.on.map { q[it.ordinal] }.toIntArray())
        return made()
    }
    fun copy(id: String = this.id, name: String = this.name, dark: Boolean = this.dark, own: Map<Part, Int> = this.own, tweak: Map<Part, Int> = this.tweak, radius: Float = this.radius) = Look(id, name, dark, own, tweak, radius)

    fun toJson(): JSONObject { fun m(x: Map<Part, Int>) = JSONObject().also { j -> for ((k, c) in x) j.put(k.id, hex(c)) }
        return JSONObject().put("type", TYPE).put("id", id).put("name", name).put("dark", dark).put("radius", radius.toDouble()).put("colors", m(own)).put("other", m(tweak)) }

    companion object {
        private const val TYPE = "typemore-colors"
        fun hex(c: Int) = "#%06X".format(java.util.Locale.ROOT, c and 0xFFFFFF)
        /** #RGB or #RRGGBB, with or without the #. */
        fun hex(s: String): Int? { val t = s.trim().removePrefix("#").removePrefix("＃"); val u = if (t.length == 3) t.map { "$it$it" }.joinToString("") else t; return if (u.length == 6 && u.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) u.toInt(16) or (0xFF shl 24) else null }
        fun fromJson(j: JSONObject): Look { require(j.optString("type") == TYPE) { str(S.look_not_file) }
            fun m(x: JSONObject?) = if (x == null) emptyMap() else Part.entries.mapNotNull { p -> x.optString(p.id).takeIf { it.isNotEmpty() }?.let { p to requireNotNull(hex(it)) { str(S.look_bad_color, it) } } }.toMap()
            return Look(j.optString("id"), j.optString("name").trim().take(24).ifEmpty { str(S.unnamed) }, j.optBoolean("dark"), m(j.optJSONObject("colors")), m(j.optJSONObject("other")), j.optDouble("radius", 8.0).toFloat().let { if (it.isNaN()) 8f else it.coerceIn(0f, 24f) }) }

        /** Finds colours for the parts that have none. */
        private fun fill(own: Map<Part, Int>, night: Boolean): IntArray {
            val p = IntArray(Part.entries.size); fun set(k: Part, f: () -> Int): Tone { val c = own[k] ?: f(); p[k.ordinal] = c; return Tone.of(c) }
            val a0 = own[Part.ACCENT]?.let(Tone::of); val b0 = own[Part.BG]?.let(Tone::of); val dark = if (b0 != null) b0.l < .58f else night
            // Hue and strength everything else is tinted with.
            val h = if (a0 != null && (a0.c > .03f || b0 == null)) a0.h else b0?.h ?: BLUE; val s = if (a0 != null) minOf(1f, a0.c / .08f) else if (b0 != null) minOf(1f, b0.c / .012f) else 1f
            val bg = set(Part.BG) { Tone(if (dark) .225f else .945f, (if (dark) .014f else .02f) * s, h).argb() }
            // Close to black, a little more is needed to tell them apart.
            val up = maxOf(0f, .16f - bg.l) * .8f
            // On a strong colour in the middle, white keys look clean, and slightly lighter ones dull.
            set(Part.KEY) { (if (bg.l < .5f) Tone(bg.l + .105f + up, bg.c * 1.1f, bg.h) else if (bg.l < .97f) Tone((bg.l + .055f).coerceIn(.955f, 1f), minOf(bg.c * .3f, .02f), bg.h) else Tone(bg.l - .05f, maxOf(bg.c, .008f * s), if (bg.c > .004f) bg.h else h)).argb() }
            set(Part.FN) { Tone(if (bg.l < .5f) bg.l + .175f + up else bg.l - .085f, maxOf(.038f * s, minOf(bg.c * 1.2f, maxOf(.08f, bg.c))), h).argb() }
            set(Part.SPACE) { p[Part.KEY.ordinal] }; set(Part.POP) { val k = Tone.of(p[Part.KEY.ordinal]); if (Tone.dark(p[Part.KEY.ordinal])) Tone(k.l + .06f, k.c, k.h).argb() else if (bg.l < .97f) p[Part.KEY.ordinal] else Color.WHITE }
            set(Part.ACCENT) { val l = if (dark) maxOf(.82f, minOf(bg.l + .36f, .92f)) else minOf(.51f, bg.l - .3f); (if (s < .3f) Tone(l, .14f, BLUE) else Tone(l, .125f * s, h)).argb() }; val a = p[Part.ACCENT.ordinal]; set(Part.TRAIL) { a }; set(Part.ENTER) { enter(a) }
            fun ink(k: Part, on: Part) = set(k) { val u = p[on.ordinal]; Tone.readable(Tone(if (Tone.dark(u)) .93f else .23f, .012f * s, h).argb(), 7f, u) }
            ink(Part.INK, Part.BG); set(Part.CHIP) { var x = if (dark) .3f else .26f; while (x > .06f && Tone.contrast(p[Part.INK.ordinal], Theme.mix(p[0], a, x)) < 4.5f) x -= .04f; Theme.mix(p[0], a, x) }; ink(Part.TEXT, Part.KEY); ink(Part.FNTEXT, Part.FN)
            set(Part.HINT) { val u = p[Part.KEY.ordinal]; Tone.readable(Theme.mix(p[Part.TEXT.ordinal], u, .34f), 4f, u) }
            return p
        }

        private fun enter(a: Int) = if (Tone.contrast(Color.WHITE, a) >= 3.2f) Color.WHITE else Tone.of(a).let { Tone.readable(Tone(.28f, minOf(it.c, .06f), it.h).argb(), 4.5f, a) }

        /** The same colours for the other time of day: hues and strengths stay, surfaces keep their distances from the background, text its clarity. */
        private fun turn(p: IntArray, night: Boolean): IntArray {
            val o = p.copyOf(); val b = Tone.of(p[Part.BG.ordinal]); if (if (night) b.l < .5f else b.l >= .58f) return o // already looks like it
            fun at(k: Part) = Tone.of(p[k.ordinal])
            fun put(k: Part, t: Tone) { o[k.ordinal] = t.argb() }
            val bg = if (night) Tone((.225f + (.945f - b.l) * .25f).coerceIn(.15f, .3f), minOf(b.c * .85f, .055f), b.h) else Tone((.945f + (.225f - b.l) * .35f).coerceIn(.89f, .985f), minOf(b.c * 1.1f, .05f), b.h); put(Part.BG, bg)
            for (k in listOf(Part.KEY, Part.SPACE, Part.POP, Part.FN, Part.CHIP)) { val t = at(k); val d = t.l - b.l; val plain = t.c < .025f
                put(k, if (night) Tone(bg.l + (abs(d) * 1.9f).coerceIn(if (abs(d) > .015f) .08f else 0f, .3f), if (plain) maxOf(t.c * .9f, bg.c) else minOf(t.c * .9f, .13f), if (t.c < .006f) b.h else t.h)
                    // By day, letters sit on something lighter than what is around them, everything else on something darker.
                    else if (k != Part.FN && k != Part.CHIP && d >= 0f && t.c < .06f) Tone(minOf(1f, bg.l + d / 1.9f), t.c * .35f, t.h) else Tone(bg.l - abs(d) / 1.9f, if (plain) maxOf(t.c, bg.c) else minOf(t.c * 1.05f, .14f), if (t.c < .006f) b.h else t.h)) }
            // What pops up lies above the keys: at night that is lighter.
            if (night) { val k = Tone.of(o[Part.KEY.ordinal]); if (Tone.of(o[Part.POP.ordinal]).l < k.l + .05f) put(Part.POP, Tone(k.l + .06f, k.c, k.h)) }
            for (k in listOf(Part.ACCENT, Part.TRAIL)) { val a = at(k); put(k, if (night) Tone(if (a.l > .72f) minOf(a.l, .88f) else (1.31f - a.l).coerceIn(.72f, .85f), minOf(a.c, .15f), a.h) else Tone(if (a.l < .62f) maxOf(a.l, .4f) else (1.31f - a.l).coerceIn(.45f, .6f), a.c * 1.1f, a.h)) }
            val a = o[Part.ACCENT.ordinal]; if (Tone.contrast(o[Part.ENTER.ordinal], a) < 4.5f) o[Part.ENTER.ordinal] = enter(a)
            for (k in listOf(Part.INK, Part.TEXT, Part.FNTEXT, Part.HINT)) { val t = at(k); put(k, Tone(if (night) (1.16f - t.l).coerceIn(if (k == Part.HINT) .7f else .82f, .95f) else (1.16f - t.l).coerceIn(.2f, if (k == Part.HINT) .52f else .42f), t.c, t.h)) }
            return o
        }
        /** Candidates are read on two colours. If those are too different for that, the highlight gives in. */
        private fun calm(p: IntArray, ink: Int?) { val i = Part.CHIP.ordinal; val c = p[i]; val b = p[0]; val w = ink ?: if (Tone.contrast(-1, b) > Tone.contrast(Color.BLACK, b)) -1 else Color.BLACK; var x = 0f; while (x < 1f && Tone.contrast(w, p[i]) < 5.5f) { x += .1f; p[i] = Theme.mix(c, b, x) } }
        /** Makes sure that text nobody chose the colour of ([fixed] was chosen) can be read. */
        fun settle(p: IntArray, fixed: Set<Part>) {
            if (Part.CHIP !in fixed) calm(p, if (Part.INK in fixed) p[Part.INK.ordinal] else null)
            for (k in Part.entries) { if (k.text && k !in fixed) p[k.ordinal] = Tone.readable(p[k.ordinal], if (k == Part.ENTER) k.clear else k.clear + 1f, *k.on.map { p[it.ordinal] }.toIntArray()) }
        }
        private const val BLUE = 4.49f // radians
    }
}

/** The colours to choose from. An empty id stands for the app's own ones, or those of the wallpaper. */
object Looks {
    private fun c(x: Long) = (x or 0xFF000000).toInt()
    val builtin = listOf(
        Look("p_snow", "", false, mapOf(Part.BG to c(0xFFFFFF), Part.KEY to c(0xF2F3F6), Part.FN to c(0xE3E6EC), Part.ACCENT to c(0x3F6FD8), Part.INK to c(0x1B1B1F), Part.TEXT to c(0x1B1B1F)), label = S.look_snow),
        Look("p_gold", "", false, mapOf(Part.BG to c(0xFAF0E2), Part.KEY to c(0xFFFDF9), Part.FN to c(0xEBD3AC), Part.ACCENT to c(0x574E68), Part.INK to c(0x322B36), Part.TEXT to c(0x322B36)), label = S.girl_gold),
        Look("p_silver", "", true, mapOf(Part.BG to c(0x211F30), Part.KEY to c(0x363349), Part.FN to c(0x4E4966), Part.ACCENT to c(0xE0C48C), Part.INK to c(0xF1EAF3), Part.TEXT to c(0xF1EAF3)), label = S.girl_silver),
        Look("p_sakura", "", false, mapOf(Part.BG to c(0xFBE9EF), Part.ACCENT to c(0xC04F78)), label = S.look_sakura),
        Look("p_matcha", "", false, mapOf(Part.BG to c(0xEDF2E0), Part.ACCENT to c(0x587A35)), label = S.look_matcha),
        Look("p_mikan", "", false, mapOf(Part.BG to c(0xFDEFE0), Part.ACCENT to c(0xC2601A)), label = S.look_mikan),
        Look("p_ajisai", "", false, mapOf(Part.BG to c(0xECEAFA), Part.ACCENT to c(0x655BB5)), label = S.look_ajisai),
        Look("p_sumi", "", false, mapOf(Part.BG to c(0xEDEDED), Part.ACCENT to c(0x333333)), label = S.look_sumi))
    private var from = ""; private var mine: List<Look> = emptyList()
    val custom: List<Look> get() { val s = Prefs.looks; if (s != from) { mine = runCatching { val a = JSONArray(s); List(a.length()) { runCatching { Look.fromJson(a.getJSONObject(it)) }.getOrNull() }.filterNotNull() }.getOrDefault(emptyList()); from = s }; return mine }
    fun byId(id: String): Look? = if (id.isEmpty()) null else builtin.find { it.id == id } ?: custom.find { it.id == id }
    /** Null for the app's own colours, or those of the wallpaper. */
    val now get() = byId(Prefs.look)
    private fun store(l: List<Look>) { Prefs.looks = JSONArray(l.map { it.toJson() }).toString() }
    fun save(l: Look) { val a = custom; val i = a.indexOfFirst { it.id == l.id }; store(if (i < 0) a + l else a.toMutableList().also { it[i] = l }) }
    fun delete(id: String) { if (Prefs.look == id) Prefs.look = ""; store(custom.filter { it.id != id }) }
    /** A place of its own for a new one, and a name nobody has yet. */
    fun fresh(l: Look, name: String = l.name): Look { val names = (builtin + custom).map { it.name }; var n = name; var i = 2; while (n in names) n = "$name ${i++}"; var t = System.currentTimeMillis(); while (byId("c$t") != null) t++; return l.copy(id = "c$t", name = n) }
}
