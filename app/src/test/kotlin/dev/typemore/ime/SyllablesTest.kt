package dev.typemore.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Region
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.ime.Snap
import dev.typemore.ime.layout.K
import dev.typemore.ime.ui.Spelling
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The syllables above the keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = OUTER)
class SyllablesTest {
    private val Harness.snap get() = StripView::class.java.getDeclaredField("snap").apply { isAccessible = true }.get(stage.strip) as Snap
    private fun Harness.first() = snap.cands[0]
    private val Harness.tab get() = stage.spelling
    private val Harness.seen get() = tab.visibility == View.VISIBLE
    private fun Harness.region() = Region().also { stage.insets(IntArray(1), it) }
    private fun Harness.drawn(): Bitmap { settle(600); return Bitmap.createBitmap(stage.width, stage.height, Bitmap.Config.ARGB_8888).also { stage.draw(Canvas(it)) } }
    private fun Harness.space() = IntArray(1).also { stage.insets(it, Region()) }[0]
    /** Touches piece [i], through the window; where it is, the view itself tells. */
    private fun Harness.point(i: Int) {
        val f = Spelling::class.java.getDeclaredMethod("pieceAt", Float::class.java).apply { isAccessible = true }; val at = generateSequence(0f) { it + 2f }.takeWhile { it < tab.width }.filter { f.invoke(tab, it) == i }.toList(); assertTrue("piece $i is in sight", at.isNotEmpty())
        val p = IntArray(2); val o = IntArray(2); tab.getLocationInWindow(p); stage.getLocationInWindow(o); val x = p[0] - o[0] + at[at.size / 2]; val y = p[1] - o[1] + tab.height / 2f; assertTrue("touches there are for the keyboard", region().contains(x.toInt(), y.toInt())); val t = SystemClock.uptimeMillis(); for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val e = MotionEvent.obtain(t, t, a, x, y, 0); stage.dispatchTouchEvent(e); e.recycle() }; settle(30)
    }

    @Test fun offUnlessWanted() { val h = Harness(); val r = h.region().bounds; h.type("jintianwenshang"); assertFalse(h.seen); assertEquals(r, h.region().bounds); h.shot("syllables_off", 50); h.close() }
    @Test fun nothingMovesForIt() {
        val plain = Harness(); plain.type("jintian"); val was = plain.drawn(); plain.close(); val h = Harness { pinyinLine = true }; val top = h.space(); assertFalse(h.seen); h.type("jintian"); val now = h.drawn(); assertTrue(h.seen); assertEquals("the app keeps its place", top, h.space())
        assertEquals("right above the keyboard", h.stage.strip.top, h.tab.bottom); for (r in top until was.height step 3) for (x in 0 until was.width step 3) assertEquals("$x $r", was.getPixel(x, r), now.getPixel(x, r)); h.type(" "); assertFalse("gone with the pinyin", h.seen); assertEquals(top, h.region().bounds.top); h.close()
    }
    @Test fun oneIsTypedAnew() {
        val h = Harness { pinyinLine = true }; h.type("jintianwenshangchifan"); assertEquals(listOf("jin", "tian", "wen", "shang", "chi", "fan"), h.snap.line.toList()); h.shot("syllables", 50)
        h.point(2); assertTrue(h.snap.anew); h.shot("syllables_picked", 50); h.type("w"); h.shot("syllables_begun", 50); h.type("an"); assertEquals("今天晚上吃饭", h.first()); assertEquals("jin'tian'wan'shang'chi'fan", h.text)
        h.tap(h.code(K.DEL)); h.settle(); assertEquals("jin'tian'wa'shang'chi'fan", h.text); h.type("n"); h.point(6); assertEquals(-1, h.snap.place); h.type("ma"); assertEquals("jin'tian'wan'shang'chi'fan'ma", h.text); h.type(" "); assertEquals("今天晚上吃饭吗", h.text); h.close()
    }
    @Test fun whatWasChosen() {
        val h = Harness { pinyinLine = true }; h.type("womenjintianwanshang"); h.ctl.select(h.snap.cands.indexOf("我们")); h.settle(30); assertEquals(listOf("我", "们", "jin", "tian", "wan", "shang"), h.snap.line.toList()); assertEquals(2, h.snap.chosen); h.shot("syllables_chosen", 50)
        h.point(0); assertEquals(0, h.snap.chosen); assertEquals("wo'men'jin'tian'wan'shang", h.text); h.type("ni"); assertEquals("你们今天晚上", h.first()); h.close()
    }
    @Test fun longerThanTheStrip() { val h = Harness { pinyinLine = true }; h.type("womenmingtianshangwuyiqiquxiaoxuexiaokanshuranhouzaichifan"); h.shot("syllables_long", 50); assertTrue(h.tab.width <= h.stage.strip.width); h.point(h.snap.line.size - 1); h.type("ma"); assertEquals("ma", h.snap.line.last()); h.close() }
    @Test @Config(qualifiers = INNER) fun aboveTheLeftHalf() { val h = Harness { pinyinLine = true }; h.type("jintianwenshang"); h.shot("syllables_split", 50); h.point(2); h.type("wan"); assertEquals("今天晚上", h.first()); h.close() }
    @Test fun withTheOtherHand() { val h = Harness { pinyinLine = true; setMode(Posture.OUTER_PORT, Mode.RIGHT) }; h.type("jintianwenshang"); h.shot("syllables_right", 50); h.point(2); h.type("wan"); assertEquals("今天晚上", h.first()); h.close() }
    @Test @Config(qualifiers = INNER) fun floating() { val h = Harness { pinyinLine = true; setMode(Posture.INNER_LAND, Mode.FLOAT) }; h.type("jintianwenshang"); h.shot("syllables_float", 50); h.point(2); h.type("wan"); assertEquals("今天晚上", h.first()); h.close() }
    @Test fun aboveTheTranslation() { val h = Harness { pinyinLine = true }; h.stage.showTranslate(true); h.settle(600); h.type("jintianwenshang"); h.shot("syllables_translate", 50); h.point(2); h.type("wan"); assertEquals("今天晚上", h.first()); h.close() }
    @Test fun otherKeyboards() { val h = Harness { scheme = 5; pinyinLine = true }; h.type("54684269367426"); h.shot("syllables_t9", 50); h.close() }
}
