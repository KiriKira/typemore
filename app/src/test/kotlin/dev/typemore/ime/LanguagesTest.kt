package dev.typemore.ime

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.layout.K
import dev.typemore.ime.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/** Which languages are typed, in which order, and traditional Chinese beside the simplified. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class LanguagesTest {
    private fun Harness.next(): Int { tap(code(K.LANG)); settle(); return Prefs.lang }

    @Test fun threeOfThemAtFirst() { val h = Harness(); assertEquals(listOf(Lang.ZH, Lang.EN, Lang.JA), Prefs.languages); assertEquals(listOf(Lang.EN, Lang.JA, Lang.ZH), List(3) { h.next() }); h.close() }
    @Test fun theKeyFollowsTheOrder() { val h = Harness { order = listOf(Lang.JA, Lang.HANT, Lang.EN, Lang.ZH); langs = 15; lang = Lang.JA }; assertEquals(listOf(Lang.HANT, Lang.EN, Lang.ZH, Lang.JA), List(4) { h.next() }); h.close() }
    @Test fun startsWithTheFirst() {
        val h = Harness(); h.next(); assertEquals(Lang.EN, Prefs.lang); Prefs.order = listOf(Lang.JA, Lang.EN, Lang.ZH, Lang.HANT); h.settle(); assertEquals("a new first one is used at once", Lang.JA, Prefs.lang)
        Prefs.order = listOf(Lang.JA, Lang.ZH, Lang.EN, Lang.HANT); h.next(); h.settle(); assertEquals(Lang.ZH, Prefs.lang); Prefs.langs = 6; h.settle(); assertEquals("switched off while in use", Lang.JA, Prefs.lang); h.close()
        Prefs.langs = 7; Prefs.lang = Lang.ZH; val s = Robolectric.buildService(dev.typemore.ime.ime.TypemoreService::class.java).create().get(); val f = s.javaClass.getDeclaredField("lang").apply { isAccessible = true }; assertEquals(Lang.JA, f.getInt(s)); s.onDestroy()
    }
    /** What an older version saved, and what a newer one might have. */
    @Test fun orderIsAlwaysWhole() { Prefs.init(RuntimeEnvironment.getApplication()); for ((saved, want) in listOf("" to "0123", "21" to "2103", "2210" to "2103", "9x3" to "3012")) { Prefs.sp.edit().clear().putString("lang_order", saved).commit(); assertEquals(want, Prefs.order.joinToString("")) }
        Prefs.sp.edit().clear().putInt("langs", 0).commit(); assertEquals(listOf(Lang.ZH), Prefs.languages) }

    @Test fun traditional() {
        val h = Harness { langs = 15; lang = Lang.HANT }; for ((typed, want) in listOf("ruanti" to "軟體", "wangluhenkuai" to "網路很快", "women" to "我們", "jichengche" to "計程車")) { h.type("$typed "); assertTrue("$want in ${h.text}", h.text.endsWith(want)) }
        h.type("taiwan"); h.shot("hant"); h.type(" "); assertTrue(h.text, h.text.endsWith("臺灣") || h.text.endsWith("台灣")); h.close()
    }
    /** Everything but the words is what was chosen for the simplified. */
    @Test fun sharesTheSettings() { val h = Harness { langs = 9; lang = Lang.HANT; scheme = 5 }; h.type("64426"); h.type(" "); assertEquals("你好", h.text); h.next(); assertEquals(Lang.ZH, Prefs.lang); h.type("64426 "); assertEquals("你好你好", h.text); h.close()
        val d = Harness { langs = 9; lang = Lang.HANT; scheme = 3 }; assertTrue(d.keys.geometry!!.cells.any { it.key.text == ";" }); d.close()
        Prefs.setLayoutId(Lang.HANT, false, "x"); assertEquals("x", Prefs.layoutId(Lang.ZH, false)) }
    @Test fun spacesAroundEnglish() { val h = Harness { langs = 9; lang = Lang.HANT }; h.type("fayigepdfgeiwo "); assertEquals("發一個 PDF 給我", h.text); h.close() }

    /** The keys of other keyboards for traditional Chinese: 「」 and $ where the simplified have “” and ￥. Nothing else differs, and nothing gets lost. */
    @Test fun marksOfTheTraditional() {
        val swap = mapOf("“" to "「", "”" to "」", "￥" to "$", "「" to "“", "」" to "”", "$" to "￥")
        fun Harness.marks() = keys.geometry!!.cells.filter { it.key.code == K.TEXT }.map { it.key.text to it.key.hint }
        val pages = List(3) { p -> listOf(Lang.ZH, Lang.HANT).map { l -> val h = Harness { langs = 9; lang = l }; repeat(p) { h.tap(h.code(if (it == 0) K.SYM else K.SYM2)); h.settle() }; if (l == Lang.HANT) h.shot("hant_$p"); h.marks().also { h.close() } } }
        for ((zh, hant) in pages) assertEquals(zh.map { (t, x) -> (swap[t] ?: t) to (swap[x] ?: x) }, hant); assertTrue(pages[1][1].any { it.first == "「" }); assertTrue(pages[2][1].any { it.first == "“" })
        val h = Harness { langs = 9; lang = Lang.HANT }; assertTrue("「" in h.cell("，").key.more); h.tap(h.code(K.SYM)); h.settle(); assertEquals("\"", h.cell("「").key.more[0]); h.tap(h.cell("「")); h.tap(h.cell("」")); h.settle(); assertEquals("「」", h.text); h.tap(h.code(K.ABC)); h.settle(); h.next(); assertTrue("changed with the language", h.keys.geometry!!.cells.any { it.key.hint == "“" }); h.close()
        val d = Harness { langs = 9; lang = Lang.HANT; scheme = 3 }; assertTrue(d.keys.geometry!!.cells.any { it.key.hint == "「" }); d.close()
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun open(): Activity { Prefs.init(RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().commit(); return Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "input")).setup().get().also { idle() } }
    private fun idle(ms: Long = 400) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun shot(a: Activity, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun Activity.grip(l: String) = all(window.decorView).first { it.contentDescription == "调整 $l 的顺序" }
    /** The rows as they are seen, from the top. */
    private fun Activity.seen(): List<String> { val at = IntArray(2); return Lang.names.indices.map { if (it == Lang.ZH) "简体中文" else Lang.names[it] }.sortedBy { grip(it).getLocationInWindow(at); at[1] } }
    private fun Activity.default(): String { val tag = all(window.decorView).filterIsInstance<TextView>().single { it.text == "默认" && it.visibility == View.VISIBLE }; return seen().single { n -> (tag.parent as View).let { p -> all(p).any { it === grip(n) } } } }
    private fun Activity.drag(l: String, rows: Float, before: () -> Unit = {}) { val g = grip(l); val at = IntArray(2); g.getLocationInWindow(at); val x = at[0] + g.width / 2f; val y0 = at[1] + g.height / 2f; val h = grip("English").let { (it.parent.parent as View).height } * rows; val t = SystemClock.uptimeMillis()
        fun send(a: Int, y: Float) { val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, x, y, 0); window.decorView.dispatchTouchEvent(e); e.recycle() }
        send(MotionEvent.ACTION_DOWN, y0); for (i in 1..12) { send(MotionEvent.ACTION_MOVE, y0 + h * i / 12); idle(16) }; before(); send(MotionEvent.ACTION_UP, y0 + h); idle() }

    @Test fun draggedInTheSettings() {
        val a = open(); assertEquals(listOf("简体中文", "English", "日本語", "繁體中文"), a.seen()); assertEquals("简体中文", a.default()); shot(a, "languages")
        a.drag("日本語", -2f) { shot(a, "languages_drag"); assertEquals("whoever is first at the moment", "日本語", a.default()); assertEquals("only kept once let go", listOf(0, 1, 2, 3), Prefs.order) }; assertEquals(listOf("日本語", "简体中文", "English", "繁體中文"), a.seen()); assertEquals(listOf(2, 0, 1, 3), Prefs.order); assertEquals("日本語", a.default())
        a.drag("日本語", 9f); assertEquals(listOf(0, 1, 3, 2), Prefs.order); assertEquals("简体中文", a.default()); a.drag("English", .2f); assertEquals(listOf(0, 1, 3, 2), Prefs.order)
        // One that is off may stand first; the first that is on counts.
        a.drag("繁體中文", -5f); assertEquals(listOf(3, 0, 1, 2), Prefs.order); assertEquals("简体中文", a.default()); a.flip("繁體中文"); assertEquals(15, Prefs.langs); assertEquals("繁體中文", a.default()); shot(a, "languages_hant")
    }
    private fun Activity.flip(l: String) { val t = all(window.decorView).filterIsInstance<TextView>().first { it.text == l }; var v: View = t; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick(); idle(50) }
    /** Whoever switches it on wants to write it. With the simplified in front the keyboard went on in that, and began with it again every time. */
    @Test fun traditionalGoesFirst() {
        val h = Harness { scheme = 5 }; val a = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "input")).setup().get(); idle(); fun types(want: String) { h.settle(); h.edit.setText(""); h.start(); h.type("96636 "); assertEquals(want, h.text) }
        types("我们"); a.flip("繁體中文"); idle(); assertEquals("繁體中文", a.default()); assertEquals(listOf("繁體中文", "简体中文", "English", "日本語"), a.seen()); assertEquals(listOf(3, 0, 1, 2), Prefs.order); shot(a, "languages_hant_on"); types("我們")
        // Back and forth, the simplified one never takes over by being switched on.
        a.flip("简体中文"); types("我們"); a.flip("简体中文"); idle(); assertEquals("繁體中文", a.default()); types("我們"); h.next(); types("我们")
        // It does when it is dragged there, and stays until switched on anew.
        a.drag("简体中文", -1f); assertEquals("简体中文", a.default()); a.flip("English"); a.flip("English"); idle(); assertEquals(listOf(0, 3, 1, 2), Prefs.order); types("我们"); h.close()
    }
    /** Up to version 0.2.1 it was left behind the simplified one, which some have switched off since. */
    @Test fun simplifiedComesBackBehind() { Prefs.init(RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().putInt("langs", 14).commit(); assertEquals(Lang.EN, Prefs.languages[0]); Prefs.enable(Lang.ZH, true); assertEquals(listOf(1, 2, 3, 0), Prefs.order); assertEquals(15, Prefs.langs)
        Prefs.sp.edit().clear().putInt("langs", 8).commit(); Prefs.enable(Lang.ZH, true); assertEquals(Lang.HANT, Prefs.languages[0]) }
    @Test fun oneAlwaysStays() { val a = open(); for (l in listOf("English", "日本語", "简体中文")) a.flip(l); assertEquals(1, Prefs.langs); assertTrue("" + org.robolectric.shadows.ShadowToast.getTextOfLatestToast(), "至少" in org.robolectric.shadows.ShadowToast.getTextOfLatestToast()); assertEquals("简体中文", a.default()) }
    /** Nobody can drag with a screen reader. */
    @Test fun movedByActions() { val a = open(); fun does(l: String) = a.grip(l).createAccessibilityNodeInfo().actionList.filter { it.label in listOf("上移", "下移") }.associate { it.label.toString() to it.id }
        assertEquals(setOf("下移"), does("简体中文").keys); assertEquals(setOf("上移"), does("繁體中文").keys); assertTrue(a.grip("English").performAccessibilityAction(does("English").getValue("上移"), null)); idle(); assertEquals(listOf(1, 0, 2, 3), Prefs.order); assertEquals("English", a.default()); assertFalse("上移" in does("English")) }
}
