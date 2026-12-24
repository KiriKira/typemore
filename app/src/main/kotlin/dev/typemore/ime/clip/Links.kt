package dev.typemore.ime.clip

import dev.typemore.ime.Prefs
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cleans the links in whatever was copied: LinkRules has the rules built in, the settings those made by hand.
 * [clean] never waits. Short links it does not know yet come back in a list, for [follow] to ask about on some other thread.
 */
object Links {
    class Done(@JvmField val text: String, /** Links in it that a rule wants followed first. */ @JvmField val short: List<String>, /** Names of the rules that did something. */ @JvmField val used: List<String>)

    /** Those made by hand come first: one that sends x.com somewhere else wins over the one built in. */
    private class Chosen(val off: String, val own: String) { val mine = runCatching { val a = JSONArray(own); List(a.length()) { LinkRule.of(a.getJSONObject(it), "own$it") } }.getOrDefault(emptyList()); val gone = off.split(',').toHashSet(); val live = mine.filter { it.on && it.trouble() == null } + LinkRules.all.filter { it.id !in gone } }
    @Volatile private var set: Chosen? = null
    private fun now(): Chosen { val off = Prefs.linksOff; val own = Prefs.linksOwn; set?.let { if (it.off == off && it.own == own) return it }; return Chosen(off, own).also { set = it } }
    val own get() = now().mine
    fun store(l: List<LinkRule>) { Prefs.linksOwn = JSONArray(l.map { it.toJson() }).toString() }
    fun on(id: String) = id !in now().gone
    fun turn(id: String, on: Boolean) { val s = LinkRules.all.map { it.id }.distinct().filter { if (it == id) !on else it in now().gone }; Prefs.linksOff = s.joinToString(",") }

    /** Where links that were followed lead. */
    private val known = object : LinkedHashMap<String, String>(32, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = size > 200 }
    private fun leads(u: String) = synchronized(known) { known[u] }

    /** With [html] it is the source of a page, where an ampersand has a name. */
    fun clean(text: String, html: Boolean = false, rules: List<LinkRule> = now().live): Done {
        var from = text.indexOf("://"); if (from < 0 || rules.isEmpty()) return Done(text, emptyList(), emptyList())
        val short = ArrayList<String>(); val used = LinkedHashSet<String>(); var out: StringBuilder? = null; var copied = 0
        while (from >= 0) {
            val a = begin(text, from); if (a < 0) { from = text.indexOf("://", from + 3); continue }
            val b = end(text, from + 3, html); val was = text.substring(a, b); val url = if (html) was.replace("&amp;", "&") else was; val got = if (b > from + 3) one(url, rules, short, used) else url
            if (got != url) { val o = out ?: StringBuilder(text.length).also { out = it }; o.append(text, copied, a).append(if (html) got.replace("&", "&amp;") else got); copied = b }
            from = text.indexOf("://", maxOf(b, from + 3))
        }
        return Done(out?.append(text, copied, text.length)?.toString() ?: text, short, used.toList())
    }
    private fun one(url: String, rules: List<LinkRule>, short: MutableList<String>, used: MutableSet<String>): String {
        var l = Link.parse(url) ?: return url; var jumps = 0
        // Where a link leads other rules apply, so every jump starts over.
        again@ while (true) {
            for (r in rules) {
                if (!r.fits(l)) continue
                if (r.unwrap.isNotEmpty()) { val t = l.param(r.unwrap)?.takeIf(::web)?.let(Link::parse); if (t != null && jumps++ < JUMPS) { used += r.name; l = t; continue@again } }
                if (r.expand && jumps < JUMPS) { val u = l.toString(); val t = leads(u)?.let(Link::parse); if (t == null) { short += u; return u }; jumps++; used += r.name; l = t; continue@again }
                val n = try { r.apply(l) } catch (_: RuntimeException) { l } catch (_: StackOverflowError) { l }; if (n !== l) { used += r.name; l = n }
            }
            return l.toString()
        }
    }
    private fun web(s: String) = s.startsWith("http://", true) || s.startsWith("https://", true)
    /** Where the link with "://" at [i] begins, or -1 for anything but the web. */
    private fun begin(s: String, i: Int): Int { val n = if (s.regionMatches(i - 5, "https", 0, 5, true)) 5 else if (s.regionMatches(i - 4, "http", 0, 4, true)) 4 else return -1; val c = if (i > n) s[i - n - 1] else ' '; return if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '+' || c == '-' || c == '.') -1 else i - n }
    /** Texts from apps go on right behind a link in another script, and sentences end in marks that are not part of it. */
    private fun end(s: String, from: Int, html: Boolean): Int {
        var i = from; var round = 0; var square = 0
        while (i < s.length) { val c = s[i]; if (c <= ' ' || c > '~' || c in "<>\"'`\\|^{}") break
            when (c) { '(' -> round++; ')' -> if (--round < 0) break; '[' -> square++; ']' -> if (--square < 0) break; '&' -> if (html && !s.startsWith("&amp;", i) && ENTITY.any { s.startsWith(it, i) }) break }; i++ }
        while (i > from && s[i - 1] in ".,;:!?*" && !(html && s.startsWith("&amp;", i - 5))) i--; return i
    }
    private val ENTITY = arrayOf("&#", "&quot;", "&lt;", "&gt;", "&nbsp;", "&apos;")

    /** Asks where [short] lead, on this thread and for [LIMIT] at most. What [clean] says next may lead further. Whether there is any news. */
    fun follow(short: List<String>, until: Long = System.nanoTime() + LIMIT): Boolean {
        var news = false; for (u in short.distinct().take(8)) { if (System.nanoTime() > until) break; val t = runCatching { ask(u) }.getOrNull() ?: continue; synchronized(known) { known[u] = t }; news = true }; return news
    }
    /** [texts] once more, until nothing in them is short any longer or nobody answers. */
    fun settle(texts: List<Pair<String, Boolean>>, rules: List<LinkRule> = now().live): Boolean { val until = System.nanoTime() + LIMIT; var news = false; for (i in 0 until JUMPS) { val s = texts.flatMap { clean(it.first, it.second, rules).short }; if (s.isEmpty() || !follow(s, until)) break; news = true }; return news }

    /**
     * One step only, so that nobody but the short link's own site is ever asked: where that leads is not opened.
     * It gets no cookies, and not the model of the phone either, which Android would put into the header.
     */
    private fun ask(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 4_000; c.readTimeout = 4_000; c.instanceFollowRedirects = false; c.useCaches = false; c.setRequestProperty("User-Agent", "okhttp/4.12.0"); val code = c.responseCode
            val to = if (code in 300..399) c.getHeaderField("Location") else if (code == 200 && Link.parse(url)!!.host.endsWith("tb.cn", true)) c.inputStream.use { s -> val b = ByteArray(65536); var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; PAGE.find(String(b, 0, n))?.groupValues?.get(1) } else null
            return to?.let { URL(URL(url), it).toString() }?.takeIf { web(it) && it != url }
        } finally { c.disconnect() }
    }
    /** Taobao answers with a page that has the address in a script. */
    private val PAGE = Regex("var url = '(https?://[^']+)'"); private const val JUMPS = 6; private const val LIMIT = 10_000_000_000L
}
