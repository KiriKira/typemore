package dev.typemore.ime

import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import dev.typemore.ime.ime.Field
import dev.typemore.ime.ime.Mails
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

/** Domains for mail addresses, in fields for them and while typing anything else. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class MailsTest {
    private lateinit var h: Harness
    private val plain = InputType.TYPE_CLASS_TEXT; private val mail = plain or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; private val web = plain or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
    private fun open(lang: Int = Lang.EN, type: Int = plain or InputType.TYPE_TEXT_FLAG_MULTI_LINE, action: Int = EditorInfo.IME_ACTION_NONE, p: Prefs.() -> Unit = {}): Harness { h = Harness(type, action) { this.lang = lang; autocap = false; p() }; return h }
    @After fun close() { if (::h.isInitialized) h.close() }
    private fun Harness.key(c: Int) { tap(code(c)); settle(1) }
    /** What is not among the letters comes from a page of its own or a key held down, and arrives like this. */
    private fun Harness.put(s: String) { for (c in s) if (c in 'a'..'z') type(c.toString()) else { service.onPick(c.toString()); settle(1) } }
    private fun Harness.pick(s: String) { val i = cands().indexOf(s); assertTrue("$s in ${cands()}", i >= 0); service.onPick(i); settle(1) }
    private fun Harness.field(type: Int, hint: String? = null) = focus(EditText(app).apply { inputType = type; this.hint = hint })
    private fun Harness.usual() = cands().filter { it.trimStart('@') in listOf("gmail.com", "outlook.com", "qq.com") }

    /** While the cursor floats it is not known what is in front of it. */
    @Test fun notWhileTheCursorFloats() { open(type = mail).run {
        info.extras = android.os.Bundle().apply { putBoolean(Field.DRIFT, true) }; start(); put("a@g"); assertTrue("${cands()}", "gmail.com" in cands())
        ctl.drift(-20f, 0f, true); settle(); assertTrue("${cands()}", usual().isEmpty()); ctl.drift(0f, 0f, false); settle(); pick("gmail.com"); assertEquals("a@gmail.com", text) } }

    @Test fun inFieldsForThem() { for (t in listOf(mail, web)) { open(Lang.ZH, t).run {
        assertTrue("nothing yet: ${cands()}", cands().isEmpty()); put("kiri"); assertEquals(listOf("@gmail.com", "@outlook.com", "@qq.com"), cands().take(3)); assertTrue("${cands()}", "kiri" in cands()); shot("mails_field")
        pick("@outlook.com"); assertEquals("kiri@outlook.com", text); assertTrue("complete: ${cands()}", cands().isEmpty())
        repeat(3) { key(K.DEL) }; assertEquals("kiri@outlook.", text); assertEquals(listOf("outlook.com"), cands()); pick("outlook.com"); assertEquals("kiri@outlook.com", text); field(plain) }; if (t == mail) h.close() } }
    @Test fun afterTheAt() { open(type = mail).run {
        put("kiri.k1"); assertEquals(3, usual().size); put("@"); assertEquals("without another @", "gmail.com", cands()[0]); put("g"); assertEquals("gmail.com", cands()[0]); assertFalse("qq.com" in cands()); put("m"); shot("mails_at"); pick("gmail.com"); assertEquals("kiri.k1@gmail.com", text) } }
    @Test fun wordsInAnAddressGetNoSpaces() { open(type = mail).run { put("hel"); pick("hello"); assertEquals("hello", text); assertEquals("what might follow is no word", 6, cands().size); put(".w"); pick("@qq.com"); assertEquals("hello.w@qq.com", text); field(mail); put("a."); glide("hello"); assertEquals("a.hello", text) } }
    /** Most apps say what a field is for by its type, others only in the hint. */
    @Test fun hints() {
        fun f(hint: String, t: Int = plain) = Field(null, EditorInfo().apply { inputType = t; hintText = hint }).mail
        for (x in listOf("邮箱", "请填写邮箱", "手机号/邮箱", "電子郵件", "Email", "E-mail address", "Email or phone", "メールアドレス")) assertTrue(x, f(x))
        for (x in listOf("搜索邮箱", "邮箱验证码", "邮箱密码", "Search emails", "Email subject", "用户名", "Name", "メールを検索")) assertFalse(x, f(x))
        assertFalse("the letter itself", f("Email", plain or InputType.TYPE_TEXT_FLAG_MULTI_LINE)); assertFalse(f("Email", plain or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        open().run { field(plain, "Email"); put("kiri"); pick("@gmail.com"); assertEquals("kiri@gmail.com", text) } }

    @Test fun whileTypingAnythingElse() { open().run {
        put("mail"); assertTrue("${cands()}", usual().isEmpty()); type(" "); put("kiri"); put("@"); assertEquals("the name is not corrected", "mail kiri@", text); assertEquals("gmail.com", cands()[0]); put("g"); assertEquals("gmail.com", cands()[0]); pick("gmail.com"); assertEquals("mail kiri@gmail.com", text)
        put(","); type(" "); put("ok"); assertTrue("${cands()}", usual().isEmpty()); type(" "); assertEquals("mail kiri@gmail.com, ok ", text)
        put("@"); assertTrue("somebody may be meant: ${cands()}", usual().isEmpty()); put("g"); assertTrue("gmail.com" in cands()) } }
    @Test fun whatFollowsAnAtIsNotCorrected() { open().run { put("teh"); type(" "); put("@helo"); type(" "); assertEquals("the @helo ", text); put("teh"); type(" "); assertEquals("the @helo the ", text) } }
    /** Space goes on taking what the engine has found. */
    @Test fun whileTypingChinese() { open(Lang.ZH).run {
        put("1234@"); assertEquals("gmail.com", cands()[0]); put("q"); assertEquals("qq.com", cands()[1]); shot("mails_chinese"); pick("qq.com"); assertEquals("1234@qq.com", text); repeat(7) { key(K.DEL) }; assertEquals("1234", text)
        put("@q"); val first = cands()[0]; type(" "); assertEquals("1234@$first", text); type("nihao"); assertTrue("${cands()}", usual().isEmpty()); type(" "); assertEquals("1234@${first}你好", text)
        put("@g"); service.onExpand(); settle(50); assertEquals("gmail.com", cands()[1]); var all = emptyList<String>(); ctl.page(0, 20) { all = it.toList() }; settle(); assertEquals(cands().take(20), all); val n = cands(); ctl.page(10, 5) { all = it.toList() }; settle(); assertEquals(n.subList(10, 15), all)
        service.onPick(2); settle(1); assertTrue("the ones behind are still themselves: $text", text.endsWith("@" + n[2])) } }
    @Test fun nineKeys() { open(Lang.ZH) { scheme = 5 }.run { service.onPick("@"); settle(1); type("4"); assertEquals("gmail.com", cands()[1]); type("62"); assertEquals("gmail.com", cands()[1]); pick("gmail.com"); assertEquals("@gmail.com", text); service.onPick("@"); settle(1); type("7"); assertTrue("${cands()}", "qq.com" in cands() && "gmail.com" !in cands()) } }
    @Test fun japanese() { open(Lang.JA).run { put("1@g"); assertEquals("gmail.com", cands()[1]); pick("gmail.com"); assertEquals("1@gmail.com", text) } }

    @Test fun remembersDomains() { open().run {
        put("kiri@openkiri.zip"); assertEquals("", Prefs.mailDomains); put(","); assertEquals("openkiri.zip:1", Prefs.mailDomains); type(" "); put("me@o"); assertEquals(listOf("openkiri.zip", "outlook.com"), cands().take(2)); pick("openkiri.zip"); assertTrue(text.endsWith(" me@openkiri.zip"))
        field(web); assertEquals("leaving the field ends it too", "openkiri.zip:2", Prefs.mailDomains); put("a"); assertEquals("@openkiri.zip", cands()[0])
        put("@b"); ctl.forget(0); settle(); field(mail); put("x@openk"); ctl.forget(0); settle(); assertFalse("openkiri.zip" in cands()); assertEquals("", Prefs.mailDomains)
        repeat(5) { key(K.DEL) }; put("gm"); ctl.forget(cands().indexOf("gmail.com")); settle(); assertFalse("gmail.com" in cands()); field(mail); put("a"); assertFalse("@gmail.com" in cands()); put("@gmail.com"); field(mail); put("a"); assertEquals("typed in full it is back", "@gmail.com", cands()[0]) } }
    @Test fun remembersOnEnter() { open(type = mail, action = EditorInfo.IME_ACTION_GO).run { put("kiri@openkiri.zip"); key(K.ENTER); assertEquals("openkiri.zip:1", Prefs.mailDomains); field(mail); assertEquals("once is enough", "openkiri.zip:1", Prefs.mailDomains) } }
    /** On a web page the next field is the same one over again, and after the address comes the password. */
    @Test fun remembersOnWebPages() { open(type = web).run { put("kiri@openkiri.zip"); start(true); assertEquals("only started over", "", Prefs.mailDomains); refocus(EditText(app).apply { inputType = plain or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD }); assertEquals("openkiri.zip:1", Prefs.mailDomains) } }
    @Test fun doesNotRemember() {
        open { learn = false }.run { put("kiri@openkiri.zip, "); assertEquals("", Prefs.mailDomains) }; h.close()
        open().run { ctl.incognito(true); put("kiri@openkiri.zip, "); ctl.incognito(false)
            put("@openkiri.zip, kiri@openkiri, kiri@1.2, "); ctl.paste("kiri@openkiri.zip"); settle(); put(", ")
            edit.setText("from a@other.org"); edit.setSelection(16); service.onUpdateSelection(edit.length(), edit.length(), 16, 16, -1, -1); settle(); put(", "); assertEquals("", Prefs.mailDomains)
            Prefs.mails = false; put("kiri@g"); assertFalse("gmail.com" in cands()); Prefs.mails = true } }
    @Test fun notForPasswords() { open(type = plain or InputType.TYPE_TEXT_VARIATION_PASSWORD).run { put("kiri@openkiri.zip"); assertTrue(cands().isEmpty()); field(mail); assertEquals("", Prefs.mailDomains) } }
    /** They tell where somebody has an address, so they only leave together with the words. */
    @Test fun backup() { open().run { Mails.used("openkiri.zip"); for (words in listOf(false, true)) { val o = java.io.ByteArrayOutputStream(); dev.typemore.ime.settings.Backup.write(app, words, o); val z = java.util.zip.ZipInputStream(o.toByteArray().inputStream()); z.nextEntry; assertEquals(words, "openkiri.zip" in String(z.readBytes())) } } }
    @Test fun clearing() { open().run { put("kiri@openkiri.zip, "); dev.typemore.ime.ime.TypemoreService.clearLearned(app) {}; settle(); assertEquals("", Prefs.mailDomains); put("a@o"); assertEquals("outlook.com", cands()[0]) } }
    /** An arrow key leads somewhere that is only looked at once something is typed there. */
    @Test fun afterMoving() { open().run { moves = true; put("a@gmai"); edit.setText("b@q c"); edit.setSelection(4); service.onUpdateSelection(6, 6, 4, 4, -1, -1); settle(); key(K.DEL); assertEquals("b@qc", text); assertEquals("qq.com", cands().firstOrNull()) } }

    @Test fun thoseUsedMost() {
        open(); repeat(60) { Mails.used("d$it.org") }; repeat(2) { Mails.used("best.org") }; assertEquals(50, Prefs.mailDomains.split(' ').size); assertEquals("@best.org", Mails.find("a", "", true, false)[0].text); assertFalse("the oldest is gone", "d1.org:" in Prefs.mailDomains)
        assertEquals("openkiri.zip", Mails.domain("me@OpenKiri.zip.")); for (x in listOf("me@openkiri", "@openkiri.zip", "me@-a.org", "me@a..org", "a@b@c.org")) assertEquals(x, null, Mails.domain(x)) }
}
