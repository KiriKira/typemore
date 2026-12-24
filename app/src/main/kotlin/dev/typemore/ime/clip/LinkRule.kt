package dev.typemore.ime.clip

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** An address in its parts, each of them exactly as it was written: what no rule touches comes out the same. */
class Link private constructor(private val scheme: String, private val user: String, @JvmField val host: String, private val port: String, @JvmField val path: String, @JvmField val query: String?, private val frag: String?) {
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
 * What happens to one kind of link. Whatever is set applies, in the order given here.
 *
 * [where] has a domain in each entry, which stands for everything below it too, and may go on with how the path begins.
 * A star there is any part of one segment. An entry with "!" in front takes something out again. None at all means every link.
 */
class LinkRule(
    @JvmField val id: String, @JvmField val name: String, @JvmField val where: List<String>,
    /** The parameter that holds the address the link really leads to. */ @JvmField val unwrap: String = "",
    /** The site is asked where the link leads. */ @JvmField val expand: Boolean = false,
    /** The only parameters that stay, or null for all. "p=1" means one with that value. */ @JvmField val keep: List<String>? = null, @JvmField val drop: List<String> = emptyList(),
    /** The domain it gets instead. */ @JvmField val host: String = "",
    /** Regular expressions over the whole link and what replaces them. Unless the first is found, none is used. */ @JvmField val swap: List<Pair<String, String>> = emptyList(),
    @JvmField val on: Boolean = true,
    /** Of those built in: under which heading the settings have it. */ @JvmField val group: String = "",
) {
    private class Spot(s: String) { val not = s.startsWith("!"); private val t = s.removePrefix("!"); private val host = t.substringBefore('/').lowercase(); private val below = ".$host"; private val path = t.substringAfter('/', "").split('/').filter { it.isNotEmpty() }
        fun hit(h: String, l: Link): Boolean { if (h != host && !h.endsWith(below)) return false; if (path.isEmpty()) return true; val p = l.path.split('/').filter { it.isNotEmpty() }; return p.size >= path.size && path.indices.all { like(path[it], p[it]) } } }
    private val spots = where.map(::Spot); private val any = spots.all { it.not }; private val exps by lazy(LazyThreadSafetyMode.PUBLICATION) { swap.map { Regex(it.first) to it.second } }

    fun fits(l: Link): Boolean { val h = l.host.lowercase(); var hit = any; for (s in spots) if (s.not) { if (s.hit(h, l)) return false } else if (!hit && s.hit(h, l)) hit = true; return hit }
    /** Everything but [unwrap] and [expand]. Gives [l] itself back when there was nothing to do. */
    fun apply(l: Link): Link {
        var x = l; val q = l.query
        if (q != null && (keep != null || drop.isNotEmpty())) { val all = q.split('&'); val left = all.filter { p -> (keep == null || keep.any { named(it, p) }) && drop.none { named(it, p) } }; if (left.size < all.size) x = x.with(query = if (left.isEmpty()) null else left.joinToString("&")) }
        if (host.isNotEmpty() && !host.equals(x.host, true)) x = x.with(host = host)
        if (swap.isNotEmpty()) { val was = x.toString(); if (exps[0].first.containsMatchIn(was)) { var s = was; for ((r, to) in exps) s = r.replace(s, to); if (s != was) Link.parse(s)?.let { x = it } } }
        return x
    }

    fun turned(on: Boolean) = LinkRule(id, name, where, unwrap, expand, keep, drop, host, swap, on, group)
    /** Why it cannot be used, or null. */
    fun trouble(): String? {
        for (w in where) { val h = w.removePrefix("!").substringBefore('/'); if (!HOST.matches(h)) return "“$w”不是有效的域名" }
        if (!expand && keep == null && drop.isEmpty() && host.isEmpty() && swap.isEmpty()) return "还没有设置要做什么"
        if (where.none { !it.startsWith("!") } && (expand || keep != null || host.isNotEmpty())) return "请填写网站"
        if (host.isNotEmpty() && !HOST.matches(host)) return "“$host”不是有效的域名"
        for ((r, to) in swap) try { Regex(r).replace("https://example.com/", to) } catch (e: RuntimeException) { return "正则“${r.take(40)}”有误" }
        // Groups the replacement asks for only matter once the expression is found.
        for ((r, to) in swap) { val n = runCatching { java.util.regex.Pattern.compile(r).matcher("").groupCount() }.getOrDefault(0); if (GROUP.findAll(to).any { it.groupValues[1].toInt() > n }) return "“${to.take(40)}”用到了正则里没有的分组" }
        return null
    }
    /** What it does, in a few words. */
    fun sum() = listOfNotNull(if (expand) "展开短链" else null, if (keep == null) null else if (keep.isEmpty()) "去掉所有参数" else "只留 ${keep.joinToString("、")}", if (drop.isEmpty()) null else "去掉 ${drop.joinToString("、")}", if (host.isEmpty()) null else "换成 $host", if (swap.isEmpty()) null else "${swap.size} 条正则").joinToString("，")

    fun toJson(): JSONObject = JSONObject().put("name", name).put("where", JSONArray(where)).apply { if (expand) put("expand", true); if (keep != null) put("keep", JSONArray(keep)); if (drop.isNotEmpty()) put("drop", JSONArray(drop)); if (host.isNotEmpty()) put("host", host); if (swap.isNotEmpty()) put("swap", JSONArray(swap.map { JSONArray(listOf(it.first, it.second)) })); if (!on) put("on", false) }

    companion object {
        private val HOST = Regex("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)+"); private val GROUP = Regex("(?<!\\\\)\\$\\{?([0-9])")
        /** [p] is one parameter as it is written, with or without a value. */
        private fun named(t: String, p: String) = like(t, Link.decode(if ('=' in t) p else p.substringBefore('=')))
        /** Whether [s] is what [t] says, where a star stands for anything. */
        fun like(t: String, s: String): Boolean { var i = 0; var j = 0; var star = -1; var from = 0
            while (j < s.length) { if (i < t.length && t[i] == '*') { star = i++; from = j } else if (i < t.length && t[i].equals(s[j], true)) { i++; j++ } else if (star >= 0) { i = star + 1; j = ++from } else return false }
            while (i < t.length && t[i] == '*') i++; return i == t.length }

        private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it).trim() }.filter { it.isNotEmpty() }
        fun of(j: JSONObject, id: String) = LinkRule(id, j.optString("name").trim().take(60).ifEmpty { "未命名" }, j.optJSONArray("where").strings(), expand = j.optBoolean("expand"), keep = if (j.has("keep")) j.optJSONArray("keep").strings() else null, drop = j.optJSONArray("drop").strings(), host = j.optString("host").trim(),
            swap = j.optJSONArray("swap").let { a -> if (a == null) emptyList() else List(a.length()) { i -> a.getJSONArray(i).let { it.getString(0) to it.getString(1) } } }, on = j.optBoolean("on", true))

        /** A rule of Tarnhelm's: a is its name, b and c are expressions and replacements, e the domain, f and g which parameters stay (0) or go (1); one that only has a domain follows redirects. */
        private fun tarnhelm(j: JSONObject, id: String): LinkRule { val name = j.optString("a").trim().replace('\n', ' ').take(60).ifEmpty { "未命名" }; val at = listOf(j.optString("e").trim()).filter { it.isNotEmpty() }
            j.optJSONArray("b")?.let { b -> val c = j.getJSONArray("c"); require(b.length() == c.length()); return LinkRule(id, name, emptyList(), swap = List(b.length()) { b.getString(it) to c.getString(it) }) }
            j.optJSONArray("g")?.let { g -> return if (j.optInt("f") == 0) LinkRule(id, name, at, keep = g.strings()) else LinkRule(id, name, at, drop = g.strings()) }
            return LinkRule(id, name, at, expand = true) }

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
