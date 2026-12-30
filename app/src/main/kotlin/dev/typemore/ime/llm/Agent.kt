package dev.typemore.ime.llm

import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.TreeMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * One conversation with a model that may use tools, in any of three wire formats: that of Anthropic, Chat Completions, and Responses, the only one in which the
 * newer models of OpenAI both think and use tools. What the model said goes back to it exactly as it came, thinking included, and nothing
 * that was answered is ever changed: some providers refuse to go on otherwise. All of it happens on the calling thread, but for [queue].
 */
class Agent(private val p: Profile, private val system: String, private val tools: List<Tool>, /** 0 to 2, see [Providers.depth]. */ var level: Int, /** What [next] can be cancelled with. */ var call: Llm.Call) {
    class Tool(val name: String, val about: String, val schema: JSONObject)
    /** [args] is null if they were no JSON, which then is [raw]. */ class Use(val id: String, val name: String, val args: JSONObject?, val raw: String)
    class Answer(val use: Use, val text: String, val bad: Boolean = false)
    class Turn(val text: String, val uses: List<Use>)

    private val said = JSONArray(); private var plain = false; private val own = Llm.official(p)
    /** Whether this is the Responses format, and what was said against the other one if that is why. */ private var items = Providers.responses(p); private var why: Llm.Failure? = null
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
        else if (items) for (a in l) said.put(JSONObject().put("type", "function_call_output").put("call_id", a.use.id).put("output", a.text))
        else for (a in l) said.put(JSONObject().put("role", "tool").put("tool_call_id", a.use.id).put("content", a.text)) }

    /** Asks for the next turn. [onText] gets what the model has said so far in this one. */
    fun next(onText: (String) -> Unit): Turn { var tries = 0
        while (true) { var got = false; try { return ask { got = true; if (!call.cancelled) onText(it) } } catch (e: Exception) {
            if (call.cancelled) throw e; val f = e as? Llm.Failure; if (f?.code == 400 || f?.code == 422 || f?.code == 404 || f?.code == 405) {
                // Whoever passes requests on to OpenAI may know the other format or not. If not, what was said first tells more.
                why?.let { if (items && (f.code == 404 || f.code == 405)) { items = false; why = null; throw it } }
                if (!p.anthropic && !items && RESPONSES.containsMatchIn(f.said) && (0 until said.length()).all { said.getJSONObject(it).optString("role") == "user" }) { items = true; why = f; continue }
                // Some models take no word on how long to think, or not together with tools.
                if (!plain && !f.gone && Providers.depth(p, level) != null) { plain = true; continue }
                if (noTools(f.said)) throw Llm.Failure(str(S.tune_no_tools, p.model, f.said.take(300))) }
            if (!(if (f != null) f.retry else e is IOException) || ++tries > 3) throw e; onText(""); pause(if (f?.code == 429) 15_000L * tries else 1500L shl tries)
        } finally { runCatching { call.conn?.disconnect() }; call.conn = null } } }
    private fun pause(ms: Long) { val end = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < end && !call.cancelled) Thread.sleep(100) }

    internal fun body(): JSONObject { val b = JSONObject().put("model", p.model.trim()).put("stream", true)
        if (p.anthropic) { b.put("max_tokens", if (own) 64000 else 16000).put("system", system).put("messages", said).put("tools", JSONArray(tools.map { t -> JSONObject().put("name", t.name).put("description", t.about).put("input_schema", t.schema).also { if (own) it.put("eager_input_streaming", true) } }))
            if (own) { b.put("cache_control", JSONObject().put("type", "ephemeral")); if (ADAPTIVE.containsMatchIn(p.model)) b.put("thinking", JSONObject().put("type", "adaptive")); if (Llm.FALLBACK.containsMatchIn(p.model)) b.put("fallbacks", "default") } }
        // Nothing is to be kept there, so its thoughts come along, sealed, and go back with the rest.
        else if (items) b.put("store", false).put("include", JSONArray().put("reasoning.encrypted_content")).put("instructions", system).put("input", said).put("tools", JSONArray(tools.map { JSONObject().put("type", "function").put("name", it.name).put("description", it.about).put("parameters", it.schema).put("strict", false) }))
        else b.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).also { a -> for (i in 0 until said.length()) a.put(said.get(i)) }).put("tools", JSONArray(tools.map { JSONObject().put("type", "function").put("function", JSONObject().put("name", it.name).put("description", it.about).put("parameters", it.schema)) }))
        if (!plain) Providers.depth(p, level)?.let { d -> for (k in d.keys()) b.put(k, d.get(k)) }
        if (p.extra.isNotBlank()) { val x = try { JSONObject(p.extra) } catch (_: Exception) { throw Llm.Failure(str(S.llm_bad_extra)) }; for (k in x.keys()) b.put(k, x.get(k)) }
        if (items) renamed(b); return b }
    /** The same wishes, the user's own among them, have other names in the Responses format. */
    private fun renamed(b: JSONObject) { fun into(o: String, k: String, v: Any) { b.put(o, (b.optJSONObject(o) ?: JSONObject()).put(k, v)) }
        b.remove("reasoning_effort")?.let { into("reasoning", "effort", it) }; b.remove("verbosity")?.let { into("text", "verbosity", it) }; for (k in listOf("max_tokens", "max_completion_tokens")) b.remove(k)?.let { b.put("max_output_tokens", it) } }

    private fun ask(onText: (String) -> Unit): Turn {
        val b = body().toString().toByteArray(); val c = Llm.open(p, Llm.endpoint(p, if (p.anthropic) "messages" else if (items) "responses" else "chat/completions")); call.conn = c; if (call.cancelled) throw IOException("cancelled")
        // It may think for minutes without a word.
        c.readTimeout = 300_000; c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(b) }; Llm.check(c); val m = if (p.anthropic) Blocks(onText) else if (items) Items(onText) else Choice(onText)
        c.inputStream.bufferedReader().use { r -> if (c.contentType?.contains("event-stream") != true) m.whole(JSONObject(r.readText())) else Llm.events(r) { d -> if (call.cancelled) throw IOException("cancelled"); val o = try { JSONObject(d) } catch (_: Exception) { return@events true }
            (o.opt("error") as? JSONObject)?.let { throw failed(it) }; m.take(o); true } }
        if (call.cancelled) throw IOException("cancelled"); val t = m.end(); for (x in m.messages()) said.put(x); why = null; open = t.uses; return t
    }
    private abstract class Reply { var stop: String? = null; abstract fun take(o: JSONObject); abstract fun whole(o: JSONObject); abstract fun turn(): Turn; abstract fun messages(): List<JSONObject>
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
        override fun messages() = listOf(JSONObject().put("role", "assistant").put("content", JSONArray(all.values.toList()))) }

    /** The Responses format: thoughts, words and calls one after the other, each of them whole in the end. */
    private class Items(private val onText: (String) -> Unit) : Reply() { private val all = TreeMap<Int, JSONObject>(); private val texts = TreeMap<Int, String>(); private var refused = false
        override fun take(o: JSONObject) { val i = o.optInt("output_index", 0); when (o.optString("type")) {
            "response.output_text.delta" -> { texts[i] = (texts[i] ?: "") + o.optString("delta"); onText(text()) }
            "response.output_item.done" -> keep(i, o.getJSONObject("item"))
            "response.completed", "response.incomplete", "response.failed" -> close(o.getJSONObject("response"))
            "error" -> throw failed(o) } }
        override fun whole(o: JSONObject) { close(o); if (text().isNotEmpty()) onText(text()) }
        private fun keep(i: Int, x: JSONObject) { all[i] = x; if (x.optString("type") != "message") return; val c = x.optJSONArray("content") ?: return; val l = (0 until c.length()).map { c.getJSONObject(it) }
            texts[i] = l.filter { it.optString("type") == "output_text" }.joinToString("") { it.optString("text") }; if (l.any { it.optString("type") == "refusal" }) refused = true }
        private fun close(r: JSONObject) { r.optJSONObject("error")?.let { throw failed(it) }; if (all.isEmpty()) r.optJSONArray("output")?.let { a -> for (i in 0 until a.length()) keep(i, a.getJSONObject(i)) }
            stop = when (r.optString("status")) { "failed", "cancelled" -> null; "incomplete" -> if (r.optJSONObject("incomplete_details")?.optString("reason") == "content_filter") "content_filter" else "length"; else -> if (refused) "refusal" else "completed" } }
        private fun text() = texts.values.filter { it.isNotBlank() }.joinToString("\n\n")
        override fun turn() = Turn(text().trim(), all.values.filter { it.optString("type") == "function_call" }.map { c -> val s = c.optString("arguments"); if (s.isBlank()) c.put("arguments", "{}"); Use(c.getString("call_id"), c.getString("name"), if (s.isBlank()) JSONObject() else runCatching { strict(s) }.getOrNull(), s) })
        /** A thought that did not come along cannot be referred to. */
        override fun messages() = all.values.filter { it.optString("type") != "reasoning" || !it.isNull("encrypted_content") } }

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
        override fun messages(): List<JSONObject> { if (calls.isNotEmpty()) { m.put("tool_calls", JSONArray(calls.values.toList())); if (!m.has("content")) m.put("content", JSONObject.NULL) }; return listOf(m) } }

    companion object {
        private val PASSING = setOf("overloaded_error", "api_error", "rate_limit_error", "server_error", "rate_limit_exceeded"); private val RESPONSES = Regex("(?i)\\bv1/responses\\b|\\bresponses api\\b")
        private fun failed(e: JSONObject) = Llm.Failure(e.optString("message").ifEmpty { str(S.llm_broken_off) }, e.optString("type") in PASSING || e.optString("code") in PASSING)
        private const val TOOLS = "(tools?([ -](use|calls?|calling))?|function[ -]?call(s|ing)?)"
        private val NO_TOOLS = Regex("(?i)(not support|unsupported|no endpoints[^.]{0,40}support)[^.]{0,20}\\b$TOOLS\\b(?![_\\[]|\\.\\w)|\\b$TOOLS[`'\" ]*(is|are)( not|n't) (supported|enabled|available)|不支持[^。]{0,8}(工具|函数|tool|function)")
        private val ELSE = Regex("(?i)reasoning|thinking|effort|tool_choice|/responses")
        /** Whether [said] means that the model has no use for tools at all, and not only for something that came with them. */
        internal fun noTools(said: String) = NO_TOOLS.containsMatchIn(said) && !ELSE.containsMatchIn(said)
        private val ADAPTIVE = Regex("^claude-(opus-(4-[6-9]|[5-9])|sonnet-(4-6|[5-9])|haiku-[5-9]|fable|mythos)")
        /** Nothing may follow it: what was cut off must not pass for less. */
        private fun strict(s: String): JSONObject { val t = org.json.JSONTokener(s); val o = t.nextValue() as JSONObject; if (t.nextClean() != 0.toChar()) throw org.json.JSONException("more"); return o }
    }
}
