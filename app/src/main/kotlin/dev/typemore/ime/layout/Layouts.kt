package dev.typemore.ime.layout

import android.content.Context
import dev.typemore.ime.Lang
import dev.typemore.ime.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Layouts {
    private val accents = mapOf('a' to "à á â ä æ ã å ā", 'c' to "ç ć č", 'e' to "è é ê ë ē", 'i' to "î ï í ī", 'l' to "ł", 'n' to "ñ ń", 'o' to "ô ö ò ó œ ø ō õ", 's' to "ß ś š", 'u' to "û ü ù ú ū", 'y' to "ÿ", 'z' to "ž ź ż")

    private fun letters(row: String, hints: String, en: Boolean, dup: Char? = null): List<Key> { val h = hints.split(' ')
        return row.mapIndexed { i, c -> val x = h.getOrElse(i) { "" }; Key(text = c.toString(), hint = x, more = (listOf(x) + if (en) accents[c]?.split(' ') ?: emptyList() else emptyList()).filter { it.isNotEmpty() }, dup = c == dup) } }

    private fun bottom(comma: Key, stop: Key, first: Key = Key(K.SYM, label = "?123", w = 1.4f)) = Row(listOf(first, Key(K.LANG, label = "", w = 1f), comma, Key(K.SPACE, w = 3.8f, stretch = true), stop, Key(K.ENTER, w = 1.8f)), 3)

    private fun qwerty(lang: Int): Layout {
        val en = lang == Lang.EN
        val comma = when (lang) { Lang.EN -> Key(text = ",", more = listOf("'", "\"", ";", ":", "/")); Lang.JA -> Key(text = "、", more = listOf(",", "・", "：", "「", "」")); else -> Key(text = "，", more = listOf("、", "；", "：", "“", "”", ",")) }
        val stop = when (lang) { Lang.EN -> Key(text = ".", more = listOf("?", "!", "…", "-", "@", "#")); Lang.JA -> Key(text = "。", more = listOf("？", "！", "…", "〜", ".")); else -> Key(text = "。", more = listOf("？", "！", "……", "～", "——", ".")) }
        val h2 = when (lang) { Lang.EN -> "@ # $ _ & - + ( )"; Lang.JA -> "@ # ￥ _ ＆ ー + 「 」"; else -> "@ # ￥ _ & - ～ （ ）" }; val h3 = if (en) "* \" ' : ; ! ?" else if (lang == Lang.JA) "* 『 』 ： ； ！ ？" else "* “ ” ： ； ！ ？"
        val row2 = letters("asdfghjkl", h2, en, 'g'); val shift = Key(K.SHIFT, w = 1.5f); val del = Key(K.DEL, w = 1.5f)
        val r2 = if (lang == Lang.JA) row2 + Key(text = "ー", label = "ー") else row2
        return Layout(when (lang) { Lang.EN -> "en_qwerty"; Lang.JA -> "ja_romaji"; else -> "zh_qwerty" }, when (lang) { Lang.EN -> "英语全键盘"; Lang.JA -> "日语罗马字全键盘"; else -> "中文全键盘" }, Layout.Kind.QWERTY, listOf(
            Row(letters("qwertyuiop", "1 2 3 4 5 6 7 8 9 0", en), 5), Row(r2, 5), Row(listOf(shift) + letters("zxcvbnm", h3, en, 'v') + del, 5), bottom(comma, stop)))
    }

    private fun t9(): Layout { fun d(n: String, l: String) = Key(text = n, label = l, hint = n, w = 1.2f, more = listOf(n) + l.lowercase().map { it.toString() })
        val hole = Key(K.HOLE)
        return Layout("zh_t9", "中文九宫格", Layout.Kind.T9, listOf(
            Row(listOf(Key(K.SIDE, rows = 3), Key(K.SEP, label = "分词", w = 1.2f, hint = "1", more = listOf("1")), d("2", "ABC"), d("3", "DEF"), Key(K.DEL))),
            Row(listOf(hole, d("4", "GHI"), d("5", "JKL"), d("6", "MNO"), Key(K.CLEAR, label = "重输"))),
            Row(listOf(hole, d("7", "PQRS"), d("8", "TUV"), d("9", "WXYZ"), Key(K.EMOJI))),
            Row(listOf(Key(K.SYM, label = "符"), Key(K.LANG, w = .8f), Key(K.NUM, label = "123", w = .8f), Key(K.SPACE, w = 2f, stretch = true, hint = "0", more = listOf("0")), Key(K.ENTER)))), 5.6f) }

    private fun kana(): Layout { fun k(s: String) = Key(text = s.take(1), w = 1.25f, flick = s.drop(1).map { if (it == ' ') "" else it.toString() }, more = s.filter { it != ' ' }.map { it.toString() })
        val hole = Key(K.HOLE)
        return Layout("ja_kana", "日语 12 键", Layout.Kind.KANA, listOf(
            Row(listOf(Key(K.EMOJI), k("あいうえお"), k("かきくけこ"), k("さしすせそ"), Key(K.DEL))),
            Row(listOf(Key(K.LEFT), k("たちつてと"), k("なにぬねの"), k("はひふへほ"), Key(K.RIGHT))),
            Row(listOf(Key(K.SYM, label = "?123"), k("まみむめも"), Key(text = "や", w = 1.25f, flick = listOf("（", "ゆ", "）", "よ"), more = listOf("や", "ゆ", "よ", "（", "）")), k("らりるれろ"), Key(K.SPACE, label = "空白"))),
            Row(listOf(Key(K.LANG), Key(K.KANA, label = "゛゜小", w = 1.25f), Key(text = "わ", w = 1.25f, flick = listOf("を", "ん", "ー", "〜"), more = listOf("わ", "を", "ん", "ー", "〜")), Key(text = "、", w = 1.25f, flick = listOf("。", "？", "！", "…"), more = listOf("、", "。", "？", "！", "…", "・")), Key(K.ENTER)))), 5.75f) }

    private fun syms(s: String, d: Key? = null, last: Key? = null) = listOfNotNull(d) + s.split(' ').map { Key(text = it, more = pairs[it] ?: emptyList()) } + listOfNotNull(last)
    private val pairs = mapOf("$" to listOf("¢", "£", "€", "¥", "₩"), "￥" to listOf("$", "€", "£", "円"), "%" to listOf("‰"), "-" to listOf("–", "—", "·"), "+" to listOf("±"), "?" to listOf("¿"), "!" to listOf("¡"), "1" to listOf("¹", "½", "①"), "2" to listOf("²", "②"), "3" to listOf("³", "③"), "0" to listOf("∅", "〇"), "=" to listOf("≠", "≈", "≡"), "<" to listOf("≤", "«"), ">" to listOf("≥", "»"), "（" to listOf("【", "《", "「"), "）" to listOf("】", "》", "」"))
    private fun symbols(lang: Int, page: Int): Layout {
        val del = Key(K.DEL, w = 1.5f); val sw = Key(if (page == 1) K.SYM2 else K.SYM, label = if (page == 1) "=\\<" else "?123", w = 1.5f); val abc = Key(K.ABC, label = if (lang == Lang.EN) "ABC" else if (lang == Lang.ZH) "拼音" else "あいう", w = 1.4f)
        val rows = if (page == 1) when (lang) {
            Lang.EN -> listOf("1 2 3 4 5 6 7 8 9 0", "@ # $ _ & - + ( ) /", "* \" ' : ; ! ?")
            Lang.JA -> listOf("1 2 3 4 5 6 7 8 9 0", "@ # ￥ _ ＆ - ー （ ） /", "* 「 」 ： ・ ！ ？")
            else -> listOf("1 2 3 4 5 6 7 8 9 0", "@ # ￥ _ & - ～ （ ） /", "、 “ ” ： ； ！ ？") }
        else when (lang) {
            Lang.EN -> listOf("~ ` | • √ π ÷ × § ∆", "£ ¢ € ¥ ^ ° = { } \\", "% © ® ™ ✓ [ ]")
            else -> listOf("【 】 《 》 『 』 「 」 〈 〉", "$ € £ % ‰ ° = { } \\", "…… —— · + × ÷ *") }
        val st = if (lang == Lang.EN) listOf(",", ".") else if (lang == Lang.JA) listOf("、", "。") else listOf("，", "。")
        return Layout("sym${page}_$lang", "符号 $page", Layout.Kind.SYMBOL, listOf(Row(syms(rows[0]), 5), Row(syms(rows[1]), 5), Row(syms(rows[2], sw, del), 5),
            Row(listOf(abc, Key(K.NUM, label = "12\n34"), Key(text = st[0]), Key(K.SPACE, w = 3.8f, stretch = true), Key(text = st[1]), Key(K.ENTER, w = 1.8f)), 3)))
    }

    private fun number(): Layout { fun n(s: String, l: String = s, m: List<String> = emptyList()) = Key(text = s, label = l, w = 1.5f, more = m)
        return Layout("number", "数字键盘", Layout.Kind.NUMBER, listOf(
            Row(listOf(Key(text = "+"), n("1"), n("2"), n("3"), Key(K.DEL)), 3), Row(listOf(Key(text = "-"), n("4"), n("5"), n("6"), Key(text = " ", label = "␣")), 3),
            Row(listOf(Key(text = "*"), n("7"), n("8"), n("9"), Key(text = ",", more = listOf(";", ":"))), 3), Row(listOf(Key(K.ABC, label = "ABC"), n("/", "/", listOf("(", ")", "%")), n("0"), n(".", ".", listOf(":", "#")), Key(K.ENTER)), 3)), 6.5f) }

    val builtin: List<Layout> by lazy { listOf(qwerty(Lang.ZH), t9(), qwerty(Lang.EN), qwerty(Lang.JA), kana()) }
    private val sym by lazy { Array(3) { l -> arrayOf(symbols(l, 1), symbols(l, 2)) } }
    private val num by lazy { number() }
    private var customs: List<Layout>? = null
    /** Bumped on every change so that a running keyboard notices. */
    @Volatile var version = 0; private set

    private fun file(ctx: Context) = File(ctx.filesDir, "layouts.json")
    fun custom(ctx: Context): List<Layout> = customs ?: runCatching { val a = JSONArray(file(ctx).readText()); List(a.length()) { runCatching { Layout.fromJson(a.getJSONObject(it)) }.getOrNull() }.filterNotNull() }.getOrDefault(emptyList()).also { customs = it }
    fun save(ctx: Context, l: Layout) = store(ctx, custom(ctx).filter { it.id != l.id } + l)
    fun delete(ctx: Context, id: String) { store(ctx, custom(ctx).filter { it.id != id }); for (g in 0..2) for (i in listOf(true, false)) if (Prefs.layoutId(g, i) == id) Prefs.setLayoutId(g, i, null) }
    private fun store(ctx: Context, v: List<Layout>) { val f = file(ctx); val t = File(f.path + ".tmp"); t.writeText(JSONArray(v.map(Layout::toJson)).toString()); t.renameTo(f); customs = v; version++ }
    fun import(ctx: Context, text: String): Layout { val l = Layout.fromJson(JSONObject(text)); val n = Layout("c" + System.currentTimeMillis(), l.name, l.kind, l.rows, l.units, true); save(ctx, n); return n }

    fun byId(ctx: Context, id: String?): Layout? = if (id == null) null else builtin.find { it.id == id } ?: custom(ctx).find { it.id == id }
    fun main(ctx: Context, lang: Int, inner: Boolean): Layout = byId(ctx, Prefs.layoutId(lang, inner)) ?: when (lang) { Lang.EN -> builtin[2]; Lang.JA -> if (Prefs.jaRomaji) builtin[3] else builtin[4]; else -> if (Prefs.scheme == 5) builtin[1] else if (Prefs.scheme in 3..4) semicolon else builtin[0] }
    /** Microsoft and Sogou double pinyin type "ing" with the key right of L. */
    private val semicolon by lazy { val b = builtin[0]; Layout(b.id + "+s", b.name, b.kind, b.rows.mapIndexed { i, r -> if (i == 1) Row(r.keys + Key(text = ";", label = "；", more = listOf("；", "：")), 5) else r }, b.units) }
    fun symbol(lang: Int, page: Int) = sym[lang][page - 1]
    fun numbers() = num
    fun withNumberRow(l: Layout): Layout = if (l.kind != Layout.Kind.QWERTY || l.custom) l else Layout(l.id + "+n", l.name, l.kind, listOf(Row("1234567890".map { Key(text = it.toString(), more = pairs[it.toString()] ?: emptyList()) }, 5, .8f)) + l.rows, l.units)
}
