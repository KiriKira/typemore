package dev.typemore.ime

import android.content.Intent
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.engine.Native
import dev.typemore.ime.ime.Habits
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.K
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.ui.TouchModel
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/** What is learned from touches, where the borders between keys go with it, and the pages that show it. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class TouchTest {
    /** What other tests have counted. */ @org.junit.Before fun fresh() = Habits.drop()
    private val Harness.model get() = keys.touches
    private fun Harness.learn(key: String, dx: Float, dy: Float, times: Int = 200) { val c = cell(key); val (x, y) = at(c, dx, dy); repeat(times) { model.saw(c, x, y, it * 10_000L) }; model.other() }
    private fun Harness.aim(c: Cell, dx: Float, dy: Float = 0f): String { val (x, y) = at(c, dx, dy); val g: Geometry = keys.geometry!!; return model.aim(g, g.hit(x, y)!!, x, y).key.text }

    /** Whoever has not typed yet gets exactly the keys that are drawn. */
    @Test fun nothingKnown() { val h = Harness(); val g = h.keys.geometry!!; var y = 1f; while (y < g.h) { var x = 1f; while (x < g.w) { val c = g.hit(x, y); if (c != null) assertSame(c, h.model.aim(g, c, x, y)); x += 3f }; y += 3f }; h.close() }
    @Test fun borders() { val h = Harness(); val f = h.cell("f"); val g = h.cell("g"); h.learn("f", .15f, 0f); h.learn("g", .15f, 0f); assertEquals("the left edge of g belongs to f now", "f", h.aim(g, -.45f)); assertEquals("f", h.aim(f, .49f)); assertEquals("g", h.aim(g, -.35f)); assertEquals("g", h.aim(g, 0f)); assertEquals("the other border is only half moved", "g", h.aim(g, .45f))
        // As far as it goes, and never further, however far off somebody hits.
        h.learn("f", .4f, 0f, 500); h.learn("g", .4f, 0f, 500); assertEquals("g", h.aim(g, -(.5f - TouchModel.BAND) + .01f)); h.model.forget(); assertEquals("g", h.aim(g, -.45f))
        // Low thumbs: the upper edge of a row belongs to the one above.
        h.learn("g", 0f, .15f); h.learn("t", 0f, .15f); h.learn("y", 0f, .15f); assertTrue(h.aim(g, 0f, -.45f) in "ty"); assertEquals("g", h.aim(g, 0f, .45f)); assertEquals("g", h.aim(g, 0f, 0f)); h.close() }
    /** Keys that are no letters have fixed borders, and the switch has all of them fixed. */
    @Test fun fixed() { val h = Harness(); for (k in listOf("z", "m", "b", "v")) h.learn(k, -.15f, .15f); val s = h.code(K.SPACE); val (x, y) = h.at(s, 0f, -.48f); val g = h.keys.geometry!!; assertSame(s, h.model.aim(g, s, x, y))
        h.learn("f", .15f, 0f); h.learn("g", .15f, 0f); val c = h.cell("g"); h.tap(c, -.45f, 0f); h.settle(); assertTrue(h.cands().toString(), h.cands()[0] in listOf("非", "发", "飞", "分", "放", "副", "福", "法", "房")); h.type(" "); Prefs.adapt = false; h.tap(c, -.45f, 0f); h.settle(); val v = h.cands(); h.del(); h.tap(c); h.settle(); assertEquals(v, h.cands()); h.close() }

    private fun Harness.del() { tap(code(K.DEL)); settle(1) }
    @Test fun slips() { val h = Harness(); fun n(a: Char, b: Char): Int { h.model.save(); return TouchModel.slips()[(a - 'a') * TouchModel.KEYS + (b - 'a')] ?: 0 }
        h.type("f"); h.del(); h.type("g"); assertEquals(1, n('f', 'g')); assertEquals(0, n('g', 'f')); h.del(); h.type("p"); assertEquals("not beside it", 0, n('g', 'p')); h.type("t"); h.settle(2100); h.del(); h.type("y"); assertEquals("a change of mind", 0, n('t', 'y'))
        h.type("t"); h.del(); h.settle(2100); h.type("y"); assertEquals(0, n('t', 'y')); h.type("et"); h.del(); h.del(); h.type("r"); assertEquals("two were taken back", 0, n('e', 'r')); h.type("e "); h.del(); h.type("r"); assertEquals("the space was", 0, n('e', 'r')); h.type("e"); h.del(); h.type("r"); assertEquals(1, n('e', 'r')); h.close() }
    /** What was stored by earlier versions still counts, and what is stored is read as it was. */
    @Test fun stored() { val h = Harness(); Prefs.sp.edit().putString("touch_op", (0 until 126).joinToString(",") { if (it == 0) "0.100" else "0.000" }).commit(); h.model.reload(); val a = h.cell("a"); assertEquals(.01f, h.model.dist(a, a.x, a.y), 1e-4f); assertTrue(TouchModel.known().isEmpty())
        h.learn("a", .1f, .1f, 30); h.model.save(); val m = TouchModel.read("op"); assertEquals(29, m.n[0]); assertEquals(.1f, m.o[0], .002f); assertEquals(listOf("op"), TouchModel.known()); assertEquals(m.toString(), TouchModel.Marks(m.toString()).toString())
        for (s in listOf("", ";;", "NaN,x,1e9;-4,x;NaN,-3", ",".repeat(999))) TouchModel.Marks(s).run { assertTrue(o.all { it in -.18f..18f }); assertTrue(n.all { it >= 0 } && v.all { it >= 0f }) }; h.close() }
    /** Strokes teach where their letters are drawn once their word is written, apart from what taps teach, and the engine hears of it. */
    @Test fun strokes() {
        val h = Harness(); fun off(w: String) { h.swipe(w.map { h.at(h.cell(it.toString()), .25f, .2f) }) }
        fun marks(): TouchModel.Marks { h.settle(); h.model.save(); return TouchModel.read("op~") }
        off("women"); assertTrue("not chosen yet", marks().empty); h.type(" "); assertEquals("我们", h.text); var m = marks(); assertEquals(listOf(1, 1, 1, 1, 1), "women".map { m.n[it - 'a'] }); val x = "women".map { m.o[(it - 'a') * 2] }.average(); val y = "women".map { m.o[(it - 'a') * 2 + 1] }.average(); assertTrue("$x $y", x in .12..0.35 && y in .08..0.3); assertTrue("taps are another matter", (0 until 26).all { TouchModel.read("op").o[it * 2] == 0f })
        // How it was drawn, too: one stroke, four ways between letters and the time they took. It survives being stored, and nonsense does not.
        assertEquals(1f, m.moves[0], 0f); assertEquals(4f, m.moves[5], 0f); assertTrue("${m.moves.toList()}", m.moves[6] / m.moves[5] in 1f..8f); assertArrayEquals(m.moves, h.model.lean().copyOfRange(78, 78 + TouchModel.MOVES), 1e-3f); assertEquals(m.toString(), TouchModel.Marks(m.toString(), .35f).toString()); assertEquals(0f, TouchModel.Marks(";;;1,NaN,1,1,1,1,1").moves.sum(), 0f)
        // Taken back at once: that was not it.
        off("women"); h.type(" "); h.settle(); h.del(); m = marks(); assertEquals(1, m.n['w' - 'a']); val a = h.model.lean(); assertSame(a, h.model.lean()); assertEquals(m.o[('w' - 'a') * 2], a[('w' - 'a') * 2], 1e-3f); assertEquals(1f, a[52 + ('w' - 'a')], 0f)
        Prefs.adapt = false; assertTrue(h.model.lean().all { it == 0f }); Prefs.adapt = true; h.model.forget(); assertTrue(h.model.lean().all { it == 0f }); h.close()
        val s = Settings("touch"); s.shot("touch_strokes"); assertTrue(s.says().toString(), s.says().any { "滑行输入" in it }); s.end()
        val p = Harness(InputType.TYPE_CLASS_TEXT, android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING); p.glide("women"); p.type(" "); p.settle(); assertTrue(p.model.lean().all { it == 0f }); p.close() }
    /** Every way to hold the phone has its own strokes, and the engine hears of the others and whose hand they are of. */
    @Test fun hands() {
        assertEquals(listOf(0, 1, 1, 0, 0, 2, 2, 2, 2), listOf("opl" to "opl", "opl" to "opr", "opr" to "ipl", "opr" to "olr", "ips" to "opb", "op" to "opr", "ops" to "opl", "opl" to "ip", "op" to "ip").map { TouchModel.whose(it.first, it.second) }); val one = 78 + TouchModel.MOVES
        val h = Harness(); h.glide("women"); h.type(" "); h.settle(); assertEquals(one, h.model.lean().size); val own = h.model.lean()
        h.model.use("opl"); var a = h.model.lean(); assertEquals(one * 2 + 1, a.size); assertTrue(a.take(one).all { it == 0f }); assertEquals(2f, a[one], 0f); assertArrayEquals(own, a.copyOfRange(one + 1, a.size), 2e-3f); assertSame(a, h.model.lean())
        h.model.slid(FloatArray(TouchModel.MOVES + 3) { if (it == 0) 1f else if (it > TouchModel.MOVES) .2f else 0f }); h.model.use("opr"); a = h.model.lean(); assertEquals(one * 3 + 2, a.size); assertEquals(setOf(1f, 2f), setOf(a[one], a[one * 2 + 1])); assertTrue("not what this hand did", a.take(one).all { it == 0f })
        h.model.forget(); assertEquals(one, h.model.lean().size); h.close() }
    @Test fun passwords() { for (t in listOf(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_CLASS_TEXT)) { val h = Harness(t); h.type("qwer"); h.del(); h.type("t"); h.close(); assertEquals(t == InputType.TYPE_CLASS_TEXT, TouchModel.known().isNotEmpty()); assertEquals(t == InputType.TYPE_CLASS_TEXT, Habits.over(1).keys > 0); assertEquals(t == InputType.TYPE_CLASS_TEXT, TouchModel.slips().isNotEmpty()) } }

    /** Whoever hits the keys close to the middle rarely meant another, whoever scatters often did. A handful of touches says nothing yet. */
    @Test fun spread() { val h = Harness(); val c = h.cell("f"); val r = java.util.Random(4); fun after(n: Int, s: Double): Float { h.model.forget(); repeat(n) { val (x, y) = h.at(c, (r.nextGaussian() * s).toFloat(), (r.nextGaussian() * s * .75).toFloat()); h.model.saw(c, x, y, it * 10_000L) }; h.model.other(); return h.model.spread(.38f) }
        assertEquals(.38f, after(0, .1), 0f); assertEquals(.38f, after(10, .1), .02f); assertEquals(.25f, after(4000, .1), .02f); assertEquals(.29f, after(4000, .2), .04f); assertEquals(.5f, after(4000, .6), 0f); h.close() }
    /** Only how often it happened is kept, and nothing of it from passwords. */
    @Test fun mixedSounds() { val h = Harness(); h.type("lihao"); repeat(5) { h.del() }; h.type("nihao "); h.type("shijie "); h.settle(); h.close(); val s = Habits.sounds(); assertEquals(4, s.syllables); assertEquals(1, s.mixed[3]); assertEquals(1, s.seen[3]); assertEquals(1, s.mixed.sum()); assertEquals(1, s.seen[2]); assertTrue(TouchModel.known().none { it == "sounds" })
        TypemoreService.clearTouch {}; assertEquals(0, Habits.sounds().syllables); val k = Harness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD); k.type("nihao "); k.settle(); k.close(); assertEquals(0, Habits.sounds().syllables) }
    @Test fun habits() { val h = Harness(); h.type("nihao "); h.type("shijie"); h.settle(); h.ctl.select(1); h.settle(); h.type("a"); h.del(); h.close(); val d = Habits.over(7); assertEquals(12, d.keys); assertEquals(1, d.back); assertEquals(2, d.picks); assertEquals(1, d.first); assertEquals(0, Habits.over(7, 7).keys)
        val today = java.time.LocalDate.now().toEpochDay(); Prefs.days = (1L..90L).joinToString(";") { "${today - 91 + it},10,1,5,4" } + ";junk;1,2,3"; Habits.drop(); assertEquals(70, Habits.over(7, 7).keys); Habits.key(); Habits.save(); val l = Habits.read(); assertEquals(Habits.DAYS, l.size); assertEquals(1, l.last().keys) }

    // ---- the pages
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private inner class Settings(page: String) { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", page)).setup(); val root: View get() = c.get().window.decorView
        fun idle() = shadowOf(Looper.getMainLooper()).idle(); fun says() = all(root).filterIsInstance<TextView>().map { it.text.toString() }
        fun until(what: String, f: () -> Boolean) { val end = System.nanoTime() + 8_000_000_000; while (!f()) { check(System.nanoTime() < end) { "$what: ${says()}" }; Thread.sleep(5); idle() } }
        fun tap(s: String) { var v = all(root).last { it !is EditText && (it as? TextView)?.text?.toString() == s }; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick(); idle() }
        fun pick(i: Int) { shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(i); idle() }
        fun shot(n: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; idle(); val b = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888); root.draw(android.graphics.Canvas(b)); java.io.File(dir, "$n.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        fun end() { c.pause().stop().destroy() } }
    @Test fun touchPage() { val h = Harness(); val s0 = Settings("touch"); assertTrue(s0.says().toString(), "还没有记录，打一会儿字再来看。" in s0.says()); assertFalse("清除触摸习惯" in s0.says()); s0.end(); val r = java.util.Random(4); for (k in "qwertyuiopasdfghjklzxcvbnm") { val c = h.cell("$k"); val side = (c.x / h.keys.width - .5f) * .2f; repeat(40) { val (x, y) = h.at(c, side + r.nextGaussian().toFloat() * .13f, .1f + r.nextGaussian().toFloat() * .12f); h.model.saw(c, x, y, it * 10_000L) } }
        repeat(6) { h.type("f"); h.del(); h.type("g"); h.del(); h.type("i"); h.del(); h.type("o"); h.del() }; val today = java.time.LocalDate.now().toEpochDay(); h.close(); Prefs.days = "${today - 9},900,81,200,150;$today,1200,72,300,249"
        val s = Settings("touch"); s.shot("touch_page"); val t = s.says(); for (x in listOf("6.0%", "83.0%", "再往前 7 天：9.0%", "想点 g，点成了 f", "清除触摸习惯")) assertTrue("$x in $t", x in t); s.tap("清除触摸习惯"); ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick(); s.until("gone") { "还没有记录，打一会儿字再来看。" in s.says() }; assertEquals(0, Habits.over(30).keys); assertTrue(TouchModel.known().isEmpty() && TouchModel.slips().isEmpty()); s.end() }
    /** While the keyboard runs, which has the files open, and after it. */
    @Test fun wordsPage() { for (alive in listOf(true, false)) { val app = RuntimeEnvironment.getApplication(); val h = Harness(); h.ctl.clearLearned {}; repeat(2) { h.type("women "); h.type("shijie ") }; h.settle(); assertEquals("我们世界我们世界", h.text); h.service.onFinishInputView(true); h.settle(); val s0 = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { s0.countDown() }; s0.await(); if (!alive) h.service.onDestroy()
        val s = Settings("learned"); s.until("words") { "我们" in s.says() }; s.shot("learned_page"); assertTrue(s.says().toString(), "wo men" in s.says() && "世界" in s.says()); val e = all(s.root).filterIsInstance<EditText>().first(); e.setText("shij"); s.until("found") { "我们" !in s.says() && "世界" in s.says() }; e.setText("xyz"); s.until("none") { "没有匹配的词。" in s.says() }; e.setText("")
        s.until("all") { "我们" in s.says() }; s.tap("世界"); s.pick(1); s.until("blocked") { "不再推荐的词" in s.says() && "shi jie" !in s.says() }; s.shot("learned_blocked"); s.tap("我们"); s.pick(0); s.until("deleted") { "我们" !in s.says() }; if (alive) { h.start(); h.type("shijie"); h.settle(); assertFalse(h.cands().toString(), "世界" in h.cands()); h.ctl.clearComposing(); h.settle() }
        s.tap("世界"); s.pick(0); s.until("back") { "世界" !in s.says() }; if (alive) { h.type("shijie"); h.settle(); assertTrue(h.cands().toString(), "世界" in h.cands()); h.close() }; assertEquals("", Native.learned(app.filesDir.path, "", 9)); s.end() } }
}
