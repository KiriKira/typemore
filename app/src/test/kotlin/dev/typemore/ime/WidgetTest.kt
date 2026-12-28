package dev.typemore.ime

import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.ui.ClipPanel
import dev.typemore.ime.ui.Pad
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What fills the empty side of a one-handed keyboard: digits, the clipboard and a touchpad. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class WidgetTest {
    private val inner = Posture.INNER_LAND
    @org.junit.Before fun clean() = Arranges.forget()
    private fun Harness.has(c: Int) = stage.arrange!!.placed(stage.screen).firstOrNull { it.key.code == c }
    /** Until the clipboard has done what it was asked for. */
    private fun Harness.io() { val l = java.util.concurrent.CountDownLatch(1); (ClipStore::class.java.getDeclaredField("io").apply { isAccessible = true }.get(ClipStore.get(app)) as android.os.Handler).post { l.countDown() }; l.await(); settle() }
    /** Puts one in the place of the digits. */
    private fun Harness.swap(c: Int) { val a = stage.arrange!!; Arranges.put(inner, Mode.RIGHT, a.copy(extras = a.keys(stage.screen).filter { !it.key.wide } + a.keys(stage.screen).first { it.key.wide }.let { dev.typemore.ime.layout.Extra(Key(c), it.x, it.y, it.w, it.h) })); settle(50) }

    @Test fun digitsAtFirst() {
        for (m in listOf(Mode.RIGHT, Mode.LEFT)) { val h = Harness { setMode(inner, m) }; assertNotNull(h.has(K.PAD_NUM)); h.shot("widget_num_$m"); val seven = h.keys.geometry!!.cells.first { it.extra && it.key.text == "7" }; assertEquals("at the other edge", m == Mode.RIGHT, seven.x < h.stage.width / 2)
            for (d in "2026.") h.tap(h.keys.geometry!!.cells.first { it.extra && it.key.text == "$d" }); h.settle(); assertEquals("2026.", h.text); h.tap(h.keys.geometry!!.cells.last { it.key.code == K.DEL }); h.settle(); assertEquals("2026", h.text)
            h.type("nihao "); assertEquals("2026", h.text.take(4)); assertTrue(h.text, h.text.endsWith("你好")); h.close() }
    }
    /** Who arranged it before keeps what is there. */
    @Test fun nothingNewWhereArranged() { val h = Harness { setMode(inner, Mode.RIGHT); val s = dev.typemore.ime.layout.Screen(Mode.RIGHT, 840f, 4f, true, 545f); Arranges.forget(); Arranges.put(inner, Mode.RIGHT, Arranges.default(inner, s, 0f).copy(row = 50f, extras = null)) }; assertNull(h.has(K.PAD_NUM)); assertNotNull(h.has(K.HAND)); h.close() }

    @Test fun clipboard() {
        val h = Harness { setMode(inner, Mode.RIGHT) }; val store = ClipStore.get(h.app); h.swap(K.PAD_CLIP); store.copyText("第一条"); store.copyText("https://example.com"); repeat(4) { h.io(); h.settle(80) }
        val v = h.stage.widget(K.PAD_CLIP) as ClipPanel; h.shot("widget_clip"); assertTrue(v.right < h.stage.width / 2); fun touch(x: Float, y: Float, hold: Long = 0) { val t = android.os.SystemClock.uptimeMillis(); for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val e = MotionEvent.obtain(t, t, a, x, y, 0); v.dispatchTouchEvent(e); e.recycle(); if (a == MotionEvent.ACTION_DOWN) h.settle(hold) }; h.settle(200); h.io(); h.settle(200) }
        touch(v.width * .2f, 60f); repeat(3) { h.io(); h.settle(50) }; assertEquals("https://example.com", h.text); assertNull("the keys stay", h.stage.panel); touch(v.width * .2f, 60f, 700); h.shot("widget_clip_held"); touch(v.width * .97f, v.height - 40f); h.shot("widget_clip_done")
        h.service.onTool(dev.typemore.ime.ui.StripView.Tool.EMOJI); h.settle(300); assertNull(h.stage.widget(K.PAD_CLIP)); h.service.closePanel(); h.settle(300); assertNotNull(h.stage.widget(K.PAD_CLIP)); h.stage.hushed = true; assertNull(h.stage.widget(K.PAD_CLIP)); h.stage.hushed = false
        h.service.onKey(Key(K.HAND), "", 0); h.settle(600); assertTrue(h.stage.widget(K.PAD_CLIP)!!.left > h.stage.width / 2); h.service.onKey(Key(K.FULL), "", 0); h.settle(600); assertNull(h.stage.widget(K.PAD_CLIP)); h.close()
    }
    @Test fun touchpad() {
        val h = Harness { setMode(inner, Mode.RIGHT) }; h.swap(K.PAD_TOUCH); h.page("一二三四五六七八九十", 5, 2000); h.shot("widget_touch"); val p = h.stage.widget(K.PAD_TOUCH) as Pad
        fun tap(x: Float, y: Float) { for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); p.dispatchTouchEvent(e); e.recycle() }; h.settle(700) }
        tap(p.width * .1f, p.height / 2f); assertEquals(4, h.edit.selectionStart); tap(p.width - 10f, 10f); assertNotNull("no button to close it", h.stage.widget(K.PAD_TOUCH)); assertNull(h.stage.pad); h.close()
    }

    /** The buttons go where there is room for all of them, and the strip above belongs to the candidates. */
    @Test @Config(qualifiers = OUTER) fun toolbar() {
        val h = Harness { setMode(Posture.OUTER_PORT, Mode.RIGHT) }; h.shot("rail"); val r = h.stage.rail!!; assertTrue(r.right <= h.stage.width - h.stage.strip.width + 1); val free = h.stage.arrange!!.placed(h.stage.screen).map { it.area }
        for (a in free) assertTrue("under a key", r.bottom <= h.stage.keyboard.top + dp(a.t) + 1); fun tap(i: Int, hold: Long = 0) { for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, r.width * (.25f + .5f * (i % 2)), r.height * (i / 2 + .5f) / 3, 0); r.dispatchTouchEvent(e); e.recycle(); if (a == MotionEvent.ACTION_DOWN) h.settle(hold) }; h.settle(300) }
        tap(0); assertTrue(h.stage.panel is dev.typemore.ime.ui.EmojiPanel); h.shot("rail_emoji"); tap(0); assertNull(h.stage.panel); h.stripTap(h.stage.strip.width * .2f); assertNull("nothing there", h.stage.panel); h.type("nihao "); h.shot("rail_typed"); h.stripTap(20f); assertEquals("the first one again", 1, h.stage.strip.let { if (it.railed) 1 else 0 })
        tap(1, 600); assertTrue(h.stage.panel is dev.typemore.ime.ui.ToolPanel); h.service.closePanel(); h.settle(300); ui(h, dev.typemore.ime.ui.StripView.Tool.entries.filter { it != dev.typemore.ime.ui.StripView.Tool.HIDE }.take(8)); h.shot("rail_8"); assertNotNull(h.stage.rail)
        h.tap(h.code(K.HAND)); h.settle(700); assertTrue(h.stage.rail!!.left >= h.stage.strip.width - 1); assertEquals(1f, h.stage.rail!!.alpha, 0f); h.service.adjust(); h.settle(50); assertNull(h.stage.rail); h.service.adjusted(); h.settle(50); assertNotNull(h.stage.rail); Prefs.rail = false; h.settle(50); assertNull(h.stage.rail); h.shot("rail_off"); Prefs.rail = true; h.tap(h.code(K.FULL)); h.settle(700); assertNull(h.stage.rail); h.close()
    }
    private fun ui(h: Harness, l: List<dev.typemore.ime.ui.StripView.Tool>) { dev.typemore.ime.ui.StripView.Tool.chosen = l; h.settle(50) }

    /** Moved and pulled like a key, but never smaller than it can be used at. */
    @Test fun sizes() {
        val s = dev.typemore.ime.layout.Screen(Mode.RIGHT, 840f, 4f, true, 545f); val a = Arranges.default(inner, s, 0f); val p = a.placed(s).first { it.key.wide }; val z = a.zones(s)[1]
        val small = a.resize(p.area, p.area.l + 20f, p.area.t + 20f, z, s, emptyList(), Arrange.least(p.key))!!; assertEquals(Arrange.WIDGET, small.w, 0f); assertEquals(Arrange.WIDGET, small.h, 0f)
        val back = Arrange.fromJson(org.json.JSONObject(a.toJson().toString())); assertEquals(a.placed(s).map { it.area }, back.placed(s).map { it.area }); assertTrue(back.keys(s).any { it.key.code == K.PAD_NUM })
        val o = dev.typemore.ime.layout.Screen(Mode.RIGHT, 411f, 4f, true, 550f); assertTrue(Arranges.default(Posture.OUTER_PORT, o, 0f).keys(o).none { it.key.wide })
        val low = dev.typemore.ime.layout.Screen(Mode.RIGHT, 500f, 4f, true, 545f); assertTrue("no room, but not lost", a.placed(low).none { it.key.wide } && a.keys(low).any { it.key.wide })
    }
}
