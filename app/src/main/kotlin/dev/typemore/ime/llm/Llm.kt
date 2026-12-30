package dev.typemore.ime.llm

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str

/**
 * Streaming client for the two wire formats nearly every provider speaks. Deliberately plain
 * HttpURLConnection: an SDK would add megabytes of resident code to a process that must stay tiny.
 */
object Llm {
    class Call { @Volatile var cancelled = false; @Volatile internal var conn: HttpURLConnection? = null; /** For who waits for something else than the network. */ @Volatile internal var onCancel: (() -> Unit)? = null; fun cancel() { cancelled = true; onCancel?.invoke(); conn?.let { c -> pool.execute { runCatching { c.disconnect() } } } } }
    class Failure(message: String, val retry: Boolean = false, val code: Int = 0, val gone: Boolean = false, /** What the provider said, if anything. */ val said: String = "") : IOException(message)
    /** [onSwitch] comes with the first text when another provider than usual had to answer. */
    interface Listener { fun onSwitch(note: String) {}; fun onText(soFar: String); fun onDone(text: String); fun onError(message: String) }

    // Threads die after ten idle seconds; an unused translator costs nothing.
    internal val pool = ThreadPoolExecutor(0, 6, 10, TimeUnit.SECONDS, SynchronousQueue(), { Thread(it, "llm").apply { isDaemon = true } }, ThreadPoolExecutor.CallerRunsPolicy())

    /** Which of [Providers.quick] a model took last time, so that only the first request ever has to find out. */
    private val accepted = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Providers that just failed and until when to pass them over. Changing the address, model or key starts afresh. */
    private class Trouble(val until: Long, val why: String)
    private val trouble = java.util.concurrent.ConcurrentHashMap<String, Trouble>(); private val told = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun id(p: Profile) = "${p.url}|${p.model}|${p.key.hashCode()}"
    fun trouble(p: Profile): String? = trouble[id(p)]?.takeIf { it.until > SystemClock.elapsedRealtime() }?.why
    private fun mark(p: Profile, e: Exception) { val f = e as? Failure; if (f != null && f.code == 0 && !f.retry) return
        val (min, why) = when { f == null -> 1 to if (e is IOException) str(S.llm_offline) else str(S.llm_garbled); f.gone -> 24 * 60 to str(S.llm_gone, p.model); f.code == 401 || f.code == 403 -> 30 to str(S.llm_denied); f.code == 402 -> 30 to str(S.llm_broke); f.code == 429 -> 1 to str(S.llm_busy); f.code == 0 || f.code >= 500 -> 1 to str(S.llm_down); else -> 1 to str(S.llm_failed, f.code) }
        trouble[id(p)] = Trouble(SystemClock.elapsedRealtime() + min * 60_000L, why) }
    /** Why [p] had to answer instead of those before it, unless the user has just been told. The request that ran into the trouble may itself have been cancelled by more typing. */
    private fun stoodIn(p: Profile, all: List<Profile>): String? { val now = SystemClock.elapsedRealtime()
        return all.takeWhile { it !== p }.mapNotNull { q -> trouble(q)?.takeIf { why -> val k = id(q) + why; (now - (told[k] ?: -NOTICE) >= NOTICE).also { if (it) told[k] = now } }?.let { str(S.llm_from, q.name, it) } }.ifEmpty { return null }.joinToString(str(S.llm_sep)).let { str(S.llm_switched, it, p.name) } }

    fun start(p: Profile, system: String, user: String, l: Listener) = start(listOf(p), system, user, l)
    /**
     * Asks the first of [all]; when it cannot answer (its model was retired, the credit is used up, it is down) the next one is asked.
     * A model's refusal is an answer. Listener methods run on a worker thread; none is called after [Call.cancel].
     */
    fun start(all: List<Profile>, system: String, user: String, l: Listener): Call {
        val call = Call(); val ps = all.filter { trouble(it) == null }.ifEmpty { all }
        pool.execute { var first = true
            for ((i, p) in ps.withIndex()) { val last = i == ps.lastIndex; val answers = { if (first && !call.cancelled) { first = false; stoodIn(p, all)?.let(l::onSwitch) } }
                val e = attempt(p, system, user, last, call, { answers(); l.onText(it) }) { trouble.remove(id(p)); answers(); l.onDone(it) } ?: return@execute
                if (call.cancelled) return@execute
                mark(p, e); if (last || e is Failure && e.code == 0 && !e.retry) { l.onError(if (all.size > 1) str(S.llm_from, p.name, explain(e)) else explain(e)); return@execute }
            } }
        return call
    }
    private const val NOTICE = 10 * 60_000L
    /** @return null when [p] answered or the call was cancelled, otherwise what went wrong. */
    private fun attempt(p: Profile, system: String, user: String, last: Boolean, call: Call, onText: (String) -> Unit, onDone: (String) -> Unit): Exception? {
        var tries = 0; val ways = Providers.quick(p); val id = "${p.url}|${p.model}"; var way = accepted[id] ?: 0
        while (true) {
            var got = false
            try { val t = stream(p, system, user, ways.getOrNull(way), last, call) { got = true; if (!call.cancelled) onText(it) }; if (ways.isNotEmpty()) accepted[id] = way; if (!call.cancelled) onDone(t); return null }
            catch (e: Exception) {
                if (call.cancelled) return null
                if (!got && e is Failure && (e.code == 400 || e.code == 422) && way < ways.size) { way++; continue }
                // With someone else to ask, asking again only costs time.
                if (last && tries++ == 0 && !got && (e is Failure && e.retry || e !is Failure && e is IOException)) { try { Thread.sleep(700) } catch (_: InterruptedException) { return e }; continue }
                return e
            } finally { runCatching { call.conn?.disconnect() }; call.conn = null }
        }
    }
    internal fun explain(e: Exception) = when (e) { is Failure -> e.message!!; is java.net.UnknownHostException -> str(S.llm_no_host); is java.net.SocketTimeoutException -> str(S.llm_timeout); is javax.net.ssl.SSLException -> str(S.llm_ssl, e.message ?: ""); is java.net.MalformedURLException -> str(S.llm_bad_url); else -> e.message ?: e.javaClass.simpleName }

    internal fun endpoint(p: Profile, tail: String): String { var u = p.url.trim().trimEnd('/')
        for (x in listOf("/chat/completions", "/responses", "/messages", "/models")) u = u.removeSuffix(x)
        return if (p.anthropic && !u.endsWith("/v1")) "$u/v1/$tail" else "$u/$tail" }

    internal fun body(p: Profile, system: String, user: String, way: JSONObject? = null): JSONObject {
        val b = JSONObject().put("model", p.model.trim()).put("stream", true)
        if (p.anthropic) {
            b.put("max_tokens", 16000).put("system", system).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
            // Compatible third-party endpoints may not know these, so only the official API gets them.
            if (official(p)) { if (EFFORT.containsMatchIn(p.model)) b.put("output_config", JSONObject().put("effort", "low")); if (FALLBACK.containsMatchIn(p.model)) b.put("fallbacks", "default") }
        } else b.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user)))
        if (way != null) for (k in way.keys()) b.put(k, way.get(k))
        if (p.extra.isNotBlank()) { val x = try { JSONObject(p.extra) } catch (_: Exception) { throw Failure(str(S.llm_bad_extra)) }; for (k in x.keys()) b.put(k, x.get(k)) }
        return b
    }
    internal fun official(p: Profile) = runCatching { URL(p.url.trim()).host == "api.anthropic.com" }.getOrDefault(false)
    internal val EFFORT = Regex("^claude-(opus-(4-[5-9]|[5-9])|sonnet-(4-6|[5-9])|haiku-[5-9]|fable|mythos)"); internal val FALLBACK = Regex("^claude-(fable-5-[12]|opus-5(-[56])?$|sonnet-5-[56])")

    internal fun open(p: Profile, url: String, last: Boolean = true): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = if (last) 10_000 else 5_000; readTimeout = if (last) 90_000 else 20_000; instanceFollowRedirects = false; setRequestProperty("Content-Type", "application/json"); setRequestProperty("User-Agent", "Typemore")
        val k = p.key.trim()
        if (p.anthropic) { if (k.isNotEmpty()) setRequestProperty("x-api-key", k); setRequestProperty("anthropic-version", if (official(p)) "2026-10-21" else "2023-06-01"); if (official(p) && FALLBACK.containsMatchIn(p.model)) setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01") }
        else if (k.isNotEmpty()) setRequestProperty("Authorization", "Bearer $k")
    }
    internal fun check(c: HttpURLConnection) {
        val code = c.responseCode; if (code in 200..299) return
        val t = runCatching { c.errorStream?.bufferedReader()?.use { it.readText().take(4000) } }.getOrNull() ?: ""
        val m = said(t)
        val gone = code == 404 || code == 410 || code in 400..422 && GONE.containsMatchIn(t)
        val why = str(when { gone -> S.llm_code_gone; code == 401 || code == 403 -> S.llm_code_denied; code == 402 -> S.llm_code_broke; code == 429 -> S.llm_code_busy; code in 300..399 -> S.llm_code_moved; else -> S.llm_code_down }, code)
        throw Failure(if (m != null) str(S.llm_from, why, m.take(200)) else why, code == 429 || code >= 500, code, gone, m ?: "")
    }
    /** The provider's own words in an answer that is an error, whichever way it wraps them. A web page says nothing. */
    internal fun said(t: String): String? { val o = runCatching { if (t.trimStart().startsWith("[")) JSONArray(t).getJSONObject(0) else JSONObject(t) }.getOrNull(); fun JSONObject.word(k: String) = if (isNull(k)) "" else optString(k)
        val s = if (o == null) t.takeIf { !it.trimStart().startsWith("<") }.orEmpty() else (o.opt("error") as? JSONObject)?.let { e -> listOf(e.word("message"), e.optJSONObject("metadata")?.word("raw").orEmpty()).filter { it.isNotBlank() }.joinToString(" ") }?.ifEmpty { null } ?: listOf("error", "message", "detail").map { o.word(it) }.firstOrNull { it.isNotBlank() }.orEmpty()
        return s.replace(Regex("\\s+"), " ").trim().take(1000).ifEmpty { null } }
    private val GONE = Regex("(?i)model[^{}]{0,120}(not (exist|found|available)|deprecat|retired|decommission|no longer|discontinued)|not a valid model|model_not_found|模型[^{}]{0,60}(不存在|下线|下架|停用|弃用)")

    private fun stream(p: Profile, system: String, user: String, way: JSONObject?, last: Boolean, call: Call, onText: (String) -> Unit): String {
        val b = body(p, system, user, way).toString().toByteArray(); val c = open(p, endpoint(p, if (p.anthropic) "messages" else "chat/completions"), last); call.conn = c
        c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(b) }; check(c)
        val out = StringBuilder(); var stop: String? = null
        c.inputStream.bufferedReader().use { r ->
            if (c.contentType?.contains("event-stream") != true) { val o = JSONObject(r.readText()); out.append(whole(o, p.anthropic)) }
            else events(r) { d -> if (call.cancelled) return@events false
                val o = try { JSONObject(d) } catch (_: Exception) { return@events true }
                o.optJSONObject("error")?.let { throw Failure(it.optString("message", str(S.llm_broken_off)), it.optString("type") == "overloaded_error") }
                val piece = if (p.anthropic) { o.optJSONObject("delta")?.let { x -> x.optString("stop_reason").takeIf { it.isNotEmpty() && it != "null" }?.let { stop = it }; if (x.optString("type") == "text_delta") x.optString("text") else "" } ?: "" }
                else o.optJSONArray("choices")?.optJSONObject(0)?.let { x -> x.optString("finish_reason").takeIf { it.isNotEmpty() && it != "null" }?.let { stop = it }; x.optJSONObject("delta")?.let { d2 -> if (d2.isNull("content")) "" else d2.optString("content") } } ?: ""
                if (piece.isNotEmpty()) { out.append(piece); val v = visible(out); if (v.isNotEmpty()) onText(v) }; true }
        }
        if (stop == "refusal" || stop == "content_filter") throw Failure(str(S.llm_refused))
        if (stop == "max_tokens" || stop == "length") throw Failure(str(S.llm_cut))
        val v = visible(out).trim(); if (v.isEmpty() && !call.cancelled) throw Failure(str(S.llm_empty)); return v
    }
    private fun whole(o: JSONObject, anthropic: Boolean): String = if (anthropic) { val a = o.optJSONArray("content") ?: JSONArray(); buildString { for (i in 0 until a.length()) { val x = a.getJSONObject(i); if (x.optString("type") == "text") append(x.optString("text")) } } } else o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content") ?: throw Failure(str(S.llm_unreadable))

    /** Calls [f] with the data of each event until it returns false or the stream ends. */
    internal inline fun events(r: BufferedReader, f: (String) -> Boolean) { val sb = StringBuilder(); while (true) { val l = r.readLine(); if (l == null || l.isEmpty()) { if (sb.isNotEmpty()) { val d = sb.toString(); sb.setLength(0); if (d == "[DONE]" || !f(d)) return }; if (l == null) return } else if (l.startsWith("data:")) { if (sb.isNotEmpty()) sb.append('\n'); sb.append(l, if (l.startsWith("data: ")) 6 else 5, l.length) } } }
    /** Some local models print their reasoning inline. */
    internal fun visible(s: CharSequence): String { val t = s.toString(); if (!t.trimStart().startsWith("<think>")) return t; val e = t.indexOf("</think>"); return if (e < 0) "" else t.substring(e + 8).trimStart() }

    /** [done] gets the models, or what went wrong and whether the key was to blame. */
    fun models(p: Profile, done: (List<String>?, String?, Boolean) -> Unit) = pool.execute {
        try { val c = open(p, endpoint(p, "models")); try { check(c); val a = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("data"); done(Providers.chat(List(a.length()) { a.getJSONObject(it).getString("id") }), null, false) } finally { c.disconnect() } } catch (e: Exception) { done(null, if ((e as? Failure)?.code == 404) str(S.llm_no_list) else explain(e), (e as? Failure)?.code.let { it == 401 || it == 403 }) }
    }
}
