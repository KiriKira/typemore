package dev.typemore.ime

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.settings.ColorPick
import dev.typemore.ime.settings.LookPreview
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.ui.Look
import dev.typemore.ime.ui.Looks
import dev.typemore.ime.ui.Part
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.Tone
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

/** Colours: what follows from what, and the pages to choose and make them. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class LookTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun clean() { Prefs.init(app); Prefs.sp.edit().clear().commit() }
    private fun IntArray.at(k: Part) = this[k.ordinal]
    private fun near(a: Int, b: Int) = maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))
    private fun readable(p: IntArray, what: String, except: Set<Part> = emptySet()) { for (k in Part.entries) if (k.text && k !in except) for (o in k.on) { val c = Tone.contrast(p.at(k), p.at(o)); assertTrue("$what: ${k.title} on ${o.title} $c ${p.map(Look::hex)}", c >= k.clear - .05f) } }

    @Test fun tones() { val r = kotlin.random.Random(1); repeat(2000) { val c = r.nextInt() or (0xFF shl 24); assertTrue(Look.hex(c), near(c, Tone.of(c).argb()) <= 1) }
        assertEquals(21f, Tone.contrast(-1, Color.BLACK), .01f); assertEquals(1f, Tone.contrast(Color.RED, Color.RED), 0f); for (h in 0..6) assertTrue(near(Tone(.6f, .5f, h.toFloat()).argb(), 0) > 0)
        assertEquals(0xFFAABBCC.toInt(), Look.hex("#abc")); assertEquals(0xFF3F6FD8.toInt(), Look.hex(" 3f6fd8 ")); for (s in listOf("", "#12", "#12345", "nothex", "#1234567")) assertNull(s, Look.hex(s)) }

    /** From a single colour, or from anything at all, both halves come out usable: one light, one dark, and everything on them can be read. */
    @Test fun bothHalvesWork() { val r = kotlin.random.Random(7)
        for (l in Looks.builtin) for (d in listOf(false, true)) { readable(l.half(d), l.name + d); assertEquals(l.name, d, Tone.dark(l.half(d).at(Part.BG))); val p = l.half(d); assertTrue("${l.name} $d: keys stand out ${p.map(Look::hex)}", abs(Tone.of(p.at(Part.KEY)).l - Tone.of(p.at(Part.BG)).l) > .02f) }
        repeat(400) { val c = r.nextInt() or (0xFF shl 24); for (d in listOf(false, true)) { val l = Look("", "", d, mapOf(Part.ACCENT to c)); for (h in listOf(false, true)) { readable(l.half(h), "from ${Look.hex(c)}"); assertEquals(h, Tone.dark(l.half(h).at(Part.BG))) } } }
        // The same from a background alone, however strong.
        repeat(600) { val c = r.nextInt() or (0xFF shl 24); val l = Look("", "", r.nextBoolean(), mapOf(Part.BG to c)); readable(l.half(l.dark), "on ${Look.hex(c)}"); readable(l.half(!l.dark), "other half of ${Look.hex(c)}"); for (h in listOf(false, true)) { val p = l.half(h); assertTrue("keys stand out on ${Look.hex(c)} ${p.map(Look::hex)}", abs(Tone.of(p.at(Part.KEY)).l - Tone.of(p.at(Part.BG)).l) > .03f); assertTrue("return stands out on ${Look.hex(c)} ${p.map(Look::hex)}", abs(Tone.of(p.at(Part.ACCENT)).l - Tone.of(p.at(Part.BG)).l) > .2f) }; assertTrue("dark at night: ${Look.hex(c)}", Tone.of(Look("", "", false, mapOf(Part.BG to c)).half(true).at(Part.BG)).l < .5f) }
        // Whatever someone chose stays exactly that, and the other half can still be read.
        repeat(400) { val own = Part.entries.filter { !it.text && r.nextInt(3) == 0 }.associateWith { r.nextInt() or (0xFF shl 24) }; val l = Look("", "", r.nextBoolean(), own); for ((k, c) in own) assertEquals(c, l.half(l.dark).at(k)); readable(l.half(!l.dark), "$own") } }
    @Test fun huesStay() { val l = Look("", "", false, mapOf(Part.BG to Look.hex("#FBE4EC")!!, Part.KEY to Look.hex("#F7B7CC")!!, Part.ACCENT to Look.hex("#D0386E")!!)); val d = l.half(true); fun h(x: Int) = Tone.of(x).h
        for (k in listOf(Part.BG, Part.KEY, Part.ACCENT)) assertEquals(k.title, h(l.half(false).at(k)), h(d.at(k)), .12f); assertTrue("coloured keys stay coloured", Tone.of(d.at(Part.KEY)).c > .05f)
        // There and back again is about where it was.
        val back = Look("", "", true, Part.entries.associateWith { d.at(it) }).half(false); for (k in listOf(Part.BG, Part.KEY, Part.FN)) assertTrue("${k.title} ${Look.hex(l.half(false).at(k))} ${Look.hex(back.at(k))}", near(l.half(false).at(k), back.at(k)) < 40) }
    /** What was changed by hand in the generated half stays when the designed one changes, and the rest follows. */
    @Test fun tweaksStay() { val a = Look("", "", false, mapOf(Part.ACCENT to Color.rgb(0, 100, 200))); val b = a.with(Part.KEY, Color.rgb(60, 20, 20), true); val c = b.with(Part.ACCENT, Color.rgb(200, 40, 40), false).with(Part.BG, -1, false)
        assertEquals(Color.rgb(60, 20, 20), c.half(true).at(Part.KEY)); assertNotEquals(b.half(true).at(Part.ACCENT), c.half(true).at(Part.ACCENT)); assertEquals(a.half(true).toList(), b.with(Part.KEY, null, true).half(true).toList()); assertEquals(-1, c.half(false).at(Part.BG)) }
    @Test fun shading() { for (l in Looks.builtin + Look("", "", false, Theme(app, null, false, false, false).parts())) for (d in listOf(false, true)) for (v in listOf(0f, .1f, .5f, .9f, 1f)) { val s = l.shade(v, d); val p = s.half(d); assertEquals(v, Tone.of(p.at(Part.BG)).l, .012f); readable(p, "${l.name} at $v"); assertEquals("the designed half never changes with the other", l.half(l.dark).toList(), if (d == l.dark) l.half(l.dark).toList() else s.half(l.dark).toList()) }
        val w = Look("", "", false, Theme(app, null, false, false, false).parts()).shade(1f, false).half(false); assertEquals("pure white", -1, w.at(Part.BG)); assertTrue("keys are still there", near(w.at(Part.KEY), -1) > 8) }
    @Test fun storage() { val l = Looks.builtin[1].copy(id = "c1", name = "夜", tweak = mapOf(Part.BG to -1), radius = 3f); val m = Look.fromJson(JSONObject(l.toJson().toString())); assertEquals(l.half(true).toList() + l.half(false).toList(), m.half(true).toList() + m.half(false).toList()); assertEquals("夜", m.name); assertEquals(3f, m.radius, 0f)
        for (s in listOf("{}", "{\"type\":\"x\"}", "{\"type\":\"typemore-colors\",\"colors\":{\"bg\":\"red\"}}")) assertThrows(s, IllegalArgumentException::class.java) { Look.fromJson(JSONObject(s)) }
        Looks.save(l); assertEquals(listOf("夜"), Looks.custom.map { it.name }); assertEquals("夜 2", Looks.fresh(l).name); Prefs.look = "c1"; assertEquals("夜", Looks.now!!.name); Looks.delete("c1"); assertNull(Looks.now); assertEquals("", Prefs.look); Prefs.looks = "broken"; assertTrue(Looks.custom.isEmpty()) }
    /** Nobody who never opens the page notices anything. */
    @Test fun theAppsOwnColoursStay() { fun hex(t: Theme) = listOf(t.bg, t.key, t.keyFn, t.accent, t.text, t.textDim).map(Look::hex)
        Prefs.dynamicColor = false; Prefs.theme = 1; assertEquals(listOf("#E9EBF3", "#FFFFFF", "#CBD3E8", "#3F5F92", "#1B1B1F", "#5D5F67"), hex(Theme(app))); Prefs.theme = 3; assertEquals("#000000", hex(Theme(app))[0]); Prefs.dynamicColor = true; Prefs.theme = 1; val t = Theme(app); assertEquals(Theme.mix(app.getColor(android.R.color.system_neutral1_50), app.getColor(android.R.color.system_accent1_100), .35f), t.bg); assertEquals(t.text, t.onKey) }
    @Test fun blackStaysBlack() { Prefs.theme = 3; for (l in Looks.builtin) { val t = Theme(app, l); assertEquals(Color.BLACK, t.bg); assertTrue(Tone.contrast(t.onKey, t.key) > 4.4f && Tone.contrast(t.text, t.bg) > 4.4f) } }

    // ---- on the real keyboard
    @Test fun changesTheKeyboardAtOnce() { val h = Harness(); h.type("wenn"); for (l in Looks.builtin) for (m in 1..2) { Prefs.theme = m; Prefs.look = l.id; h.settle(50); assertEquals(l.half(m == 2).at(Part.BG), h.stage.theme.bg); assertEquals(l.half(m == 2).at(Part.KEY), h.keys.theme.key); h.shot("look_${l.id}_$m") }
        Prefs.keyBorders = false; h.settle(50); h.shot("look_flat"); Prefs.look = ""; h.settle(50); h.close() }

    // ---- in the settings
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun shot(a: Activity, name: String) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun Activity.all() = views(window.decorView)
    private fun Activity.press(s: String) { var v = all().first { it is TextView && it.text.toString() == s || it.contentDescription?.toString() == s }; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun Activity.has(s: String) = all().any { it is TextView && it.isShown && it.text.toString() == s }
    private fun Activity.says(s: String) = all().any { it is TextView && it.isShown && s in it.text }
    private fun View.touch(vararg at: Pair<Float, Float>) { for ((i, p) in at.withIndex()) dispatchTouchEvent(MotionEvent.obtain(0, 0, if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE, p.first, p.second, 0)); dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, at.last().first, at.last().second, 0)) }

    /** One colour is enough: it becomes the keyboard's background, and nothing else needs to be known about. */
    @Test fun oneColour() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "looks")).setup(); val a = c.get(); a.press("新建配色"); assertTrue(Looks.now!!.plain && !Looks.now!!.dark); assertTrue(a.has("主题色") && !a.has("功能键") && !a.has("整体深浅")); shot(a, "look_simple")
        val pick = a.all().first { it is ColorPick } as ColorPick; pick.touch(pick.width * .3f to 60f, pick.width * .35f to 40f); val l = Looks.now!!; assertEquals(mapOf(Part.BG to pick.color), l.own); assertTrue(Tone.dark(l.half(true).at(Part.BG))); val h = l.half(true).toList()
        // From the other half it works just the same.
        a.press("深色"); assertTrue(a.says("另一半会跟着重新生成")); val navy = Look.hex("#1B2A4A")!!; pick.set(navy); pick.touch(pick.width * .6f to 260f); val n = Looks.now!!; assertTrue(n.dark && n.plain); assertEquals(pick.color, n.half(true).at(Part.BG)); a.press("撤销"); assertEquals(h, Looks.now!!.half(true).toList()); assertTrue(!Looks.now!!.dark)
        // Details, and back.
        a.press("浅色"); a.press("高级设置"); assertTrue(a.has("功能键") && a.has("整体深浅")); a.press("功能键"); val p2 = a.all().first { it is ColorPick } as ColorPick; p2.touch(p2.width * .7f to 120f); assertEquals(setOf(Part.BG, Part.FN), Looks.now!!.own.keys); a.press("只用一个主题色"); assertTrue(Looks.now!!.plain && !a.has("整体深浅")); assertEquals(l.own, Looks.now!!.own); a.press("撤销"); assertTrue("what was undone can be seen", a.has("整体深浅")); assertEquals(setOf(Part.BG, Part.FN), Looks.now!!.own.keys)
        @Suppress("DEPRECATION") a.onBackPressed(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); assertTrue(a.says("配色")); c.pause().stop().destroy()
    }
    @Test fun designing() {
        val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "looks")).setup(); val a = c.get(); shot(a, "looks"); a.press("雪白"); assertEquals("p_snow", Prefs.look); a.press("新建配色"); a.press("高级设置"); a.press("回车与强调")
        val id = Prefs.look; assertTrue(id.startsWith("c")); shot(a, "look_new"); val pick = a.all().first { it is ColorPick } as ColorPick; val was = Looks.now!!; assertTrue("designed by day", !was.dark)
        pick.touch(pick.width * .5f to 100f, pick.width * .8f to 60f, pick.width * .85f to 90f); val now = Looks.now!!; assertEquals(pick.color, now.half(false).at(Part.ACCENT)); assertNotEquals(was.half(true).at(Part.ACCENT), now.half(true).at(Part.ACCENT)); assertEquals(setOf(Part.BG, Part.ACCENT), now.own.keys)
        // Touching the preview chooses the part.
        val big = a.all().first { it is LookPreview } as LookPreview; val s = big.width / 392f; big.touch(200f * s to (46 + 52 * 1.5f) * s); assertEquals(Part.KEY, big.part); big.touch(200f * s to (46 + 52 * 1.5f) * s); assertEquals(Part.TEXT, big.part); big.touch(20f * s to (46 + 52 * 2.5f) * s); assertEquals(Part.FN, big.part); big.touch(380f * s to (46 + 52 * 3.5f) * s); assertEquals(Part.ACCENT, big.part)
        a.press("背景"); pick.touch(1f to 5f); assertEquals(-1, Looks.now!!.half(false).at(Part.BG)); shot(a, "look_white")
        // The other half: generated, until something is changed there.
        a.press("深色"); assertTrue(a.says("自动生成")); a.press("功能键"); pick.touch(pick.width * .7f to 120f); assertEquals(setOf(Part.FN), Looks.now!!.tweak.keys); assertTrue(a.says("改过 1 处")); shot(a, "look_dark"); a.press("重新生成这一半"); assertTrue(Looks.now!!.tweak.isEmpty()); a.press("撤销"); assertEquals(1, Looks.now!!.tweak.size)
        // What cannot be read is said.
        a.press("浅色"); assertTrue("" + Looks.now!!.toJson(), !a.says("看不清")); a.press("字母"); pick.touch(1f to 5f); assertTrue("white on white", a.says("看不清")); shot(a, "look_warning"); a.press("改回自动"); assertTrue("fixed", !a.says("看不清"))
        a.press("名称"); val d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog; (views(d.window!!.decorView).first { it is android.widget.EditText } as TextView).text = "夏天"; d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); assertEquals("夏天", Looks.now!!.name)
        a.press("复制一份"); assertEquals(2, Looks.custom.size); assertNotEquals(id, Prefs.look); @Suppress("DEPRECATION") a.onBackPressed(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); assertTrue(a.says("夏天 2")); shot(a, "looks_mine"); a.press("壁纸配色"); assertEquals("", Prefs.look); assertTrue(Prefs.dynamicColor); c.pause().stop().destroy()
    }
    /** Started at night, it is the dark half that gets designed. */
    @Test @Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-night-xhdpi") fun designedAtNight() { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "looks")).setup(); val a = c.get(); a.press("以墨为基础自己配"); a.press("撤销"); val l = Looks.now!!; assertTrue(!l.dark); @Suppress("DEPRECATION") a.onBackPressed(); a.press("新建配色"); val n = Looks.now!!; assertTrue(n.dark && Tone.dark(n.half(true).at(Part.BG)) && !Tone.dark(n.half(false).at(Part.BG))); shot(a, "look_night"); c.pause().stop().destroy() }
    /** All of the page at once, and a phone on its side, where nothing may stay fixed. */
    @Test @Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h1700dp-xhdpi") fun wholePage() { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "looks")).setup(); val a = c.get(); a.press("以银发文乃为基础自己配"); for (s in listOf("整体深浅", "按键圆角", "只用一个主题色", "以这一半为准", "名称", "复制一份", "导出为文件", "删除")) assertTrue(s, a.says(s)); assertTrue(!a.says("重新生成这一半")); val at = IntArray(2); a.all().first { it is ColorPick }.getLocationInWindow(at); assertTrue("everything fits, at ${at[1]}", at[1] < 1000 * 2); shot(a, "look_whole"); a.press("以这一半为准"); assertTrue(!Looks.now!!.dark); assertTrue(!a.says("以这一半为准")); c.pause().stop().destroy() }
    @Test @Config(sdk = [34], qualifiers = "zh-rCN-w891dp-h411dp-land-xhdpi") fun onItsSide() { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "looks")).setup(); val a = c.get(); a.press("以樱为基础自己配"); shot(a, "look_land"); c.pause().stop().destroy() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun unfolded() { val c = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "looks")).setup(); val a = c.get(); shot(a, "looks_wide"); a.press("以银发文乃为基础自己配"); shot(a, "look_wide"); c.pause().stop().destroy() }
}
