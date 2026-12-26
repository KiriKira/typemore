package dev.typemore.ime.clip

import android.graphics.Typeface
import android.text.Editable
import android.text.Html
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BulletSpan
import android.text.style.CharacterStyle
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.view.inputmethod.BaseInputConnection
import org.xml.sax.XMLReader

/**
 * Formatted text on its way into a text field and back. Android reads and writes HTML itself, but forgets code, makes ordinary lines of headings, and has another number of line breaks
 * each time it goes there and back. So the lines are put together here, and only what is within them is left to Android.
 */
object Rich {
    /** Marks the lines of a block of code. */
    private class Code

    /** Null if a text field cannot show it as it is, a table for example, or if the app that copied it says something else in plain text. */
    fun open(c: Clip): Spannable? { val h = c.html ?: return null; if (TABLE.containsMatchIn(h)) return null; val s = read(h); return if (bare(s.toString()) == bare(c.text)) s else null }
    private fun bare(s: String) = s.filterNot { it.isWhitespace() || it == '\u00A0' || it in "•◦▪\u200B\uFEFF" }

    private fun read(html: String): SpannableStringBuilder {
        // Android folds line breaks and spaces, which are what matters in code.
        val h = PRE.replace(html) { m -> var tag = false; buildString { append("<x-pre>"); for (ch in m.groupValues[1].removePrefix("\n").trimEnd('\n')) { if (ch == '<') tag = true; append(if (tag) ch.toString() else when (ch) { '\n' -> "<br>"; ' ' -> "&#160;"; '\t' -> "&#160;&#160;&#160;&#160;"; else -> ch.toString() }); if (ch == '>') tag = false }; append("</x-pre>") } }
        val s = SpannableStringBuilder(Html.fromHtml(h, Clip.SEPARATORS, null, Tags())); Clip.trim(s)
        for (x in s.getSpans(0, s.length, Code::class.java)) { val a = s.getSpanStart(x); val b = s.getSpanEnd(x); for (i in a until b) if (s[i] == '\u00A0') s.replace(i, i + 1, " "); s.setSpan(x, a, b, Spanned.SPAN_EXCLUSIVE_INCLUSIVE /* What is written at its end belongs to it. */) }
        return s
    }
    private class Tags : Html.TagHandler {
        private val from = ArrayList<Int>()
        override fun handleTag(open: Boolean, tag: String, out: Editable, r: XMLReader) {
            val block = tag.equals("x-pre", true); if (!block && !tag.equals("code", true)) return
            if (open) { if (block && out.isNotEmpty() && out.last() != '\n') out.append('\n'); from += out.length; return }
            val a = from.removeLastOrNull() ?: return; if (out.length > a) { out.setSpan(TypefaceSpan("monospace"), a, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); if (block) out.setSpan(Code(), a, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }; if (block) out.append('\n')
        }
    }

    /** [text] as HTML, or null if there is nothing special about it. */
    fun write(text: Spanned): String? {
        val s = SpannableStringBuilder(text); BaseInputConnection.removeComposingSpans(s)
        if (s.getSpans(0, s.length, Any::class.java).none { it is Code || it is BulletSpan || it is CharacterStyle && s.getSpanEnd(it) > s.getSpanStart(it) && it.javaClass.name.startsWith("android.text.style.") && it !is android.text.style.SuggestionSpan }) return null
        // Paragraphs where that leads back to the same text, which is nearly always, and otherwise every line break as such.
        val want = plain(s.toString()); return sequenceOf(true, false).map { lines(s, it) }.firstOrNull { plain(read(it).toString()) == want } ?: lines(s, false)
    }
    private fun plain(s: String) = s.replace('\u00A0', ' ').trim('\n').lines().joinToString("\n") { it.trim() }

    private enum class Kind { TEXT, ITEM, CODE, HEAD, EMPTY }
    private class Line(val kind: Kind, val html: String)
    private fun line(s: SpannableStringBuilder, a: Int, b: Int): Line {
        // A span ends where the next line begins, so it has to go on beyond that, except at the end of the text.
        fun <T> on(k: Class<T>) = s.getSpans(a, b, k).filter { s.getSpanStart(it) <= a && (s.getSpanEnd(it) > a || a == s.length && s.getSpanEnd(it) == a && s.getSpanStart(it) < a) }
        val t = SpannableStringBuilder(s, a, b)
        if (on(Code::class.java).isNotEmpty()) { for (x in t.getSpans(0, t.length, TypefaceSpan::class.java)) t.removeSpan(x); return Line(Kind.CODE, inline(t).replace("&nbsp;", " ")) }
        if (on(BulletSpan::class.java).isNotEmpty()) return Line(Kind.ITEM, inline(t)); if (a == b) return Line(Kind.EMPTY, "")
        val size = t.getSpans(0, t.length, RelativeSizeSpan::class.java).find { t.getSpanStart(it) == 0 && t.getSpanEnd(it) == t.length }; val bold = t.getSpans(0, t.length, StyleSpan::class.java).find { it.style == Typeface.BOLD && t.getSpanStart(it) == 0 && t.getSpanEnd(it) == t.length }; val n = HEADS.indexOfFirst { it == size?.sizeChange }
        if (n >= 0 && bold != null) { t.removeSpan(size); t.removeSpan(bold); return Line(Kind.HEAD, "<h${n + 1}>${inline(t)}</h${n + 1}>") }
        return Line(Kind.TEXT, inline(t))
    }
    /** What Android writes for one line, without its paragraph, and with letters instead of their numbers. */
    private fun inline(t: Spanned): String { if (t.isEmpty()) return ""; for (x in t.getSpans(0, t.length, BulletSpan::class.java)) (t as Spannable).removeSpan(x)
        // Android writes addresses as they are, so that "&copy=1" would come back as something else.
        for (x in t.getSpans(0, t.length, URLSpan::class.java)) { val a = t.getSpanStart(x); val b = t.getSpanEnd(x); (t as Spannable).removeSpan(x); t.setSpan(URLSpan(x.url.orEmpty().replace("&", "&amp;").replace("\"", "&quot;")), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        return NUMBER.replace(Html.toHtml(t, Html.TO_HTML_PARAGRAPH_LINES_INDIVIDUAL).trim().replace(WRAP, "")) { m -> val n = m.groupValues[1].toInt(); if (n > 160) String(Character.toChars(n)) else m.value }.replace("<tt>", "<code>").replace("</tt>", "</code>") }
    private fun lines(s: SpannableStringBuilder, paragraphs: Boolean): String {
        val l = ArrayList<Line>(); var a = 0; while (true) { val b = s.indexOf('\n', a).let { if (it < 0) s.length else it }; l += line(s, a, b); if (b == s.length) break; a = b + 1 }
        val out = StringBuilder(); var i = 0; var last: Kind? = null
        while (i < l.size) { val k = l[i].kind; var e = i + 1; while (e < l.size && l[e].kind == k && k != Kind.HEAD) e++; val part = l.subList(i, e)
            when (k) { Kind.ITEM -> out.append(part.joinToString("", "<ul>", "</ul>") { "<li>${it.html}</li>" }); Kind.CODE -> out.append(part.joinToString("\n", "<pre><code>", "</code></pre>") { it.html }); Kind.HEAD -> out.append(part[0].html)
                Kind.TEXT -> { val own = paragraphs && (i == 0 || last == Kind.EMPTY) && (e == l.size || l[e].kind == Kind.EMPTY); out.append(part.joinToString("<br>", if (own) "<p>" else "", if (own) "</p>" else "") { it.html }) }
                // One between two paragraphs is there by itself.
                Kind.EMPTY -> { val apart = paragraphs && i > 0 && e < l.size; val before = last == Kind.TEXT || last == Kind.CODE; repeat(if (apart) part.size - 1 else part.size + if (before && e < l.size && l[e].kind == Kind.TEXT) 1 else 0) { out.append("<br>") } } }
            last = k; i = e }
        return out.toString()
    }
    private val TABLE = Regex("<(?:table|img|video|svg|math)[\\s>]", RegexOption.IGNORE_CASE); private val PRE = Regex("<pre(?:\\s[^>]*)?>([\\s\\S]*?)</pre>", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("&#(\\d+);"); private val WRAP = Regex("^<p[^>]*>|</p>$"); /** How large Android draws headings. */ private val HEADS = floatArrayOf(1.5f, 1.4f, 1.3f, 1.2f, 1.1f, 1f)
}
