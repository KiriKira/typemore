package dev.typemore.ime

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.settings.LayoutEditorActivity
import dev.typemore.ime.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** The settings in every language they come in. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class WordsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val languages = listOf("zh-rCN" to "values-zh", "b+zh+Hant+TW" to "values-b+zh+Hant", "en-rUS" to "values", "ja-rJP" to "values-ja")
    @Before fun clean() { File(app.filesDir, "engine-errors.txt").writeText("a.rs:1:2\n"); Prefs.init(app); Prefs.sp.edit().clear().commit(); dev.typemore.ime.llm.Profiles.store(emptyList()); Layouts::class.java.getDeclaredField("customs").apply { isAccessible = true }.set(Layouts, null) }
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun shot(a: Activity, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** Every text by its name; those of a plural end in how many. */
    private fun texts(dir: String): Map<String, String> { val out = LinkedHashMap<String, String>()
        for (f in listOf("strings", "news")) { val d = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$dir/$f.xml"))
        for (tag in listOf("string", "item")) { val l = d.getElementsByTagName(tag); for (i in 0 until l.length) { val e = l.item(i) as org.w3c.dom.Element; if (e.getAttribute("translatable") != "false") out[if (tag == "item") (e.parentNode as org.w3c.dom.Element).getAttribute("name") + "/" + e.getAttribute("quantity") else e.getAttribute("name")] = e.textContent } } }; return out }
    @Test fun nothingIsMissing() {
        val slot = Regex("%\\d\\$[sd]"); val en = texts("values") - "subtype"; assertTrue(en.size > 500)
        for ((_, dir) in languages) { val t = texts(dir) - "subtype"; assertEquals(dir, en.keys.filter { !it.endsWith("/one") }.toSet(), t.keys.filter { !it.endsWith("/one") }.toSet())
            for ((k, v) in t) { assertTrue("$dir $k", v.isNotBlank()); assertEquals("$dir $k", slot.findAll(en.getValue(k)).map { it.value }.toSet(), slot.findAll(v).map { it.value }.toSet()) } }
    }

    private val pages = listOf(null, "input", "feel", "girl", "hands", "adjust", "pad", "clip", "codes", "links", "rules", "rule", "words", "backup", "translate", "profile", "layouts", "debug", "about", "looks")
    private fun page(p: String?): Activity { val a = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", if (p == "profile") "translate" else p)).setup().get()
        if (p == "profile") { SettingsScreen::class.java.getDeclaredField("editing").apply { isAccessible = true }.set(a, dev.typemore.ime.llm.Profile(1, "Claude", true, "https://api.anthropic.com", "claude-opus-5-6", "", "")); SettingsScreen::class.java.getDeclaredMethod("go", String::class.java, Boolean::class.java).invoke(a, p, false) }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); return a }
    /** What the pages say, without examples that are Chinese or Japanese on purpose. */
    private fun says(a: Activity) = all(a.window.decorView).flatMap { v -> listOfNotNull((v as? TextView)?.takeIf { it !is EditText }?.text, v.contentDescription) }.map { it.toString() }
    /** Pages in English have no Chinese in them, and those in traditional Chinese or Japanese nothing that is only written in the simplified. */
    @Test fun nothingIsLeftInChinese() {
        val han = Regex("[\\u4e00-\\u9fff]"); val simple = Regex("[这们说设键词链贴备导选语规则页输应见无还单侧长时间显复网动读记录击]")
        val own = listOf("简体中文", "繁體中文", "中文", "日本語", "文乃", "ドンキ", "千葉", "可愛い")
        for ((q, _) in languages.drop(1)) { RuntimeEnvironment.setQualifiers("$q-w411dp-h891dp-port-420dpi"); val left = ArrayList<String>()
            for (p in pages) { val a = page(p); for (s in says(a)) { var t = s; for (o in own) t = t.replace(o, ""); if ((if (q == "en-rUS") han else simple).containsMatchIn(t)) left += "$p: $s" }; shot(a, "words_${if ("Hant" in q) "hant" else q.take(2)}_${p ?: "home"}"); a.finish() }
            assertEquals(q, emptyList<String>(), left) }
    }
    /** The menu beside the page knows which one is open, whatever its title is. */
    @Test fun menuKeepsUpInEveryLanguage() {
        for ((q, _) in languages) { RuntimeEnvironment.setQualifiers("$q-w840dp-h880dp-land-360dpi"); val a = page(null); val go = SettingsScreen::class.java.getDeclaredMethod("go", String::class.java, Boolean::class.java)
            for ((p, id) in listOf("words" to R.string.page_words, "clip" to R.string.page_clip, "about" to R.string.page_about)) { go.invoke(a, p, false); assertEquals("$q $p", listOf(app.getString(id)), all(a.window.decorView).filter { it.isSelected && it.hasOnClickListeners() }.map { r -> all(r).filterIsInstance<TextView>().first().text.toString() }) }; org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); shot(a, "words_wide_${if ("Hant" in q) "hant" else q.take(2)}"); a.finish() }
    }
    /** What the app names itself follows the language at once; what someone named stays. */
    @Test fun namesOfOwnThings() {
        val b = Layouts.builtin[0]; Layouts.save(app, Layout("c1", "我的", b.kind, b.rows, b.units, true))
        for ((q, want) in listOf("en-rUS" to listOf("Chinese QWERTY", "Weibo", "Snow", "Space"), "ja-rJP" to listOf("中国語 QWERTY", "Weibo（微博）", "雪", "空白"), "zh-rCN" to listOf("中文全键盘", "微博", "雪白", "空格"))) { RuntimeEnvironment.setQualifiers(q)
            assertEquals(want, listOf(b.title, dev.typemore.ime.clip.LinkRules.all.first { it.id == "weibo" }.name, dev.typemore.ime.ui.Looks.byId("p_snow")!!.name, dev.typemore.ime.layout.K.name(dev.typemore.ime.layout.K.SPACE))); assertEquals("我的", Layouts.byId(app, "c1")!!.title) }
        RuntimeEnvironment.setQualifiers("en-rUS-w411dp-h891dp-port-420dpi"); val e = Robolectric.buildActivity(LayoutEditorActivity::class.java, Intent().putExtra("id", "c1")).setup().get(); assertEquals(emptyList<String>(), says(e).filter { Regex("[\\u4e00-\\u9fff]").containsMatchIn(it) && it != "我的" && it.length > 1 }); shot(e, "words_en_editor")
    }
}
