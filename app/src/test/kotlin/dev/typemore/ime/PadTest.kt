package dev.typemore.ime

import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.typemore.ime.ime.Controller
import dev.typemore.ime.layout.Area
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.ui.Pad
import dev.typemore.ime.ui.density
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The touchpad between the halves, on the real views and a real text field. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class PadTest : Frames() {
    private val Harness.pad get() = stage.pad
    private fun Harness.twice(x: Float, y: Float) { repeat(2) { touch(MotionEvent.ACTION_DOWN, x, y); touch(MotionEvent.ACTION_UP, x, y); settle(60) } }
    private fun Harness.call(): Pad { twice(keys.width / 2f, keys.geometry!!.rowH * 1.4f); val p = pad!!; run(700); return p }
    private fun Harness.finger(what: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, what, x, y, 0); pad!!.dispatchTouchEvent(e); e.recycle(); settle() }
    private fun Harness.poke(x: Float, y: Float, then: Long = 500) { val w = pad!!.width; val h = pad!!.height; finger(MotionEvent.ACTION_DOWN, w * x, h * y); settle(16); finger(MotionEvent.ACTION_UP, w * x, h * y); run(then) }
    /** From the middle by [dx], [dy] dp, there for [ms], and up. */
    private fun Harness.pull(dx: Float, dy: Float, ms: Long, lift: Boolean = true) { val x = pad!!.width / 2f; val y = pad!!.height / 2f; finger(MotionEvent.ACTION_DOWN, x, y); for (k in 1..6) { settle(8); finger(MotionEvent.ACTION_MOVE, x + dp(dx) * k / 6, y + dp(dy) * k / 6) }; run(ms); if (lift) { finger(MotionEvent.ACTION_UP, x + dp(dx), y + dp(dy)); run(300) } }
    private val Harness.at get() = edit.selectionEnd
    private val Harness.line get() = edit.layout.getLineForOffset(at)
    private val long = "春天的风从河面上吹过来，带着一点潮湿的泥土气味。我们沿着堤岸慢慢走，谁也没有说话。".repeat(12)

    @Test fun onlyWhenAskedFor() {
        val h = open(); h.twice(h.keys.width / 2f, h.keys.geometry!!.rowH * 1.4f); assertNull("off by default", h.pad); Prefs.pad = true
        h.touch(MotionEvent.ACTION_DOWN, h.keys.width / 2f, 60f); h.touch(MotionEvent.ACTION_UP, h.keys.width / 2f, 60f); h.settle(600); h.touch(MotionEvent.ACTION_DOWN, h.keys.width / 2f, 60f); h.touch(MotionEvent.ACTION_UP, h.keys.width / 2f, 60f); h.settle(); assertNull("too slow", h.pad)
        h.settle(600); h.touch(MotionEvent.ACTION_DOWN, h.keys.width / 2f, 60f); h.touch(MotionEvent.ACTION_UP, h.keys.width / 2f, 60f); h.type("n"); h.touch(MotionEvent.ACTION_DOWN, h.keys.width / 2f, 60f); h.settle(); assertNull("a key in between", h.pad); h.touch(MotionEvent.ACTION_UP, 0f, 0f); h.settle(600)
        val p = h.call(); val g = h.keys.gap()!!; assertTrue("inside the gap", p.left > g.left && p.right < g.right && p.bottom <= h.keys.top + g.bottom); assertTrue("above the space bar", p.bottom <= h.keys.top + h.code(K.SPACE).t)
        h.type("ihao "); assertEquals("typing goes on beside it", "你好", h.text); assertTrue(h.pad === p); h.tap(h.code(K.SYM)); h.settle(); assertTrue("on every page", h.pad === p); h.close() }

    @Test fun leaves() {
        val h = open { pad = true }; h.page("你好", 1); h.call(); h.finger(MotionEvent.ACTION_DOWN, h.pad!!.width - dp(15f), dp(15f)); h.finger(MotionEvent.ACTION_UP, h.pad!!.width - dp(15f), dp(15f)); assertTrue(h.pad!!.closing); h.run(400); assertNull("by its cross", h.pad); assertEquals("which is no arrow", 1, h.at)
        h.call(); h.service.onFinishInputView(false); h.settle(); assertNull("with the keyboard", h.pad); h.start(); assertNull(h.pad)
        h.call(); h.service.adjust(); h.run(50); assertNull(h.pad); h.service.adjusted(); h.run(50); h.call(); Prefs.setMode(Posture.INNER_LAND, Mode.FULL); h.service.onStartInputView(h.info, true); h.settle(); assertNull("with the gap", h.pad); h.close() }

    /** A key that lies there is covered for a while, and as it was afterwards. */
    @Test fun coversKeys() {
        val h = open { pad = true }; val a = h.stage.arrange!!; val z = a.zones(h.stage.screen)[2]; Arranges.put(Posture.INNER_LAND, Mode.SPLIT, a.copy(extras = listOf(a.extra(Key(text = "。"), Area(z.l, z.b - 54, z.l + 90, z.b), h.stage.screen)))); h.service.onStartInputView(h.info, false); h.settle()
        val e = h.keys.geometry!!.cells.single { it.extra }; h.shot("pad_before", 0); h.tap(e); h.settle(); assertEquals("。", h.text); h.call(); h.shot("pad_covers", 0); h.touch(MotionEvent.ACTION_DOWN, e.l + 3, e.cy); h.touch(MotionEvent.ACTION_UP, e.l + 3, e.cy); h.settle(); assertTrue("not even at its rim: ${h.text}", h.text.count { it == '。' } == 1)
        h.pad!!.close(); h.run(400); h.tap(e); h.settle(); assertEquals("。。", h.text); h.close() }

    @Test fun steps() {
        val h = open { pad = true }; h.page(long, 100); h.call(); h.shot("pad_open", 0); val l = h.line
        h.poke(.93f, .5f); assertEquals(101, h.at); h.poke(.07f, .5f); h.poke(.07f, .5f); assertEquals(99, h.at); h.poke(.5f, .08f); assertEquals(l - 1, h.line); h.poke(.5f, .92f); h.poke(.5f, .92f); assertEquals(l + 1, h.line)
        val was = h.at; repeat(4) { h.poke(.93f, .5f, 260) }; h.run(200); assertEquals("quick ones all count", was + 4, h.at)
        for (gap in listOf(30L, 90L, 150L, 250L)) for (n in 3..6) { val a = h.at; repeat(n) { h.poke(.05f, .5f, gap) }; h.run(700); assertEquals("$n with $gap ms between them", a - n, h.at); repeat(n) { h.poke(.95f, .5f, gap) }; h.run(700); assertEquals(a, h.at) }
        repeat(2) { h.poke(.8f, .5f, 60) }; h.run(700); assertEquals("two, but not at the very edge", was + 6, h.at); repeat(2) { h.poke(.2f, .5f, 60) }; h.run(700); repeat(2) { h.poke(.95f, .5f, 200) }; h.run(700); assertEquals("two, but not quick", was + 6, h.at); repeat(2) { h.poke(.05f, .5f, 200) }; h.run(700); val m = h.line; repeat(3) { h.poke(.5f, .08f, 60) }; h.run(200); assertEquals("up and down even the quickest", m - 3, h.line); repeat(3) { h.poke(.5f, .92f, 60) }; h.run(200); assertEquals(was + 4, h.at); assertEquals(h.at, h.edit.selectionStart); h.poke(.5f, .5f); assertEquals("one in the middle does nothing", was + 4, h.at); h.close() }

    /** What counts is when the finger came and went, not when the keyboard got round to it. */
    @Test fun busy() {
        val h = open { pad = true }; h.page(long, 100); h.call()
        fun taps(gap: Long, late: Long) { val p = h.pad!!; val t = android.os.SystemClock.uptimeMillis(); for (k in 0..1) { for ((what, at) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 16L)) { val e = MotionEvent.obtain(t + k * gap, t + k * gap + at, what, p.width * .05f, p.height / 2f, 0); p.dispatchTouchEvent(e); e.recycle() }; h.settle(late) }; h.run(1200) }
        taps(400, 0); assertEquals("slow ones that arrive together", 98, h.at); val start = h.edit.layout.getLineStart(h.line); taps(70, 400); assertEquals("quick ones of which the second is late", start, h.at); h.close() }

    @Test fun slides() {
        val h = open { pad = true }; h.page(long, 150); h.call(); val l = h.line; val n = h.edit.layout.lineCount
        h.pull(0f, -50f, 250, lift = false); h.shot("pad_up", 0); val a = h.line; assertTrue("goes up: $l to $a", a < l); h.run(200); val b = h.line; assertTrue("and on while the finger rests: $b", b < a || b == 0); h.finger(MotionEvent.ACTION_UP, h.pad!!.width / 2f, 5f); h.run(100); val c = h.at; h.run(500); assertEquals("until it is lifted", c, h.at)
        h.edit.setSelection(150); h.service.onUpdateSelection(c, c, 150, 150, -1, -1); h.settle(); h.pull(-50f, 0f, 500, lift = false); h.shot("pad_left", 0); assertTrue("${h.at}", h.at in 135..147); h.finger(MotionEvent.ACTION_UP, 0f, 0f); h.run(200)
        h.edit.setSelection(150); h.service.onUpdateSelection(c, c, 150, 150, -1, -1); h.settle(); h.sent.clear(); h.pull(40f, 40f, 700, lift = false); h.shot("pad_diagonal", 0); h.finger(MotionEvent.ACTION_UP, 0f, 0f); h.run(200)
        assertTrue("both ways at once ${h.sent}", h.sent.count { it == KeyEvent.KEYCODE_DPAD_RIGHT } > 3 && h.sent.count { it == KeyEvent.KEYCODE_DPAD_DOWN } > 2); assertTrue(h.sent.none { it == KeyEvent.KEYCODE_DPAD_LEFT || it == KeyEvent.KEYCODE_DPAD_UP }); assertTrue(n > 10); h.close() }

    /** The further the finger is from where it began, the faster; and back there the cursor stands still. */
    @Test fun distanceIsSpeed() {
        val h = open { pad = true }; h.page(long.repeat(2), 900); h.call(); fun went(d: Float): Int { val a = h.at; h.pull(-d, 0f, 1000); return a - h.at }
        val near = went(20f); val mid = went(50f); val far = went(110f); assertTrue("a few characters: $near", near in 2..6); assertTrue("$mid", mid in 8..18); assertTrue("$far", far in 40..70)
        h.pull(-60f, 0f, 200, lift = false); for (d in listOf(3f, 0f)) { h.finger(MotionEvent.ACTION_MOVE, h.pad!!.width / 2f - dp(60f), h.pad!!.height / 2f); h.run(100); h.finger(MotionEvent.ACTION_MOVE, h.pad!!.width / 2f - dp(d), h.pad!!.height / 2f); h.run(100); val a = h.at; h.run(600); assertEquals("$d", a, h.at) }; h.finger(MotionEvent.ACTION_CANCEL, 0f, 0f); h.close() }

    /** Resting near an edge is the same as holding an arrow key. */
    /** An app that lets the cursor float is told how the finger goes, and gets no arrow keys for it. */
    @Test fun drifts() {
        val h = open { pad = true }; h.info.extras = android.os.Bundle().apply { putBoolean(dev.typemore.ime.ime.Field.DRIFT, true) }; h.page(long, 150); h.call(); val keys = h.sent.size
        fun went(f: () -> Unit): Pair<Float, Float> { h.drifts.clear(); f(); val d = h.drifts.toList(); assertTrue("lifted in the end", d.isNotEmpty() && !d.last().third && d.dropLast(1).all { it.third }); return d.map { it.first }.sum() to d.map { it.second }.sum() }
        val (x, y) = went { h.pull(-40f, 0f, 300) }; assertTrue("$x", x < -40f && x > -140f); assertEquals("along the line", 0f, y, 0f)
        val (u, v) = went { h.pull(2f, 40f, 300) }; assertEquals("nearly straight is straight", 0f, u, 0f); assertTrue("$v", v > 40f)
        val (w, _) = went { h.pull(-40f, 0f, 1500) }; assertEquals("where the finger rests the cursor does", x, w, 12f)
        val edge = h.pad!!.width / density / 2; val (far, _) = went { h.pull(edge + 40f, 0f, 1500) }; assertTrue("over the edge it goes on: $far", far > 400f)
        assertEquals(keys, h.sent.size); h.poke(.07f, .5f); assertEquals("a tap is a step as ever", keys + 1, h.sent.size); h.close()
    }

    /** The whole of it may be over before the engine has time for its beginning. */
    @Test fun driftsLate() {
        val h = open { pad = true }; h.info.extras = android.os.Bundle().apply { putBoolean(dev.typemore.ime.ime.Field.DRIFT, true) }; h.page(long, 150); h.call(); h.drifts.clear(); val p = h.pad!!
        val free = java.util.concurrent.CountDownLatch(1); h.ctl.handler.post { free.await(20, java.util.concurrent.TimeUnit.SECONDS) }
        fun hand(what: Int, dx: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, what, p.width / 2f + dp(dx), p.height / 2f, 0); p.dispatchTouchEvent(e); e.recycle(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16)) }
        hand(MotionEvent.ACTION_DOWN, 0f); for (k in 1..4) hand(MotionEvent.ACTION_MOVE, -12f * k); hand(MotionEvent.ACTION_UP, -48f); assertTrue("still busy", h.drifts.isEmpty()); free.countDown(); h.settle()
        assertEquals("told at once", 1, h.drifts.size); val (x, _, on) = h.drifts[0]; assertTrue("all of it: $x", x < -48f); assertTrue("and that it is over", !on); h.close()
    }

    @Test fun holds() { val h = open { pad = true }; h.page(long, 100); h.call(); val p = h.pad!!; h.finger(MotionEvent.ACTION_DOWN, p.width * .93f, p.height / 2f); h.run(300); assertEquals(100, h.at); h.run(700); assertTrue("${h.at}", h.at > 103); h.finger(MotionEvent.ACTION_UP, p.width * .93f, p.height / 2f); h.run(100); val a = h.at; h.run(400); assertEquals(a, h.at); h.close() }

    /** At either end of the text an arrow key would go on to whatever is beside the field. */
    @Test fun staysInTheField() {
        val h = open { pad = true }; h.page("第一行👨‍👩‍👧\n第二行\n第三行", 14); h.info.imeOptions = h.info.imeOptions or EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS; h.start(); h.call()
        h.pull(0f, -50f, 900); assertEquals(0, h.at); h.pull(-50f, 0f, 400); h.poke(.07f, .5f); assertEquals(0, h.at); h.pull(0f, 50f, 900); assertEquals(h.text.length, h.at); h.pull(50f, 0f, 400); h.pull(40f, 40f, 400); assertEquals(h.text.length, h.at); h.pull(-50f, 0f, 2500); assertEquals(0, h.at); h.pull(-40f, -40f, 400); assertEquals("nothing left the field", emptyList<Int>(), h.lost); h.close()
        val s = open(InputType.TYPE_CLASS_TEXT) { pad = true }; s.page("只有一行", 2, 2000); s.call(); s.poke(.5f, .08f); assertEquals("up is the start of a single line", 0, s.at); s.poke(.5f, .92f); assertEquals(4, s.at); s.pull(0f, 50f, 300); assertEquals(emptyList<Int>(), s.lost); s.close() }

    private val upDown = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN); private val ends = setOf(KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END)
    private val four = "第一行有几个字\n第二行也有几个\n短\n第四行又有几个"; private fun Harness.lineOf() = text.take(at).count { it == '\n' }
    private fun Harness.up() = poke(.5f, .08f, 900); private fun Harness.down() = poke(.5f, .92f, 900)
    /** Some editors do not say that they have several lines. */
    @Test fun linesItDoesNotTell() {
        val h = open { pad = true }; h.page(four, 10); h.info.inputType = InputType.TYPE_CLASS_TEXT; h.start(); h.call(); h.down(); assertEquals(2, h.lineOf()); h.up(); assertEquals(1, h.lineOf()); h.up(); assertEquals(0, h.lineOf()); assertTrue(h.sent.none { it in ends }); h.close()
        val w = open { pad = true }; w.page(long.replace("\n", ""), 100); w.info.inputType = InputType.TYPE_CLASS_TEXT; w.start(); w.call(); 
        fun line(): Int { return w.edit.layout.getLineForOffset(w.at) }
        val from = line(); for (n in 1..3) { w.up(); assertEquals("a long line that wraps", from - n, line()) }; w.close()
    }
    /** Some do nothing at the end of a line. */
    @Test fun deafAtTheEnd() {
        val h = open { pad = true }; h.page(four, four.indexOf('\n')); h.deaf = { it in upDown && (h.at == h.text.length || h.text[h.at] == '\n') }; h.call()
        h.down(); assertEquals(1, h.lineOf()); h.down(); assertEquals(2, h.lineOf()); h.down(); assertEquals(3, h.lineOf()); h.up(); assertEquals(2, h.lineOf()); h.up(); assertEquals(1, h.lineOf()); assertEquals(emptyList<Int>(), h.lost); h.close()
    }
    /** And some never do. */
    @Test fun deafToArrows() {
        for (puts in listOf(true, false)) for (type in listOf(InputType.TYPE_CLASS_TEXT, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)) {
            val h = open { pad = true }; h.page(four, 5); h.info.inputType = type; h.start(); h.puts = puts; h.deaf = { it in upDown || it in ends }; h.call()
            h.down(); assertEquals("$puts $type", 13, h.at); h.down(); assertEquals(17, h.at); h.down(); assertEquals("the same place again after a short line", 23, h.at); h.up(); h.up(); assertEquals(13, h.at); h.up(); assertEquals(5, h.at); h.up(); assertEquals(0, h.at)
            h.pull(0f, 50f, 1500); assertEquals(h.text.length, h.at); assertEquals(emptyList<Int>(), h.lost); h.close()
        }
    }
    /** A field for every paragraph: a tap goes on to the next one, a sliding finger does not. */
    @Test fun nextParagraph() {
        val h = open { pad = true }; h.page("一段", 2); h.info.imeOptions = h.info.imeOptions or EditorInfo.IME_FLAG_NAVIGATE_NEXT; h.start(); h.call(); h.pull(0f, 50f, 600); assertTrue(h.sent.none { it in upDown }); h.down(); assertEquals(1, h.sent.count { it == KeyEvent.KEYCODE_DPAD_DOWN })
        h.info.imeOptions = h.info.imeOptions or EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS; h.edit.setSelection(0); h.start(); h.pull(0f, -50f, 600); assertTrue(h.sent.none { it == KeyEvent.KEYCODE_DPAD_UP }); h.up(); assertEquals(1, h.sent.count { it == KeyEvent.KEYCODE_DPAD_UP }); h.close()
    }
    /** The keys up and down go the same ways. */
    @Test fun keysUpAndDown() {
        val h = open(); h.page(four, 5); h.deaf = { it in upDown }; h.ctl.climb(false); h.run(900); assertEquals(13, h.at); h.ctl.climb(true); h.run(900); assertEquals(5, h.at); h.deaf = { false }; h.edit.setSelection(h.text.length); h.start(); h.sent.clear(); h.ctl.climb(false); h.run(300); assertEquals("the app decides at the end", listOf(KeyEvent.KEYCODE_DPAD_DOWN), h.sent.toList()); h.close()
    }

    @Test fun selectsTheSentence() {
        val h = open { pad = true }; val t = "今天天气真好。我们去公园吧！你说呢？"; h.page(t, 10); h.call(); h.poke(.5f, .5f, 60); h.poke(.5f, .5f, 100); h.shot("pad_sentence", 0); h.run(300); assertEquals("我们去公园吧！", t.substring(h.edit.selectionStart, h.edit.selectionEnd)); assertTrue(Prefs.padKnown)
        h.poke(.07f, .5f); assertEquals("an arrow leaves the selection", 7, h.at); assertEquals(7, h.edit.selectionStart); h.poke(.5f, .5f, 500); h.poke(.5f, .5f, 500); assertEquals("two slow taps do nothing", h.edit.selectionStart, h.at)
        h.poke(.5f, .5f, 60); h.poke(.5f, .5f, 300); h.tap(h.code(K.DEL)); h.settle(100); assertEquals("今天天气真好。你说呢？", h.text); h.close() }

    private fun Harness.double(x: Float, y: Float) { poke(x, y, 60); poke(x, y, 500) }
    @Test fun leaps() {
        val t = "第一行\n第二行有几个字\n\n第四行"; val h = open { pad = true }; h.page(t, 7); h.info.imeOptions = h.info.imeOptions or EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS; h.start(); h.call(); val from = t.indexOf("第二"); val to = t.indexOf("\n\n")
        fun put(at: Int) { val s = h.edit.selectionStart; val e = h.edit.selectionEnd; h.edit.setSelection(at); h.service.onUpdateSelection(s, e, at, at, -1, -1); h.run(300) }
        for (at in listOf(from, from + 1, from + 3, to)) { put(at); h.double(.07f, .5f); assertEquals("start of the line from $at", from, h.at); put(at); h.double(.93f, .5f); assertEquals("its end from $at", to, h.at); assertEquals(h.at, h.edit.selectionStart) }
        put(to + 1); h.double(.07f, .5f); assertEquals("an empty line", to + 1, h.at); h.double(.93f, .5f); assertEquals(to + 1, h.at)
        for (at in listOf(0, 7, t.length)) { put(at); h.double(.07f, .08f); assertEquals("start of the text from $at", 0, h.at); put(at); h.double(.93f, .92f); assertEquals("its end from $at", t.length, h.at) }
        put(7); h.poke(.05f, .12f, 60); h.poke(.12f, .05f, 500); assertEquals("two sides of one corner", 0, h.at); h.poke(.95f, .88f, 60); h.poke(.88f, .95f, 500); assertEquals(t.length, h.at)
        h.double(.07f, .5f); h.double(.93f, .5f); assertEquals(t.length, h.at); h.type("a"); assertEquals("typing goes on there", emptyList<Int>(), h.lost); h.close()
        val l = open { pad = true }; l.page(long, 200); l.call(); val n = l.line; l.double(.07f, .5f); assertEquals("a wrapped line", l.edit.layout.getLineStart(n), l.at); l.close() }
    /** A page with some space at its top believes the first line to be in sight when half of it is behind that. */
    private fun Harness.scrolls(above: Boolean): Pair<ScrollView, EditText> {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get(); val e = EditText(a).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; background = null; setPadding(0, 0, 0, 0); includeFontPadding = false; setText(long) }
        val s = ScrollView(a).apply { setPadding(0, 40, 0, 0); addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; if (above) addView(EditText(a), LinearLayout.LayoutParams(-1, -2)); addView(e, LinearLayout.LayoutParams(-1, -2)) }) }
        a.setContentView(s, android.view.ViewGroup.LayoutParams(600, 400)); run(100); e.requestFocus(); e.setSelection(long.length); run(600); moves = true; focus(e); page = s; run(100); return s to e }
    /** Nothing draws this window, so its frames are made here: the field looks for its cursor before each, and the page scrolls with them. */
    private fun Harness.frames(s: ScrollView, ms: Long) = repeat((ms / 16).toInt()) { settle(16); s.viewTreeObserver.dispatchOnPreDraw(); s.computeScroll() }
    private fun Harness.corner(s: ScrollView, x: Float, y: Float, ms: Long) { poke(x, y, 60); poke(x, y, 0); frames(s, ms) }
    @Test fun showsTheWholeFirstLine() {
        val h = open { pad = true }; val (s, e) = h.scrolls(false); h.call(); e.setSelection(long.length - 1); h.frames(s, 600); assertTrue("${s.scrollY}", s.scrollY > 400)
        h.corner(s, .07f, .08f, 400); assertEquals(0, h.at); assertEquals("where Android leaves it", 40, s.scrollY); h.frames(s, 600); assertEquals(0, s.scrollY); assertTrue(e.isFocused)
        h.corner(s, .93f, .92f, 1000); assertEquals(long.length, h.at); assertTrue(s.scrollY > 400); h.close()
        val t = open { pad = true }; val (p, f) = t.scrolls(true); t.call(); f.setSelection(long.length - 1); t.frames(p, 600); t.corner(p, .07f, .08f, 1200); assertEquals(0, t.at); assertTrue("never into the field above", f.isFocused); assertTrue(t.sent.none { it == KeyEvent.KEYCODE_DPAD_UP }); t.close() }
    /** Some fields do not know the keys for it. */
    @Test fun leapsWithoutKeys() { val h = open { pad = true }; h.page(long, 200); h.moves = false; h.call(); h.double(.07f, .08f); assertEquals(0, h.at); h.double(.93f, .92f); assertEquals(long.length, h.at); h.close() }

    /** Up between the two parts of the strip, unless that needs its middle for something. */
    @Test fun reachesUp() {
        val h = open { pad = true; padKnown = true }; h.page(long, 200); val p = h.call(); val s = h.stage.strip; assertTrue("${p.top}", p.top > s.top && p.top < s.top + dp(10f)); h.shot("pad_high", 0); val b = p.bottom
        s.prompt(dev.typemore.ime.ui.StripView.Prompt(R.drawable.ic_info, "问一句占满整行的话", null, listOf("好" to {})) {}); h.run(600); h.shot("pad_low", 0); assertTrue("out of the way of a question", p.top >= s.bottom); assertEquals(b, p.bottom); s.prompt(null); h.run(600); assertTrue(p.top < s.top + dp(10f))
        h.type("nihao"); h.run(100); h.shot("pad_cands", 0); assertTrue("beside candidates", p.top < s.top + dp(10f)); h.close()
        val w = open { pad = true; splitBar = false }; assertTrue("a strip in one piece", w.call().top >= w.stage.strip.bottom); w.close() }

    @Test fun sentences() {
        fun at(s: String): String? { val p = s.indexOf('|'); val t = s.replace("|", ""); return Controller.sentenceAt(t, p)?.let { t.substring(it) } }
        assertEquals("二。", at("一。|二。三。")); assertEquals("behind the last one", "三。", at("一。二。三。|")); assertEquals("他说：“走吧！”", at("好。他说|：“走吧！”然后走了。")); assertEquals("第二行没有句号", at("第一行\n第二行|没有句号\n第三行")); assertNull(at("上\n|\n下")); assertNull(at("|")); assertEquals("上", at("上|\n下")); assertEquals("下", at("上\n|下"))
        assertEquals("Pi is 3.14 today.", at("Hello there. Pi is 3.|14 today. Bye.")); assertEquals("Bye", at("Hello. Bye  |")); assertEquals("段首空两格。", at("　　|段首空两格。第二句。")) }

    /** What is being typed stays, as with the arrow keys. */
    @Test fun whileComposing() { val h = open { pad = true }; h.page("", 0); h.call(); h.type("nihao"); h.poke(.07f, .5f); h.type("x"); assertTrue(h.text, h.text.length > 5); assertNotNull(h.pad); h.close() }
    @Test fun behindPanels() { val h = open { pad = true }; val p = h.call(); h.service.onTool(dev.typemore.ime.ui.StripView.Tool.EMOJI); h.run(300); assertEquals(android.view.View.INVISIBLE, p.visibility); h.service.closePanel(); h.run(300); assertEquals(android.view.View.VISIBLE, p.visibility); h.close() }
    @Test fun dark() { val h = open { pad = true; theme = 2; padKnown = true }; h.page(long, 150); h.call(); h.pull(35f, -35f, 200, lift = false); h.shot("pad_dark", 0); h.finger(MotionEvent.ACTION_CANCEL, 0f, 0f); h.close() }
    @Test @Config(sdk = [34], qualifiers = OUTER) fun narrow() { val h = open { pad = true; setMode(Posture.OUTER_PORT, Mode.SPLIT) }; h.page(long, 100); val p = h.call(); h.shot("pad_narrow", 0); assertTrue(p.width >= dp(72f)); h.poke(.9f, .5f); assertEquals(101, h.at); h.close() }
    /** How it opens and closes, picture by picture. */
    @Test fun film() { val h = open { pad = true }; h.page(long, 150); h.twice(h.keys.width / 2f + dp(50f), h.keys.geometry!!.rowH * 1.9f); for (i in 0..9) { h.shot("pad_film_a$i", 0); h.run(20) }; h.run(500); h.pad!!.close(); for (i in 0..5) { h.shot("pad_film_b$i", 0); h.run(20) }; h.close() }
}
