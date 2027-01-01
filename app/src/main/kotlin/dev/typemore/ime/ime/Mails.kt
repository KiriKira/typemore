package dev.typemore.ime.ime

import dev.typemore.ime.Prefs

/**
 * What mail addresses end in: the usual domains, and those the user has typed. The engine knows words, and neither the @ nor the full
 * stops are part of any, so these are found by the characters in front of the cursor instead. Only the domain is ever kept, never whose
 * address it was. Used on the thread of the [Controller].
 */
object Mails {
    private val USUAL = listOf("gmail.com", "outlook.com", "qq.com", "icloud.com", "163.com", "hotmail.com", "126.com", "yahoo.com", "foxmail.com", "proton.me", "live.com", "sina.com", "139.com", "yeah.net", "aliyun.com", "189.cn", "sohu.com", "me.com", "msn.com", "yahoo.co.jp", "docomo.ne.jp", "ezweb.ne.jp", "au.com", "softbank.ne.jp", "protonmail.com", "gmx.com", "fastmail.com", "zoho.com", "naver.com")
    private const val MOST = 50; /** At once: for an address without any domain yet, and with the beginning of one. */ private const val FIRST = 6; private const val LATER = 4
    private val WHOLE = Regex("""[A-Za-z0-9._%+-]+@((?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,24})\.?""")
    /** Longer than addresses are. */ private const val LONG = 100

    /** What an address may consist of. */
    fun part(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "@.-_+%"
    /** The address that [s] ends with, or what may become one. */
    fun tail(s: String) = s.takeLast(LONG).takeLastWhile(::part)
    /** The domain of an address that is complete. */
    fun domain(address: String) = WHOLE.matchEntire(address)?.groupValues?.get(1)?.lowercase()

    /** Domain and how often it was used, the last one first; 0 times is for those of [USUAL] that are not wanted. */
    private fun read() = Prefs.mailDomains.split(' ').mapNotNull { l -> val i = l.lastIndexOf(':'); if (i < 1) null else l.substring(0, i) to (l.substring(i + 1).toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null) }
    private fun write(v: List<Pair<String, Int>>) { Prefs.mailDomains = v.joinToString(" ") { "${it.first}:${it.second}" } }
    /** All there are, those used most first. Kept until what is stored changes. */
    private fun all(): List<String> { val s = Prefs.mailDomains; if (s != of) { val v = read(); val own = v.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }; list = own + (USUAL - v.map { it.first }.toSet()); of = s }; return list }
    private var of: String? = null; private var list = USUAL

    fun used(domain: String) { val v = read(); val n = v.firstOrNull { it.first == domain }?.second ?: 0; val all = listOf(domain to minOf(n + 1, 9999)) + v.filter { it.first != domain }
        // Of too many, the one goes that was used least and longest ago.
        write(if (all.size <= MOST) all else all - all.drop(1).filter { it.second > 0 }.let { o -> o.last { x -> x.second == o.minOf { it.second } } }) }
    /** Not to be offered any more. Typed in full it comes back. */
    fun forget(domain: String) { val v = read().filter { it.first != domain }; write(if (domain in USUAL) v + (domain to 0) else v) }

    /**
     * What may come next after [tail] and the letters [typed] that are still being composed: whole domains, or with an @ in front of them as long as there is none.
     * [field]: addresses are all that is typed here. [nine]: each of the letters stands for any on the same of the nine keys.
     */
    fun find(tail: String, typed: String, field: Boolean, nine: Boolean): List<String> {
        val at = tail.lastIndexOf('@'); if (at < 0 && !field || !typed.all { part(it) && it != '@' }) return emptyList()
        if (at < 0) return if (tail.isEmpty() && typed.isEmpty() || nine && typed.isNotEmpty()) emptyList() else all().take(FIRST).map { "@$it" }
        val from = tail.length - at - 1; val n = from + typed.length; if (n == 0) return if (at > 0 || field) all().take(FIRST) else emptyList()
        return all().filter { d -> d.length > n && d.regionMatches(0, tail, at + 1, from, true) && if (nine) typed.indices.all { d[from + it].isLetter() && key(d[from + it]) == key(typed[it]) } else d.startsWith(typed, from, true) }.take(LATER)
    }
    /** Which of the nine keys a letter is on. */
    private fun key(c: Char) = if (c.isDigit()) c else "22233344455566677778889999"[c.lowercaseChar() - 'a']
}
