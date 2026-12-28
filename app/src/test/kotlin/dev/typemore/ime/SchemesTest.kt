package dev.typemore.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.TilePanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/** Every screen, held either way, has an input scheme of its own. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class SchemesTest {
    private val Harness.kind get() = keys.current!!.kind
    /** Folds, unfolds or turns the phone while the keyboard is up; the system then starts the same field again. */
    private fun Harness.turn(q: String) { RuntimeEnvironment.setQualifiers(q); service.onStartInputView(info, true); settle(400) }
    @Suppress("UNCHECKED_CAST") private fun Harness.tiles() = stage.panel.let { p -> TilePanel::class.java.getDeclaredField("tiles").apply { isAccessible = true }.get(p) as List<TilePanel.Tile> }
    /** Taps a tile where it is drawn. */
    private fun Harness.tile(label: String) { val p = stage.panel as TilePanel; val i = tiles().indexOfFirst { it.label == label }; assertTrue("$label in ${tiles().map { it.label }}", i >= 0); val cols = TilePanel::class.java.getDeclaredField("cols").apply { isAccessible = true }.getInt(p)
        val x = p.width / cols * (i % cols + .5f); val y = (p.rowTop(i / cols) + p.rowHeight(i / cols) / 2).toFloat(); for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); p.dispatchTouchEvent(e); e.recycle() }; settle(400) }

    @Test fun oneForEveryScreen() {
        val h = Harness { setScheme(Posture.OUTER_PORT, 5); setScheme(Posture.INNER_LAND, 1) }
        assertEquals(Layout.Kind.T9, h.kind); h.type("64426 "); assertEquals("你好", h.text)
        h.turn(INNER); assertEquals(Layout.Kind.QWERTY, h.kind); h.type("nihc "); assertEquals("你好你好", h.text)
        h.turn(OUTER.replace("-port", "-land").replace(Regex("w(\\d+)dp-h(\\d+)dp"), "w$2dp-h$1dp")); assertEquals(Posture.OUTER_LAND, Posture.of(h.app.resources.configuration)); assertEquals(Layout.Kind.QWERTY, h.kind); h.type("nihao "); assertEquals("你好你好你好", h.text)
        h.turn(OUTER); assertEquals(Layout.Kind.T9, h.kind); h.type("64426 "); assertEquals("你好你好你好你好", h.text); h.close()
    }
    /** What was chosen up to version 0.2.0 holds for every screen until another is chosen there. */
    @Test fun keepsTheOldOne() {
        val h = Harness { scheme = 3 }; for (p in Posture.entries) assertEquals(3, Prefs.scheme(p)); assertTrue(h.keys.geometry!!.cells.any { it.key.text == ";" })
        Prefs.setScheme(Posture.INNER_LAND, 0); assertEquals(listOf(3, 3, 3, 0), Posture.entries.map(Prefs::scheme)); h.close()
    }
    @Test fun pickedOnTheKeyboard() {
        val h = Harness { flickHand = false; setScheme(Posture.INNER_PORT, 1) }; h.type("ni"); h.service.onTool(StripView.Tool.MODES); h.settle(400); h.shot("schemes_button"); h.tile("输入方案"); assertEquals(Schemes.names, h.tiles().map { it.label }); assertEquals("全拼", h.tiles().single { it.on }.label); h.shot("schemes_menu")
        // Another hand taking the phone does not take the menu away.
        h.service.javaClass.getDeclaredMethod("setMode", Int::class.java).apply { isAccessible = true }.invoke(h.service, Mode.LEFT); h.settle(400); assertEquals(Schemes.names, h.tiles().map { it.label })
        h.tile("九宫格"); assertNull(h.stage.panel); assertEquals(Layout.Kind.T9, h.kind); assertEquals(listOf(5, 0, 1, 0), Posture.entries.map(Prefs::scheme)); h.shot("schemes_nine"); assertEquals("what was being typed stays", "ni", h.text); h.type("64426 "); assertEquals("ni 你好", h.text)
        h.service.onTool(StripView.Tool.MODES); h.settle(400); h.tile("输入方案"); assertEquals("九宫格", h.tiles().single { it.on }.label); h.tile("小鹤双拼"); assertEquals(Layout.Kind.QWERTY, h.kind); h.type("nihc "); assertEquals("ni 你好你好", h.text); h.close()
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun pickedOnTheInnerScreen() {
        val h = Harness { theme = 2 }; h.service.onTool(StripView.Tool.MODES); h.settle(400); h.shot("schemes_button_inner"); h.tile("输入方案"); h.shot("schemes_menu_inner"); h.tile("九宫格"); assertEquals(Layout.Kind.T9, h.kind); assertEquals(listOf(0, 0, 0, 5), Posture.entries.map(Prefs::scheme)); h.close()
    }
    /** Where nothing is typed in pinyin there is nothing to choose. */
    @Test fun onlyForPinyin() { for ((langs, zhuyin, there) in listOf(Triple(1, false, true), Triple(6, false, false), Triple(8, false, true), Triple(8, true, false), Triple(9, true, true))) {
        val h = Harness { this.langs = langs; lang = languages[0]; this.zhuyin = zhuyin }; h.service.onTool(StripView.Tool.MODES); h.settle(400); assertEquals("$langs $zhuyin", there, h.tiles().any { it.label == "输入方案" }); h.close() } }
    /** A layout of one's own is for both ways of holding the phone. With a scheme that types on other keys it steps aside. */
    @Test fun ownLayouts() {
        val app = RuntimeEnvironment.getApplication(); Prefs.init(app); Prefs.sp.edit().clear().commit(); val b = Layouts.builtin[0]; Layouts.save(app, Layout("own", "自己的", b.kind, b.rows, b.units, true)); fun id(p: Posture) = Layouts.main(app, Lang.ZH, p).id
        Prefs.setLayoutId(Form.PINYIN, false, "own"); Prefs.setScheme(Posture.OUTER_PORT, 5); assertEquals("zh_t9", id(Posture.OUTER_PORT)); assertEquals("own", id(Posture.OUTER_LAND)); Prefs.setScheme(Posture.OUTER_PORT, 1); assertEquals("own", id(Posture.OUTER_PORT))
        Prefs.setLayoutId(Form.PINYIN, false, "zh_t9"); assertEquals("zh_qwerty", id(Posture.OUTER_PORT)); Layouts.delete(app, "own")
    }

    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun shot(a: Activity, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    @Test @Config(sdk = [34], qualifiers = INNER) fun inTheSettings() {
        Prefs.init(RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().commit(); val a = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "input")).setup().get(); fun all() = texts(a.window.decorView).map { it.text.toString() }
        assertFalse("输入方案" in all()); texts(a.window.decorView).first { it.text.toString() == "键盘布局" }.let { var v: View = it; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick() }; shadowOf(Looper.getMainLooper()).idle(); assertTrue("输入方案" in all())
        // The second row of that name: the first is for the shape of the keyboard.
        texts(a.window.decorView).filter { it.text.toString() == Posture.OUTER_PORT.title }.also { assertEquals(2, it.size) }[1].let { var v: View = it; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick() }
        (ShadowAlertDialog.getLatestAlertDialog() as AlertDialog).listView.let { it.performItemClick(it.adapter.getView(5, null, it), 5, 5) }; shadowOf(Looper.getMainLooper()).idle(); assertEquals(listOf(5, 0, 0, 0), Posture.entries.map(Prefs::scheme)); assertEquals(1, all().count { it == "九宫格" }); shot(a, "schemes_settings"); a.finish()
    }
}
