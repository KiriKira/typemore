package dev.typemore.ime

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Row
import dev.typemore.ime.settings.LayoutEditorActivity
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.settings.TranslateActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class SettingsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun clean() { Prefs.init(app); Prefs.sp.edit().clear().commit(); Layouts::class.java.getDeclaredField("customs").apply { isAccessible = true }.set(Layouts, null) }
    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun shot(a: Activity, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    @Test fun namedForTheLanguage() { val name = { RuntimeEnvironment.getApplication().getString(R.string.app_name) }; for ((q, n) in listOf("zh-rCN" to "文乃输入法", "b+zh+Hant+TW" to "文乃輸入法", "ja-rJP" to "文乃入力", "en-rUS" to "Typemore", "fr-rFR" to "Typemore")) { RuntimeEnvironment.setQualifiers(q); assertEquals(q, n, name()) }
        RuntimeEnvironment.setQualifiers("zh-rCN"); val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup(); assertTrue(texts(c.get().window.decorView).any { it.text.toString() == "文乃输入法" }); shot(c.get(), "settings_named") }
    /** Android 16 asks a callback instead of calling onBackPressed. Before that, both have to work. */
    @Test fun backGoesOnePageBack() {
        fun Activity.asked(): android.window.OnBackInvokedCallback? = onBackInvokedDispatcher.let { p -> p.javaClass.getDeclaredField("mActualDispatcher").apply { isAccessible = true }.get(p)!! }.let { d -> d.javaClass.getMethod("getTopCallback").invoke(d) as android.window.OnBackInvokedCallback? }
        fun modern() { val i = app.applicationInfo; val f = i.javaClass.getField("privateFlagsExt"); f.setInt(i, f.getInt(i) or (1 shl 3)) }
        fun title(a: Activity) = texts(a.window.decorView).first().text.toString()
        val go = SettingsScreen::class.java.getDeclaredMethod("go", String::class.java, Boolean::class.java).apply { isAccessible = true }
        for (new in listOf(false, true)) { if (new) modern(); val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup(); val a = c.get(); val home = title(a); val none = a.asked(); go.invoke(a, "input", false); go.invoke(a, "feel", false); val deep = title(a); assertTrue(deep != home)
            fun back() { @Suppress("DEPRECATION") if (new) a.asked()!!.onBackInvoked() else a.onBackPressed() }
            if (new) assertTrue(a.asked() !== none); back(); assertEquals("语言与输入", title(a)); back(); assertEquals(home, title(a)); assertTrue(!a.isFinishing); if (new) assertTrue("the system leaves by itself", a.asked() === none) else { back(); assertTrue(a.isFinishing) } }
        // The layout editor asks before it throws changes away.
        val l = Layouts.main(app, Lang.ZH, Posture.OUTER_PORT); val own = Layout("own", "自己的", l.kind, l.rows, l.units, true); Layouts.save(app, own); val e = Robolectric.buildActivity(LayoutEditorActivity::class.java, Intent().putExtra("id", "own")).setup().get(); val none = e.asked()
        LayoutEditorActivity::class.java.getDeclaredMethod("change", List::class.java, Pair::class.java).apply { isAccessible = true }.invoke(e, l.rows.drop(1), null); e.asked()!!.let { assertTrue(it !== none); it.onBackInvoked() }; org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); assertTrue(!e.isFinishing); assertNotNull(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
    }
    @Test fun missingSystemPages() { org.robolectric.Shadows.shadowOf(app).checkActivities(true); val v = Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup().get().window.decorView
        texts(v).first { it.text.startsWith("启用") }.performClick(); assertTrue("" + org.robolectric.shadows.ShadowToast.getTextOfLatestToast(), "系统设置" in org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        val l = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "layouts")).setup().get().window.decorView; var r: View = texts(l).first { it.text == "从文件导入" }; while (!r.hasOnClickListeners()) r = r.parent as View; r.performClick(); assertTrue("应用" in org.robolectric.shadows.ShadowToast.getTextOfLatestToast()) }
    @Test fun everyPageOpens() { for (p in listOf(null, "input", "feel", "girl", "hands", "adjust", "pad", "clip", "codes", "links", "rules", "rule", "words", "backup", "translate", "layouts", "debug", "about", "licenses", "looks")) { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", p)).setup(); assertTrue("$p", texts(c.get().window.decorView).size > 3); shot(c.get(), "settings_${p ?: "home"}"); @Suppress("DEPRECATION") c.get().onBackPressed(); c.pause().stop().destroy() } }
    private fun go(a: Activity, s: String) = SettingsScreen::class.java.getDeclaredMethod("go", String::class.java, Boolean::class.java).invoke(a, s, false)
    private fun row(a: Activity, s: String): View { var v: View = texts(a.window.decorView).first { it.text.toString() == s }; while (!v.hasOnClickListeners()) v = v.parent as View; return v }
    private fun idle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    /** Unfolded, the first page is a menu on the left. What it leads to opens beside it, and going back never leads to the menu alone. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun menuBesideThePage() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup(); val a = c.get(); fun says(s: String) = texts(a.window.decorView).any { it.text.toString() == s }
        fun arrow(v: View = a.window.decorView): Boolean = v.contentDescription == "返回" || v is ViewGroup && (0 until v.childCount).any { arrow(v.getChildAt(it)) }
        fun left(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[0]
        assertTrue("something is open from the start", says("模糊音")); assertTrue(row(a, "语言与输入").isSelected); assertTrue(!arrow()); shot(a, "settings_wide")
        val menu = row(a, "剪贴板"); menu.performClick(); idle(); assertTrue(says("自动收录截图")); assertTrue(!says("模糊音")); assertTrue("the menu stays as it is", row(a, "剪贴板") === menu && menu.isSelected && !row(a, "语言与输入").isSelected); assertTrue("beside it", left(row(a, "自动收录截图")) >= menu.width); assertTrue(!arrow())
        go(a, "links"); go(a, "rules"); idle(); assertTrue(says("管理规则") && arrow() && menu.isSelected); shot(a, "settings_wide_deep"); @Suppress("DEPRECATION") a.onBackPressed(); assertTrue(says("自动净化链接")); go(a, "rules")
        row(a, "调试记录").performClick(); idle(); assertTrue(!says("记录中") && !arrow()); row(a, "保存输入记录").performClick(); assertTrue("the menu keeps up", says("记录中")); row(a, "保存输入记录").performClick(); assertTrue(!says("记录中")); go(a, "links"); go(a, "rules")
        // Another one from the menu does not lie on top of these.
        row(a, "外观与手感").performClick(); idle(); assertTrue(says("按键边框") && !arrow()); @Suppress("DEPRECATION") a.onBackPressed(); assertTrue(a.isFinishing); c.pause().stop().destroy()
    }
    /** Folding and unfolding in the middle of something: the same page, with what was typed and chosen there. */
    @Test fun foldingKeepsThePlace() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup(); val a = c.get(); fun says(s: String) = texts(a.window.decorView).any { it.text.toString() == s }
        fun field(s: String) = texts(a.window.decorView).first { it is android.widget.EditText && it.contentDescription == s } as android.widget.EditText
        fun turn(q: String) { RuntimeEnvironment.setQualifiers(q); c.configurationChange(); idle(); assertTrue("not started again", c.get() === a) }
        assertTrue(!says("模糊音")); turn(INNER); assertTrue(says("模糊音")); turn(OUTER); assertTrue("the first page again", !says("模糊音") && says("剪贴板"))
        go(a, "clip"); go(a, "links"); go(a, "rules"); row(a, "新建规则").performClick(); idle(); field("名称").setText("测试站"); field("网站").apply { setText("example.com"); requestFocus(); setSelection(3) }; field("参数名").setText("id")
        row(a, "链接里的参数").performClick(); org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().let { d -> (d as android.app.AlertDialog).listView.let { it.performItemClick(it.adapter.getView(2, null, it), 2, 2) } }; idle(); assertTrue(says("去掉下面这些"))
        for (q in listOf(INNER, OUTER)) { turn(q); assertEquals(q, "测试站", field("名称").text.toString()); assertEquals("example.com", field("网站").text.toString()); assertTrue(field("网站").hasFocus()); assertEquals(3, field("网站").selectionStart); assertTrue("what was chosen", says("去掉下面这些")); assertEquals("the menu is there only when unfolded", q == INNER, says("外观与手感")); if (q == INNER) shot(a, "settings_wide_rule") }
        row(a, "保存").performClick(); assertEquals("https://example.com/?v=3", dev.typemore.ime.clip.Links.clean("https://example.com/?id=1&v=3").text); c.pause().stop().destroy()
    }
    /** A row with a page and a switch: the text opens the page, the switch only switches, and a thin line stands between them. */
    @Test fun switchWithAPage() {
        dev.typemore.ime.llm.Profiles.store(listOf(dev.typemore.ime.llm.Profile(1, "甲", false, "https://a.example", "m", "k", ""), dev.typemore.ime.llm.Profile(2, "乙", false, "https://b.example", "m", "k", "")))
        for ((page, row, inside) in listOf(Triple("clip", "链接净化", "自动净化链接"), Triple("hands", "光标触摸板（实验性）", "光标触摸板"), Triple("clip", "验证码", "填入验证码"), Triple("rules", "小红书", "链接里的参数"), Triple("translate", "2. 乙", "API 密钥"))) {
            val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", page)).setup(); val a = c.get(); idle(); fun says(s: String) = texts(a.window.decorView).any { it.text.toString() == s }
            fun switch(): android.widget.Switch { val v = row(a, row) as ViewGroup; val n = v.childCount; assertTrue("$row: a line", v.getChildAt(n - 2).let { it.width in 1..3 && it.height > 20 }); return v.getChildAt(n - 1) as android.widget.Switch }
            shot(a, "settings_both_$page"); val s = switch(); assertTrue("$row: as high as the row", s.isClickable && s.height == row(a, row).height && s.right == row(a, row).width); val was = s.isChecked
            s.performClick(); idle(); assertTrue("$row stays here", says(row) && !says(inside)); if (row == "验证码") { assertTrue("asks for the permission", "通知使用权" in org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()).message); assertTrue(Prefs.codes && !switch().isChecked) } else { assertEquals(row, !was, switch().isChecked); switch().performClick(); assertEquals(row, was, switch().isChecked) }
            row(a, row).performClick(); idle(); assertTrue("$row opens", says(inside)); c.pause().stop().destroy()
        }
        // Without a page there is no line.
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "clip")).setup(); assertEquals(2, (row(c.get(), "自动收录截图") as ViewGroup).childCount); c.pause().stop().destroy()
    }
    /** The text to try the touchpad in says what is in the way of that, and comes back whole. */
    @Test fun textForTheTouchpad() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup(); val a = c.get(); fun says(s: String) = texts(a.window.decorView).any { s in it.text }
        fun field() = texts(a.window.decorView).first { it is android.widget.EditText } as android.widget.EditText
        Prefs.setMode(Posture.OUTER_PORT, Mode.FULL); go(a, "hands"); row(a, "光标触摸板（实验性）").performClick(); idle(); assertTrue(!Prefs.pad && !says("换几篇")); row(a, "光标触摸板（实验性）").performClick(); idle(); assertTrue(Prefs.pad && says("换几篇"))
        texts(a.window.decorView).first { it.text.startsWith("${Posture.OUTER_PORT.title}改用") }.performClick(); idle(); assertEquals(Mode.SPLIT, Prefs.mode(Posture.OUTER_PORT)); assertTrue(!says("改用")); shot(a, "settings_pad_ready")
        fun titles() = field().text.split("\n\n\n").map { it.lines().first() }
        val all = HashSet<String>()
        repeat(60) { val t = titles(); assertEquals("$t", 4, t.toSet().size); assertTrue("one in another language: $t", t.last() in listOf("吾輩は猫である", "羅生門", "Alice’s Adventures in Wonderland", "Pride and Prejudice")); all += t; row(a, "换几篇").performClick(); assertTrue(t != titles()) }; assertEquals("each of them comes up: $all", 12, all.size)
        field().setText("改了"); @Suppress("DEPRECATION") a.onBackPressed(); row(a, "光标触摸板（实验性）").performClick(); idle(); assertEquals("back as it was", 4, titles().size); c.pause().stop().destroy()
    }
    /** An address that is half typed is nobody the key belongs to, also after folding. */
    @Test fun foldingSendsNoKey() {
        val asked = java.util.concurrent.atomic.AtomicInteger(); val server = java.net.ServerSocket(0); kotlin.concurrent.thread(isDaemon = true) { runCatching { while (true) server.accept().use { asked.incrementAndGet() } } }
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup(); val a = c.get(); SettingsScreen::class.java.getDeclaredField("editing").apply { isAccessible = true }.set(a, dev.typemore.ime.llm.Profile(1, "自己的", false, "", "", "", "")); go(a, "profile"); idle()
        fun field(s: String) = texts(a.window.decorView).first { it is android.widget.EditText && it.contentDescription == s } as android.widget.EditText
        field("API 密钥").setText("secret-key"); field("地址").apply { requestFocus(); setText("http://127.0.0.1:${server.localPort}") }; RuntimeEnvironment.setQualifiers(INNER); c.configurationChange(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2)); Thread.sleep(500)
        assertEquals("secret-key", field("API 密钥").text.toString()); assertTrue(field("地址").hasFocus()); assertEquals(0, asked.get()); c.pause().stop().destroy(); server.close()
    }
    @Test @Config(sdk = [34], qualifiers = "zh-rCN-w891dp-h411dp-land-xhdpi") fun editorOnItsSide() { val b = Layouts.builtin[0]; Layouts.save(app, Layout("c1", "我的", b.kind, b.rows, b.units, true)); val c = Robolectric.buildActivity(LayoutEditorActivity::class.java, Intent().putExtra("id", "c1")).setup(); val at = IntArray(2); texts(c.get().window.decorView).first { it.text == "选中的键" }.getLocationInWindow(at); assertTrue("beside the keys", at[0] >= c.get().window.decorView.width / 2); shot(c.get(), "editor_land"); RuntimeEnvironment.setQualifiers(OUTER); c.configurationChange(); idle(); texts(c.get().window.decorView).first { it.text == "选中的键" }.getLocationInWindow(at); assertTrue("below them", at[0] < c.get().window.decorView.width / 4); c.pause().stop().destroy() }
    /** One tap changes who is in the space bar and on the launcher icon, and there is always exactly one icon. */
    @Test fun girls() {
        val pm = app.packageManager; val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
        fun icons() = pm.queryIntentActivities(main, 0).map { it.activityInfo.name.substringAfterLast('.') to it.iconResource }
        assertEquals("the name it always had", listOf("SettingsActivity" to R.mipmap.ic_launcher), icons())
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "girl")).setup(); val a = c.get(); val v = a.window.decorView; fun card(s: String): View { var x: View = texts(v).first { it.text.toString() == s }; while (!x.hasOnClickListeners()) x = x.parent as View; return x }
        assertTrue(card("金发文乃").isSelected); assertTrue(!card("银发文乃").isSelected); card("银发文乃").performClick(); assertEquals(dev.typemore.ime.ui.Girls.SILVER, dev.typemore.ime.ui.Girls.now); assertEquals(listOf("Silver" to R.mipmap.ic_launcher_silver), icons()); assertTrue(card("银发文乃").isSelected); assertTrue(!card("金发文乃").isSelected); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); shot(a, "settings_girl_silver")
        card("金发文乃").performClick(); assertEquals(listOf("SettingsActivity" to R.mipmap.ic_launcher), icons()); c.pause().stop().destroy()
        // Data cleared, but the system still has the other icon on.
        dev.typemore.ime.ui.Girls.pick(app, dev.typemore.ime.ui.Girls.SILVER); Prefs.sp.edit().clear().commit(); Robolectric.buildActivity(SettingsScreen::class.java, Intent()).setup(); assertEquals(1, icons().size); assertEquals("SettingsActivity", icons()[0].first) }
    /** What was set to translate into before it followed the default language still counts, but only for that default language. */
    @Test fun whatToTranslateInto() {
        fun page() = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "translate")).setup().get().let { a -> texts(a.window.decorView).map { it.text.toString() } }
        fun into(t: List<String>, s: String) = t[t.indexOf(s).also { assertTrue("$s in $t", it >= 0) } + 1]
        Prefs.sp.edit().clear().commit(); page().let { assertEquals("日本語", into(it, "简体中文译成")); assertEquals("简体中文", into(it, "其他语言译成")) }
        Prefs.order = listOf(2, 0, 1, 3); page().let { assertEquals("English", into(it, "日本語译成")); assertEquals("日本語", into(it, "其他语言译成")) }
        Prefs.sp.edit().clear().putString("tr_mine", "한국어").putString("tr_target", "Français").commit(); Prefs.upgrade(); assertTrue("tr_mine" !in Prefs.sp); page().let { assertEquals("Français", into(it, "简体中文译成")); assertEquals("한국어", into(it, "其他语言译成")) }
        Prefs.order = listOf(2, 0, 1, 3); page().let { assertEquals("Français", into(it, "日本語译成")); assertEquals("日本語", into(it, "其他语言译成")) }
    }
    /** The page tells how hard the phone was just flicked, and what the setting makes of it. */
    /** One switch for what was copied and for passwords; the size of the keyboard is under 外观与手感 only. */
    @Test fun oneSwitchForEitherThumb() {
        val page = { s: String -> Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", s)).setup().get().let { a -> texts(a.window.decorView).map { it.text.toString() } } }
        val t = page("hands"); assertEquals(1, t.count { "两侧都能点" in it }); assertTrue("调整键盘" !in t); assertTrue("调整键盘" in page("feel"))
        Prefs.splitBar = false; assertTrue(page("hands").none { "两侧都能点" in it })
        for ((clip, fills) in listOf(true to false, false to true, false to false)) { Prefs.sp.edit().clear().putBoolean("twin_clip", clip).putBoolean("twin_fills", fills).commit(); Prefs.upgrade(); assertEquals(clip || fills, Prefs.twin); assertTrue("twin_clip" !in Prefs.sp && "twin_fills" !in Prefs.sp) }
        Prefs.twin = true; Prefs.upgrade(); assertTrue(Prefs.twin)
    }
    @Test fun flickGauge() { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "hands")).setup(); val a = c.get(); val v = a.window.decorView
        fun bars(v: View): List<android.widget.SeekBar> = if (v is android.widget.SeekBar) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { bars(v.getChildAt(it)) } else emptyList()
        val bar = bars(v).first { it.contentDescription == "甩动力度" }; assertEquals(100, bar.max); assertEquals(17, bar.progress)
        @Suppress("UNCHECKED_CAST") val f = SettingsScreen::class.java.getDeclaredField("flicked").apply { isAccessible = true }.get(a) as (dev.typemore.ime.sensor.HandLogic.Side, Float) -> Unit
        f(dev.typemore.ime.sensor.HandLogic.Side.RIGHT, .62f); assertTrue(texts(v).any { it.text.startsWith("刚才向右甩") && "会换边" in it.text }); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); shot(a, "settings_flick")
        f(dev.typemore.ime.sensor.HandLogic.Side.LEFT, .1f); assertTrue(texts(v).any { it.text.startsWith("刚才向左甩") && "力度不够" in it.text }); c.pause().stop().destroy() }
    /** From the line in the clipboard panel straight to the system's question, and what every answer leads to. */
    @Test fun screenshotPermission() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "clip").putExtra("ask", "shots")).setup(); val a = c.get(); shot(a, "settings_clip"); val sh = org.robolectric.Shadows.shadowOf(a); val p = dev.typemore.ime.clip.Shots.permission; val part = android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        assertEquals(listOf(p, part), sh.lastRequestedPermission.requestedPermissions.toList()); fun answer() { val r = sh.lastRequestedPermission; a.onRequestPermissionsResult(r.requestCode, r.requestedPermissions, IntArray(2)); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        fun find(x: View): android.widget.Switch? { return x as? android.widget.Switch ?: (x as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } } }
        fun switch(): android.widget.Switch { var v: View = texts(a.window.decorView).first { it.text == "自动收录截图" }; while (!v.hasOnClickListeners()) v = v.parent as View; return find(v)!! }
        answer(); assertTrue("" + org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog(), "系统设置" in org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()).message); assertTrue(!switch().isChecked)
        org.robolectric.Shadows.shadowOf(app).grantPermissions(part); answer(); assertTrue("部分照片" in org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()).message)
        org.robolectric.Shadows.shadowOf(app).grantPermissions(p); answer(); assertTrue(switch().isChecked); assertTrue(Prefs.shotSec >= 0); c.pause().stop().destroy()
    }
    @Test fun editorAndCustomLayoutInUse() {
        val b = Layouts.builtin[0]; val l = Layout("c1", "我的", b.kind, b.rows, b.units, true); Layouts.save(app, l); val c = Robolectric.buildActivity(LayoutEditorActivity::class.java, Intent().putExtra("id", "c1")).setup(); shot(c.get(), "editor"); assertTrue(texts(c.get().window.decorView).any { it.text == "选中的键" }); c.pause().stop().destroy()
        val rows = b.rows.mapIndexed { i, r -> if (i == 3) Row(r.keys.map { if (it.text == "，") Key(text = "喵", w = 1f) else it }, r.split, r.h) else r }; Layouts.save(app, Layout("c1", "我的", b.kind, rows, b.units, true)); val h = Harness { setLayoutId(Form.PINYIN, false, "c1") }; h.type("nihao "); h.tap(h.cell("喵")); h.settle(); assertEquals("你好喵", h.text); h.close()
        val j = Layouts.byId(app, "c1")!!.toJson().toString(); val n = Layouts.import(app, j); assertEquals(rows.sumOf { it.keys.size }, n.rows.sumOf { it.keys.size }); Layouts.delete(app, "c1"); assertEquals("falls back to the default", "你好", Harness { setLayoutId(Form.PINYIN, false, "c1") }.let { it.type("nihao "); it.text.also { _ -> it.close() } }) }
    @Test fun badImportsAreRefused() { for (s in listOf("{}", "[]", """{"id":"x","rows":[]}""", """{"id":"x","rows":[{"keys":[{"text":"a"}]}]}""", """{"id":"x","rows":[{"keys":[{"code":-999},{"code":${K.DEL}},{"code":${K.ENTER}},{"code":${K.LANG}}]}]}""", """{"id":"x","units":0,"rows":[{"keys":[{"code":${K.DEL}},{"code":${K.ENTER}},{"code":${K.LANG}}]}]}""")) assertThrows(s, Exception::class.java) { Layouts.import(app, s) }; assertEquals(0, Layouts.custom(app).size) }
    /** A rule made here from an empty page, tried out, saved, turned off and used. */
    @Test fun linkRules() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "links")).setup(); val a = c.get(); fun all() = texts(a.window.decorView)
        fun tap(s: String) { var v: View = all().first { it.text.toString() == s }; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        fun field(s: String) = all().first { it is android.widget.EditText && it.contentDescription == s } as android.widget.EditText
        field("链接或一段文字").setText("看 https://x.com/jack/status/20?s=46"); assertTrue(all().any { it.text.startsWith("看 https://fixupx.com/jack/status/20\n") && "X 帖子换成 fixupx" in it.text }); shot(a, "settings_links_tried")
        tap("管理规则"); assertTrue("like every other", listOf("X 帖子换成 fixupx", "小红书", "哔哩哔哩").all { n -> all().any { it.text.toString() == n } }); tap("新建规则"); tap("保存"); assertEquals("还没有设置要做什么", org.robolectric.shadows.ShadowToast.getTextOfLatestToast()); field("名称").setText("测试站"); field("网站").setText("https://example.com/\n!example.com/a"); assertTrue("one in each line", field("网站").lineCount >= 2); field("参数名").setText("id，v"); field("换成域名").setText("example.org"); field("正则替换").setText("/old/ => /new/"); field("链接").setText("https://www.example.com/old/?id=1&x=2")
        assertTrue(all().any { it.text.startsWith("https://example.org/new/?id=1") }); shot(a, "settings_link_rule"); tap("保存"); assertEquals("https://example.org/new/?v=3", dev.typemore.ime.clip.Links.clean("https://example.com/old/?v=3&w=4").text); shot(a, "settings_links_own")
        tap("测试站"); assertEquals("id, v", field("参数名").text.toString()); assertEquals("/old/ => /new/", field("正则替换").text.toString()); tap("删除"); org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); assertEquals(0, dev.typemore.ime.clip.Links.own.size)
        // One that came with the app, looked at and left alone, and then changed.
        tap("小红书"); assertEquals("xhslink.com\nxhslink.cn", field("短链接").text.toString()); assertEquals("xsec_token", field("参数名").text.toString()); shot(a, "settings_link_builtin"); tap("保存"); assertEquals(0, dev.typemore.ime.clip.Links.own.size)
        tap("X 帖子换成 fixupx"); field("换成域名").setText("fxtwitter.com"); tap("保存"); assertEquals("https://fxtwitter.com/a/status/1", dev.typemore.ime.clip.Links.clean("https://x.com/a/status/1?s=2").text); assertTrue(!dev.typemore.ime.clip.Links.on("fixupx")); c.pause().stop().destroy()
    }
    @Test fun processText() { val c = Robolectric.buildActivity(TranslateActivity::class.java, Intent(Intent.ACTION_PROCESS_TEXT).putExtra(Intent.EXTRA_PROCESS_TEXT, "おはよう")).setup(); assertTrue(texts(c.get().window.decorView).any { it.text == "おはよう" }); c.pause().stop().destroy() }
}
