package dev.typemore.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Rich
import dev.typemore.ime.llm.Incoming
import dev.typemore.ime.llm.Into
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.settings.ClipEditActivity
import dev.typemore.ime.ui.Act
import dev.typemore.ime.ui.Bar
import dev.typemore.ime.ui.ClipPanel
import dev.typemore.ime.ui.Floats
import dev.typemore.ime.ui.ResultPanel
import dev.typemore.ime.ui.Sheet
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowSettings
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** What can be done with an entry of the clipboard besides pasting it: translating, rewriting, and keeping it in sight. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class ShowTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val cm get() = app.getSystemService(ClipboardManager::class.java)
    @Before fun fresh() { ClipStore::class.java.getDeclaredField("it").apply { isAccessible = true }.set(null, null) }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun <T : Any> wait(what: String, f: () -> T?): T { val end = System.nanoTime() + 10_000_000_000; while (true) { f()?.let { return it }; check(System.nanoTime() < end) { "timed out: $what" }; Thread.sleep(5); idle() } }
    private fun list(): List<Clip> { var r: List<Clip>? = null; ClipStore.get(app).list("") { r = it }; return wait("the list") { r } }
    private fun full(id: Long): Clip { var r: Clip? = null; ClipStore.get(app).full(id) { r = it }; return wait("an entry") { r } }
    private fun Harness.sync() { list(); settle(20) }
    private fun field(o: Any, n: String): Any? = o.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(o)
    private fun touch(v: View, a: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); v.dispatchTouchEvent(e); e.recycle() }
    private fun tap(v: View, x: Float, y: Float) { touch(v, MotionEvent.ACTION_DOWN, x, y); touch(v, MotionEvent.ACTION_UP, x, y); idle() }
    private fun bar(panel: View) = field(panel, "bar") as Bar
    @Suppress("UNCHECKED_CAST") private fun labels(b: Bar) = (field(b, "list") as List<Act>).map { it.label }
    private fun Harness.press(label: String) { val b = bar(stage.panel!!); val i = labels(b).indexOf(label); assertTrue("$label in ${labels(b)}", i >= 0); tap(b, ((field(b, "ls") as FloatArray)[i] + (field(b, "rs") as FloatArray)[i]) / 2, b.height / 2f); settle(50) }
    private fun Harness.open() { Prefs.shotsHint = false; service.onTool(StripView.Tool.CLIP); sync(); settle(300) }
    private fun Harness.pick(i: Int) { val g = field(stage.panel as ClipPanel, "grid") as View; val cols = maxOf(2, g.width / dp(190)); tap(g, g.width / cols * (i + .5f), dp(40f)); repeat(3) { sync() } }
    /** Holds the finger on the entry number [i] of the first row. */
    private fun Harness.hold(i: Int) { val g = field(stage.panel as ClipPanel, "grid") as View; val cols = maxOf(2, g.width / dp(190)); val x = g.width / cols * (i + .5f); touch(g, MotionEvent.ACTION_DOWN, x, dp(40f)); settle(500); touch(g, MotionEvent.ACTION_UP, x, dp(40f)); settle(50) }
    private fun copy(t: String) = cm.setPrimaryClip(ClipData.newPlainText("a", t))
    private fun copyPicture(w: Int, h: Int) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); c.drawColor(0xFFBFD9EE.toInt()); p.color = 0xFFF7D774.toInt(); c.drawCircle(w * .75f, h * .25f, w * .1f, p); p.color = 0xFF6E9E75.toInt(); c.drawOval(-w * .3f, h * .6f, w * .8f, h * 1.5f, p); p.color = 0xFF4C7A5A.toInt(); c.drawOval(w * .3f, h * .7f, w * 1.4f, h * 1.6f, p)
        val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, o); val u = Uri.parse("content://other.app/p$w.png"); shadowOf(app.contentResolver).registerInputStreamSupplier(u) { ByteArrayInputStream(o.toByteArray()) }; cm.setPrimaryClip(ClipData(ClipDescription("c", arrayOf("image/png")), ClipData.Item(u)))
    }
    private fun split() = RuntimeEnvironment.setQualifiers(INNER)
    private val halves: Prefs.() -> Unit = { setMode(Posture.INNER_PORT, Mode.SPLIT); setMode(Posture.INNER_LAND, Mode.SPLIT) }

    // ---- translating

    @Test fun languages() {
        Prefs.init(app); Prefs.sp.edit().clear().commit()
        for ((t, l) in listOf("这个周末我们一起去看花吧" to Langs.ZH, "你在哪" to Langs.ZH, "這個週末你們有空嗎" to Langs.TW, "優の良品今天这里打折很多东西" to Langs.ZH, "明日は何時に集合？" to Langs.JA, "東京駅で待ってます" to Langs.JA, "내일 몇 시에 만나요?" to Langs.KO, "Привет, как дела?" to "Русский", "Привіт, як справи?" to "Українська", "Hẹn gặp lại bạn ngày mai" to "Tiếng Việt",
            "See you tomorrow" to null, "The word 这 means this in English" to null, "電気街口" to null, "12:30" to null, "" to null)) assertEquals(t, l, Langs.guess(t))
        fun way(t: String) = Incoming.way(t).let { Triple(it.from, it.to, it.back) }
        assertEquals(Triple(Langs.ZH, Langs.JA, null), way("这个多少钱")); assertEquals(Triple(Langs.JA, Langs.ZH, null), way("いくらですか")); assertEquals("only the model can tell", Triple(null, Langs.ZH, Langs.JA), way("電気街口"))
        assertEquals("surely foreign", Triple(null, Langs.ZH, null), way("See you tomorrow")); Prefs.trTarget = Langs.ZH; assertEquals("never into the same language", Triple(Langs.ZH, Langs.JA, null), way("这个多少钱"))
    }
    @Test fun intoTheDefaultLanguage() {
        Prefs.init(app); Prefs.sp.edit().clear().commit(); fun way(t: String) = Incoming.way(t).let { Triple(it.from, it.to, it.back) }
        Prefs.order = listOf(Lang.JA, Lang.ZH, Lang.EN, Lang.HANT); assertEquals(Triple(Langs.JA, Langs.EN, null), way("いくらですか")); assertEquals(Triple(Langs.ZH, Langs.JA, null), way("这个多少钱")); assertEquals(Triple(null, Langs.JA, null), way("See you tomorrow"))
        Prefs.order = listOf(Lang.EN, Lang.ZH, Lang.JA, Lang.HANT); assertEquals(Triple(null, Langs.EN, Langs.JA), way("See you tomorrow")); assertEquals(Triple(Langs.ZH, Langs.EN, null), way("这个多少钱")); assertEquals(Triple(null, Langs.EN, null), way("電気街口"))
        Prefs.langs = 15; Prefs.order = listOf(Lang.HANT, Lang.ZH, Lang.EN, Lang.JA); assertEquals(Triple(Langs.TW, Langs.JA, null), way("這個週末你們有空嗎")); assertEquals(Triple(Langs.ZH, Langs.TW, null), way("这个多少钱"))
        Prefs.order = listOf(Lang.ZH, Lang.HANT, Lang.EN, Lang.JA); Into.keep(Langs.ZH, "", Langs.EN); assertEquals("each case has its own", listOf(Langs.EN, Langs.ZH), listOf(Into.abroad, Into.home))
        Into.keep(Langs.JA, "", Langs.KO); assertEquals(listOf(Langs.EN, Langs.KO), listOf(Into.abroad, Into.home)); assertEquals("not into itself", Triple(Langs.KO, Langs.ZH, null), way("내일 몇 시에 만나요?")); assertEquals("may be Chinese or Japanese", Triple(null, Langs.EN, Langs.KO), way("電気街口")); assertEquals(Triple(null, Langs.KO, Langs.ZH), way("See you tomorrow"))
        Prefs.order = listOf(Lang.JA, Lang.ZH, Lang.EN, Lang.HANT); assertEquals("another default language is what the rest goes into again", Langs.JA, Into.home); Prefs.order = listOf(Lang.ZH, Lang.JA, Lang.EN, Lang.HANT); assertEquals("and the choice is still known", Langs.KO, Into.home)
        Into.keep(null, "See you tomorrow", Langs.JA); assertEquals(Langs.JA, Into.home); Into.keep(null, "電気街口", Langs.KO); assertEquals(listOf(Langs.KO, Langs.JA), listOf(Into.abroad, Into.home)); Into.keep(null, "電気街口", Langs.ZH); assertEquals(listOf(Langs.KO, Langs.ZH), listOf(Into.abroad, Into.home))
    }
    @Test fun translation() { FakeLlm().use { s ->
        val h = Harness(); Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); copy("周末一起去看花吗？我们可以坐早上那班车，中午就到了"); h.sync(); h.open(); h.hold(0); h.shot("show_menu"); h.press("翻译")
        val p = wait("the panel") { h.stage.panel as? ResultPanel }; fun done(n: Int) { wait("translation $n") { h.settle(20); if (s.seen.size == n && (field(p, "result") as String).isNotEmpty()) true else null } }; fun asked() = s.seen.last().body.getString("system")
        done(1); assertTrue(asked(), "from 简体中文 into 日本語" in asked()); h.shot("show_translation")
        val route = field(p, "route") as View; val langs = field(p, "langs") as View
        tap(route, route.width * .8f, dp(22f)); h.settle(50); assertEquals(View.VISIBLE, langs.visibility); h.shot("show_languages"); tap(langs, langs.width * .3f, dp(20f)); h.settle(50); done(2); assertTrue(asked(), "from 简体中文 into English" in asked()); assertEquals("remembered", Langs.EN, Into.abroad); assertEquals("only for this case", Langs.ZH, Into.home)
        val was = field(p, "result"); tap(route, route.width / 2f, dp(22f)); h.settle(50); done(3); assertTrue(asked(), "from English into 简体中文" in asked()); assertEquals("the translation goes back", was, field(p, "source"))
        tap(route, route.width * .2f, dp(22f)); h.settle(50); tap(langs, langs.width * .1f, dp(20f)); h.settle(50); done(4); assertTrue("into what was picked last: " + asked(), "from 简体中文 into English" in asked())
        h.press("复制"); assertTrue("已复制" in labels(bar(p))); val r = field(p, "result") as String; h.press("插入"); assertEquals(r, h.text); assertEquals(null, h.stage.panel); h.close()
    } }
    @Test fun translationBesideTheOriginal() { FakeLlm().use { s -> split(); val h = Harness(prefs = halves); Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); copy("明日は駅前で十時に集合です。雨の場合は改札の中で待っています。"); h.sync(); h.open(); h.hold(0); h.shot("show_menu_split"); h.press("翻译"); wait("done") { h.settle(20); (h.stage.panel as? ResultPanel)?.takeIf { (field(it, "result") as String).isNotEmpty() } }; h.shot("show_translation_split")
        tap(field(h.stage.panel!!, "route") as View, h.stage.width * .8f, dp(22f)); h.shot("show_languages_split"); h.close() } }
    @Test fun translationFails() { FakeLlm(401).use { s -> val h = Harness(); Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); copy("hello"); h.sync(); h.open(); h.hold(0); h.press("翻译"); wait("the error") { h.settle(20); (h.stage.panel as? ResultPanel)?.takeIf { field(it, "failed") == true } }; h.shot("show_error"); h.press("插入"); assertEquals("an error is no text", "", h.text); h.close() } }

    // ---- the buttons

    @Test fun buttons() {
        val h = Harness(); cm.setPrimaryClip(ClipData.newHtmlText("b", "富文本", "<b>富文本</b>")); h.sync(); copyPicture(320, 200); h.sync(); val secret = ClipData.newPlainText("p", "hunter2"); secret.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }; cm.setPrimaryClip(secret); h.sync(); h.open()
        val b = bar(h.stage.panel!!); assertEquals(listOf("键盘", "清空", "设置"), labels(b)); h.shot("show_bar"); h.hold(0); assertEquals("a password is only there to be pasted", listOf("删除", "完成"), labels(b)); h.press("完成"); h.hold(1); assertEquals(listOf("固定", "编辑", "悬浮", "删除", "完成"), labels(b))
        h.press("固定"); h.sync(); assertTrue(list()[0].let { it.image && it.pinned }); h.hold(0); assertTrue("取消固定" in labels(b)); h.press("完成")
        h.press("清空"); assertEquals(listOf("清空未固定的内容？", "清空", "取消"), labels(b)); h.shot("show_clear"); h.press("取消"); h.sync(); assertEquals(3, list().size); h.press("清空"); h.press("清空"); h.sync(); assertEquals(1, list().size); assertEquals(listOf("键盘", "清空", "设置"), labels(b)); h.close()
    }
    @Test fun buttonsOfFormattedText() { val h = Harness(); cm.setPrimaryClip(ClipData.newHtmlText("b", "富文本", "<b>富文本</b>")); h.sync(); h.open(); h.hold(0); assertEquals(listOf("固定", "翻译", "编辑", "悬浮", "纯文本", "删除", "完成"), labels(bar(h.stage.panel!!))); h.shot("show_menu_rich"); h.press("纯文本"); h.sync(); h.sync(); assertEquals("富文本", h.text); h.close() }

    // ---- rewriting

    @Test fun rewriting() {
        val h = Harness(); cm.setPrimaryClip(ClipData.newHtmlText("b", "明天十点见", "<b>明天</b>十点见")); h.sync(); val id = list().single().id; h.open(); h.hold(0); h.press("编辑")
        val i = wait("the editor") { shadowOf(h.service).nextStartedActivity }; assertEquals(ClipEditActivity::class.java.name, i.component!!.className); val c = Robolectric.buildActivity(ClipEditActivity::class.java, i).setup(); val a = c.get()
        fun find(v: View, f: (View) -> Boolean): View? = if (f(v)) v else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it), f) } }
        val root = a.window.decorView; val e = find(root) { it is EditText } as EditText; wait("its text") { if (e.text.toString() == "明天十点见") true else null }; assertTrue(e.isEnabled); fun button(s: String) = find(root) { it is TextView && it.text.toString() == s }!!
        e.setText(" "); assertFalse("nothing to save", button("保存").isEnabled); e.setText("后天十一点见"); button("保存").performClick(); assertTrue(a.isFinishing); h.sync()
        val x = list().single(); assertEquals("the same entry", id, x.id); assertEquals("后天十一点见", x.text); assertEquals(null, full(id).html); assertEquals("后天十一点见", cm.primaryClip!!.getItemAt(0).text.toString())
        h.focus(EditText(app)); h.sync(); assertTrue("offered right away", h.stage.strip.offering); h.stripTap(h.stage.strip.width * .45f); h.sync(); h.sync(); assertEquals("后天十一点见", h.text); h.close()
    }
    @Test fun rewritingInTheStore() {
        val h = Harness(); val s = ClipStore.get(app); copy("一"); h.sync(); copy("二"); h.sync(); val (two, one) = list()
        s.edit(one.id, "三"); h.sync(); assertEquals("keeps its place", listOf("二", "三"), list().map { it.text }); assertEquals("something else is on the system's clipboard", "二", cm.primaryClip!!.getItemAt(0).text.toString())
        s.pin(one.id, true); s.edit(two.id, "三"); h.sync(); assertEquals("not twice", listOf("三"), list().map { it.text }); assertTrue(list()[0].pinned)
        s.delete(two.id); h.sync(); s.edit(two.id, "四"); h.sync(); assertEquals("deleted in the meantime", listOf("四"), list().map { it.text }); s.edit(list()[0].id, "  "); h.sync(); assertEquals(listOf("四"), list().map { it.text }); h.close()
    }

    /** Into the text field and out of it again: the words are the same each time, and so is what is special about them. */
    @Test fun formatThereAndBack() {
        fun clip(text: String, html: String) = Clip(1, text, html, null, null, 0, false, 0, 0)
        val wrong = ArrayList<String>()
        fun again(text: String, html: String, vararg has: String) { var h = html; val first = Rich.open(clip(text, html))?.toString() ?: run { wrong += "not opened: $html"; return }
            for (n in 1..3) { val s = Rich.open(clip(text, h)); if (s?.toString() != first) { wrong += "$n: $h reads $s, not $first"; return }; h = Rich.write(s!!)!!; for (x in has) if (x !in h) wrong += "$n: no $x in $h" } }
        again("明天十点见", "<b>明天</b>十点<i>见</i>", "<b>明天</b>十点<i>见</i>"); again("看这里", "看<a href=\"https://a.example/?x=1&amp;copy=2\">这里</a>", "<a href=\"https://a.example/?x=1&amp;copy=2\">这里</a>"); again("红", "<span style=\"color:#ff0000\">红</span>", "color:#FF0000")
        again("一\n\n二", "<p><b>一</b></p><p>二</p>", "<p><b>一</b></p><p>二</p>"); again("一\n二", "<b>一</b><br>二", "<b>一</b><br>二"); again("一\n二\n三", "<ul><li>一</li><li>二</li><li><b>三</b></li></ul>", "<ul><li>一</li><li>二</li><li><b>三</b></li></ul>")
        again("要带\n伞\n水\n就这些", "<p>要带</p><ul><li>伞</li><li>水</li></ul><p>就这些</p>", "<ul><li>伞</li><li>水</li></ul>"); again("标题\n正文", "<h2>标题</h2><p>正文</p>", "<h2>标题</h2>")
        again("运行\nif (a < b) {\n    c();\n}\n然后", "<p>运行</p><pre class=\"x\"><code>if (a &lt; b) {\n    <span style=\"color:#0000ff\">c</span>();\n}</code></pre><p>然后</p>", "<pre><code>if (a &lt; b) {\n    ", "\n}</code></pre>"); again("用 ls 看", "用 <code>ls</code> 看", "<code>ls</code>")
        again("a\n\n\nb", "<b>a</b><br><br><br>b", "<b>a</b>"); again("😀 é", "<b>😀</b> é", "<b>😀</b> é")
        assertEquals("", wrong.joinToString("\n")); assertEquals("a table is not text", null, Rich.open(clip("a\tb", "<table><tr><td>a</td><td>b</td></tr></table>"))); assertEquals("says something else", null, Rich.open(clip("abc", "<b>x</b>"))); assertEquals("nothing special", null, Rich.write(android.text.SpannableString("a\nb")))
    }
    @Test fun rewritingKeepsTheFormat() {
        val h = Harness(); cm.setPrimaryClip(ClipData.newHtmlText("b", "明天十点见\n带伞", "<b>明天</b>十点见<ul><li>带伞</li></ul>")); h.sync(); val id = list().single().id; val a = Robolectric.buildActivity(ClipEditActivity::class.java, Intent(app, ClipEditActivity::class.java).putExtra(ClipEditActivity.ID, id)).setup().get()
        fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
        val views = all(a.window.decorView); val e = views.first { it is EditText } as EditText; wait("its text") { if (e.isEnabled) true else null }
        assertTrue("no warning", views.none { it is TextView && "显示不了" in it.text && it.visibility == View.VISIBLE }); e.text.replace(e.text.indexOf("十"), e.text.indexOf("十") + 1, "九"); e.text.append("和水"); picture("show_edit", a.window.decorView); views.first { it is TextView && it.text.toString() == "保存" }.performClick(); h.sync()
        val x = full(id); assertEquals("明天九点见\n带伞和水", x.text); assertEquals("<b>明天</b>九点见<ul><li>带伞和水</li></ul>", x.html); assertEquals(x.html, cm.primaryClip!!.getItemAt(0).htmlText); h.focus(EditText(app)); h.service.paste(x, false); h.sync(); h.sync(); assertEquals("明天九点见\n带伞和水", h.text); h.close()
    }

    @Test fun rewritingAsPlainText() {
        fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
        fun edited(text: String, html: String?): Pair<Long, List<View>> { cm.setPrimaryClip(if (html == null) ClipData.newPlainText("b", text) else ClipData.newHtmlText("b", text, html)); val id = wait("copied") { list().firstOrNull { it.text == text } }.id
            val a = Robolectric.buildActivity(ClipEditActivity::class.java, Intent(app, ClipEditActivity::class.java).putExtra(ClipEditActivity.ID, id)).setup().get(); val v = all(a.window.decorView); wait("its text") { v.firstOrNull { it is EditText && it.isEnabled } }; return id to v }
        val h = Harness(); val (id, v) = edited("明天见", "<b>明天</b>见"); val box = v.first { it is android.widget.CheckBox } as android.widget.CheckBox; assertEquals(View.VISIBLE, box.visibility); assertFalse("keeps it unless asked", box.isChecked)
        box.performClick(); v.first { it is TextView && it.text.toString() == "保存" }.performClick(); h.sync(); assertEquals("明天见", full(id).text); assertEquals(null, full(id).html); assertEquals(null, cm.primaryClip!!.getItemAt(0).htmlText)
        assertEquals("nothing to choose", View.GONE, edited("本来就没有格式", null).second.first { it is android.widget.CheckBox }.visibility); val table = edited("a b", "<table><tr><td>a</td><td>b</td></tr></table>").second; assertEquals(View.GONE, table.first { it is android.widget.CheckBox }.visibility); assertTrue(table.any { it is TextView && "显示不了" in it.text && it.visibility == View.VISIBLE }); h.close()
    }
    // ---- in sight

    @Test fun betweenTheHalves() {
        split(); val h = Harness(prefs = halves); copy("集合时间：上午十点\n地点：车站东口\n带上：雨伞、相机、充电宝\n\n" + (1..30).joinToString("\n") { "第 $it 行" }); h.sync(); h.open(); h.hold(0); assertTrue(labels(bar(h.stage.panel!!)).containsAll(listOf("悬浮", "放中间"))); h.press("放中间"); val b = wait("the sheet") { h.stage.board }; h.settle(600)
        assertEquals(null, h.stage.panel); assertEquals(View.VISIBLE, b.visibility); val g = h.keys.gap()!!; assertTrue("${b.left} ${b.right} in $g", b.left >= g.left && b.right <= g.right && b.height > dp(120f)); h.shot("show_between"); h.type("ni"); h.shot("show_between_typing"); assertEquals(View.VISIBLE, b.visibility)
        // It makes way, and comes back, also in a new view and in another app.
        h.open(); assertEquals(View.INVISIBLE, b.visibility); h.service.closePanel(); h.settle(50); assertEquals(View.VISIBLE, b.visibility); h.service.onFinishInputView(true); h.service.onWindowHidden(); h.start(); h.settle(50); assertTrue(h.stage.board === b)
        Prefs.setMode(Posture.INNER_LAND, Mode.FULL); Prefs.setMode(Posture.INNER_PORT, Mode.FULL); h.start(); h.settle(50); assertEquals("no place", View.INVISIBLE, b.visibility); Prefs.halves(); h.start(); h.settle(50); assertEquals(View.VISIBLE, b.visibility)
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true); h.start(); h.settle(20); assertEquals("not on the lock screen", View.INVISIBLE, b.visibility); shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(false); h.start(); h.settle(20)
        val s = h.service.onCreateInputView() as dev.typemore.ime.ui.Stage; assertEquals(b.what, s.board!!.what); s.board!!.let { tapAt(it, it.width - dp(20f), dp(16f)) }; h.settle(50); assertEquals(null, s.board); h.close()
    }
    private fun tapAt(v: View, x: Float, y: Float) { if (v.width == 0) { v.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 600, 600); tap(v, 600 - dp(20f), y) } else tap(v, x, y) }
    @Test fun pictureBetweenTheHalves() { split(); val h = Harness(prefs = halves); copyPicture(1200, 900); h.sync(); h.open(); h.hold(0); h.press("放中间"); wait("the sheet") { h.stage.board }; h.shot("show_between_picture"); h.close() }
    /** Only with two halves is there anything between them. */
    /** The buttons go to both sides only if the toolbar does. */
    @Test fun buttonsLikeTheToolbar() { FakeLlm().use { s -> split(); val h = Harness(prefs = { halves(); splitBar = true }); Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); copy("明日は駅前で十時に集合です。"); h.sync()
        fun gaps(): List<Float> { val b = bar(h.stage.panel!!); val l = field(b, "ls") as FloatArray; val r = field(b, "rs") as FloatArray; assertTrue(l.size > 2); return (1 until l.size).map { l[it] - r[it - 1] } }
        fun look(apart: Int, name: String) { h.open(); h.hold(0); h.shot("show_menu_$name"); assertEquals("the menu, $name", apart, gaps().count { it > dp(40f) }); h.press("翻译"); wait("done") { h.settle(20); (h.stage.panel as? ResultPanel)?.takeIf { (field(it, "result") as String).isNotEmpty() } }; h.shot("show_translation_$name"); assertEquals("the translation, $name", apart, gaps().count { it > dp(40f) }); h.press("关闭") }
        look(1, "apart"); Prefs.splitBar = false; h.start(); h.settle(50); look(0, "whole"); h.close() } }
    /** Once something is pasted, the keys are back, whichever way it was pasted. */
    @Test fun backToTheKeys() {
        val h = Harness(); cm.setPrimaryClip(ClipData.newHtmlText("b", "富文本", "<b>富文本</b>")); h.sync(); copy("第一条"); h.sync(); h.open(); h.pick(0); assertEquals("第一条", h.text); assertNull(h.stage.panel)
        h.open(); assertTrue("it opens again, with its entries", h.stage.panel is ClipPanel); h.pick(1); assertEquals("第一条富文本", h.text); assertNull(h.stage.panel)
        h.open(); h.hold(1); h.press("纯文本"); repeat(3) { h.sync() }; assertEquals("第一条富文本富文本", h.text); assertNull(h.stage.panel)
        copy("https://www.reddit.com/r/a/comments/1/b/?utm_source=x"); h.sync(); h.focus(EditText(app)); h.open(); h.hold(0); h.press("原文"); repeat(3) { h.sync() }; assertEquals("https://www.reddit.com/r/a/comments/1/b/?utm_source=x", h.text); assertNull(h.stage.panel)
        h.open(); h.hold(0); h.pick(0); assertTrue("a tap that only lets go of the chosen one pastes nothing", h.stage.panel is ClipPanel); h.close()
    }
    /** A field that takes no pictures leaves the list open for another choice. */
    @Test fun backToTheKeysWithPictures() {
        val h = Harness(); copyPicture(320, 200); h.sync(); h.open(); h.pick(0); assertTrue("nothing was pasted", h.stage.panel is ClipPanel); var got = 0
        h.focus(object : EditText(app) { override fun onCreateInputConnection(i: EditorInfo): InputConnection { val c = super.onCreateInputConnection(i)!!; i.contentMimeTypes = arrayOf("image/*"); return object : InputConnectionWrapper(c, true) { override fun commitContent(x: InputContentInfo, f: Int, o: Bundle?): Boolean { got++; return true } } } })
        h.open(); h.pick(0); assertEquals(1, got); assertNull(h.stage.panel); h.close()
    }
    @Test fun noRoom() { val h = Harness(); copy("x"); h.sync(); h.open(); h.hold(0); assertFalse("放中间" in labels(bar(h.stage.panel!!))); h.close() }

    private fun picture(name: String, v: View) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty() || v.width == 0) return; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(0xFF8899AA.toInt()); v.draw(c); java.io.File(dir).mkdirs(); java.io.File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    @Suppress("UNCHECKED_CAST") private fun open(f: Floats) = (field(f, "all") as List<Any>).map { (field(it, "sheet") as Sheet) to (field(it, "lp") as WindowManager.LayoutParams) }
    @Test fun floating() {
        ShadowSettings.setCanDrawOverlays(false); val h = Harness(); copy("取件码 8-3-2046\n今天晚上九点以前去拿"); h.sync(); h.open(); h.hold(0); h.press("悬浮"); assertTrue("asks for the permission", h.stage.strip.asking); assertEquals(null, field(h.service, "floats")); h.shot("show_ask")
        h.stripTap(h.stage.strip.width - dp(44f) - dp(40f)); val i = wait("the settings") { shadowOf(h.service).nextStartedActivity }; assertEquals(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, i.action); h.start(); h.sync(); assertEquals("not allowed yet", null, field(h.service, "floats"))
        ShadowSettings.setCanDrawOverlays(true); h.start(); h.sync(); h.sync(); val f = wait("the window") { field(h.service, "floats") as Floats? }; assertEquals(1, f.count); val (s, lp) = open(f).single(); assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, lp.type); assertTrue("typing goes on below", lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        val y = lp.y; s.mover!!.move(-50, 3000); val low = lp.y; assertTrue(low > y); f.keyboard(900); assertTrue("above the keyboard", lp.y + lp.height <= 900); f.keyboard(Int.MAX_VALUE); assertEquals("and back", low, lp.y); val w = lp.width; s.mover!!.size(-60, 0); assertEquals(w - 60, lp.width); s.mover!!.size(-9000, -9000); assertTrue(lp.width >= dp(130) && lp.height >= dp(84))
        val from = lp.x; repeat(40) { i -> if (i == 0) touch(s, MotionEvent.ACTION_DOWN, dp(65f), dp(16f)); touch(s, MotionEvent.ACTION_MOVE, dp(65f) - (i + 1) * .5f, dp(16f)) }; touch(s, MotionEvent.ACTION_UP, 0f, dp(16f)); assertEquals("slowly, too", from - 20, lp.x)
        // The same entry is there once, others beside it, and all go with the input method.
        copyPicture(900, 1600); h.sync(); val l = list(); h.service.float(l[1]); h.sync(); h.sync(); assertEquals(1, f.count); h.service.float(l[0]); wait("a picture") { h.settle(20); if (f.count == 2) true else null }; val (p, q) = open(f)[1]; val k = (q.height - dp(6) * 2).toFloat() / (q.width - dp(6) * 2); assertEquals("its shape", 1600f / 900, k, .03f); p.mover!!.size(80, 10); assertEquals("whatever its size", 1600f / 900, (q.height - dp(6) * 2).toFloat() / (q.width - dp(6) * 2), .03f)
        f.onSheetClosed(p); assertEquals(1, f.count); h.close(); assertEquals(0, f.count)
    }
    @Test fun lookOfWindows() {
        ShadowSettings.setCanDrawOverlays(true); val h = Harness(); copy("取件码 8-3-2046\n今天晚上九点以前去拿，柜子在便利店门口，带上手机"); h.sync(); h.service.float(list()[0]); h.sync(); h.sync(); copyPicture(1200, 900); h.sync(); h.service.float(list()[0]); val f = wait("both") { h.settle(20); (field(h.service, "floats") as Floats?)?.takeIf { it.count == 2 } }
        for ((n, x) in open(f).withIndex()) { val (s, lp) = x; val r = s.parent as View; r.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY)); r.layout(0, 0, lp.width, lp.height); picture("show_float_$n", r) }; h.close()
    }
    /** A password must not be left lying around. */
    @Test fun neverPasswords() { ShadowSettings.setCanDrawOverlays(true); val h = Harness(); val c = ClipData.newPlainText("p", "hunter2"); c.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }; cm.setPrimaryClip(c); h.sync(); val x = list().single(); h.service.float(x); h.service.between(x); h.service.edit(x); h.sync(); assertEquals(0, (field(h.service, "floats") as Floats?)?.count ?: 0); assertEquals(null, h.stage.board); assertEquals(null, shadowOf(h.service).nextStartedActivity); h.close() }
}
