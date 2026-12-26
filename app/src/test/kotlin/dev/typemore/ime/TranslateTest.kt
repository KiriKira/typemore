package dev.typemore.ime

import dev.typemore.ime.layout.K
import dev.typemore.ime.llm.Into
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.llm.Prompt
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.TilePanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class TranslateTest {
    private fun profile(u: String, anthropic: Boolean) = Profile(1, "t", anthropic, if (anthropic) u else "$u/v1", "m-1", "secret-key", "")
    private fun ask(p: Profile, text: String): Pair<String?, String?> { val l = CountDownLatch(1); var ok: String? = null; var bad: String? = null
        Llm.start(p, Prompt.system("日本語", null, false), Prompt.user(text), object : Llm.Listener { override fun onText(soFar: String) {}; override fun onDone(text: String) { ok = text; l.countDown() }; override fun onError(message: String) { bad = message; l.countDown() } }); assertTrue(l.await(15, TimeUnit.SECONDS)); return ok to bad }
    private fun Harness.until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { check(System.nanoTime() < end) { "timed out: $what; text=$text" }; Thread.sleep(15); settle(20) } }

    @Test fun bothProtocols() { FakeLlm().use { s ->
        assertEquals("【你好\n世界】", ask(profile(s.url, true), "你好\n世界").first); assertEquals("【你好】", ask(profile(s.url, false), "你好").first)
        assertEquals("/v1/messages", s.seen[0].path); assertEquals("secret-key", s.seen[0].headers["x-api-key"]); assertEquals("/v1/chat/completions", s.seen[1].path); assertEquals("Bearer secret-key", s.seen[1].headers["authorization"])
        assertFalse("third-party endpoints get only the common fields", s.seen[0].body.has("fallbacks") || s.seen[0].body.has("output_config")) } }
    @Test fun failures() { FakeLlm(401).use { val e = ask(profile(it.url, true), "x").second!!; assertTrue(e, "密钥" in e && "bad key" in e) }; FakeLlm(stop = "refusal").use { assertTrue("拒绝" in ask(profile(it.url, true), "x").second!!) }; FakeLlm(stop = "length").use { assertTrue("截断" in ask(profile(it.url, false), "x").second!!) }; assertTrue(ask(profile("http://127.0.0.1:1", false), "x").second!!.isNotEmpty()) }

    @Test fun translateWhileTyping() { FakeLlm(delayMs = 5).use { s -> val h = Harness { trDelay = 150 }; Profiles.store(listOf(profile(s.url, false)))
        h.service.onTool(StripView.Tool.TRANSLATE); h.settle(400); h.type("nihao "); h.until("live translation") { h.text == "【你好】" }; h.shot("translate_bar")
        h.type("shijie "); h.until("updated translation") { h.text == "【你好世界】" }; h.tap(h.code(K.DEL)); h.until("after delete") { h.text == "【你好世】" }
        h.tap(h.code(K.ENTER)); h.until("sent") { h.text == "【你好世】" }; h.type("zai "); h.until("next sentence is appended") { h.text == "【你好世】【在】" }
        h.service.translateClose(); h.settle(400); h.type("ma "); h.until("plain typing again") { h.text.endsWith("吗") || h.text.endsWith("嘛") || h.text.endsWith("妈") }; h.close() } }
    @Test fun targetFollowsWhatIsTyped() { FakeLlm(delayMs = 5).use { s -> val h = Harness { trDelay = 150 }; Profiles.store(listOf(profile(s.url, false))); fun asked() = s.seen.lastOrNull()?.body?.getJSONArray("messages")?.getJSONObject(0)?.getString("content").orEmpty()
        fun bar() = h.stage.translate.from
        val ctl = h.service.javaClass.getDeclaredField("ctl").apply { isAccessible = true }.get(h.service) as dev.typemore.ime.ime.Controller
        h.service.onTool(StripView.Tool.TRANSLATE); h.settle(400); assertEquals(Langs.ZH, bar()); h.type("nihao "); h.until("Chinese") { h.text == "【你好】" }; assertTrue(asked(), "into 日本語" in asked())
        h.tap(h.code(K.LANG)); h.settle(); assertEquals("what is there stays Chinese", Langs.ZH, bar()); h.type("ok "); h.until("mixed") { h.text.contains("ok", true) }; assertEquals(Langs.ZH, bar()); assertTrue(asked(), "into 日本語" in asked())
        h.tap(h.code(K.ENTER)); h.until("sent") { h.stage.translate.from == Langs.EN }; h.type("see you "); h.until("English") { h.text.contains("see you", true) }; assertTrue(asked(), "into 简体中文" in asked()); h.shot("translate_bar_english")
        h.service.translateTarget(); h.settle(300); val p = h.stage.panel as TilePanel; val tiles = p.javaClass.getDeclaredField("tiles").apply { isAccessible = true }.get(p) as List<*>; val l = tiles.map { it as TilePanel.Tile }; assertFalse("not into itself", l.any { it.label == Langs.EN }); assertEquals(listOf(Langs.ZH), l.filter { it.on }.map { it.label })
        l.first { it.label == Langs.KO }.run(); h.until("another language") { "into 한국어" in asked() }; assertEquals(listOf(Langs.JA, Langs.KO), listOf(Into.abroad, Into.home))
        h.service.translateClose(); h.settle(400); h.service.onTool(StripView.Tool.TRANSLATE); h.settle(400); val n = s.seen.size; ctl.paste("这个周末我们一起去看花吧"); h.until("pasted") { s.seen.size > n }; assertTrue("pasted text is looked at: " + asked(), "into 日本語" in asked()); h.close() } }
    @Test fun incoming() { FakeLlm().use { s -> val h = Harness(); Profiles.store(listOf(profile(s.url, true))); val m = h.service.javaClass.getDeclaredMethod("translateIncoming", String::class.java).apply { isAccessible = true }; m.invoke(h.service, "明日は何時に集合？"); h.until("result") { find(h.stage.panel)?.contains("【明日は何時に集合？】") == true }; h.shot("translate_incoming"); assertTrue("translated into my language", s.seen[0].body.getString("system").contains("简体中文")); h.close() } }
    private fun find(v: android.view.View?): String? = when (v) { is android.widget.TextView -> v.text.toString(); is android.view.ViewGroup -> (0 until v.childCount).joinToString("|") { find(v.getChildAt(it)) ?: "" }; else -> null }
    @Test fun noProfile() { val h = Harness(); Profiles.store(emptyList()); h.service.onTool(StripView.Tool.TRANSLATE); h.settle(300); h.type("nihao "); h.settle(800); assertEquals("nothing is sent and nothing is lost", "", h.text.replace("你好", "")); h.close() }
}
