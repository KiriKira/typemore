package dev.typemore.ime.llm

import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.TreeMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * One conversation with a model that may use tools, in either wire format. What the model said goes back to it exactly as it came, thinking included, and nothing
 * that was answered is ever changed: some providers refuse to go on otherwise. All of it happens on the calling thread, but for [queue].
 */
class Agent(private val p: Profile, private val system: String, private val tools: List<Tool>, /** 0 to 2, see [Providers.depth]. */ var level: Int, /** What [next] can be cancelled with. */ var call: Llm.Call) {
    class Tool(val name: String, val about: String, val schema: JSONObject)
    /** [args] is null if they were no JSON, which then is [raw]. */ class Use(val id: String, val name: String, val args: JSONObject?, val raw: String)
    class Answer(val use: Use, val text: String, val bad: Boolean = false)
    class Turn(val text: String, val uses: List<Use>)

    private val said = JSONArray(); private var plain = false; private val own = Llm.official(p)
    /** What the model asked for last and has not been answered. */ private var open = emptyList<Use>()
    /** Whether it is the model's turn. */ val waiting get() = said.optJSONObject(said.length() - 1)?.optString("role") != "assistant" || open.isNotEmpty()
    /** Whatever the model still waits for is answered first: a conversation with a question left open is refused by every provider. */
    fun settle() { if (open.isNotEmpty()) answer(open.map { Answer(it, "The user stopped this before it was done.", true) }) }
    /** What has had no answer yet goes into one message with it: many a provider wants the two sides to take turns. */
    fun say(text: String) { settle(); val m = said.optJSONObject(said.length() - 1)?.takeIf { it.optString("role") == "user" }
        if (m == null) said.put(JSONObject().put("role", "user").put("content", text))
        else if (p.anthropic) m.put("content", (m.optJSONArray("content") ?: JSONArray().put(words(m.getString("content")))).put(words(text)))
        else m.put("content", m.getString("content") + "\n\n" + text) }
    private fun words(t: String) = JSONObject().put("type", "text").put("text", t)
    private val queued = ConcurrentLinkedQueue<String>()
    /** To be said in this order once whoever talks to the model now is done. From any thread. */ fun queue(text: String) { queued += text }
    /** Whether there was anything in the queue. */ fun sayQueued(): Boolean { var any = false; while (true) { say(queued.poll() ?: return any); any = true } }
    /** All that was asked for in one turn is answered in one. */
    fun answer(l: List<Answer>) { open = emptyList(); if (p.anthropic) said.put(JSONObject().put("role", "user").put("content", JSONArray(l.map { a -> JSONObject().put("type", "tool_result").put("tool_use_id", a.use.id).put("content", a.text).also { if (a.bad) it.put("is_error", true) } })))
        else for (a in l) said.put(JSONObject().put("role", "tool").put("tool_call_id", a.use.id).put("content", a.text)) }

    /** Asks for the next turn. [onText] gets what the model has said so far in this one. */
    fun next(onText: (String) -> Unit): Turn { var tries = 0
        while (true) { var got = false; try { return ask { got = true; if (!call.cancelled) onText(it) } } catch (e: Exception) {
            if (call.cancelled) throw e; val f = e as? Llm.Failure; if (f?.code == 400 || f?.code == 422 || f?.code == 404) {
                if (NO_TOOLS.containsMatchIn(f.said)) { if (plain || Providers.depth(p, level) == null) throw Llm.Failure(str(S.tune_no_tools, p.model)) }
                // Some models take no word on how long to think, or not together with tools.
                if (!plain && !f.gone && Providers.depth(p, level) != null) { plain = true; continue } }
            if (!(if (f != null) f.retry else e is IOException) || ++tries > 3) throw e; onText(""); pause(if (f?.code == 429) 15_000L * tries else 1500L shl tries)
        } finally { runCatching { call.conn?.disconnect() }; call.conn = null } } }
    private fun pause(ms: Long) { val end = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < end && !call.cancelled) Thread.sleep(100) }

    internal fun body(): JSONObject { val b = JSONObject().put("model", p.model.trim()).put("stream", true)
        if (p.anthropic) { b.put("max_tokens", if (own) 64000 else 16000).put("system", system).put("messages", said).put("tools", JSONArray(tools.map { t -> JSONObject().put("name", t.name).put("description", t.about).put("input_schema", t.schema).also { if (own) it.put("eager_input_streaming", true) } }))
            if (own) { b.put("cache_control", JSONObject().put("type", "ephemeral")); if (ADAPTIVE.containsMatchIn(p.model)) b.put("thinking", JSONObject().put("type", "adaptive")); if (Llm.FALLBACK.containsMatchIn(p.model)) b.put("fallbacks", "default") } }
        else b.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).also { a -> for (i in 0 until said.length()) a.put(said.get(i)) }).put("tools", JSONArray(tools.map { JSONObject().put("type", "function").put("function", JSONObject().put("name", it.name).put("description", it.about).put("parameters", it.schema)) }))
        if (!plain) Providers.depth(p, level)?.let { d -> for (k in d.keys()) b.put(k, d.get(k)) }
        if (p.extra.isNotBlank()) { val x = try { JSONObject(p.extra) } catch (_: Exception) { throw Llm.Failure(str(S.llm_bad_extra)) }; for (k in x.keys()) b.put(k, x.get(k)) }
        return b }

    private fun ask(onText: (String) -> Unit): Turn {
        val b = body().toString().toByteArray(); val c = Llm.open(p, Llm.endpoint(p, if (p.anthropic) "messages" else "chat/completions")); call.conn = c; if (call.cancelled) throw IOException("cancelled")
        // It may think for minutes without a word.
        c.readTimeout = 300_000; c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(b) }; Llm.check(c); val m = if (p.anthropic) Blocks(onText) else Choice(onText)
        c.inputStream.bufferedReader().use { r -> if (c.contentType?.contains("event-stream") != true) m.whole(JSONObject(r.readText())) else Llm.events(r) { d -> if (call.cancelled) throw IOException("cancelled"); val o = try { JSONObject(d) } catch (_: Exception) { return@events true }
            (o.opt("error") as? JSONObject)?.let { throw Llm.Failure(it.optString("message", str(S.llm_broken_off)), it.optString("type") in PASSING) }; m.take(o); true } }
        if (call.cancelled) throw IOException("cancelled"); val t = m.end(); said.put(m.message()); open = t.uses; return t
    }
    private abstract class Reply { var stop: String? = null; abstract fun take(o: JSONObject); abstract fun whole(o: JSONObject); abstract fun turn(): Turn; abstract fun message(): JSONObject
        fun end(): Turn { when (stop) { null -> throw Llm.Failure(str(S.llm_broken_off), true); "refusal", "content_filter" -> throw Llm.Failure(str(S.llm_refused)); "max_tokens", "length", "model_context_window_exceeded" -> throw Llm.Failure(str(S.tune_cut)); "schema_enforcement_failed" -> throw Llm.Failure(str(S.llm_garbled), true) }
            return turn().also { if (it.text.isBlank() && it.uses.isEmpty()) throw Llm.Failure(str(S.llm_empty), true) } } }

    /** The content blocks of the one format, each kept whole. */
    private class Blocks(private val onText: (String) -> Unit) : Reply() { private val all = TreeMap<Int, JSONObject>(); private val parts = HashMap<Int, StringBuilder>(); private var over = false; private val raws = HashMap<Int, String>()
        override fun take(o: JSONObject) { val i = o.optInt("index", 0); when (o.optString("type")) {
            "content_block_start" -> all[i] = o.getJSONObject("content_block")
            "content_block_delta" -> { val d = o.getJSONObject("delta"); val b = all[i] ?: return; when (d.optString("type")) { "text_delta" -> { b.put("text", b.optString("text") + d.getString("text")); onText(text()) }; "thinking_delta" -> b.put("thinking", b.optString("thinking") + d.getString("thinking")); "signature_delta" -> b.put("signature", b.optString("signature") + d.getString("signature")); "input_json_delta" -> parts.getOrPut(i) { StringBuilder() }.append(d.getString("partial_json")) } }
            "content_block_stop" -> settle(i)
            "message_delta" -> o.optJSONObject("delta")?.let { d -> if (!d.isNull("stop_reason")) stop = d.getString("stop_reason") }
            "message_stop" -> over = true } }
        private fun settle(i: Int) { val s = parts.remove(i)?.toString() ?: return; val b = all[i] ?: return; if (s.isNotBlank()) try { b.put("input", strict(s)) } catch (_: Exception) { raws[i] = s; b.put("input", JSONObject()) } }
        override fun whole(o: JSONObject) { val a = o.optJSONArray("content") ?: JSONArray(); for (i in 0 until a.length()) all[i] = a.getJSONObject(i); if (!o.isNull("stop_reason")) stop = o.getString("stop_reason"); over = true; if (text().isNotEmpty()) onText(text()) }
        private fun text() = all.values.filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
        override fun turn(): Turn { if (!over) throw Llm.Failure(str(S.llm_broken_off), true)
            val uses = all.entries.filter { it.value.optString("type") == "tool_use" }.map { (i, b) -> Use(b.getString("id"), b.getString("name"), if (i in raws) null else b.optJSONObject("input") ?: JSONObject(), raws[i] ?: "") }
            return Turn(text(), uses) }
        override fun message() = JSONObject().put("role", "assistant").put("content", JSONArray(all.values.toList())) }

    /** The other format: one message in pieces. Whatever a provider adds to it, such as how it was reasoned, stays with it. */
    private class Choice(private val onText: (String) -> Unit) : Reply() { private val m = JSONObject().put("role", "assistant"); private val calls = TreeMap<Int, JSONObject>()
        override fun take(o: JSONObject) { val c = o.optJSONArray("choices")?.optJSONObject(0) ?: return; if (!c.isNull("finish_reason") && c.optString("finish_reason").isNotEmpty()) stop = c.getString("finish_reason"); add(c.optJSONObject("delta") ?: return, false) }
        override fun whole(o: JSONObject) { val c = o.optJSONArray("choices")?.optJSONObject(0) ?: throw Llm.Failure(str(S.llm_unreadable)); stop = if (c.isNull("finish_reason")) "stop" else c.getString("finish_reason"); add(c.getJSONObject("message"), true) }
        private fun add(d: JSONObject, whole: Boolean) { for (k in d.keys()) { if (d.isNull(k) || k == "role") continue; val v = d.get(k)
            when { k == "tool_calls" -> { val a = d.getJSONArray(k); for (n in 0 until a.length()) { val x = a.getJSONObject(n); piece(if (whole || !x.has("index")) fresh(x, n) else x.getInt("index"), x) } }
                v is String -> { m.put(k, m.optString(k) + v); if (k == "content") Llm.visible(m.getString(k)).let { if (it.isNotEmpty()) onText(it) } }
                v is JSONArray -> { val a = m.optJSONArray(k) ?: JSONArray().also { m.put(k, it) }; for (n in 0 until v.length()) a.put(v.get(n)) }
                else -> m.put(k, v) } } }
        /** Without numbers, every id is a call of its own. */
        private fun fresh(x: JSONObject, n: Int): Int { val id = x.optString("id"); if (id.isEmpty()) return calls.keys.lastOrNull() ?: n; return calls.entries.firstOrNull { it.value.optString("id") == id }?.key ?: ((calls.keys.lastOrNull() ?: -1) + 1) }
        private fun piece(i: Int, x: JSONObject) { val c = calls.getOrPut(i) { JSONObject().put("type", "function").put("function", JSONObject().put("name", "").put("arguments", "")) }; for (k in x.keys()) { if (x.isNull(k) || k == "index") continue; if (k == "function") { val f = x.getJSONObject(k); val g = c.getJSONObject(k); for (q in f.keys()) if (!f.isNull(q)) { val v = f.get(q); if (q == "arguments") g.put(q, g.getString(q) + v) else if (v.toString().isNotEmpty()) g.put(q, v) } } else if (x.get(k).toString().isNotEmpty()) c.put(k, x.get(k)) } }
        override fun turn(): Turn { for ((i, c) in calls) if (c.optString("id").isEmpty()) c.put("id", "call_$i")
            return Turn(Llm.visible(m.optString("content")).trim(), calls.values.map { c -> val f = c.getJSONObject("function"); val s = f.getString("arguments"); val a = if (s.isBlank()) JSONObject() else runCatching { strict(s) }.getOrNull(); if (s.isBlank()) f.put("arguments", "{}"); Use(c.getString("id"), f.getString("name"), a, s) }) }
        override fun message(): JSONObject { if (calls.isNotEmpty()) { m.put("tool_calls", JSONArray(calls.values.toList())); if (!m.has("content")) m.put("content", JSONObject.NULL) }; return m } }

    companion object {
        private val PASSING = setOf("overloaded_error", "api_error", "rate_limit_error"); private val NO_TOOLS = Regex("(?i)\\btools?\\b|function.?call|tool_choice")
        private val ADAPTIVE = Regex("^claude-(opus-(4-[6-9]|[5-9])|sonnet-(4-6|[5-9])|haiku-[5-9]|fable|mythos)")
        /** Nothing may follow it: what was cut off must not pass for less. */
        private fun strict(s: String): JSONObject { val t = org.json.JSONTokener(s); val o = t.nextValue() as JSONObject; if (t.nextClean() != 0.toChar()) throw org.json.JSONException("more"); return o }
    }
}
