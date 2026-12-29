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
import dev.typemore.ime.ui.dp
import android.view.MotionEvent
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
    // ---- the cursor in the text that is being translated

    private val Harness.bar get() = stage.translate
    private fun Harness.barField(n: String): Any = bar.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(bar)!!
    private val Harness.at get() = barField("at") as Int; private val Harness.typed get() = barField("text") as String
    /** Where the bar draws what is behind the first [i] characters. */
    private fun Harness.barX(i: Int): Float { val p = barField("p") as android.graphics.Paint; return dp(40f) + barField("shift") as Float + p.measureText(typed, 0, i) }
    private fun Harness.finger(a: Int, x: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, bar.height / 2f, 0); bar.dispatchTouchEvent(e); e.recycle() }
    private fun Harness.point(i: Int) { val x = barX(i); finger(MotionEvent.ACTION_DOWN, x); settle(20); finger(MotionEvent.ACTION_UP, x); settle(50) }
    private fun translating(f: Harness.(FakeLlm) -> Unit) { FakeLlm(delayMs = 5).use { s -> val h = Harness { trDelay = 150 }; Profiles.store(listOf(profile(s.url, false))); h.service.onTool(StripView.Tool.TRANSLATE); h.settle(400); h.f(s); h.close() } }

    @Test fun cursorByFinger() = translating { type("nihao shijie "); until("live") { text == "【你好世界】" }; assertEquals(4, at)
        point(2); assertEquals(2, at); shot("translate_cursor"); type("ma "); until("in the middle") { text.length == 7 && text.startsWith("【你好") && text.endsWith("世界】") }; assertEquals("behind what was typed", 3, at)
        tap(code(K.DEL)); until("before the cursor") { text == "【你好世界】" }; assertEquals(2, at); service.onTakeBack(); until("back in its place") { text.length == 7 && text.endsWith("世界】") }; tap(code(K.DEL)); until("gone again") { text == "【你好世界】" }
        point(0); assertEquals(0, at); val n = sent.size; tap(code(K.DEL)); settle(400); assertEquals("nothing in front of it", "【你好世界】", text); assertEquals("and the app hears nothing of it", n, sent.size)
        finger(MotionEvent.ACTION_DOWN, barX(0)); finger(MotionEvent.ACTION_MOVE, barX(2)); settle(50); assertEquals("follows the finger", 2, at); finger(MotionEvent.ACTION_MOVE, bar.width - 1f); settle(50); assertEquals(4, at); finger(MotionEvent.ACTION_UP, bar.width - 1f); settle(300); assertTrue("and × is not meant", service.javaClass.getDeclaredField("translating").apply { isAccessible = true }.getBoolean(service))
        tap(code(K.ENTER)); until("sent") { typed.isEmpty() }; type("zai "); until("starts over") { text == "【你好世界】【在】" } }
    @Test fun cursorByKeys() = translating { type("nihao shijie "); until("live") { text == "【你好世界】" }; val n = sent.size
        fun key(c: Int) { service.onKey(dev.typemore.ime.layout.Key(c), "", 0); settle(20) }
        key(K.LEFT); assertEquals(3, at); key(K.HOME); assertEquals(0, at); key(K.LEFT); assertEquals(0, at); key(K.RIGHT); assertEquals(1, at); key(K.DOWN); assertEquals(4, at); key(K.UP); assertEquals(0, at); key(K.END); assertEquals(4, at); key(K.RIGHT); assertEquals(4, at)
        service.onCursor(-3); settle(20); assertEquals("sliding on the space bar", 1, at); service.onPad(2, 0, true); settle(20); assertEquals("the touchpad", 3, at); service.onPad(0, 1, true); settle(20); assertEquals("a finger that wavers", 3, at); service.onPad(0, 0, false); service.onPadLeap(dev.typemore.ime.ime.Leap.LINE_START); settle(20); assertEquals(0, at)
        assertEquals("the app's own cursor stays", n, sent.size); assertEquals("and nothing is translated again", "【你好世界】", text) }
    /** What is being composed ends as it is, and the cursor still goes to where the finger was. */
    @Test fun cursorWhileComposing() = translating { type("nihao shijie "); until("live") { text == "【你好世界】" }; point(2); type("ma"); settle(50); assertEquals("你好ma世界", typed.replace(" ", "")); val i = typed.indexOf("界"); point(i); assertEquals("界", typed.substring(at)); type("ma "); until("there") { typed.endsWith("界") && typed.length > 7 } }
    @Test fun cursorAmongEmoji() = translating { service.onPick("好"); ctl.insert("👨‍👩‍👧"); ctl.insert("👍🏽"); settle(50); val all = typed.length; service.onCursor(-1); settle(20); assertEquals(all - 4, at); service.onCursor(-1); settle(20); assertEquals("whole ones only", typed.indexOf("👨"), at); ctl.place(at + 1); settle(20); assertEquals(typed.indexOf("👨"), at) }
    @Test fun cursorInLongText() = translating { ctl.paste("这个周末我们一起去看花吧，听说河边的樱花已经全部开了，再晚几天就要谢了，所以最好早一点出门。"); settle(100); val all = typed.length; shot("translate_long_end"); assertTrue((barField("shift") as Float) < 0f)
        val left = dp(41f); finger(MotionEvent.ACTION_DOWN, dp(120f)); finger(MotionEvent.ACTION_MOVE, left); var k = 0; while (at > 0 && k++ < 400) settle(70); assertEquals("held at the edge it goes on to the beginning", 0, at); finger(MotionEvent.ACTION_UP, left); shot("translate_long_start"); assertEquals(0f, barField("shift") as Float, .5f)
        service.onKey(dev.typemore.ime.layout.Key(K.END), "", 0); settle(20); assertEquals(all, at) }

    @Test fun incoming() { FakeLlm().use { s -> val h = Harness(); Profiles.store(listOf(profile(s.url, true))); val m = h.service.javaClass.getDeclaredMethod("translateIncoming", String::class.java).apply { isAccessible = true }; m.invoke(h.service, "明日は何時に集合？"); h.until("result") { find(h.stage.panel)?.contains("【明日は何時に集合？】") == true }; h.shot("translate_incoming"); assertTrue("translated into my language", s.seen[0].body.getString("system").contains("简体中文")); h.close() } }
    private fun find(v: android.view.View?): String? = when (v) { is android.widget.TextView -> v.text.toString(); is android.view.ViewGroup -> (0 until v.childCount).joinToString("|") { find(v.getChildAt(it)) ?: "" }; else -> null }
    @Test fun noProfile() { val h = Harness(); Profiles.store(emptyList()); h.service.onTool(StripView.Tool.TRANSLATE); h.settle(300); h.type("nihao "); h.settle(800); assertEquals("nothing is sent and nothing is lost", "", h.text.replace("你好", "")); h.close() }
}
