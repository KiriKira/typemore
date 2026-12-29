package dev.typemore.ime

import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.ime.Apps
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.ui.KeyBar
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val TERM = "com.termux"; private const val NOTES = "md.obsidian"; private const val CHAT = "org.example.chat"

/** Apps with keys and a language of their own, and dragging something out of the clipboard. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class AppsTest {
    @org.junit.Before fun clean() = Arranges.forget()
    /** Goes to another app, with a field of its own. */
    private fun Harness.visit(app: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE) { service.onFinishInputView(false); settle(); edit.inputType = type; info.packageName = app; info.inputType = type; start(); settle(50) }
    private val Harness.bar: KeyBar? get() = stage.keys?.takeIf { it.visibility == android.view.View.VISIBLE }
    private val Harness.lang get() = service.javaClass.getDeclaredField("shownLang").apply { isAccessible = true }.getInt(service)
    private fun KeyBar.touch(a: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); dispatchTouchEvent(e); e.recycle() }
    private fun Harness.press(label: String) { val b = bar!!; val i = b.shown.indexOfFirst { it.label == label || label == it.text || it.label.isEmpty() && K.name(it.code) == label }; val c = b.cell(i); val x = c.centerX(); val y = c.centerY(); b.touch(MotionEvent.ACTION_DOWN, x, y); b.touch(MotionEvent.ACTION_UP, x, y); settle(20); settle() }
    private fun Harness.select(a: Int, b: Int) { val s = edit.selectionStart; edit.setSelection(a, b); service.onUpdateSelection(s, s, a, b, -1, -1); settle(200); settle() }

    @Test fun rules() { Prefs.init(org.robolectric.RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().commit()
        assertEquals(Apps.Kind.TERMINAL, Apps.of(TERM)!!.kind); assertNull(Apps.of(CHAT)); assertNull(Apps.of(null)); Apps.put(TERM, null); assertNull(Apps.of(TERM)); Apps.put(CHAT, Apps.Rule(Apps.Kind.NOTES, Lang.JA)); assertEquals(Apps.Rule(Apps.Kind.NOTES, Lang.JA), Apps.of(CHAT)); assertTrue(CHAT in Apps.ruled() && TERM !in Apps.ruled())
        Apps.put(CHAT, null); Apps.put(TERM, Apps.Rule(Apps.Kind.TERMINAL)); assertEquals("nothing left to remember", "", Prefs.apps); Prefs.apps = "a b c\n\n$CHAT PLAIN 99\nx"; assertEquals(Apps.Rule(Apps.Kind.PLAIN), Apps.of(CHAT)); assertNull(Apps.of("a")) }

    @Test fun languages() { val h = Harness(); h.visit(CHAT); assertEquals(Lang.ZH, h.lang); h.visit(TERM); assertEquals("English at first", Lang.EN, h.lang); h.visit(CHAT); assertEquals("others do not notice", Lang.ZH, h.lang)
        h.service.language(Lang.JA); h.settle(); h.visit(TERM); assertEquals(Lang.EN, h.lang); h.service.language(Lang.ZH); h.settle(); h.visit(TERM); assertEquals("not in the same app", Lang.ZH, h.lang); h.visit(CHAT); assertEquals(Lang.JA, h.lang); h.visit(TERM); assertEquals("as it was left", Lang.ZH, h.lang)
        Apps.put(TERM, Apps.Rule(Apps.Kind.TERMINAL, Lang.EN)); h.visit(CHAT); h.visit(TERM); assertEquals(Lang.EN, h.lang); h.visit(NOTES); assertEquals("nothing known yet", Lang.JA, h.lang); h.visit(NOTES, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI); assertEquals("an address is an address", Lang.EN, h.lang); assertNull(h.stage.keys); h.visit(NOTES); assertEquals(Lang.JA, h.lang); h.close() }

    @Test fun terminal() { val h = Harness(); h.visit(CHAT); assertNull(h.stage.keys); h.visit(TERM); h.shot("app_terminal"); val b = h.bar!!; assertEquals("no sentence begins here", 0, h.keys.shift); assertEquals(h.stage.strip.top, b.top)
        h.press("Esc"); h.press("Tab"); h.press(K.name(K.LEFT)); assertEquals(listOf(KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_LEFT), h.sent.toList()); h.sent.clear()
        h.press("Ctrl"); assertEquals(1, b.ctrl); h.shot("app_ctrl"); h.type("c"); h.settle(); assertEquals(listOf(KeyEvent.KEYCODE_C), h.sent.toList()); assertEquals("", h.text); assertEquals(0, b.ctrl); h.press("Ctrl"); h.press("Ctrl"); h.shot("app_ctrl_locked"); h.type("ab"); h.settle(); assertEquals(3, h.sent.size); assertEquals(2, b.ctrl); h.press("Ctrl"); assertEquals(0, b.ctrl); h.sent.clear()
        // Held arrows go on.
        val c = b.cell(b.shown.indexOfFirst { it.code == K.UP }); val x = c.centerX(); b.touch(MotionEvent.ACTION_DOWN, x, 40f); h.settle(700); b.touch(MotionEvent.ACTION_UP, x, 40f); h.settle(); assertTrue("${h.sent.size}", h.sent.size > 3)
        // Candidates and the buttons take turns with them.
        h.type("ls"); assertNull(h.bar); h.shot("app_typed"); h.type(" "); h.settle(50); assertEquals("as it was typed", "ls", h.text.trim()); if (h.stage.strip.showingCands) h.stripTap(20f); assertNotNull(h.bar); h.stripTap(20f); assertNull(h.bar); h.shot("app_tools"); h.stripTap(20f); assertNotNull(h.bar)
        // Pushed aside, the rest comes.
        b.touch(MotionEvent.ACTION_DOWN, dp(250f), 40f); for (i in 1..20) b.touch(MotionEvent.ACTION_MOVE, dp(250f - i * 10), 40f); h.settle(200); b.touch(MotionEvent.ACTION_UP, dp(50f), 40f); h.settle(600); h.shot("app_end"); val before = h.text; h.press("|"); assertEquals("$before|", h.text)
        h.visit(CHAT); assertNull(h.stage.keys); assertFalse(h.stage.strip.keyed); h.close() }
    /** Some say they are a password that can be read, which is not to be mistaken for one. */
    @Test fun fields() { val h = Harness(); h.visit(TERM, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD); assertNotNull(h.bar); h.visit(TERM, InputType.TYPE_NULL); assertNotNull(h.bar); h.shot("app_raw"); h.visit(TERM, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD); assertNull(h.stage.keys); h.visit(NOTES, InputType.TYPE_CLASS_NUMBER); assertNull(h.stage.keys); h.close() }
    @Test @Config(qualifiers = INNER) fun split() { val h = Harness { setMode(Posture.INNER_LAND, Mode.SPLIT) }; h.visit(TERM); h.shot("app_split"); val b = h.bar!!; assertTrue(b.cols > 0); val g = h.keys.gap()!!; assertTrue(b.left >= g.left && b.right <= g.right && b.top >= h.keys.top); assertFalse(h.stage.strip.keyed); h.press("Esc"); assertEquals(listOf(KeyEvent.KEYCODE_ESCAPE), h.sent.toList())
        h.service.onTool(StripView.Tool.EMOJI); h.settle(300); assertNull(h.bar); h.service.closePanel(); h.settle(300); assertNotNull(h.bar); h.visit(NOTES); h.shot("app_split_notes"); assertNotNull(h.bar); h.close() }
    @Test @Config(qualifiers = OUTER) fun oneHand() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.RIGHT) }; h.visit(TERM); h.shot("app_hand"); assertNotNull(h.stage.rail); val b = h.bar!!; assertEquals(h.stage.strip.translationX, b.translationX, 0f); h.press("Tab"); assertEquals(listOf(KeyEvent.KEYCODE_TAB), h.sent.toList()); h.close() }

    @Test fun markdown() { val h = Harness(); h.moves = true; h.visit(NOTES); h.shot("app_notes"); fun fresh(s: String) { h.edit.setText(s); h.edit.setSelection(s.length); h.start(); h.settle(20) }
        h.press("#"); assertEquals("# ", h.text); h.press("#"); assertEquals("## ", h.text); fresh("a"); h.press("#"); assertEquals("a#", h.text)
        fresh(""); h.press("**"); assertEquals("****", h.text); assertEquals(2, h.edit.selectionStart); h.press("**"); assertEquals("over it", 4, h.edit.selectionStart); assertEquals("****", h.text); fresh(""); h.press("- "); assertEquals("- ", h.text); fresh(""); h.press(Apps.LINK); assertEquals("[]()", h.text); assertEquals(1, h.edit.selectionStart)
        fresh("买牛奶和面包"); h.select(1, 3); h.shot("app_selected"); assertNotNull(h.bar); h.press("**"); assertEquals("买**牛奶**和面包", h.text); h.press("**"); assertEquals("and back", "买牛奶和面包", h.text)
        h.select(1, 3); h.press(Apps.LINK); assertEquals("买[牛奶]()和面包", h.text); assertEquals(6, h.edit.selectionStart); fresh("看 https://example.org/a"); h.select(2, h.text.length); h.press(Apps.LINK); assertEquals("看 [](https://example.org/a)", h.text); assertEquals(3, h.edit.selectionStart)
        fresh("一\n二"); h.select(0, 3); h.press("> "); assertEquals("> 一\n> 二", h.text); h.stripTap(20f); assertNull("what else can be done with it", h.bar); h.shot("app_picks"); h.stripTap(20f); h.stripTap(20f); assertNotNull(h.bar); h.close() }

    private fun install(id: String, name: String) { val pm = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication().packageManager); pm.installPackage(android.content.pm.PackageInfo().apply { packageName = id; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = id; nonLocalizedLabel = name; flags = android.content.pm.ApplicationInfo.FLAG_INSTALLED } })
        pm.setApplicationIcon(id, android.graphics.drawable.ColorDrawable(0xFF4477CC.toInt())); val m = android.content.ComponentName(id, "$id.Main"); pm.addActivityIfNotPresent(m); pm.addIntentFilterForActivity(m, android.content.IntentFilter(android.content.Intent.ACTION_MAIN).apply { addCategory(android.content.Intent.CATEGORY_LAUNCHER) }) }
    @Test fun page() { install(TERM, "Termux"); install(CHAT, "聊天"); Prefs.init(org.robolectric.RuntimeEnvironment.getApplication()); Prefs.sp.edit().clear().commit()
        val c = org.robolectric.Robolectric.buildActivity(dev.typemore.ime.settings.SettingsScreen::class.java, android.content.Intent().putExtra("section", "apps")).setup(); val a = c.get()
        fun all(v: android.view.View): List<android.view.View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
        fun idle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        fun names() = all(a.window.decorView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        fun row(s: String): android.view.View { var v = all(a.window.decorView).first { (it as? android.widget.TextView)?.text == s }; while (!v.hasOnClickListeners()) v = v.parent as android.view.View; return v }
        fun pick(i: Int) { val d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog(); org.robolectric.Shadows.shadowOf(d).clickOnItem(i); idle() }
        val end = System.nanoTime() + 8_000_000_000; while ("聊天" !in names()) { check(System.nanoTime() < end) { "${names()}" }; Thread.sleep(5); idle() }; val n = names(); assertTrue("$n", n.indexOf("已设置") < n.indexOf("Termux") && n.indexOf("Termux") < n.indexOf("其他应用") && n.indexOf("其他应用") < n.indexOf("聊天"))
        row("聊天").performClick(); idle(); assertTrue("${names()}", "聊天" in names() && "起始语言" !in names()); row("额外按键").performClick(); pick(2); assertEquals(Apps.Rule(Apps.Kind.NOTES), Apps.of(CHAT)); row("起始语言").performClick(); pick(2); assertEquals(Lang.EN, Apps.of(CHAT)!!.lang)
        @Suppress("DEPRECATION") a.onBackPressed(); idle(); assertTrue("${names()}", "其他应用" !in names() && "笔记 · English" in names()); c.pause().stop().destroy() }

    // ---- out of the clipboard
    private fun Harness.io() { val l = java.util.concurrent.CountDownLatch(1); (ClipStore::class.java.getDeclaredField("io").apply { isAccessible = true }.get(ClipStore.get(app)) as android.os.Handler).post { l.countDown() }; l.await(); settle() }
    private fun Harness.finger(a: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val at = IntArray(2); stage.getLocationOnScreen(at); val e = MotionEvent.obtain(t, t, a, x + at[0], y + at[1], 0); e.offsetLocation(-at[0].toFloat(), -at[1].toFloat()); stage.dispatchTouchEvent(e); e.recycle() }
    private fun Harness.opened(s: String) { ClipStore.get(app).copyText(s); repeat(3) { io(); settle(50) }; service.onTool(StripView.Tool.CLIP); repeat(4) { io(); settle(100) } }
    private fun field(o: Any, n: String): Any? = o.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(o)
    private val Harness.flight get() = field(service, "flight") as dev.typemore.ime.ui.Flight?
    /** Where the card under the finger is on the screen, and what is seen of what is in it. */
    private fun shape(f: dev.typemore.ime.ui.Flight): android.graphics.Rect { val b = field(f, "box") as android.view.View; return android.graphics.Rect(0, 0, b.width, b.height).apply { offset(Math.round(b.x), Math.round(b.y)) } }
    private fun near(what: String, a: android.graphics.Rect, b: android.graphics.Rect) = assertTrue("$what: $a, not $b", maxOf(kotlin.math.abs(a.left - b.left), kotlin.math.abs(a.top - b.top), kotlin.math.abs(a.right - b.right), kotlin.math.abs(a.bottom - b.bottom)) <= 2)
    private val Harness.top get() = IntArray(2).also(stage::getLocationOnScreen)[1]
    /** Holds the first entry and drags it to [tx], [ty] of the window, without letting go. */
    private fun Harness.pull(tx: Float, ty: Float) { val x = dp(80f); val y = stage.keyboard.top + dp(40f); finger(MotionEvent.ACTION_DOWN, x, y); settle(500); finger(MotionEvent.ACTION_MOVE, x + dp(12f), y); repeat(2) { io(); settle(50) }; for (k in 1..8) { finger(MotionEvent.ACTION_MOVE, x + (tx - x) * k / 8, y + (ty - y) * k / 8); settle(16) }; repeat(2) { io(); settle(200) } }
    private fun halves() = Harness { setMode(Posture.INNER_LAND, Mode.SPLIT); shotsHint = false }

    /** The keys are there as soon as it is dragged. Let go over them, it returns to the list. */
    @Test @Config(qualifiers = INNER) fun draggedNowhere() { val h = halves(); h.opened("一段要留着看的文字"); val p = h.stage.panel!!; val x = dp(250f); val y = h.stage.keyboard.top + dp(60f); h.pull(x, y)
        assertTrue("under the finger", shape(h.flight!!).contains(x.toInt(), y.toInt() + h.top)); assertEquals("the keys", 1f, h.stage.keyboard.alpha, 0f); assertEquals(android.view.View.VISIBLE, h.stage.keyboard.visibility); assertEquals(0f, p.alpha, 0f)
        h.finger(MotionEvent.ACTION_UP, x, y); h.settle(600); assertNull(h.flight); assertTrue(h.stage.panel === p); assertEquals(1f, p.alpha, 0f); assertEquals(-1L, field(p, "away")); assertNull(h.stage.board); assertEquals("", h.text); h.close() }
    /** What is under the finger already has the place and the size that it keeps. */
    @Test @Config(qualifiers = INNER) fun draggedBetween() { val h = halves(); h.opened("一段要留着看的文字"); val g = h.keys.gap()!!; val x = g.centerX(); val y = h.stage.keyboard.top + g.centerY(); h.pull(x, y); val was = shape(h.flight!!)
        h.finger(MotionEvent.ACTION_UP, x, y); val b = h.stage.board!!; assertNull(h.stage.panel); h.io(); h.settle(600); assertNull(h.flight); assertEquals(1f, b.alpha, 0f); near("only its rim goes", was, android.graphics.Rect(b.left, b.top + h.top, b.right, b.bottom + h.top).apply { inset(dp(5), dp(5)) }); h.close() }
    @Test @Config(qualifiers = INNER) fun draggedOut() { org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true); val h = halves(); h.opened("一段要留着看的文字"); val x = dp(300f); val y = h.stage.strip.top - dp(200f); h.pull(x, y); val was = shape(h.flight!!); assertTrue("under the finger", was.contains(x.toInt(), y.toInt() + h.top))
        h.finger(MotionEvent.ACTION_UP, x, y); val f = field(h.service, "floats") as dev.typemore.ime.ui.Floats; assertEquals(1, f.count); assertNull(h.stage.panel); h.settle(600); assertNull(h.flight); val o = (field(f, "all") as List<*>)[0]!!; val lp = field(o, "lp") as android.view.WindowManager.LayoutParams; assertEquals(1f, (field(o, "sheet") as android.view.View).alpha, 0f)
        near("where it was let go", was, android.graphics.Rect(lp.x, lp.y, lp.x + lp.width, lp.y + lp.height).apply { inset(dp(6), dp(6)) }); h.close() }
    /** On a phone, too, where there is no other place for it. */
    @Test fun draggedOutOfAPhone() { org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true); val h = Harness { shotsHint = false }; h.opened("一段要留着看的文字"); h.pull(dp(200f), h.stage.keyboard.top + dp(120f)); assertEquals(1f, h.stage.keyboard.alpha, 0f); assertNull(h.flight!!.gap); h.finger(MotionEvent.ACTION_MOVE, dp(200f), h.stage.strip.top - dp(150f)); h.settle(300); h.finger(MotionEvent.ACTION_UP, dp(200f), h.stage.strip.top - dp(150f)); h.settle(600); assertEquals(1, (field(h.service, "floats") as dev.typemore.ime.ui.Floats).count); assertNull(h.stage.panel); h.close() }
    /** Close above the keyboard there is no room below the finger. */
    @Test @Config(qualifiers = INNER) fun draggedJustOut() { org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true); val h = halves(); h.opened("一段要留着看的文字"); val y = h.stage.strip.top - dp(10f); h.pull(dp(300f), y); assertTrue(shape(h.flight!!).bottom <= h.stage.strip.top + h.top); h.finger(MotionEvent.ACTION_CANCEL, dp(300f), y); h.settle(600); assertNull(h.flight); assertNotNull(h.stage.panel); assertEquals(0, (field(h.service, "floats") as dev.typemore.ime.ui.Floats).count); h.close() }
    @Test @Config(qualifiers = INNER) fun draggedOutForbidden() { org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false); val h = halves(); h.opened("一段要留着看的文字"); val y = h.stage.strip.top - dp(60f); h.pull(dp(300f), y); h.finger(MotionEvent.ACTION_UP, dp(300f), y); h.settle(600); assertNull(h.flight); assertTrue("asks for the permission", h.stage.strip.asking); assertEquals(1f, h.stage.panel!!.alpha, 0f); h.close() }
    /** Slowly and straight up, where the list could take it for scrolling. */
    @Test @Config(qualifiers = INNER) fun draggedSlowlyUp() { val h = halves(); h.opened("一段要留着看的文字"); val x = dp(80f); val y = h.stage.keyboard.top + dp(40f); h.finger(MotionEvent.ACTION_DOWN, x, y); h.settle(500); for (k in 1..20) h.finger(MotionEvent.ACTION_MOVE, x, y - dp(k.toFloat())); assertNotNull(h.flight); h.finger(MotionEvent.ACTION_UP, x, y - dp(20f)); h.settle(600); assertNull(h.flight); assertNotNull(h.stage.panel); h.close() }
    /** The keyboard may go while something is under the finger, and the finger may be quicker than the store. */
    @Test @Config(qualifiers = INNER) fun draggedAway() { val h = halves(); h.opened("一段要留着看的文字"); val g = h.keys.gap()!!; h.pull(dp(250f), h.stage.keyboard.top + dp(60f)); h.service.onFinishInputView(true); assertNull(h.flight); h.settle(300); h.start(); h.opened("另一段"); val x = dp(80f); val y = h.stage.keyboard.top + dp(40f)
        h.finger(MotionEvent.ACTION_DOWN, x, y); h.settle(500); h.finger(MotionEvent.ACTION_MOVE, x + dp(12f), y); h.finger(MotionEvent.ACTION_UP, g.centerX(), h.stage.keyboard.top + g.centerY()); repeat(3) { h.io(); h.settle(300) }; assertNotNull(h.stage.board); assertNull(h.flight); h.close() }
    /** Held and let go, it is only chosen, and the list still moves under the finger otherwise. */
    @Test fun onlyHeld() { val h = Harness { shotsHint = false }; h.opened("一段文字"); val x = dp(60f).toFloat(); val y = h.stage.keyboard.top + dp(40f); h.finger(MotionEvent.ACTION_DOWN, x, y); h.settle(500); h.finger(MotionEvent.ACTION_UP, x, y); h.settle(100); h.shot("held"); assertNotNull(h.stage.panel); assertEquals("", h.text); h.close() }
}
