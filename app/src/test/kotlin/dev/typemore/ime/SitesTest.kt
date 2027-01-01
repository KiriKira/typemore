package dev.typemore.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import dev.typemore.ime.ime.Sites
import dev.typemore.ime.layout.K
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where the address of a page is typed: the address bar of a browser above all. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class SitesTest {
    private lateinit var h: Harness
    private val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    private fun open(lang: Int = Lang.EN, type: Int = uri, p: Prefs.() -> Unit = {}): Harness { h = Harness(type, EditorInfo.IME_ACTION_GO) { this.lang = lang; autocap = false; p() }; return h }
    @After fun close() { if (::h.isInitialized) h.close() }
    private fun Harness.key(c: Int) { tap(code(c)); settle(1) }
    private fun Harness.put(s: String) { for (c in s) if (c in 'a'..'z') type(c.toString()) else { service.onPick(c.toString()); settle(1) } }
    private fun Harness.pick(s: String) { val i = cands().indexOf(s); assertTrue("$s in ${cands()}", i >= 0); service.onPick(i); settle(1) }
    private fun Harness.field(type: Int = uri, hint: String? = null) = focus(EditText(app).apply { inputType = type; imeOptions = EditorInfo.IME_ACTION_GO; this.hint = hint })
    private fun Harness.go(s: String) { field(); put(s); key(K.ENTER) }

    @Test fun partsOfAddresses() { open().run {
        assertTrue(cands().isEmpty()); put("h"); assertEquals("https://", cands()[0]); pick("https://"); assertEquals("https://", text); assertTrue("${cands()}", cands().isEmpty())
        put("github"); assertEquals(".com", cands()[0]); assertTrue("${cands()}", "github" in cands()); shot("sites_end"); pick(".com"); assertEquals("https://github.com", text); assertEquals(listOf("/"), cands()); pick("/"); put("a"); assertTrue("a path is anything: ${cands()}", cands().none { it.startsWith(".") }); assertEquals("https://github.com/a", text)
        field(); put("openai.c"); assertEquals(listOf("com", "cn"), cands().take(2)); pick("cn"); assertEquals("openai.cn", text)
        field(); put("sina.com."); assertEquals("cn", cands()[0]); pick("cn"); assertEquals("sina.com.cn", text) } }
    /** An address bar also takes what to search for. */
    @Test fun wordsToSearchFor() { open().run { put("hel"); pick("hello"); assertEquals("hello ", text); put("world"); type(" "); assertEquals("hello world ", text); put("3.5"); assertTrue("${cands()}", cands().none { it == "/" }) } }
    @Test fun remembersSites() { open().run {
        go("www.openkiri.zip/blog"); assertEquals("openkiri.zip:1", Prefs.sites); field(); put("o"); assertEquals("openkiri.zip", cands()[0]); pick("openkiri.zip"); assertEquals("openkiri.zip", text); assertEquals("/", cands()[0]); key(K.ENTER); assertEquals("openkiri.zip:2", Prefs.sites)
        field(); put("www.op"); pick("openkiri.zip"); assertEquals("www.openkiri.zip", text); field(); put("https://"); assertEquals(listOf("openkiri.zip"), cands()); put("foo"); assertEquals("its ending too", listOf(".com", ".zip"), cands().take(2))
        field(); put("half.co"); field(); assertEquals("only what was sent off", "openkiri.zip:2", Prefs.sites)
        for (x in listOf("node.js", "hello", "3.5", "192.168.1.1", "a@b")) go(x); assertEquals("openkiri.zip:2", Prefs.sites)
        field(); put("op"); ctl.forget(0); settle(); assertFalse("openkiri.zip" in cands()); assertEquals("", Prefs.sites); ctl.forget(cands().indexOf(".com")); settle(); assertFalse(".com" in cands()); go("github.com"); field(); put("op"); assertTrue("typed in full it is back: ${cands()}", ".com" in cands())
        field(InputType.TYPE_CLASS_TEXT); put("gi"); assertTrue("nowhere else: ${cands()}", cands().none { '.' in it }); dev.typemore.ime.ime.TypemoreService.clearLearned(app) {}; settle(); assertEquals("", Prefs.sites) } }
    @Test fun nothingInPrivate() { open().run { ctl.incognito(true); go("openkiri.zip"); ctl.incognito(false); assertEquals("", Prefs.sites); Prefs.learn = false; go("openkiri.zip"); assertEquals("", Prefs.sites); Prefs.learn = true; Prefs.mails = false; go("openkiri.zip"); put("gi"); assertEquals("", Prefs.sites); assertTrue(cands().none { it == ".com" }); Prefs.mails = true } }

    /** It begins in English, and whoever then searches in Chinese finds Chinese there the next time. Other fields keep theirs. */
    @Test fun remembersTheLanguage() { open(Lang.ZH, InputType.TYPE_CLASS_TEXT).run {
        fun now() = service.javaClass.getDeclaredField("shownLang").apply { isAccessible = true }.get(service)
        assertEquals(Lang.ZH, now()); field(); assertEquals(Lang.EN, now()); service.language(Lang.ZH); settle(); assertEquals(Lang.ZH, now()); field(InputType.TYPE_CLASS_TEXT); assertEquals(Lang.ZH, now()); service.language(Lang.JA); settle(); field(); assertEquals(Lang.ZH, now()); assertEquals(Lang.JA, Prefs.lang)
        field(InputType.TYPE_CLASS_TEXT); assertEquals(Lang.JA, now()); field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS); assertEquals("only here", Lang.EN, now()); field(); service.language(Lang.EN); settle(); field(InputType.TYPE_CLASS_TEXT); field(); assertEquals(Lang.EN, now())
        Prefs.uriLang = Lang.HANT; field(); assertEquals("switched off", Lang.EN, now()) } }
    @Test fun whileTypingChinese() { open(Lang.ZH) { uriLang = Lang.ZH; sites = "github.com:3" }.run {
        put("gi"); assertEquals("github.com", cands()[1]); assertFalse("pinyin has no endings: ${cands()}", ".com" in cands()); shot("sites_chinese"); pick("github.com"); assertEquals("github.com", text)
        field(); type("tianqi "); assertEquals("天气", text); tap(cell("。")); settle(1); assertEquals("天气。", text)
        field(); put("openkiri"); tap(cell("。")); settle(1); assertEquals("openkiri.", text); put("zip"); key(K.ENTER); assertEquals("openkiri.zip", text); assertEquals("the letters first", "github.com:3", Prefs.sites); key(K.ENTER); assertTrue(Prefs.sites, "openkiri.zip:1" in Prefs.sites) } }
    @Test fun nineKeys() { open(Lang.ZH) { uriLang = Lang.ZH; scheme = 5; sites = "github.com:3" }.run { type("44"); assertEquals("github.com", cands()[1]); pick("github.com"); assertEquals("github.com", text) } }
    @Test fun hints() { open().run { for ((x, on) in listOf("请输入网址" to true, "URL" to true, "https://example.com" to true, "Curl" to false, "标题" to false)) { field(InputType.TYPE_CLASS_TEXT, x); put("github"); assertEquals(x, on, ".com" in cands()) } } }
    @Test fun sites() { for ((a, s) in listOf("https://www.GitHub.com/a?b=c#d" to "github.com", "a.co.jp:8080" to "a.co.jp", "vue.js" to null, "1.2" to null, "x" to null, "ftp://a.com" to null)) assertEquals(a, s, Sites.site(a)) }
}
