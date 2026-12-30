package dev.typemore.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.engine.Books
import dev.typemore.ime.settings.SettingsScreen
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
import java.io.ByteArrayOutputStream
import java.io.File

/** Importing and exporting word lists from the settings, with the keyboard running next to it. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class BooksTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun clean() { Prefs.init(app); Prefs.sp.edit().clear().commit(); File(app.filesDir, "books").deleteRecursively(); Books.read(); Books.watcher = null }
    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun shot(v: View, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun row(a: Activity, s: String): View { var r: View = texts(a.window.decorView).first { it.text.toString() == s }; while (!r.hasOnClickListeners()) r = r.parent as View; return r }
    private fun file(name: String, s: ByteArray): Uri { val u = Uri.parse("content://words/$name"); shadowOf(app.contentResolver).registerInputStreamSupplier(u) { s.inputStream() }; return u }
    private fun done() { val t = System.currentTimeMillis(); while (Books.busy != null) { check(System.currentTimeMillis() - t < 60_000) { "still ${Books.busy}" }; Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() } }
    private fun answer(a: Activity, i: Intent) { val r = shadowOf(a).nextStartedActivityForResult; shadowOf(a).receiveResult(r.intent, Activity.RESULT_OK, i) }
    private fun said(): Pair<String, String> { val d = shadowOf(ShadowAlertDialog.getLatestAlertDialog()); return d.title.toString() to d.message.toString() }

    /** A list somebody wrote for typing Chinese and getting Japanese, and the same list out again for somebody else. */
    @Test fun japaneseForChinese() {
        val h = Harness(); fun top(w: String): List<String> { h.type(w); h.settle(60); val c = h.cands(); for (i in w) h.tap(h.code(dev.typemore.ime.layout.K.DEL)); h.settle(30); return c }
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "words")).setup(); val a = c.get(); row(a, "从文件导入").performClick()
        answer(a, Intent().setData(file("jpop.txt", "# Typemore Japanese 1\n# title: 新艺人\nよるしかぜ\t夜行魂\t\nOddRei:\t\t\nドンキ\t唐吉诃德\tdonki\n？\t\t\n".toByteArray()))); done()
        assertEquals("jpop.txt\n打中文出日文的词库，3 个词，其中 1 个自带词库里已有。\n1 行无法识别，已跳过。", said().second); assertTrue(texts(a.window.decorView).any { it.text == "打中文出日文的词库 · 3 个词" }); shot(a.window.decorView, "settings_words_japanese")
        assertEquals(listOf("よるしかぜ", "夜行魂"), top("yexinghun").take(2)); assertEquals("OddRei:", top("oddrei")[0])
        row(a, "新艺人").performClick(); shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(0); val l = shadowOf(ShadowAlertDialog.getLatestAlertDialog()).items; shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(l.indexOfFirst { "打中文出日文" in it })
        val out = ByteArrayOutputStream(); val to = Uri.parse("content://words/jp"); shadowOf(app.contentResolver).registerOutputStream(to, out); answer(a, Intent().setData(to)); done(); assertEquals("# Typemore Japanese 1\nよるしかぜ\t夜行魂(ye xing hun)\tよるしかぜ\nOddRei:\t\toddrei\nドンキ\t唐吉诃德(tang ji he de)\tdonki\n", out.toString("UTF-8"))
        h.close(); c.pause().stop().destroy()
    }

    @Test fun importTypeExportDelete() {
        val h = Harness(); fun top(w: String): List<String> { h.type(w); h.settle(60); val c = h.cands(); for (i in w) h.tap(h.code(dev.typemore.ime.layout.K.DEL)); h.settle(30); return c }
        assertTrue("" + top("helanmeiluwutan"), "荷兰梅鹿雾滩" !in top("helanmeiluwutan"))
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "words")).setup(); val a = c.get(); shot(a.window.decorView, "settings_words_empty")
        row(a, "从文件导入").performClick(); val one = file("%E8%8D%B7%E5%85%B0.dict.yaml", "---\nname: helan\nversion: \"1\"\n...\n荷兰梅鹿雾滩\the lan mei lu wu tan\t5\n中国\tzhong guo\n".toByteArray()); val two = file("photo.jpg", byteArrayOf(-1, -40, -1, 0, 0, 0, 1, 2, 3, 0, 0))
        val three = file("user.txt", "# Rime user dictionary\n#@/db_name\tluna\nlan se de lu \t蓝色的鹿\tc=9 d=1 t=1\n".toByteArray()); val four = file("rime.dict.yaml", "---\nname: x\nimport_tables:\n  - cn_dicts/base\n...\n".toByteArray())
        val clip = ClipData.newRawUri("", one); for (u in listOf(two, three, four)) clip.addItem(ClipData.Item(u)); answer(a, Intent().apply { clipData = clip }); assertTrue(texts(a.window.decorView).any { it.text == "正在导入…" }); done()
        val (t, m) = said(); assertEquals("导入完成", t)
        assertEquals("荷兰.dict.yaml\nRime 词典，2 个词，其中 1 个自带词库里已有。\n\nphoto.jpg\n无法识别的格式。\n\nuser.txt\nRime 用户词典，1 个词和使用次数记入个人词。\n\nrime.dict.yaml\n这个词典只引用了其他文件：cn_dicts/base。请直接导入那些文件。\n\n加密或专用的备份文件（例如搜狗的 .bin）无法读取，请在原来的输入法里导出为文本，再导入。", m)
        assertTrue(texts(a.window.decorView).any { it.text == "Rime 词典 · 2 个词" }); shot(a.window.decorView, "settings_words"); assertEquals(null, Books.news)
        assertEquals("荷兰梅鹿雾滩", top("helanmeiluwutan")[0]); assertEquals("蓝色的鹿", top("lansedelu")[0])

        // What was typed goes out with its count, and comes back.
        h.type("helanmeiluwutan "); h.settle(60); row(a, "导出个人词").performClick(); shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(0); val ask = shadowOf(a).peekNextStartedActivityForResult().intent; assertEquals("文乃个人词.txt", ask.getStringExtra(Intent.EXTRA_TITLE))
        val out = ByteArrayOutputStream(); val to = Uri.parse("content://words/out"); shadowOf(app.contentResolver).registerOutputStream(to, out); answer(a, Intent().setData(to)); done(); assertEquals("导出完成", said().first)
        val s = out.toString("UTF-8"); assertTrue(s, s.startsWith("# Typemore words 1\n")); assertTrue(s, "zh\the lan mei lu wu tan\t荷兰梅鹿雾滩\t" in s && "zh\tlan se de lu\t蓝色的鹿\t9.00\n" in s)
        row(a, "全部导出").performClick(); shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(1); val rime = ByteArrayOutputStream(); assertEquals("文乃词库.dict.yaml", shadowOf(a).peekNextStartedActivityForResult().intent.getStringExtra(Intent.EXTRA_TITLE)); shadowOf(app.contentResolver).registerOutputStream(to, rime); answer(a, Intent().setData(to)); done(); assertTrue(rime.toString("UTF-8"), "中国\tzhong guo\t1\n" in rime.toString("UTF-8"))

        // Without its book a word that was used stays, one that was not goes.
        row(a, "helan").performClick(); shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(1); ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle(); done(); assertEquals(0, Books.list(app).size); assertTrue(texts(a.window.decorView).none { it.text == "已导入" }); assertEquals("荷兰梅鹿雾滩", top("helanmeiluwutan")[0])
        c.pause().stop().destroy(); h.close()
    }
    /** The settings were left while a long list was being read: the answer waits. */
    @Test fun leftAndReturned() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "words")).setup(); Books.import(app, listOf(file("a.txt", "琪露诺\n".toByteArray()))); c.pause(); done(); assertEquals("导入完成", Books.news!!.first); c.resume(); shadowOf(Looper.getMainLooper()).idle(); assertEquals("a.txt\n词表文本，1 个词，自带词库里都有。", said().second); assertEquals(null, Books.news); assertTrue(texts(c.get().window.decorView).any { it.text == "词表文本 · 1 个词" }); c.pause().stop().destroy()
    }
}
