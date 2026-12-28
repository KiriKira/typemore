package dev.typemore.ime.ui

import dev.typemore.ime.Prefs
import java.util.Locale
import kotlin.math.abs

/**
 * What it costs on top, or less, to take one letter key for another beside it, in the engine's units: below 0 the second one was more likely meant than
 * the distance alone says. Nothing is set unless somebody accepted it, and then nothing changes at all.
 */
object Pairs {
    const val MOST = 2f
    private val ROWS = arrayOf("qwertyuiop", "asdfghjkl", "zxcvbnm"); private val SHIFT = floatArrayOf(0f, .5f, 1.5f)
    private fun at(c: Char): Pair<Float, Int>? { for ((r, s) in ROWS.withIndex()) { val i = s.indexOf(c); if (i >= 0) return i + SHIFT[r] to r }; return null }
    /** Whether the two are neighbours on a keyboard with 26 letters. */
    fun beside(a: Char, b: Char): Boolean { val p = at(a) ?: return false; val q = at(b) ?: return false; return a != b && abs(p.first - q.first) < 1.1f && abs(p.second - q.second) < 2 }

    private var from: String? = null; private var table: FloatArray? = null
    /** What is set, by the two letters: the one that was hit, then the one that was meant. */
    fun read(): Map<String, Float> { val m = LinkedHashMap<String, Float>(); for (l in Prefs.pairs.split(',')) { val (k, v) = l.split(':').takeIf { it.size == 2 } ?: continue; val f = v.toFloatOrNull()?.takeIf { it.isFinite() } ?: continue; if (k.length == 2 && beside(k[0], k[1])) m[k] = f.coerceIn(-MOST, MOST) }; return m }
    fun write(m: Map<String, Float>) = m.filter { it.value != 0f }.entries.joinToString(",") { "${it.key}:${"%.2f".format(Locale.ROOT, it.value)}" }
    /** By what the engine calls the keys. On the thread that draws. */
    fun cost(hit: Int, meant: Int): Float {
        val s = Prefs.pairs; if (s != from) { from = s; table = read().takeIf { it.isNotEmpty() }?.let { m -> FloatArray(26 * 26).also { t -> for ((k, v) in m) t[(k[0] - 'a') * 26 + (k[1] - 'a')] = v } } }
        val t = table ?: return 0f; val a = hit - 'a'.code; val b = meant - 'a'.code; return if (a in 0..25 && b in 0..25) t[a * 26 + b] else 0f
    }
}
