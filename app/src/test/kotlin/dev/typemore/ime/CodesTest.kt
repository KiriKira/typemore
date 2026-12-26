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
        val mail = ComponentName("org.example.mail", "org.example.mail.Write"); shadowOf(app.packageManager).run { addActivityIfNotPresent(mail); addIntentFilterForActivity(mail, IntentFilter(Intent.ACTION_SENDTO).apply { addDataScheme("mailto"); addCategory(Intent.CATEGORY_DEFAULT) }) }
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage(SMS) }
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

    @Test fun oneTapFillsItIn() {
        val h = Harness(); h.post(SMS, sms("【某某】验证码 483920，5 分钟内有效")); assertEquals("验证码 483920", h.offer()); h.shot("code_offer"); h.stripTap(h.stage.strip.width / 2f); h.settle(20); assertEquals("483920", h.text); assertEquals(null, h.offer())
        h.focus(android.widget.EditText(app)); assertEquals("used up", null, h.offer())
        // Another message in the same conversation.
        h.post(SMS, sms("【某某】验证码 483920，5 分钟内有效", "【某某】验证码 771203，5 分钟内有效")); assertEquals("验证码 771203", h.offer()); h.close()
    }
    @Test fun mails() {
        val h = Harness(); h.post(MAIL, mail("Sign in to Example", "Enter this code to continue:\n447120")); assertEquals("验证码 447120", h.offer()); h.stripTap(h.stage.strip.width / 2f); h.settle(20); assertEquals("447120", h.text)
        // The same mail again, in the notification for all of them.
        h.post(MAIL, note { setContentTitle("2 封新邮件"); setStyle(Notification.InboxStyle().addLine("Example  Verification code 447120").addLine("Someone  Lunch?")) }); assertEquals(null, h.offer())
        h.post("org.other.mail", note { setCategory(Notification.CATEGORY_EMAIL); setContentTitle("Your verification code"); setContentText("Example: 60218843") }); assertEquals("the subject is the title here", "验证码 60218843", h.offer()); h.close()
    }
    /** Nothing is read of other apps, and nothing at all while it is off. */
    @Test fun onlyMessagesAndMail() {
        val h = Harness(); h.post("org.example.chat", sms("验证码 111222")); assertEquals(null, h.offer()); assertEquals(null, Codes.now())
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
        val h = Harness(); fun copy(s: String) { cm.setPrimaryClip(ClipData.newPlainText("a", s)); val l = java.util.concurrent.CountDownLatch(1); (ClipStore::class.java.getDeclaredField("io").apply { isAccessible = true }.get(ClipStore.get(app)) as android.os.Handler).post { l.countDown() }; l.await(); h.settle(20) }
        copy("早先复制的"); assertEquals("早先复制的", h.offer()); later(1); h.post(SMS, sms("验证码 483920")); assertEquals("验证码 483920", h.offer())
        later(1); copy("后来复制的"); assertEquals("后来复制的", h.offer()); later(1); h.post(SMS, sms("验证码 118204")); later(1); copy("118204"); assertEquals("118204", h.offer()); assertEquals(null, Codes.now()); h.close()
    }
    /** Not on the lock screen, not in the history, and not in the log for finding mistakes. */
    @Test fun keptSecret() {
        val h = Harness { debug = true }; dev.typemore.ime.ime.Diary.init(app); h.post(SMS, sms("验证码 483920")); h.stripTap(h.stage.strip.width / 2f); h.settle(20); assertEquals("483920", h.text); h.close(); h.app.filesDir.walk().filter { it.isFile && it.length() < 1_000_000 }.forEach { assertTrue(it.name, "483920" !in it.readText()) }
        val k = Harness(); shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true); k.post(SMS, sms("验证码 118204")); assertEquals(null, k.offer()); k.close()
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun splitKeyboard() {
        val h = Harness { setMode(Posture.INNER_PORT, Mode.SPLIT); setMode(Posture.INNER_LAND, Mode.SPLIT); twin = true }; h.post(SMS, sms("验证码 483920")); h.shot("code_split"); h.stripTap(h.stage.strip.width / 2f); assertEquals("nothing in the middle", "", h.text); h.stripTap(h.stage.strip.width * .8f); h.settle(20); assertEquals("483920", h.text); h.close()
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    /** The switch tells whether it works, not only whether it was asked for. */
    @Test fun permission() {
        Prefs.init(app); Prefs.sp.edit().clear().commit(); val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "input")).setup(); val a = c.get()
        fun row(): View { var v: View = all(a.window.decorView).first { (it as? TextView)?.text == "提示短信和邮件里的验证码" }; while (!v.hasOnClickListeners()) v = v.parent as View; return v }
        fun on() = all(row()).filterIsInstance<android.widget.Switch>().single().isChecked
        assertTrue(!on()); row().performClick(); val d = shadowOf(ShadowAlertDialog.getLatestAlertDialog()); assertTrue(d.message.toString(), "通知使用权" in d.message && "允许受限制的设置" in d.message); assertTrue("not yet", !on())
        ShadowAlertDialog.getLatestAlertDialog().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle(); val i = shadowOf(a).nextStartedActivity; assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, i.action); assertTrue(NotificationReader::class.java.name in i.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME)!!)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(ComponentName(app, NotificationReader::class.java), true); c.pause().resume(); assertTrue(on()); row().performClick(); assertTrue(!Prefs.codes); c.pause().stop().destroy()
        System.getProperty("typemore.shots").orEmpty().takeIf { it.isNotEmpty() }?.let { dir -> Prefs.codes = true; val s = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "input")).setup().get(); val v = s.window.decorView; all(v).filterIsInstance<android.widget.ScrollView>().first().scrollTo(0, 99999); val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "code_settings.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
    private companion object { const val SMS = "org.example.sms"; const val MAIL = "org.example.mail" }
}
