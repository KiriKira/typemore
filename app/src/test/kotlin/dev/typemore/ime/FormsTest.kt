package dev.typemore.ime

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.settings.LayoutEditorActivity
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.ui.dp
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every kind of keyboard has a layout and, if wanted, sizes of its own, and a key of the layout is changed by tapping it. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class FormsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun clean() { Prefs.init(app); Prefs.sp.edit().clear().commit(); Arranges.forget(); java.io.File(app.filesDir, "layouts.json").delete(); Layouts::class.java.getDeclaredField("customs").apply { isAccessible = true }.set(Layouts, null) }
    private fun main(l: Int = Lang.ZH, p: Posture = Posture.OUTER_PORT) = Layouts.main(app, l, p)
    private fun mine(f: Form, name: String) = Layouts.own(Layouts.standard(f), name).let { Layout(name, name, it.kind, it.rows, it.units, true, it.halves) }.also { Layouts.save(app, it) }

    @Test fun eachHasItsOwn() {
        mine(Form.PINYIN, "a"); mine(Form.NINE, "b"); mine(Form.ZHUYIN, "c"); mine(Form.KANA, "d")
        Prefs.setLayoutId(Form.PINYIN, false, "a"); Prefs.setLayoutId(Form.NINE, false, "b"); Prefs.setLayoutId(Form.ZHUYIN, false, "c"); Prefs.setLayoutId(Form.KANA, false, "d")
        assertEquals("a", main().id); Prefs.setScheme(Posture.OUTER_PORT, 5); assertEquals("b", main().id); assertEquals("zh_t9", main(p = Posture.INNER_LAND.also { Prefs.setScheme(it, 5) }).id)
        assertEquals("b", main(Lang.HANT).id); Prefs.zhuyin = true; assertEquals("c", main(Lang.HANT).id); assertEquals("ja_romaji", main(Lang.JA).id); Prefs.jaRomaji = false; assertEquals("d", main(Lang.JA).id); assertEquals("en_qwerty", main(Lang.EN).id)
        Layouts.delete(app, "b"); assertEquals("zh_t9", main().id)
    }
    /** What was chosen before there were forms holds until something else is. */
    @Test fun chosenBefore() {
        mine(Form.PINYIN, "a"); mine(Form.ROMAJI, "j"); Prefs.sp.edit().putString("layout_0_o", "a").putString("layout_2_o", "j").commit()
        assertEquals("a", main().id); Prefs.setScheme(Posture.OUTER_PORT, 5); assertEquals("digits are typed there", "zh_t9", main().id); Prefs.setScheme(Posture.OUTER_PORT, 1); assertEquals("a", main().id); assertEquals("j", main(Lang.JA).id); Prefs.zhuyin = true; assertEquals("zh_zhuyin", main(Lang.HANT).id)
        Prefs.setLayoutId(Form.PINYIN, false, null); assertEquals("zh_qwerty", main().id); assertEquals("j", main(Lang.JA).id)
    }
    @Test fun halvesAreKept() { for (f in listOf(Form.NINE, Form.KANA)) { val a = mine(f, "x${f.id}"); val b = Layout.fromJson(JSONObject(a.toJson().toString())); val h = b.halves!!; assertEquals(a.toJson().toString(), b.toJson().toString()); assertEquals(a.halves!!.first.map { it.at to it.bleed }, h.first.map { it.at to it.bleed }) } }

    @Test fun sizesOfTheirOwn() {
        val s = dev.typemore.ime.layout.Screen(Mode.FULL, 411f, 4f, true, 550f); fun get(f: Form) = Arranges.get(Posture.OUTER_PORT, s, 0f, f).row
        val a = Arranges.get(Posture.OUTER_PORT, s, 0f)
        fun put(r: Float, f: Form) = Arranges.put(Posture.OUTER_PORT, Mode.FULL, a.copy(row = r), f)
        put(50f, Form.PINYIN); assertEquals("all of them", 50f, get(Form.NINE), 0f); Prefs.perForm = true; assertEquals("begins with what there was", 50f, get(Form.NINE), 0f)
        put(60f, Form.NINE); assertEquals(60f, get(Form.NINE), 0f); assertEquals(50f, get(Form.PINYIN), 0f); Arranges.forget(); assertEquals(60f, get(Form.NINE), 0f); Prefs.perForm = false; assertEquals(50f, get(Form.NINE), 0f); Prefs.perForm = true; Arranges.clear(); assertEquals(a.row, get(Form.NINE), 0f)
    }
    @Test fun sizesOnTheKeyboard() { val h = Harness { perForm = true }; val a = h.stage.arrange!!; h.service.arranged(a.copy(row = a.row + 9f), true); h.settle(300); val high = h.keys.height; h.service.language(Lang.EN); h.settle(500); assertTrue(h.keys.height < high); h.service.language(Lang.ZH); h.settle(500); assertEquals(high, h.keys.height); h.close() }

    // ---- a key of the layout

    private fun Harness.finger(x: Float, y: Float) { for (w in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, w, x, y, 0); stage.adjust!!.dispatchTouchEvent(e); e.recycle(); settle(16) } }
    private fun Harness.tapped(k: Key) { val c = keys.geometry!!.cells.first { it.key === k }; finger(stage.keysX + c.x - c.w * .2f, stage.keysY + c.y) }
    private fun Harness.buttons(): List<Pair<String, Any>> { val v = stage.adjust!!; return (v.javaClass.getDeclaredMethod("buttons").apply { isAccessible = true }.invoke(v) as List<*>).map { it!!.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(it) as String to it } }
    private fun Harness.press(name: String) { val b = buttons().first { it.first == name }.second; fun f(n: String) = b.javaClass.getDeclaredField(n).apply { isAccessible = true }.getFloat(b)
        finger((f("l") + f("r")) / 2, f("cy")) }
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun Activity.press(t: String) { var v = views(window.decorView).filterIsInstance<TextView>().first { it.text.toString() == t } as View; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick() }
    private fun Any.call(n: String, vararg a: Any?): Any? = javaClass.declaredMethods.first { it.name == n && it.parameterCount == a.size }.apply { isAccessible = true }.invoke(this, *a)
    private fun editor(i: Intent) = Robolectric.buildActivity(LayoutEditorActivity::class.java, i).setup().get()

    @Test fun fromTheKeyboard() {
        val h = Harness(); h.service.adjust(); h.settle(50); assertTrue(h.buttons().none { it.first == "编辑这个键" }); val m = h.cell("m").key; h.tapped(m); h.shot("adjust_key"); h.tapped(m); assertTrue("again lets go of it", h.buttons().none { it.first == "编辑这个键" }); h.tapped(m); h.press("编辑这个键"); assertNull(h.stage.adjust)
        val i = shadowOf(h.service).nextStartedActivity; assertEquals(LayoutEditorActivity::class.java.name, i.component!!.className); val e = editor(i); assertEquals("m", (e.call("key") as Key).text); assertTrue("nothing changes until it is saved", Layouts.custom(app).isEmpty())
        e.call("edit", { k: Key -> k.copy(more = listOf("→")) }); e.press("保存"); val own = Layouts.custom(app).single(); assertEquals("我的中文全键盘", own.name); assertEquals(own.id, Prefs.layoutId(Form.PINYIN, false)); assertNull("the other screen", Prefs.layoutId(Form.PINYIN, true)); h.start(); h.settle(300); assertEquals(listOf("→"), h.cell("m").key.more)
        // The next time it is that one which is changed.
        h.service.adjust(); h.settle(50); h.tapped(h.cell("n").key); h.press("编辑这个键"); val j = shadowOf(h.service).nextStartedActivity; assertEquals(own.id, j.getStringExtra("id")); val f = editor(j); f.call("edit", { k: Key -> k.copy(more = listOf("←")) }); f.press("保存"); assertEquals(1, Layouts.custom(app).size); h.close()
        Prefs.setLayoutId(Form.PINYIN, false, null); assertEquals("zh_qwerty", main().id)
    }
    /** A split nine-key keyboard has rows of its own, made of the same keys. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun fromOneOfTheHalves() {
        val h = Harness { setScheme(Posture.INNER_LAND, 5) }; h.service.adjust(); h.settle(50); val k = h.keys.geometry!!.cells.first { it.key.label == "ABC" }.key; h.tapped(k); h.press("编辑这个键"); val e = editor(shadowOf(h.service).nextStartedActivity); assertEquals("ABC", (e.call("key") as Key).label)
        e.call("edit", { q: Key -> q.copy(more = listOf("二")) }); e.press("保存"); h.start(); h.settle(300); assertEquals("zh_t9 of one's own", Prefs.layoutId(Form.NINE, true), h.keys.geometry!!.layout.id); val both = h.keys.geometry!!.cells.filter { it.key.label == "ABC" }; assertTrue(both.size == 2 && both.all { it.key.more == listOf("二") }); h.shot("forms_nine"); h.type("64426 "); assertEquals("你好", h.text); h.close()
    }
    @Test fun semicolonStaysTucked() { Prefs.setScheme(Posture.OUTER_PORT, 3); val l = main(); val e = editor(LayoutEditorActivity.ask(app, l, Lang.ZH, Posture.OUTER_PORT, l.rows[1].keys.last())); assertEquals(";", (e.call("key") as Key).text); e.call("edit", { k: Key -> k.copy(more = listOf("x")) }); e.press("保存"); assertTrue(main().rows[1].tuck); assertEquals(K.TEXT, main().rows[1].keys.last().code) }
    @Test fun settingsPage() { Prefs.langs = 15; Prefs.zhuyin = true; mine(Form.PINYIN, "我的 A"); val a = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "layouts")).setup().get(); val t = views(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }; for (s in listOf("中文全键盘", "中文九宫格", "注音键盘", "英语全键盘", "日语罗马字全键盘", "日语 12 键")) assertTrue("$s in $t", s in t) }
}
