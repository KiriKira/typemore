package dev.typemore.ime

import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import dev.typemore.ime.layout.K
import dev.typemore.ime.ui.EmojiPanel
import dev.typemore.ime.ui.StripView.Tool
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class EmojiSearchTest {
    private fun Harness.press(v: View, x: Float, y: Float, hold: Long = 0) {
        val down = SystemClock.uptimeMillis()
        fun send(a: Int) { val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), a, x, y, 0); v.dispatchTouchEvent(e); e.recycle() }
        send(MotionEvent.ACTION_DOWN); if (hold > 0) settle(hold); send(MotionEvent.ACTION_UP); settle(300)
    }
    private fun Harness.search() {
        if (stage.panel !is EmojiPanel) { service.onTool(Tool.EMOJI); settle(300) }
        val p = stage.panel!!; press(p, p.width / 2f, dp(22f))
        val v = checkNotNull(stage.search); assertEquals(stage.strip.top, v.bottom)
        val r = android.graphics.Region(); stage.insets(IntArray(1), r)
        assertTrue("search is inside the keyboard's touch region", r.contains(v.width / 2, v.top + dp(10)))
    }
    private fun Harness.pick() = press(stage.search!!, dp(24f), dp(66f))
    private fun Harness.clear() = press(stage.search!!, stage.search!!.width - dp(22f), dp(22f))
    private fun Harness.key(k: Int) { tap(code(k)); settle(10) }

    @Test fun selectedTextSurvivesUntilAPick() {
        val h = Harness(action = EditorInfo.IME_ACTION_SEND) { lang = Lang.EN; autocap = false }
        try { with(h) {
            edit.setText("one two"); edit.setSelection(4, 7); start(); search()
            key(K.DEL); key(K.ENTER); service.onHold(code(K.ENTER).key); settle()
            type("zzzzzzzz"); pick(); shot("emoji_no_match"); clear()
            type("red haert"); key(K.ENTER); shot("emoji_search")
            assertEquals("one two", text); assertEquals(4, edit.selectionStart); assertEquals(7, edit.selectionEnd)
            assertTrue(sent.isEmpty()); assertTrue(asked.isEmpty())
            pick(); pick(); assertEquals("one ❤️❤️", text); assertEquals("❤️", Prefs.emojiRecent)
            clear(); pick(); assertEquals("one ❤️❤️❤️", text)
            press(stage.search!!, dp(22f), dp(22f)); assertTrue(stage.panel is EmojiPanel)
            search(); pick(); assertEquals("one ❤️❤️❤️❤️", text)
        } } finally { h.close() }
    }

    @Test fun chinesePreviewAndCandidateDoNotReplaceTheAppsComposition() {
        val h = Harness { lang = Lang.ZH; inlinePreedit = false; pinyinLine = true }
        try { with(h) {
            type("nihao"); search(); type("huojian"); shot("emoji_preview")
            assertEquals("", text); pick(); assertEquals("你好🚀", text)
            stripTap(stripAt("火箭")); assertEquals("你好🚀", text); pick(); assertEquals("你好🚀🚀", text)
            clear(); type("mao"); stripTap(stripAt("猫")); pick(); assertEquals("你好🚀🚀🐈", text)
        } } finally { h.close() }
    }

    @Test fun backDiscardsOnlyTheQueryAndRestoresTheKeyboard() {
        val h = Harness { lang = Lang.ZH; inlinePreedit = true }
        try { with(h) {
            type("nihao"); search(); key(K.LANG); type("cat"); assertEquals("ni'hao", text)
            service.onKeyDown(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            service.onKeyUp(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)); settle(300)
            assertTrue(stage.panel is EmojiPanel); service.closePanel(); settle(300)
            assertEquals(Lang.ZH, Prefs.lang); key(K.SPACE); assertEquals("你好", text)
        } } finally { h.close() }
    }

    @Test @Config(sdk = [34], qualifiers = INNER) fun japaneseOnSplitAndRestartDuringSearch() {
        val h = Harness { lang = Lang.JA; jaRomaji = true }
        try { with(h) {
            search(); type("sushi"); shot("emoji_split"); pick(); assertEquals("🍣", text)
            key(K.ENTER); pick(); assertEquals("🍣🍣", text); type("neko"); settle(1200)
            refocus(EditText(app)); assertNull(stage.search); assertEquals("", text)
            search(); pick(); assertEquals("🍣", text); type("sushi"); service.onWindowHidden(); settle(); assertNull(stage.search)
        } } finally { h.close() }
    }

    /** Some apps start the field over with every text they get; a web page does it for another of its fields too. */
    @Test fun goesOnWhenTheAppStartsTheSameFieldOverAfterAPick() {
        val h = Harness { lang = Lang.EN; autocap = false }
        try { with(h) {
            start(); search(); type("cat")
            repeat(2) { press(stage.search!!, dp(24f), dp(66f)); start(again = true) }
            assertEquals("🐈🐈", text); pick(); assertEquals("🐈🐈🐈", text); settle(1200); start(again = true); assertNull(stage.search); type("ok"); assertEquals("🐈🐈🐈ok", text)
        } } finally { h.close() }
    }

    /** As TypingTest.destroyedWhileTyping, with the editor of the search still on the same thread. */
    @Test fun destroyedWhileSearching() {
        Harness { lang = Lang.ZH }.run {
            type("nihao"); search(); type("huojian"); val was = text; val t = ctl.handler.looper.thread
            android.inputmethodservice.InputMethodService::class.java.getDeclaredField("mInputViewStarted").apply { isAccessible = true }.set(service, true)
            service.onDestroy(); t.join(20_000); assertTrue("the thread ended", !t.isAlive); assertEquals(was, text); assertNull(stage.search)
        }
    }

    @Test fun languageInSearchIsNotThatOfTheAddressField() {
        val h = Harness(type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { lang = Lang.ZH; uriLang = Lang.EN }
        try { with(h) { start(); search(); key(K.LANG); assertEquals(Lang.EN, Prefs.uriLang); assertEquals(Lang.ZH, Prefs.lang) } } finally { h.close() }
    }

    @Test fun ownToolbarWithoutWhatEditsTheApp() {
        val h = Harness { lang = Lang.EN; tools = "SETTINGS UNDO EMOJI MODES PASTE" }
        try { with(h) { start(); search(); assertEquals(listOf(Tool.SETTINGS, Tool.EMOJI, Tool.MODES), stage.strip.tools); service.onTool(Tool.EMOJI); settle(300); assertEquals(5, stage.strip.tools.size) } } finally { h.close() }
    }

    @Test fun scrollingRecentsDoesNotPickAndHoldsOfferOtherTones() {
        val h = Harness { lang = Lang.EN; emojiRecent = "🐶\n🐈\n❤️\n🚀\n🍎\n🍣\n🍕\n🥵\n👋\n🤖\n🧋\n👍🏽" }
        try { with(h) {
            search(); val v = stage.search!!; val down = SystemClock.uptimeMillis()
            fun touch(a: Int, x: Float) { val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), a, dp(x), dp(66f), 0); v.dispatchTouchEvent(e); e.recycle() }
            // Drag to the end so the target does not depend on fling velocity.
            touch(MotionEvent.ACTION_DOWN, 350f); settle(50); touch(MotionEvent.ACTION_MOVE, 50f); settle(150); touch(MotionEvent.ACTION_UP, 50f); settle(300)
            val last = v.width - dp(24f)
            assertEquals("", text); press(v, last, dp(66f)); assertEquals("👍🏽", text)
            press(v, last, dp(66f), 450); press(v, v.width * .5f / 7, dp(66f)); assertEquals("👍🏽👍", text)
        } } finally { h.close() }
    }

    @Test @Config(sdk = [34], qualifiers = "b+zh+Hant+TW-w800dp-h320dp-land-xhdpi")
    fun traditionalChineseOnAShortScreen() {
        val h = Harness { langs = 1 shl Lang.HANT; lang = Lang.HANT; numberRow = true }
        try { with(h) {
            search(); type("lanqiu"); shot("emoji_hant"); assertTrue(stage.search!!.top >= 0)
            stripTap(stripAt("籃球")); pick(); assertEquals("🏀", text)
        } } finally { h.close() }
    }

    @Test fun hardwareKeysAndCursorMovementStayInSearch() {
        val h = Harness { lang = Lang.EN; autocap = false }
        try { with(h) {
            edit.setText("draft"); edit.setSelection(2); start(); search()
            for (code in listOf(KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_ENTER)) {
                assertTrue(service.onKeyDown(code, KeyEvent(KeyEvent.ACTION_DOWN, code)))
                assertTrue(service.onKeyUp(code, KeyEvent(KeyEvent.ACTION_UP, code))); settle()
            }
            assertEquals("draft", text); assertEquals(2, edit.selectionStart); assertTrue(sent.isEmpty())
            pick(); assertEquals("dr🐈aft", text)
        } } finally { h.close() }
    }

    @Test fun variantsAndTranslationStaySeparateFromTheQuery() {
        val h = Harness { lang = Lang.EN; autocap = false }
        try { with(h) {
            service.onTool(Tool.TRANSLATE); settle(300); type("hello"); search(); type("thumbs up")
            val v = stage.search!!; press(v, dp(24f), dp(66f), 450); shot("emoji_tones")
            assertEquals("hello", ctl.tr!!.text); press(v, v.width * 3.5f / 7, dp(66f)); assertEquals("hello👍🏽", ctl.tr!!.text)
            assertEquals("👍🏽", Prefs.emojiRecent); pick(); assertEquals("hello👍🏽👍", ctl.tr!!.text)
        } } finally { h.close() }
    }
}
