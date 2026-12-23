package dev.hayate.ime.llm

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Streaming client for the two wire formats nearly every provider speaks. Deliberately plain
 * HttpURLConnection: an SDK would add megabytes of resident code to a process that must stay tiny.
 */
object Llm {
    class Call { @Volatile var cancelled = false; @Volatile internal var conn: HttpURLConnection? = null; fun cancel() { cancelled = true; conn?.let { c -> pool.execute { runCatching { c.disconnect() } } } } }
    class Failure(message: String, val retry: Boolean = false) : IOException(message)
    interface Listener { fun onText(soFar: String); fun onDone(text: String); fun onError(message: String) }

    // Threads die after ten idle seconds; an unused translator costs nothing.
    internal val pool = ThreadPoolExecutor(0, 6, 10, TimeUnit.SECONDS, SynchronousQueue(), { Thread(it, "llm").apply { isDaemon = true } }, ThreadPoolExecutor.CallerRunsPolicy())

    /** Listener methods run on a worker thread; none is called after [Call.cancel]. */
    fun start(p: Profile, system: String, user: String, l: Listener): Call {
        val call = Call()
        pool.execute {
            var attempt = 0
            while (true) {
                var got = false
                try { val t = stream(p, system, user, call) { got = true; if (!call.cancelled) l.onText(it) }; if (!call.cancelled) l.onDone(t); break }
                catch (e: Exception) {
                    if (call.cancelled) break
                    if (attempt++ == 0 && !got && (e is Failure && e.retry || e !is Failure && e is IOException)) { try { Thread.sleep(700) } catch (_: InterruptedException) { break }; continue }
                    l.onError(explain(e)); break
                } finally { runCatching { call.conn?.disconnect() }; call.conn = null }
            }
        }
        return call
    }
    private fun explain(e: Exception) = when (e) { is Failure -> e.message!!; is java.net.UnknownHostException -> "连不上服务器，检查网络或地址"; is java.net.SocketTimeoutException -> "服务器响应超时"; is javax.net.ssl.SSLException -> "安全连接失败：${e.message}"; is java.net.MalformedURLException -> "接口地址无效"; else -> e.message ?: e.javaClass.simpleName }

    internal fun endpoint(p: Profile, tail: String): String { var u = p.url.trim().trimEnd('/')
        for (x in listOf("/chat/completions", "/messages", "/models")) u = u.removeSuffix(x)
        return if (p.anthropic && !u.endsWith("/v1")) "$u/v1/$tail" else "$u/$tail" }

    internal fun body(p: Profile, system: String, user: String): JSONObject {
        val b = JSONObject().put("model", p.model.trim()).put("stream", true)
        if (p.anthropic) {
            b.put("max_tokens", 16000).put("system", system).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
            // Compatible third-party endpoints may not know these, so only the official API gets them.
            if (official(p)) { if (EFFORT.containsMatchIn(p.model)) b.put("output_config", JSONObject().put("effort", "low")); if (FALLBACK.containsMatchIn(p.model)) b.put("fallbacks", "default") }
        } else b.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user)))
        if (p.extra.isNotBlank()) { val x = try { JSONObject(p.extra) } catch (_: Exception) { throw Failure("“附加参数”不是有效的 JSON") }; for (k in x.keys()) b.put(k, x.get(k)) }
        return b
    }
    private fun official(p: Profile) = runCatching { URL(p.url.trim()).host == "api.anthropic.com" }.getOrDefault(false)
    private val EFFORT = Regex("^claude-(opus-(4-[5-9]|[5-9])|sonnet-(4-6|[5-9])|haiku-[5-9]|fable|mythos)"); private val FALLBACK = Regex("^claude-(fable-5-[12]|opus-5(-[56])?$|sonnet-5-[56])")

    private fun open(p: Profile, url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 90_000; instanceFollowRedirects = false; setRequestProperty("Content-Type", "application/json"); setRequestProperty("User-Agent", "Hayate")
        val k = p.key.trim()
        if (p.anthropic) { if (k.isNotEmpty()) setRequestProperty("x-api-key", k); setRequestProperty("anthropic-version", if (official(p)) "2026-10-21" else "2023-06-01"); if (official(p) && FALLBACK.containsMatchIn(p.model)) setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01") }
        else if (k.isNotEmpty()) setRequestProperty("Authorization", "Bearer $k")
    }
    private fun check(c: HttpURLConnection) {
        val code = c.responseCode; if (code in 200..299) return
        val t = runCatching { c.errorStream?.bufferedReader()?.use { it.readText().take(4000) } }.getOrNull() ?: ""
        val m = runCatching { val o = JSONObject(t); (o.opt("error") as? JSONObject)?.optString("message") ?: o.optString("error").ifEmpty { o.optString("message") } }.getOrNull()?.takeIf { it.isNotBlank() }?.take(200)
        throw Failure(when (code) { 401, 403 -> "密钥无效或没有权限（$code）"; 404 -> "接口地址或模型名不对（404）"; 429 -> "请求太频繁或额度用完（429）"; in 300..399 -> "接口返回了重定向（$code），请填写最终地址"; else -> "服务器错误 $code" } + if (m != null) "：$m" else "", code == 429 || code >= 500)
    }

    private fun stream(p: Profile, system: String, user: String, call: Call, onText: (String) -> Unit): String {
        val b = body(p, system, user).toString().toByteArray(); val c = open(p, endpoint(p, if (p.anthropic) "messages" else "chat/completions")); call.conn = c
        c.requestMethod = "POST"; c.doOutput = true; c.setFixedLengthStreamingMode(b.size); c.outputStream.use { it.write(b) }; check(c)
        val out = StringBuilder(); var stop: String? = null
        c.inputStream.bufferedReader().use { r ->
            if (c.contentType?.contains("event-stream") != true) { val o = JSONObject(r.readText()); out.append(whole(o, p.anthropic)) }
            else events(r) { d -> if (call.cancelled) return@events false
                val o = try { JSONObject(d) } catch (_: Exception) { return@events true }
                o.optJSONObject("error")?.let { throw Failure(it.optString("message", "服务器中断了回复"), it.optString("type") == "overloaded_error") }
                val piece = if (p.anthropic) { o.optJSONObject("delta")?.let { x -> x.optString("stop_reason").takeIf { it.isNotEmpty() && it != "null" }?.let { stop = it }; if (x.optString("type") == "text_delta") x.optString("text") else "" } ?: "" }
                else o.optJSONArray("choices")?.optJSONObject(0)?.let { x -> x.optString("finish_reason").takeIf { it.isNotEmpty() && it != "null" }?.let { stop = it }; x.optJSONObject("delta")?.let { d2 -> if (d2.isNull("content")) "" else d2.optString("content") } } ?: ""
                if (piece.isNotEmpty()) { out.append(piece); val v = visible(out); if (v.isNotEmpty()) onText(v) }; true }
        }
        if (stop == "refusal" || stop == "content_filter") throw Failure("模型拒绝翻译这段内容")
        if (stop == "max_tokens" || stop == "length") throw Failure("译文过长，被模型截断了")
        val v = visible(out).trim(); if (v.isEmpty() && !call.cancelled) throw Failure("模型没有返回译文"); return v
    }
    private fun whole(o: JSONObject, anthropic: Boolean): String = if (anthropic) { val a = o.optJSONArray("content") ?: JSONArray(); buildString { for (i in 0 until a.length()) { val x = a.getJSONObject(i); if (x.optString("type") == "text") append(x.optString("text")) } } } else o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content") ?: throw Failure("看不懂服务器的回复")

    /** Calls [f] with the data of each event until it returns false or the stream ends. */
    internal inline fun events(r: BufferedReader, f: (String) -> Boolean) { val sb = StringBuilder(); while (true) { val l = r.readLine(); if (l == null || l.isEmpty()) { if (sb.isNotEmpty()) { val d = sb.toString(); sb.setLength(0); if (d == "[DONE]" || !f(d)) return }; if (l == null) return } else if (l.startsWith("data:")) { if (sb.isNotEmpty()) sb.append('\n'); sb.append(l, if (l.startsWith("data: ")) 6 else 5, l.length) } } }
    /** Some local models print their reasoning inline. */
    internal fun visible(s: CharSequence): String { val t = s.toString(); if (!t.trimStart().startsWith("<think>")) return t; val e = t.indexOf("</think>"); return if (e < 0) "" else t.substring(e + 8).trimStart() }

    fun models(p: Profile, done: (List<String>?, String?) -> Unit) = pool.execute {
        try { val c = open(p, endpoint(p, "models")); try { check(c); val a = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("data"); done(List(a.length()) { a.getJSONObject(it).getString("id") }, null) } finally { c.disconnect() } } catch (e: Exception) { done(null, explain(e)) }
    }
}
