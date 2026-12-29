package dev.typemore.ime

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.ime.Diary
import dev.typemore.ime.layout.K
import dev.typemore.ime.settings.SettingsScreen
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What is written down while the setting is on, and above all what is not. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class DiaryTest {
    private val dir get() = File(RuntimeEnvironment.getApplication().filesDir, "debug")
    private val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    private fun wait(f: (() -> Unit) -> Unit) { val l = CountDownLatch(1); f { l.countDown() }; check(l.await(20, TimeUnit.SECONDS)); shadowOf(android.os.Looper.getMainLooper()).idle() }
    @Before fun empty() { Diary.init(RuntimeEnvironment.getApplication()); wait { Diary.clear(it) } }
    @After fun back() { Diary.half = 4L shl 20 }
    private fun read(vararg names: String = arrayOf("older", "newer")): List<JSONObject> { wait { done -> Diary.look { _, _ -> done() } }; return names.map { File(dir, "$it.jsonl") }.filter { it.exists() }.flatMap { it.readLines() }.map(::JSONObject) }
    private fun List<JSONObject>.of(kind: String) = filter { it.getString("e") == kind }
    private fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }
    private fun JSONArray.strings() = List(length()) { getString(it) }

    @Test fun offUnlessAskedFor() { val h = Harness(); h.type("nihao "); h.glide("shijie"); h.close(); assertEquals(0, read().size); assertTrue(!dir.exists() || dir.list()!!.isEmpty()) }

    @Test fun typing() {
        val h = Harness { debug = true }; h.type("nihao"); h.stripTap(60f); h.settle(); h.tap(h.code(K.DEL)); h.settle(); val left = h.text; h.close(); val all = read()
        assertEquals("start", all[0].getString("e")); assertEquals(34, all[0].getInt("sdk")); val f = all.of("field").first(); assertEquals(plain, f.getInt("type")); assertEquals(Lang.ZH, f.getInt("lang"))
        val b = all.of("board").last(); assertEquals(52, b.getJSONArray("xy").length()); val keys = all.of("key"); assertEquals("nihao", keys.joinToString("") { it.getString("s") })
        for (k in keys) { val i = k.getString("s")[0] - 'a'; val xy = b.getJSONArray("xy").floats(); assertEquals(xy[i * 2], k.getDouble("x").toFloat(), .01f); assertEquals(xy[i * 2 + 1], k.getDouble("y").toFloat(), .01f) }
        val show = all.of("show"); assertTrue(show.any { it.getString("typed").replace("'", "") == "nihao" && it.getJSONArray("top").getString(0) == "你好" }); assertTrue(show.all { it.getJSONArray("top").length() <= 10 })
        assertEquals("你好", all.of("commit").single().getString("s")); assertEquals(1, all.of("pick").size); assertEquals(1, all.of("delete").size); assertEquals("你", left); assertEquals("end", all.last().getString("e"))
    }

    /** A stroke out of the file, given to the engine once more, says the same again: nothing is missing to look into it later. */
    @Test fun strokesCanBeRepeated() {
        for (l in listOf(Lang.ZH to "shijie", Lang.EN to "keyboard")) {
            wait { Diary.clear(it) }; val h = Harness { debug = true; lang = l.first; autocap = false }; h.glide(l.second); h.settle(); val all = read(); val g = all.of("glide").single(); val xy = g.getJSONArray("xy").floats(); val ms = g.getJSONArray("ms")
            assertEquals(xy.size, ms.length() * 2); assertEquals(0, ms.getInt(0)); assertTrue((1 until ms.length()).all { ms.getInt(it) >= ms.getInt(it - 1) }); assertTrue("$ms", ms.getInt(ms.length() - 1) > 100); assertTrue(g.getBoolean("ok")); val top = all.of("show").last().getJSONArray("top").strings(); assertTrue(top.size > 3); assertEquals(top, h.cands().take(10))
            assertEquals("only the finished stroke", 1, all.dropWhile { it.getString("e") != "glide" }.count { it.getString("e") == "show" })
            h.ctl.clearComposing(); h.settle(); assertTrue(h.cands().take(10) != top); h.ctl.glide(xy, ms.length(), true, false, IntArray(ms.length()) { ms.getInt(it) }); h.settle(); assertEquals(top, h.cands().take(10)); h.close() }
    }

    private fun secret(what: String, h: Harness, type: Harness.() -> Unit) { h.type(); h.close(); val all = read(); assertTrue("$what: $all", all.none { it.getString("e") !in setOf("start", "field", "board", "before", "show", "end") }); wait { Diary.clear(it) } }
    @Test fun secretsStayOut() {
        secret("password", Harness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) { debug = true }) { type("abc") }; secret("on the web", Harness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) { debug = true }) { type("abc") }
        secret("number", Harness(InputType.TYPE_CLASS_NUMBER) { debug = true }) { type("123") }; secret("terminal", Harness(InputType.TYPE_NULL) { debug = true }) { type("abc") }
        secret("asked not to learn", Harness(plain, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) { debug = true }) { type("nihao ") }; secret("incognito", Harness { debug = true }) { ctl.incognito(true); type("nihao "); glide("shijie") }
        secret("from a normal field to a password", Harness { debug = true }) { focus(EditText(app).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }); type("abc") }
    }
    /** The number of characters is all that is kept of what is pasted, and a password silences its field until the next one. */
    @Test fun pasted() {
        val h = Harness { debug = true; lang = Lang.EN; autocap = false }; h.ctl.paste("letmein"); h.settle(); assertEquals(7, read().of("paste").single().getInt("n")); h.ctl.paste("hunter", true); h.settle(); h.type("two"); h.tap(h.code(K.DEL)); h.settle(); val all = read(); assertEquals("letmeinhuntertw", h.text)
        assertTrue("$all", all.none { "letmein" in "$it" || "hunt" in "$it" }); assertEquals(0, all.of("key").size); h.focus(EditText(h.app).apply { inputType = plain }); h.type("yes"); h.close(); assertEquals(3, read().of("key").size)
    }

    @Test fun stopsAtOnce() { val h = Harness { debug = true }; h.type("ni"); Prefs.debug = false; h.settle(); h.type("hao "); assertEquals(2, read().of("key").size); Prefs.debug = true; h.settle(); h.type("ma"); assertEquals(4, read().of("key").size); h.close() }

    /** Two files, neither much longer than it may be, and each of them says what phone and what keyboard it is about. */
    @Test fun neverTooLong() {
        Diary.half = 3000; val h = Harness { debug = true }; repeat(12) { h.type("nihao "); read() }; val all = read(); assertEquals(setOf("older.jsonl", "newer.jsonl"), dir.list()!!.toSet()); for (f in dir.listFiles()!!) assertTrue("${f.length()}", f.length() < 9000)
        assertTrue(all.of("key").size < 60); for (n in listOf("older", "newer")) assertEquals(listOf("start", "field", "board"), read(n).take(3).map { it.getString("e") }); h.close()
    }

    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    @Test fun page() {
        fun click(a: android.app.Activity, s: String) { var v: View = texts(a.window.decorView).first { it.text.toString() == s }; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick() }
        fun open() = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "debug")).setup().get().also { read() }
        Prefs.init(RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().commit()
        val a = open(); assertTrue(texts(a.window.decorView).any { it.text == "还没有记录" }); click(a, "保存输入记录"); assertTrue(Prefs.debug); a.finish()
        val h = Harness { debug = true }; h.type("nihao "); h.close(); val all = read(); val b = open(); assertTrue(texts(b.window.decorView).any { "起" in it.text && "B" in it.text })
        val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isNotEmpty()) { val v = b.window.decorView; val m = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(m)); File(dir, "settings_debug.png").outputStream().use { m.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        click(b, "导出"); val i = shadowOf(b).nextStartedActivityForResult; assertEquals(Intent.ACTION_CREATE_DOCUMENT, i.intent.action); assertTrue(i.intent.getStringExtra(Intent.EXTRA_TITLE)!!.endsWith(".jsonl")); val u = Uri.parse("content://x/y"); val out = java.io.ByteArrayOutputStream(); shadowOf(b.contentResolver).registerOutputStream(u, out)
        wait { d -> Diary.export(b, u) { e -> assertEquals(null, e); d() } }; assertEquals(all.size, out.toString("UTF-8").trim().lines().size)
        click(b, "清空"); org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle(); assertEquals(0, read().size); assertTrue(texts(b.window.decorView).any { it.text == "还没有记录" })
    }
}
