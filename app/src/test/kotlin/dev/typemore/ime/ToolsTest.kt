package dev.typemore.ime

import android.text.InputType
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import dev.typemore.ime.layout.Extra
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.StripView.Tool
import dev.typemore.ime.ui.TilePanel
import dev.typemore.ime.ui.ToolPanel
import dev.typemore.ime.ui.dp
import org.robolectric.Shadows.shadowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The buttons above the keys: which there are, what they offer for selected text, and the one that takes things back. And what Enter and Shift do besides. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class ToolsTest {
    private val send = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    private fun Harness.until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { check(System.nanoTime() < end) { "timed out: $what; text=$text" }; Thread.sleep(10); settle(20) } }
    private fun Harness.toolX(t: Tool) = StripView::class.java.getDeclaredMethod("toolX", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(stage.strip, stage.strip.tools.indexOf(t)) as Float
    private fun Harness.select(a: Int, b: Int) { val s = edit.selectionStart; edit.setSelection(a, b); service.onUpdateSelection(s, s, a, b, -1, -1); settle(200); settle() }
    private val Harness.selected get() = edit.text.substring(edit.selectionStart, edit.selectionEnd)
    private val Harness.picks get() = stage.strip.picks.map { it.text }
    private fun Harness.pick(s: String) { stage.strip.picks.first { it.text == s }.run(); settle(200); settle() }
    /** Where the middle of a chip is. */
    private fun Harness.chip(i: Int): Float { val l = StripView::class.java.getDeclaredMethod("chips").apply { isAccessible = true }.invoke(stage.strip) as List<*>; val c = l[i]!!; fun f(n: String) = c.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(c) as Float
        return (f("l") + f("r")) / 2 }
    private fun Harness.stripTouch(a: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); stage.strip.dispatchTouchEvent(e); e.recycle() }
    private fun Harness.back() { assertTrue("a button to take it back", stage.strip.undoable); stripTap(stage.strip.width - dp(8f) - dp(44f) * 1.5f); settle(100); assertFalse(stage.strip.undoable) }

    // ---- which buttons

    @Test fun toolsAsBefore() { val h = Harness(); assertEquals(listOf(Tool.EMOJI, Tool.CLIP, Tool.TRANSLATE, Tool.HAND, Tool.MODES, Tool.SETTINGS), h.stage.strip.tools); h.close() }
    @Test fun othersChosen() {
        val h = Harness { tools = "HANT UNDO NONSENSE HIDE UNDO COPY" }; assertEquals("the way to choose stays", listOf(Tool.HANT, Tool.UNDO, Tool.COPY, Tool.MODES), h.stage.strip.tools); h.shot("tools_four")
        h.stripTap(h.toolX(Tool.HANT)); h.settle(300); assertEquals(Lang.HANT, h.keys.lang); h.shot("tools_hant"); h.stripTap(h.toolX(Tool.HANT)); h.settle(300); assertEquals(Lang.ZH, h.keys.lang)
        h.answers = Harness.Answers.NOTHING; h.type("nihao "); h.stage.strip.show(dev.typemore.ime.ime.Snap(0, false, false, "", 0, emptyArray(), emptyArray(), -1)); h.stripTap(h.toolX(Tool.UNDO)); h.until("undone") { h.text.isEmpty() }; h.close()
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun oddNumberOnHalves() { val h = Harness { tools = "EMOJI CLIP MODES HANT PASTE"; setMode(Posture.INNER_PORT, Mode.SPLIT) }; val x = h.stage.strip.tools.map { h.toolX(it) }; val mid = h.stage.strip.width / 2f; assertEquals("the left thumb has the odd one", 3, x.count { it < mid }); assertEquals(x, x.sorted()); h.shot("tools_split"); h.close() }
    @Test fun oneToolOnHalves() { val h = Harness { tools = "MODES"; setMode(Posture.OUTER_PORT, Mode.SPLIT) }; h.stripTap(h.toolX(Tool.MODES)); assertTrue(h.stage.panel is TilePanel); h.close() }

    private fun ToolPanel.at(t: Tool): Pair<Float, Float> { val l = javaClass.getDeclaredMethod("places").apply { isAccessible = true }.invoke(this) as List<*>; val r = (l.first { (it as Pair<*, *>).first == t } as Pair<*, *>).second as android.graphics.RectF; return r.centerX() to r.centerY() }
    private fun ToolPanel.touch(a: Int, p: Pair<Float, Float>) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, p.first, p.second, 0); dispatchTouchEvent(e); e.recycle() }
    private fun ToolPanel.tap(t: Tool) { val p = at(t); touch(MotionEvent.ACTION_DOWN, p); touch(MotionEvent.ACTION_UP, p) }
    @Test fun choosing() {
        val h = Harness(); h.settle(300); h.stripTouch(MotionEvent.ACTION_DOWN, h.toolX(Tool.EMOJI), 40f); h.settle(600); h.stripTouch(MotionEvent.ACTION_UP, h.toolX(Tool.EMOJI), 40f); h.settle(400); val p = h.stage.panel as ToolPanel; h.shot("tools_panel")
        p.tap(Tool.HANT); p.tap(Tool.SETTINGS); p.tap(Tool.MODES); assertEquals(listOf(Tool.EMOJI, Tool.CLIP, Tool.TRANSLATE, Tool.HAND, Tool.MODES, Tool.HANT), Tool.chosen)
        val from = p.at(Tool.PASTE); val to = p.at(Tool.CLIP); p.touch(MotionEvent.ACTION_DOWN, from); p.touch(MotionEvent.ACTION_MOVE, from.first + dp(20f) to from.second); p.touch(MotionEvent.ACTION_MOVE, to); h.shot("tools_drag", 0); p.touch(MotionEvent.ACTION_UP, to); assertEquals(listOf(Tool.EMOJI, Tool.PASTE, Tool.CLIP, Tool.TRANSLATE, Tool.HAND, Tool.MODES, Tool.HANT), Tool.chosen)
        val e = p.at(Tool.EMOJI); val low = p.at(Tool.COPY); p.touch(MotionEvent.ACTION_DOWN, e); p.touch(MotionEvent.ACTION_MOVE, low); p.touch(MotionEvent.ACTION_UP, low); assertFalse(Tool.EMOJI in Tool.chosen); p.tap(Tool.EMOJI); p.tap(Tool.COPY); p.tap(Tool.CUT); assertEquals("no more than fit", 8, Tool.chosen.size); assertFalse(Tool.CUT in Tool.chosen)
        h.shot("tools_full"); h.settle(); h.stripTap(h.stage.strip.width - dp(20f)); h.settle(400); assertNull(h.stage.panel); assertEquals(Tool.chosen, h.stage.strip.tools); h.shot("tools_eight"); h.close()
    }
    @Test @Config(sdk = [34], qualifiers = "w800dp-h360dp-land-420dpi") fun choosingLow() { val h = Harness { theme = 2 }; h.service.onTools(); h.settle(400); h.shot("tools_low"); (h.stage.panel as ToolPanel).tap(Tool.PASTE); assertTrue(Tool.PASTE in Tool.chosen); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun choosingUnfolded() { val h = Harness(); h.service.onTools(); h.settle(400); h.shot("tools_inner"); h.close() }

    // ---- simplified and traditional

    @Test fun onlyOneKindOfChinese() {
        val h = Harness { langs = 0b011; order = listOf(Lang.EN, Lang.ZH, Lang.JA, Lang.HANT); lang = Lang.ZH }; assertEquals(Lang.ZH, h.keys.lang); h.service.onKey(Key(K.HANT), "", 0); h.settle(300)
        assertEquals(Lang.HANT, h.keys.lang); assertEquals("in the place of the other", listOf(Lang.EN, Lang.HANT), Prefs.languages); h.type("fanti "); assertEquals("繁體", h.text)
        h.tap(h.code(K.LANG)); h.settle(300); assertEquals(Lang.EN, h.keys.lang); h.tap(h.code(K.LANG)); h.settle(300); assertEquals("and it stays that way", Lang.HANT, h.keys.lang); h.service.onKey(Key(K.HANT), "", 0); h.settle(300); assertEquals(listOf(Lang.EN, Lang.ZH), Prefs.languages); h.close()
    }
    @Test fun bothKinds() { val h = Harness { langs = 15 }; val was = Prefs.languages; h.service.onKey(Key(K.HANT), "", 0); h.settle(300); assertEquals(Lang.HANT, h.keys.lang); assertEquals(was, Prefs.languages); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun hantKeyDrawn() { val h = Harness { setMode(Posture.INNER_PORT, Mode.SPLIT) }; val a = h.stage.arrange!!; val m = a.width(h.stage.screen) / 2; h.service.arranged(a.copy(extras = listOf(Extra(Key(K.HANT), m - 25f, a.row, 50f, a.row))), true); h.settle(50); h.shot("hant_key"); h.tap(h.code(K.HANT)); h.settle(300); assertEquals(Lang.HANT, h.keys.lang); h.shot("hant_key_old"); h.close() }

    // ---- what is selected

    @Test fun capitals() {
        val h = Harness(); Profiles.store(emptyList()); h.edit.setText("say hello world now"); h.select(4, 15); assertEquals(listOf("Aa", "()"), h.picks); h.shot("pick_latin"); val seen = ArrayList<String>()
        repeat(4) { h.pick("Aa"); seen += h.selected }; assertEquals(listOf("Hello World", "HELLO WORLD", "hello world", "Hello World"), seen); assertEquals("say Hello World now", h.text); h.back(); h.until("one step back") { h.text == "say hello world now" }; h.close()
    }
    @Test fun capitalsAsTheyWere() { val h = Harness(); Profiles.store(emptyList()); h.edit.setText("iPhone ok"); h.select(0, 6); val seen = List(4) { h.pick("Aa"); h.selected }; assertEquals(listOf("Iphone", "IPHONE", "iphone", "iPhone"), seen); h.close() }
    @Test fun characters() {
        val h = Harness(); Profiles.store(emptyList()); h.edit.setText("他的头发干了"); h.select(2, 6); assertEquals(listOf("繁", "（）"), h.picks); h.shot("pick_han"); h.pick("繁"); assertEquals("他的頭髮乾了", h.text); assertEquals("頭髮乾了", h.selected); assertEquals("简", h.picks[0]); h.pick("简"); assertEquals("他的头发干了", h.text); h.close()
    }
    @Test fun nothingToTurn() { val h = Harness(); Profiles.store(emptyList()); h.edit.setText("你好 ひらがなの髪"); h.select(0, 2); assertEquals("the same in both", listOf("（）"), h.picks); h.select(3, 9); assertEquals("Japanese", listOf("（）"), h.picks); h.select(2, 2); assertEquals(emptyList<String>(), h.picks); h.close() }
    @Test fun brackets() {
        val h = Harness(); Profiles.store(emptyList()); h.edit.setText("看红楼梦吧"); h.select(1, 4); val i = h.picks.indexOf("（）"); h.stripTouch(MotionEvent.ACTION_DOWN, h.chip(i), 40f); h.settle(500); h.shot("pick_menu", 100); val w = dp(44f)
        val menu = h.stage.overlay.javaClass.getDeclaredField("items").apply { isAccessible = true }.get(h.stage.overlay) as List<*>; fun f(n: String) = h.stage.overlay.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(h.stage.overlay)
        val cols = f("cols") as Int; val at = menu.indexOf("《》"); assertTrue(at >= 0)
        val x = f("mx") as Float + f("cw") as Float * (at % cols + .5f); val y = f("my") as Float + f("ch") as Float * (at / cols + .5f) - h.stage.strip.top; h.stripTouch(MotionEvent.ACTION_MOVE, x, y); h.stripTouch(MotionEvent.ACTION_UP, x, y); h.settle(200); h.settle()
        assertEquals("看《红楼梦》吧", h.text); assertEquals("红楼梦", h.selected); assertEquals("remembered", "《》", Prefs.wrapWide); h.pick("《》"); assertEquals("and off again", "看红楼梦吧", h.text); assertEquals("红楼梦", h.selected)
        h.pick("《》"); h.select(1, 6); assertEquals("《红楼梦》", h.selected); h.pick("《》"); assertEquals("看红楼梦吧", h.text); h.back(); h.until("back") { h.text == "看《红楼梦》吧" }; assertTrue(w > 0); h.close()
    }
    @Test fun translated() { FakeLlm(delayMs = 80).use { s -> val h = Harness(); Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); h.edit.setText("好的，我知道了"); h.select(3, 7); assertEquals("日本語", h.picks[0]); h.shot("pick_translate")
        val it = h.chip(0); h.stage.strip.picks[0].run(); assertTrue(h.stage.strip.picks[0].busy); assertEquals("nothing moves", it, h.chip(0)); h.until("translated") { h.text == "好的，【我知道了】" }; assertTrue("into 日本語" in s.seen[0].body.getString("system")); h.settle(200); assertEquals("【我知道了】", h.selected); h.back(); h.until("back") { h.text == "好的，我知道了" }
        // Held, it asks for the language.
        h.select(3, 7); h.stripTouch(MotionEvent.ACTION_DOWN, h.chip(0), 40f); h.settle(500); h.stripTouch(MotionEvent.ACTION_UP, h.chip(0), 40f); h.settle(300); val p = h.stage.panel as TilePanel; val tiles = p.javaClass.getDeclaredField("tiles").apply { isAccessible = true }.get(p) as List<*>; (tiles.first { (it as TilePanel.Tile).label == Langs.EN } as TilePanel.Tile).run(); h.until("English") { h.text == "好的，【我知道了】" }; assertTrue("into English" in s.seen.last().body.getString("system")); h.close() } }
    @Test fun translatedTooLate() { FakeLlm(delayMs = 200).use { s -> val h = Harness(); Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); h.edit.setText("好的，我知道了"); h.select(3, 7); h.stage.strip.picks[0].run(); h.edit.setSelection(0, 2); h.service.onUpdateSelection(3, 7, 0, 2, -1, -1); h.until("an answer without a place") { h.stage.strip.prompting }; assertEquals("好的，我知道了", h.text); h.shot("pick_late"); h.close() } }
    @Test fun failed() { FakeLlm(401).use { s -> val h = Harness(); Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); h.edit.setText("好的"); h.select(0, 2); h.stripTap(h.chip(0)); h.until("an error") { !h.stage.strip.picks[0].busy }; assertEquals("好的", h.text); h.close() } }
    @Test fun otherToolsAndBack() { val h = Harness(); Profiles.store(emptyList()); h.edit.setText("hello"); h.select(0, 5); h.stripTap(dp(24f)); h.settle(200); h.stripTap(h.toolX(Tool.MODES)); assertTrue(h.stage.panel is TilePanel); h.service.closePanel(); h.select(1, 5); assertEquals(2, h.picks.size); h.type("n"); h.settle(200); assertTrue("candidates come first", h.stage.strip.showingCands); h.close() }
    @Test fun secretsStay() { val h = Harness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD); h.edit.setText("hunter two"); h.select(0, 6); assertEquals(emptyList<String>(), h.picks); h.close() }

    // ---- taking back

    private fun Harness.slide(keys: Float) { val d = code(K.DEL); swipe(listOf(d.x to d.y, d.x - dp(18f) - dp(11f) * (keys + .5f) to d.y)) }
    @Test fun afterSliding() { val h = Harness(); h.type("jintiantianqihenhao "); h.settle(); val all = h.text; assertTrue(all, all.length > 5); h.slide(3f); assertEquals(all.dropLast(4), h.text); h.shot("undo_button", 100); h.back(); h.until("all of it") { h.text == all }; h.close() }
    @Test fun emojiGoWhole() { val h = Harness(); h.edit.setText("好👨‍👩‍👧👍🏽a"); h.edit.setSelection(h.edit.length()); h.start(); h.slide(2f); assertEquals("the touch takes one and the stroke two", "好", h.text); h.close() }
    @Test fun goneWithTheNextKey() { val h = Harness(); h.edit.setText("one two three four"); h.edit.setSelection(18); h.start(); h.slide(6f); assertTrue(h.stage.strip.undoable); h.type("n"); assertFalse(h.stage.strip.undoable); h.slide(3f); h.settle(9000); assertFalse("or after a while", h.stage.strip.undoable); h.close() }
    @Test fun afterPasting() { val h = Harness(); h.ctl.paste("一段贴进来的文字"); h.settle(); h.back(); h.until("gone") { h.text.isEmpty() }; h.ctl.paste("123456", true); h.settle(); assertFalse("not for secrets", h.stage.strip.undoable); h.close() }
    @Test fun pasteTool() {
        val h = Harness { tools = "PASTE CUT"; clipSuggest = false }; val cm = h.app.getSystemService(android.content.ClipboardManager::class.java); cm.setPrimaryClip(android.content.ClipData.newPlainText("", "贴这个")); h.settle(); h.stripTap(h.toolX(Tool.PASTE)); h.until("pasted") { h.text == "贴这个" }; h.back(); h.until("gone") { h.text.isEmpty() }
        cm.setPrimaryClip(android.content.ClipData.newPlainText("", "hunter2").apply { description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } }); FakeLlm().use { s -> Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); h.service.onTool(Tool.TRANSLATE); h.settle(400); h.service.onTool(Tool.PASTE); h.settle(600); Thread.sleep(200); h.settle(); assertEquals("a secret goes to no translator", 0, s.seen.size) }; h.close()
    }
    @Test fun heldDelete() { val h = Harness(); h.edit.setText("abcdefghijklmnopqrstuvwxyz"); h.edit.setSelection(26); h.start(); for (i in 1..9) h.service.onRepeat(Key(K.DEL), i); h.settle(); h.back(); h.until("back") { h.text.length == 26 }; h.close() }
    /** One is enough, and however many there were, they come back together. */
    @Test fun touchedDelete() {
        val h = Harness(); h.type("jintiantianqihenhao "); h.settle(); val all = h.text; val d = h.code(K.DEL); h.tap(d); h.settle(); assertEquals(all.dropLast(1), h.text); h.shot("undo_one", 100); h.back(); h.until("the one") { h.text == all }
        repeat(3) { h.tap(d); if (it > 0) assertTrue("it stays where it is", h.stage.strip.undoable); h.settle() }; assertEquals(all.dropLast(3), h.text); h.back(); h.until("all three") { h.text == all }; h.close()
    }
    @Test fun notForPinyin() { val h = Harness(); h.type("nihao"); h.tap(h.code(K.DEL)); h.settle(); assertFalse("nothing of the text is gone", h.stage.strip.undoable); h.close() }
    @Test fun intoAWord() { val h = Harness { lang = Lang.EN }; h.edit.setText("say hello "); h.edit.setSelection(10); h.start(); val d = h.code(K.DEL); repeat(3) { h.tap(d); h.settle() }; assertEquals("say hel", h.text); h.back(); h.until("the word and the space") { h.text == "say hello " }; h.close() }
    // For the left hand the button is at the left end, behind the one that leads to the others if that is there.
    private fun Harness.stripF(n: String) = StripView::class.java.getDeclaredMethod("get" + n.replaceFirstChar { it.uppercase() }).apply { isAccessible = true }.invoke(stage.strip) as Float
    private fun Harness.backLeft(i: Int) { assertTrue("a button to take it back", stage.strip.undoable); stripTap(dp(8f) + dp(44f) * (i + .5f)); settle(100); assertFalse(stage.strip.undoable) }
    private fun lefty(rail: Boolean = true, more: Prefs.() -> Unit = {}) = Harness { setMode(Posture.OUTER_PORT, Mode.LEFT); this.rail = rail; more() }
    @Test fun leftHand() {
        val h = lefty(); h.ctl.paste("一段贴进来的文字"); h.settle(400); h.shot("undo_left", 100); h.backLeft(0); h.until("gone") { h.text.isEmpty() }; h.close()
    }
    @Test fun leftHandWithButtons() {
        val h = lefty(false); val was = h.toolX(Tool.EMOJI); h.ctl.paste("一段贴进来的文字"); h.settle(400); h.shot("undo_left_tools", 100); assertTrue("the others make room", h.toolX(Tool.EMOJI) > dp(52f)); h.backLeft(0); h.until("gone") { h.text.isEmpty() }; assertEquals(was, h.toolX(Tool.EMOJI), .5f)
        h.edit.setText("one two"); h.start(); h.select(0, 3); assertTrue(h.picks.isNotEmpty()); h.stage.strip.undoable = true; h.settle(100); h.shot("undo_left_picks", 100); assertTrue("beside the button to the others", h.chip(0) > dp(8f) + dp(88f)); h.backLeft(1); h.close()
    }
    @Test fun leftHandWithCandidates() {
        val h = lefty { lang = Lang.EN }; h.edit.setText("say hello "); h.edit.setSelection(10); h.start(); val d = h.code(K.DEL); repeat(3) { h.tap(d); h.settle() }; assertEquals("say hel", h.text); assertTrue(h.stage.strip.showingCands); h.shot("undo_left_cands", 100); val x = h.stripF("left"); assertEquals(dp(52f), x, .5f)
        h.settle(9000); assertFalse(h.stage.strip.undoable); assertEquals("nothing moves by itself", x, h.stripF("left"), .5f); h.type("p"); h.settle(); assertEquals("until there are others", dp(8f), h.stripF("left"), .5f)
        repeat(2) { h.tap(d); h.settle() }; h.backLeft(0); h.until("back") { h.text != "say he" }; h.close()
    }
    @Test fun rightHandAsBefore() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.RIGHT) }; h.ctl.paste("一段贴进来的文字"); h.settle(400); h.shot("undo_right", 100); h.back(); h.until("gone") { h.text.isEmpty() }; h.close() }
    @Test fun whileTranslating() { FakeLlm(delayMs = 5).use { s -> val h = Harness { trDelay = 150 }; Profiles.store(listOf(Profile(1, "t", true, s.url, "m-1", "k", ""))); h.service.onTool(Tool.TRANSLATE); h.settle(400); h.type("jintiantianqihenhao "); h.until("translated") { h.text.startsWith("【今天") }; val was = h.text
        val d = h.code(K.DEL); h.touch(MotionEvent.ACTION_DOWN, d.x, d.y); h.settle(30); h.touch(MotionEvent.ACTION_MOVE, d.x - dp(20f), d.y); h.touch(MotionEvent.ACTION_MOVE, d.x - dp(18f) - dp(36f), d.y); h.settle(50); assertEquals(3, h.stage.translate.marked); h.shot("translate_marked", 50)
        h.touch(MotionEvent.ACTION_UP, d.x - dp(54f), d.y); /* one step at a time: a spinner that turns lets the 8 seconds of the button pass at once */ val end = System.nanoTime() + 10_000_000_000; while (!h.stage.strip.undoable) { check(System.nanoTime() < end) { "no button to take it back" }; if (shadowOf(android.os.Looper.getMainLooper()).nextScheduledTaskTime.isZero) Thread.sleep(2) else shadowOf(android.os.Looper.getMainLooper()).runOneTask() }; h.settle(); assertEquals(0, h.stage.translate.marked); h.until("less") { h.text.length == was.length - 4 }; h.service.onTakeBack(); h.until("all of it again") { h.text == was }; repeat(2) { h.tap(d); h.settle(60) }; h.until("two less") { h.text.length == was.length - 2 }; h.service.onTakeBack(); h.until("both again") { h.text == was }; h.close() } }

    // ---- Enter and Shift

    private fun Harness.enterUp() { val e = code(K.ENTER); flick(e, 0f, -1f); settle(20) }
    @Test fun upToSend() { val h = Harness(); h.onSend = { h.edit.setText("") }; h.type("nihao "); val e = h.code(K.ENTER); h.touch(MotionEvent.ACTION_DOWN, e.x, e.y); h.touch(MotionEvent.ACTION_MOVE, e.x, e.y - e.dh * .9f); h.shot("enter_up", 50); h.touch(MotionEvent.ACTION_MOVE, e.x, e.y); h.touch(MotionEvent.ACTION_UP, e.x, e.y); h.settle(); assertEquals("back down it is Enter", "你好\n", h.text); assertEquals(emptyList<String>(), h.asked); h.enterUp(); repeat(20) { h.settle(20) }; assertEquals("action ${EditorInfo.IME_ACTION_SEND}", h.asked[0]); h.close() }
    /** Held it sends at once, and only once, whatever the finger does then. Where Enter itself sends it makes no difference. */
    @Test fun enterHeld() { val h = Harness(); h.onSend = { h.edit.setText("") }; h.type("nihao "); val e = h.code(K.ENTER); h.touch(MotionEvent.ACTION_DOWN, e.x, e.y); h.settle(100); assertEquals("你好", h.text); h.settle(900); repeat(20) { h.settle(20) }; assertEquals(null, h.stage.panel); assertEquals("", h.text); val n = h.asked.size; h.touch(MotionEvent.ACTION_UP, e.x, e.y); h.settle(); assertEquals("", h.text); assertEquals(n, h.asked.size)
        h.type("nihao "); h.touch(MotionEvent.ACTION_DOWN, e.x, e.y); h.settle(900); repeat(20) { h.settle(20) }; h.touch(MotionEvent.ACTION_MOVE, e.x, e.y - e.dh * .9f); h.touch(MotionEvent.ACTION_UP, e.x, e.y - e.dh * .9f); repeat(20) { h.settle(20) }; assertEquals("", h.text); assertEquals("sent once more", n * 2, h.asked.size)
        val o = Harness(send, EditorInfo.IME_ACTION_SEND); o.info.imeOptions = EditorInfo.IME_ACTION_SEND; o.start(); o.type("nihao "); val k = o.code(K.ENTER); o.touch(MotionEvent.ACTION_DOWN, k.x, k.y); o.settle(900); repeat(20) { o.settle(20) }; assertEquals(emptyList<String>(), o.asked); o.touch(MotionEvent.ACTION_UP, k.x, k.y); o.settle(); assertEquals(1, o.asked.size) }
    @Test fun upForANewLine() { val h = Harness(send, EditorInfo.IME_ACTION_SEND); h.info.imeOptions = EditorInfo.IME_ACTION_SEND /* a text field of the system would keep Enter for new lines */; h.start(); h.type("nihao "); h.shot("enter_line", 50); h.enterUp(); assertEquals("你好\n", h.text); assertEquals(emptyList<String>(), h.asked); h.tap(h.code(K.ENTER)); h.settle(); assertEquals(1, h.asked.size); h.close() }
    @Test fun upForNothing() { val h = Harness(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH); h.enterUp(); assertEquals(listOf("action ${EditorInfo.IME_ACTION_SEARCH}"), h.asked); h.close() }

    @Test fun shiftCuts() {
        val h = Harness(); h.type("xi"); h.shot("shift_cuts", 50); h.tap(h.code(K.SHIFT)); h.settle(1); assertEquals("still small letters", 0, h.keys.shift); h.type("an"); assertTrue(h.cands().take(5).toString(), "西安" in h.cands().take(3)); h.type(" "); h.tap(h.code(K.SHIFT)); assertEquals("nothing to cut", 1, h.keys.shift); h.close()
    }
    @Test fun shiftHeldForCapitals() {
        val h = Harness(); h.type("ni"); val s = h.code(K.SHIFT); h.touch(MotionEvent.ACTION_DOWN, s.x, s.y); h.settle(500); assertEquals(1, h.keys.shift); h.touch(MotionEvent.ACTION_UP, s.x, s.y); h.settle(1); assertEquals("for the next letter", 1, h.keys.shift); h.close()
    }
    @Test fun shiftInDoublePinyin() { val h = Harness { scheme = 1 }; h.type("ni"); h.tap(h.code(K.SHIFT)); h.settle(1); assertEquals(0, h.keys.shift); h.type("hc "); assertEquals("你好", h.text); h.close() }
    @Test fun shiftInEnglish() { val h = Harness { langs = 2; lang = Lang.EN; autocap = false }; h.type("ab"); h.tap(h.code(K.SHIFT)); assertEquals(1, h.keys.shift); h.close() }
}
