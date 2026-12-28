package dev.typemore.ime

import android.os.SystemClock
import android.view.MotionEvent
import dev.typemore.ime.ime.Snap
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The line of syllables above the candidates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = OUTER)
class SyllablesTest {
    private val Harness.snap get() = StripView::class.java.getDeclaredField("snap").apply { isAccessible = true }.get(stage.strip) as Snap
    private fun Harness.first() = snap.cands[0]
    private fun Harness.touchStrip(x: Float, y: Float) { val t = SystemClock.uptimeMillis(); for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val e = MotionEvent.obtain(t, t, a, x, y, 0); stage.strip.dispatchTouchEvent(e); e.recycle() }; settle(30) }
    /** Where piece [i] is, told by the view itself. */
    private fun Harness.point(i: Int) { val f = StripView::class.java.getDeclaredMethod("pieceAt", Float::class.java, Float::class.java).apply { isAccessible = true }; val at = generateSequence(0f) { it + 2f }.takeWhile { it < stage.strip.width }.filter { f.invoke(stage.strip, it, dp(8f)) == i }.toList(); assertTrue("piece $i is in sight", at.isNotEmpty()); touchStrip(at[at.size / 2], dp(8f)) }

    @Test fun oneIsTypedAnew() {
        val h = Harness(); h.type("jintianwenshangchifan"); assertEquals(listOf("jin", "tian", "wen", "shang", "chi", "fan"), h.snap.line.toList()); h.shot("syllables", 50); val was = h.stage.strip.height
        h.point(2); assertTrue(h.snap.anew); h.shot("syllables_picked", 50); h.type("w"); h.shot("syllables_begun", 50); h.type("an"); assertEquals("今天晚上吃饭", h.first()); assertEquals("jin'tian'wan'shang'chi'fan", h.text); assertEquals("no higher than before", was, h.stage.strip.height)
        h.tap(h.code(dev.typemore.ime.layout.K.DEL)); h.settle(); assertEquals("jin'tian'wa'shang'chi'fan", h.text); h.type("n"); h.point(6); assertEquals(-1, h.snap.place); h.type("ma"); assertEquals("jin'tian'wan'shang'chi'fan'ma", h.text); h.type(" "); assertEquals("今天晚上吃饭吗", h.text); h.close()
    }
    @Test fun candidatesAreBelow() {
        val h = Harness(); h.type("ni"); assertEquals(1, h.snap.line.size); h.touchStrip(dp(30f), dp(8f)); assertEquals("a single one takes no room from them", "你", h.text)
        h.type("womenjintian"); h.touchStrip(dp(30f), dp(30f)); assertTrue(h.text, h.text.startsWith("你我们")); h.close()
    }
    @Test fun whatWasChosen() {
        val h = Harness(); h.type("womenjintianwanshang"); h.ctl.select(h.snap.cands.indexOf("我们")); h.settle(30); assertEquals(listOf("我", "们", "jin", "tian", "wan", "shang"), h.snap.line.toList()); assertEquals(2, h.snap.chosen); h.shot("syllables_chosen", 50)
        h.point(0); assertEquals(0, h.snap.chosen); assertEquals("wo'men'jin'tian'wan'shang", h.text); h.type("ni"); assertEquals("你们今天晚上", h.first()); h.close()
    }
    @Test fun longerThanTheStrip() { val h = Harness(); h.type("womenmingtianshangwuyiqiquxiaoxuexiaokanshuranhouzaichifan"); h.shot("syllables_long", 50); h.point(h.snap.line.size - 1); h.type("ma"); assertEquals("ma", h.snap.line.last()); h.close() }
    @Test @Config(qualifiers = INNER) fun aboveTheLeftHalf() { val h = Harness(); h.type("jintianwenshang"); h.shot("syllables_split", 50); h.point(2); h.type("wan"); assertEquals("今天晚上", h.first()); h.close() }
    @Test fun otherKeyboards() { val h = Harness { scheme = 5 }; h.type("54684269367426"); h.shot("syllables_t9", 50); h.close() }
}
