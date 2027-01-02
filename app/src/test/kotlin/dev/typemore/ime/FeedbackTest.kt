package dev.typemore.ime

import android.content.Intent
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import dev.typemore.ime.layout.K
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.ui.RowList
import dev.typemore.ime.ui.StripView.Tool
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Things people ran into with version 0.0.1. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class FeedbackTest {
    private fun fields(v: View): List<EditText> = if (v is EditText) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { fields(v.getChildAt(it)) } else emptyList()
    /** Typing into the app's own settings, which store every change while the keyboard is still composing. */
    @Test fun chineseInOwnSettings() { val h = Harness(); val a = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "translate")).setup().get()
        val f = fields(a.window.decorView).filter { it.inputType and InputType.TYPE_MASK_VARIATION != InputType.TYPE_TEXT_VARIATION_PASSWORD && it.inputType and InputType.TYPE_MASK_VARIATION != InputType.TYPE_TEXT_VARIATION_URI }; assertTrue(f.isNotEmpty())
        for (e in f) { h.focus(e); h.edit.setText(""); h.type("shiyongkouyu"); assertTrue("still composing: ${h.text}", h.text.replace("'", "").replace(" ", "") == "shiyongkouyu"); h.type(" "); assertEquals("使用口语", h.text) }; assertEquals("使用口语", Prefs.trStyle); h.close() }

    private fun Harness.hold(c: dev.typemore.ime.layout.Cell, dx: Float = 0f) { touch(MotionEvent.ACTION_DOWN, c.cx, c.cy); settle(400); if (dx != 0f) { touch(MotionEvent.ACTION_MOVE, c.cx + dx, c.cy); }; touch(MotionEvent.ACTION_UP, c.cx + dx, c.cy); settle() }
    /** On the letters: 。, and a plain dot by holding. Between digits: a plain dot, and 。 by holding. */
    private fun dots() { for (lang in listOf(Lang.ZH, Lang.JA)) { val h = Harness { this.lang = lang }; h.hold(h.cell("。")); assertEquals("just letting go", ".", h.text); h.tap(h.cell("。")); h.settle(); assertEquals(".。", h.text)
        for (page in listOf(K.SYM, K.SYM2)) { h.edit.setText(""); h.tap(h.code(page)); h.settle(); val y = h.code(K.SPACE).cy; val at = h.keys.geometry!!.cells.filter { it.t < y && it.b > y && it.key.code == K.TEXT }.maxBy { it.l }; h.tap(at); h.settle(); assertEquals(".", h.text); h.hold(at); assertEquals(".。", h.text) }; h.shot("dot_$lang"); h.close() } }
    @Test fun plainDot() = dots()
    @Test @Config(sdk = [34], qualifiers = INNER) fun plainDotSplit() = dots()
    @Test @Config(sdk = [34], qualifiers = INNER) fun versionNumber() { val h = Harness(); h.type("yige "); h.tap(h.code(K.SYM)); h.settle(); for (c in "0.0.2.1") { h.tap(h.cell("$c")); h.settle() }; h.tap(h.code(K.SPACE)); h.settle(); h.edit.setText(h.text.trimEnd()); h.edit.setSelection(h.text.length); assertEquals("一个 0.0.2.1", h.text)
        h.touch(MotionEvent.ACTION_DOWN, h.cell("。").cx, h.cell("。").cy); h.settle(400); h.shot("dot_menu", 0); h.touch(MotionEvent.ACTION_CANCEL, h.cell("。").cx, h.cell("。").cy); h.close() }
    /** Whatever is first in a menu is what lifting the finger types, on either side of the keyboard. */
    @Test fun menuStartsWithTheFirst() { val h = Harness(); for (s in listOf("。", "，", "q", "p", "a", "l")) { h.edit.setText(""); val c = h.cell(s); h.hold(c); assertEquals(s, c.key.more[0], h.text) }; h.close() }

    /** Holding a full-width symbol and letting go types the half-width one. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun halfWidthByHolding() { for ((lang, page, want) in listOf(Triple(Lang.ZH, K.SYM, "（( ）) ？? ！! ：: ；; 、, “\" ”\" ～~"), Triple(Lang.ZH, K.SYM2, "【[ 】] 《< 》> 〈< 〉>"), Triple(Lang.JA, K.SYM, "（( ）) ？? ！! ：: ＆& ー-"))) { val h = Harness { this.lang = lang }
        h.tap(h.code(K.SYM)); h.settle(); if (page == K.SYM2) { h.tap(h.code(K.SYM2)); h.settle() }; for (w in want.split(' ')) { h.edit.setText(""); h.hold(h.cell(w.take(1))); assertEquals(w.drop(1), h.text) }
        if (page == K.SYM) { assertTrue("¿" in h.cell("？").key.more); assertTrue("¡" in h.cell("！").key.more); val c = h.cell("？"); h.touch(MotionEvent.ACTION_DOWN, c.cx, c.cy); h.settle(400); h.shot("symbols_menu_$lang", 0); h.touch(MotionEvent.ACTION_CANCEL, c.cx, c.cy) }; h.shot("symbols_${lang}_${-page}"); h.close() } }
    /** Holding a digit offers its other forms, the circled one first. All of them are there, and each can be reached with the finger. */
    private fun digits(name: String) { for (lang in listOf(Lang.ZH, Lang.EN, Lang.JA)) { val h = Harness { this.lang = lang }; h.tap(h.code(K.SYM)); h.settle(); val overlay = h.stage.overlay; fun get(f: String) = overlay.javaClass.getDeclaredField(f).apply { isAccessible = true }.get(overlay)
        for (d in "1234567890") { val c = h.cell("$d"); val more = c.key.more; assertTrue("$d", "$d\uFE0F\u20E3" in more && more.toSet().size == more.size); val p = android.graphics.Paint(); for (x in more) assertTrue("no glyph for $x", p.hasGlyph(x)); h.edit.setText(""); h.hold(c); assertEquals("①②③④⑤⑥⑦⑧⑨⓪"["1234567890".indexOf(d)].toString(), h.text)
            for (want in more) { h.edit.setText(""); h.touch(MotionEvent.ACTION_DOWN, c.cx, c.cy); h.settle(400); @Suppress("UNCHECKED_CAST") val i = (get("items") as List<String>).indexOf(want); val cols = get("cols") as Int; val x = get("mx") as Float + get("cw") as Float * (i % cols + .5f) - h.keys.left; val y = get("my") as Float + get("ch") as Float * (i / cols + .5f) - h.keys.top
                h.touch(MotionEvent.ACTION_MOVE, x, y); if (want == more.last() && d in "10") h.shot("digit_${name}_${lang}_$d", 0); h.touch(MotionEvent.ACTION_UP, x, y); h.settle(); assertEquals(want, h.text) } }; h.close() } }
    @Test fun digitForms() = digits("outer")
    @Test @Config(sdk = [34], qualifiers = INNER) fun digitFormsSplit() = digits("inner")
    /** 1️⃣ begins with a plain 1, but is one emoji: no space before it, and one backspace takes all of it. */
    @Test fun digitEmoji() { val h = Harness(); h.type("hao "); assertEquals("好", h.text); h.ctl.insert("1\uFE0F\u20E3"); h.settle(); assertEquals("好1\uFE0F\u20E3", h.text); h.type("hao "); assertEquals("好1\uFE0F\u20E3好", h.text); repeat(2) { h.tap(h.code(K.DEL)); h.settle() }; assertEquals("好", h.text); h.close() }
    /** Brackets and the like fill only one half of their square, but have to stand in the middle of the key. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun symbolsAreCentred() { val h = Harness { hints = false }; for (page in listOf(K.SYM, K.SYM2)) { h.tap(h.code(page)); h.settle()
        for (c in h.keys.geometry!!.cells.filter { it.key.code == K.TEXT && it.key.text.length == 1 && it.key.text[0] in "（）：；！？、【】《》「」『』〈〉" }) { val w = c.w.toInt(); val b = android.graphics.Bitmap.createBitmap(w, c.h.toInt(), android.graphics.Bitmap.Config.ARGB_8888); h.keys.paint(android.graphics.Canvas(b), c.key, android.graphics.RectF(0f, 0f, c.w, c.h))
            val face = b.getPixel(w / 2, (h.keys.face(c).top - c.t + 3).toInt()); val y0 = (h.keys.face(c).top - c.t + 3).toInt(); val y1 = (h.keys.face(c).bottom - c.t - 3).toInt(); val ink = (w / 5 until w * 4 / 5).filter { x -> (y0 until y1).any { y -> b.getPixel(x, y) != face } }
            assertEquals("${c.key.text} is off centre", c.w / 2, (ink.first() + ink.last() + 1) / 2f, 1.5f) } }; h.close() }

    @Test fun repeatedMarks() { val h = Harness(); h.type("hao "); h.tap(h.code(K.SYM)); h.settle(); repeat(3) { h.tap(h.cell("！")); h.settle() }; assertEquals("好！！！", h.text); h.tap(h.code(K.SPACE)); h.settle(); assertTrue("space goes back to the letters", h.keys.geometry!!.cells.any { it.key.text == "q" }); h.close() }

    // ---- a space between Chinese and Latin
    @Test fun spaceAroundEnglish() { val h = Harness(); h.type("wo "); val wo = h.text; h.type("android"); h.tap(h.code(K.ENTER)); h.settle(); assertEquals("$wo android", h.text); h.type("shiji "); assertTrue(h.text, h.text.startsWith("$wo android ") && h.text.length == "$wo android ".length + 2); h.close() }
    @Test fun spaceAroundNumbers() { val h = Harness(); h.type("wo "); val wo = h.text; h.tap(h.code(K.SYM)); h.settle(); for (c in "12") { h.tap(h.cell("$c")); h.settle() }; assertEquals("$wo 12", h.text); h.tap(h.code(K.ABC)); h.settle(); h.type("sui "); assertEquals("$wo 12 岁", h.text); h.close() }
    @Test fun noSpaceAtPunctuation() { val h = Harness(); h.type("nihao "); h.tap(h.cell("，")); h.settle(); h.type("ok"); h.tap(h.code(K.ENTER)); h.settle(); h.tap(h.cell("。")); h.settle(); assertEquals("你好，ok。", h.text); h.close() }
    @Test fun spaceFromTheEnglishKeyboard() { val h = Harness { langs = 3 }; h.type("nihao "); h.tap(h.code(K.LANG)); h.settle(); h.type("hello"); h.tap(h.code(K.LANG)); h.settle(); assertEquals("你好 hello", h.text.trimEnd()); h.type("shijie "); assertEquals("你好 hello 世界", h.text); h.close() }
    @Test fun deletingTakesTheSpaceToo() { val h = Harness(); h.type("nihao "); h.type("ok"); h.tap(h.code(K.ENTER)); h.settle(); assertEquals("你好 ok", h.text); repeat(2) { h.tap(h.code(K.DEL)); h.settle() }; assertEquals("你好", h.text); h.close() }
    @Test fun canBeSwitchedOff() { val h = Harness { pangu = false }; h.type("nihao "); h.type("ok"); h.tap(h.code(K.ENTER)); h.settle(); assertEquals("你好ok", h.text); h.close() }
    @Test fun noSpaceInUrlsAndPasswords() { val h = Harness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI); h.edit.setText("你好"); h.edit.setSelection(2); h.start(); h.type("ok"); h.settle(); assertEquals("你好ok", h.text); h.close() }

    // ---- where things are
    private fun bar(h: Harness) = h.code(K.LANG).let { it.l to it.r }
    @Test fun languageKeyStaysPut() { for (m in listOf(Mode.FULL, Mode.LEFT, Mode.RIGHT)) for ((scheme, romaji) in listOf(0 to true, 5 to false)) samePlace("$m $scheme", Harness { setMode(Posture.OUTER_PORT, m); this.scheme = scheme; jaRomaji = romaji }) }
    @Test @Config(sdk = [34], qualifiers = INNER) fun languageKeyStaysPutSplit() { for ((scheme, romaji) in listOf(0 to true, 0 to false, 5 to false)) samePlace("split $scheme", Harness { this.scheme = scheme; jaRomaji = romaji }) }
    /** Japanese is typed on the same keyboard as the other two unless someone prefers kana. */
    @Test fun japaneseUsesTheSameKeyboard() { val h = Harness(); val zh = h.keys.geometry!!.cells.filter { it.key.letter != 0 }.associate { it.key.text to it.t }; repeat(2) { h.tap(h.code(K.LANG)); h.settle() }; assertEquals(Lang.JA, Prefs.lang); val ja = h.keys.geometry!!.cells.filter { it.key.letter != 0 }.associate { it.key.text to it.t }; assertEquals(zh, ja); h.type("nihongo "); assertEquals("日本語", h.text); h.shot("outer_romaji"); h.close() }
    private fun samePlace(name: String, h: Harness) { val at = bar(h); repeat(2) { h.tap(h.code(K.LANG)); h.settle(); val b = bar(h); val middle = (at.first + at.second) / 2; assertTrue("$name: $at then $b in ${Lang.names[Prefs.lang]}", b.first < middle && b.second > middle && kotlin.math.abs(b.first - at.first) < dp(3f)) }; h.close() }
    @Test fun bottomRowLikeGboard() { val h = Harness(); val y = h.code(K.SPACE).cy; assertEquals(listOf("?123", "，", "", "", "。", ""), h.keys.geometry!!.cells.filter { it.t < y && it.b > y }.sortedBy { it.l }.map { it.key.label }); assertEquals(K.LANG, h.keys.geometry!!.cells.filter { it.t < y && it.b > y }.sortedBy { it.l }[2].key.code); h.close() }
    @Test fun roomBelowTheKeys() { val h = Harness(); assertTrue(h.keys.height - h.code(K.SPACE).b >= dp(15f)); h.close() }

    @Test @Config(sdk = [34], qualifiers = INNER) fun candidatesAboveTheHalves() {
        val h = Harness(); h.type("shishi"); val g = h.keys.geometry!!; val l = g.cells.filter { it.half == 0 && it.key.letter != 0 }.maxOf { it.r }; val r = g.cells.filter { it.half == 1 && it.key.letter != 0 }.minOf { it.l }
        val first = h.stripText(dp(75f)); assertTrue(first.isNotEmpty()); assertEquals("nothing in the middle", "", h.stripText((l + r) / 2)); assertTrue("nothing at the very edge", h.stripText(dp(20f)).isEmpty())
        h.type("shi"); assertTrue(h.stripText(r + dp(40f)).isNotEmpty()); h.shot("inner_cands"); h.close() }

    private fun Harness.expand(what: String) { type(what); service.onExpand(); settle(400); assertTrue("expanded", stage.panel != null && stage.strip.expanded) }
    private fun Harness.collapsed(why: String) { settle(400); assertTrue(why, stage.panel == null && !stage.strip.expanded && keys.visibility == View.VISIBLE) }
    /** All candidates give way to the keys as soon as one is chosen, even when some of the input is left or other words are suggested. */
    @Test fun choosingCollapses() { val h = Harness(); h.expand("houxuanci"); h.shot("collapse_before")
        // By touch, the first one down there that leaves "ci".
        val p = (h.stage.panel as dev.typemore.ime.ui.CandPanel).flow; val k = (h.stage.strip.above until h.cands().size).first { h.cands()[it].length == 2 }; val w = h.cands()[k]; val row = (0 until p.rows()).first { k in p.row(it) }; val x = (0 until p.width step 6).first { p.at(row, it.toFloat()) == k } + dp(8f)
        for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, p.rowTop(row) + dp(23f), 0); p.dispatchTouchEvent(e); e.recycle() }
        h.collapsed("some input is left"); assertTrue("${h.text} $w", h.text.startsWith(w) && h.text.length > w.length); assertTrue(h.cands().isNotEmpty()); h.shot("collapse_after")
        h.service.onExpand(); h.settle(400); h.service.onPick(0); h.collapsed("everything is chosen, others are suggested"); assertTrue(h.text.none { it in 'a'..'z' })
        h.expand("xingli"); h.stripTap(dp(40f)); h.collapsed("chosen from the strip above"); h.close() }
    /** Everything that is on show after expanding: what the strip has room for, and below it the rest, nothing twice and nothing left out. */
    private fun Harness.once(name: String) { val s = stage.strip; val p = (stage.panel as dev.typemore.ime.ui.CandPanel).flow; val n = s.above; val all = cands(); assertTrue("$n", n in 1..all.size); val rows = (0 until p.rows()).flatMap { p.row(it).toList() }
        assertEquals("$name goes on where the strip ends", (n until n + rows.size).toList(), rows); assertTrue("${rows.size}", rows.size >= all.size - n); val top = (0 until s.width step 4).map { stripText(it.toFloat()) }.filter { it.isNotEmpty() }.distinct(); assertEquals(all.take(n).distinct(), top); shot(name) }
    @Test fun nothingTwice() { val h = Harness(); h.expand("zheyiliang"); h.once("once"); val n = h.stage.strip.above
        // The strip does not move while all of them are open.
        h.stripDrag(dp(260f), dp(60f)); h.settle(400); h.once("once_dragged"); assertEquals(n, h.stage.strip.above)
        h.service.onSide(1); h.settle(400); h.once("once_syllable"); h.service.onExpand(); h.collapsed("closed")
        // It was scrolled before.
        h.stripDrag(dp(260f), dp(60f)); h.settle(600); assertTrue(h.stripText(dp(40f)) != h.cands()[0]); h.service.onExpand(); h.settle(400); h.once("once_scrolled"); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun nothingTwiceAboveTheHalves() { val h = Harness(); h.expand("zheyiliang"); h.once("once_inner"); h.stripDrag(dp(260f), dp(60f)); h.settle(400); h.once("once_inner_dragged"); h.close() }
    /** A candidate longer than the strip is cut off in the list, so up there all of it can be reached. */
    @Test fun oneLongerThanTheStrip() { val h = Harness(); h.expand("womenmingtianqushanghaichifanranhouzaihuijiashuijiao"); assertEquals(1, h.stage.strip.above); h.once("once_long"); h.close() }
    @Test fun nothingLeftBelow() { val h = Harness(); val f = dev.typemore.ime.ui.CandFlow(h.service, h.stage.theme, {}, {}) { _, _ -> }; f.layout(0, 0, 1000, 500); f.set(3, true); f.add(0, arrayOf("一", "二", "三")); assertEquals(0..2, f.row(0))
        f.skip = 2; assertEquals(2..2, f.row(0)); f.skip = 3; assertEquals(0, f.rows())
        // The old ones stay as they are until the new ones come.
        f.skip = 1; f.set(4, false); f.skip = 2; assertEquals(1..2, f.row(0)); f.add(0, arrayOf("四", "五", "六", "七")); assertEquals(2..3, f.row(0)); h.close() }
    /** Beside all candidates stands what the first character may be read as. One of these leaves only its own candidates and is followed by what the next character may be; again it brings back all. */
    @Test fun firstSyllable() { val h = Harness(); h.expand("fangan"); val p = h.stage.panel as dev.typemore.ime.ui.CandPanel; val l = p.firsts; assertTrue(l.rows() >= 3); val all = h.cands().toList(); assertEquals("方案", all[0]); h.shot("first_all")
        fun tap(i: Int) { val t = android.os.SystemClock.uptimeMillis(); for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val e = MotionEvent.obtain(t, t, a, l.left + l.width / 2f, l.rowTop(i) + dp(21f), 0); p.dispatchTouchEvent(e); e.recycle() }; h.settle(400) }
        tap(1); assertTrue("stays open", h.stage.panel === p); assertEquals("反感", h.cands()[0]); assertTrue(h.cands().none { it.startsWith("方") }); assertTrue("the second character has a choice of its own", l.rows() > 1); h.shot("first_picked"); tap(1); assertEquals("反感", h.cands()[0]); assertEquals("nothing is left to pick", 2, l.rows()); h.shot("first_both"); tap(0); assertEquals(all, h.cands().toList())
        tap(1); h.service.onPick(0); h.collapsed("chosen"); assertEquals("反感", h.text); h.close() }
    /** Nine keys: the same beside the candidates and beside the keys. */
    @Test fun everySyllableOnNineKeys() { val h = Harness { scheme = 5 }; h.type("93684"); h.settle(400); var side = h.keys.side.toList(); assertTrue("wen" in side); h.service.onSide(side.indexOf("wen")); h.settle(400)
        side = h.keys.side.toList(); assertTrue("$side", "ti" in side && "wen" !in side); h.shot("nine_second"); h.service.onExpand(); h.settle(400); val l = (h.stage.panel as dev.typemore.ime.ui.CandPanel).firsts; assertEquals(side.size, l.rows()); h.service.onSide(side.indexOf("ti")); h.settle(400); assertEquals("问题", h.cands()[0]); assertEquals(View.GONE, l.visibility); h.close() }
    /** With many of them picked the last one stays in sight, and so does what comes next. */
    @Test fun manySyllables() { val h = Harness(); h.expand("womenmingtianqushanghaichifan"); val l = (h.stage.panel as dev.typemore.ime.ui.CandPanel).firsts; repeat(5) { h.service.onSide(it); h.settle(400) }; assertEquals("the last two picked ones", 3, l.firstVisible()); h.shot("first_many"); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun firstSyllableOnTheInnerScreen() { val h = Harness { scheme = 1; theme = 2 }; h.expand("jquiudji"); h.shot("first_inner"); val l = (h.stage.panel as dev.typemore.ime.ui.CandPanel).firsts; assertTrue(l.rows() > 1); assertTrue("above the left half", l.left >= dp(20f)); h.close() }
    @Test fun noSyllablesInEnglish() { val h = Harness { lang = Lang.EN }; h.expand("hel"); assertEquals(View.GONE, (h.stage.panel as dev.typemore.ime.ui.CandPanel).firsts.visibility); h.close() }
    @Test fun tappingTheTextCollapses() { val h = Harness(); val s = h.service
        h.expand("houxuanci"); val t = h.text; @Suppress("DEPRECATION") s.onViewClicked(false); h.collapsed("the field was tapped"); assertEquals("still composing", t, h.text)
        s.onExpand(); h.settle(400); s.onShowInputRequested(0, false); h.collapsed("the app asked for the keyboard"); assertEquals(t, h.text)
        // Late news of our own typing is no tap.
        s.onExpand(); h.settle(400); val n = h.text.length; s.onUpdateSelection(n - 1, n - 1, n, n, 0, n); h.settle(400); assertTrue("typing", h.stage.panel != null)
        h.edit.setSelection(3); s.onUpdateSelection(n, n, 3, 3, 0, n); h.collapsed("the cursor went elsewhere")
        // Asking what to do with a word is not choosing it, and other panels stay.
        h.edit.setText(""); h.focus(h.edit); h.expand("shi"); s.onCandHold(1, "x"); h.settle(400); assertTrue(h.stage.panel != null); s.closePanel(); h.settle(400); s.onTool(dev.typemore.ime.ui.StripView.Tool.EMOJI); h.settle(400); s.onShowInputRequested(0, false); h.settle(400); assertTrue("emoji", h.stage.panel != null); h.close() }

    private fun rowList(v: View): RowList? = if (v is RowList) v else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { rowList(g.getChildAt(it)) } }
    /** Where the last row of a panel has room for more, a finger leaves no mark and is not felt. Without Chinese there is no choice of schemes among the modes, which would fill their last row. */
    private fun emptyCells() { val h = Harness { langs = 7; lang = Lang.EN; theme = 2; haptic = 1; emojiRecent = "\uD83D\uDE00"; clipShots = false }; val cm = h.app.getSystemService(android.content.ClipboardManager::class.java); cm.setPrimaryClip(android.content.ClipData.newPlainText("", "one")); h.settle()
        for ((tool, row) in listOf(Tool.MODES to -1, Tool.EMOJI to 0, Tool.CLIP to 0)) { h.service.onTool(tool); h.settle(500); val l = rowList(h.stage.panel!!)!!; var tries = 0; while (l.rows() == 0 && tries++ < 400) { Thread.sleep(5); h.settle() }
            val i = if (row < 0) l.rows() - 1 else row; val y = l.rowTop(i) + l.rowHeight(i) / 2f; fun send(a: Int, x: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, y, 0); l.dispatchTouchEvent(e); e.recycle() }
            fun mark() = RowList::class.java.getDeclaredField("hotRect").apply { isAccessible = true }.get(l)
            send(MotionEvent.ACTION_DOWN, l.width - dp(20f)); assertNull("$tool lights up where nothing is", mark()); h.shot("empty_$tool", 0); send(MotionEvent.ACTION_UP, l.width - dp(20f)); assertEquals("$tool is felt where nothing is", -1, shadowOf(l).lastHapticFeedbackPerformed())
            send(MotionEvent.ACTION_DOWN, dp(20f)); assertNotNull("$tool lights up", mark()); send(MotionEvent.ACTION_CANCEL, dp(20f)); h.settle(300) }; h.close() }
    @Test fun nothingWhereNothingIs() = emptyCells()
    @Test @Config(sdk = [34], qualifiers = INNER) fun nothingWhereNothingIsSplit() = emptyCells()
}
