package dev.typemore.ime

import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Bend
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Circle
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Screen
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Rows bent along the way of the thumbs, and changing the mode while the keyboard is being arranged. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class BendTest {
    @Before fun fresh() = Arranges.forget()
    private val split = Screen(Mode.SPLIT, 840f, 4f, true, 545f)
    private val most = Bend.NONE.more(90f)

    // ---- arithmetic
    @Test fun circles() { val rnd = kotlin.random.Random(4)
        for ((r, turn) in listOf(150f to 95f, 260f to 60f, 420f to 40f)) { val n = 60; val p = FloatArray(n * 2); for (i in 0 until n) { val t = Math.toRadians(5.0 + turn * (i / (n - 1f)).let { it * it }); p[i * 2] = 30 + r * sin(t).toFloat() + rnd.nextFloat() * 2 - 1; p[i * 2 + 1] = 400 - r * cos(t).toFloat() + rnd.nextFloat() * 2 - 1 }
            val c = Circle.through(p, n)!!; assertEquals(r, c.r, r * .08f); assertEquals(30f, c.x, r * .08f); assertEquals(400f, c.y, r * .08f) }
        assertTrue(Circle.through(FloatArray(80) { it * 3f }, 40).let { it == null || it.r > 2500f }); assertNull(Circle.through(FloatArray(20), 10)) }
    @Test fun staysWithinItsPlace() { val a = Arranges.default(Posture.INNER_LAND, split, 0f); val b = a.bent(most, most.times(.6f), split)!!; assertEquals(a.frames(split).map { it.l to it.r }, b.frames(split).map { it.l to it.r }); assertTrue(b.keysH(split) > a.keysH(split)); assertEquals("the space bar no longer takes the middle", b.keysH(split), b.zones(split)[2].b, .1f)
        assertEquals(a, b.bent(Bend.NONE, Bend.NONE, split)); assertNotNull(b.arches(split)); assertNull("only when split", b.arches(split.copy(mode = Mode.FULL)))
        val c = Arrange.fromJson(JSONObject(b.toJson().toString())); assertEquals(b.left.to, c.left.to, .01f); assertEquals(b.right.from, c.right.from, .01f); assertTrue(!a.toJson().has("bend"))
        val low = Screen(Mode.SPLIT, 891f, 4f, true, 190f); val d = Arranges.default(Posture.OUTER_LAND, low, 0f).bent(most, most, low)!!; assertTrue("no higher than allowed, and less bent for it: ${d.left}", d.height(low) <= 190.1f && d.left.turn in 3f..40f) }

    // ---- on the real views
    private fun corners(c: Cell, r: RectF): List<Pair<Float, Float>> { val a = Math.toRadians(c.rot.toDouble()); return listOf(r.left to r.top, r.right to r.top, r.right to r.bottom, r.left to r.bottom).map { (x, y) -> (c.x + (x - c.x) * cos(a) - (y - c.y) * sin(a)).toFloat() to (c.y + (x - c.x) * sin(a) + (y - c.y) * cos(a)).toFloat() } }
    /** How far two convex shapes are apart; negative when they overlap. */
    private fun apart(p: List<Pair<Float, Float>>, q: List<Pair<Float, Float>>): Float { var best = -1e9f
        for (s in listOf(p, q)) for (i in s.indices) { val (x0, y0) = s[i]; val (x1, y1) = s[(i + 1) % s.size]; val l = hypot(x1 - x0, y1 - y0); val nx = (y1 - y0) / l; val ny = -(x1 - x0) / l
            fun span(z: List<Pair<Float, Float>>) = z.map { it.first * nx + it.second * ny }
            val a = span(p); val b = span(q); best = maxOf(best, b.min() - a.max(), a.min() - b.max()) }; return best }
    private fun Harness.bend(l: Bend, r: Bend = l) { service.arranged(stage.arrange!!.bent(l, r, stage.screen)!!, true); settle(300) }
    private fun Harness.check(name: String) { val g = keys.geometry!!; val cs = g.cells.filter { it.key.code != K.HOLE }; val f = stage.arrange!!.frames(stage.screen); val h = dp(stage.arrange!!.keysH(stage.screen)); var least = 1e9f
        for ((i, c) in cs.withIndex()) { val p = corners(c, keys.face(c)); val z = f[c.half]
            for ((x, y) in p) assertTrue("$name: ${c.key.label}${c.key.code} at $x $y outside $z", x >= dp(if (c.half == 0 && Prefs.lang == Lang.JA) z.l * .1f else z.l) - 1 && x <= dp(z.r) + 1 && y >= -1 && y <= h + 1)
            for (j in 0 until i) { val d = apart(p, corners(cs[j], keys.face(cs[j]))); least = minOf(least, d); assertTrue("$name: ${c.key.label}${c.key.code} and ${cs[j].key.label}${cs[j].key.code} ${d / dp(1f)}", d > 0f) }
            for ((dx, dy) in listOf(0f to 0f, .32f to .3f, -.32f to .3f, .32f to -.3f, -.32f to -.3f)) { val (x, y) = at(c, dx, dy); assertTrue("$name: ${c.key.label}${c.key.code} hit at $dx $dy", g.hit(x, y) === c) } }
        println("$name: faces ${least / dp(1f)} dp apart, letters at least ${cs.filter { it.key.code == K.TEXT }.minOf { it.dw } / dp(1f)} x ${cs.filter { it.key.code == K.TEXT }.minOf { it.dh } / dp(1f)}") }
    @Test fun everyKeyboardBends() { val h = Harness { jaRomaji = false }
        for ((n, b) in listOf("most" to most, "half" to Bend.NONE.more(28f), "level_in" to Bend.of(8f, 46f))) { h.bend(b); h.shot("bend_$n"); h.check(n); if (n == "half") continue
            for (p in listOf(K.SYM, K.SYM2, K.SYM, K.NUM)) { h.tap(h.code(p)); h.settle(400); h.check("$n page $p"); if (n == "most") h.shot("bend_page${-p}") }; h.tap(h.code(K.ABC)); h.settle(400)
            repeat(2) { h.tap(h.code(K.LANG)); h.settle(400); h.check("$n language ${Prefs.lang}"); if (n == "most") h.shot("bend_lang${Prefs.lang}") }; h.tap(h.code(K.LANG)); h.settle(400) }; h.close()
        Arranges.forget(); val t = Harness { scheme = 5; numberRow = true }; t.bend(most); t.check("t9"); t.shot("bend_t9"); t.type("64426"); assertTrue("${t.cands()}", "你好" in t.cands()); t.close() }
    @Test fun typesAndGlides() { val h = Harness(); h.bend(most, most.times(.5f)); h.type("nihao "); assertEquals("你好", h.text); for (w in listOf("shijie", "zhongguo", "women", "jintian", "pengyou", "shurufa")) { h.edit.setText(""); h.start(); h.glide(w); h.type(" "); println("$w ${h.text}"); if (w == "shijie") assertEquals("世界", h.text) }
        h.tap(h.code(K.DEL)); h.settle(); val f = Harness { lang = Lang.JA; jaRomaji = false }; f.bend(most); f.flick(f.cell("か"), 0f, -.6f); f.flick(f.cell("な"), -.6f, 0f); assertTrue(f.cands().joinToString(), f.cands().any { it.startsWith("くに") || it == "国" }); f.close(); h.close() }
    @Test fun touchpadHasThePlace() { val h = Harness { pad = true }; h.bend(most); val y = h.keys.height * .4f; repeat(2) { h.touch(MotionEvent.ACTION_DOWN, h.keys.width / 2f, y); h.touch(MotionEvent.ACTION_UP, h.keys.width / 2f, y); h.settle(60) }; h.settle(600); val p = h.stage.pad!!; h.shot("bend_pad")
        for (c in h.keys.geometry!!.cells) for ((x, _) in corners(c, h.keys.face(c))) assertTrue(if (c.half == 0) x <= p.left + 1 else x >= p.right - 1); h.close() }

    // ---- while arranging
    private fun Harness.send(what: Int, vararg p: Pair<Float, Float>) { val t = SystemClock.uptimeMillis(); val e = if (p.size == 1) MotionEvent.obtain(t, t, what, p[0].first, p[0].second, 0) else MotionEvent.obtain(t, t, what, p.size, Array(p.size) { i -> MotionEvent.PointerProperties().apply { id = i } }, Array(p.size) { i -> MotionEvent.PointerCoords().apply { x = p[i].first; y = p[i].second } }, 0, 0, 1f, 1f, 0, 0, 0, 0); stage.adjust!!.dispatchTouchEvent(e); e.recycle(); settle(16) }
    private fun Harness.buttons(): Map<String, Any> { val v = stage.adjust!!; return (v.javaClass.getDeclaredMethod("buttons").apply { isAccessible = true }.invoke(v) as List<*>).associate { it!!.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(it) as String to it } }
    private fun Harness.press(name: String) { val b = buttons()[name] ?: error("no $name in ${buttons().keys}")
        fun f(n: String) = b.javaClass.getDeclaredField(n).apply { isAccessible = true }.getFloat(b)
        val p = (f("l") + f("r")) / 2 to f("cy"); assertTrue(p.first in 0f..stage.width.toFloat() && p.second > 0); send(MotionEvent.ACTION_DOWN, p); send(MotionEvent.ACTION_UP, p); settle(400) }
    private fun Harness.bow(i: Int): Pair<Float, Float> { val v = stage.adjust!!; @Suppress("UNCHECKED_CAST") return v.javaClass.getDeclaredMethod("bow", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(v, i) as Pair<Float, Float> }

    @Test fun pulledDown() { val h = Harness(); h.service.adjust(); h.settle(50); val p = h.bow(0); val was = h.stage.arrange!!
        h.send(MotionEvent.ACTION_DOWN, p); for (i in 1..10) h.send(MotionEvent.ACTION_MOVE, p.first to p.second + dp(4f) * i); h.shot("bend_pull"); h.send(MotionEvent.ACTION_UP, p.first to p.second + dp(40f)); val a = h.stage.arrange!!; assertTrue("${a.left}", a.left.turn in 25f..40f); assertEquals("both alike", a.left, a.right)
        h.press("撤销"); assertEquals(was.left, h.stage.arrange!!.left); h.press("完成"); h.close() }
    @Test fun drawnWithBothThumbs() { val h = Harness(); h.service.adjust(); h.settle(50); h.press("拇指弧度"); h.shot("bend_ask"); val g = h.stage; val bottom = g.keysY + dp(g.arrange!!.keysH(g.screen)); val w = g.width.toFloat()
        // The right thumb is longer and flatter than the left one.
        fun l(t: Float) = Math.toRadians(8.0 + 80 * t).let { dp(100f) + dp(180f) * sin(it).toFloat() to bottom - dp(30f) - dp(180f) * cos(it).toFloat() }
        fun r(t: Float) = Math.toRadians(-2.0 + 42 * t).let { w - dp(30f) - dp(330f) * sin(it).toFloat() to bottom + dp(130f) - dp(330f) * cos(it).toFloat() }
        h.send(MotionEvent.ACTION_DOWN, l(0f)); h.send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), l(0f), r(0f)); for (i in 1..30) h.send(MotionEvent.ACTION_MOVE, l(i / 30f), r(i / 30f)); h.shot("bend_drawing"); h.send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), l(1f), r(1f)); h.send(MotionEvent.ACTION_UP, l(1f)); h.shot("bend_drawn")
        val a = h.stage.arrange!!; println("${a.left} ${a.right}"); assertTrue(a.left.turn > a.right.turn + 8 && a.right.turn > 15); h.press("划好了"); h.shot("bend_done"); h.press("完成"); h.check("drawn"); h.type("nihao "); assertEquals("你好", h.text); h.close()
        Arranges.forget(); assertEquals("kept", a.left.to, Arranges.get(Posture.INNER_LAND, split, 0f).left.to, .1f) }
    @Test fun strokesThatAreNoArc() { val h = Harness(); h.service.adjust(); h.settle(50); h.press("拇指弧度"); val x = dp(100f); val y = h.stage.keysY + dp(60f); fun draw(f: (Float) -> Pair<Float, Float>) { h.send(MotionEvent.ACTION_DOWN, f(0f)); for (i in 1..20) h.send(MotionEvent.ACTION_MOVE, f(i / 20f)); h.send(MotionEvent.ACTION_UP, f(1f)) }
        draw { x + dp(20f) * it to y }; assertTrue(h.stage.arrange!!.left.flat); draw { x + dp(150f) * it to y + dp(80f) * it }; assertTrue(h.stage.arrange!!.left.flat); draw { t -> val a = Math.toRadians(80.0 * t); x + dp(150f) - dp(150f) * cos(a).toFloat() to y + dp(150f) * sin(a).toFloat() }; assertTrue("the wrong way round: ${h.stage.arrange!!.left}", h.stage.arrange!!.left.flat); h.close() }
    @Test fun otherModes() { val h = Harness(); val at = Posture.INNER_LAND; h.service.adjust(); h.settle(50); h.press("单手"); assertEquals(Prefs.lastHand, Prefs.mode(at)); assertTrue("no arcs for one hand", "拇指弧度" !in h.buttons()); h.shot("shape_hand"); val hand = Prefs.mode(at); h.press("单手"); assertTrue(Prefs.mode(at) != hand && h.stage.screen.hand)
        h.press("标准"); h.shot("shape_full"); assertEquals(Mode.FULL, Prefs.mode(at)); h.press("撤销"); assertTrue(h.stage.screen.hand); h.press("撤销"); h.press("撤销"); assertEquals(Mode.SPLIT, Prefs.mode(at)); assertTrue(!Arranges.changed(at, Mode.SPLIT)); assertEquals("only this screen", Mode.SPLIT, Prefs.mode(Posture.INNER_PORT)); assertEquals(Mode.FULL, Prefs.mode(Posture.OUTER_PORT))
        h.press("标准"); h.press("完成"); h.type("nihao "); assertEquals("你好", h.text); h.close() }
    @Test @Config(sdk = [34], qualifiers = OUTER) fun narrowScreen() { val h = Harness(); h.service.adjust(); h.settle(50); h.shot("shape_narrow"); h.press("分体"); h.shot("shape_narrow_split"); h.press("拇指弧度"); h.press("划好了"); h.press("完成"); h.bend(most); h.check("narrow"); h.shot("bend_narrow"); h.close() }
}
