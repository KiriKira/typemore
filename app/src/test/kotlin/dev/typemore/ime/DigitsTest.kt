package dev.typemore.ime

import android.text.InputType as T
import android.widget.EditText
import dev.typemore.ime.layout.K
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fields for digits get a keyboard with what belongs to them. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class DigitsTest {
    private val n = T.TYPE_CLASS_NUMBER; private val minus = T.TYPE_NUMBER_FLAG_SIGNED; private val point = T.TYPE_NUMBER_FLAG_DECIMAL
    private val fields = listOf(Triple("whole", n, ""), Triple("pin", n or T.TYPE_NUMBER_VARIATION_PASSWORD, ""), Triple("signed", n or minus, "-"), Triple("money", n or point, "."), Triple("both", n or minus or point, "-."), Triple("phone", T.TYPE_CLASS_PHONE, "()*#+-"), Triple("date", T.TYPE_CLASS_DATETIME or T.TYPE_DATETIME_VARIATION_DATE, "-./:"))
    private fun Harness.marks() = keys.geometry!!.cells.filter { it.key.code == K.TEXT && it.key.text[0] !in "0123456789 " }.map { it.key.text }.toSet()

    @Test fun whatBelongsToThem() { val h = Harness(n) { lang = Lang.ZH }; for ((name, type, marks) in fields) {
        h.focus(EditText(h.app).apply { inputType = type }); assertEquals(name, marks.map { it.toString() }.toSet(), h.marks()); h.shot("digits_$name"); h.type("1234567890"); assertEquals(name, "1234567890", h.text); for (c in listOf(K.DEL, K.ENTER, K.ABC)) h.code(c); h.tap(h.code(K.DEL)); h.settle(1); assertEquals("123456789", h.text) }; h.close() }
    /** A field may take more than it says. */
    @Test fun everythingElseIsStillThere() { val h = Harness(n) { lang = Lang.ZH }; h.tap(h.code(K.ABC)); h.settle(1); h.cell("q"); h.tap(h.code(K.SYM)); h.settle(1); h.tap(h.code(K.NUM)); h.settle(1); assertTrue("${h.marks()}", h.marks().containsAll(listOf("+", "-", "*", "/", ".", ","))); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun split() { val h = Harness(n) { lang = Lang.ZH }; for ((name, type) in fields) { h.focus(EditText(h.app).apply { inputType = type }); h.shot("digits_split_$name"); h.type("15903"); assertEquals(name, "15903", h.text) }; h.close() }
}
