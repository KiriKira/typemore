package dev.typemore.ime

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Looper
import android.os.PersistableBundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import dev.typemore.ime.R.string as S
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.code.Codes
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.settings.ClipEditActivity
import dev.typemore.ime.settings.PictureEditActivity
import dev.typemore.ime.settings.TranslateActivity
import dev.typemore.ime.ui.Act
import dev.typemore.ime.ui.Bar
import dev.typemore.ime.ui.ClipPanel
import dev.typemore.ime.ui.ResultPanel
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.dp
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
import org.robolectric.shadows.ShadowSettings
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** The keyboard and what belongs to it in every language that the app speaks. Most of it is drawn, so it is read off the canvas. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class KeyboardWordsTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val cm get() = app.getSystemService(ClipboardManager::class.java)
    @Before fun fresh() { ClipStore::class.java.getDeclaredField("it").apply { isAccessible = true }.set(null, null) }

    /** Remembers every text that is drawn on it. */
    private class Reader(b: Bitmap) : Canvas(b) {
        val said = LinkedHashSet<String>()
        override fun drawText(t: String, x: Float, y: Float, p: Paint) { said += t; super.drawText(t, x, y, p) }
        override fun drawText(t: String, a: Int, b: Int, x: Float, y: Float, p: Paint) { said += t.substring(a, b); super.drawText(t, a, b, x, y, p) }
        override fun drawText(t: CharSequence, a: Int, b: Int, x: Float, y: Float, p: Paint) { said += t.substring(a, b); super.drawText(t, a, b, x, y, p) }
        override fun drawTextRun(t: CharArray, i: Int, n: Int, ci: Int, cn: Int, x: Float, y: Float, rtl: Boolean, p: Paint) { said += String(t, i, n); super.drawTextRun(t, i, n, ci, cn, x, y, rtl, p) }
        override fun drawTextRun(t: CharSequence, a: Int, b: Int, ca: Int, cb: Int, x: Float, y: Float, rtl: Boolean, p: Paint) { said += t.substring(a, b); super.drawTextRun(t, a, b, ca, cb, x, y, rtl, p) }
    }
    private fun read(v: View): Set<String> { val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); return Reader(b).also(v::draw).said }
    private fun field(o: Any, n: String): Any? = o.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(o)
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun <T : Any> wait(what: String, f: () -> T?): T { val end = System.nanoTime() + 10_000_000_000; while (true) { f()?.let { return it }; check(System.nanoTime() < end) { "timed out: $what" }; Thread.sleep(5); idle() } }
    private fun tap(v: View, x: Float, y: Float) { for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); v.dispatchTouchEvent(e); e.recycle() }; idle() }
    private fun Harness.sync() { val l = java.util.concurrent.CountDownLatch(1); (field(ClipStore.get(app), "io") as android.os.Handler).post { l.countDown() }; check(l.await(10, java.util.concurrent.TimeUnit.SECONDS)); settle() }
    private fun shot(a: Activity, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    private class Page(val name: String, val said: Set<String>)
    @Suppress("UNCHECKED_CAST") private fun walk(tag: String, split: Boolean): List<Page> {
        fresh(); ShadowSettings.setCanDrawOverlays(false); val out = ArrayList<Page>()
        val h = Harness { langs = 1 shl Lang.EN; lang = Lang.EN; if (split) { setMode(Posture.INNER_PORT, Mode.SPLIT); setMode(Posture.INNER_LAND, Mode.SPLIT); pad = true } }
        fun bar(v: View) = field(v, "bar") as Bar
        fun labels(b: Bar) = (field(b, "list") as List<Act>).map { it.label }
        fun note(name: String, more: List<String> = emptyList()) { h.settle(300); out += Page(name, read(h.stage) + more); h.shot("kb_${tag}_$name", 0) }
        fun press(v: View, icon: Int) { val b = bar(v); val i = (field(b, "list") as List<Act>).indexOfFirst { it.icon == icon }; tap(b, ((field(b, "ls") as FloatArray)[i] + (field(b, "rs") as FloatArray)[i]) / 2, b.height / 2f); h.settle(50) }

        h.service.onTool(StripView.Tool.MODES); note("modes"); h.service.closePanel(); h.service.onTools(); note("tools"); h.service.closePanel()
        Prefs.order = listOf(Lang.EN, Lang.ZH); Prefs.langs = 3; h.settle(); h.service.onTool(StripView.Tool.MODES); note("modes_zh"); h.service.javaClass.getDeclaredMethod("openSchemes").apply { isAccessible = true }.invoke(h.service); note("schemes"); h.service.closePanel(); Prefs.langs = 1 shl Lang.EN; h.settle()
        h.service.onCandHold(0, "hello"); note("forget"); h.stage.strip.prompt(null)
        h.stage.strip.divide(0, "hello", listOf("hel", "lo")); note("divide"); h.stripTap(h.stage.strip.width - 20f)
        Codes.forget(); Prefs.codesAlso = "org.example.mail"; Codes.read(app, "org.example.mail", android.app.Notification.Builder(app, "c").setContentText("Your code is 483920").build()); Codes.worker.submit {}.get(); note("code"); h.stage.strip.prompt(null); Codes.forget()
        if (split) { h.keys.let { k -> repeat(2) { h.touch(MotionEvent.ACTION_DOWN, k.width / 2f, k.geometry!!.rowH * 1.4f); h.touch(MotionEvent.ACTION_UP, k.width / 2f, k.geometry!!.rowH * 1.4f); h.settle(60) } }; h.settle(400); out += Page("pad", read(h.stage)); h.shot("kb_${tag}_pad", 0); h.stage.dropPad(); h.settle(400) }

        // The clipboard, with one of each kind in it.
        Prefs.clipSensitive = true; Prefs.clipImages = true; Prefs.clipShots = true; Prefs.shotsHint = true
        h.service.onTool(StripView.Tool.CLIP); h.sync(); note("clip_empty"); h.service.closePanel()
        cm.setPrimaryClip(ClipData.newHtmlText("b", "Meet at ten", "<b>Meet</b> at ten")); h.sync()
        val o = ByteArrayOutputStream(); Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF6E9E75.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, o); val u = Uri.parse("content://other.app/p.png"); shadowOf(app.contentResolver).registerInputStreamSupplier(u) { ByteArrayInputStream(o.toByteArray()) }; cm.setPrimaryClip(ClipData(ClipDescription("c", arrayOf("image/png")), ClipData.Item(u))); h.sync()
        cm.setPrimaryClip(ClipData.newPlainText("p", "hunter2").apply { description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } }); h.sync()
        cm.setPrimaryClip(ClipData.newPlainText("l", "https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=abcdefgh")); h.sync()
        h.service.onTool(StripView.Tool.CLIP); h.sync(); h.settle(300); var p: View = h.stage.panel as ClipPanel; note("clip", labels(bar(p)))
        press(p, R.drawable.ic_delete); note("clip_clear", labels(bar(p))); press(p, R.drawable.ic_close); Prefs.shotsHint = false; h.service.closePanel(); h.service.onTool(StripView.Tool.CLIP); h.sync(); h.settle(300)
        val g = field(p, "grid") as View; val cols = maxOf(2, g.width / dp(190)); val at = (0 until 4).first { i -> (field(p, "clips") as List<dev.typemore.ime.clip.Clip>)[i].html != null }
        val gx = g.width / cols * (at % cols + .5f); val gy = dp(40f) + at / cols * dp(92f); val t = android.os.SystemClock.uptimeMillis(); g.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, gx, gy, 0)); h.settle(500); g.dispatchTouchEvent(MotionEvent.obtain(t, t + 500, MotionEvent.ACTION_UP, gx, gy, 0)); h.settle(50); note("clip_menu", labels(bar(p)))
        val chosen = field(p, "chosen") as dev.typemore.ime.clip.Clip; val picture = (field(p, "clips") as List<dev.typemore.ime.clip.Clip>).first { it.image }; press(p, R.drawable.ic_picture_in_picture_alt); note("float"); h.stage.strip.prompt(null); h.service.closePanel()

        // Translating: what was copied, and what is typed.
        for (status in listOf(200, 401)) FakeLlm(status).use { s -> Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); h.service.translate(chosen); p = wait("the panel") { h.stage.panel as? ResultPanel }; if (status == 200) note("translating", labels(bar(p)))
            wait("an answer") { h.settle(20); if (status == 200 && (field(p, "result") as String).isNotEmpty() || field(p, "failed") == true) true else null }; if (status == 200) { tap(field(p, "route") as View, dp(60f), dp(22f)); note("from"); tap(field(p, "route") as View, dp(60f), dp(22f)) }; note("translated_$status"); h.service.closePanel() }
        h.service.onTool(StripView.Tool.TRANSLATE); note("typing"); h.service.onTool(StripView.Tool.TRANSLATE); h.settle(50)

        // Arranging the keys, with everything that is said while a finger is down.
        h.service.adjust(); h.settle(50); note("adjust"); val a = h.stage.adjust!!; val hint = a.javaClass.getDeclaredField("hint").apply { isAccessible = true }
        fun drag(x: Float, y: Float, dx: Float, dy: Float, name: String) { val now = android.os.SystemClock.uptimeMillis(); fun send(w: Int, x: Float, y: Float) = a.dispatchTouchEvent(MotionEvent.obtain(now, now, w, x, y, 0))
            send(MotionEvent.ACTION_DOWN, x, y); send(MotionEvent.ACTION_MOVE, x + dx / 2, y + dy / 2); send(MotionEvent.ACTION_MOVE, x + dx, y + dy); idle(); out += Page(name, read(h.stage) + field(a, "value") as String); send(MotionEvent.ACTION_CANCEL, x, y); h.settle(50) }
        for ((i, grip) in (a.javaClass.getDeclaredMethod("grips").apply { isAccessible = true }.invoke(a) as List<Any>).withIndex()) { fun n(m: String) = grip.javaClass.getMethod(m).apply { isAccessible = true }.invoke(grip) as Float
            drag(n("getX"), n("getY"), dp(12f), dp(12f), "grip$i") }
        for (m in listOf("corner")) (a.javaClass.getDeclaredMethod(m).apply { isAccessible = true }.invoke(a) as Pair<Float, Float>).let { (x, y) -> drag(x, y, dp(-9f), dp(-9f), m) }
        h.cell("h").let { c -> drag(h.stage.keysX + c.x, h.stage.keysY + c.y, 0f, dp(-30f), "carry") }
        for (id in listOf(S.arr_blocked, S.arr_full, S.arr_short, S.arr_wrong, S.arr_flat, S.arr_not_here, S.arr_let_go, S.arr_hold)) { hint.set(a, str(id)); a.invalidate(); out += Page("hint", read(h.stage)) }
        hint.set(a, str(S.arr_wrong)); a.invalidate(); h.shot("kb_${tag}_hint", 0); hint.set(a, "")
        if (split) { a.javaClass.getDeclaredMethod("sweep", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, true); note("sweep"); a.javaClass.getDeclaredMethod("sweep", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, false) }
        else { a.javaClass.getDeclaredMethod("shape", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, Mode.LEFT); note("shape") }
        h.service.pickKey {}; note("picker"); h.service.closePanel(); h.service.adjusted(); h.settle(50)

        for ((c, i) in listOf(ClipEditActivity::class.java to Intent().putExtra(ClipEditActivity.ID, chosen.id), TranslateActivity::class.java to Intent(Intent.ACTION_PROCESS_TEXT).putExtra(Intent.EXTRA_PROCESS_TEXT, "Meet at ten"))) FakeLlm().use { s -> Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); val x = Robolectric.buildActivity(c, i).setup().get(); h.sync(); val v = x.window.decorView; wait("its size") { if (v.width > 0) true else null }; fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
            out += Page(c.simpleName, read(v) + all(v).mapNotNull { it.contentDescription?.toString() }); shot(x, "kb_${tag}_${c.simpleName}"); x.finish() }
        val x = Robolectric.buildActivity(PictureEditActivity::class.java, Intent().putExtra(PictureEditActivity.ID, picture.id)).setup().get(); wait("the picture") { field(x, "board") }; val v = x.window.decorView; fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        for (s in listOf(S.pic_crop, S.pic_pen, S.pic_veil)) { ((all(v).first { it is android.widget.TextView && it.text.toString() == str(s) }).parent as View).performClick(); h.sync(); out += Page("picture", read(v) + all(v).mapNotNull { it.contentDescription?.toString() }); shot(x, "kb_${tag}_picture_${app.resources.getResourceEntryName(s)}") }; x.finish()
        h.close(); return out
    }

    /** Nothing is left in Chinese, or in simplified characters, and nothing is too long for its place. */
    @Test fun keyboardInEveryLanguage() {
        val han = Regex("[\\u4e00-\\u9fff]"); val simple = Regex("[这们说设键词链贴备导选语规则页输应见无还单侧长时间显复网动读记录击译净钟图开关闭写约]")
        val own = listOf("简体中文", "繁體中文", "日本語", /* which characters are in use */ "简", "繁", "簡"); val wrong = LinkedHashSet<String>()
        for (q in listOf("en-rUS", "ja-rJP", "b+zh+Hant+TW", "zh-rCN")) for (split in listOf(false, true)) { RuntimeEnvironment.setQualifiers((if (split) INNER else OUTER).replace("zh-rCN", q)); val tag = (if ("Hant" in q) "hant" else q.take(2)) + if (split) "_split" else ""
            val whole = setOf(str(S.tr_busy), str(S.dicts_wait)); val pages = walk(tag, split); assertTrue(tag, pages.size > 20)
            for (p in pages) for (s in p.said) { var t = s; for (o in own) t = t.replace(o, ""); if (q == "en-rUS" && han.containsMatchIn(t) || q != "en-rUS" && q != "zh-rCN" && simple.containsMatchIn(t)) wrong += "$tag ${p.name}: $s"; if (s.endsWith("…") && s !in whole) wrong += "$tag ${p.name} is cut: $s" } }
        assertEquals("", wrong.joinToString("\n"))
    }
    /** The keys of traditional Chinese are written in it, also when its keyboard was chosen by hand. */
    @Test fun nineKeysInTraditional() {
        Prefs.init(app); Prefs.sp.edit().clear().commit(); fun says(lang: Int) = Layouts.main(app, lang, Posture.OUTER_PORT).rows.flatMap { it.keys }.filter { it.code == K.SEP || it.code == K.CLEAR }.map { it.label }
        Prefs.scheme = 5; assertEquals(listOf("分词", "重输"), says(Lang.ZH)); assertEquals(listOf("分詞", "重輸"), says(Lang.HANT))
        Prefs.setLayoutId(Form.NINE, false, "zh_t9"); assertEquals(listOf("分詞", "重輸"), says(Lang.HANT))
    }
}
