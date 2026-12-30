package dev.typemore.ime.ime

import dev.typemore.ime.Prefs

/**
 * How the typing goes, in four numbers a day: keys, how often one was taken back, candidates chosen, and how many of them were the first.
 * And which sounds of pinyin are mixed up, over a longer time. Nothing is counted in passwords and in private mode. Used on the thread of the [Controller].
 */
object Habits {
    const val PAIRS = 9; /** Syllables. */ private const val LONG = 20_000
    const val DAYS = 60; /** Fewer keys or candidates than this say nothing. */ const val FEW = 50
    class Day(@JvmField val day: Long, @JvmField var keys: Int = 0, @JvmField var back: Int = 0, @JvmField var picks: Int = 0, @JvmField var first: Int = 0)
    private var today: Day? = null; private var dirty = false
    private fun date() = java.time.LocalDate.now().toEpochDay()
    fun read(): List<Day> = Prefs.days.split(';').mapNotNull { l -> val f = l.split(','); if (f.size != 5) null else { val n = f.map { it.toLongOrNull()?.takeIf { x -> x in 0..Int.MAX_VALUE } ?: return@mapNotNull null }; Day(n[0], n[1].toInt(), n[2].toInt(), n[3].toInt(), n[4].toInt()) } }
    private fun now(): Day { val d = date(); today?.let { if (it.day == d) return it }; save(); return (read().firstOrNull { it.day == d } ?: Day(d)).also { today = it } }
    fun key() { now().keys++; dirty = true }
    fun back() { now().back++; dirty = true }
    fun pick(i: Int) { val d = now(); d.picks++; if (i == 0) d.first++; dirty = true }
    /** For each pair in the order of the settings: how often it mattered, and how often the wrong one of the two was typed first; and the syllables in all. */
    class Sounds(val seen: IntArray = IntArray(PAIRS), val mixed: IntArray = IntArray(PAIRS), var syllables: Int = 0)
    private var heard: Sounds? = null
    fun sounds(): Sounds { val v = Prefs.sounds.split(',').mapNotNull { it.toIntOrNull()?.takeIf { x -> x >= 0 } }; return if (v.size != 2 * PAIRS + 1) Sounds() else Sounds(IntArray(PAIRS) { v[it] }, IntArray(PAIRS) { v[PAIRS + it] }, v[2 * PAIRS]) }
    /** What [dev.typemore.ime.engine.Native.sounds] says. What was long ago counts less and less, as people change. */
    fun heard(v: IntArray) { if (v.size != 2 * PAIRS + 1) return; val s = heard ?: sounds().also { heard = it }; for (i in 0 until PAIRS) { s.seen[i] += v[i]; s.mixed[i] += v[PAIRS + i] }; s.syllables += v[2 * PAIRS]
        if (s.syllables > LONG) { for (i in 0 until PAIRS) { s.seen[i] /= 2; s.mixed[i] /= 2 }; s.syllables /= 2 } }
    fun save() { heard?.let { s -> heard = null; Prefs.sounds = (s.seen + s.mixed + s.syllables).joinToString(",") }; val t = today; if (!dirty || t == null) return; dirty = false; Prefs.days = (read().filter { it.day != t.day } + t).sortedBy { it.day }.takeLast(DAYS).joinToString(";") { "${it.day},${it.keys},${it.back},${it.picks},${it.first}" } }
    /** What is stored was exchanged or removed. */ fun drop() { today = null; dirty = false; heard = null }
    /** All of the [n] days that end [ago] days before today, as one. */
    fun over(n: Int, ago: Int = 0): Day { val to = date() - ago; val r = Day(to); for (d in read()) if (d.day in to - n + 1..to) { r.keys += d.keys; r.back += d.back; r.picks += d.picks; r.first += d.first }; return r }
}
