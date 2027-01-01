package dev.typemore.ime.ime

/** A candidate that the engine knows nothing of, because it is more than a word: a domain, or a part of an address. */
class Tip(@JvmField val text: String, /** It goes behind what is being composed, instead of in its place. */ @JvmField val behind: Boolean, /** So many characters of it are in front of that already. */ @JvmField val have: Int = 0)

/** Domains and how often each was used, the last one first, kept in a setting as "name:times". 0 times is for what comes with the app and is not wanted. */
internal class Often(private val most: Int, private val get: () -> String, private val set: (String) -> Unit) {
    private var of: String? = null; private var list = emptyList<Pair<String, Int>>()
    fun all(): List<Pair<String, Int>> { val s = get(); if (s != of) { list = s.split(' ').mapNotNull { l -> val i = l.lastIndexOf(':'); if (i < 1) null else l.substring(0, i) to (l.substring(i + 1).toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null) }; of = s }; return list }
    private fun write(v: List<Pair<String, Int>>) = set(v.joinToString(" ") { "${it.first}:${it.second}" })
    /** Those used most first. */
    fun best() = all().filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
    fun unwanted() = all().filter { it.second == 0 }.map { it.first }
    fun used(name: String) { val v = all(); val n = v.firstOrNull { it.first == name }?.second ?: 0; val new = listOf(name to minOf(n + 1, 9999)) + v.filter { it.first != name }
        // Of too many, the one goes that was used least and longest ago.
        val old = new.drop(1).filter { it.second > 0 }; write(if (new.size <= most || old.isEmpty()) new else new - old.last { x -> x.second == old.minOf { it.second } }) }
    fun forget(name: String, usual: Boolean) { val v = all().filter { it.first != name }; write(if (usual) v + (name to 0) else v) }
    fun want(names: Collection<String>) { val v = all(); if (v.any { it.second == 0 && it.first in names }) write(v.filter { it.second > 0 || it.first !in names }) }

    companion object {
        /** A domain as it has to look. */
        const val DOMAIN = """(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,24}"""
        /** Whether [d] goes on from [front] and the letters [typed] behind it. [nine]: each of these stands for any on the same of the nine keys. */
        fun goesOn(d: String, front: String, typed: String, nine: Boolean): Boolean { val n = front.length; return d.length > n + typed.length && d.startsWith(front, true) && if (nine) typed.indices.all { d[n + it].isLetter() && key(d[n + it]) == key(typed[it]) } else d.startsWith(typed, n, true) }
        /** Which of the nine keys a letter is on. */
        private fun key(c: Char) = if (c.isDigit()) c else "22233344455566677778889999"[c.lowercaseChar() - 'a']
    }
}
