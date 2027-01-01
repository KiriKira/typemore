package dev.typemore.ime.ime

import dev.typemore.ime.Prefs

/**
 * What helps with the address of a web page: the sites that the user has gone to by typing them, and the parts that all addresses share.
 * Of an address only the site is kept. Used on the thread of the [Controller].
 */
object Sites {
    private val ENDS = listOf("com", "cn", "org", "net", "jp", "io", "dev", "app", "ai", "me", "tv", "cc", "info", "xyz", "co", "gov", "edu", "tw", "hk", "de", "uk", "fr")
    /** What goes on behind some of them: example.com.cn. */ private val MORE = mapOf("com" to listOf("cn", "tw", "hk", "au", "br"), "co" to listOf("jp", "uk", "kr"), "ne" to listOf("jp"), "org" to listOf("cn", "uk"), "gov" to listOf("cn"), "edu" to listOf("cn"))
    private const val HTTPS = "https://"
    private val FRONT = Regex("(https?://)?(www\\.)?", RegexOption.IGNORE_CASE); private val WHOLE = Regex("(?:https?://)?(?:www\\.)?(${Often.DOMAIN})(?::\\d+)?(?:[/?#].*)?", RegexOption.IGNORE_CASE); private val SITE = Regex(Often.DOMAIN)
    /** Files, and libraries that are named like one. People search for these, and there are no such domains. */
    private val FILES = setOf("js", "jsx", "tsx", "css", "html", "htm", "txt", "json", "xml", "yml", "yaml", "csv", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "png", "jpg", "jpeg", "gif", "webp", "svg", "mp3", "mp4", "mkv", "exe", "dll", "apk", "jar", "iso", "rar", "java", "cpp", "vue", "php")
    private val known = Often(100, { Prefs.sites }) { Prefs.sites = it }

    fun part(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in ".-_:/?#=&%~@+,;!$'()*[]"
    /** The site of an address that is complete. */
    fun site(address: String) = WHOLE.matchEntire(address)?.groupValues?.get(1)?.lowercase()?.takeIf { it.substringAfterLast('.') !in FILES }

    fun used(address: String) { val s = site(address) ?: return; known.want(listOfNotNull("." + s.substringAfterLast('.'), "/".takeIf { '/' in address.substringAfter("//") }, HTTPS.takeIf { address.startsWith(HTTPS, true) })); known.used(s) }
    /** Not to be offered any more. Typed in full it comes back. */
    fun forget(text: String) = if (SITE.matches(text)) known.forget(text, false) else known.forget(if (text[0].isLetter() && text != HTTPS) ".$text" else text, true)

    /** What may come next after [tail] and the letters [typed] that are still being composed. [ends]: the latter are meant as letters, and not as pinyin. [nine]: see [Often.goesOn]. */
    fun find(tail: String, typed: String, ends: Boolean, nine: Boolean): List<Tip> {
        if (tail.isEmpty() && typed.isEmpty() || !typed.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) return emptyList()
        val never = known.unwanted(); val out = ArrayList<Tip>(); val front = FRONT.matchAt(tail, 0)!!.value; val host = tail.substring(front.length)
        if (host.all { it.isLetterOrDigit() || it in ".-" }) {
            val own = known.best(); for (s in own.filter { if (host.isEmpty() && typed.isEmpty()) true else Often.goesOn(it, host, typed, nine) }.take(3)) out += Tip(s, false, host.length)
            if (ends) { val dot = host.lastIndexOf('.'); val all = host + typed
                if (dot < 0) { if (front.length < tail.length + typed.length && all.length > 1 && all.any(Char::isLetter)) endings(own, never).take(3).forEach { out += Tip(".$it", true) } }
                else { val last = host.substring(dot + 1); val before = host.substring(0, dot).substringAfterLast('.').lowercase(); val v = MORE[before]?.takeIf { '.' in host.substring(0, dot) } ?: endings(own, never)
                    if (site(all) != null && (all.substringAfterLast('.').lowercase() in ENDS || all.lowercase() in own) && "/" !in never) out += Tip("/", true)
                    if (dot > 0) v.filter { Often.goesOn(it, last, typed, false) }.take(4).forEach { out += Tip(it, false, last.length) } } }
        }
        if (front.isEmpty() && HTTPS !in never && !nine && Often.goesOn(HTTPS, tail, typed, false)) out += Tip(HTTPS, false, tail.length)
        return out.distinctBy { it.text }
    }
    /** The commonest one, then those of sites that are gone to. */
    private fun endings(own: List<String>, never: List<String>) = (ENDS.take(1) + own.map { it.substringAfterLast('.') } + ENDS).distinct().filter { ".$it" !in never }
}
