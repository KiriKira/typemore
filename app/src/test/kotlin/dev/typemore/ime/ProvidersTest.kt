package dev.typemore.ime

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.llm.Prompt
import dev.typemore.ime.llm.Providers
import dev.typemore.ime.settings.SettingsActivity
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class ProvidersTest {
    @Before fun clean() { Prefs.init(RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().commit(); Profiles.store(emptyList()) }
    private fun preset(n: String) = Providers.all.first { it.name.startsWith(n) }
    private fun ask(p: Profile): Pair<String?, String?> { val l = CountDownLatch(1); var ok: String? = null; var bad: String? = null
        Llm.start(p, Prompt.system("日本語", null, null, false), Prompt.user("你好"), object : Llm.Listener { override fun onText(soFar: String) {}; override fun onDone(text: String) { ok = text; l.countDown() }; override fun onError(message: String) { bad = message; l.countDown() } }); assertTrue(l.await(15, TimeUnit.SECONDS)); return ok to bad }

    @Test fun presets() { for (n in listOf("DeepSeek", "通义千问", "智谱", "Kimi", "豆包", "Claude", "OpenAI", "Gemini", "OpenRouter")) assertEquals(n, preset(n), Providers.of(preset(n).url + "/"))
        for (p in Providers.all) if (!p.local && !p.custom) { assertTrue(p.name, p.url.startsWith("https://") && p.console.startsWith("https://")) }
        assertNull(Providers.of("https://")); assertNull(Providers.of("https://llm.example.com/v1")) }

    @Test fun listsOnlyWhatCanTranslate() { assertEquals(listOf("gemini-3.8-flash", "gpt-6-luna", "qwen4-max"), Providers.chat(listOf("models/gemini-3.8-flash", "gpt-6-luna", "gpt-6-luna:batch", "gpt-audio-mini", "text-embedding-v4", "qwen4-max", "gemini-3.1-flash-lite-image", "gpt-6-luna"))); assertEquals("better all than none", listOf("bge-embed"), Providers.chat(listOf("bge-embed"))) }

    private var switched: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
    private fun askAll(vararg p: Profile): Pair<String?, String?> { val l = CountDownLatch(1); var ok: String? = null; var bad: String? = null
        Llm.start(p.toList(), Prompt.system("日本語", null, null, false), Prompt.user("你好"), object : Llm.Listener { override fun onSwitch(note: String) { switched += note }; override fun onText(soFar: String) {}; override fun onDone(text: String) { ok = text; l.countDown() }; override fun onError(message: String) { bad = message; l.countDown() } }); assertTrue(l.await(15, TimeUnit.SECONDS)); return ok to bad }
    private fun at(s: FakeLlm, n: String, m: String = "m-1") = Profile(n.hashCode().toLong(), n, false, "${s.url}/v1", m, "k", "")
    @Test fun nextInLineWhenTheModelIsRetired() { for ((code, text) in listOf(404 to "gone", 400 to "Model Not Exist", 400 to "模型不存在，请检查模型代码。", 410 to "x")) FakeLlm(code, message = text).use { a -> FakeLlm().use { b -> switched.clear(); val x = at(a, "甲"); val y = at(b, "乙")
        assertEquals("【你好】", askAll(x, y).first); assertEquals(listOf("甲：模型 m-1 可能已下架，改用 乙"), switched); assertEquals(1, a.seen.size); assertTrue("下架" in Llm.trouble(x)!!)
        assertEquals("【你好】", askAll(x, y).first); assertEquals("not asked again, not announced again", 1 to 1, a.seen.size to switched.size); assertNull("another model starts afresh", Llm.trouble(x.copy().also { it.model = "m-2" })) } } }
    @Test fun nextInLineForOtherFailures() { for ((code, why) in listOf(401 to "密钥无效", 402 to "余额不足", 429 to "额度用完", 503 to "服务器出错")) FakeLlm(code).use { a -> FakeLlm().use { b -> switched.clear(); assertEquals("【你好】", askAll(at(a, "甲"), at(b, "乙")).first); assertEquals("no waiting while someone else can answer", 1, a.seen.size); assertTrue("$switched", why in switched.single()) } }
        FakeLlm().use { b -> switched.clear(); assertEquals("【你好】", askAll(Profile(1, "甲", false, "http://127.0.0.1:1/v1", "m", "k", ""), at(b, "乙")).first); assertTrue("$switched", "连不上" in switched.single()) }
        FakeLlm(stop = "refusal").use { a -> FakeLlm().use { b -> val e = askAll(at(a, "甲"), at(b, "乙")).second!!; assertTrue(e, "拒绝" in e); assertEquals("a refusal is an answer", 0, b.seen.size) } }
        FakeLlm(404).use { a -> FakeLlm(401).use { b -> switched.clear(); val e = askAll(at(a, "甲"), at(b, "乙")).second!!; assertTrue(e, e.startsWith("乙：") && "密钥" in e); assertEquals("nobody took over", 0, switched.size); askAll(at(a, "甲"), at(b, "乙")); assertEquals("all in trouble: try again anyway", 2, a.seen.size) } } }
    @Test fun toldEvenWhenTypingCutsIn() { FakeLlm(404).use { a -> FakeLlm(delayMs = 300).use { b -> switched.clear(); val ps = arrayOf(at(a, "甲"), at(b, "乙"))
        val c = Llm.start(ps.toList(), "", Prompt.user("你"), object : Llm.Listener { override fun onSwitch(note: String) { switched += note }; override fun onText(soFar: String) {}; override fun onDone(text: String) {}; override fun onError(message: String) {} })
        val end = System.nanoTime() + 10_000_000_000; while (b.seen.isEmpty()) { check(System.nanoTime() < end); Thread.sleep(5) }; c.cancel(); assertEquals(0, switched.size); assertEquals("【你好】", askAll(*ps).first); assertEquals(listOf("甲：模型 m-1 可能已下架，改用 乙"), switched) } } }
    @Test fun orderAndSwitches() { val a = Profile(1, "甲", false, "https://a.example/v1", "m", "", ""); val b = Profile(2, "乙", false, "https://api.deepseek.com", "m", "", ""); val c = Profile(3, "丙", false, "https://api.deepseek.com", "m", "k", ""); val d = Profile(4, "丁", false, "https://d.example/v1", "m", "k", "", false)
        Profiles.store(listOf(c, a, b, d)); assertEquals("known providers need a key; switched-off ones are never asked", listOf("丙", "甲"), Profiles.active().map { it.name })
        Profiles::class.java.getDeclaredField("cache").apply { isAccessible = true }.set(Profiles, null); assertEquals("kept on disk", listOf(true, true, true, false), Profiles.all().map { it.on }); Profiles.store(listOf(c, a, b, d))
        val s = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("section", "translate")).setup().get(); val at = { x: String -> views(s.window.decorView).first { it.contentDescription == x } }
        at("甲 优先级提高").performClick(); assertEquals(listOf("甲", "丙", "乙", "丁"), Profiles.all().map { it.name }); at("启用 甲").performClick(); assertEquals(listOf("丙"), Profiles.active().map { it.name }); at("启用 丁").performClick(); assertEquals(listOf("丙", "丁"), Profiles.active().map { it.name }); assertTrue("no key, no switch", !at("启用 乙").isEnabled)
        Profiles.store(listOf(c.also { it.name = "DeepSeek"; it.model = "deepseek-flash" }, a.also { it.on = true; it.name = "Kimi"; it.model = "kimi-k3.1-pro-highspeed" }, b.also { it.name = "Gemini" })); val t = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("section", "translate")).setup().get(); shadowOf(android.os.Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS); shot(t, "providers") }

    @Test fun asksNotToThink() { FakeLlm().use { s -> s.everywhere {
        for ((u, m, want) in listOf(Triple("api.deepseek.com", "deepseek-flash", """{"thinking":{"type":"disabled"}}"""), Triple("dashscope.aliyuncs.com/compatible-mode/v1", "qwen3.8-flash", """{"enable_thinking":false}"""), Triple("open.bigmodel.cn/api/paas/v4", "glm-4.7-flash", """{"thinking":{"type":"disabled"}}"""), Triple("open.bigmodel.cn/api/paas/v4", "glm-5.3-flash", """{"reasoning_effort":"low"}"""), Triple("api.moonshot.cn/v1", "kimi-k3.1-pro-highspeed", """{"reasoning_effort":"low"}"""), Triple("api.openai.com/v1", "gpt-6-luna", """{"reasoning_effort":"none"}"""), Triple("openrouter.ai/api/v1", "a/b", """{"reasoning":{"effort":"none"}}"""))) {
            assertEquals("【你好】", ask(Profile(1, "t", false, "http://$u", m, "k", "")).first); val r = s.seen.last(); assertEquals("http://$u/chat/completions", r.path); val w = JSONObject(want); for (k in w.keys()) assertEquals("$u $m", w.get(k).toString(), r.body.get(k).toString()) }
        ask(Profile(1, "t", false, "http://api.deepseek.com", "deepseek-flash", "k", """{"thinking":{"type":"enabled"}}""")); assertEquals("the user's own parameters win", "enabled", s.seen.last().body.getJSONObject("thinking").getString("type"))
        ask(Profile(1, "t", false, "http://llm.example.com/v1", "x", "k", "")); assertEquals("unknown servers get nothing extra", setOf("model", "stream", "messages"), s.seen.last().body.keys().asSequence().toSet()) } } }
    @Test fun modelThatMustThink() { FakeLlm(refuse = { it.has("thinking") }).use { s -> s.everywhere { val p = Profile(1, "t", false, "http://api.deepseek.com", "stubborn-1", "k", "")
        assertEquals("【你好】", ask(p).first); assertEquals("refused once, then accepted", 2, s.seen.size); assertEquals("low", s.seen[1].body.getString("reasoning_effort")); assertEquals("【你好】", ask(p).first); assertEquals("remembered", 3, s.seen.size) } }
        FakeLlm(400).use { s -> s.everywhere { assertTrue("bad key" in ask(Profile(1, "t", false, "http://api.deepseek.com", "stubborn-2", "k", "")).second!!); assertEquals("gives up after the plain request", 3, s.seen.size) } } }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private inner class Form(p: Profile) { val c = Robolectric.buildActivity(SettingsActivity::class.java, Intent()).setup(); val a: SettingsActivity = c.get()
        init { SettingsActivity::class.java.getDeclaredField("editing").apply { isAccessible = true }.set(a, p); SettingsActivity::class.java.getDeclaredMethod("go", String::class.java).apply { isAccessible = true }.invoke(a, "profile") }
        fun field(n: String) = views(a.window.decorView).first { it is EditText && it.contentDescription == n } as EditText
        fun shows(s: String) = views(a.window.decorView).any { it is TextView && s in it.text }
        fun until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { check(System.nanoTime() < end) { "timed out: $what; " + views(a.window.decorView).filterIsInstance<TextView>().joinToString("|") { it.text } }; Thread.sleep(15); shadowOf(android.os.Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS) } }
        fun shot(name: String) = shot(a, name) }
    private fun shot(a: SettingsActivity, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    @Test fun listComesWithTheKey() { FakeLlm(models = listOf("deepseek-v5-pro", "deepseek-flash")).use { s -> s.everywhere { val f = Form(Profile(7, "DeepSeek", false, "http://api.deepseek.com", "deepseek-flash", "", "")); f.until("settled") { true }
        assertEquals("nothing is sent before there is a key", 0, s.listed.size); f.field("API 密钥").setText("wrong-key"); f.until("told so") { f.shows("密钥无效") }
        f.field("API 密钥").setText("right-key-1234"); f.until("the list arrives by itself") { f.shows("共 2 个，点这里更换") }; assertEquals("Bearer right-key-1234", s.listed.last().headers["authorization"]); assertEquals("the model is the user's to change", "deepseek-flash", f.field("模型").text.toString()); f.shot("provider") } } }
    @Test fun retiredModelIsPointedOut() { FakeLlm(models = listOf("deepseek-flash", "deepseek-v4-pro")).use { s -> s.everywhere { val f = Form(Profile(7, "DeepSeek", false, "http://api.deepseek.com", "my-model", "right-key-1234", "")); f.until("list") { f.shows("列表里没有 my-model") }; assertEquals("my-model", f.field("模型").text.toString()) } }
        FakeLlm().use { s -> val f = Form(Profile(8, "本地", false, "${s.url}/v1", "", "", "")); f.until("idle") { true }; Thread.sleep(200); assertEquals("the example address is not contacted", 0, s.listed.size) } }
}
