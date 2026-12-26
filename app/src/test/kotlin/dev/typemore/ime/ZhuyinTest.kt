package dev.typemore.ime

import android.app.Activity
import android.content.Intent
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.settings.SettingsScreen
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Zhuyin for traditional Chinese, in the standard arrangement. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class ZhuyinTest {
    private fun keyboard(more: Prefs.() -> Unit = {}) = Harness { langs = 9; lang = Lang.HANT; zhuyin = true; more() }

    @Test fun types() {
        val h = keyboard(); h.shot("zhuyin"); h.type("ㄨㄛˇㄇㄣ"); h.shot("zhuyin_typing"); assertEquals("我們", h.cands()[0]); h.type(" ㄖㄨㄢˇㄊㄧˇ "); assertEquals("我們軟體", h.text)
        h.tap(h.cell("ˇ")); h.settle(); assertEquals("a tone on its own is not text", "我們軟體", h.text); h.type("ㄋㄧˇ"); h.tap(h.cell("？")); h.settle(); assertEquals("我們軟體你？", h.text)
        h.type("ㄅㄧㄤˋ"); h.tap(h.code(K.DEL)); h.settle(); h.tap(h.code(K.ENTER)); h.settle(); assertEquals("我們軟體你？ㄅㄧㄤ", h.text); h.close()
    }
    /** What stands where on a computer: 1qaz, 2wsx and so on are columns. */
    @Test fun arrangement() {
        val h = keyboard(); val g = h.keys.geometry!!; fun rows() = g.cells.filter { it.key.code == K.TEXT || it.key.code == K.DEL }.groupBy { it.t }.toSortedMap().values.map { r -> r.sortedBy { it.l } }
        assertEquals(listOf("ㄅㄉˇˋㄓˊ˙ㄚㄞㄢㄦ", "ㄆㄊㄍㄐㄔㄗㄧㄛㄟㄣ？", "ㄇㄋㄎㄑㄕㄘㄨㄜㄠㄤ！", "ㄈㄌㄏㄒㄖㄙㄩㄝㄡㄥ"), rows().take(4).map { r -> r.joinToString("") { it.key.text } }); assertEquals(K.DEL, rows()[3].last().key.code)
        for (i in 0..10) assertEquals(1, rows().take(4).map { Math.round(it[i].cx) }.distinct().size); assertEquals("1234567890", rows()[0].joinToString("") { it.key.hint }); h.close()
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun split() {
        val h = keyboard(); h.shot("zhuyin_split"); val g = h.keys.geometry!!; val b = g.cells.filter { it.key.near != 0 }; assertEquals(1, b.map { Math.round(it.w) }.distinct().size); assertEquals("ㄗㄘㄙ", b.filter { c -> b.count { it.key.text == c.key.text } == 2 }.map { it.key.text }.distinct().joinToString(""))
        h.type("ㄊㄞˊㄨㄢ "); assertTrue(h.text, h.text in listOf("台灣", "臺灣")); h.close()
        val d = keyboard { dupKeys = false; mixEnglish = false }; assertEquals(37, d.keys.geometry!!.cells.count { it.key.near != 0 }); d.close()
    }
    @Test fun onlyTheTraditional() {
        val h = keyboard { langs = 11; scheme = 5 }; h.tap(h.code(K.SYM)); h.settle(); assertEquals("注音", h.code(K.ABC).key.label); h.tap(h.code(K.SYM2)); h.settle(); assertEquals("注音", h.code(K.ABC).key.label); h.tap(h.code(K.ABC)); h.settle()
        h.tap(h.code(K.LANG)); h.settle(); assertEquals(Lang.ZH, Prefs.lang); assertEquals(Layout.Kind.T9, h.keys.current!!.kind); h.type("64426 "); assertEquals("你好", h.text); h.close()
        // It is off at first, and what was chosen for pinyin is still there when it is off again.
        val p = Harness { langs = 9; lang = Lang.HANT }; assertEquals(Layout.Kind.QWERTY, p.keys.current!!.kind); Prefs.zhuyin = true; p.settle(); assertEquals(Layout.Kind.ZHUYIN, p.keys.current!!.kind); p.type("ㄋㄧㄏㄠ "); assertEquals("你好", p.text); Prefs.zhuyin = false; p.settle(); p.type("women "); assertEquals("你好我們", p.text); p.close()
    }
    /** Passwords need letters. */
    @Test fun passwords() { val h = Harness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) { langs = 9; lang = Lang.HANT; zhuyin = true }; assertEquals(Layout.Kind.QWERTY, h.keys.current!!.kind); h.close() }
    /** Between two keys the engine hears of both. */
    @Test fun nextToTheKey() { val h = keyboard(); h.type("ㄖㄨㄢㄊ"); h.tap(h.cell("ㄛ"), -.47f); h.settle(); assertTrue(h.cands().toString(), h.cands().take(3).contains("軟體")); h.close() }
    @Test fun extraKeys() { val z = keyboard().run { keys.current!!.also { close() } }; val q = Layouts.builtin[0]; for (t in listOf("ㄅ", "ˇ")) { assertNotNull(Layouts.extra(Key(text = t), z, Lang.HANT)); assertNull(Layouts.extra(Key(text = t), q, Lang.ZH)) }; assertNull(Layouts.extra(Key(text = "a"), z, Lang.HANT)); assertEquals("，", Layouts.extra(Key(text = "，"), z, Lang.HANT)!!.text) }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    @Test fun inTheSettings() {
        Prefs.init(RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().commit(); val a: Activity = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "input")).setup().get(); shadowOf(android.os.Looper.getMainLooper()).idle()
        fun row(t: String): View { var v: View = all(a.window.decorView).filterIsInstance<TextView>().first { it.text == t }; while (!v.hasOnClickListeners()) v = v.parent as View; return v }
        assertFalse(row("注音键盘").isShown); row("繁體中文").performClick(); assertTrue(row("注音键盘").isShown); row("注音键盘").performClick(); assertTrue(Prefs.zhuyin); row("繁體中文").performClick(); assertFalse(row("注音键盘").isShown)
    }
}
