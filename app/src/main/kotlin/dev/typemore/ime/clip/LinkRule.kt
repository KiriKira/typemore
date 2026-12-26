package dev.typemore.ime.clip

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import dev.typemore.ime.R.string as S
import dev.typemore.ime.listed
import dev.typemore.ime.str

/** An address in its parts, each of them exactly as it was written: what no rule touches comes out the same. */
class Link private constructor(private val scheme: String, private val user: String, @JvmField val host: String, private val port: String, @JvmField val path: String, @JvmField val query: String?, private val frag: String?) {
    /** What rules look at, worked out once. */ val site by lazy(LazyThreadSafetyMode.NONE) { host.lowercase() }; val steps by lazy(LazyThreadSafetyMode.NONE) { path.split('/').filter { it.isNotEmpty() } }
    /** What it says in the parameter [name]. */
    fun param(name: String) = query?.split('&')?.firstOrNull { decode(it.substringBefore('=')).equals(name, true) }?.let { decode(it.substringAfter('=', "")) }
    fun with(host: String = this.host, query: String? = this.query) = Link(scheme, user, host, if (host == this.host) port else "", path, query, frag)
    override fun toString() = "$scheme://$user$host$port$path${if (query == null) "" else "?$query"}${if (frag == null) "" else "#$frag"}"

    companion object {
        fun parse(s: String): Link? {
            val at = s.indexOf("://"); if (at < 0) return null; val a = at + 3; var e = a; while (e < s.length && s[e] != '/' && s[e] != '?' && s[e] != '#') e++
            val auth = s.substring(a, e); val u = auth.lastIndexOf('@') + 1; val c = auth.indexOf(':', u).let { if (it < 0) auth.length else it }; if (c == u) return null
            val f = s.indexOf('#', e).let { if (it < 0) s.length else it }; val q = s.indexOf('?', e).let { if (it < 0 || it > f) f else it }
            return Link(s.substring(0, at), auth.substring(0, u), auth.substring(u, c), auth.substring(c), s.substring(e, q), if (q < f) s.substring(q + 1, f) else null, if (f < s.length) s.substring(f + 1) else null)
        }
        /** Percent signs only. A plus stays one, and what is broken stays as it is. */
        fun decode(s: String): String { if ('%' !in s) return s; val o = java.io.ByteArrayOutputStream(s.length); var i = 0
            while (i < s.length) { val c = s[i]; val h = if (c == '%' && i + 2 < s.length) Character.digit(s[i + 1], 16) * 16 + Character.digit(s[i + 2], 16) else -1; if (h >= 0 && Character.digit(s[i + 1], 16) >= 0 && Character.digit(s[i + 2], 16) >= 0) { o.write(h); i += 3 } else { val n = if (c.isHighSurrogate() && i + 1 < s.length) 2 else 1; o.write(s.substring(i, i + n).toByteArray()); i += n } }; return o.toString("UTF-8") }
    }
}

/**
 * What happens to the links of one site, or of all. The rules that come with the app are nothing else: whatever one of them does, one made by hand can do.
 * First [jump] and [short] find out where a link really leads, and every rule gets to see that. Then the rest applies to the links that [where] names, in the order given here.
 *
 * [where] has a domain in each entry, which stands for everything below it too, and may go on with how the path begins.
 * A star there is any part of one segment. A domain that ends in one, "amazon.*", is that name in every country. An entry with "!" in front takes something out again. None at all means every link.
 */
class LinkRule(
    @JvmField val id: String, private val given: String, @JvmField val where: List<String>,
    /** Written like [where]. These sites are asked where the link leads. */ @JvmField val short: List<String> = emptyList(),
    /** Written like [where], with a question mark and the parameter that has the real address behind it. */ @JvmField val jump: List<String> = emptyList(),
    /** The only parameters that stay, or null for all. "p=1" means one with that value. */ @JvmField val keep: List<String>? = null, @JvmField val drop: List<String> = emptyList(),
    /** The domain it gets instead. */ @JvmField val host: String = "",
    /** Regular expressions over the whole link and what replaces them. Unless the first is found, none is used. */ @JvmField val swap: List<Pair<String, String>> = emptyList(),
    @JvmField val on: Boolean = true,
    /** Under which heading the settings have it; none for those made by hand. */ @JvmField val group: String = "",
    /** Its name in the resources, for those that came with the app. */ private val label: Int = 0,
) {
    val name get() = if (label != 0) str(label) else given
    private class Spot(s: String) { val not = s.startsWith("!"); private val t = s.removePrefix("!"); val host = t.substringBefore('/').lowercase(); private val below = ".$host"; private val name = if (host.endsWith(".*")) "." + host.dropLast(1) else null; private val path = t.substringAfter('/', "").split('/').filter { it.isNotEmpty() }
        private fun at(h: String): Boolean { if (name == null) return h == host || h.endsWith(below); val i = ".$h".lastIndexOf(name); if (i < 0) return false; val end = ".$h".substring(i + name.length).split('.'); return end.size <= 2 && end.all { it.length in 2..3 } }
        fun hit(l: Link): Boolean { if (!at(l.site)) return false; if (path.isEmpty()) return true; val p = l.steps; return p.size >= path.size && path.indices.all { like(path[it], p[it]) } } }
    private val spots = where.map(::Spot); private val asks = short.map(::Spot); private val turns = jump.map { Spot(it.substringBefore('?')) to it.substringAfter('?', "") }; private val any = spots.all { it.not }; private val exps by lazy(LazyThreadSafetyMode.PUBLICATION) { swap.map { Regex(it.first) to it.second } }

    /** The domains it is about, as [Rules] looks them up, or null if every link has to be tried. */
    val hosts: Set<String>? get() = if (any && (drop.isNotEmpty() || swap.isNotEmpty())) null else (spots.filter { !it.not } + asks + turns.map { it.first }).mapTo(HashSet()) { it.host }
    fun fits(l: Link): Boolean { var hit = any; for (s in spots) if (s.not) { if (s.hit(l)) return false } else if (!hit && s.hit(l)) hit = true; return hit }
    /** Whether the site has to be asked. */
    fun asks(l: Link) = asks.any { it.hit(l) }
    /** What the link itself says about where it leads. */
    fun turn(l: Link) = turns.firstNotNullOfOrNull { (s, name) -> if (s.hit(l)) l.param(name) else null }
    /** Everything but [short] and [jump]. Gives [l] itself back when there was nothing to do. */
    fun apply(l: Link): Link {
        var x = l; val q = l.query
        if (q != null && (keep != null || drop.isNotEmpty())) { val all = q.split('&'); val left = all.filter { p -> (keep == null || keep.any { named(it, p) }) && drop.none { named(it, p) } }; if (left.size < all.size) x = x.with(query = if (left.isEmpty()) null else left.joinToString("&")) }
        if (host.isNotEmpty() && !host.equals(x.host, true)) x = x.with(host = host)
        if (swap.isNotEmpty()) { val was = x.toString(); if (exps[0].first.containsMatchIn(was)) { var s = was; for ((r, to) in exps) s = r.replace(s, to); if (s != was) Link.parse(s)?.let { x = it } } }
        return x
    }

    fun turned(on: Boolean) = LinkRule(id, given, where, short, jump, keep, drop, host, swap, on, group, label)
    /** Why it cannot be used, or null. */
    fun trouble(): String? {
        for (w in where + short + jump.map { it.substringBefore('?') }) { val h = w.removePrefix("!").substringBefore('/'); if (!HOST.matches(h.removeSuffix(".*") + if (h.endsWith(".*")) ".com" else "")) return str(S.rule_bad_host, w) }
        for (j in jump) if (j.substringAfter('?', "").isEmpty()) return str(S.rule_bad_jump, j)
        if (short.isEmpty() && jump.isEmpty() && keep == null && drop.isEmpty() && host.isEmpty() && swap.isEmpty()) return str(S.rule_bad_empty)
        if (where.none { !it.startsWith("!") } && (keep != null || host.isNotEmpty())) return str(S.rule_bad_where)
        if (host.isNotEmpty() && !HOST.matches(host)) return str(S.rule_bad_host, host)
        for ((r, to) in swap) try { Regex(r).replace("https://example.com/", to) } catch (e: RuntimeException) { return str(S.rule_bad_regex, r.take(40)) }
        // Groups the replacement asks for only matter once the expression is found.
        for ((r, to) in swap) { val n = runCatching { java.util.regex.Pattern.compile(r).matcher("").groupCount() }.getOrDefault(0); if (GROUP.findAll(to).any { it.groupValues[1].toInt() > n }) return str(S.rule_bad_group, to.take(40)) }
        return null
    }
    /** What it does, in a few words. */
    fun sum() = listOfNotNull(if (short.isEmpty()) null else str(S.rule_does_short), if (jump.isEmpty()) null else str(S.rule_does_jump), if (keep == null) null else if (keep.isEmpty()) str(S.rule_does_bare) else str(S.rule_does_keep, keep.listed()), if (drop.isEmpty()) null else str(S.rule_does_drop, drop.listed()), if (host.isEmpty()) null else str(S.rule_does_host, host), if (swap.isEmpty()) null else str(S.rule_does_swap, swap.size)).joinToString(str(S.sep_part))

    fun toJson(): JSONObject = JSONObject().put("name", name).put("where", JSONArray(where)).apply { if (short.isNotEmpty()) put("short", JSONArray(short)); if (jump.isNotEmpty()) put("jump", JSONArray(jump)); if (keep != null) put("keep", JSONArray(keep)); if (drop.isNotEmpty()) put("drop", JSONArray(drop)); if (host.isNotEmpty()) put("host", host); if (swap.isNotEmpty()) put("swap", JSONArray(swap.map { JSONArray(listOf(it.first, it.second)) })); if (!on) put("on", false) }

    companion object {
        private val HOST = Regex("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)+"); private val GROUP = Regex("(?<!\\\\)\\$\\{?([0-9])")
        /** [p] is one parameter as it is written, with or without a value. */
        private fun named(t: String, p: String) = like(t, Link.decode(if ('=' in t) p else p.substringBefore('=')))
        /** Whether [s] is what [t] says, where a star stands for anything. */
        fun like(t: String, s: String): Boolean { var i = 0; var j = 0; var star = -1; var from = 0
            while (j < s.length) { if (i < t.length && t[i] == '*') { star = i++; from = j } else if (i < t.length && t[i].equals(s[j], true)) { i++; j++ } else if (star >= 0) { i = star + 1; j = ++from } else return false }
            while (i < t.length && t[i] == '*') i++; return i == t.length }

        private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it).trim() }.filter { it.isNotEmpty() }
        fun of(j: JSONObject, id: String) = LinkRule(id, j.optString("name").trim().take(60).ifEmpty { str(S.unnamed) }, j.optJSONArray("where").strings(), short = j.optJSONArray("short").strings(), jump = j.optJSONArray("jump").strings(), keep = if (j.has("keep")) j.optJSONArray("keep").strings() else null, drop = j.optJSONArray("drop").strings(), host = j.optString("host").trim(),
            swap = j.optJSONArray("swap").let { a -> if (a == null) emptyList() else List(a.length()) { i -> a.getJSONArray(i).let { it.getString(0) to it.getString(1) } } }, on = j.optBoolean("on", true))

        /** A rule of Tarnhelm's: a is its name, b and c are expressions and replacements, e the domain, f and g which parameters stay (0) or go (1); one that only has a domain follows redirects. */
        private fun tarnhelm(j: JSONObject, id: String): LinkRule { val name = j.optString("a").trim().replace('\n', ' ').take(60).ifEmpty { str(S.unnamed) }; val at = listOf(j.optString("e").trim()).filter { it.isNotEmpty() }
            j.optJSONArray("b")?.let { b -> val c = j.getJSONArray("c"); require(b.length() == c.length()); return LinkRule(id, name, emptyList(), swap = List(b.length()) { b.getString(it) to c.getString(it) }) }
            j.optJSONArray("g")?.let { g -> return if (j.optInt("f") == 0) LinkRule(id, name, at, keep = g.strings()) else LinkRule(id, name, at, drop = g.strings()) }
            return LinkRule(id, name, emptyList(), short = at) }

        /** Whatever rules there are in [text]: what [toJson] made, one or a list, or links and codes from Tarnhelm. Those that cannot be used are left out. */
        fun read(text: String, id: (Int) -> String): List<LinkRule> {
            val t = text.trim(); val out = ArrayList<LinkRule>(); fun add(f: () -> LinkRule) { runCatching(f).getOrNull()?.takeIf { it.trouble() == null }?.let { out += it } }
            if (t.startsWith("[")) { val a = runCatching { JSONArray(t) }.getOrNull() ?: return out; for (i in 0 until a.length()) add { of(a.getJSONObject(i), id(out.size)) } }
            else if (t.startsWith("{")) add { of(JSONObject(t), id(0)) }
            else for (m in CODE.findAll(t)) add { tarnhelm(JSONObject(String(Base64.getMimeDecoder().decode(Link.decode(m.groupValues[1]).replace('-', '+').replace('_', '/')))), id(out.size)) }
            return out
        }
        /** All of them begin with {", which is eyJ in this code. */
        private val CODE = Regex("(?<![A-Za-z0-9])(eyJ[A-Za-z0-9+/=_%-]+)")
    }
}

/** Rules in their order, found by the domain of a link: however many there are, a link only meets those about its own site. */
class Rules(@JvmField val list: List<LinkRule>) {
    private val at = HashMap<String, ArrayList<Int>>(); private val every = ArrayList<Int>(); private val none = emptyList<LinkRule>(); private var stars = false
    init { for ((i, r) in list.withIndex()) { val h = r.hosts; if (h == null) every += i else for (x in h) { at.getOrPut(x) { ArrayList(2) } += i; if (x.endsWith(".*")) stars = true } } }
    fun of(l: Link): List<LinkRule> {
        val h = l.site; var one: List<Int>? = null; var all: java.util.TreeSet<Int>? = null
        fun add(x: List<Int>?) { if (x.isNullOrEmpty()) return; val o = one; if (o == null) one = x else (all ?: java.util.TreeSet(o).also { all = it }).addAll(x) }
        add(every); var i = 0
        while (true) { add(at[if (i == 0) h else h.substring(i)]); val dot = h.indexOf('.', i); if (dot < 0) break; if (stars) add(at[h.substring(i, dot) + ".*"]); i = dot + 1 }
        return (all ?: one ?: return none).map { list[it] }
    }
}
