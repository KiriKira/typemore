package dev.typemore.ime

import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import dev.typemore.ime.ime.Field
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

/** The key to undo, in apps that can and in apps that cannot. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class UndoTest {
    @Before fun fresh() = Arranges.forget()
    private val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE

    private fun Harness.undo(again: Boolean = false) { ctl.undo(again); settle(); repeat(20) { settle(20) } }
    private fun Harness.back(n: Int = 1) { repeat(n) { tap(code(K.DEL)); settle(5) } }
    private fun Harness.clear() { edit.setText(""); start(); menus.clear(); chords.clear() }

    @Test fun systemField() { val h = Harness(); h.type("nihao "); assertEquals("你好", h.text); h.undo(); assertEquals("the system goes back to the letters first", "ni'hao", h.text); h.undo(); assertEquals("", h.text); assertTrue("the menu was enough", h.chords.isEmpty()); repeat(2) { h.undo(true) }; assertEquals("你好", h.text); h.close() }

    /** Compose and Flutter ignore the menu and answer the keys. */
    @Test fun keysOnly() { val h = Harness(); h.answers = Harness.Answers.KEYS; h.type("nihao "); repeat(2) { h.undo() }; assertEquals("", h.text); assertEquals(listOf(false, false), h.chords); repeat(2) { h.undo(true) }; assertEquals("你好", h.text); assertEquals(listOf(false, false, true, true), h.chords); assertEquals("what works is remembered", 1, h.menus.size); h.close() }

    @Test fun webPagesAreAskedByKeys() { val h = Harness(plain or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT); h.answers = Harness.Answers.KEYS; h.type("nihao "); repeat(2) { h.undo() }; assertEquals("", h.text); assertTrue(h.menus.isEmpty()); h.close() }

    @Test fun ownUndo() { val h = Harness(); h.answers = Harness.Answers.NOTHING
        h.type("nihao shijie "); val whole = h.text; assertTrue(whole.length >= 4); h.back(2); val short = h.text; assertEquals(whole.dropLast(2), short)
        h.undo(); assertEquals("a deletion comes back whole", whole, h.text); h.undo(true); assertEquals(short, h.text); h.undo(); assertEquals(whole, h.text)
        h.undo(); assertEquals("你好", h.text); h.undo(); assertEquals("", h.text); h.undo(); assertEquals("", h.text); repeat(3) { h.undo(true) }; assertEquals(short, h.text)
        assertEquals("the app is not asked again and again", 1, h.menus.size); h.type("nihao "); assertEquals(short + "你好", h.text); h.undo(true); assertEquals(short + "你好", h.text); h.undo(); assertEquals(short, h.text); h.close() }

    @Test fun ownUndoOfSelection() { val h = Harness(); h.answers = Harness.Answers.NOTHING; h.type("nihao shijie "); val t = h.text; h.edit.setSelection(1, 3); h.service.onUpdateSelection(t.length, t.length, 1, 3, -1, -1); h.settle(); h.back(); assertEquals(t.removeRange(1, 3), h.text); h.undo(); assertEquals(t, h.text); h.close() }

    /** Taking back bold letters changes nothing that can be seen from here. An app that says so is asked once, and what was typed before stays. */
    @Test fun theAppKnowsBetter() { val h = Harness(); h.info.extras = Bundle().apply { putBoolean(Field.UNDO, true) }; h.start(); h.answers = Harness.Answers.NOTHING
        h.type("nihao "); h.undo(); assertEquals("你好", h.text); assertEquals(listOf(android.R.id.undo), h.menus.toList()); h.undo(true); assertEquals(listOf(android.R.id.undo, android.R.id.redo), h.menus.toList())
        h.back(); h.service.onTakeBack(); repeat(20) { h.settle(20) }; assertEquals("only the app puts it back", "你", h.text); assertEquals(3, h.menus.size); assertTrue(h.chords.isEmpty())
        h.answers = Harness.Answers.ALL; h.undo(); assertEquals("你好", h.text); h.close() }

    /** Several quick presses are several steps, each waiting for the one before. */
    @Test fun quickPresses() { val h = Harness(); h.answers = Harness.Answers.NOTHING; h.type("nihao shijie nihao "); h.ctl.undo(false); h.ctl.undo(false); h.undo(); assertEquals("", h.text); h.close() }

    /** What the app changed meanwhile must not be made worse. */
    @Test fun appChangedTheText() { val h = Harness(); h.answers = Harness.Answers.NOTHING; h.type("nihao "); h.edit.setText("别的内容"); h.edit.setSelection(4); h.undo(); assertEquals("别的内容", h.text); h.undo(true); assertEquals("别的内容", h.text)
        h.clear(); h.type("nihao "); h.back(); h.edit.setText(""); h.service.onUpdateSelection(1, 1, 0, 0, -1, -1); h.settle(); h.undo(); assertEquals("a sent message does not come back in pieces", "", h.text); h.close() }

    @Test fun english() { val h = Harness { lang = Lang.EN }; h.answers = Harness.Answers.NOTHING; h.type("hello world "); val t = h.text; h.back(3); h.undo(); assertEquals(t, h.text); h.undo(); assertTrue(h.text, h.text.equals("hello ", true)); h.undo(); assertEquals("", h.text); h.close() }

    /** Ctrl+Z stops a program in a terminal. */
    @Test fun neverInTerminals() { for (t in listOf(InputType.TYPE_NULL, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) { val h = Harness(t); h.answers = Harness.Answers.NOTHING; h.type("ls"); h.undo(); assertTrue(h.chords.isEmpty()); h.close() } }

    @Test fun keyIsGoneWhereNothingCanBeUndone() {
        val h = Harness(); val s = h.stage.screen; val a = h.stage.arrange!!; val z = a.zones(s)[2]; val m = (z.l + z.r) / 2
        h.service.arranged(a.copy(extras = listOf(Extra(Key(K.UNDO), m - 50f, a.row, 44f, a.row), Extra(Key(K.LEFT), m + 6f, a.row, 44f, a.row))), true); h.settle(50)
        fun extras() = h.keys.geometry!!.cells.filter { it.extra }.map { it.key.code }
        assertEquals(listOf(K.UNDO, K.LEFT), extras())
        h.focus(EditText(h.app).apply { inputType = InputType.TYPE_NULL; setTextIsSelectable(true) }); assertEquals(listOf(K.LEFT), extras()); h.service.adjust(); h.settle(50); assertEquals("all of them are there to be arranged", listOf(K.UNDO, K.LEFT), extras()); h.service.adjusted(); h.settle(50); assertEquals(listOf(K.LEFT), extras())
        h.focus(EditText(h.app).apply { inputType = plain }); assertEquals(listOf(K.UNDO, K.LEFT), extras()); h.close() }
}
