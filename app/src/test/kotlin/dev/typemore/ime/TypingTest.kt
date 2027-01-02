package dev.typemore.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import dev.typemore.ime.layout.K
import dev.typemore.ime.ui.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class TypingTest {
    private lateinit var h: Harness
    private fun open(lang: Int, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, action: Int = EditorInfo.IME_ACTION_NONE, p: Prefs.() -> Unit = {}): Harness { h = Harness(type, action) { this.lang = lang; p() }; return h }
    @After fun close() { if (::h.isInitialized) h.close() }
    private fun Harness.key(c: Int) { tap(code(c)); settle(1) }

    /** Names of shops, places and people as they are written in Japan, from their Chinese names and from romaji. */
    @Test fun japaneseNamesWhileTypingChinese() { val h = Harness(); h.type("tangjihede"); h.shot("japanese_names"); assertEquals("ドンキ", h.cands()[0]); assertTrue(h.cands().contains("ドン・キホーテ")); h.type(" "); h.type("donki "); assertEquals("ドンキドンキ", h.text); h.type("segu "); h.type("chiba "); assertEquals("ドンキドンキ渋谷千葉", h.text); h.type("kawaii "); assertEquals("ドンキドンキ渋谷千葉可愛い", h.text); h.close()
        val off = Harness { japanese = 0 }; off.type("tangjihede "); off.type("segu "); assertEquals("堂吉诃德涩谷", off.text); Prefs.japanese = 1; off.settle(); off.type("youyiku "); assertEquals("堂吉诃德涩谷ユニクロ", off.text); off.close() }
    @Test fun chinese() { open(Lang.ZH).run {
        type("nihao"); assertEquals("ni'hao", text); type(" "); assertEquals("你好", text)
        tap(cell("，")); settle(); assertEquals("你好，", text)
        type("jintiantianqihenhao"); tap(cell("。")); settle(); assertEquals("你好，今天天气很好。", text)
        key(K.DEL); assertEquals("你好，今天天气很好", text) } }
    @Test fun chinesePickAndBackspace() { open(Lang.ZH).run {
        type("shi"); stripTap(dp(75f)); assertEquals(1, text.length); assertTrue(text != "shi"); val first = text
        type("nihaoo"); key(K.DEL); assertEquals(first + "ni'hao", text); repeat(5) { key(K.DEL) }; assertEquals(first, text); key(K.DEL); assertEquals("", text) } }
    @Test fun enterKeepsLetters() { open(Lang.ZH).run { type("nihao"); key(K.ENTER); assertEquals("nihao", text); key(K.ENTER); assertEquals("nihao\n", text) } }
    @Test fun english() { open(Lang.EN) { autocap = true }.run {
        type("helo"); type(" "); assertEquals("hello", text.trim().lowercase()); assertTrue(text, text.startsWith("H")); key(K.DEL); assertEquals("Helo", text.trim()) } }
    /** Changing to English is no beginning of a sentence. The next one still gets its capital, and so does a name. */
    @Test fun noCapitalAfterChangingToEnglish() {
        for (from in listOf(Lang.ZH, Lang.JA)) { open(from) { order = listOf(from, Lang.EN); langs = 1 shl from or 2; autocap = true; autocorrect = false }.run {
            key(K.LANG); assertEquals(Lang.EN, Prefs.lang); assertEquals(0, keys.shift); type("hi"); assertEquals("hi", text); key(K.SHIFT); type("x"); assertEquals("hiX", text)
            ctl.newline(); settle(); assertEquals(1, keys.shift); type("hello"); assertEquals("hiX\nHello", text) }; h.close() }
        open(Lang.ZH, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME) { langs = 3; autocap = true; autocorrect = false }.run { key(K.LANG); assertEquals(1, keys.shift); type("mary ann "); assertEquals("Mary Ann ", text) } }
    /** Where a name is asked for, every word starts with a capital, whether the app says so by the type, the hint or a flag. Web pages have only the flag. */
    @Test fun names() {
        val plain = InputType.TYPE_CLASS_TEXT; val web = plain or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        fun Harness.field(type: Int, hint: String? = null) = focus(android.widget.EditText(app).apply { inputType = type; this.hint = hint })
        fun Harness.typed(): String { type("mary ann lee "); return text }
        open(Lang.EN) { autocap = true; autocorrect = false }.run {
            for (t in listOf(plain or InputType.TYPE_TEXT_VARIATION_PERSON_NAME, plain or InputType.TYPE_TEXT_FLAG_CAP_WORDS, web or InputType.TYPE_TEXT_FLAG_CAP_WORDS)) { field(t); assertEquals("Mary Ann Lee ", typed()) }
            for (n in listOf("First name", "Full Name *", "Name", "Name on card", "Surname", "姓名", "请输入您的名字", "收货人", "氏名", "名")) { field(plain, n); assertEquals(n, "Mary Ann Lee ", typed()) }
            for (n in listOf(null, "Username", "User name", "File name", "用户名", "用户名字", "昵称", "Message", "Rename")) { field(plain, n); assertEquals(n, "Mary ann lee ", typed()) }
            field(web); assertEquals("Mary ann lee ", typed()); field(plain or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, "Your name"); assertEquals("mary ann lee ", typed())
            Prefs.autocap = false; field(plain, "姓名"); assertEquals("mary ann lee ", typed()) } }
    @Test fun glidingNames() {
        open(Lang.EN, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME) { autocap = true }.run { glide("keyboard"); glide("hello"); settle(); assertEquals("Keyboard Hello", text.trim()) }; h.close()
        open(Lang.EN) { autocap = true }.run { glide("keyboard"); glide("hello"); settle(); assertEquals("Keyboard hello", text.trim()) } }
    @Test fun englishDoubleSpace() { open(Lang.EN) { autocap = false }.run { type("good"); type("  "); assertEquals("good. ", text) } }
    @Test fun kana() { open(Lang.JA) { jaRomaji = false }.run {
        flick(cell("か"), -1f, 0f); tap(cell("や")); settle(); key(K.KANA); assertEquals("きゃ", text); key(K.DEL); key(K.DEL); assertEquals("", text)
        tap(cell("た")); settle(); flick(cell("な"), 0f, 0f.let { 1f }); settle(); assertEquals("たの", text) } }
    @Test fun romaji() { open(Lang.JA).run { type("toukyoueki"); assertEquals("とうきょうえき", text); type(" "); assertEquals("東京駅", text); key(K.ENTER); assertEquals("東京駅", text) } }
    @Test fun languageKey() { open(Lang.ZH) { jaRomaji = false }.run { type("nihao"); key(K.LANG); settle(); assertEquals(Lang.EN, Prefs.lang); assertEquals("English", Lang.names[Prefs.lang]); key(K.LANG); assertEquals(Lang.JA, Prefs.lang); assertTrue(keys.geometry!!.cells.any { it.key.text == "あ" }); key(K.LANG); assertEquals(Lang.ZH, Prefs.lang) } }
    @Test fun password() { open(Lang.ZH, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).run { type("nihao1"); assertEquals("nihao1", text); assertEquals("language choice must survive", Lang.ZH, Prefs.lang) } }
    @Test fun number() { open(Lang.ZH, InputType.TYPE_CLASS_NUMBER).run { type("120"); assertEquals("120", text) } }
    @Test fun symbols() { open(Lang.ZH).run { key(K.SYM); tap(cell("1")); tap(cell("@")); settle(); key(K.SPACE); assertEquals("1@ ", text); assertTrue("space returns to letters", keys.geometry!!.cells.any { it.key.text == "q" }) } }
    @Test fun nineKey() { open(Lang.ZH) { scheme = 5 }.run { type("64426"); assertTrue(text, text.isNotEmpty()); type(" "); assertEquals("你好", text) } }
    /** Sliding on one of the nine keys types one of its letters: left, up, right, down in the order in which they stand there. */
    @Test fun nineKeySlides() { open(Lang.ZH) { scheme = 5 }.run {
        fun drop() { key(K.CLEAR); settle(); assertEquals("", text) }
        val ways = listOf(-.6f to 0f, 0f to -.7f, .6f to 0f, 0f to .7f)
        for ((k, l) in listOf("2" to "abc", "3" to "def", "4" to "ghi", "5" to "jkl", "6" to "mno", "7" to "pqrs", "8" to "tuv", "9" to "wxyz")) for ((i, c) in l.withIndex()) { flick(cell(k), ways[i].first, ways[i].second); assertEquals("$k $i", c.toString(), text); drop() }
        // Far onto the next key it is still the key where it began.
        flick(cell("2"), 1.2f, 0f); assertEquals("c", text); drop()
        // The letter and the keys beside it make one syllable.
        flick(cell("2"), .6f, 0f); type("26"); assertTrue("${cands()}", "草" in cands() && cands().take(8).none { it in listOf("版", "包", "班", "办") }); drop()
        flick(cell("6"), 0f, -.7f); type("4426 "); assertEquals("你好", text) } }
    /** A tap is not quite still, and down on a key with three letters there is nothing to choose. */
    @Test fun nineKeyShakyTaps() { for ((dx, dy) in listOf(.12f to 0f, 0f to .3f, -.1f to -.25f, 0f to .7f)) { open(Lang.ZH) { scheme = 5 }.run { flick(cell("6"), dx, dy); type("4426 "); assertEquals("$dx $dy", "你好", text) }; h.close() }; open(Lang.ZH) }
    /** With nine keys the engine reads 2 to 9 as pinyin, but only the keys with letters on them mean that. */
    @Test fun digitsWithNineKeys() { for (l in listOf(Lang.ZH, Lang.HANT)) { Harness { langs = 15; lang = l; scheme = 5 }.run {
        key(K.NUM); type("1234567890"); assertEquals("1234567890", text); assertTrue("${cands()}", cands().isEmpty()); repeat(10) { key(K.DEL) }; assertEquals("", text)
        key(K.ABC); key(K.SYM); type("29"); assertEquals("29", text); repeat(2) { key(K.DEL) }
        key(K.ABC); type("64426"); key(K.NUM); type("9"); assertEquals("你好 9", text); repeat(3) { key(K.DEL) }
        key(K.ABC); service.onPick("9"); settle(1); assertEquals("held down, the key gives its digit", "9", text); key(K.DEL)
        for (c in listOf("n", "i")) { service.onPick(c); settle(1) }; type(" "); assertEquals("and its letters are pinyin", "你", text); close() } } }
    @Test fun microsoftDoublePinyin() { open(Lang.ZH) { scheme = 3 }.run { type("m"); tap(cell(";")); settle(1); type("tm"); type(" "); assertEquals("明天", text); tap(cell(";")); settle(1); assertEquals("明天；", text) } }
    @Test fun singleLettersAreLeftAlone() { open(Lang.EN) { autocap = false }.run { type("plan b i "); assertEquals("plan b I ", text) } }
    /** 行李 on its own and then xiang is a suitcase, however the cursor came to stand behind 行李. */
    @Test fun goesOnFromTheWordBefore() { open(Lang.ZH).run {
        fun cands() = (service.javaClass.getDeclaredField("latest").apply { isAccessible = true }.get(service) as dev.typemore.ime.ime.Snap).cands.toList()
        type("xingli "); assertEquals("行李", text); assertTrue("${cands()}", "箱" in cands().take(5)); type("xiang "); assertEquals("行李箱", text)
        key(K.DEL); assertEquals("行李", text); assertTrue("no suggestions after deleting", cands().isEmpty()); type("xjang "); assertEquals("行李箱", text)
        type("bianli "); tap(cell("，")); settle(); type("dian"); assertFalse("a comma ends it", cands()[0] == "店"); repeat(4) { key(K.DEL) }; key(K.DEL); type("dian "); assertTrue(text, text.endsWith("便利店"))
        edit.setText("我的行李不见了"); edit.setSelection(4); service.onUpdateSelection(9, 9, 4, 4, -1, -1); settle(); type("xiang "); assertEquals("我的行李箱不见了", text) } }
    /** In an empty list item of a web editor only a key press takes the bullet away; deleting text through the connection does nothing there or takes the whole line. */
    @Test fun deleteAtTheStartOfALineIsAKeyPress() { open(Lang.ZH).run {
        val del = android.view.KeyEvent.KEYCODE_DEL
        edit.setText("一\n"); edit.setSelection(2); service.onUpdateSelection(0, 0, 2, 2, -1, -1); settle()
        key(K.DEL); assertEquals("一", text); assertEquals(listOf(del), sent.toList()); service.onUpdateSelection(2, 2, 1, 1, -1, -1); settle()
        key(K.DEL); assertEquals("", text); assertEquals("characters go through the connection", 1, sent.size)
        key(K.DEL); assertEquals("nothing left, but there may be a list", listOf(del, del), sent.toList())
        ctl.delete(5); settle(); assertEquals("a key held down stops at the start", 2, sent.size)
        type("nihao "); assertEquals("你好", text) } }
    @Test fun hidingKeepsWorking() { open(Lang.ZH).run { type("nihao "); service.onFinishInputView(false); settle(); start(); type("shijie "); assertEquals("你好世界", text) } }
    @Test fun keysAfterAStroke() { open(Lang.EN) { autocap = false }.run { glide("keyboard"); settle(1); type("s"); type(" "); assertTrue(text, text.trim() == "keyboards" || text.startsWith("keyboard")); repeat(12) { tap(code(K.DEL)); settle(1) }; assertEquals("", text) } }
    @Test fun glideChinese() { open(Lang.ZH).run { glide("women"); type(" "); assertEquals("我们", text) } }
    /** The same stroke is 从 and 冲: what comes after it tells. */
    @Test fun strokesTogether() { open(Lang.ZH).run { glide("chong"); glide("lang"); assertEquals("冲浪", cands()[0]); type(" "); assertEquals("冲浪", text); glide("cong"); type("lai "); assertEquals("冲浪从来", text) } }
    @Test fun deleteAfterAStroke() { open(Lang.ZH).run { glide("diyige"); key(K.DEL); assertEquals("第一", cands()[0]); type("ci "); assertEquals("第一次", text); glide("women"); repeat(2) { key(K.DEL) }; assertEquals("第一次", text) } }
    @Test fun glideEnglish() { open(Lang.EN) { autocap = false }.run { glide("keyboard"); glide("hello"); settle(); assertEquals("keyboard hello", text.trim()) } }
    @Test fun touchesBetweenKeys() { open(Lang.ZH).run { for (c in "nihao") { tap(cell(c.toString()), .35f, .3f); settle(1) }; type(" "); assertEquals("你好", text) } }
    @Test fun learnsNewPhrase() { open(Lang.ZH).run {
        fun cands() = Harness::class.java.let { val f = service.javaClass.getDeclaredField("latest").apply { isAccessible = true }.get(service) as dev.typemore.ime.ime.Snap; f.cands }
        type("shi"); val second = cands()[3]; repeat(3) { val i = cands().indexOf(second); service.onPick(i); settle(1); type("shi") }; assertEquals("the word I keep choosing moves to the front", second, cands()[0]) } }
    @Test fun deletingAMistakeUnlearnsIt() { open(Lang.ZH).run {
        type("gongji"); val first = cands()[0]; val other = cands().indexOf("公鸡"); assertTrue(other > 0); service.onPick(other); settle(1); assertEquals("公鸡", text)
        repeat(2) { key(K.DEL) }; assertEquals("", text); type("gongji"); assertEquals("deleted at once, so it was a mistake", first, cands()[0])
        service.onPick(cands().indexOf("公鸡")); settle(1); type("gongji"); assertEquals("kept, so it was meant", "公鸡", cands()[0]) } }
    @Test fun englishWithinASentence() { open(Lang.ZH).run { type("fayigepdfgeiwo"); type(" "); assertEquals("发一个 PDF 给我", text); repeat(3) { key(K.DEL) }; assertEquals("发一个 PD", text) } }
    @Test fun englishWithinASentenceWithoutSpaces() { open(Lang.ZH) { pangu = false }.run { type("fayigepdfgeiwo "); assertEquals("发一个PDF给我", text) } }
    @Test fun remembersEnglishThatWasChosen() { open(Lang.ZH) { pangu = false }.run { repeat(2) { type("game"); val i = cands().indexOf("game"); assertTrue(cands().toString(), i > 0); ctl.select(i); settle() }; type("game"); assertEquals("game", cands()[0]); type(" "); assertEquals("gamegamegame", text) } }
    @Test fun halfWidthBetweenDigits() { open(Lang.ZH).run { fun put(s: String) { for (c in s) { ctl.insert(c.toString()); settle() } }
        put("3。14"); assertEquals("3.14", text); put("，12：30"); assertEquals("3.14，12:30", text); put("。"); assertEquals("3.14，12:30。", text); type("hao "); assertEquals("a sentence that ends with a number", "3.14，12:30。好", text)
        put("，1，2"); assertTrue(text, text.endsWith("1，2")) } }
    @Test fun outsideCursorMoveEndsComposition() { open(Lang.ZH).run { type("ni"); edit.setSelection(0); service.onUpdateSelection(2, 2, 0, 0, 0, 2); settle(); type("hao"); assertFalse(text, text.contains("ni'hao")) } }
    @Test fun incognito() { open(Lang.ZH).run { service.onTool(dev.typemore.ime.ui.StripView.Tool.MODES); settle(400); assertTrue(stage.panel != null); service.closePanel(); settle(400); assertEquals(null, stage.panel) } }
    /** Android ends the input only while the service is being destroyed, if the keyboard is still open then, as when the user changes to another one. */
    @Test fun destroyedWhileTyping() { Harness().run { type("nihao"); val was = text; assertTrue(was.isNotEmpty()); val t = ctl.handler.looper.thread
        android.inputmethodservice.InputMethodService::class.java.getDeclaredField("mInputViewStarted").apply { isAccessible = true }.set(service, true)
        service.onDestroy(); t.join(20_000); assertFalse(t.isAlive); assertEquals(was, text); assertEquals("the input was ended, and before the engine was gone", null, ctl.field("field")) } }
    /** What comes too late, from a thread that does not know yet, finds no engine: that must not crash. */
    @Test fun nothingRunsWithoutTheEngine() { Harness().run { type("ni"); val t = ctl.handler.looper.thread; val hold = java.util.concurrent.CountDownLatch(1); ctl.handler.post { hold.await() }
        ctl.shutdown(); ctl.end(); var ran = false; ctl.run { ran = true }; hold.countDown(); t.join(20_000); assertFalse(t.isAlive); assertFalse(ran) } }
    private fun dev.typemore.ime.ime.Controller.field(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
}
