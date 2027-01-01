package dev.typemore.ime.ime

import dev.typemore.ime.Prefs

/**
 * What mail addresses end in: the usual domains, and those the user has typed. The engine knows words, and neither the @ nor the full
 * stops are part of any, so these are found by the characters in front of the cursor instead. Only the domain is ever kept, never whose
 * address it was. Used on the thread of the [Controller].
 */
object Mails {
    private val USUAL = listOf("gmail.com", "outlook.com", "qq.com", "icloud.com", "163.com", "hotmail.com", "126.com", "yahoo.com", "foxmail.com", "proton.me", "live.com", "sina.com", "139.com", "yeah.net", "aliyun.com", "189.cn", "sohu.com", "me.com", "msn.com", "yahoo.co.jp", "docomo.ne.jp", "ezweb.ne.jp", "au.com", "softbank.ne.jp", "protonmail.com", "gmx.com", "fastmail.com", "zoho.com", "naver.com")
    /** At once: for an address without any domain yet, and with the beginning of one. */ private const val FIRST = 6; private const val LATER = 4
    private val WHOLE = Regex("""[A-Za-z0-9._%+-]+@(${Often.DOMAIN})\.?""")
    private val known = Often(50, { Prefs.mailDomains }) { Prefs.mailDomains = it }

    /** What an address may consist of. */
    fun part(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "@.-_+%"
    /** The domain of an address that is complete. */
    fun domain(address: String) = WHOLE.matchEntire(address)?.groupValues?.get(1)?.lowercase()
    private fun all() = known.best() + (USUAL - known.all().map { it.first }.toSet())

    fun used(domain: String) = known.used(domain)
    /** Not to be offered any more. Typed in full it comes back. */
    fun forget(domain: String) = known.forget(domain, domain in USUAL)

    /**
     * What may come next after [tail] and the letters [typed] that are still being composed: whole domains, or with an @ in front of them as long as there is none.
     * [field]: addresses are all that is typed here. [nine]: see [Often.goesOn].
     */
    fun find(tail: String, typed: String, field: Boolean, nine: Boolean): List<Tip> {
        val at = tail.lastIndexOf('@'); if (at < 0 && !field || !typed.all { part(it) && it != '@' }) return emptyList()
        if (at < 0) return if (tail.isEmpty() && typed.isEmpty() || nine && typed.isNotEmpty()) emptyList() else all().take(FIRST).map { Tip("@$it", true) }
        val front = tail.substring(at + 1); val v = if (front.isNotEmpty() || typed.isNotEmpty()) all().filter { Often.goesOn(it, front, typed, nine) }.take(LATER) else if (at > 0 || field) all().take(FIRST) else emptyList()
        return v.map { Tip(it, false, front.length) }
    }
}
