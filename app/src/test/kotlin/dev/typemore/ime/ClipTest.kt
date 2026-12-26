package dev.typemore.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.PersistableBundle
import android.text.InputType
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.ui.StripView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class ClipTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val cm get() = app.getSystemService(ClipboardManager::class.java)
    @Before fun fresh() { ClipStore::class.java.getDeclaredField("it").apply { isAccessible = true }.set(null, null) }
    @org.junit.After fun clock() { ClipStore.skew = 0 }
    private fun list(s: ClipStore): List<Clip> { var r: List<Clip>? = null; s.list("") { r = it }; val end = System.nanoTime() + 8_000_000_000; while (r == null) { check(System.nanoTime() < end); Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }; return r!! }
    private fun full(s: ClipStore, id: Long): Clip { var r: Clip? = null; s.full(id) { r = it }; val end = System.nanoTime() + 8_000_000_000; while (r == null) { check(System.nanoTime() < end); Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }; return r!! }

    /** Many at once, faster than the clock ticks. */
    @Test fun orderWithinOneMoment() {
        val h = Harness(); val s = ClipStore.get(app); for (round in 0 until 5) { val c = ClipData.newPlainText("a", "$round-0"); for (i in 1 until 20) c.addItem(ClipData.Item("$round-$i")); cm.setPrimaryClip(c); h.settle() }
        assertEquals((4 downTo 0).flatMap { r -> (19 downTo 0).map { "$r-$it" } }, list(s).map { it.text }); h.close()
    }
    @Test fun everything() {
        val h = Harness(); val s = ClipStore.get(app)
        cm.setPrimaryClip(ClipData.newPlainText("a", "第一条")); h.settle(); cm.setPrimaryClip(ClipData.newHtmlText("b", "bold text", "<b>bold</b> text")); h.settle()
        val bmp = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3377CC.toInt()) }; val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(); val u = Uri.parse("content://other.app/pic.png")
        shadowOf(app.contentResolver).registerInputStreamSupplier(u) { ByteArrayInputStream(png) }; cm.setPrimaryClip(ClipData(ClipDescription("c", arrayOf("image/png")), ClipData.Item(u))); h.settle(); cm.setPrimaryClip(ClipData.newPlainText("a", "第一条")); h.settle()
        val secret = ClipData.newPlainText("p", "hunter2"); secret.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }; cm.setPrimaryClip(secret); h.settle()
        val all = list(s); assertEquals("same text is not stored twice: ${all.map { it.text }}", 4, all.size); assertTrue(all[0].secret); val l = all.drop(1); assertEquals("第一条", l[0].text); assertTrue(l[1].image); assertEquals(320, l[1].w); assertNotNull(l[2].html); assertEquals("<b>bold</b> text", full(s, l[2].id).html)
        app.contentResolver.openInputStream(l[1].uri()).use { assertTrue("the stored picture is readable through the provider", it!!.readBytes().size > 50) }
        h.service.onTool(StripView.Tool.CLIP); h.settle(400); list(s); h.shot("clipboard"); list(s); h.shot("clipboard")
        h.service.paste(l[0], true); list(s); h.settle(); assertEquals("第一条", h.text)
        s.pin(l[2].id, true); s.clearUnpinned(); assertEquals(listOf("bold text"), list(s).map { it.text }); h.close()
        // A new process sees the same history.
        fresh(); val again = list(ClipStore.get(app)); assertEquals(1, again.size); assertTrue(again[0].pinned)
    }
    /** A field on a web page, which notes what it is asked to do. */
    private inner class Web : android.widget.EditText(app) { val asked = java.util.Collections.synchronizedList(ArrayList<Int>()); init { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }; override fun onTextContextMenuItem(id: Int): Boolean { asked?.add(id); return true } }
    private fun copy(label: String, text: String) { val c = ClipData.newPlainText(label, text); ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(c.description, ClipStore.now()); cm.setPrimaryClip(c) }
    /** Web pages get several lines pasted, as if by the system's own menu, and everything else typed. */
    @Test fun linesOnWebPages() {
        val h = Harness(); val s = ClipStore.get(app); val code = "while (true) {\n    a();\n}"; val paste = listOf(android.R.id.paste)
        copy("code", code); h.sync(); h.takeOffer(); assertEquals("typed into an app", code, h.text)
        val web = Web(); h.focus(web); later(1); copy("code", code); h.sync(); h.takeOffer(); assertEquals(paste, web.asked.toList()); assertEquals("", h.text); assertEquals("left as the app copied it", "code", cm.primaryClipDescription!!.label)
        val line = Web(); h.focus(line); later(1); copy("line", "one line"); h.sync(); h.takeOffer(); assertEquals(0, line.asked.size); assertEquals("one line", h.text)
        // From further back in the history, and as plain text on request.
        val old = list(s).first { it.text == code }; val again = Web(); h.focus(again); h.service.paste(old, false); h.sync(); h.sync(); assertEquals(paste, again.asked.toList()); assertEquals("typemore-clip", cm.primaryClipDescription!!.label); assertEquals(code, cm.primaryClip!!.getItemAt(0).text.toString())
        val plain = Web(); h.focus(plain); h.service.paste(old, true); h.sync(); h.sync(); assertEquals(0, plain.asked.size); assertEquals(code, h.text); h.close()
    }
    /** A part of a line out of a list is only that: no bullet comes along. A whole line and several are a list, without empty lines. */
    @Test fun piecesOfAList() {
        val h = Harness(); val s = ClipStore.get(app); val bullet = android.text.style.BulletSpan::class.java
        fun paste(c: ClipData): android.text.Spanned { ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(c.description, ClipStore.now()); val e = android.widget.EditText(app); h.focus(e); later(1); cm.setPrimaryClip(c); h.sync(); h.takeOffer(); return e.text }
        fun html(text: String, html: String) = paste(ClipData.newHtmlText("a", text, html))
        fun count(t: android.text.Spanned, k: Class<*>) = t.getSpans(0, t.length, k).size
        fun nested(x: String) = "<ol start=\"2\"><li><ul>\n<li data-x=\"a>b\"><p>$x</p></li>\n</ul></li></ol>"
        val a = html("号", nested("号")); assertEquals("号", a.toString()); assertEquals(0, count(a, bullet))
        // As a text view copies it, with its marks on the text itself.
        val marked = android.text.SpannableString("号"); for (x in listOf(android.text.style.BulletSpan(), android.text.style.BulletSpan(), android.text.style.ForegroundColorSpan(0xFF112233.toInt()))) marked.setSpan(x, 0, 1, 0)
        val b = paste(ClipData.newPlainText("b", marked)); assertEquals("号", b.toString()); assertEquals(0, count(b, bullet))
        // What the characters themselves look like stays.
        val c = html("大雪极易延误", "<ul><li>大雪<b>极易</b>延误</li></ul>"); assertEquals("大雪极易延误", c.toString()); assertEquals(0, count(c, bullet)); assertEquals(1, count(c, android.text.style.StyleSpan::class.java))
        // A whole line has one bullet, however deep in the list it was.
        val whole = html("避免占座。", nested("避免占座。")); assertEquals("避免占座。", whole.toString()); assertEquals(1, count(whole, bullet))
        val several = html("一\n二", "<ul><li>一</li><li>二</li></ul>"); assertEquals("一\n二", several.toString()); assertEquals(2, count(several, bullet))
        val deep = html("一\n二\n三", "<ul><li>一<ul><li>二</li></ul></li><li>三</li></ul>"); assertEquals("一\n二\n三", deep.toString()); assertEquals(3, count(deep, bullet))
        val paragraphs = html("一\n\n二", "<p>一</p><p>二</p>"); assertEquals("一\n\n二", paragraphs.toString())
        // From the history too, which still has all of it. A web page gets it as it was.
        val old = list(s).first { it.text == "避免占座。" }; val e = android.widget.EditText(app); h.focus(e); h.service.paste(old, false); h.sync(); h.sync(); assertEquals("避免占座。", h.text); assertEquals(1, count(e.text, bullet))
        val web = Web(); h.focus(web); h.service.paste(old, false); h.sync(); h.sync(); assertEquals(listOf(android.R.id.paste), web.asked.toList()); assertEquals(nested("避免占座。"), cm.primaryClip!!.getItemAt(0).htmlText); h.close()
    }
    @Test fun wholeOrNot() {
        fun piece(text: String, html: String) = Clip(1, text, html, null, null, 0, false, 0, 0).piece().let { it.text to it.html }
        fun stays(text: String, html: String) = assertEquals(text to html, piece(text, html))
        assertEquals("a b" to null, piece("a b", "<meta charset='utf-8'><html><body><!--StartFragment--><p dir=\"ltr\">a b</p><!--EndFragment--></body></html>"))
        assertEquals("a" to null, piece("a\n\n", "<UL><LI>a</LI></UL>")); stays("a\n", "<b>a</b>")
        assertEquals("a" to "<span style=\"color:red\">a</span>", piece("a", "<ul><li><span style=\"color:red\">a</span></li></ul>"))
        stays("a();", "<pre><code>a();</code></pre>"); stays("a", "<a href=\"https://x.y/<p>\">a</a>"); stays("a\nb", "<p>a</p><p>b</p>")
        // Complete, as far as one can tell.
        for (x in listOf("到站。", "Done.", "（避免占座。）", "如下：", "真的？\n")) stays(x, "<ul><li>$x</li></ul>"); for (x in listOf("到站", "（到站）", "。站", "”")) assertEquals(x to null, piece(x, "<ul><li>$x</li></ul>"))
        // Chromium leaves the list out itself if it was only a part, but not the heading.
        val style = "style=\"orphans: 2; -webkit-text-stroke-width: 0px;\""; stays("到站", "<ul $style><li>到站</li></ul>"); assertEquals("标题" to null, piece("标题", "<h2 $style>标题</h2>"))
    }
    /** Firefox only types what an input method pastes, and does not say that its fields are on a web page. */
    @Test fun pasteInFirefox() {
        fun installed(name: String, service: String) = shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply { packageName = name; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = name }; services = arrayOf(android.content.pm.ServiceInfo().apply { packageName = name; this.name = service }) })
        installed("a.fork.of.firefox", "org.mozilla.gecko.media.MediaManager"); installed("some.app", "some.app.Service"); val v = listOf(android.view.KeyEvent.KEYCODE_V)
        val h = Harness(); val s = ClipStore.get(app); val code = "while (true) {\n    a();\n}"; fun go(name: String) { h.info.packageName = name; h.sent.clear(); h.focus(android.widget.EditText(app)) }
        go("a.fork.of.firefox"); copy("code", code); h.sync(); h.takeOffer(); assertEquals(v, h.sent.toList()); assertEquals("", h.text); assertEquals("code", cm.primaryClipDescription!!.label)
        go("a.fork.of.firefox"); h.service.onKey(dev.typemore.ime.layout.Key(dev.typemore.ime.layout.K.PASTE), "", 0); h.settle(); assertEquals("the paste key too", v, h.sent.toList())
        go("a.fork.of.firefox"); h.service.paste(list(s).first(), true); h.sync(); h.sync(); assertEquals(0, h.sent.size); assertEquals(code, h.text)
        go("some.app"); h.service.paste(list(s).first(), false); h.sync(); h.sync(); assertEquals(0, h.sent.size); assertEquals(code, h.text); h.close()
    }
    @Test fun turnedOff() { val h = Harness { clip = false }; cm.setPrimaryClip(ClipData.newPlainText("a", "x")); h.settle(); assertEquals(0, list(ClipStore.get(app)).size); h.close() }
    @Test fun suggestion() { val h = Harness(); cm.setPrimaryClip(ClipData.newPlainText("a", "秋葉原駅 電気街口")); h.settle(); list(ClipStore.get(app)); h.settle(300); assertTrue(h.stage.strip.prompting); h.shot("clip_suggest"); h.stripTap(h.stage.strip.width * .45f); list(ClipStore.get(app)); h.settle(50); assertEquals("秋葉原駅 電気街口", h.text); assertTrue(!h.stage.strip.prompting); h.close() }

    private fun png(c: Int): ByteArray = ByteArrayOutputStream().also { o -> val b = Bitmap.createBitmap(320, 640, Bitmap.Config.ARGB_8888); val v = android.graphics.Canvas(b); v.drawColor(c); v.drawRect(0f, 0f, 320f, 90f, android.graphics.Paint().apply { color = 0xFF223344.toInt() }); b.compress(Bitmap.CompressFormat.PNG, 100, o) }.toByteArray()
    private fun copySecret(t: String) { val c = ClipData.newPlainText("p", t); c.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }; cm.setPrimaryClip(c) }
    private fun Harness.sync() { list(ClipStore.get(app)); settle(20) }
    private fun Harness.offer() = (StripView::class.java.getDeclaredField("prompt").apply { isAccessible = true }.get(stage.strip) as? StripView.Offer)?.text
    /** For what takes several steps on the clipboard's own thread. */
    private fun Harness.until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { check(System.nanoTime() < end) { "timed out: $what" }; Thread.sleep(5); settle(20) } }
    private fun Harness.takeOffer() { stripTap(stage.strip.width / 2f); sync(); sync() }
    private fun later(minutes: Long) { ClipStore.skew += minutes * 60_000; shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(minutes)) }
    private val files get() = java.io.File(app.filesDir, "clips").list()!!.toList()

    /** Dots everywhere, the real thing where it is pasted, and nothing on disk. */
    @Test fun passwords() {
        val h = Harness(); val s = ClipStore.get(app); copySecret("hunter2 correct horse"); h.sync(); assertEquals("••••••••••", h.offer()); h.shot("clip_password")
        h.service.onTool(StripView.Tool.CLIP); h.sync(); h.shot("clip_password_panel"); assertEquals("the list already shows it", null, h.offer()); val c = list(s).single(); assertTrue(c.secret); assertEquals("nothing that draws a list gets to know it", "", c.text); h.service.closePanel(); h.focus(android.widget.EditText(app)); h.sync()
        h.takeOffer(); assertEquals("hunter2 correct horse", h.text); assertEquals(null, h.offer())
        var found: List<Clip>? = null; s.list("hunter") { found = it }; h.sync(); assertEquals(0, found!!.size); app.dataDir.walk().filter { it.isFile && it.length() < 50_000_000 }.forEach { assertTrue("in $it", !String(it.readBytes(), Charsets.ISO_8859_1).contains("hunter2")) }
        later(9); assertEquals(1, list(s).size); later(2); assertEquals("ten minutes are over", 0, list(s).size)
        // Not wanted at all.
        Prefs.clipSensitive = false; copySecret("again"); h.sync(); assertEquals(0, list(s).size); assertEquals(null, h.offer()); h.close()
    }
    /** After the user name comes the password: an offer waits while the keyboard is away, hides for typing, and comes back in the next field. */
    @Test fun copiedWhileHidden() {
        val h = Harness(); h.service.onFinishInputView(true); h.settle(); copySecret("s3cret"); h.sync(); assertEquals(null, h.offer())
        val name = android.widget.EditText(app); h.focus(name); h.sync(); assertEquals("••••••••••", h.offer()); h.type("me"); h.settle(60); assertEquals(null, h.offer()); h.service.onKey(dev.typemore.ime.layout.Key(dev.typemore.ime.layout.K.ENTER), "", 0); h.settle()
        val pass = android.widget.EditText(app); h.focus(pass); h.sync(); assertEquals("••••••••••", h.offer()); h.takeOffer(); assertEquals("s3cret", h.text)
        h.focus(android.widget.EditText(app)); h.sync(); assertEquals("pasted once is enough", null, h.offer())
        // Waved away; and too old.
        cm.setPrimaryClip(ClipData.newPlainText("a", "x")); h.sync(); assertEquals("x", h.offer()); h.stripTap(h.stage.strip.width - 20f); h.focus(android.widget.EditText(app)); h.sync(); assertEquals(null, h.offer())
        h.service.onFinishInputView(true); cm.setPrimaryClip(ClipData.newPlainText("a", "y")); h.sync(); later(6); h.focus(android.widget.EditText(app)); h.sync(); assertEquals(null, h.offer()); h.close()
    }
    /** The app was not running when something was copied. */
    @Test fun copiedWhileGone() { val c = ClipData.newPlainText("a", "早一点复制的"); cm.setPrimaryClip(c); ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(cm.primaryClipDescription, System.currentTimeMillis() - 60_000); val h = Harness(); h.until("the offer") { h.offer() == "早一点复制的" }; h.focus(android.widget.EditText(app)); h.sync(); assertEquals(1, list(ClipStore.get(app)).size); h.close() }
    @Test fun offerAboveOneHalf() {
        RuntimeEnvironment.setQualifiers(INNER); val h = Harness { setMode(Posture.INNER_PORT, Mode.SPLIT); setMode(Posture.INNER_LAND, Mode.SPLIT) }; cm.setPrimaryClip(ClipData.newPlainText("a", "展开的时候也要按得到，所以只放在左半边，长的话截断")); h.sync(); h.shot("clip_split"); h.stripTap(h.stage.strip.width / 2f); h.sync(); assertEquals("nothing in the middle", "", h.text); h.stripTap(h.stage.strip.width * .2f); h.sync(); h.sync(); assertTrue(h.text.startsWith("展开的时候")); h.close()
    }
    /** Above both halves, or in the middle of one row. */
    @Test fun offerForEitherThumb() {
        RuntimeEnvironment.setQualifiers(INNER); val h = Harness { setMode(Posture.INNER_PORT, Mode.SPLIT); setMode(Posture.INNER_LAND, Mode.SPLIT); twinClip = true }; val w = h.stage.strip.width
        cm.setPrimaryClip(ClipData.newPlainText("a", "两边都能点")); h.sync(); h.shot("clip_twin"); h.stripTap(w / 2f); h.sync(); assertEquals("nothing in the middle", "", h.text); h.stripTap(w * .8f); h.sync(); h.sync(); assertEquals("两边都能点", h.text); assertEquals(null, h.offer())
        later(1); cm.setPrimaryClip(ClipData.newPlainText("a", "左边")); h.sync(); h.stripTap(w * .2f); h.sync(); h.sync(); assertEquals("两边都能点左边", h.text)
        Prefs.splitBar = false; later(1); cm.setPrimaryClip(ClipData.newPlainText("a", "中间")); h.sync(); h.shot("clip_whole"); h.stripTap(w / 2f); h.sync(); h.sync(); assertEquals("两边都能点左边中间", h.text); h.close()
    }
    /** A secret must not reach a translation service, however it is pasted. */
    @Test fun passwordsAreNotTranslated() {
        val h = Harness { trAutoClip = true }; copySecret("hunter2"); h.sync(); assertEquals("••••••••••", h.offer()); assertEquals("no panel with a translation", null, h.stage.panel)
        h.service.onTool(StripView.Tool.TRANSLATE); h.settle(50); val on = h.service.javaClass.getDeclaredField("translating").apply { isAccessible = true }; assertEquals(true, on.get(h.service)); h.service.paste(list(ClipStore.get(app)).single(), false); h.sync(); h.sync(); assertEquals(false, on.get(h.service)); assertEquals("hunter2", h.text); h.close()
    }
    @Test fun lockScreen() { val h = Harness(); shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true); cm.setPrimaryClip(ClipData.newPlainText("a", "private")); h.sync(); assertEquals(null, h.offer()); h.service.onTool(StripView.Tool.CLIP); h.sync(); assertEquals(null, h.stage.panel); h.close() }

    /** Stands in for the system's picture library. */
    class Library : android.content.ContentProvider() {
        class Pic(val id: Long, val sec: Long, val path: String, val name: String)
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): android.database.Cursor = android.database.MatrixCursor(p).apply { asked++; for (x in pics.filter { it.sec >= a!![0].toLong() }) addRow(arrayOf(x.id, x.sec, "image/png", x.path, x.name)) }
        override fun getType(u: Uri) = "image/png"; override fun insert(u: Uri, v: android.content.ContentValues?) = null; override fun delete(u: Uri, s: String?, a: Array<String>?) = 0; override fun update(u: Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        companion object { val pics = ArrayList<Pic>(); var asked = 0 }
    }
    private fun take(id: Long, path: String, name: String, color: Int) { val all = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI; val u = android.content.ContentUris.withAppendedId(all, id); val b = png(color); shadowOf(app.contentResolver).registerInputStreamSupplier(u) { ByteArrayInputStream(b) }; Library.pics += Library.Pic(id, ClipStore.now() / 1000, path, name); app.contentResolver.notifyChange(all, null) }
    @Test fun screenshots() {
        Library.pics.clear(); Library.asked = 0; org.robolectric.Robolectric.setupContentProvider(Library::class.java, "media"); later(1); Prefs.init(app); Prefs.sp.edit().clear().commit(); take(1, "DCIM/Screenshots/", "Screenshot_old.png", 0xFF000000.toInt()); later(1)
        val h = Harness(); val s = ClipStore.get(app); h.settle(400); h.sync(); assertEquals("nothing is read without the permission", 0, Library.asked)
        h.service.onTool(StripView.Tool.CLIP); h.sync(); h.shot("clip_hint"); h.service.closePanel()
        shadowOf(app).grantPermissions(dev.typemore.ime.clip.Shots.permission); s.watch(); h.until("a look") { Library.asked > 0 }; h.sync(); assertEquals("not those from before", 0, list(s).size)
        later(1); val n2 = Library.asked; take(2, "DCIM/Camera/", "PXL_2026.jpg", 0xFF00FF00.toInt()); h.until("a look") { Library.asked > n2 }; h.sync(); assertEquals("only screenshots", 0, list(s).size)
        take(3, "Pictures/Screenshots/", "Screenshot_20261224.png", 0xFFF0C48A.toInt()); h.until("the offer") { h.offer() == "屏幕截图" }; h.sync(); h.sync(); val c = list(s).single(); assertEquals("屏幕截图", c.text); assertTrue(c.image); assertEquals("屏幕截图", h.offer()); h.shot("clip_screenshot")
        copySecret("x"); take(4, "DCIM/截屏/", "a.png", 0xFF8899EE.toInt()); h.until("both") { list(s).size == 3 }; h.service.onTool(StripView.Tool.CLIP); h.sync(); h.sync(); h.shot("clip_screenshot_panel"); h.sync(); h.shot("clip_screenshot_panel"); val l = list(s); assertEquals(3, l.size); assertEquals(2, files.size)
        // A pinned one stays, the others go with their files, also after a restart in between.
        s.pin(l.first { it.image }.id, true); h.close(); fresh(); val again = ClipStore.get(app); again.listen(); list(again); assertEquals("what is only in memory is gone, pictures are not", 2, list(again).size); later(11); assertEquals(1, list(again).size); assertEquals(1, files.size); again.unlisten()
        // Turned off.
        Prefs.clipShots = false; val n = Library.asked; val g = Harness { clipShots = false }; take(5, "DCIM/Screenshots/", "Screenshot_5.png", 1); g.settle(400); g.sync(); assertEquals(n, Library.asked); g.close()
    }
    /** An app that was given a picture may still be reading it. */
    @Test fun picturesInUse() {
        val h = Harness(); val s = ClipStore.get(app); val u = Uri.parse("content://other.app/a.png"); val b = png(0xFF3377CC.toInt()); shadowOf(app.contentResolver).registerInputStreamSupplier(u) { ByteArrayInputStream(b) }; cm.setPrimaryClip(ClipData(ClipDescription("c", arrayOf("image/png")), ClipData.Item(u))); h.sync(); val c = list(s).single(); assertEquals("图片", c.name)
        later(8); h.service.paste(c, false); h.sync(); h.sync(); later(3); assertEquals(0, list(s).size); assertEquals("still there for the other app", 1, files.size); later(11); list(s); assertEquals(0, files.size); h.close()
    }
}
