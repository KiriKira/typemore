package dev.typemore.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Extra
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** The key to send, in chats where Enter starts a new line, whichever way of sending they know. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class SendTest {
    @Before fun fresh() = Arranges.forget()
    private val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; private val web = plain or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
    private val send = "action ${EditorInfo.IME_ACTION_SEND}"
    private val gone = ArrayList<String>()

    private fun Harness.press() { service.onKey(Key(K.SEND), "", 0); settle(); repeat(90) { settle(20) } }
    /** An app that sends when asked in one of these ways, and starts a new line when asked in one of [breaks]. */
    private fun Harness.app(vararg ways: String, breaks: Set<String> = emptySet()) { onSend = { if (it in ways) { if (text.isNotEmpty()) gone += text; edit.setText("") } else if (it in breaks) edit.text.insert(edit.selectionStart, "\n") } }

    @Test fun byAction() { val h = Harness(); h.app(send, "ctrl"); h.type("nihao "); h.press(); assertEquals(listOf("你好"), gone); assertEquals("asked once", listOf(send), h.asked); assertEquals("", h.text)
        h.type("nihao "); h.press(); assertEquals(listOf("你好", "你好"), gone); assertEquals(listOf(send, send), h.asked); assertEquals(0, ShadowToast.shownToastCount()); h.close() }

    /** An app that keeps new lines on Enter may still say which action it knows. */
    @Test fun byNamedAction() { val go = "action ${EditorInfo.IME_ACTION_GO}"; val h = Harness(plain, EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_ENTER_ACTION); h.app(go); h.type("nihao "); h.press(); assertEquals(listOf("你好"), gone); assertEquals(listOf(go), h.asked); h.close() }

    @Test fun byCtrlEnter() { val h = Harness(); h.app("ctrl"); h.type("nihao "); h.press(); assertEquals(listOf("你好"), gone); assertEquals(listOf(send, "ctrl"), h.asked)
        h.type("nihao "); h.press(); assertEquals("what works is remembered", listOf(send, "ctrl", "ctrl"), h.asked); assertEquals(2, gone.size); h.close() }

    @Test fun webPages() { val h = Harness(web); h.app("ctrl", "enter"); h.type("nihao "); h.press(); assertEquals(listOf("你好"), gone); assertEquals(listOf("ctrl"), h.asked); h.close() }

    /** Pages where it is the other way round: the new line goes, and Enter sends. */
    @Test fun webPagesTheOtherWay() { val h = Harness(web); h.app("enter", breaks = setOf("ctrl")); h.type("nihao "); h.press(); assertEquals(listOf("你好"), gone); assertEquals(listOf("ctrl", "enter"), h.asked); h.close() }

    /** A slow page has perhaps sent the text already. */
    @Test fun neverTwice() { val h = Harness(web); h.type("nihao "); h.press(); assertEquals(listOf("ctrl"), h.asked); assertEquals("你好", h.text); assertEquals("这个输入框没有响应发送", ShadowToast.getTextOfLatestToast()); h.close() }
    @Test fun quickPresses() { val h = Harness(); h.app(send); h.type("nihao "); repeat(3) { h.service.onKey(Key(K.SEND), "", 0) }; h.press(); assertEquals(listOf("你好"), gone); h.close() }

    @Test fun textStaysWhereNothingSends() { val h = Harness(); h.app(breaks = setOf("ctrl")); h.type("nihao "); h.press(); assertEquals("no new line is left behind", "你好", h.text); assertEquals(listOf(send, "ctrl"), h.asked); assertEquals(1, ShadowToast.shownToastCount()); h.close() }

    @Test fun typingOnStopsIt() { val h = Harness(); h.type("nihao "); h.service.onKey(Key(K.SEND), "", 0); h.settle(100); h.type("nihao "); repeat(90) { h.settle(20) }; assertEquals("你好你好", h.text); assertEquals(listOf(send), h.asked); assertEquals(0, ShadowToast.shownToastCount()); h.close() }

    /** Letters nobody has chosen a word for are not sent; like Enter the key only ends them. */
    @Test fun composing() { val h = Harness(); h.app(send); h.type("nihao"); h.press(); assertEquals("nihao", h.text); assertTrue(h.asked.isEmpty()); h.press(); assertEquals(listOf("nihao"), gone); h.close() }
    @Test fun english() { val h = Harness { lang = Lang.EN }; h.app(send); h.type("hello"); h.press(); assertEquals(1, gone.size); assertTrue(gone[0], gone[0].equals("hello", true)); h.close() }

    @Test fun likeEnterElsewhere() { val s = "action ${EditorInfo.IME_ACTION_SEARCH}"; val h = Harness(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH); h.type("nihao "); h.press(); assertEquals(listOf(s), h.asked)
        h.asked.clear(); h.focus(EditText(h.app).apply { inputType = InputType.TYPE_NULL; setTextIsSelectable(true) }); h.press(); assertEquals("a terminal", listOf("enter"), h.asked); h.close() }

    @Test fun aSentMessageDoesNotComeBack() { val h = Harness(); h.answers = Harness.Answers.NOTHING; h.app(send); h.type("nihao "); h.press(); h.ctl.undo(false); h.settle(); repeat(20) { h.settle(20) }; assertEquals("", h.text); h.close() }

    @Test fun onTheKeyboard() { val h = Harness(); h.app(send); val a = h.service.startingArrange(); val m = h.stage.width / h.app.resources.displayMetrics.density / 2
        h.service.arranged(a.copy(extras = listOf(Extra(Key(K.UNDO), m - 50f, a.row, 44f, a.row), Extra(Key(K.SEND), m + 6f, a.row, 44f, a.row))), true); h.settle(50)
        h.type("nihao "); h.shot("send-key"); h.tap(h.code(K.SEND)); h.settle(20); assertEquals(listOf("你好"), gone)
        h.service.pickKey { }; h.settle(400); h.shot("send-pick"); h.close() }
}
