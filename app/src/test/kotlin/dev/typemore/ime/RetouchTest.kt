package dev.typemore.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Means
import dev.typemore.ime.clip.Retouch
import dev.typemore.ime.settings.PictureBoard
import dev.typemore.ime.settings.PictureEditActivity
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ln

/** Editing pictures of the clipboard, and above all that what was covered stays covered. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class RetouchTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val cm get() = app.getSystemService(ClipboardManager::class.java)
    @Before fun fresh() { ClipStore::class.java.getDeclaredField("it").apply { isAccessible = true }.set(null, null) }

    // ---- what comes out

    /** Every pixel is another colour. */
    private fun chart(w: Int, h: Int) = Bitmap.createBitmap(IntArray(w * h) { (0xFF shl 24) or ((it % w) shl 16) or ((it / w) shl 8) or 77 }, w, h, Bitmap.Config.ARGB_8888)
    private fun same(what: String, r: Retouch, w: Int, h: Int, at: (Int, Int) -> Pair<Int, Int>) { val b = r.result(); assertEquals(what, w to h, b.width to b.height); for (y in 0 until h) for (x in 0 until w) { val (sx, sy) = at(x, y); if (b.getPixel(x, y) != r.base.getPixel(sx, sy)) throw AssertionError("$what at $x, $y") } }
    @Test fun turnedMirroredAndCut() {
        val r = Retouch(chart(30, 20)); same("as it was", r, 30, 20) { x, y -> x to y }; assertFalse(r.changed)
        r.turn(1); same("right", r, 20, 30) { x, y -> y to 19 - x }; r.turn(-1); assertFalse("back again", r.changed); r.turn(-1); same("left", r, 20, 30) { x, y -> 29 - y to x }; r.turn(1)
        r.mirror(false); same("left for right", r, 30, 20) { x, y -> 29 - x to y }; r.mirror(true); same("and top for bottom", r, 30, 20) { x, y -> 29 - x to 19 - y }; r.mirror(false); r.mirror(true); assertFalse(r.changed)
        // As it is seen, also when it was turned before.
        r.turn(1); r.mirror(false); same("turned, then left for right", r, 20, 30) { x, y -> y to x }; r.mirror(false); r.mirror(true); same("turned, then top for bottom", r, 20, 30) { x, y -> 29 - y to 19 - x }; r.mirror(true); r.turn(-1)
        r.crop(Rect(5, 3, 15, 10)); same("cut", r, 10, 7) { x, y -> x + 5 to y + 3 }; r.turn(1); same("cut and turned", r, 7, 10) { x, y -> y + 5 to 9 - x }
        r.undo(); r.undo(); assertFalse(r.changed); r.redo(); same("redone", r, 10, 7) { x, y -> x + 5 to y + 3 }; r.turn(2); assertFalse("another way from here", r.redoable); while (r.undoable) r.undo(); assertFalse(r.changed); r.undo(); assertTrue(r.redoable)
    }
    @Test fun drawnAndCovered() {
        val r = Retouch(chart(200, 160)); r.cover(RectF(40f, 40f, 120f, 100f), 1f).let(r::add); r.pen(0xFFFF0000.toInt(), 6f).let { it.path.moveTo(10f, 130f); it.path.lineTo(190f, 130f); r.add(it) }; val b = r.result(); var kept = 0
        for (y in 0 until 160) for (x in 0 until 200) { val p = b.getPixel(x, y); assertEquals("nothing shines through", 255, p ushr 24); val inside = x in 40 until 120 && y in 40 until 100; if (inside && p == r.base.getPixel(x, y)) kept++; if (!inside && y !in 126..134) assertEquals("$x, $y", r.base.getPixel(x, y), p) }; assertTrue("$kept pixels are still there", kept < 5)
        assertEquals(0xFFFF0000.toInt(), b.getPixel(100, 130)); assertTrue("the brush too", Retouch(chart(200, 160)).let { q -> q.add(q.brush(40f, 1f).also { it.path.moveTo(50f, 80f); it.path.lineTo(150f, 80f) }); val c = q.result(); (50..150).count { c.getPixel(it, 90) == q.base.getPixel(it, 90) } < 3 })
        // Never the same twice, and what could be seen through before cannot any more.
        fun once() = Retouch(chart(200, 160)).let { q -> q.add(q.cover(RectF(0f, 0f, 200f, 160f), 1f)); q.result() }
        assertFalse(once().sameAs(once()))
        val clear = Retouch(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)); clear.add(clear.cover(RectF(0f, 0f, 50f, 100f), 1f)); clear.result().let { assertEquals(255, it.getPixel(20, 50) ushr 24); assertEquals(0, it.getPixel(80, 50)) }
    }

    // ---- what can be found out from it

    private fun page(digit: Int, size: Float) = Bitmap.createBitmap(1080, 700, Bitmap.Config.ARGB_8888).also { b -> val c = Canvas(b); c.drawColor(-1); c.drawText("$digit", 540f, 350f + size * .36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; textAlign = Paint.Align.CENTER; color = 0xFF000000.toInt() }) }
    /** Somebody who knows font, size, place and how it is done, and has tried all ten digits hundreds of times. How often they name the right one: a tenth is guessing. */
    private fun guessed(size: Float, cell: Float, see: (Bitmap, Float) -> () -> IntArray, train: Int = 500, test: Int = 150): Float {
        val views = (0..9).map { see(page(it, size), cell) }; val mean = ArrayList<DoubleArray>(); val spread = ArrayList<DoubleArray>()
        for (v in views) { val l = List(train) { v() }; val n = l[0].size; val m = DoubleArray(n) { i -> l.sumOf { it[i].toDouble() } / train }; mean += m; spread += DoubleArray(n) { i -> l.sumOf { (it[i] - m[i]) * (it[i] - m[i]) } / train + .3 } }
        var right = 0; for ((d, v) in views.withIndex()) repeat(test) { val x = v(); if ((0..9).maxByOrNull { k -> -x.indices.sumOf { i -> (x[i] - mean[k][i]).let { e -> e * e } / spread[k][i] + ln(spread[k][i]) } } == d) right++ }
        return right / (10f * test)
    }
    private val grey = { p: Int -> (p shr 16 and 255) + (p shr 8 and 255) + (p and 255) }; private val n = 9
    private val ours = { b: Bitmap, cell: Float -> val m = Means(b); val f = { m.veil(540 - n * cell / 2, 350 - n * cell / 2, cell, n, n).let { a -> IntArray(a.size) { grey(a[it]) } } }; f }
    private val ordinary = { b: Bitmap, cell: Float -> val a = IntArray(n * n) { i -> val x = (540 + (i % n - n / 2f) * cell).toInt(); val y = (350 + (i / n - n / 2f) * cell).toInt(); val k = cell.toInt(); val px = IntArray(k * k); b.getPixels(px, 0, k, x, y, k, k); px.sumOf { grey(it) } / px.size }; val f = { a }; f }
    @Test fun nobodyCanTell() {
        assertTrue("an ordinary mosaic gives it away", guessed(48f, 54f, ordinary, 20, 5) >= .8f)
        val told = listOf(Triple("as it is", 48f, 54f), Triple("as weak as it gets", 48f, 43f), Triple("large letters, a brush that covers them", 200f, 90f)).map { (what, size, cell) -> what to guessed(size, cell, ours) }; println("guessed: $told"); for ((what, g) in told) assertTrue("$what: $g", g < .2f)
    }

    // ---- with fingers

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun <T : Any> wait(what: String, f: () -> T?): T { val end = System.nanoTime() + 10_000_000_000; while (true) { f()?.let { return it }; check(System.nanoTime() < end) { "timed out: $what" }; Thread.sleep(5); idle() } }
    private fun list(): List<Clip> { var r: List<Clip>? = null; ClipStore.get(app).list("") { r = it }; return wait("the list") { r } }
    private fun field(o: Any, n: String): Any? = o.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(o)
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun copy(b: Bitmap, mime: String = "image/png", how: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG) { val o = ByteArrayOutputStream(); b.compress(how, 100, o); val u = Uri.parse("content://other.app/${System.nanoTime()}"); shadowOf(app.contentResolver).registerInputStreamSupplier(u) { ByteArrayInputStream(o.toByteArray()) }; cm.setPrimaryClip(ClipData(ClipDescription("c", arrayOf(mime)), ClipData.Item(u))) }
    /** A made-up conversation. */
    private fun talk(w: Int = 1080, h: Int = 1700) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> val c = Canvas(b); c.drawColor(0xFFEDEEF2.toInt()); val p = Paint(Paint.ANTI_ALIAS_FLAG); val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 46f; color = 0xFF1B1B1F.toInt() }
        p.color = -1; c.drawRect(0f, 0f, w.toFloat(), 150f, p); t.textSize = 52f; c.drawText("快递群", 60f, 95f, t); t.textSize = 46f; var y = 210f
        for ((mine, lines) in listOf(false to listOf("你好，麻烦留一下收件信息"), true to listOf("收件人：林小满", "电话：138 0000 1234", "地址：青石路 88 号 3 栋 502"), false to listOf("收到，今天下午寄出"), true to listOf("谢谢！取件码发我就行"), false to listOf("取件码 8-3-2046"))) { val bw = lines.maxOf { t.measureText(it) } + 80; val bh = 76f * lines.size + 44; val x = if (mine) w - 40 - bw else 40f; p.color = if (mine) 0xFFA9E879.toInt() else -1; c.drawRoundRect(x, y, x + bw, y + bh, 28f, 28f, p); for ((i, s) in lines.withIndex()) c.drawText(s, x + 40, y + 76 + 76 * i, t); y += bh + 50 } }
    private fun open(id: Long): PictureEditActivity { val a = Robolectric.buildActivity(PictureEditActivity::class.java, Intent(app, PictureEditActivity::class.java).putExtra(PictureEditActivity.ID, id)).setup().get(); wait("the picture") { field(a, "board") }; wait("its place") { if ((field(a, "board") as View).width > 0) true else null }; return a }
    private fun PictureEditActivity.board() = field(this, "board") as PictureBoard
    private fun PictureEditActivity.work() = field(this, "work") as Retouch
    private fun PictureEditActivity.press(s: String) { val v = all(window.decorView).firstOrNull { it.hasOnClickListeners() && it.isEnabled && (it.contentDescription?.toString() == s || (all(it).any { x -> x is TextView && x.text.toString() == s })) && it.isShown }; (v ?: error("no $s")).performClick(); idle() }
    private fun touch(v: View, a: Int, vararg at: Pair<Float, Float>) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, at.size, Array(at.size) { i -> MotionEvent.PointerProperties().apply { id = i } }, Array(at.size) { i -> MotionEvent.PointerCoords().apply { x = at[i].first; y = at[i].second; pressure = 1f; size = 1f } }, 0, 0, 1f, 1f, 0, 0, 0, 0); v.dispatchTouchEvent(e); e.recycle() }
    private fun drag(v: View, vararg at: Pair<Float, Float>) { touch(v, MotionEvent.ACTION_DOWN, at[0]); for (i in 1 until at.size) for (k in 1..8) touch(v, MotionEvent.ACTION_MOVE, at[i - 1].first + (at[i].first - at[i - 1].first) * k / 8 to at[i - 1].second + (at[i].second - at[i - 1].second) * k / 8); touch(v, MotionEvent.ACTION_UP, at.last()); idle() }
    /** Where a point of the picture is on the board. */
    private fun PictureBoard.spot(x: Float, y: Float): Pair<Float, Float> { val p = floatArrayOf(x, y); (field(this, "view") as android.graphics.Matrix).mapPoints(p); return p[0] to p[1] }
    private fun shot(a: PictureEditActivity, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; idle(); val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); java.io.File(dir).mkdirs(); java.io.File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun Harness.sync() { list(); settle(20) }

    @Test fun fromTheClipboardAndBack() {
        val h = Harness(); copy(talk()); h.sync(); val was = list().single(); h.service.edit(was); val i = shadowOf(h.service).nextStartedActivity; assertEquals(PictureEditActivity::class.java.name, i.component!!.className); val a = open(i.getLongExtra(PictureEditActivity.ID, 0)); val b = a.board()
        assertFalse("nothing to save yet", all(a.window.decorView).first { it is TextView && it.text.toString() == "保存" }.isEnabled); shot(a, "pic_open")
        // Cut off the title by its edge, then a corner.
        val top = b.spot(540f, 0f); drag(b, top, top.first to b.spot(0f, 160f).second); val c = a.work().now.crop; assertEquals(160f, c.top.toFloat(), 4f); assertEquals(Rect(0, c.top, 1080, 1700), c); val corner = b.spot(1080f, 1700f); drag(b, corner, b.spot(1000f, 1500f)); assertEquals(1000f, a.work().now.crop.right.toFloat(), 4f); assertEquals(1500f, a.work().now.crop.bottom.toFloat(), 4f); shot(a, "pic_crop"); a.press("撤销"); assertEquals(c, a.work().now.crop); a.press("重做")
        a.press("打码"); a.press("选区"); drag(b, b.spot(548f, 405f), b.spot(810f, 478f)); assertEquals(1, a.work().now.marks.size); shot(a, "pic_area"); a.press("画笔"); drag(b, b.spot(590f, 518f), b.spot(900f, 522f)); assertEquals(2, a.work().now.marks.size); shot(a, "pic_brush")
        a.press("记号笔"); a.press("蓝色"); drag(b, b.spot(60f, 1180f), b.spot(250f, 1195f), b.spot(480f, 1175f)); assertEquals(3, a.work().now.marks.size); shot(a, "pic_pen"); val want = a.work().result()
        a.press("保存"); wait("the end") { if (a.isFinishing) true else null }; h.sync(); val l = list(); assertEquals("the one from before is still there", 2, l.size); assertEquals(was.id, l[1].id); val new = l[0]; assertEquals(want.width to want.height, new.w to new.h); assertEquals("image/png", new.mime)
        assertTrue("just as it was shown", BitmapFactory.decodeFile(java.io.File(app.filesDir, "clips/${new.file}").path, BitmapFactory.Options().apply { inPremultiplied = true }).sameAs(want) || app.contentResolver.openInputStream(new.uri())!!.use { BitmapFactory.decodeStream(it) }.let { d -> (0 until want.height step 7).all { y -> (0 until want.width step 7).all { x -> d.getPixel(x, y) == want.getPixel(x, y) } } })
        assertEquals("not the one from before", new.uri(), cm.primaryClip!!.getItemAt(0).uri); h.focus(EditText(app)); h.sync(); assertTrue("offered right away", h.stage.strip.offering); h.shot("pic_offer"); h.close()
    }
    @Test fun twoFingers() {
        val h = Harness(); copy(talk()); h.sync(); val a = open(list().single().id); val b = a.board(); a.press("打码"); val m = b.width / 2f; val y = b.height / 2f; val under = FloatArray(2).also { it[0] = m; it[1] = y; (field(b, "back") as android.graphics.Matrix).mapPoints(it) }
        touch(b, MotionEvent.ACTION_DOWN, m - 50 to y); touch(b, MotionEvent.ACTION_MOVE, m - 60 to y); val second = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT); touch(b, second, m - 60 to y, m + 60 to y); touch(b, MotionEvent.ACTION_MOVE, m - 240 to y, m + 240 to y)
        assertEquals("four times as large", 4f, field(b, "zoom") as Float, .01f); val (x2, y2) = b.spot(under[0], under[1]); assertEquals("what is between them stays there", m, x2, 2f); assertEquals(y, y2, 2f); shot(a, "pic_zoom")
        touch(b, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), m - 240 to y, m + 240 to y); touch(b, MotionEvent.ACTION_MOVE, m - 100 to y + 90); touch(b, MotionEvent.ACTION_UP, m - 100 to y + 90); assertEquals("that was no stroke", 0, a.work().now.marks.size); assertFalse(a.work().undoable)
        // Finer on a picture made larger.
        fun width(f: () -> Unit): Float { f(); return a.work().now.marks.last().let { (field(it, "paint") as Paint).strokeWidth } }
        val near = width { drag(b, m to y, m + 80 to y) }; b.place(); val far = width { drag(b, m to y, m + 80 to y) }; assertEquals(4f, far / near, .01f); h.close()
    }
    /** A frame that is dragged past the picture, or turned inside out, stays a frame. */
    @Test fun framePulledTooFar() { val h = Harness(); copy(talk()); h.sync(); val a = open(list().single().id); val b = a.board(); val r = a.work(); drag(b, b.spot(0f, 0f), 5000f to 9000f); r.now.crop.let { assertTrue("$it", it.width() > 20 && it.height() > 20 && it.right == 1080 && it.bottom == 1700) }; val small = r.now.crop; drag(b, b.spot(small.exactCenterX(), small.exactCenterY()), -5000f to -5000f); assertTrue("moved by its corner or its middle", r.whole.contains(r.now.crop) && !r.now.crop.isEmpty)
        a.press("向右旋转"); drag(b, b.spot(r.now.crop.left.toFloat(), r.now.crop.top.toFloat()), -5000f to -5000f); assertTrue(r.whole.contains(r.now.crop)); h.close() }
    /** Photos stay JPEG, without what the camera wrote about where it was; a tiny picture can be edited as well. */
    @Test fun photosAndTinyOnes() {
        val h = Harness(); copy(chart(400, 300), "image/jpeg", Bitmap.CompressFormat.JPEG); h.sync(); val a = open(list().single().id); a.press("左右镜像"); a.press("保存"); wait("the end") { if (a.isFinishing) true else null }; h.sync(); assertEquals("image/jpeg", list()[0].mime); assertTrue(list()[0].file!!.endsWith(".jpg")); assertEquals("image/jpeg", app.contentResolver.getType(list()[0].uri()))
        copy(chart(3, 2)); h.sync(); val t = open(list()[0].id); val b = t.board(); t.press("打码"); drag(b, b.width / 2f to b.height / 2f, b.width / 2f + 30 to b.height / 2f); t.press("剪裁"); drag(b, b.spot(0f, 0f), b.spot(2f, 1f)); t.press("保存"); wait("the end") { if (t.isFinishing) true else null }; h.sync(); assertEquals(4, list().size); h.close()
    }
    /** What was done survives the system turning dark, and is not thrown away without a question. */
    @Test fun nothingGetsLost() {
        val h = Harness(); copy(talk()); h.sync(); val c = Robolectric.buildActivity(PictureEditActivity::class.java, Intent(app, PictureEditActivity::class.java).putExtra(PictureEditActivity.ID, list().single().id)).setup(); wait("the picture") { field(c.get(), "board") }; c.get().press("向左旋转"); c.recreate(); idle(); val a = c.get(); assertEquals(3, a.work().now.turn); shot(a, "pic_turned")
        a.press("取消"); assertFalse("asks first", a.isFinishing); val d = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog; d.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick(); idle(); a.press("撤销"); a.press("取消"); assertTrue("nothing to lose", a.isFinishing); h.close()
    }
    @Test fun unfoldedAndDark() { RuntimeEnvironment.setQualifiers(INNER.replace("land-", "land-night-")); val h = Harness(); copy(talk()); h.sync(); val a = open(list().single().id); val b = a.board(); a.press("打码"); drag(b, b.spot(590f, 518f), b.spot(900f, 522f)); shot(a, "pic_inner_dark"); b.trying = true; shot(a, "pic_trying"); h.close() }
}
