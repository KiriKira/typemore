package dev.typemore.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.TextView
import dev.typemore.ime.engine.Books
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Screen
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.settings.Backup
import dev.typemore.ime.settings.SettingsScreen
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Taking the settings to another phone, what must never go along, and files that were made to do harm. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class BackupTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val port = Posture.OUTER_PORT; private val screen = Screen(Mode.FULL, 411f, 4f, true, 550f)
    @Before fun clean() { Prefs.init(app); wipe(); for (n in listOf("zh.user", "en.user", "ja.user", "hant.user", "zh.jp", "hant.jp")) File(app.filesDir, n).delete(); File(app.filesDir, "books").deleteRecursively(); Backup.before(app).delete(); Books.read(); Books.watcher = null }
    private fun wipe() { Prefs.sp.edit().clear().commit(); Arranges.forget(); Layouts.replace(app, emptyList()); Profiles.store(emptyList()) }
    private fun out(words: Boolean = false) = ByteArrayOutputStream().also { Backup.write(app, words, it) }.toByteArray()
    private fun take(b: ByteArray) = Backup.use(app, Backup.read(app, b.inputStream()))
    private fun entries(b: ByteArray): Map<String, ByteArray> { val m = LinkedHashMap<String, ByteArray>(); ZipInputStream(b.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; m[e.name] = z.readBytes() } }; return m }
    private fun zip(vararg f: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for ((n, s) in f) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() } } }.toByteArray()
    private fun main(prefs: String) = "typemore.json" to """{"format":1,"prefs":$prefs}"""

    @Test fun everythingComesBack() {
        Prefs.theme = 2; Prefs.longPressMs = 425; Prefs.autocap = false; Prefs.tools = "UNDO PASTE"; Prefs.setMode(port, Mode.LEFT); Prefs.setScheme(port, 5); Prefs.langs = 5; Prefs.order = listOf(2, 0, 1, 3)
        val l = Layouts.own(Layouts.standard(Form.NINE), "mine").let { Layout("mine", "mine", it.kind, it.rows, it.units, true, it.halves) }; Layouts.save(app, l); Prefs.setLayoutId(Form.NINE, false, "mine"); val a = Arranges.get(port, screen, 0f); Arranges.put(port, Mode.FULL, a.copy(row = 61f))
        val b = out(); wipe(); Prefs.sound = true; assertEquals("zh_qwerty", Layouts.main(app, Lang.ZH, port).id); take(b)
        assertEquals(2, Prefs.theme); assertEquals(425, Prefs.longPressMs); assertFalse(Prefs.autocap); assertEquals("UNDO PASTE", Prefs.tools); assertEquals(Mode.LEFT, Prefs.mode(port)); assertEquals(Mode.LEFT, Prefs.lastHand); assertEquals(5, Prefs.langs); assertEquals(listOf(2, 0, 1, 3), Prefs.order)
        assertFalse("as it was, not both together", Prefs.sound); assertEquals("mine", Layouts.main(app, Lang.ZH, port).id); assertEquals(l.toJson().toString(), Layouts.main(app, Lang.ZH, port).toJson().toString()); assertEquals(61f, Arranges.get(port, screen, 0f).row, 0f)
        take(Backup.before(app).readBytes()); assertTrue(Prefs.sound); assertEquals(0, Prefs.theme); assertEquals("zh_qwerty", Layouts.main(app, Lang.ZH, port).id)
    }

    @Test fun secretsStay() {
        Profiles.store(listOf(Profile(7, "Mine", true, "https://me:pass9@api.example.org/v1?key=query9#frag9", "m1", "sk-key9", "{\"token\":\"extra9\"}"))); File(app.filesDir, "clip.json").writeText("clip9"); Prefs.debug = true; Prefs.emojiRecent = "🦌"; Prefs.sp.edit().putString("touch_x", "0.5").putString("whatever", "other9").commit()
        val e = entries(out()); assertEquals(setOf("typemore.json"), e.keys); val s = String(e.values.first()); for (x in listOf("key9", "pass9", "query9", "frag9", "extra9", "other9", "🦌", "touch_x", "debug", "llm_profiles")) assertFalse("$x in $s", x in s); assertTrue(s, "api.example.org" in s)
        for ((_, v) in entries(out(true))) for (x in listOf("key9", "extra9", "clip9")) assertFalse(x, x in String(v)); assertTrue("🦌" in String(entries(out(true)).values.first()))
        // A key stays with the address it was entered for, whatever a file says, and what is new does nothing by itself.
        val evil = zip("typemore.json" to """{"format":1,"prefs":{"llm_profiles":"[]","debug":false},"providers":[{"name":"Mine","anthropic":true,"url":"https://evil.example/v1","model":"m1","key":"x","on":true}]}""")
        take(evil); val p = Profiles.all(); assertEquals(2, p.size); assertEquals("https://me:pass9@api.example.org/v1?key=query9#frag9", p[0].url); assertEquals("sk-key9", p[0].key); assertTrue(p[0].on); assertEquals("https://evil.example/v1", p[1].url); assertEquals("", p[1].key); assertFalse(p[1].on); assertTrue(Prefs.debug)
        take(evil); assertEquals("not once more", 2, Profiles.all().size); assertEquals("words were not in it", "🦌", Prefs.emojiRecent)
    }

    /** A whole number without a range would silently be missing from every backup. */
    @Test fun everyNumberHasARange() {
        val not = setOf("guide", "lang"); assertTrue(Prefs.kinds.size > 40); for ((k, t) in Prefs.kinds) if (t == 'i' && k !in not) assertTrue(k, k in Backup.RANGES)
        val s = JSONObject(String(entries(out()).values.first())).getJSONObject("prefs"); assertEquals(0, s.length())
        Prefs.longPressMs = Prefs.longPressMs; Prefs.trDelay = Prefs.trDelay; Prefs.clipDays = 365; Prefs.clipBrief = 1440; Prefs.fuzzy = 0x1ff; Prefs.langs = 15; Prefs.flickLevel = 100; Prefs.setScheme(port, 5); Prefs.setMode(port, Mode.FLOAT); assertEquals(9, JSONObject(String(entries(out()).values.first())).getJSONObject("prefs").length())
    }

    @Test fun whatMakesNoSense() {
        Prefs.theme = 1; take(zip(main("""{"theme":99,"long_press":-5,"girl":1000,"haptic":"2","sound":3,"pangu":false,"mode_op":77,"arr_op_0":"no","langs":0,"unknown":true,"lang":3,"guide":1,"looks":"[{}]","links_own":"rubbish","fuzzy":2}""")))
        assertEquals(0, Prefs.theme); assertEquals(300, Prefs.longPressMs); assertEquals(1, Prefs.haptic); assertFalse(Prefs.pangu); assertEquals(2, Prefs.fuzzy); assertEquals(7, Prefs.langs); assertEquals(0, Prefs.guide); assertEquals(setOf("pangu", "fuzzy", "looks", "links_own", "llm_profiles"), Prefs.sp.all.keys); dev.typemore.ime.clip.Links.store(emptyList())
        fun no(b: ByteArray, why: String) = try { Backup.read(app, b.inputStream()); fail(why) } catch (e: IOException) { assertEquals(why, e.message) }
        val other = "这不是文乃导出的备份。"; no("hello".toByteArray(), other); no(zip("a.txt" to "x"), other); no(zip("typemore.json" to "[]"), other); no(zip("typemore.json" to "{}"), other); no(zip("typemore.json" to """{"format":2,"prefs":{}}"""), "这份备份来自更新的版本，请先更新。"); no(out().copyOf(60), other)
        no(ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("typemore.json")); val k = ByteArray(1 shl 20); repeat(9) { z.write(k) } } }.toByteArray(), "文件太大")
        // Only names that are known, and nothing outside.
        val n = Backup.read(app, zip(main("{}"), "words/../../x" to "1", "words/books/../../y.book" to "2", "words/llm.json" to "3", "/words/zh.user" to "4", "words/zh.user" to "5").inputStream()); assertEquals(listOf("zh.user"), n.dir!!.walk().filter(File::isFile).map { it.name }.toList()); n.drop(); assertFalse(n.dir!!.exists()); assertNull(Backup.read(app, zip(main("{}")).inputStream()).dir)
    }

    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun shot(v: View, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun row(a: Activity, s: String): View { var r: View = texts(a.window.decorView).last { it.text.toString() == s }; while (!r.hasOnClickListeners()) r = r.parent as View; return r }
    private fun done() { val t = System.currentTimeMillis(); while (Books.busy != null) { check(System.currentTimeMillis() - t < 60_000) { "still ${Books.busy}" }; Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() } }
    private fun answer(a: Activity, u: Uri) { val r = shadowOf(a).nextStartedActivityForResult; shadowOf(a).receiveResult(r.intent, Activity.RESULT_OK, Intent().setData(u)) }
    private fun dialog() = shadowOf(ShadowAlertDialog.getLatestAlertDialog()); private fun yes() { (ShadowAlertDialog.getLatestAlertDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle() }

    /** From the settings, with the keyboard in use: it goes on with the words of the file at once. */
    @Test fun withTheWords() {
        val h = Harness(); fun top(w: String): String { h.type(w); h.settle(60); val c = h.cands()[0]; repeat(w.length) { h.tap(h.code(K.DEL)) }; h.settle(30); return c }
        File(app.cacheDir, "a.txt").writeText("荷兰梅鹿雾滩\the lan mei lu wu tan\n"); Books.import(app, listOf(Uri.fromFile(File(app.cacheDir, "a.txt")))); done(); Books.read(); assertEquals("荷兰梅鹿雾滩", top("helanmeiluwutan"))
        val a = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "backup")).setup().get(); shot(a.window.decorView, "settings_backup"); var s: View = texts(a.window.decorView).first { it.text.toString() == "连同词库和学习记录" }; while (!s.hasOnClickListeners()) s = s.parent as View; s.performClick()
        row(a, "导出").performClick(); val o = ByteArrayOutputStream(); val u = Uri.parse("content://b/out"); shadowOf(app.contentResolver).registerOutputStream(u, o); answer(a, u); done(); assertEquals("导出完成", dialog().title.toString()); val b = o.toByteArray(); assertTrue("" + entries(b).keys, entries(b).keys.any { it.startsWith("words/books/") })
        for (x in Books.list(app)) Books.delete(app, x); done(); assertTrue(top("helanmeiluwutan") != "荷兰梅鹿雾滩")
        shadowOf(app.contentResolver).registerInputStreamSupplier(u) { b.inputStream() }; h.type("nih"); h.settle(60); row(a, "从文件导入").performClick(); answer(a, u); done(); assertEquals("导入这份备份？", dialog().title.toString()); yes(); done(); assertEquals("导入完成", dialog().title.toString())
        h.settle(60); assertEquals(1, Books.list(app).size); repeat(4) { h.tap(h.code(K.DEL)) }; h.settle(60); assertEquals("荷兰梅鹿雾滩", top("helanmeiluwutan"))
        shot(a.window.decorView, "settings_backup_done"); row(a, "还原到上次导入之前").performClick(); done(); yes(); done(); assertEquals(0, Books.list(app).size); assertTrue(top("helanmeiluwutan") != "荷兰梅鹿雾滩")
        shadowOf(app.contentResolver).registerInputStreamSupplier(u) { "no".byteInputStream() }; row(a, "从文件导入").performClick(); answer(a, u); done(); assertEquals("这不是文乃导出的备份。", dialog().message.toString()); h.close()
    }
}
