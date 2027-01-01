package dev.typemore.ime.ui

import android.content.Context
import java.text.Normalizer

/** The annotations are in picker order. Keep only rows this device can draw, variants and all. */
class EmojiIndex(ctx: Context, rows: List<String>) {
    /** [cjk]: its words with a space before and after each. */
    private class Entry(val row: String, val names: List<String>, val words: List<String>, val cjk: String)
    private val entries: List<Entry>
    init {
        val supported = rows.associateBy { it.substringBefore('\t') }
        entries = ctx.assets.open("emoji-search.tsv").bufferedReader().useLines { lines ->
            lines.mapNotNull { line ->
                val (glyph, names, words, cjk) = line.split('\t')
                val row = supported[glyph] ?: return@mapNotNull null
                Entry(row, names.split('|'), words.split(' '), " $cjk ")
            }.toList()
        }
    }

    private enum class Match { NAME, WORD, PART, TYPO, NONE }
    private class Term(val text: String) {
        val cjk = text.any { it >= '\u3000' }; private val whole = " $text "
        val fuzzy = text.length >= 4 && text.all { it in 'a'..'z' }

        fun match(e: Entry): Match {
            if (cjk) return if (text !in e.cjk) Match.NONE else if (whole in e.cjk) Match.WORD else Match.PART
            var best = Match.NONE
            for (i in e.words.indices) {
                val word = e.words[i]
                if (word == text) return Match.WORD
                if (word.startsWith(text)) best = Match.PART
                else if (best == Match.NONE && fuzzy && near(word)) best = Match.TYPO
            }
            return best
        }

        /** At the first difference, skip one letter, replace it or exchange two neighbors. */
        private fun near(word: String): Boolean {
            val n = text.length; val m = word.length
            if (m < 4 || m !in n - 1..n + 1) return false
            var i = 0
            while (i < minOf(n, m) && text[i] == word[i]) i++
            val close = when {
                n > m -> text.regionMatches(i + 1, word, i, m - i)
                n < m -> text.regionMatches(i, word, i + 1, n - i)
                else -> text.regionMatches(i + 1, word, i + 1, n - i - 1) ||
                    i + 1 < n && text[i] == word[i + 1] && text[i + 1] == word[i] && text.regionMatches(i + 2, word, i + 2, n - i - 2)
            }
            return close && word.all { it in 'a'..'z' }
        }
    }

    private class Query(val name: String, val terms: Array<Term>) {
        fun match(e: Entry): Match {
            if (name in e.names) return Match.NAME
            var worst = Match.WORD
            for (term in terms) {
                val hit = term.match(e)
                if (hit == Match.NONE) return hit
                worst = maxOf(worst, hit)
            }
            return worst
        }
    }

    // Same folding and word boundaries as data/scripts/make_emoji.py.
    private val token = Regex("[+<-][0-9]+|[\\p{L}\\p{N}]+|[#*]")
    private fun parse(s: String): Query? {
        if (s.isBlank()) return null
        var text = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().trim()
        if (text.any { it in 'ァ'..'ヶ' }) text = buildString { for (c in text) append(if (c in 'ァ'..'ヶ') c - 0x60 else c) }
        val words = token.findAll(text).map { it.value }.toList().ifEmpty { listOf(text) }
        return Query(words.joinToString(" "), Array(words.size) { Term(words[it]) })
    }

    /** The conversion is an alternative to the whole query, not to individual words. */
    fun find(query: String, preview: String = ""): List<String> {
        val raw = parse(query); val converted = if (preview == query) null else parse(preview)
        if (raw == null && converted == null) return emptyList()
        val names = ArrayList<String>(); val words = ArrayList<String>(); val parts = ArrayList<String>(); val typos = ArrayList<String>()
        for (e in entries) {
            val hit = raw?.match(e) ?: Match.NONE
            when (if (converted == null || hit == Match.NAME) hit else minOf(hit, converted.match(e))) {
                Match.NAME -> names += e.row
                Match.WORD -> words += e.row
                Match.PART -> parts += e.row
                Match.TYPO -> typos += e.row
                Match.NONE -> Unit
            }
        }
        names.addAll(words); names.addAll(parts); names.addAll(typos)
        return names
    }
}
