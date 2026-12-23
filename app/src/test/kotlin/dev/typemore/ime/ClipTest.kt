package dev.typemore.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.PersistableBundle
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
    private fun list(s: ClipStore): List<Clip> { var r: List<Clip>? = null; s.list("") { r = it }; val end = System.nanoTime() + 8_000_000_000; while (r == null) { check(System.nanoTime() < end); Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }; return r!! }
    private fun full(s: ClipStore, id: Long): Clip { var r: Clip? = null; s.full(id) { r = it }; val end = System.nanoTime() + 8_000_000_000; while (r == null) { check(System.nanoTime() < end); Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }; return r!! }

    @Test fun everything() {
        val h = Harness(); val s = ClipStore.get(app)
        cm.setPrimaryClip(ClipData.newPlainText("a", "第一条")); h.settle(); cm.setPrimaryClip(ClipData.newHtmlText("b", "bold text", "<b>bold</b> text")); h.settle()
        val bmp = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3377CC.toInt()) }; val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(); val u = Uri.parse("content://other.app/pic.png")
        shadowOf(app.contentResolver).registerInputStreamSupplier(u) { ByteArrayInputStream(png) }; cm.setPrimaryClip(ClipData(ClipDescription("c", arrayOf("image/png")), ClipData.Item(u))); h.settle(); cm.setPrimaryClip(ClipData.newPlainText("a", "第一条")); h.settle()
        val secret = ClipData.newPlainText("p", "hunter2"); secret.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }; cm.setPrimaryClip(secret); h.settle()
        val l = list(s); assertEquals("same text is not stored twice, secrets not at all: ${l.map { it.text }}", 3, l.size); assertEquals("第一条", l[0].text); assertTrue(l[1].image); assertEquals(320, l[1].w); assertNotNull(l[2].html); assertEquals("<b>bold</b> text", full(s, l[2].id).html)
        app.contentResolver.openInputStream(l[1].uri()).use { assertTrue("the stored picture is readable through the provider", it!!.readBytes().size > 50) }
        h.service.onTool(StripView.Tool.CLIP); h.settle(400); list(s); h.shot("clipboard"); list(s); h.shot("clipboard")
        h.service.paste(l[0], true); list(s); h.settle(); assertEquals("第一条", h.text)
        s.pin(l[2].id, true); s.clearUnpinned(); assertEquals(listOf("bold text"), list(s).map { it.text }); h.close()
        // A new process sees the same history.
        fresh(); val again = list(ClipStore.get(app)); assertEquals(1, again.size); assertTrue(again[0].pinned)
    }
    @Test fun turnedOff() { val h = Harness { clip = false }; cm.setPrimaryClip(ClipData.newPlainText("a", "x")); h.settle(); assertEquals(0, list(ClipStore.get(app)).size); h.close() }
    @Test fun suggestion() { val h = Harness(); cm.setPrimaryClip(ClipData.newPlainText("a", "秋葉原駅 電気街口")); h.settle(); list(ClipStore.get(app)); h.settle(300); assertTrue(h.stage.strip.prompting); h.shot("clip_suggest"); h.stripTap(100f); list(ClipStore.get(app)); h.settle(50); assertEquals("秋葉原駅 電気街口", h.text); h.close() }
}
