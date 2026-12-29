package dev.typemore.ime

import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.util.proto.ProtoOutputStream
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowActivityManager
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.net.URLDecoder

/** What is kept of a crash, that nothing typed is in it, and how it is passed on. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class CrashTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun fresh() { Prefs.init(app); Prefs.sp.edit().clear().commit(); Prefs.guide = Prefs.GUIDE_DONE; Prefs.news = "99.0.0"; Crash.init(app); File(app.filesDir, "crash").deleteRecursively(); Crash.look(); ShadowAlertDialog.reset() }
    private fun crash(e: Throwable = IllegalStateException("broken")) { Crash.caught(Thread.currentThread(), e); Crash.look() }
    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun says(v: View) = texts(v).map { it.text.toString() }
    private fun idle() { Thread.getAllStackTraces().keys.filter { it.name == "crash" }.forEach { it.join(5000) }; shadowOf(Looper.getMainLooper()).idle() }
    private fun open(section: String? = null) = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", section)).setup().also { idle() }
    private fun shown() = ShadowAlertDialog.getLatestAlertDialog()?.takeIf { it.isShowing }
    private fun press(d: AlertDialog, b: Int) { d.getButton(b).performClick(); idle() }

    // ---------------------------------------------------------------- what is kept

    /** The way it really happens: nobody catches it. */
    @Test fun nobodyCatchesIt() {
        val t = Thread({ throw IndexOutOfBoundsException("Index 5 out of bounds for length 3") }, "worker"); t.start(); t.join(); val r = Crash.all().single(); assertEquals("java.lang.IndexOutOfBoundsException: Index 5 out of bounds for length 3", r.head)
        assertTrue(r.text, r.text.startsWith("typemore ") && "Android 14 (SDK 34)" in r.text && "thread worker" in r.text && "\tat dev.typemore.ime.CrashTest" in r.text)
    }
    @Test fun onlyTheNewestStay() { repeat(9) { crash(); Thread.sleep(2) }; val l = Crash.all(); assertEquals(5, l.size); assertEquals(l.sortedByDescending { it.time }.map { it.time }, l.map { it.time }) }

    /** Issues are public. Whatever could quote what was typed, copied or opened is left out, also where another exception repeats it. */
    @Test fun nothingTyped() {
        fun of(f: () -> Unit) = try { f(); error("no exception") } catch (e: Throwable) { Crash.trace(e) }
        val secret = listOf<() -> Unit>({ "hunter2".toInt() }, { org.json.JSONObject("hunter2") }, { Uri.parse("hunter2").let { throw android.content.ActivityNotFoundException("No Activity found to handle Intent { dat=$it }") } }, { mapOf<String, Int>().getValue("hunter2") }, { Regex("hunter2(") },
            { throw IllegalArgumentException("bad address https://example.com/hunter2") }, { throw IllegalStateException("没想到 hunter2") }, { try { "hunter2".toInt() } catch (e: Exception) { throw RuntimeException(e) } },
            { try { org.json.JSONObject("hunter2") } catch (e: Exception) { throw RuntimeException("Unable to start activity ComponentInfo{x}: $e", IllegalStateException(e)) } })
        for ((i, f) in secret.withIndex()) { val s = of(f); assertFalse("$i: $s", "hunter2" in s); assertTrue(s, "\tat " in s) }
        assertTrue("Unable to start activity ComponentInfo{x}" in of(secret.last())); for (m in listOf("begin 2, end 1, length 1", "Attempt to invoke virtual method 'int java.lang.String.length()' on a null object reference")) assertTrue(m in of { throw NullPointerException(m) })
        val a = Exception("a"); val b = Exception("b", a); a.initCause(b); assertTrue("goes in circles", Crash.trace(a).length < 100_000)
        fun deep(n: Int): Int = deep(n + 1) + 1
        assertTrue(of { deep(0) }.lines().size < 140)
    }

    private fun ProtoOutputStream.message(id: Long, f: ProtoOutputStream.() -> Unit) { val t = start(id); f(); end(t) }
    private val s = ProtoOutputStream.FIELD_TYPE_STRING or ProtoOutputStream.FIELD_COUNT_SINGLE; private val n = ProtoOutputStream.FIELD_TYPE_UINT64 or ProtoOutputStream.FIELD_COUNT_SINGLE; private val i = ProtoOutputStream.FIELD_TYPE_UINT32 or ProtoOutputStream.FIELD_COUNT_SINGLE
    private val m = ProtoOutputStream.FIELD_TYPE_MESSAGE or ProtoOutputStream.FIELD_COUNT_SINGLE; private val l = ProtoOutputStream.FIELD_TYPE_MESSAGE or ProtoOutputStream.FIELD_COUNT_REPEATED
    /** As the system writes one, with what was typed in all the places where it would be. */
    private fun tombstone() = ProtoOutputStream().apply {
        write(i or 5, 100); write(i or 6, 102); message(m or 10) { write(ProtoOutputStream.FIELD_TYPE_INT32 or ProtoOutputStream.FIELD_COUNT_SINGLE or 1, 6); write(s or 2, "SIGABRT"); write(s or 4, "SI_TKILL"); write(ProtoOutputStream.FIELD_TYPE_FIXED64 or ProtoOutputStream.FIELD_COUNT_SINGLE or 9, 7L) }; write(s or 14, "inside of `hunter2`")
        for (t in listOf(100, 102)) message(l or 16) { write(i or 1, t); message(m or 2) { write(i or 1, t); write(s or 2, "thread$t"); message(l or 3) { write(s or 1, "hunter2") }; message(l or 5) { write(s or 1, "hunter2") }
            for (k in 1..3) message(l or 4) { write(n or 1, 0x1000L * k + t); write(n or 2, 0x7000000000L); if (k == 1) { write(s or 4, "abort"); write(n or 5, 168L) }; write(s or 6, "/data/app/~~hunter2==/dev.typemore.ime/base.apk!libtypemore.so"); write(s or 8, "beef") } } }
        message(l or 18) { write(s or 1, "hunter2") }; write(i or 20, 77) }.bytes
    private fun exit(time: Long, reason: Int, trace: ByteArray?) = shadowOf(app.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder().setReason(reason).setTimestamp(time).setProcessName(app.packageName).apply { if (trace != null) setTraceInputStream(trace.inputStream()) }.build())
    @Test fun crashOfTheEngine() {
        val now = System.currentTimeMillis(); File(app.filesDir, "engine-errors.txt").apply { writeText("a.rs:1:1\ncrates/core/src/zh.rs:12:34\n"); setLastModified(now - 500) }
        exit(now, ApplicationExitInfo.REASON_CRASH_NATIVE, tombstone()); exit(now - 1, ApplicationExitInfo.REASON_LOW_MEMORY, null); exit(now - 60_000, ApplicationExitInfo.REASON_CRASH_NATIVE, byteArrayOf(-1, -1, 3)); Crash.collect(); Crash.look(); val (r, bad) = Crash.all()
        assertEquals("Native crash: SIGABRT (SI_TKILL) in the engine at crates/core/src/zh.rs:12:34", r.head); assertTrue(r.text, "up 77 s, thread thread102" in r.text && "\t#00 pc 00001066 base.apk!libtypemore.so (abort+168) BuildId beef\n\t#01 pc 00002066" in r.text); assertFalse(r.text, "hunter2" in r.text); assertEquals("Native crash", bad.head); assertTrue(Crash.due)
        Crash.seen(r); Crash.clear(); Crash.collect(); assertEquals("only once", 0, Crash.all().size)
    }

    // ---------------------------------------------------------------- passing it on

    @Test fun addressIsNeverTooLong() {
        val long = Crash.Report(1, "typemore 1\n\n" + (1..4).joinToString("") { "Caused by: java.lang.IllegalStateException: number $it\n" + (1..90).joinToString("") { k -> "\tat a.b.c.Something\$inner.method$k(SourceFile:$k)\n" } }); val u = Crash.issue(long, "怎么了："); val t = URLDecoder.decode(u, "UTF-8")
        assertTrue("${u.length}", u.length in 1000..6000 && u.startsWith("https://github.com/KiriKira/typemore/issues/new?title=")); for (k in 1..4) assertTrue(t, "number $k" in t); assertTrue(t, "left out" in t && t.endsWith("```\n"))
        val wide = Crash.issue(Crash.Report(1, "x\n\n" + "字".repeat(9000)), "?"); assertTrue(wide.length <= 6000 && URLDecoder.decode(wide, "UTF-8").endsWith("```\n")); assertEquals("a\n\tat 1\n\t... 2 left out\nb\n", Crash.brief("a\n\tat 1\n\tat 2\n\tat 3\nb\n", 1)); assertEquals("a\n\tat 1\nb\n", Crash.brief("a\n\tat 1\nb\n", 1))
    }

    @Test fun askedAtTheNextStart() {
        open().pause().stop().destroy(); assertNull(shown()); crash(); val c = open(); val d = shown()!!; val s = says(d.window!!.decorView); assertTrue("$s", "文乃输入法上次意外停止了" in s && s.any { "java.lang.IllegalStateException: broken" in it } && s.any { "所有人都能看到" in it })
        // Until there is an answer it comes back.
        c.pause().stop().destroy(); idle(); assertFalse(d.isShowing); val e = open(); press(shown()!!, AlertDialog.BUTTON_POSITIVE); val i = shadowOf(e.get()).nextStartedActivity; assertEquals(Intent.ACTION_VIEW, i.action); val u = URLDecoder.decode(i.dataString, "UTF-8"); assertTrue(u, "[Crash] java.lang.IllegalStateException: broken" in u && "崩溃前在做什么" in u && "CrashTest" in u)
        e.pause().stop().destroy(); open(); assertNull(shown()); assertEquals("still there to be exported", 1, Crash.all().size)
    }
    @Test fun copied() { crash(); open(); press(shown()!!, AlertDialog.BUTTON_NEUTRAL); assertEquals(Crash.all().single().text, app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()); open(); assertNull(shown()) }
    @Test fun leftAlone() { crash(); open(); shown()!!.cancel(); idle(); open(); assertNull(shown()); Thread.sleep(2); crash(); open(); assertTrue("another one", shown() != null) }

    @Test fun debugPage() {
        fun click(v: View, s: String, last: Boolean = false) { var x: View = texts(v).filter { it.text.toString() == s }.let { if (last) it.last() else it.first() }; while (!x.hasOnClickListeners()) x = x.parent as View; x.performClick(); idle() }
        val none = open("debug"); assertTrue("还没有崩溃过" in says(none.get().window.decorView)); none.pause().stop().destroy()
        crash(); Crash.seen(Crash.all().single()); val a = open("debug").get(); val v = a.window.decorView; assertNull(shown()); click(v, "java.lang.IllegalStateException: broken"); assertTrue(says(shown()!!.window!!.decorView).any { "CrashTest" in it }); press(shown()!!, AlertDialog.BUTTON_NEGATIVE)
        click(v, "导出", true); val i = shadowOf(a).nextStartedActivityForResult; assertTrue(i.intent.getStringExtra(Intent.EXTRA_TITLE)!!.startsWith("typemore-crash-")); val u = Uri.parse("content://x/y"); val out = java.io.ByteArrayOutputStream(); shadowOf(a.contentResolver).registerOutputStream(u, out)
        shadowOf(a).receiveResult(i.intent, android.app.Activity.RESULT_OK, Intent().setData(u)); assertEquals(Crash.all().single().text, out.toString("UTF-8")); click(v, "清空", true); press(shown()!!, AlertDialog.BUTTON_POSITIVE); assertEquals(0, Crash.all().size); assertTrue("还没有崩溃过" in says(a.window.decorView))
    }

    /** On the keyboard it says so once and never stands in the way of typing. */
    @Test fun keyboardSaysSoOnce() {
        crash(); val h = Harness(); assertTrue(h.stage.strip.prompting); h.shot("crash_strip"); h.type("ni"); assertFalse(h.stage.strip.prompting); assertTrue(h.cands().isNotEmpty()); h.focus(android.widget.EditText(app).apply { inputType = android.text.InputType.TYPE_CLASS_TEXT }); assertFalse(h.stage.strip.prompting); h.close()
        Crash.look(); assertFalse("nor after it started again", Crash.due); assertTrue("but the settings ask", Crash.unseen() != null)
    }
    @Test fun keyboardLeadsToTheReport() { crash(); val h = Harness(); h.stripTap(h.stage.width - dev.typemore.ime.ui.dp(90f)); val i = shadowOf(app).nextStartedActivity; assertEquals("debug", i.getStringExtra("section")); assertEquals("crash", i.getStringExtra("ask")); h.close(); Robolectric.buildActivity(SettingsScreen::class.java, i).setup(); idle(); assertTrue(shown() != null) }

    @Test fun pictures() {
        val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return
        fun draw(v: View, name: String) { val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); val k = android.graphics.Canvas(b); k.drawColor(-1); v.draw(k); File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        for (q in listOf("zh-rCN", "en-rUS", "ja-rJP", "b+zh+Hant+TW")) { RuntimeEnvironment.setQualifiers(OUTER.replace("zh-rCN", q)); File(app.filesDir, "crash").deleteRecursively(); crash(); val c = open("debug"); draw(shown()!!.window!!.decorView, "crash_dialog_$q"); draw(c.get().window.decorView, "crash_page_$q"); c.pause().stop().destroy() }
    }
}
