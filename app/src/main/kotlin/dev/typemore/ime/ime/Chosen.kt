package dev.typemore.ime.ime

import android.icu.text.Transliterator
import android.icu.util.ULocale

/** Text that is selected in the field, and what the strip above the keys can make of it. */
class Chosen(val text: String, val from: Int, val to: Int) {
    private val kana = text.any { it in '\u3041'..'\u3096' || it in '\u30A1'..'\u30FA' }; private val han = text.any { it in '\u4E00'..'\u9FFF' || it in '\u3400'..'\u4DBF' }
    /** Chinese or Japanese, which have their own kinds of brackets. */
    val wide = han || kana
    /** There are capital and small letters to choose between. */
    val cased = !wide && text.any { it.isUpperCase() != it.isLowerCase() }
    /** What it is in the other kind of Chinese characters, whichever changes more of them. Null if it is no Chinese, or the same in both. */
    val turned: Turned? = if (!han || kana) null else { val a = TO_OLD.transliterate(text); val b = TO_NEW.transliterate(text); val x = differ(text, a); val y = differ(text, b); if (x == 0 && y == 0) null else if (x >= y) Turned(a, true) else Turned(b, false) }
    /** [old]: in traditional characters now. */
    class Turned(val text: String, val old: Boolean)

    companion object {
        private val TO_OLD by lazy { Transliterator.getInstance("Hans-Hant") }; private val TO_NEW by lazy { Transliterator.getInstance("Hant-Hans") }
        private fun differ(a: String, b: String) = kotlin.math.abs(a.length - b.length) + a.indices.count { it < b.length && a[it] != b[it] }
        /** The next of: each word with a capital, all capitals, none, and as it was [first]. */
        fun cased(first: String, now: String): String { val l = ULocale.ROOT; val v = listOf(android.icu.lang.UCharacter.toTitleCase(l, first, null), android.icu.lang.UCharacter.toUpperCase(l, first), android.icu.lang.UCharacter.toLowerCase(l, first), first).distinct(); return v[(v.indexOf(now) + 1) % v.size] }
        /** What to put around text, the opening half first. */
        val WIDE = listOf("（）", "“”", "「」", "《》", "【】", "『』", "‘’"); val PLAIN = listOf("()", "\"\"", "''", "[]", "{}", "<>", "``", "**")
    }
}
