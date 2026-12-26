package dev.typemore.ime

import android.os.SystemClock
import android.view.MotionEvent
import dev.typemore.ime.layout.Area
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Edge
import dev.typemore.ime.layout.Extra
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Screen
import dev.typemore.ime.ui.KeyPicker
import dev.typemore.ime.ui.dp
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rearranging the keyboard by dragging it, on the real views. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class AdjustTest {
    @Before fun fresh() = Arranges.forget()

    private val Harness.extras get() = keys.geometry!!.cells.filter { it.extra }
    private fun Harness.at(x: Float, y: Float) = stage.keysX + x to stage.keysY + y
    /** A finger on the window: down at [a], through [via], up at the last point. */
    private fun Harness.drag(a: Pair<Float, Float>, vararg via: Pair<Float, Float>, lift: Boolean = true) {
        fun send(what: Int, p: Pair<Float, Float>) { val t = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, what, p.first, p.second, 0); stage.adjust!!.dispatchTouchEvent(e); e.recycle(); settle(16) }
        send(MotionEvent.ACTION_DOWN, a); var p = a; for (q in via) { for (k in 1..8) send(MotionEvent.ACTION_MOVE, p.first + (q.first - p.first) * k / 8 to p.second + (q.second - p.second) * k / 8); p = q }; if (lift) send(MotionEvent.ACTION_UP, p) }
    private fun Harness.press(name: String) { val v = stage.adjust!!; val m = v.javaClass.getDeclaredMethod("buttons").apply { isAccessible = true }; val b = (m.invoke(v) as List<*>).first { it!!.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(it) == name }!!
        fun f(n: String) = b.javaClass.getDeclaredField(n).apply { isAccessible = true }.getFloat(b)
        drag((f("l") + f("r")) / 2 to stage.keysY - dp(23f)) }
    private fun Harness.gapX() = keys.width / 2f

    @Test fun edges() {
        val h = Harness(); h.service.adjust(); h.settle(50); assertNotNull(h.stage.adjust); val c = IntArray(1); val r = android.graphics.Region(); h.stage.insets(c, r); val content = h.stage.height - c[0]; assertEquals("touches anywhere belong to the keyboard", h.stage.height, r.bounds.height())
        val g = { h.keys.geometry!! }; val left = { h.cell("q").l to h.keys.geometry!!.cells.filter { it.half == 0 && it.key.text == "t" }[0].r }; val (l0, r0) = left(); val y = g().rowH * 2; val row = g().rowH; val chin = h.keys.height - g().h
        h.drag(h.at(r0, y), h.at(r0 - dp(30f), y)); assertEquals("inner edge follows the finger", r0 - dp(30f), left().second, dp(1f)); assertEquals(l0, left().first, dp(1f)); assertEquals("the other half does the same", h.keys.width - left().second, h.cell("y").l, dp(1f))
        h.drag(h.at(l0, y), h.at(l0 + dp(12f), y)); assertEquals(l0 + dp(12f), left().first, dp(1f))
        val half = (left().first + left().second) / 2; h.drag(h.at(half, g().h), h.at(half, g().h - dp(20f))); assertEquals("more room below", chin + dp(20f), h.keys.height - g().h, dp(1.5f)); assertEquals("keys keep their size", row, g().rowH, 1f)
        h.drag(h.at(half, 0f), h.at(half, -dp(20f))); assertEquals("taller keys", row + dp(5f), g().rowH, 1f); h.shot("adjust_split"); h.stage.insets(c, r); assertEquals("the app stays where it is meanwhile", content, h.stage.height - c[0])
        h.press("撤销"); assertEquals(row, g().rowH, 1f); h.press("撤销"); assertEquals(chin, h.keys.height - g().h, dp(1f)); h.press("完成"); assertNull(h.stage.adjust); h.type("nihao "); assertEquals("你好", h.text)
        // It is still like that the next time, and other modes are not affected.
        val keep = left(); h.close(); Arranges.forget(); val s = Arranges.get(Posture.INNER_LAND, Screen(Mode.SPLIT, 840f, 4f, true, 500f), 0f); assertEquals(keep.first / dp(1f), s.side, 1f); assertTrue(!Arranges.changed(Posture.INNER_LAND, Mode.FULL) && !Arranges.changed(Posture.INNER_PORT, Mode.SPLIT)) }

    @Test fun edgesStopInTime() { val h = Harness(); h.service.adjust(); h.settle(50); val g = { h.keys.geometry!! }; val t = h.keys.geometry!!.cells.first { it.half == 0 && it.key.text == "t" }.r
        h.drag(h.at(t, g().rowH * 2), h.at(-dp(200f), g().rowH * 2)); assertTrue("keys never vanish: ${h.cell("q").w / dp(1f)}", h.cell("q").w >= dp(21f)); h.drag(h.at(h.cell("q").l + (h.cell("t").r - h.cell("q").l) / 2, 0f), h.at(dp(100f), -dp(900f))); assertTrue(h.keys.height < dp(880f * .63f)); h.press("恢复默认"); assertEquals(t, h.keys.geometry!!.cells.first { it.half == 0 && it.key.text == "t" }.r, 1f); h.close() }

    @Test fun keySpacing() { val h = Harness(); h.service.adjust(); h.settle(50); val a = h.stage.adjust!!; @Suppress("UNCHECKED_CAST") val p = a.javaClass.getDeclaredMethod("corner").apply { isAccessible = true }.invoke(a) as Pair<Float, Float>; val was = h.stage.arrange!!
        h.drag(p, p.first - dp(2f) to p.second - dp(3f), p.first - dp(8f) to p.second - dp(3f), p.first - dp(2f) to p.second - dp(3f)); val now = h.stage.arrange!!; assertEquals("the corner follows the finger", was.padX + 2f, now.padX, .3f); assertEquals(was.padY + 3f, now.padY, .3f); assertEquals(was.gap, now.gap, 0f); h.close() }

    /** The corner of a letter makes all of them larger or smaller, and each screen keeps its own size. */
    private fun Harness.letter(): Pair<Float, Float> { val a = stage.adjust!!; fun m(n: String, vararg p: Any): Any? { return a.javaClass.declaredMethods.first { it.name == n && it.parameterCount == p.size }.apply { isAccessible = true }.invoke(a, *p) }
        val r = m("frame", m("spelled")!!) as android.graphics.RectF; return r.right to r.bottom }
    @Test fun letterSize() { val h = Harness(); h.service.adjust(); h.settle(50); val e = h.cell("e"); val was = h.keys.ink(e)!!.width(); val p = h.letter(); assertEquals(1f, h.stage.arrange!!.font, 0f)
        h.drag(p, p.first + dp(21f) to p.second + dp(21f), lift = false); h.shot("adjust_font"); assertEquals(1.3f, h.stage.arrange!!.font, .001f); h.stage.adjust!!.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, p.first + dp(21f), p.second + dp(21f), 0)); h.settle(16)
        assertEquals("every letter grows", was * 1.3f, h.keys.ink(h.cell("e"))!!.width(), 2f); assertEquals("keys stay where they are", e.r, h.cell("e").r, .5f)
        h.letter().let { h.drag(it, it.first - dp(300f) to it.second) }; assertEquals(Arrange.SMALLEST, h.stage.arrange!!.font, .001f); h.press("撤销"); assertEquals(1.3f, h.stage.arrange!!.font, .001f); h.press("完成"); h.shot("font_split"); h.type("nihao "); assertEquals("你好", h.text); h.close()
        Arranges.forget(); assertEquals(1.3f, Arranges.get(Posture.INNER_LAND, split, 0f).font, .001f); assertEquals(1f, Arranges.get(Posture.INNER_LAND, split.copy(mode = Mode.FULL), 0f).font, 0f) }
    /** At any size a letter stays on its key, clear of its neighbours. */
    @Test @Config(sdk = [34], qualifiers = OUTER) fun lettersStayOnTheirKeys() { val h = Harness(); for (f in listOf(Arrange.SMALLEST, 1f, 1.3f, Arrange.LARGEST)) { h.service.arranged(h.stage.arrange!!.lettered(f), true); h.settle(50); h.shot("font_${(f * 100).toInt()}")
        for (c in h.keys.geometry!!.cells) { val i = h.keys.ink(c) ?: continue; val r = h.keys.face(c); assertTrue("$f ${c.key.label}: $i in $r", i.left >= r.left - 1 && i.right <= r.right + 1 && i.top >= r.top && i.bottom <= r.bottom) } }; h.close() }

    @Test fun keyIntoTheGapAndBack() {
        val h = Harness { jaRomaji = false }; assertEquals(0, h.extras.size); h.service.adjust(); h.settle(50); val g = h.keys.geometry!!; val k = g.cells.first { it.key.text == "h" }
        h.drag(h.at(k.cx, k.cy), h.at(h.gapX() + dp(3f), g.rowH * 1.45f), lift = false); h.shot("adjust_carry"); val m = h.at(h.gapX() + dp(3f), g.rowH * 1.45f); h.stage.adjust!!.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, m.first, m.second, 0)); h.settle(16)
        val e = h.extras.single(); assertEquals("h", e.key.text); assertEquals("drawn to the middle", h.gapX(), e.cx, 1.5f); assertEquals("and to the row", g.rowH, e.t, 1.5f); assertEquals("the original stays", 1, h.keys.geometry!!.cells.count { it.key.text == "h" && !it.extra })
        // A second one next to it never lands on top of the first.
        h.drag(h.at(k.cx, k.cy), h.at(h.gapX() + dp(10f), g.rowH * 1.5f)); assertEquals(2, h.extras.size); val (a, b) = h.extras; assertTrue(a.r <= b.l + 1 || b.r <= a.l + 1 || a.b <= b.t + 1 || b.b <= a.t + 1)
        // Back over the keys: gone.
        h.drag(h.at(b.cx, b.cy), h.at(k.cx, k.cy)); assertEquals(1, h.extras.size); h.press("撤销"); assertEquals(2, h.extras.size); h.drag(h.at(b.cx, b.cy), h.at(k.cx, k.cy)); h.press("完成")
        h.type("ni"); h.tap(h.extras.single()); h.settle(); h.type("ao "); assertEquals("你好", h.text); h.glide("shijie"); h.type(" "); assertEquals("gliding is not confused by it", "你好世界", h.text)
        // The letter makes no sense among kana, and comes back.
        h.tap(h.code(K.LANG)); h.settle(); assertEquals(1, h.extras.size); h.tap(h.code(K.LANG)); h.settle(); assertEquals(Lang.JA, Prefs.lang); assertEquals(0, h.extras.size); h.close() }

    @Test fun pickedKeys() {
        val h = Harness(); h.service.adjust(); h.settle(50); val g = h.keys.geometry!!
        fun pick(x: Float, y: Float, name: String) { h.drag(h.at(x, y)); h.settle(400); val p = h.stage.panel as KeyPicker; h.shot("adjust_pick"); @Suppress("UNCHECKED_CAST") val l = p.javaClass.getDeclaredField("lines").apply { isAccessible = true }.get(p) as List<Any>
            val i = l.indexOfFirst { row -> row is List<*> && row.any { (it as Key).let { q -> q.text == name || K.names[q.code] == name && q.code != 0 } } }; val col = (l[i] as List<*>).indexOfFirst { (it as Key).let { q -> q.text == name || K.names[q.code] == name && q.code != 0 } }; val c = (p.width - dp(20f)) / p.javaClass.getDeclaredField("cols").apply { isAccessible = true }.getInt(p); p.onTap(i, dp(10f) + c * (col + .5f), 5f); h.settle(400) }
        pick(h.gapX(), g.rowH * .5f, "空格"); pick(h.gapX(), g.rowH * 1.5f, "。"); pick(h.gapX(), g.rowH * 2.5f, "光标 ←"); assertNull(h.stage.panel); assertEquals(listOf(K.SPACE, K.TEXT, K.LEFT), h.extras.map { it.key.code }); h.shot("adjust_gap"); h.press("换成别的键"); h.settle(400); assertTrue(h.stage.panel is KeyPicker); h.stripTap(h.stage.strip.width - dp(35f)); h.settle(400); assertNull(h.stage.panel); assertNotNull(h.stage.adjust)
        h.press("完成"); h.type("nihao"); h.tap(h.extras[0]); h.settle(); h.tap(h.extras[1]); h.settle(); assertEquals("你好。", h.text); h.tap(h.code(K.LANG)); h.settle(); assertEquals("punctuation follows the language", ".", h.extras[1].key.text)
        h.tap(h.code(K.SYM)); h.settle(); assertEquals("function keys are there on every page", 3, h.extras.size); h.shot("extras_symbols"); h.close() }

    @Test @Config(sdk = [34], qualifiers = OUTER) fun oneHanded() {
        val h = Harness { setMode(Posture.OUTER_PORT, Mode.RIGHT) }; h.service.adjust(); h.settle(50); val g = h.keys.geometry!!; val w = h.keys.width; h.shot("adjust_hand"); val inner = h.cell("q").l
        h.drag(h.at(inner, g.rowH * 1.9f), h.at(inner + dp(20f), g.rowH * 1.9f)); assertEquals(inner + dp(20f), h.cell("q").l, dp(1f)); assertEquals("the edge at the hand stays", w - dp(5f), h.cell("p").r, dp(1f)); val n = h.extras.size; assertEquals(2, n)
        val d = h.code(K.DEL); h.drag(h.at(d.cx, d.cy), h.at(dp(45f), g.rowH * 3.5f)); assertEquals(3, h.extras.size); h.press("完成"); val e = h.extras.first { it.key.code == K.DEL }; assertTrue(e.r < h.cell("q").l); h.shot("adjust_hand_done")
        h.tap(h.code(K.HAND)); h.settle(700); assertEquals(Mode.LEFT, Prefs.mode(Posture.OUTER_PORT)); val f = h.extras.first { it.key.code == K.DEL }; assertEquals("mirrored for the other hand", w - e.cx, f.cx, 2f); h.type("nihao "); h.tap(f); h.settle(); assertEquals("你", h.text); h.close() }

    @Test @Config(sdk = [34], qualifiers = OUTER) fun roomBelow() { val h = Harness(); h.service.adjust(); h.settle(50); val g = h.keys.geometry!!; val x = h.keys.width / 2f; h.drag(h.at(x, g.h), h.at(x, g.h - dp(45f))); val n = h.keys.geometry!!; val s = h.cell("g"); h.drag(h.at(s.cx, s.cy + (n.h - g.h) * 0), h.at(dp(80f), n.h + dp(25f))); assertEquals(1, h.extras.size); assertTrue(h.extras[0].t >= n.h - 1); h.shot("adjust_below")
        // What is in the way stops the edge.
        h.drag(h.at(x, n.h), h.at(x, n.h + dp(60f))); assertEquals(1, h.extras.size); assertTrue("${h.keys.height - h.keys.geometry!!.h}", h.keys.height - h.keys.geometry!!.h >= dp(25f)); assertTrue(h.extras[0].b <= h.keys.height + 1); h.close() }

    @Test fun closesWithTheKeyboard() { val h = Harness(); h.service.adjust(); h.settle(50); h.service.onFinishInputView(false); h.settle(); assertNull(h.stage.adjust); h.start(); h.type("nihao "); assertEquals("你好", h.text); h.close() }
    @Test fun startsFromTheSettings() { val h = Harness(); h.service.onFinishInputView(false); dev.typemore.ime.ime.TypemoreService.adjustNext = true; h.start(); h.settle(50); assertNotNull(h.stage.adjust); h.close() }
    @Test fun floating() { val h = Harness { setMode(Posture.INNER_LAND, Mode.FLOAT) }; h.service.adjust(); h.settle(50); h.shot("adjust_float"); val w = h.keys.width; val y = h.keys.geometry!!.rowH * 2; h.drag(h.at(w - dp(3f), y), h.at(w + dp(40f), y)); assertEquals(w + dp(43f), h.keys.width.toFloat(), dp(3f)); h.press("完成"); h.type("nihao "); assertEquals("你好", h.text); h.close() }

    // ---- arithmetic
    private val split = Screen(Mode.SPLIT, 840f, 4f, true, 500f)
    @Test fun survivesStorage() { val a = Arrange(50f, 20f, 30f, 200f, 0f, 3f, 5f, listOf(Extra(Key(text = "h", hint = "-", more = listOf("-")), 400f, 60f, 50f, 50f), Extra(Key(K.LEFT), 400f, 110f, 40f, 40f)), 1.15f); val b = Arrange.fromJson(JSONObject(a.toJson().toString())); assertEquals(a.copy(extras = null), b.copy(extras = null)); assertEquals(listOf("h", ""), b.extras!!.map { it.key.text }); assertEquals(a.placed(split).map { it.second }, b.placed(split).map { it.second }) }
    @Test fun brokenStorageIsIgnored() { Prefs.init(org.robolectric.RuntimeEnvironment.getApplication()); for (s in listOf("", "{}", "{\"row\":-5}", "[1]")) { Prefs.sp.edit().putString("arr_il_s", s).commit(); Arranges.forget(); assertEquals(54f, Arranges.get(Posture.INNER_LAND, split, 0f).row, .1f) }; Prefs.sp.edit().clear().commit() }
    /** Whatever is dragged wherever, extra keys stay inside empty space, apart from each other, and usable. */
    @Test fun nothingEverOverlaps() {
        val rnd = kotlin.random.Random(5)
        for (mode in listOf(Mode.FULL, Mode.SPLIT, Mode.LEFT, Mode.RIGHT, Mode.FLOAT)) for (round in 0 until 40) { val s = Screen(mode, if (round % 2 == 0) 411f else 840f, 4f, round % 3 != 0, 500f); var a = Arranges.default(if (s.width < 500) Posture.OUTER_PORT else Posture.INNER_LAND, s, 0f)
            repeat(60) { if (rnd.nextInt(3) == 0) { val z = a.zones(s).random(rnd); if (z.w > 0 && z.h > 0) { val x = z.l + rnd.nextFloat() * z.w; val y = z.t + rnd.nextFloat() * z.h; a.place(Area(x - 25, y - 25, x + 25, y + 25), z, s, a.placed(s).map { it.second })?.let { a = a.copy(extras = a.keys(s) + a.extra(Key(text = "x"), it.area, s)) } } }
                else if (s.split && rnd.nextInt(4) == 0) a.bent(a.left.more(rnd.nextFloat() * 60 - 30), a.right.more(rnd.nextFloat() * 60 - 30), s)?.let { a = it }
                else a.drag(Edge.entries.random(rnd), rnd.nextFloat() * 160 - 80, s)?.let { a = it }
                val f = a.frames(s); val p = a.placed(s).map { it.second }; val w = a.width(s); assertEquals("none is lost", a.keys(s).size, p.size); assertTrue("$a", a.height(s) <= s.maxH + 1 && f.all { it.w >= Arrange.KEYS / (if (s.split) 2 else 1) - 1 && it.l >= -.1f && it.r <= w + .1f })
                for ((i, q) in p.withIndex()) { assertTrue("$q in $w", q.l >= -.1f && q.r <= w + .1f && q.t >= -.1f && q.b <= a.height(s) + .1f && q.w >= Arrange.MIN - .1f && q.h >= Arrange.MIN - .1f); for (k in f) assertTrue("mode $mode: key $q over $k", q.common(k) < 40f || !s.split && s.hand && a.extras == null); for (j in 0 until i) assertTrue("$q on ${p[j]}", q.common(p[j]) < q.w + q.h) } } } }
}
