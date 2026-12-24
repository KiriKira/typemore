package dev.typemore.ime.clip

import android.text.Html

/** Markup that keeps spaces as they are, that says by itself how deep a line is, or that an editor wrote for its own kind. */
private val KEEPS = Regex("<(pre|textarea|li)\\b|white-space\\s*:\\s*pre|data-pm-slice", RegexOption.IGNORE_CASE)
private val BLANKS = Regex("[ \\t]+")

/**
 * Whether lines of [text] would lose their indentation when its rich form [html] is pasted. Some apps write the lines of code
 * they copy with plain spaces in front, and those mean nothing in HTML: whoever reads it as it is meant drops them.
 */
internal fun losesIndent(text: String, html: String): Boolean {
    val bare = HashMap<String, Int>(); val indented = HashSet<String>()
    for (l in text.lineSequence()) { val t = squeeze(l); if (t.isEmpty()) continue; if (l[0] == ' ' || l[0] == '\t') indented += t else bare.merge(t, 1, Int::plus) }
    if (indented.isEmpty() || '\n' !in text || KEEPS.containsMatchIn(html)) return false
    // An indented line that comes out as a bare one, beyond those that were bare to begin with. Indentation of fixed spaces survives.
    for (l in Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().lineSequence()) { val t = squeeze(l); val n = bare[t] ?: 0; if (n > 0) bare[t] = n - 1 else if (t in indented) return true }
    return false
}
private fun squeeze(l: String) = l.replace(BLANKS, " ").trim(' ', '\r')
