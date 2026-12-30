package dev.typemore.ime

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.engine.Books
import dev.typemore.ime.engine.Native
import dev.typemore.ime.ime.Habits
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.llm.Agent
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.tune.Evidence
import dev.typemore.ime.tune.Knobs
import dev.typemore.ime.tune.Mcp
import dev.typemore.ime.tune.Plan
import dev.typemore.ime.tune.Plans
import dev.typemore.ime.tune.Share
import dev.typemore.ime.tune.Tools
import dev.typemore.ime.tune.Tuner
import dev.typemore.ime.ui.Pairs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A model that plays its part: turn by turn it gets what was sent and says what comes back, as the events of a stream; a number is an HTTP error. */
class FakeAgent(private vararg val turns: (JSONObject) -> List<Any>) : AutoCloseable {
    private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")); val url = "http://127.0.0.1:${ss.localPort}/v1"; val seen = CopyOnWriteArrayList<JSONObject>(); /** Where each request went. */ val paths = CopyOnWriteArrayList<String>()
    init { thread(isDaemon = true) { while (!ss.isClosed) { val s = try { ss.accept() } catch (_: Exception) { break }; try { s.use(::serve) } catch (_: Exception) {} } } }
    private fun serve(s: Socket) { val i = s.getInputStream().buffered(); fun line(): String { val b = java.io.ByteArrayOutputStream(); while (true) { val c = i.read(); if (c < 0 || c == 10) break; if (c != 13) b.write(c) }; return b.toString("UTF-8") }
        paths += line().split(' ')[1].substringAfter("//").substringAfter('/'); var n = 0; while (true) { val l = line(); if (l.isEmpty()) break; if (l.startsWith("content-length:", true)) n = l.substringAfter(':').trim().toInt() }; val b = JSONObject(String(i.readNBytes(n))); seen += b
        val all = turns.getOrNull(seen.size - 1)?.invoke(b) ?: listOf(500, "no more turns"); val o = s.getOutputStream(); fun put(t: String) { o.write(t.toByteArray()); o.flush() }
        if (all[0] is Int) { val t = JSONObject().put("error", JSONObject().put("message", all[1])).toString(); put("HTTP/1.1 ${all[0]} X\r\nContent-Type: application/json\r\nContent-Length: ${t.toByteArray().size}\r\nConnection: close\r\n\r\n$t"); return }
        put("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n"); for (e in all) put("data: $e\n\n") }
    /** Every plain-http request of this process ends up here. */
    fun <T> everywhere(f: () -> T): T { System.setProperty("http.proxyHost", "127.0.0.1"); System.setProperty("http.proxyPort", "${ss.localPort}"); try { return f() } finally { System.clearProperty("http.proxyHost"); System.clearProperty("http.proxyPort") } }
    override fun close() = ss.close()

    companion object {
        /** In the format of OpenAI: text, then calls, their arguments in pieces. */
        fun open(text: String, vararg calls: Pair<String, JSONObject>, think: String = "", stop: String? = null): List<JSONObject> { fun d(x: JSONObject, f: String? = null) = JSONObject().put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", x).put("finish_reason", f ?: JSONObject.NULL)))
            return listOf(d(JSONObject().put("role", "assistant").put("content", JSONObject.NULL))) + think.chunked(3).map { d(JSONObject().put("reasoning_content", it)) } + text.chunked(4).map { d(JSONObject().put("content", it)) } + calls.withIndex().flatMap { (i, c) ->
                listOf(d(JSONObject().put("tool_calls", JSONArray().put(JSONObject().put("index", i).put("id", "c$i").put("type", "function").put("extra", "kept").put("function", JSONObject().put("name", c.first).put("arguments", "")))))) + c.second.toString().chunked(17).map { d(JSONObject().put("tool_calls", JSONArray().put(JSONObject().put("index", i).put("function", JSONObject().put("arguments", it))))) } } + d(JSONObject(), stop ?: if (calls.isEmpty()) "stop" else "tool_calls") }
        /** In the Responses format, with a sealed thought in front. */
        fun items(text: String, vararg calls: Pair<String, String>, status: String = "completed", more: JSONObject = JSONObject()): List<JSONObject> { val l = ArrayList<JSONObject>(); var i = 0; fun e(t: String) = JSONObject().put("type", t)
            fun item(x: JSONObject, vararg d: JSONObject) { l += e("response.output_item.added").put("output_index", i).put("item", JSONObject().put("type", x.getString("type"))); for (y in d) l += y.put("output_index", i); l += e("response.output_item.done").put("output_index", i).put("item", x); i++ }
            l += e("response.created").put("response", JSONObject().put("status", "in_progress").put("error", JSONObject.NULL)); item(e("reasoning").put("id", "rs_1").put("summary", JSONArray()).put("encrypted_content", "sealed"))
            if (text.isNotEmpty()) item(e("message").put("role", "assistant").put("phase", "commentary").put("content", JSONArray().put(e("output_text").put("text", text))), *text.chunked(4).map { e("response.output_text.delta").put("delta", it) }.toTypedArray())
            for ((n, c) in calls.withIndex()) item(e("function_call").put("id", "fc_$n").put("call_id", "call_$n").put("name", c.first).put("arguments", c.second), e("response.function_call_arguments.delta").put("delta", c.second)); more.put("status", status); if (!more.has("error")) more.put("error", JSONObject.NULL); l += e("response.$status").put("response", more); return l }
        /** In the format of Anthropic, with a signed thought in front. */
        fun claude(text: String, vararg calls: Pair<String, String>, stop: String? = null): List<JSONObject> { val l = ArrayList<JSONObject>(); var i = 0; fun e(t: String) = JSONObject().put("type", t)
            fun block(b: JSONObject, vararg d: JSONObject) { l += e("content_block_start").put("index", i).put("content_block", b); for (x in d) l += e("content_block_delta").put("index", i).put("delta", x); l += e("content_block_stop").put("index", i); i++ }
            l += e("message_start").put("message", JSONObject()); block(e("thinking").put("thinking", "").put("signature", ""), e("thinking_delta").put("thinking", "hm"), e("signature_delta").put("signature", "sig-"), e("signature_delta").put("signature", "ned")); if (text.isNotEmpty()) block(e("text").put("text", ""), *text.chunked(5).map { e("text_delta").put("text", it) }.toTypedArray())
            for ((n, c) in calls.withIndex()) block(e("tool_use").put("id", "t$n").put("name", c.first).put("input", JSONObject()), *c.second.chunked(11).map { e("input_json_delta").put("partial_json", it) }.toTypedArray()); l += e("ping"); l += e("message_delta").put("delta", JSONObject().put("stop_reason", stop ?: if (calls.isEmpty()) "end_turn" else "tool_use")); l += e("message_stop"); return l }
    }
}

/** What a language model may see and propose, how that is carried out and undone, and the pages and the network that lead to it. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class TuneTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val dir get() = app.filesDir.path
    @Before fun fresh() { Prefs.init(app); Prefs.sp.edit().clear().commit(); Profiles.store(emptyList()); Habits.drop(); File(dir, "books").deleteRecursively(); Plans.init(app); Plans.clear(); Tuner.reset(); shadowOf(Looper.getMainLooper()).idle() }
    @After fun end() { Mcp.stop(); Tuner.reset() }
    private fun wait(what: String, f: () -> Boolean) { val end = System.nanoTime() + 15_000_000_000; while (!f()) { check(System.nanoTime() < end) { what }; Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() } }
    private fun j(s: String) = JSONObject(s)
    /** A keyboard that has learned a few words. */
    private fun typed(vararg w: String = arrayOf("women ", "shijie ", "nihao ")): Harness { val h = Harness(); h.ctl.clearLearned {}; repeat(3) { for (x in w) { h.type(x); h.settle() } }; h.service.onFinishInputView(true); h.settle(); return h }
    private fun learned() = Native.learned(dir, "", 999).lines().filter { it.isNotEmpty() }.map { it.split('\t')[0] + it.split('\t')[2] }
    private fun word(t: String, k: String = "x", kind: String = "zh", doubt: Boolean = false) = Share.Word(kind, k, t, 3f, doubt)

    // ---- settings and costs
    @Test fun pairs() { assertTrue(Pairs.beside('f', 'g') && Pairs.beside('g', 't') && Pairs.beside('a', 'z') && Pairs.beside('q', 'a')); assertFalse(Pairs.beside('f', 'f') || Pairs.beside('f', 'h') || Pairs.beside('q', 'z') || Pairs.beside('p', 'q') || Pairs.beside('f', '1'))
        assertEquals(0f, Pairs.cost('f'.code, 'g'.code)); Prefs.pairs = "fg:-1.5,xx:1,q:2,qw:NaN,gh:9"; assertEquals(-1.5f, Pairs.cost('f'.code, 'g'.code)); assertEquals(0f, Pairs.cost('g'.code, 'f'.code)); assertEquals(2f, Pairs.cost('g'.code, 'h'.code)); assertEquals(0f, Pairs.cost(0x80, 'g'.code)); assertEquals(setOf("fg", "gh"), Pairs.read().keys)
        // f instead of g: the more often that happened, the sooner is guo thought of.
        val h = Harness(); fun at(p: String): Int { Prefs.pairs = p; h.type("fuojia"); h.settle(); val c = h.cands(); repeat(6) { h.tap(h.code(dev.typemore.ime.layout.K.DEL)) }; h.settle(); return c.indexOf("国家").let { if (it < 0) 999 else it } }; val none = at(""); assertTrue("$none", at("fg:-2") <= none); assertTrue(at("fg:2") >= none); h.close() }
    @Test fun knobs() { for (n in Knobs.names) { val was = Knobs.get(n)!!; val to = if (n == "japanese_in_chinese") "always" else if (was == "on") "off" else "on"; assertEquals(to, Knobs.fit(n, " ${to.uppercase()}")); Knobs.set(n, to); assertEquals(n, to, Knobs.get(n)); assertNull(Knobs.fit(n, "perhaps")); assertTrue(Knobs.title(n).isNotEmpty() && Knobs.say(n, to).isNotEmpty()); Knobs.set(n, was); assertEquals(was, Knobs.get(n)) }
        assertEquals("0", Knobs.get("pair:fg")); Knobs.set("pair:fg", "-0.75"); assertEquals("-0.75", Knobs.get("pair:fg")); assertEquals("fg:-0.75", Prefs.pairs); Knobs.set("pair:fg", "0"); assertEquals("", Prefs.pairs); for (x in listOf("pair:fk", "pair:f", "pair:", "fuzzy:x=y", "theme", "")) assertNull(x, Knobs.get(x)); assertNull(Knobs.fit("pair:fg", "3")); assertNull(Knobs.fit("pair:fg", "NaN")); assertEquals(Knobs.VERSION, Knobs.now().getInt("version")) }

    // ---- what may be seen
    @Test fun kept() { for (x in listOf("13800138000", "a@b.c", "https://x", "example.com", "尾号4821", "+81 90-1234", "www.x")) assertTrue(x, Share.net(x)); for (x in listOf("你好", "K8s", "3D打印", "node", "第3章")) assertFalse(x, Share.net(x))
        for (x in listOf("张伟", "王小明", "欧阳娜娜", "建设路", "幸福小区", "实验中学")) assertTrue(x, Share.doubtful("zh", x)); for (x in listOf("琪露诺", "单反", "手冲咖啡")) assertFalse(x, Share.doubtful("zh", x)); assertTrue(Share.doubtful("ja", "佐藤美咲")); assertFalse(Share.doubtful("ja", "食べる")); assertTrue(Share.doubtful("abc", "Kiri")); assertFalse(Share.doubtful("abc", "API")); assertFalse(Share.doubtful("abc", "kotlin")) }
    @Test fun sharing() { val h = typed(); val l = Share.read(app); assertEquals(setOf("我们", "世界", "你好"), l.map { it.text }.toSet()); assertTrue(l.all { it.on }); Plans.choose(l[0].id, false); assertEquals(2, l.count { it.on }); Prefs.tuneMost = 50; val w = word("张伟", doubt = true); assertFalse(w.on); Plans.choose(w.id, true); assertTrue(w.on); h.close() }

    // ---- proposing
    @Test fun proposals() { val h = typed(); val w = Share.read(app); val t = Tools(app, { w }, { "m" }, true); assertTrue(t.overview().contains("\"visible\": 3")); assertTrue(t.run("list_words", j("{}")).text.contains("zh\t我们\two men\t")); assertTrue(t.run("list_words", j("{kind:'xx'}")).bad); assertEquals("No words.", t.run("list_words", j("{kind:'ja'}")).text); assertTrue(t.run("rm", j("{}")).bad)
        val r = t.run("propose", j("""{"title":"试试","add":[{"why":"常用","words":[{"word":"梅鹿雾滩","reading":"mei lu wu tan"},{"word":"你好","reading":"ni hao"},{"word":"雾雨","reading":"wu"},{"word":"k8s","reading":"k8s"},{"word":"ドンキ","reading":"tangjihede"},{"word":"霊夢撮影","reading":"れいむさつえい"},{"word":"梅鹿雾滩","reading":"mei lu wu tan"}]}],"remove":[{"why":"错","how":"never","words":["世界","没有"]}],"settings":[{"name":"fuzzy:zh=z","value":"on","why":"数字"},{"name":"theme","value":"1","why":""},{"name":"pair:fg","value":"-7","why":""},{"name":"typo_correction","value":"on","why":""}]}"""))
        assertFalse(r.text, r.bad); val o = j(r.text); assertEquals(5, o.getInt("accepted")); val no = o.getJSONArray("refused"); assertEquals(setOf("你好", "雾雨", "k8s", "没有", "theme", "pair:fg", "typo_correction"), (0 until no.length()).map { no.getJSONObject(it).getString("item") }.toSet())
        val p = Plans.waiting.single(); assertEquals("试试", p.title); assertEquals(o.getString("id"), p.id); assertEquals(3, p.of(Plan.What.ADD).size); t.run("propose", j("""{"title":"","add":[{"why":"","words":[{"word":"雾滩梅鹿","reading":"wu tan mei lu"}]}]}""")); assertEquals("one run, one plan", 1, Plans.waiting.size); assertEquals(6, p.items.size); assertTrue(t.run("propose", j("""{"title":"x"}""")).bad)
        assertEquals("waiting for the user", Plans.status(p.id).getString("status")); assertEquals("unknown", Plans.status("x").getString("status")); Plans.refuse(p); assertEquals("rejected", Plans.status(p.id).getString("status")); h.close() }
    @Test fun boostReplaceAndQuery() {
        val h = typed(); val w = Share.read(app); val t = Tools(app, { w }, { "m" }, true)
        assertTrue(t.overview().contains("\"usage_maturity\""))
        assertTrue(t.run("list_words", j("""{"query":"我们"}""")).text.contains("我们"))
        assertEquals("No words.", t.run("list_words", j("""{"query":"不存在"}""")).text)
        // boost works even for words already shipped in the built-in dictionary!
        val r = t.run("propose", j("""{"title":"后端词汇提权","boost":[{"why":"提高常用技术词权重","weight":12,"words":[{"word":"你好","reading":"ni hao"},{"word":"架构","reading":"jia gou"}]}]}"""))
        assertFalse(r.text, r.bad); val p = Plans.waiting.single(); assertEquals(2, p.of(Plan.What.BOOST).size)
        // replace=true revises the waiting plan cleanly instead of only appending
        val r2 = t.run("propose", j("""{"title":"只要架构","replace":true,"boost":[{"why":"只提权架构","weight":10,"words":[{"word":"架构","reading":"jia gou"}]}]}"""))
        assertFalse(r2.text, r2.bad); assertEquals(1, Plans.waiting.size); assertEquals(1, p.items.size); assertEquals("架构", p.items[0].name)
        p.items[0].on = false; t.run("propose", j("""{"title":"x","replace":true,"boost":[{"why":"","words":[{"word":"架构","reading":"jia gou"},{"word":"并发","reading":"bing fa"}]}]}""")); assertEquals("what was unticked stays so", listOf("架构" to false, "并发" to true), p.items.map { it.name to it.on })
        Plans.refuse(p); h.close()
    }
    /** What ranks higher does so on its own: nothing of it is learning, so nothing that was learned can get lost with it. */
    @Test fun higher() {
        val h = typed("shijian "); val t = Tools(app, { emptyList() }, { "m" }, false); fun top(x: String): String { h.start(); h.type(x); h.settle(60); val c = h.cands()[0]; h.ctl.clearComposing(); h.settle(30); return c }; fun saved() { h.service.onFinishInputView(true); h.settle(); val c = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { c.countDown() }; c.await() }
        fun times() = Native.learned(dir, "", 999).lines().filter { it.isNotEmpty() }.map { it.split('\t') }.associate { it[0] + it[2] to Math.round(it[3].toFloat()) }
        val first = top("shijian"); assertNotEquals("实践", first); val was = times()
        val r = j(t.run("propose", j("""{"title":"b","boost":[{"why":"","weight":20,"words":[{"word":"实践","reading":"shi jian"},{"word":"银行","reading":"yin xing"}]}]}""")).text); assertEquals(1, r.getInt("accepted")); assertEquals("银行", r.getJSONArray("refused").getJSONObject(0).getString("item"))
        fun apply() { var ok: Boolean? = null; Plans.apply(app, Plans.waiting.single()) { ok = it }; wait("applied") { ok != null }; assertTrue(ok!!) }; fun undo() { var ok: Boolean? = null; Plans.undo(app, Plans.log.first()) { ok = it }; wait("undone") { ok != null }; assertTrue(ok!!) }
        apply(); assertEquals("实践", top("shijian")); saved(); assertEquals("not learned", was, times()); assertEquals(1, Books.list(app).single().words)
        // Used meanwhile, it is learned like any other word, and that stays.
        h.start(); repeat(2) { h.type("shijian "); h.settle() }; undo(); saved(); assertTrue(Books.list(app).isEmpty()); assertEquals(2, times()["zh实践"]); assertEquals(was["zh$first"], times()["zh$first"])
        // What is never to be suggested stays so, and is not worth a place in a plan.
        TypemoreService.instead { Native.relearn(dir, "zh", "实践", 1) }; assertTrue(t.run("propose", j("""{"title":"b","boost":[{"why":"","words":[{"word":"实践","reading":"shi jian"}]}],"add":[{"why":"","words":[{"word":"实践","reading":"shi jian"}]}]}""")).bad); assertTrue("!zh实践" in learned())
        assertTrue(t.run("list_words", j("{kind:'blocked'}")).bad); assertFalse(t.overview().contains("blocked"))
        // Only for the language it is about, and a new word needs the right reading no less.
        val r2 = j(t.run("propose", j("""{"title":"b","boost":[{"why":"","words":[{"word":"人気","reading":"にんき"},{"word":"実践","reading":"じっせん"}]}],"add":[{"why":"","words":[{"word":"银行","reading":"yin xing"}]}]}""")).text); assertEquals(2, r2.getInt("accepted")); assertEquals("is not read \"yin xing\"", r2.getJSONArray("refused").getJSONObject(0).getString("reason")); Plans.refuse(Plans.waiting.single()); TypemoreService.instead { Native.relearn(dir, "zh", "霊夢撮影", 1) }; assertEquals(1, j(t.run("propose", j("""{"title":"b","add":[{"why":"","words":[{"word":"霊夢撮影","reading":"れいむさつえい"}]}]}""")).text).getInt("accepted")); Plans.refuse(Plans.waiting.single())
        // Undone before a keyboard was there to notice.
        h.close(); t.run("propose", j("""{"title":"c","boost":[{"why":"","weight":20,"words":[{"word":"事件","reading":"shi jian"}]}]}""")); apply(); undo(); assertTrue(File(dir, "books").listFiles().orEmpty().none { it.name.endsWith(".used") || it.name.endsWith(".book") })
    }
    /** Something Japanese that typing Chinese leads to, as good as what comes with the app, until it is undone. */
    @Test fun japanese() {
        val h = Harness(); val t = Tools(app, { emptyList() }, { "m" }, false); fun top(x: String): List<String> { h.start(); h.type(x); h.settle(60); val c = h.cands(); h.ctl.clearComposing(); h.settle(30); return c }
        assertFalse("よるしかぜ" in top("yexinghun"))
        val o = j(t.run("propose", j("""{"title":"新艺人","japanese":[{"why":"常听","words":[{"forms":["よるしかぜ","夜しかぜ"],"chinese":["夜行魂","~晚上好","abc"],"romaji":[]},{"forms":["なとりん"],"chinese":[],"romaji":[]},{"forms":["ドンキ"],"chinese":["唐吉诃德"],"romaji":["donki"]},{"forms":["雲"],"chinese":["云"],"romaji":[]},{"forms":[],"chinese":["东京"],"romaji":[]}]}]}""")).text)
        assertEquals(o.toString(), 2, o.getInt("accepted")); val no = o.getJSONArray("refused"); assertEquals(setOf("よるしかぜ: abc", "ドンキ", "雲"), (0 until no.length()).map { no.getJSONObject(it).getString("item") }.filter { it[0] != '{' }.toSet())
        val p = Plans.waiting.single(); assertEquals(listOf("よるしかぜ" to "夜行魂 晚上好", "なとりん" to "なとりん"), p.of(Plan.What.ADD).map { it.name to it.value }); var ok: Boolean? = null; Plans.apply(app, p) { ok = it }; wait("applied") { ok != null }; assertTrue(ok!!); assertEquals(2, Books.list(app).single().words)
        assertEquals(listOf("よるしかぜ", "夜しかぜ", "夜行魂"), top("yexinghun").take(3)); assertEquals("晚上好", top("wanshanghao")[0]); assertEquals("なとりん", top("natorin")[0]); assertEquals("ドンキ", top("tangjihede")[0])
        ok = null; Plans.undo(app, Plans.log.first()) { ok = it }; wait("undone") { ok != null }; assertTrue(ok!!); assertFalse("よるしかぜ" in top("yexinghun")); assertEquals("ドンキ", top("tangjihede")[0]); h.close()
    }
    @Test fun tooMuch() { val t = Tools(app, { emptyList() }, { "m" }, false); val a = "abcdefghij"; val w = JSONArray(); for (i in 0 until 600) w.put(JSONObject().put("word", "Xq" + a[i / 100] + a[i / 10 % 10] + a[i % 10]).put("reading", "xq" + a[i / 100] + a[i / 10 % 10] + a[i % 10]))
        val o = j(t.run("propose", JSONObject().put("title", "x".repeat(99)).put("add", JSONArray().put(JSONObject().put("why", "a\nb").put("words", w)))).text); assertEquals(Plans.WORDS, o.getInt("accepted")); assertEquals(40, o.getJSONArray("refused").length()); assertEquals(60, o.getInt("more_refused")); assertEquals(40, Plans.waiting[0].title.length); assertEquals("a b", Plans.waiting[0].items[0].why)
        repeat(12) { t.run("propose", j("""{"title":"t$it","settings":[{"name":"fuzzy:zh=z","value":"on","why":""}]}""")) }; assertEquals(10, Plans.waiting.size) }

    /** What is ticked happens, in the keyboard that is running, and all of it can be taken back. */
    @Test fun applyAndUndo() { val h = typed(); val w = Share.read(app); val t = Tools(app, { w }, { "m" }, true); Prefs.days = "${java.time.LocalDate.now().toEpochDay() - 1},100,9,60,40"; Habits.drop()
        t.run("propose", j("""{"title":"试试","add":[{"why":"","words":[{"word":"荷兰梅鹿雾滩","reading":"he lan mei lu wu tan"},{"word":"雾滩梅鹿荷兰","reading":"wu tan mei lu he lan"}]}],"remove":[{"why":"","how":"never","words":["世界"]},{"why":"","how":"forget","words":["我们"]}],"settings":[{"name":"fuzzy:zh=z","value":"on","why":""},{"name":"pair:fg","value":-0.5,"why":""}]}"""))
        val p = Plans.waiting.single(); p.items.first { it.name == "雾滩梅鹿荷兰" }.on = false; var ok: Boolean? = null; Plans.apply(app, p) { ok = it }; wait("applied") { ok != null }; assertTrue(ok!!); assertEquals(1, Prefs.fuzzy); assertEquals("fg:-0.50", Prefs.pairs); assertEquals(listOf("!zh世界", "zh你好"), learned())
        val b = Books.list(app).single(); assertEquals("试试", b.title); assertEquals("AI 调优", b.format); assertEquals(1, b.words); val s = Plans.status(p.id); assertEquals("applied", s.getString("status")); assertEquals(5, s.getJSONArray("applied").length()); assertTrue(Plans.waiting.isEmpty())
        fun top(x: String): List<String> { h.type(x); h.settle(60); val c = h.cands(); h.ctl.clearComposing(); h.settle(30); return c }; h.start(); assertEquals("荷兰梅鹿雾滩", top("helanmeiluwutan")[0]); assertFalse("世界" in top("shijie")); h.service.onFinishInputView(true); h.settle()
        val d = Plans.log.single(); assertEquals(listOf(100, 9, 60, 40), d.week); assertNull("no day has passed", Plans.after(d))
        // Nothing of it is lost when the app is started again, and what the user has set since stays.
        val f = File(dir, "tune/plans.json"); val saved = f.readText(); val again = dev.typemore.ime.tune.Done.of(j(saved).getJSONArray("done").getJSONObject(0)); assertEquals(d.json().toString(), again.json().toString()); Knobs.set("pair:fg", "1")
        ok = null; Plans.undo(app, d) { ok = it }; wait("undone") { ok != null }; assertTrue(ok!!); assertEquals(0, Prefs.fuzzy); assertEquals("fg:1.00", Prefs.pairs); assertTrue(Books.list(app).isEmpty()); h.start(); h.type("a"); h.settle(); h.ctl.clearComposing(); val c = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { c.countDown() }; c.await(); assertEquals(setOf("zh世界", "zh你好", "zh我们"), learned().toSet()); assertEquals("applied, then undone", Plans.status(p.id).getString("status"))
        assertTrue("世界" in top("shijie")); val gone = java.util.concurrent.CountDownLatch(1); TypemoreService.clearLearned(app) { gone.countDown() }; gone.await(); assertTrue(Plans.log.isEmpty()); assertFalse(f.exists()); h.close() }
    @Test fun afterwards() { val today = java.time.LocalDate.now().toEpochDay(); Prefs.days = (0L..20L).joinToString(";") { "${today - 20 + it},10,1,5,4" }; Habits.drop(); fun d(day: Long) = dev.typemore.ime.tune.Done(Plan("x", "", "", 0), day, emptyMap(), "", "", listOf(1, 1, 1, 1))
        assertNull(Plans.after(d(today))); assertEquals(10, Plans.after(d(today - 1))!!.keys); assertEquals(70, Plans.after(d(today - 7))!!.keys); assertEquals(70, Plans.after(d(today - 12))!!.keys) }

    // ---- talking to a model
    private val tool = Agent.Tool("look", "Looks", j("""{"type":"object","properties":{"at":{"type":"string"}}}"""))
    private fun profile(url: String, anthropic: Boolean = false, model: String = "m-1", extra: String = "") = Profile(7, "Fake", anthropic, url, model, "k", extra)
    @Test fun openFormat() { FakeAgent({ FakeAgent.open("好的，", "look" to j("{at:'a'}"), "look" to j("{at:'b'}"), think = "let me see") }, { FakeAgent.open("done") }).use { f -> val a = Agent(profile(f.url), "sys", listOf(tool), 1, Llm.Call()); a.say("go"); var said = ""; val t = a.next { said = it }; assertEquals("好的，", said); assertEquals(listOf("a", "b"), t.uses.map { it.args!!.getString("at") })
        a.answer(t.uses.map { Agent.Answer(it, "saw ${it.id}") }); assertEquals("done", a.next {}.text); val m = f.seen[1].getJSONArray("messages"); assertEquals(listOf("system", "user", "assistant", "tool", "tool"), (0 until m.length()).map { m.getJSONObject(it).getString("role") }); val r = m.getJSONObject(2); assertEquals("thoughts go back", "let me see", r.getString("reasoning_content")); val c = r.getJSONArray("tool_calls"); assertEquals("kept", c.getJSONObject(1).getString("extra")); assertEquals("{\"at\":\"b\"}", c.getJSONObject(1).getJSONObject("function").getString("arguments")); assertEquals("c1", m.getJSONObject(4).getString("tool_call_id")); assertFalse(f.seen[0].has("reasoning_effort")) } }
    @Test fun anthropicFormat() { val u = "http://api.anthropic.com"; FakeAgent({ FakeAgent.claude("看看", "look" to "{\"at\":\"a\"}", "look" to "") }, { FakeAgent.claude("", "look" to "{\"at\":\"a") }, { FakeAgent.claude("完成") }).use { f -> f.everywhere { val a = Agent(profile(u, true, "claude-opus-5-6"), "sys", listOf(tool), 0, Llm.Call()); a.say("go"); val t = a.next {}; assertEquals("看看", t.text); assertEquals("a", t.uses[0].args!!.getString("at")); assertEquals(0, t.uses[1].args!!.length())
        a.answer(t.uses.map { Agent.Answer(it, "x", it.id == "t1") }); val b = f.seen[0]; assertEquals("adaptive", b.getJSONObject("thinking").getString("type")); assertEquals("low", b.getJSONObject("output_config").getString("effort")); assertEquals("default", b.getString("fallbacks")); assertTrue(b.getJSONArray("tools").getJSONObject(0).getBoolean("eager_input_streaming"))
        val cut = a.next {}; assertNull("cut off in the middle", cut.uses[0].args); a.answer(cut.uses.map { Agent.Answer(it, "bad", true) }); assertEquals("完成", a.next {}.text); val m = f.seen[2].getJSONArray("messages"); assertEquals(5, m.length()); val c = m.getJSONObject(1).getJSONArray("content"); assertEquals("sig-ned", c.getJSONObject(0).getString("signature")); assertEquals("hm", c.getJSONObject(0).getString("thinking")); assertEquals("a", c.getJSONObject(2).getJSONObject("input").getString("at")); val r = m.getJSONObject(2).getJSONArray("content"); assertEquals(2, r.length()); assertTrue(r.getJSONObject(1).getBoolean("is_error")); assertFalse(r.getJSONObject(0).has("is_error"))
        // What was sent once is never changed.
        assertEquals(f.seen[1].getJSONArray("messages").toString().dropLast(1), m.toString().take(f.seen[1].getJSONArray("messages").toString().length - 1)) } } }
    private fun fails(what: String, vararg turns: (JSONObject) -> List<Any>, url: String? = null): String = FakeAgent(*turns).use { f -> val a = Agent(profile(url ?: f.url), "s", listOf(tool), 2, Llm.Call()); a.say("go"); try { f.everywhere { a.next {} }; error("$what: it worked") } catch (e: Llm.Failure) { e.message!! } }
    @Test fun trouble() { assertTrue(fails("cut", { FakeAgent.open("abc", stop = "length") }).contains("截断")); assertTrue(fails("refused", { FakeAgent.open("abc", stop = "content_filter") }).isNotEmpty()); assertTrue(fails("tools", { listOf(400, "m-1 does not support tools") }).contains("不支持工具调用")); assertTrue(fails("key", { listOf(401, "bad key") }).contains("bad key"))
        // Where the depth of thought cannot be set it is left alone.
        FakeAgent({ assertEquals("max", it.getString("reasoning_effort")); listOf(400, "Function tools with reasoning_effort are not supported") }, { assertFalse(it.has("reasoning_effort")); FakeAgent.open("ok") }).use { f -> f.everywhere { val a = Agent(profile("http://api.deepseek.com/v1", model = "gpt-6"), "s", listOf(tool), 2, Llm.Call()); a.say("go"); assertEquals("ok", a.next {}.text) } }
        FakeAgent({ listOf(503, "busy") }, { listOf(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "ha"))))) }, { FakeAgent.open("ok") }).use { f -> val a = Agent(profile(f.url), "s", listOf(tool), 2, Llm.Call()); a.say("go"); assertEquals("ok", a.next {}.text); assertEquals("what was cut off is no answer", 1, f.seen[2].getJSONArray("messages").length() - 1) } }

    /** The thinking models of OpenAI take tools only in this format. Nothing is kept there, so all of it goes back, the thoughts too. */
    @Test fun responsesFormat() { FakeAgent({ FakeAgent.items("好的，看看", "look" to "{\"at\":\"a\"}", "look" to "", "look" to "{\"at\":\"b") }, { FakeAgent.items("完成") }, { FakeAgent.items("不客气") }).use { f -> f.everywhere {
        val a = Agent(profile("http://api.openai.com/v1", model = "gpt-6.1-terra", extra = """{"max_completion_tokens":9000,"verbosity":"low"}"""), "sys", listOf(tool), 1, Llm.Call()); a.say("go"); var said = ""; val t = a.next { said = it }; assertEquals("好的，看看", said); assertEquals("好的，看看", t.text); assertTrue(a.waiting)
        assertEquals("a", t.uses[0].args!!.getString("at")); assertEquals(0, t.uses[1].args!!.length()); assertNull("cut off in the middle", t.uses[2].args)
        val b = f.seen[0]; assertEquals("v1/responses", f.paths[0]); assertEquals("medium", b.getJSONObject("reasoning").getString("effort")); assertEquals("low", b.getJSONObject("text").getString("verbosity")); assertEquals(9000, b.getInt("max_output_tokens")); for (k in listOf("messages", "reasoning_effort", "verbosity", "max_completion_tokens")) assertFalse(k, b.has(k))
        assertFalse(b.getBoolean("store")); assertEquals("sys", b.getString("instructions")); b.getJSONArray("tools").getJSONObject(0).run { assertEquals("look", getString("name")); assertFalse(getBoolean("strict")); assertTrue(has("parameters")) }
        a.answer(t.uses.map { Agent.Answer(it, "saw ${it.id}") }); assertEquals("完成", a.next {}.text); assertFalse(a.waiting); a.say("谢谢"); assertEquals("不客气", a.next {}.text)
        val i = f.seen[2].getJSONArray("input"); val x = { n: Int -> i.getJSONObject(n) }; assertEquals(listOf("user", "reasoning", "message", "function_call", "function_call", "function_call", "function_call_output", "function_call_output", "function_call_output", "reasoning", "message", "user"), (0 until i.length()).map { x(it).optString("type").ifEmpty { x(it).getString("role") } })
        assertEquals("sealed", x(1).getString("encrypted_content")); assertEquals("commentary", x(2).getString("phase")); assertEquals("{}", x(4).getString("arguments")); assertEquals("call_1", x(7).getString("call_id")); assertEquals("saw call_1", x(7).getString("output")) } } }
    private val instead = "Function tools with reasoning_effort are not supported for gpt-6.1-terra in /v1/chat/completions. To use function tools, use /v1/responses or set reasoning_effort to 'none'."
    /** Somebody else's address for the same models: what they say decides, and what they say can be read. */
    @Test fun responsesWhenAsked() { FakeAgent({ listOf(400, instead) }, { FakeAgent.items("", "look" to "{}") }, { FakeAgent.items("ok") }).use { f -> val a = Agent(profile(f.url, model = "gpt-6.1-terra"), "s", listOf(tool), 1, Llm.Call()); a.say("go"); a.answer(a.next {}.uses.map { Agent.Answer(it, "x") }); assertEquals("ok", a.next {}.text); assertEquals(listOf("v1/chat/completions", "v1/responses", "v1/responses"), f.paths) }
        val m = fails("unknown there", { listOf(400, instead) }, { listOf(404, "no such page") }); assertTrue(m, instead in m && "不支持工具调用" !in m)
        val u = "http://api.openai.com/v1"; fun sent(vararg t: (JSONObject) -> List<Any>) = FakeAgent(*t).use { f -> f.everywhere { val a = Agent(profile(u, model = "gpt-6"), "s", listOf(tool), 1, Llm.Call()); a.say("go"); runCatching { a.next {}.text }.getOrElse { (it as Llm.Failure).message!! } to f.seen.size } }
        val e = JSONObject().put("error", JSONObject().put("code", "invalid_prompt").put("message", "bad prompt")); assertEquals("bad prompt" to 1, sent({ FakeAgent.items("", status = "failed", more = e) }))
        assertTrue(sent({ FakeAgent.items("abc", status = "incomplete", more = j("{incomplete_details:{reason:'max_output_tokens'}}")) }).first.contains("截断")); assertEquals("ok" to 2, sent({ listOf(j("{type:'error',code:'server_error',message:'busy'}")) }, { FakeAgent.items("ok") }))
        assertEquals("cut off is no answer", "ok" to 2, sent({ FakeAgent.items("abc").dropLast(1) }, { FakeAgent.items("ok") })) }
    /** That a model has no tools is only said when that is what it was, and with the words it was said in. */
    @Test fun noTools() { for (x in listOf("registry.ollama.ai/library/gemma3:1b does not support tools", "No endpoints found that support tool use. Try another", "`tool calling` is not supported with this model", "Function calling is not enabled for models/x", "This model does not support function calling.", "该模型不支持工具调用")) assertTrue(x, Agent.noTools(x))
        for (x in listOf(instead, "Function tools with reasoning_effort are not supported", "Thinking mode does not support this tool_choice", "Unsupported parameter: 'tools[0].strict'", "Invalid schema for function 'propose'", "tools.0.name is too long", "Too many tools")) assertFalse(x, Agent.noTools(x))
        val m = fails("tools", { listOf(400, "m-1 does not support tools") }); assertTrue(m, m.endsWith("m-1 does not support tools")); assertTrue(fails("schema", { listOf(400, "Invalid schema for function 'look'") }).contains("Invalid schema"))
        assertEquals("a b", Llm.said("""[{"error":{"message":"a\n b"}}]""")); assertEquals("Provider returned error no tools", Llm.said("""{"error":{"message":"Provider returned error","metadata":{"raw":"no tools"}}}""")); assertEquals("x", Llm.said("""{"error":null,"detail":"x"}""")); assertEquals("upstream down", Llm.said("upstream down")); assertNull(Llm.said("<html>502</html>")); assertNull(Llm.said("")) }

    // ---- the pages
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private inner class Settings(page: String) { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", page)).setup(); val root: View get() = c.get().window.decorView
        fun says() = all(root).filterIsInstance<TextView>().map { it.text.toString() }; fun has(s: String) = says().any { s in it }; fun until(s: String) = wait(s) { has(s) }.also { check(has(s)) }
        fun find(s: String): View { val l = all(root).filter { it !is EditText && (it as? TextView)?.text?.toString()?.let { t -> t == s || t.startsWith("$s\n") } == true }; check(l.isNotEmpty()) { "$s in ${says()}" }; return l.last() }
        fun tap(s: String) { var v = find(s); while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick(); shadowOf(Looper.getMainLooper()).idle() }
        fun pick(i: Int) { shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(i); shadowOf(Looper.getMainLooper()).idle() }
        fun shot(n: String, low: Boolean = false) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; shadowOf(Looper.getMainLooper()).idle(); if (low) all(root).filterIsInstance<android.widget.ScrollView>().forEach { it.scrollTo(0, it.getChildAt(0).height) }; val b = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888); root.draw(android.graphics.Canvas(b)); File(dir, "$n.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        fun end() { c.pause().stop().destroy() } }
    @Test fun wholeWay() { val h = typed(); FakeAgent({ FakeAgent.open("先看看设置。", "get_overview" to j("{}"), "list_words" to j("{}")) }, { FakeAgent.open("", "ask_user" to j("""{"questions":[{"question":"平时写什么比较多？","options":["工作","摄影","游戏"]},{"question":"还有别的吗？"}]}""")) },
        { FakeAgent.open("", "propose" to j("""{"title":"摄影与打错","add":[{"why":"你说常写摄影","field":"摄影","words":[{"word":"荷兰梅鹿雾滩","reading":"he lan mei lu wu tan"},{"word":"焦外雾散","reading":"jiao wai wu san"},{"word":"霊夢撮影","reading":"れいむさつえい"}]}],"remove":[{"why":"像是没打完的词","how":"forget","words":["世界"]}],"settings":[{"name":"fuzzy:zh=z","value":"on","why":"经常把 zh 打成 z"},{"name":"pair:fg","value":"-0.6","why":"过去几天有 12 次想按 g 却按到 f"}]}""")) }, { FakeAgent.open("加了几个摄影词，并打开了一个模糊音。") },
        { FakeAgent.open("", "propose" to j("""{"title":"补充架构提权","boost":[{"why":"提高常用技术词权重","words":[{"word":"架构","reading":"jia gou"}]}]}""")) }, { FakeAgent.open("已把架构加入提权方案啦！") }).use { f ->
        var s = Settings("tune"); assertTrue(s.has("翻译页")); s.end(); Profiles.store(listOf(profile(f.url, model = "m-1").also { it.on = false })); s = Settings("tune"); s.until("3 个词"); s.shot("tune_main"); assertFalse("this provider's ways are unknown", s.has("思考强度")); assertTrue("intro explains capabilities", s.has("我是文乃")); s.tap("学过的词 · 3 个词"); s.until("我们"); s.tap("我们"); s.shot("tune_share"); s.c.get().back(); s.until("2 个词"); s.tap("让文乃来问我")
        s.until("平时写什么比较多？"); s.shot("tune_ask"); s.tap("摄影"); s.tap("提交回答"); s.until("加了几个摄影词"); s.until("发送"); s.shot("tune_done"); val sent = f.seen.joinToString("\n"); assertFalse("taken out", "我们" in sent); assertTrue("世界" in sent && "摄影" in sent && "(no answer)" in sent); assertTrue(f.seen[0].getJSONArray("messages").getJSONObject(1).getString("content").isNotEmpty())
        // Multi-turn follow-up in the same chat session!
        val box = all(s.root).filterIsInstance<EditText>().last(); box.setText("再帮我提高架构权重"); shadowOf(Looper.getMainLooper()).idle(); s.tap("发送"); s.until("已把架构加入提权方案啦！")
        assertTrue("same conversation continues", f.seen.last().getJSONArray("messages").toString().contains("再帮我提高架构权重"))
        s.tap("查看方案"); s.until("摄影：提前和补充 3 个词"); s.until("架构"); s.shot("tune_plan"); s.tap("摄影：提前和补充 3 个词"); s.until("你说常写摄影"); s.shot("tune_part"); s.tap("焦外雾散"); s.c.get().back(); s.tap("应用选中的改动"); s.until("撤销这个方案"); s.shot("tune_applied"); assertEquals(1, Prefs.fuzzy); assertEquals("two are new, one ranks higher", 3, Books.list(app).single().words); assertFalse("zh世界" in learned()); s.tap("撤销这个方案"); ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick(); s.until("已撤销"); assertEquals(0, Prefs.fuzzy); assertTrue(Books.list(app).isEmpty()); s.end() }; h.close() }
    @Test fun domainPickerFlow() { val h = typed(); FakeAgent({ FakeAgent.open("", "propose" to j("""{"title":"技术词提权","boost":[{"why":"编程领域","words":[{"word":"架构","reading":"jia gou"}]}]}""")) }, { FakeAgent.open("已为你提高编程词权重！") }).use { f ->
        Profiles.store(listOf(profile(f.url))); val s = Settings("tune"); s.until("3 个词"); s.tap("让领域词更靠前"); s.until("编程与技术"); s.tap("编程与技术"); s.tap("开始"); s.until("已为你提高编程词权重！"); assertTrue(f.seen[0].toString().contains("编程与技术")); s.end() }; h.close() }
    @Test fun hurry() { val h = typed(); FakeAgent({ FakeAgent.open("", "ask_user" to j("""{"questions":[{"question":"什么？"}]}""")) }, { FakeAgent.open("", "ask_user" to j("""{"questions":[{"question":"再问？"}]}""")) }, { FakeAgent.open("没有要改的。") }, { FakeAgent.open("没有要改的。") }).use { f -> Profiles.store(listOf(profile(f.url))); val s = Settings("tune"); s.until("3 个词"); s.tap("让文乃来问我"); s.until("什么？"); s.tap("就按现在的出方案"); s.until("没有要改的。"); wait("over") { Tuner.state == Tuner.State.DONE }; assertNull(Tuner.plan); assertTrue(f.seen[2].toString().contains("No more questions")); s.end() }; h.close() }
    @Test fun stopping() { val h = typed(); FakeAgent({ FakeAgent.open("", "ask_user" to j("""{"questions":[{"question":"什么？"}]}""")) }).use { f -> Profiles.store(listOf(profile(f.url))); val s = Settings("tune"); s.until("3 个词"); s.tap("让文乃来问我"); s.until("什么？"); s.tap("停止"); assertEquals(Tuner.State.IDLE, Tuner.state); s.until("发送"); Thread.sleep(100); assertEquals(1, f.seen.size); s.end() }; h.close() }

    private fun question(q: String) = FakeAgent.open("", "ask_user" to j("""{"questions":[{"question":"$q","options":["工作","摄影"]}]}"""))
    private fun roles(b: JSONObject) = b.getJSONArray("messages").let { m -> (0 until m.length()).map { m.getJSONObject(it).getString("role") } }
    private fun last(b: JSONObject) = b.getJSONArray("messages").let { it.getJSONObject(it.length() - 1).getString("content") }
    private fun chat(vararg turns: (JSONObject) -> List<Any>, anthropic: Boolean = false, f: (FakeAgent, Settings) -> Unit) { val h = typed(); FakeAgent(*turns).use { a -> Profiles.store(listOf(profile(a.url, anthropic), Profile(8, "Other", false, a.url, "m-2", "k", ""))); Prefs.tuneModel = 7; val s = Settings("tune"); s.until("3 个词"); f(a, s); s.end() }; h.close() }
    private fun Settings.write(t: String) { all(root).filterIsInstance<EditText>().last().setText(t); shadowOf(Looper.getMainLooper()).idle(); tap("发送") }
    private fun over() = wait("over") { !Tuner.active }
    /** Whatever the model still waited for is answered before the next message, or no provider takes it. */
    @Test fun goesOnAfterStopping() = chat({ question("什么？") }, { FakeAgent.open("好的") }) { f, s -> s.tap("让文乃来问我"); s.until("什么？"); s.tap("停止"); s.until("已停止"); s.write("只清理打错的词"); s.until("好的"); over(); assertEquals(listOf("system", "user", "assistant", "tool", "user"), roles(f.seen[1])); assertEquals("只清理打错的词", last(f.seen[1])) }
    /** In the format of Anthropic answers are what the user says as well, and many a provider wants the two sides to take turns. */
    @Test fun takesTurns() { val ask = FakeAgent.claude("", "ask_user" to """{"questions":[{"question":"什么？"}]}"""); chat({ ask }, { listOf(401, "bad key") }, { FakeAgent.claude("好的") }, anthropic = true) { f, s -> s.tap("让文乃来问我"); s.until("什么？"); s.tap("停止"); s.until("已停止"); s.write("只清理打错的词"); s.until("再试一次"); s.write("先不清理了"); s.until("好的"); over()
        assertEquals(listOf("user", "assistant", "user"), roles(f.seen[1])); assertEquals(listOf("user", "assistant", "user"), roles(f.seen[2])); val c = f.seen[2].getJSONArray("messages").getJSONObject(2).getJSONArray("content"); assertEquals(listOf("tool_result", "text", "text"), (0 until c.length()).map { c.getJSONObject(it).getString("type") }); assertEquals(listOf("只清理打错的词", "先不清理了"), (1..2).map { c.getJSONObject(it).getString("text") }) }
        Tuner.reset(); chat({ listOf(401, "bad key") }, { FakeAgent.open("好的") }) { f, s -> s.write("第一句"); s.until("再试一次"); s.write("第二句"); s.until("好的"); over(); assertEquals(listOf("system", "user"), roles(f.seen[1])); assertTrue(last(f.seen[1]).endsWith("第一句\n\n第二句")) } }
    /** What was stopped before it was its turn is not sent, but it was said: it stands in the chat. */
    @Test fun stoppedInTheQueue() = chat({ FakeAgent.open("第一次回答") }, { FakeAgent.open("第二次回答") }) { f, s -> s.write("第一句"); s.until("第一次回答"); over(); fun Any.of(n: String): Any = javaClass.getDeclaredField(n).run { isAccessible = true; get(this@of)!! }
        synchronized(Tuner.of("session").of("agent")) { s.write("第二句"); s.tap("停止") }; Thread.sleep(100); assertEquals(1, f.seen.size); s.write("第三句"); s.until("第二次回答"); over(); assertEquals(2, f.seen.size); assertEquals(listOf("system", "user", "assistant", "user"), roles(f.seen[1])); assertEquals("第二句\n\n第三句", last(f.seen[1])) }
    @Test fun cancelledIsNotSent() = FakeAgent({ FakeAgent.open("ok") }).use { f -> val c = Llm.Call(); val a = Agent(profile(f.url), "s", listOf(tool), 1, c); a.say("go"); c.cancel(); assertTrue(runCatching { a.next {} }.isFailure); assertTrue(f.seen.isEmpty()) }
    @Test fun startsAnewWhileAsked() = chat({ question("第一问？") }, { question("第二问？") }, { FakeAgent.open("完成") }, { FakeAgent.open("完成") }) { f, s -> s.tap("让文乃来问我"); s.until("第一问？"); s.tap("新对话"); assertTrue(Tuner.chat.isEmpty()); s.tap("让文乃来问我"); s.until("第二问？"); s.tap("摄影"); s.tap("提交回答"); s.until("完成"); over(); assertTrue(f.seen[2].toString().contains("摄影")); assertFalse(f.seen[1].toString().contains("第一问")) }
    /** Nothing that was said or answered has to be said again. */
    @Test fun triesAgain() = chat({ question("写什么？") }, { listOf(401, "bad key") }, { FakeAgent.open("", "propose" to j("""{"title":"词","settings":[{"name":"fuzzy:zh=z","value":"on","why":"x"}]}""")) }, { FakeAgent.open("好了") }) { f, s -> s.tap("让文乃来问我"); s.until("写什么？"); s.tap("摄影"); s.tap("提交回答"); s.until("再试一次"); s.shot("tune_failed"); s.tap("再试一次"); s.until("好了"); over(); assertEquals(f.seen[1].getJSONArray("messages").toString(), f.seen[2].getJSONArray("messages").toString()); assertFalse(s.has("bad key")); assertTrue(s.has("写什么？")) }
    /** Another model is told what was said, and the plan that waits. The page keeps all of it. */
    @Test fun anotherModel() = chat({ FakeAgent.open("", "propose" to j("""{"title":"词","settings":[{"name":"fuzzy:zh=z","value":"on","why":"x"}]}""")) }, { FakeAgent.open("第一次回答") }, { FakeAgent.open("第二次回答") }, { FakeAgent.open("第三次回答") }, { FakeAgent.open("第三次回答") }) { f, s ->
        s.write("记住这句话"); s.until("第一次回答"); over(); Prefs.tuneModel = 8; s.c.get().show(false); s.write("继续"); s.until("第二次回答"); over(); assertTrue(s.has("记住这句话")); assertEquals("m-2", f.seen[2].getString("model")); val m = f.seen[2].getJSONArray("messages").toString(); assertTrue(m, "记住这句话" in m && "第一次回答" in m && "fuzzy:zh=z" in m); assertTrue(last(f.seen[2]).endsWith("\n\n继续")); assertEquals(listOf("system", "user"), roles(f.seen[2]))
        // So does another way to begin.
        s.tap("让文乃来问我"); s.until("第三次回答"); over(); assertTrue(s.has("记住这句话")); assertEquals(3, Tuner.chat.count { it.fromUser }) }
    /** A plan has one card, where it was last talked about, and not below every answer after it. */
    @Test fun oneCard() = chat({ FakeAgent.open("", "propose" to j("""{"title":"词","settings":[{"name":"fuzzy:zh=z","value":"on","why":"x"}]}""")) }, { FakeAgent.open("好了") }, { FakeAgent.open("不客气") }, { FakeAgent.open("", "propose" to j("""{"title":"词","settings":[{"name":"fuzzy:sh=s","value":"on","why":"x"}]}""")) }, { FakeAgent.open("加上了") }) { _, s ->
        s.write("开模糊音"); s.until("好了"); over(); s.write("谢谢"); s.until("不客气"); over(); assertNull(Tuner.plan); assertEquals(listOf("好了"), Tuner.chat.filter { it.planId != null }.map { it.text }); s.write("还有 sh"); s.until("加上了"); over(); assertEquals(1, s.says().count { it == "查看方案" }) }
    /** The page is built anew when somebody comes back to it. */
    @Test fun answersStay() = chat({ FakeAgent.open("", "ask_user" to j("""{"questions":[{"question":"写什么？","options":["工作","摄影"],"multi":true},{"question":"还有？"}]}""")) }, { FakeAgent.open("好的") }, { FakeAgent.open("好的") }) { f, s -> s.tap("让文乃来问我"); s.until("写什么？"); s.tap("工作"); s.tap("摄影"); all(s.root).filterIsInstance<EditText>().last().setText("做饭"); s.c.pause().resume(); shadowOf(Looper.getMainLooper()).idle(); s.tap("提交回答"); s.until("好的"); over(); val m = f.seen[1].toString(); assertTrue(m, "工作、摄影" in m && "做饭" in m) }

    // ---- the check-up
    private fun counts(seen: Map<Int, Int>, mixed: Map<Int, Int>, syllables: Int) { Prefs.sounds = (List(9) { seen[it] ?: 0 } + List(9) { mixed[it] ?: 0 } + syllables).joinToString(","); Habits.drop() }
    private fun slips(vararg p: Pair<String, Int>) = Prefs.sp.edit().putString("touch_slips", p.joinToString(",") { (k, n) -> "${(k[0] - 'a') * dev.typemore.ime.ui.TouchModel.KEYS + (k[1] - 'a')}:$n" }).commit()
    private fun much() { Prefs.days = "${java.time.LocalDate.now().toEpochDay()},5000,100,60,40"; Habits.drop() }
    /** Only what happened often enough, and nothing the user has taken back before. */
    @Test fun evidence() { fun all(): Map<String, String> { return Evidence.found().associate { it.name to it.value } }; assertTrue(all().isEmpty()); slips("fg" to 2, "gh" to 3, "op" to 40, "ap" to 9); assertEquals(mapOf("pair:op" to "-1", "pair:gh" to "-0.3"), all()); Prefs.pairs = "op:-1"; assertEquals(setOf("pair:gh"), all().keys); slips()
        Prefs.fuzzy = 1 shl 1 or (1 shl 2); counts(mapOf(0 to 39, 1 to 300, 2 to 300, 3 to 100, 4 to 200), mapOf(0 to 20, 1 to 1, 2 to 2, 3 to 5, 4 to 9), 900); assertEquals(mapOf("fuzzy:ch=c" to "off", "fuzzy:n=l" to "on"), all()); assertEquals("打了 100 次，混了 5 次", Evidence.found().last().why)
        val t = Tools(app, { emptyList() }, { "m" }, true); assertTrue("fuzzy:n=l" in t.overview()); t.check(Evidence.found()); val p = t.close()!!; assertEquals(listOf(Plan.Part.SOUNDS_ON, Plan.Part.SOUNDS_OFF), p.groups.map { it.part }); fun wait1(f: ((Boolean) -> Unit) -> Unit) { var ok: Boolean? = null; f { ok = it }; wait("done") { ok != null }; assertTrue(ok!!) }
        wait1 { Plans.apply(app, p, it) }; assertEquals(1 shl 2 or (1 shl 3), Prefs.fuzzy); wait1 { Plans.undo(app, Plans.log[0], it) }; assertTrue("undone once", all().isEmpty())
        assertTrue(Evidence.early(0)!!.startsWith("误触、常写的领域还看不准，再打大约 500 个字")); much(); assertNull(Evidence.early(50)) }
    /** What needs no model is not sent to one. */
    @Test fun checkedHere() { val h = typed(); FakeAgent({ FakeAgent.open("不客气") }).use { f -> Profiles.store(listOf(profile(f.url))); val s = Settings("tune"); s.until("3 个词"); s.tap("常规套餐（全面体检）"); s.until("没有发现要改的地方"); s.until("误触、模糊音、常写的领域还看不准"); s.shot("tune_check_none", true); assertTrue(Plans.waiting.isEmpty())
        slips("fg" to 12, "op" to 5, "as" to 4); Prefs.fuzzy = 4; counts(mapOf(2 to 400, 3 to 120), mapOf(3 to 15), 900); much(); s.tap("新对话"); s.tap("常规套餐（全面体检）"); s.until("查好了"); s.until("· 减少误触\n· 打开常混的模糊音\n· 关掉用不到的模糊音"); s.until("常写的领域还看不准"); s.shot("tune_check", true); assertTrue(f.seen.isEmpty())
        s.tap("查看方案"); s.until("想按 g 却按到 f"); s.shot("tune_check_plan"); all(s.root).filterIsInstance<android.widget.Switch>().first { it.contentDescription.contains("关掉用不到的模糊音") }.performClick(); s.c.get().back(); s.until("· 打开常混的模糊音"); assertFalse(s.has("· 关掉")); s.tap("应用选中的改动"); wait("applied") { Plans.log.isNotEmpty() && !Plans.busy }; assertEquals(4 or 8, Prefs.fuzzy); assertEquals(setOf("fg", "op", "as"), Pairs.read().keys); s.until("已应用，可以撤销")
        // The conversation goes on from there.
        s.write("谢谢"); s.until("不客气"); over(); assertTrue("pair:fg" in last(f.seen[0])); s.end() }; h.close() }
    /** The model asks for which fields, and touches nothing else. */
    @Test fun checkedFields() { slips("fg" to 12); much(); counts(emptyMap(), emptyMap(), 900); val w = List(50) { word("词$it") }; val some = """"boost":[{"field":"摄影","why":"你选的","words":[{"word":"光圈","reading":"guang quan"},{"word":"快门","reading":"kuai men"}]}]"""
        FakeAgent({ FakeAgent.open("", "propose" to j("""{"title":"抢先",$some}""")) }, { FakeAgent.open("你好像常写这些：", "ask_user" to j("""{"questions":[{"question":"要给哪些领域补词、提前？","options":["摄影","咖啡"],"multi":true}]}""")) }, { FakeAgent.open("", "propose" to j("""{"title":"摄影",$some,"add":[{"field":"摄影","why":"","words":[{"word":"焦外雾散","reading":"jiao wai wu san"}]}],"remove":[{"why":"","how":"forget","words":["词1"]}],"settings":[{"name":"typo_correction","value":"off","why":""}]}""")) }, { FakeAgent.open("摄影的词准备好了。") }).use { f ->
            Tuner.start(app, profile(f.url), Tuner.Goal.CHECKUP, "", w, "常规套餐"); wait("asked") { Tuner.state == Tuner.State.ASKING }; assertTrue(Plans.waiting.isEmpty()); assertTrue("ask_user" in last(f.seen[1])); Tuner.answer(listOf("摄影")); over(); assertEquals(Tuner.State.DONE, Tuner.state)
            val p = Plans.waiting.single(); assertEquals(listOf("SLIPS:", "FIELD:摄影"), p.groups.map { it.key }); assertEquals(3, p.groups[1].items.size); assertTrue("removes no words" in last(f.seen[3]) && "by itself" in last(f.seen[3])); val m = Tuner.chat.last(); assertEquals(p.id, m.planId); assertEquals("摄影的词准备好了。", m.text); assertEquals("", m.note) }
        // Nothing found by the model, or no model there at all: what the app has found is shown all the same.
        for (last in listOf<(JSONObject) -> List<Any>>({ FakeAgent.open("没有特别突出的领域。") }, { listOf(401, "bad key") })) { Tuner.reset(); Plans.clear(); FakeAgent(last).use { f -> Tuner.start(app, profile(f.url), Tuner.Goal.CHECKUP, "", w, "常规套餐"); over(); assertEquals(1, f.seen.size); assertEquals("pair:fg", Plans.waiting.single().items.single().name); assertTrue(Tuner.chat.any { it.planId == Plans.waiting[0].id }) } } }

    // ---- from a computer
    private class Answer(val code: Int, val body: JSONObject?)
    private fun post(body: String, head: Map<String, String> = emptyMap(), token: String = Mcp.token, method: String = "POST", path: String = "/mcp"): Answer { val at = Mcp.url.substringAfter("//").substringBefore("/"); Socket("127.0.0.1", at.substringAfter(':').toInt()).use { s -> val b = body.toByteArray(); val h = linkedMapOf("Host" to at, "Authorization" to "Bearer $token", "Content-Length" to "${b.size}") + head
        s.getOutputStream().run { write("$method $path HTTP/1.1\r\n${h.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }}\r\n".toByteArray()); write(b); flush() }; val r = s.getInputStream().readBytes().toString(Charsets.UTF_8); return Answer(r.split(' ')[1].toInt(), r.substringAfter("\r\n\r\n").takeIf { it.isNotEmpty() }?.let(::JSONObject)) } }
    private fun modern(method: String, params: String = "{}", v: String = "2026-07-28", head: Map<String, String> = emptyMap()): Answer { val p = j(params); p.put("_meta", JSONObject().put("io.modelcontextprotocol/protocolVersion", v).put("io.modelcontextprotocol/clientCapabilities", JSONObject()).put("io.modelcontextprotocol/clientInfo", j("{name:'Claude Code',version:'9'}"))); return post(JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method).put("params", p).toString(), mapOf("MCP-Protocol-Version" to v, "Mcp-Method" to method) + (if (p.has("name")) mapOf("Mcp-Name" to p.getString("name")) else emptyMap()) + head) }
    private fun old(method: String, params: String = "{}", id: String = "\"id\":\"a\",", head: Map<String, String> = emptyMap()) = post("""{"jsonrpc":"2.0",$id"method":"$method","params":$params}""", head)
    private fun serve(words: List<Share.Word> = listOf(word("世界", "shi jie"))) { Mcp.start(app, { words }, InetAddress.getByName("127.0.0.1")); assertTrue(Mcp.on) }
    private fun code(a: Answer) = a.body!!.getJSONObject("error").getInt("code")
    @Test fun mcpModern() { serve(); val d = modern("server/discover"); assertEquals(200, d.code); d.body!!.getJSONObject("result").run { assertEquals("complete", getString("resultType")); assertEquals("2026-07-28", getJSONArray("supportedVersions").getString(0)); assertTrue(getJSONObject("capabilities").has("tools")); assertEquals("private", getString("cacheScope")); assertTrue(has("ttlMs")); assertEquals("typemore", getJSONObject("_meta").getJSONObject("io.modelcontextprotocol/serverInfo").getString("name")) }; assertEquals("Claude Code", Mcp.client)
        val l = modern("tools/list").body!!.getJSONObject("result"); assertEquals(listOf("get_overview", "list_words", "propose", "proposal_status"), (0 until 4).map { l.getJSONArray("tools").getJSONObject(it).getString("name") }); assertTrue(l.has("ttlMs"))
        val r = modern("tools/call", "{name:'propose',arguments:{title:'从电脑',settings:[{name:'fuzzy:zh=z',value:'on',why:'x'}]}}").body!!.getJSONObject("result"); assertFalse(r.getBoolean("isError")); val id = j(r.getJSONArray("content").getJSONObject(0).getString("text")).getString("id"); assertEquals("nothing happens by itself", 0, Prefs.fuzzy); assertEquals("Claude Code", Plans.find(id)!!.from); Plans.refuse(Plans.find(id)!!); assertTrue(modern("tools/call", "{name:'proposal_status',arguments:{id:'$id'}}").body.toString().contains("rejected"))
        assertEquals(400, modern("tools/list", v = "2099-01-01").run { assertEquals(-32022, code(this)); assertEquals("2026-07-28", body!!.getJSONObject("error").getJSONObject("data").getJSONArray("supported").getString(0)); code }); assertEquals(-32020, code(modern("tools/list", head = mapOf("Mcp-Method" to "x")))); assertEquals(-32020, code(modern("tools/call", "{name:'propose'}", head = mapOf("Mcp-Name" to "x")))); assertEquals(200, modern("tools/call", "{name:'get_overview'}", head = mapOf("Mcp-Name" to "=?base64?Z2V0X292ZXJ2aWV3?=")).code)
        modern("nothing").run { assertEquals(404, code); assertEquals(-32601, code(this)) }; assertEquals(-32602, code(modern("tools/call", "{name:'x'}"))); assertEquals(400, old("tools/list", head = mapOf("MCP-Protocol-Version" to "2026-07-28")).code) }
    @Test fun mcpBefore() { serve(); val i = old("initialize", "{protocolVersion:'2025-06-18',capabilities:{},clientInfo:{name:'Older'}}").body!!; assertEquals("a", i.getString("id")); assertEquals("2025-06-18", i.getJSONObject("result").getString("protocolVersion")); assertEquals("typemore", i.getJSONObject("result").getJSONObject("serverInfo").getString("name")); assertEquals("2025-11-25", old("initialize", "{protocolVersion:'2030-01-01'}").body!!.getJSONObject("result").getString("protocolVersion"))
        old("notifications/initialized", id = "").run { assertEquals(202, code); assertNull(body) }; assertEquals(0, old("ping").body!!.getJSONObject("result").length()); val l = old("tools/list", head = mapOf("MCP-Protocol-Version" to "2025-06-18")).body!!.getJSONObject("result"); assertFalse(l.has("resultType")); assertEquals(4, l.getJSONArray("tools").length()); assertTrue(old("tools/call", "{name:'list_words',arguments:{}}").body.toString().contains("世界")); assertEquals(-32601, code(old("resources/list"))) }
    @Test fun mcpDoor() { serve(); val b = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""; assertEquals(200, post(b).code); assertEquals(401, post(b, token = "x").code); assertEquals(401, post(b, token = "").code); assertEquals(403, post(b, mapOf("Origin" to "http://evil.example")).code); assertEquals(403, post(b, mapOf("Host" to "evil.example")).code); assertEquals(405, post("", method = "GET").code); assertEquals(404, post(b, path = "/").code); assertEquals(-32700, code(post("{"))); assertEquals(400, post("[$b]").code); assertEquals(413, post("", mapOf("Content-Length" to "99999999")).code)
        assertEquals(200, post("5\r\n${b.take(5)}\r\n${Integer.toHexString(b.length - 5)};x=y\r\n${b.drop(5)}\r\n0\r\n\r\n", mapOf("Transfer-Encoding" to "chunked")).code); val t = Mcp.token; val u = Mcp.url; Mcp.stop(); assertFalse(Mcp.on); wait("the system takes a moment to close it") { runCatching { Socket("127.0.0.1", u.substringAfterLast(':').substringBefore('/').toInt()).close() }.isFailure }; serve(); assertNotEquals("a new secret every time", t, Mcp.token) }
    /** The door is open only as long as somebody looks at it. */
    @Test fun mcpPage() { val s = Settings("tune"); s.tap("MCP"); s.shot("tune_mcp_off"); serve(); s.c.get().show(false); s.until("claude mcp add"); modern("server/discover"); s.until("Claude Code"); s.shot("tune_mcp"); modern("tools/call", "{name:'propose',arguments:{title:'从电脑来的',settings:[{name:'fuzzy:zh=z',value:'on',why:'x'}]}}"); s.until("从电脑来的"); s.tap("从电脑来的"); assertTrue(Mcp.on); s.tap("全部不要"); assertTrue(Mcp.on); s.c.get().back(); assertFalse(Mcp.on)
        s.tap("MCP"); serve(); s.c.pause().stop(); assertFalse(Mcp.on); s.c.start().resume(); s.until("允许连接"); assertFalse(s.has("claude mcp add")); serve(); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(11)); assertFalse(Mcp.on); assertTrue(s.has("10 分钟没有使用")); s.end() }
}
