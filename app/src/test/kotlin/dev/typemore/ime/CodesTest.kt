package dev.typemore.ime

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.code.AccessReader
import dev.typemore.ime.code.Codes
import dev.typemore.ime.code.NotificationReader
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.ui.StripView
import org.junit.After
import org.junit.Assert.assertEquals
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

/** From a notification to the text field. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class CodesTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val cm get() = app.getSystemService(ClipboardManager::class.java)
    @Before fun fresh() { ClipStore::class.java.getDeclaredField("it").apply { isAccessible = true }.set(null, null); Codes.forget()
        // A mail app, and one for text messages.
        mailer(); org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage(SMS) }
    private fun mailer() { val m = ComponentName(MAIL, "$MAIL.Write"); shadowOf(app.packageManager).run { addActivityIfNotPresent(m); addIntentFilterForActivity(m, IntentFilter(Intent.ACTION_SENDTO).apply { addDataScheme("mailto"); addCategory(Intent.CATEGORY_DEFAULT) }) } }
    @After fun clock() { ClipStore.skew = 0; Codes.forget() }
    private fun later(minutes: Long) { ClipStore.skew += minutes * 60_000; shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(minutes)) }
    private fun Harness.offer() = (StripView::class.java.getDeclaredField("prompt").apply { isAccessible = true }.get(stage.strip) as? StripView.Offer)?.text
    private fun note(f: Notification.Builder.() -> Unit) = Notification.Builder(app, "c").setSmallIcon(R.drawable.ic_key).apply(f).build()
    private fun sms(vararg said: String) = note { setStyle(Notification.MessagingStyle(Person.Builder().setName("我").build()).also { s -> for ((i, t) in said.withIndex()) s.addMessage(t, i.toLong(), Person.Builder().setName("10690000").build()) }) }
    private fun mail(subject: String, body: String) = note { setContentTitle("Example"); setContentText(subject); setStyle(Notification.BigTextStyle().bigText("$subject\n$body")) }
    /** As the system hands it to an accessibility service. */
    private fun Harness.post(from: String, n: Notification) {
        val e = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED); e.packageName = from; e.className = Notification::class.java.name; e.parcelableData = n
        Robolectric.buildService(AccessReader::class.java).create().get().onAccessibilityEvent(e); Codes.worker.submit {}.get(); settle(20) }

    /** Long enough for a code to be typed, and for the keyboard to look whether it is there. */
    private fun Harness.pass() { repeat(80) { settle(20) } }
    private val number = android.text.InputType.TYPE_CLASS_NUMBER
    private fun field(hint: String?, type: Int = android.text.InputType.TYPE_CLASS_TEXT) = android.widget.EditText(app).apply { inputType = type; this.hint = hint }
    private val code = sms("【某某】验证码 483920，5 分钟内有效")

    @Test fun fillsItselfInWhereACodeIsAskedFor() {
        // It comes while the field waits for it, or shortly before the field is opened.
        val h = Harness(); h.focus(field("请输入验证码", number)); h.post(SMS, code); h.pass(); assertEquals("483920", h.text); assertEquals("no longer offered", null, h.offer()); assertEquals(null, Codes.now())
        h.focus(field("Verification code")); assertEquals("only once", "", h.text); h.post(SMS, sms("验证码 771203")); h.pass(); assertEquals("771203", h.text)
        h.focus(field(null)); h.post(SMS, sms("验证码 118204")); assertEquals("", h.text); h.focus(field("短信验证码")); h.pass(); assertEquals("118204", h.text); assertEquals(null, h.offer())
        // Pages in a browser say no more than that they want digits.
        h.focus(field(null, number)); h.post(SMS, sms("验证码 664210")); h.pass(); assertEquals("664210", h.text); assertEquals(null, h.offer()); h.close()
    }
    @Test fun elsewhereItIsOnlyOffered() {
        val h = Harness(); val fields = listOf<android.widget.EditText>(field("发消息"), field("金额", number), field("手机号", android.text.InputType.TYPE_CLASS_PHONE), field(null, number or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL), field(null, android.text.InputType.TYPE_CLASS_PHONE), field(null, number or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD), field("验证码", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        for ((i, f) in fields.withIndex()) { h.focus(f); h.post(SMS, sms("验证码 48392$i")); h.pass(); assertEquals("${f.hint} $i", "", h.text); assertEquals("验证码 48392$i", h.offer()) }
        // A page that was opened later may want any number.
        h.focus(field(null, number)); h.pass(); assertEquals("", h.text); assertEquals("验证码 483926", h.offer()); h.close()
    }
    @Test fun whatIsThereStaysUnlessAskedTo() {
        val h = Harness(); h.focus(field("验证码", number).apply { setText("12"); setSelection(1) }); h.post(SMS, code); h.pass(); assertEquals("12", h.text); assertEquals("验证码 483920", h.offer())
        h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("in place of it", "483920", h.text); assertEquals(null, h.offer())
        // Sent again, the new one takes the place of the old.
        h.post(SMS, sms("验证码 771203")); h.pass(); assertEquals("483920", h.text); h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("771203", h.text); h.close()
    }
    /** An app that does not take it still has the offer, and one that writes it its own way has taken it. */
    @Test fun offeredUntilItIsReallyThere() {
        val h = Harness(); val f = field("验证码", number); var deaf = true; f.filters = arrayOf(android.text.InputFilter { s, _, _, _, _, _ -> if (deaf) "" else s }); h.focus(f); h.post(SMS, code); h.pass(); assertEquals("", h.text); assertEquals("验证码 483920", h.offer())
        deaf = false; h.pass(); assertEquals("not tried twice", "", h.text); h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("483920", h.text)
        val g = field("验证码"); g.filters = arrayOf(android.text.InputFilter { s, _, _, d, _, _ -> if (d.length == 3 && s.isNotEmpty()) " $s" else s }); h.focus(g); h.post(SMS, sms("验证码 771203")); h.pass(); assertEquals("771 203", h.text); assertEquals(null, h.offer())
        // The app goes on by itself as soon as the code is in, here to a new password.
        h.focus(field("验证码", number)); h.post(SMS, sms("验证码 118204")); repeat(18) { h.settle(20) }; val e = h.edit; h.focus(field("新密码", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)); h.pass(); assertEquals("118204", e.text.toString()); assertEquals("", h.text); assertEquals(null, h.offer()); h.close()
    }
    /** A page or an app with a box for each character, which goes on to the next one [after] so many ms, but only if a single character was typed. */
    private inner class Boxes(val h: Harness, type: Int, val web: Boolean = true, after: Long = 0, n: Int = 6, max: Int = 1, val last: android.widget.EditText? = null) {
        val ui = android.os.Handler(Looper.getMainLooper()); val all = List(n) { field(null, type).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(max)) } }
        val said get() = all.joinToString("|") { it.text }
        fun go(e: android.widget.EditText) { if (web) h.refocus(e) else h.focus(e) }
        init { for ((i, b) in all.withIndex()) b.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}
            override fun afterTextChanged(s: android.text.Editable) { if (s.length == 1) (all.getOrNull(i + 1) ?: last)?.let { ui.postDelayed({ go(it) }, after) } } }) }
    }
    @Test fun oneBoxForEachCharacter() {
        val h = Harness()
        for ((i, b) in listOf(Boxes(h, number), Boxes(h, number, web = false), Boxes(h, number, after = 100), Boxes(h, number, after = 350), Boxes(h, number, max = 9)).withIndex()) { val c = "44822$i"; h.focus(b.all[0]); h.post(SMS, sms("验证码 $c")); h.pass(); h.pass(); assertEquals("$i", c.toList().joinToString("|"), b.said); assertEquals("$i", null, h.offer()) }
        // Boxes for any text get it with a tap, also when the last code is still in them.
        val b = Boxes(h, android.text.InputType.TYPE_CLASS_TEXT); h.focus(b.all[0]); h.post(SMS, sms("验证码 771203")); h.pass(); assertEquals("|||||", b.said); h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("7|7|1|2|0|3", b.said)
        val o = Boxes(h, number); for (e in o.all) e.setText("7"); shadowOf(Looper.getMainLooper()).idle(); h.focus(o.all[0]); h.post(SMS, sms("验证码 118274")); h.pass(); assertEquals("7|7|7|7|7|7", o.said); h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("1|1|8|2|7|4", o.said); h.close()
    }
    private val tel = android.text.InputType.TYPE_CLASS_PHONE
    /** The page goes on to something else before the code is complete. */
    @Test fun neverIntoAnotherField() {
        val h = Harness()
        for ((i, e) in listOf(field(null, tel), field("金额", number), field(null), field(null, number).apply { setText("5") }).withIndex()) for (web in listOf(true, false)) { val was = e.text.toString(); val b = Boxes(h, number, web, n = 3, last = e); val c = if (web) "44827$i" else "44828$i"; h.focus(b.all[0]); h.post(SMS, sms("验证码 $c")); h.pass(); h.pass(); assertEquals("4|4|8", b.said); assertEquals("$i $web", was, h.text); assertEquals("$i $web", "验证码 $c", h.offer()) }
        // A field that took more than one of them is no box, so what follows is something else even if it looks the same.
        val f = field(null, number); val g = field(null, number); f.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}; override fun afterTextChanged(s: android.text.Editable) { if (s.length == 3) android.os.Handler(Looper.getMainLooper()).post { h.refocus(g) } } })
        h.focus(f); h.post(SMS, sms("验证码 118204")); h.pass(); assertEquals("118", f.text.toString()); assertEquals("", g.text.toString()); assertEquals("验证码 118204", h.offer())
        // Closed, and opened again somewhere else a moment later.
        val b = Boxes(h, number, n = 2); h.focus(b.all[0]); h.post(SMS, sms("验证码 483920")); h.service.onFinishInputView(true); h.pass(); val n = field(null, number); h.focus(n); h.pass(); assertEquals("", h.text); h.close()
    }
    /** A number split over boxes of [sizes], on a page or in an app. The next one gets the focus [after] so many ms; [swift]: even before the keyboard hears of it, as in Chromium. */
    private inner class Parts(val h: Harness, vararg sizes: Int, val web: Boolean = true, after: Long = 0, swift: Boolean = false, type: Int = android.text.InputType.TYPE_CLASS_TEXT, goes: Boolean = true) {
        val ui = android.os.Handler(Looper.getMainLooper()); val all = sizes.map { n -> field("0".repeat(n), type).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(n)) } }
        val said get() = all.joinToString("|") { it.text }
        init { if (goes) for ((i, b) in all.withIndex()) b.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}
            override fun afterTextChanged(s: android.text.Editable) { if (s.length == sizes[i]) all.getOrNull(i + 1)?.let { e ->
                if (swift) (h.ic as android.view.inputmethod.InputConnectionWrapper).setTarget(android.view.inputmethod.BaseInputConnection(e, true)); ui.postDelayed({ if (web) h.refocus(e) else h.focus(e) }, after) } } }) }
    }
    private fun Harness.copy(c: ClipData) { cm.setPrimaryClip(c); stored() }
    /** The clipboard's own thread has done what it was asked to. */
    private fun Harness.stored() { val l = java.util.concurrent.CountDownLatch(1); (ClipStore::class.java.getDeclaredField("io").apply { isAccessible = true }.get(ClipStore.get(app)) as android.os.Handler).post { l.countDown() }; l.await(); settle(20) }
    private fun Harness.paste(e: android.widget.EditText, s: String, secret: Boolean = false) { focus(e); ctl.paste(s, secret); pass(); pass() }
    /** The number of a card in boxes of 3, 4, 4 and 4, of which only the first was filled. */
    @Test fun aCopyGoesIntoAllBoxes() {
        val h = Harness(); val id = "12A345607890123"; val want = "12A|3456|0789|0123"
        for ((i, p) in listOf(Parts(h, 3, 4, 4, 4), Parts(h, 3, 4, 4, 4, swift = true), Parts(h, 3, 4, 4, 4, web = false), Parts(h, 3, 4, 4, 4, after = 50), Parts(h, 3, 4, 4, 4, after = 250)).withIndex()) for (secret in listOf(false, true)) { for (e in p.all) e.setText(""); h.settle(600); h.paste(p.all[0], id, secret); assertEquals("$i $secret", want, p.said) }
        for (s in listOf("4111 1111 1111 1111", "4111-1111-1111-1111", "4111111111111111")) for (swift in listOf(true, false)) { val p = Parts(h, 4, 4, 4, 4, swift = swift, type = tel); h.paste(p.all[0], s); assertEquals(s, "4111|1111|1111|1111", p.said) }
        for (after in listOf(0L, 100L)) { val p = Parts(h, 1, 1, 1, 1, 1, 1, after = after); h.paste(p.all[0], "A7K2P9"); assertEquals("A|7|K|2|P|9", p.said) }
        // Copied from a page, with its formatting, and taken from the strip.
        val c = Parts(h, 3, 4, 4, 4); h.focus(c.all[0]); h.copy(ClipData.newHtmlText("a", id, "<b>$id</b>")); assertEquals(id, h.offer()); h.stripTap(h.stage.strip.width / 2f); h.stored(); h.pass(); h.pass(); assertEquals(want, c.said)
        // The last character alone in its box, and more than there is room for.
        for (swift in listOf(true, false)) { val p = Parts(h, 4, 1, swift = swift); h.paste(p.all[0], "12345"); assertEquals("1234|5", p.said); val q = Parts(h, 4, 2, swift = swift); h.paste(q.all[0], "12345678"); assertEquals("1234|56", q.said) }; h.close()
    }
    /** What is no box gets everything, exactly as it was copied, and only what looks like a number is typed bit by bit. */
    @Test fun aCopyStaysWholeElsewhere() {
        val h = Harness(); val took = mutableListOf<Int>()
        fun watched(type: Int = android.text.InputType.TYPE_CLASS_TEXT, hint: String? = null) = field(hint, type).apply { addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}; override fun afterTextChanged(s: android.text.Editable) {}; override fun onTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) { took += n - c } }) }
        fun steps(s: String, e: android.widget.EditText = watched()): Int { took.clear(); h.paste(e, s); assertEquals(s, e.text.toString()); return took.size }
        assertEquals(9, steps("12A345607890123")); assertEquals(8, steps("27-01-02")); steps("4111 1111 1111 1111 "); assertEquals(9, steps("1".repeat(25))); assertEquals(9, steps("A1B2C-D3E4F-G5H6J-K7L8M-N9P2Q"))
        for (s in listOf("你好", "See you at 5", "https://example.com/a1", "hello world", "x".repeat(40) + "1".repeat(40), "12 34\n56 78", "hunter2!", "123", "1".repeat(26), "A1B2C-".repeat(5) + "D")) assertEquals(s, 1, steps(s))
        for (e in listOf(watched(hint = "Company name"), watched(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE), watched(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD))) assertEquals(1, steps("12A345607890123", e))
        // Something is there already.
        val f = watched(); f.setText("JE"); f.setSelection(2); took.clear(); h.paste(f, "12A345607890123"); assertEquals("JE12A345607890123", f.text.toString()); assertEquals(1, took.size)
        // It is full and the page does not go on: as if pasted. Nothing goes to a field that is for something else.
        val p = Parts(h, 3, 4, goes = false); h.paste(p.all[0], "12A3456"); assertEquals("12A|", p.said)
        // Whoever types at once finds all of it there.
        val g = watched(); h.focus(g); h.ctl.paste("12A345607890123"); h.settle(60); h.ctl.type("5", 0); h.pass(); assertEquals("12A3456078901235", g.text.toString())
        val b = watched(); h.focus(b); h.ctl.paste("12A345607890123"); h.settle(60); h.ctl.delete(); h.pass(); assertEquals("12A34560789012", b.text.toString()); h.close()
    }
    /** The boxes are only drawn, and the field behind them is emptied after each character. */
    @Test fun aFieldThatIsEmptiedEachTime() {
        val h = Harness(); val got = StringBuilder(); val f = field(null, number); f.filters = arrayOf(android.text.InputFilter { s, _, _, _, _, _ -> if (s.length == 1) got.append(s); "" }); h.focus(f); h.post(SMS, code); h.pass(); assertEquals("483920", got.toString()); h.close()
    }
    @Test fun whoeverTypesComesFirst() {
        val h = Harness(); val f = field(null, number); h.focus(f); h.post(SMS, code); assertEquals("4", h.text); h.ctl.type("5", 0); h.pass(); assertEquals("45", h.text); assertEquals("验证码 483920", h.offer())
        h.focus(field(null, number)); h.post(SMS, sms("验证码 771203")); h.ctl.delete(); h.pass(); assertTrue(h.text, h.text.length < 2); h.close()
    }
    @Test fun knowsTheFieldByItsHint() {
        fun asks(hint: String) = dev.typemore.ime.ime.Field(null, android.view.inputmethod.EditorInfo().apply { inputType = number; hintText = hint }).code
        for (s in listOf("验证码", "请输入6位验证码", "短信校验码", "动态密码", "請輸入驗證碼", "認証コード", "確認コードを入力", "Code", "Enter code", "Enter the code", "6-digit code", "Verification code*", "One-time password", "OTP", "Enter OTP")) assertTrue(s, asks(s))
        for (s in listOf("手机号，用于接收验证码", "图形验证码", "Zip code", "Promo code", "Security code", "Country code", "Postcode", "邀请码", "密码", "金额", "Barcode", "Hotpot", "Encode", "")) assertTrue(s, !asks(s))
    }

    @Test fun oneTapFillsItIn() {
        val h = Harness(); h.post(SMS, sms("【某某】验证码 483920，5 分钟内有效")); assertEquals("验证码 483920", h.offer()); h.shot("code_offer"); h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("483920", h.text); assertEquals(null, h.offer())
        h.focus(android.widget.EditText(app)); assertEquals("used up", null, h.offer())
        // Another message in the same conversation.
        h.post(SMS, sms("【某某】验证码 483920，5 分钟内有效", "【某某】验证码 771203，5 分钟内有效")); assertEquals("验证码 771203", h.offer()); h.close()
    }
    @Test fun mails() {
        val h = Harness(); h.post(MAIL, mail("Sign in to Example", "Enter this code to continue:\n447120")); assertEquals("验证码 447120", h.offer()); h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("447120", h.text)
        // The same mail again, in the notification for all of them.
        h.post(MAIL, note { setContentTitle("2 封新邮件"); setStyle(Notification.InboxStyle().addLine("Example  Verification code 447120").addLine("Someone  Lunch?")) }); assertEquals(null, h.offer())
        h.post(MAIL, note { setContentTitle("Your verification code"); setContentText("Example: 60218843") }); assertEquals("the subject is the title here", "验证码 60218843", h.offer()); h.close()
    }
    /** Nothing is read of other apps, and nothing at all while it is off. */
    @Test fun onlyMessagesAndMail() {
        val h = Harness(); h.post("org.example.chat", sms("验证码 111222")); assertEquals(null, h.offer()); assertEquals(null, Codes.now())
        // Added by hand, and one of the usual ones taken out.
        val usual = Codes.usual(app); assertEquals(setOf(SMS, MAIL), usual); Codes.choose("org.example.chat", true, usual); h.post("org.example.chat", sms("验证码 333444")); assertEquals("验证码 333444", h.offer()); Codes.done(Codes.now()!!)
        Codes.choose(MAIL, false, usual); h.post(MAIL, mail("Verification code", "555666")); assertEquals(null, Codes.now()); assertEquals(setOf(SMS, "org.example.chat"), Codes.chosen(usual))
        Codes.choose("org.example.chat", false, usual); Codes.choose(MAIL, true, usual); assertEquals("nothing left to remember", "|", Prefs.codesAlso + "|" + Prefs.codesNot)
        Prefs.codes = false; h.post(SMS, sms("验证码 222333")); assertEquals(null, Codes.now()); h.close()
    }
    @Test fun waitsForTheKeyboardAndGoesStale() {
        val h = Harness(); h.service.onFinishInputView(false); h.settle(); h.post(SMS, sms("验证码 483920")); h.start(); assertEquals("验证码 483920", h.offer())
        h.service.onFinishInputView(false); later(6); h.start(); assertEquals(null, h.offer())
        h.post(SMS, sms("验证码 118204")); val s = h.stage.strip; h.stripTap(s.width - 10f); assertEquals("waved away", null, h.offer()); h.focus(android.widget.EditText(app)); assertEquals(null, h.offer()); h.close()
    }
    /** Candidates stay where they are until the word is finished. */
    @Test fun doesNotCoverCandidates() {
        val h = Harness(); h.type("nihao"); h.post(SMS, sms("验证码 483920")); assertEquals(null, h.offer()); assertTrue(h.stage.strip.showingCands); h.type(" "); h.settle(20); assertEquals("你好", h.text); assertEquals("验证码 483920", h.offer()); h.close()
    }
    /** What came last is offered, and never the same thing twice. */
    @Test fun besideTheClipboard() {
        val h = Harness(); fun copy(s: String) = h.copy(ClipData.newPlainText("a", s))
        copy("早先复制的"); assertEquals("早先复制的", h.offer()); later(1); h.post(SMS, sms("验证码 483920")); assertEquals("验证码 483920", h.offer())
        later(1); copy("后来复制的"); assertEquals("后来复制的", h.offer()); later(1); h.post(SMS, sms("验证码 118204")); later(1); copy("118204"); assertEquals("118204", h.offer()); assertEquals(null, Codes.now()); h.close()
    }
    /** Not on the lock screen, not in the history, and not in the log for finding mistakes. */
    @Test fun keptSecret() {
        val h = Harness { debug = true }; dev.typemore.ime.ime.Diary.init(app); h.post(SMS, sms("验证码 483920")); h.stripTap(h.stage.strip.width / 2f); h.pass(); assertEquals("483920", h.text); h.close(); h.app.filesDir.walk().filter { it.isFile && it.length() < 1_000_000 }.forEach { assertTrue(it.name, "483920" !in it.readText()) }
        val k = Harness(); shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true); k.post(SMS, sms("验证码 118204")); assertEquals(null, k.offer()); k.close()
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun splitKeyboard() {
        val h = Harness { setMode(Posture.INNER_PORT, Mode.SPLIT); setMode(Posture.INNER_LAND, Mode.SPLIT); twin = true }; h.post(SMS, sms("验证码 483920")); h.shot("code_split"); h.stripTap(h.stage.strip.width / 2f); assertEquals("nothing in the middle", "", h.text); h.stripTap(h.stage.strip.width * .8f); h.pass(); assertEquals("483920", h.text); h.close()
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    /** Something to start from the launcher. */
    private fun install(id: String, name: String, color: Int) { val pm = shadowOf(app.packageManager); val i = android.content.pm.PackageInfo().apply { packageName = id; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = id; nonLocalizedLabel = name; flags = android.content.pm.ApplicationInfo.FLAG_INSTALLED } }
        pm.installPackage(i); pm.setApplicationIcon(id, android.graphics.drawable.ColorDrawable(color)); val m = ComponentName(id, "$id.Main"); pm.addActivityIfNotPresent(m); pm.addIntentFilterForActivity(m, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }) }
    /** First the permission, then the apps, with those for text messages and mail chosen and on top. */
    @Test fun permissionAndApps() {
        install("org.example.chat", "聊天", 0xFF55AA66.toInt()); install("org.example.map", "地图", 0xFFCC8844.toInt()); install(SMS, "信息", 0xFF4477CC.toInt()); install(MAIL, "邮件", 0xFFCC5555.toInt()); mailer()
        // A browser that writes mails is none of them.
        val web = "org.example.web"; install(web, "浏览器", 0xFF8866BB.toInt()); val w = ComponentName(web, "$web.Main"); shadowOf(app.packageManager).run { addIntentFilterForActivity(w, IntentFilter(Intent.ACTION_SENDTO).apply { addDataScheme("mailto"); addCategory(Intent.CATEGORY_DEFAULT) }); addIntentFilterForActivity(w, IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme("http"); addCategory(Intent.CATEGORY_BROWSABLE); addCategory(Intent.CATEGORY_DEFAULT) }) }
        Prefs.init(app); Prefs.sp.edit().clear().commit(); val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "codes")).setup(); val a = c.get()
        fun names() = all(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        fun row(s: String): View { var v: View = all(a.window.decorView).first { (it as? TextView)?.text == s }; while (!v.hasOnClickListeners()) v = v.parent as View; return v }
        fun on(s: String) = all(row(s)).filterIsInstance<android.widget.Switch>().single().isChecked
        val all = setOf("聊天", "地图", "信息", "邮件", "浏览器"); fun apps(): List<String> { val end = System.nanoTime() + 8_000_000_000; while (!names().containsAll(all)) { check(System.nanoTime() < end) { "${names()}" }; Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }; return names().filter { it in all } }
        val top = "填入验证码"; assertTrue(!on(top)); assertTrue(names().none { it in all }); row(top).performClick(); val d = shadowOf(ShadowAlertDialog.getLatestAlertDialog()); assertTrue(d.message.toString(), "通知使用权" in d.message && "允许受限制的设置" in d.message); assertTrue("not yet", !on(top))
        ShadowAlertDialog.getLatestAlertDialog().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle(); val i = shadowOf(a).nextStartedActivity; assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, i.action); assertTrue(NotificationReader::class.java.name in i.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME)!!)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(ComponentName(app, NotificationReader::class.java), true); c.pause().resume(); assertTrue(on(top))
        val first = apps(); assertEquals(setOf("信息", "邮件"), first.take(2).toSet()); assertEquals(setOf("信息", "邮件"), all.filter(::on).toSet())
        row("聊天").performClick(); row("邮件").performClick(); assertEquals("stays where it was tapped", first, apps()); assertEquals("org.example.chat|$MAIL", Prefs.codesAlso + "|" + Prefs.codesNot)
        c.pause().resume(); assertEquals("on top the next time", setOf("信息", "聊天"), apps().take(2).toSet()); assertTrue(on("聊天") && !on("邮件"))
        System.getProperty("typemore.shots").orEmpty().takeIf { it.isNotEmpty() }?.let { dir -> val v = a.window.decorView; v.measure(View.MeasureSpec.makeMeasureSpec(v.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(v.height, View.MeasureSpec.EXACTLY)); v.layout(0, 0, v.width, v.height); val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "code_settings.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        row(top).performClick(); assertTrue(!Prefs.codes); assertTrue(names().none { it in all }); c.pause().stop().destroy()
    }
    private companion object { const val SMS = "org.example.sms"; const val MAIL = "org.example.mail" }
}
