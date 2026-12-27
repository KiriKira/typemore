package dev.typemore.ime.settings

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Looks on GitHub for a newer release, and only when it is asked to. */
object Updates {
    /** [url] is the package itself or, if there is none, the page of the release. */
    class Release(@JvmField val version: String, @JvmField val url: String, @JvmField val notes: CharSequence)

    const val HOME = "https://github.com/KiriKira/typemore"
    /** Where to ask. Tests ask themselves. */
    internal var api = "https://api.github.com/repos/KiriKira/typemore"; internal var site = HOME

    /**
     * The newest release, on this thread. The API answers sixty times an hour for one address, which a mobile network shares among many people,
     * and it can be out of reach where the site is not. The site then still tells the version, by where its link to the newest release leads.
     */
    fun latest(): Release = try { asked() } catch (_: IOException) { led() } catch (_: org.json.JSONException) { led() }
    private fun asked(): Release = open("$api/releases/latest") { c ->
        if (c.responseCode != 200) throw IOException("${c.responseCode}")
        val j = JSONObject(c.inputStream.use { String(it.readBytes()) }); val v = j.getString("tag_name"); val a = j.optJSONArray("assets")
        val apk = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it).optString("browser_download_url") }.firstOrNull { it.startsWith("$HOME/releases/download/") && it.endsWith(".apk") }
        Release(v.removePrefix("v"), apk ?: page(v), notes(j.optString("body")))
    }
    private fun led(): Release = open("$site/releases/latest") { c -> val v = c.getHeaderField("Location")?.substringAfter("/releases/tag/", "").orEmpty(); if (numbers(v) == null) throw IOException("${c.responseCode}"); Release(v.removePrefix("v"), page(v), "") }
    private fun page(tag: String) = "$HOME/releases/tag/$tag"
    /** Without cookies, and without the model of the phone, which Android would put into the header. */
    private fun <T> open(url: String, f: (HttpURLConnection) -> T): T { val c = URL(url).openConnection() as HttpURLConnection
        try { c.connectTimeout = 6_000; c.readTimeout = 6_000; c.instanceFollowRedirects = false; c.useCaches = false; c.setRequestProperty("User-Agent", "typemore"); return f(c) } finally { c.disconnect() } }

    private fun numbers(v: String): List<Int>? = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
    /** By number and not by letter; what has something behind a hyphen comes before the release of that number. */
    fun newer(a: String, than: String): Boolean { val x = numbers(a) ?: return false; val y = numbers(than) ?: return true
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }; return '-' in than && '-' !in a }

    /** The little Markdown there is in docs/releases, without the lines that only the page of the release needs. */
    internal fun notes(s: String): CharSequence { val out = SpannableStringBuilder()
        var title = false
        for (l in s.lines().map { it.trim() }) { if (FOR_THE_PAGE.any(l::startsWith) || l.isEmpty() && (title || out.isEmpty() || out.endsWith("\n\n"))) continue
            val head = l.startsWith("#"); title = head || l.length > 4 && l.startsWith("**") && l.indexOf("**", 2) == l.length - 2; val from = out.length; val t = LINK.replace(l.trimStart('#').trim(), "$1").replace("`", "").let { if (it.startsWith("- ")) "• " + it.substring(2) else it }
            t.split("**").forEachIndexed { i, x -> val a = out.length; out.append(x); if (i % 2 == 1 && !head) out.setSpan(StyleSpan(Typeface.BOLD), a, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            if (head) out.setSpan(StyleSpan(Typeface.BOLD), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); out.append('\n') }
        return out.trimEnd() }
    private val FOR_THE_PAGE = listOf("**下载 ", "代码 GPL", "SHA-256 "); private val LINK = Regex("\\[([^]]+)]\\([^)]+\\)")
}
