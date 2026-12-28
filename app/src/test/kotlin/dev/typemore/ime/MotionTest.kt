package dev.typemore.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.layout.K
import dev.typemore.ime.ui.Shy
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.Ticker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What moves from one state to the next: never for long, never in the way of a key, and not at all for whoever has switched animations off. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class MotionTest {
    private fun still(on: Boolean) = android.animation.ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, if (on) 0f else 1f)
    @org.junit.After fun again() { still(false) }
    private fun Harness.finger(a: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); stage.dispatchTouchEvent(e); e.recycle() }

    /** Keys and panel take turns, and are done in time. */
    @Test fun panels() { val h = Harness(); h.settle(300); h.service.onTool(StripView.Tool.EMOJI); val p = h.stage.panel!!; assertEquals("both are there at first", View.VISIBLE, h.keys.visibility); assertTrue(p.alpha < .5f && h.keys.alpha > .5f); h.settle(200); assertEquals(View.INVISIBLE, h.keys.visibility); assertEquals(1f, p.alpha, 0f); assertEquals(0f, p.translationY, 0f)
        h.service.closePanel(); assertEquals(View.VISIBLE, h.keys.visibility); assertTrue(h.keys.alpha < .5f)
        // A key that comes at once is typed, not lost in what is still fading out.
        val c = h.cell("h"); val y = h.stage.keyboard.top + c.y; h.finger(MotionEvent.ACTION_DOWN, c.x, y); h.finger(MotionEvent.ACTION_UP, c.x, y); h.settle(1); assertTrue("${h.cands()}", h.cands().isNotEmpty()); h.settle(180); assertEquals(1f, h.keys.alpha, 0f); assertNull(p.parent); h.close() }
    /** There and back again before either is done. */
    @Test fun changedMind() { val h = Harness(); h.settle(300); h.service.onTool(StripView.Tool.EMOJI); val p = h.stage.panel!!; h.settle(40); h.service.closePanel(); h.settle(20); h.service.onTool(StripView.Tool.EMOJI); assertSame(p, h.stage.panel); h.settle(200); assertEquals(1f, p.alpha, 0f); assertEquals(0f, p.translationZ, 0f); assertEquals(View.INVISIBLE, h.keys.visibility)
        h.service.onTool(StripView.Tool.CLIP); val q = h.stage.panel!!; assertTrue(p !== q); assertEquals("no keys in between", 0f, h.keys.alpha, 0f); h.settle(200); assertEquals(View.INVISIBLE, h.keys.visibility); assertNull(p.parent); h.service.closePanel(); h.settle(200); assertEquals(1f, h.keys.alpha, 0f); assertEquals(View.VISIBLE, h.keys.visibility); h.close() }
    @Test fun none() { val h = Harness(); h.settle(300); still(true); assertTrue(Ticker.still); h.service.onTool(StripView.Tool.EMOJI); assertEquals(1f, h.stage.panel!!.alpha, 0f); assertEquals(View.INVISIBLE, h.keys.visibility); h.service.closePanel(); assertEquals(1, (h.stage.keyboard.parent as android.view.ViewGroup).let { g -> (0 until g.childCount).count { g.getChildAt(it) is dev.typemore.ime.ui.EmojiPanel || g.getChildAt(it) === h.keys } }); assertEquals(1f, h.keys.alpha, 0f)
        h.tap(h.code(K.SYM)); h.settle(20); h.tap(h.code(K.ABC)); h.settle(20); h.type("nihao "); assertEquals("你好", h.text); assertEquals(3, Shy.step(android.os.SystemClock.uptimeMillis())); h.close() }
    /** Touches count for the new keys from the first moment. */
    @Test fun layers() { val h = Harness(); h.settle(300); h.tap(h.code(K.SYM)); h.shot("layer_half", 40); val c = h.keys.geometry!!.cells.first { it.key.text == "1" }; h.tap(c); h.settle(); assertEquals("1", h.text); h.settle(200); h.tap(h.code(K.ABC)); h.service.language(Lang.EN); h.settle(); h.tap(h.code(K.SHIFT)); h.shot("shift_half", 40); h.tap(h.cell("a")); h.settle(); assertTrue(h.text, h.text.endsWith("A")); h.close() }
    /** Space goes through the candidates one by one, and the mark goes along. */
    @Test fun mark() { val h = Harness { lang = Lang.JA; jaRomaji = true }; h.type("kanji"); h.settle(50); h.shot("mark_0"); h.type(" "); h.settle(20); h.type(" "); h.shot("mark_half", 30); h.settle(200); h.shot("mark_1"); val s = h.stage.strip; assertEquals(1f, s.javaClass.getDeclaredField("mark").apply { isAccessible = true }.getFloat(s), 0f); h.close() }

    private fun Harness.io() { val l = java.util.concurrent.CountDownLatch(1); (ClipStore::class.java.getDeclaredField("io").apply { isAccessible = true }.get(ClipStore.get(app)) as android.os.Handler).post { l.countDown() }; l.await(); settle() }
    private fun secret(h: Harness) { h.app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "hunter2").apply { description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } }); repeat(4) { h.io(); h.settle(50) } }
    @Test fun moe() { for (g in dev.typemore.ime.ui.Girls.entries) { val h = Harness { moe = true; girl = g.ordinal; shotsHint = false }; secret(h); assertTrue(h.stage.strip.offering); h.shot("moe_offer_${g.name}"); h.service.onTool(StripView.Tool.CLIP); repeat(4) { h.io(); h.settle(100) }; h.shot("moe_panel_${g.name}"); assertEquals("she stays like this", 3, Shy.step(android.os.SystemClock.uptimeMillis() - 5000)); assertEquals(0, Shy.step(android.os.SystemClock.uptimeMillis())); h.close() }
        val h = Harness { shotsHint = false }; assertFalse(Prefs.moe); secret(h); h.shot("moe_off"); h.close() }
}
