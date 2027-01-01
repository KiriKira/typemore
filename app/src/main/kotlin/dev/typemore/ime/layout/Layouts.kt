package dev.typemore.ime.layout

import android.content.Context
import dev.typemore.ime.Form
import dev.typemore.ime.Lang
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What is typed with digits, and with it what else there has to be on their keyboard. */
enum class Digit { ANY, WHOLE, SIGNED, DECIMAL, SIGNED_DECIMAL, PHONE, TIME }

object Layouts {
    private val accents = mapOf('a' to "à á â ä æ ã å ā", 'c' to "ç ć č", 'e' to "è é ê ë ē", 'i' to "î ï í ī", 'l' to "ł", 'n' to "ñ ń", 'o' to "ô ö ò ó œ ø ō õ", 's' to "ß ś š", 'u' to "û ü ù ú ū", 'y' to "ÿ", 'z' to "ž ź ż")

    private fun letters(row: String, hints: String, en: Boolean, dup: Char? = null): List<Key> { val h = hints.split(' ')
        return row.mapIndexed { i, c -> val x = h.getOrElse(i) { "" }; Key(text = c.toString(), hint = x, more = (listOf(x) + if (en) accents[c]?.split(' ') ?: emptyList() else emptyList()).filter { it.isNotEmpty() }, dup = c == dup) } }

    /** What an extra key becomes in another language or on another page: null where it would make no sense. */
    fun extra(k: Key, l: Layout, lang: Int): Key? = when {
        k.code == K.TEXT && k.text == "，" -> commas[lang]; k.code == K.TEXT && k.text == "。" -> (if (l.kind == Layout.Kind.SYMBOL) dots else stops)[lang]
        k.letter != 0 || k.code == K.SHIFT -> k.takeIf { l.kind == Layout.Kind.QWERTY }; k.near != 0 || k.tone -> k.takeIf { l.kind == Layout.Kind.ZHUYIN }; k.flick.size >= 4 && !k.nine || k.code == K.KANA -> k.takeIf { l.kind == Layout.Kind.KANA }
        k.nine || k.code == K.CLEAR || k.code == K.SEP -> k.takeIf { l.kind == Layout.Kind.T9 || it.code == K.SEP && (l.kind == Layout.Kind.QWERTY || l.kind == Layout.Kind.ZHUYIN) && Lang.han(lang) }
        else -> k }
    /** [k] from the keyboard of [lang], as an extra key. Comma and full stop follow the language. */
    fun asExtra(k: Key, lang: Int): Key = if (k.code == K.TEXT && k.text == commas[lang].text) Key(text = "，") else if (k.code == K.TEXT && k.text == stops[lang].text) Key(text = "。") else k.copy(w = 1f, dup = false, stretch = false, rows = 1)
    private val commas by lazy { List(4) { comma(it) } }; private val stops by lazy { List(4) { stop(it) } }; private val dots by lazy { List(4) { dot(it) } }
    private fun comma(lang: Int) = when (lang) { Lang.EN -> Key(text = ",", more = listOf("'", "\"", ";", ":", "/")); Lang.JA -> Key(text = "、", more = listOf(",", "・", "：", "「", "」")); else -> Key(text = "，", more = listOf("、", "；", "：") + (if (lang == Lang.HANT) listOf("「", "」") else listOf("“", "”")) + ",") }
    /** Holding the full stop and letting go types the plain dot of 0.5 and of web addresses. */
    private fun stop(lang: Int) = when (lang) { Lang.EN -> Key(text = ".", more = listOf("?", "!", "…", "-", "@", "#")); Lang.JA -> Key(text = "。", hint = ".", more = listOf(".", "？", "！", "…", "〜")); else -> Key(text = "。", hint = ".", more = listOf(".", "、", "？", "！", "……", "～", "——")) }
    /** Between digits and symbols it is the other way round. */
    private fun dot(lang: Int) = stop(lang).let { k -> if (k.text == ".") k else k.copy(text = ".", label = ".", hint = k.text, more = k.more.map { if (it == ".") k.text else it }) }
    /** Those who write traditional Chinese quote with 「」 and pay with $. Their keyboards have these where the simplified ones have “” and ￥, and everything else in the same place. */
    private fun local(s: String, lang: Int) = if (lang != Lang.HANT) s else s.map { SWAP.getOrDefault(it, it) }.joinToString("")
    private val SWAP = mapOf('“' to '「', '”' to '」', '「' to '“', '」' to '”', '￥' to '$', '$' to '￥')
    /** The order and the widths people know from Gboard. The language key covers 25–35 % of the width; every other layout puts its own there too. */
    private fun bottom(lang: Int, first: Key, third: Key, stop: Key = stop(lang)) = Row(listOf(first, comma(lang), third, Key(K.SPACE, w = 4f, stretch = true), stop, Key(K.ENTER, w = 1.5f)), 3)

    private fun qwerty(lang: Int): Layout {
        val en = lang == Lang.EN
        val h2 = when (lang) { Lang.EN -> "@ # $ _ & - + ( )"; Lang.JA -> "@ # ￥ _ ＆ ー + 「 」"; else -> local("@ # ￥ _ & - ～ （ ）", lang) }; val h3 = if (en) "* \" ' : ; ! ?" else if (lang == Lang.JA) "* 『 』 ： ； ！ ？" else local("* “ ” ： ； ！ ？", lang)
        val row2 = letters("asdfghjkl", h2, en, 'g'); val shift = Key(K.SHIFT, w = 1.5f); val del = Key(K.DEL, w = 1.5f)
        val r2 = if (lang == Lang.JA) row2 + Key(text = "ー", label = "ー") else row2
        return Layout(when (lang) { Lang.EN -> "en_qwerty"; Lang.JA -> "ja_romaji"; else -> "zh_qwerty" }, when (lang) { Lang.EN -> "英语全键盘"; Lang.JA -> "日语罗马字全键盘"; else -> "中文全键盘" }, Layout.Kind.QWERTY, listOf(
            Row(letters("qwertyuiop", "1 2 3 4 5 6 7 8 9 0", en), 5), Row(r2, 5, tuck = true), Row(listOf(shift) + letters("zxcvbnm", h3, en, 'v') + del, 5), bottom(lang, Key(K.SYM, label = "?123", w = 1.5f), Key(K.LANG, label = ""))))
    }

    /** The standard arrangement (大千), as on computers: every symbol keeps its row and its column, and the digits are where they are there. Split, the two halves share a column. */
    private fun zhuyin(): Layout {
        fun row(s: String, hints: String, last: Key) = Row(letters(s, hints, false, s[5]) + last, 5, .85f)
        fun mark(s: String) = Key(text = s, more = pairs[s] ?: emptyList())
        return Layout("zh_zhuyin", "注音", Layout.Kind.ZHUYIN, listOf(row("ㄅㄉˇˋㄓˊ˙ㄚㄞㄢ", "1 2 3 4 5 6 7 8 9 0", Key(text = "ㄦ")), row("ㄆㄊㄍㄐㄔㄗㄧㄛㄟㄣ", "", mark("？")), row("ㄇㄋㄎㄑㄕㄘㄨㄜㄠㄤ", local("@ # ￥ _ & - ～ （ ） /", Lang.HANT), mark("！")),
            row("ㄈㄌㄏㄒㄖㄙㄩㄝㄡㄥ", local("* “ ” ： ；", Lang.HANT), Key(K.DEL)), bottom(Lang.HANT, Key(K.SYM, label = "?123", w = 1.5f), Key(K.LANG, label = ""))), 11f)
    }

    /** [sep] and [clear] are what two of its keys say. Sliding on a key chooses one of its letters, which stand there from left to right: the first to the left, then up, right and, if there are four, down. */
    private fun t9(sep: String = "分词", clear: String = "重输"): Layout { fun d(n: String, l: String): Key { val each = l.lowercase().map { it.toString() }; return Key(text = n, label = l, hint = n, w = 1.2f, more = listOf(n) + each, flick = each) }
        val hole = Key(K.HOLE); val space = Key(K.SPACE, w = 1.5f, stretch = true, hint = "0", more = listOf("0"))
        fun sym(w: Float) = Key(K.SYM, label = "符", w = w)
        fun num(w: Float) = Key(K.NUM, label = "123", w = w)
        val top = listOf(Row(listOf(Key(K.SIDE, rows = 3), Key(K.SEP, label = sep, w = 1.2f, hint = "1", more = listOf("1")), d("2", "ABC"), d("3", "DEF"), Key(K.DEL))),
            Row(listOf(hole, d("4", "GHI"), d("5", "JKL"), d("6", "MNO"), Key(K.CLEAR, label = clear))), Row(listOf(hole, d("7", "PQRS"), d("8", "TUV"), d("9", "WXYZ"), Key(K.EMOJI))))
        fun pad(vararg k: Key) = listOf(Block(top + Row(k.toList()), 5.6f, 0f, 5f))
        return Layout("zh_t9", "中文九宫格", Layout.Kind.T9, top + Row(listOf(sym(.7f), num(.7f), Key(K.LANG, w = .56f), space, Key(K.ENTER))), 5.6f, halves = pad(sym(1.4f), num(1.05f), Key(K.LANG, w = 1.05f), space) to pad(sym(1f), num(1.2f), space, Key(K.ENTER))) }

    private fun kana(): Layout { fun k(s: String) = Key(text = s.take(1), w = 1.25f, flick = s.drop(1).map { if (it == ' ') "" else it.toString() }, more = s.filter { it != ' ' }.map { it.toString() })
        val rows = listOf(listOf(k("あいうえお"), k("かきくけこ"), k("さしすせそ")), listOf(k("たちつてと"), k("なにぬねの"), k("はひふへほ")),
            listOf(k("まみむめも"), Key(text = "や", w = 1.25f, flick = listOf("（", "ゆ", "）", "よ"), more = listOf("や", "ゆ", "よ", "（", "）")), k("らりるれろ")),
            listOf(Key(text = "わ", w = 1.25f, flick = listOf("を", "ん", "ー", "〜"), more = listOf("わ", "を", "ん", "ー", "〜")), Key(text = "、", w = 1.25f, flick = listOf("。", "？", "！", "…"), more = listOf("、", "。", "？", "！", "…", "・"))))
        fun mark(w: Float) = Key(K.KANA, label = "゛゜小", w = w)
        val del = Key(K.DEL); val space = Key(K.SPACE, label = "空白"); val sym = Key(K.SYM, label = "?123")
        fun pad(vararg last: Key) = listOf(Row(listOf(Key(K.EMOJI)) + rows[0] + del), Row(listOf(Key(K.LEFT)) + rows[1] + Key(K.RIGHT)), Row(listOf(sym) + rows[2] + space), Row(last.toList() + rows[3] + Key(K.ENTER)))
        // Split, the language key of the letter keyboards sits right of the left thumb. The kana go to its left, everything else into its column.
        val thumb = listOf(Block(rows.take(3).map { Row(it) } + Row(listOf(mark(1.25f)) + rows[3]), 3.75f, 0f, 2.1875f, bleed = true), Block(listOf(del, space, sym, Key(K.LANG)).map { Row(listOf(it)) }, 1f, 2.1875f, .9375f))
        return Layout("ja_kana", "日语 12 键", Layout.Kind.KANA, pad(mark(1.4375f), Key(K.LANG, w = .8125f)), 5.75f, halves = thumb to listOf(Block(pad(Key(K.NUM, label = "123"), mark(1.25f)), 5.75f, 0f, 5f))) }

    private fun syms(s: String, d: Key? = null, last: Key? = null, own: Map<String, List<String>> = emptyMap()) = listOfNotNull(d) + s.split(' ').map { Key(text = it, more = if (it.length == 1 && it[0] in '0'..'9') digit(it[0] - '0') else own[it] ?: pairs[it] ?: emptyList()) } + listOfNotNull(last)
    /** The other forms of a digit: circled, as an emoji, raised, lowered, Roman. Zero also has what ten looks like, which has no key of its own. */
    private fun digit(d: Int): List<String> { val key = "$d\uFE0F\u20E3"; val small = listOf("⁰¹²³⁴⁵⁶⁷⁸⁹"[d].toString(), "₀₁₂₃₄₅₆₇₈₉"[d].toString())
        return if (d == 0) listOf("⓪", "⓿", key) + small + listOf("⑩", "❿", "🔟") else listOf("①②③④⑤⑥⑦⑧⑨"[d - 1].toString(), "❶❷❸❹❺❻❼❽❾"[d - 1].toString(), key) + small + "ⅠⅡⅢⅣⅤⅥⅦⅧⅨ"[d - 1].toString() }
    private val pairs = mapOf("$" to listOf("¢", "£", "€", "¥", "₩"), "￥" to listOf("$", "¥", "€", "£", "円"), "%" to listOf("‰"), "-" to listOf("–", "—", "·"), "+" to listOf("±"), "?" to listOf("¿"), "!" to listOf("¡"), "=" to listOf("≠", "≈", "≡"), "<" to listOf("≤", "«"), ">" to listOf("≥", "»"), 
        // Full-width: the half-width one comes first, so that holding and letting go types it.
        "（" to listOf("(", "【", "《", "「"), "）" to listOf(")", "】", "》", "」"), "？" to listOf("?", "¿"), "！" to listOf("!", "¡"), "：" to listOf(":"), "；" to listOf(";"), "、" to listOf(","), "“" to listOf("\"", "'", "‘"), "”" to listOf("\"", "'", "’"),
        "～" to listOf("~"), "＆" to listOf("&"), "ー" to listOf("-", "—"), "・" to listOf("·"), "【" to listOf("["), "】" to listOf("]"), "《" to listOf("<"), "》" to listOf(">"), "〈" to listOf("<"), "〉" to listOf(">"), "「" to listOf("｢"), "」" to listOf("｣"), "……" to listOf("…", "..."), "——" to listOf("—", "-"))
    /** Quotation marks hold the other kinds of them, the plain ones first. */
    private val quotes = mapOf("「" to listOf("\"", "'", "『", "“", "‘"), "」" to listOf("\"", "'", "』", "”", "’"))
    private fun symbols(lang: Int, page: Int, back: String = if (lang == Lang.EN) "ABC" else if (Lang.han(lang)) "拼音" else "あいう"): Layout {
        val del = Key(K.DEL, w = 1.5f); val sw = Key(if (page == 1) K.SYM2 else K.SYM, label = if (page == 1) "=\\<" else "?123", w = 1.5f); val abc = Key(K.ABC, label = back, w = 1.5f)
        val rows = if (page == 1) when (lang) {
            Lang.EN -> listOf("1 2 3 4 5 6 7 8 9 0", "@ # $ _ & - + ( ) /", "* \" ' : ; ! ?")
            Lang.JA -> listOf("1 2 3 4 5 6 7 8 9 0", "@ # ￥ _ ＆ - ー （ ） /", "* 「 」 ： ・ ！ ？")
            else -> listOf("1 2 3 4 5 6 7 8 9 0", local("@ # ￥ _ & - ～ （ ） /", lang), local("、 “ ” ： ； ！ ？", lang)) }
        else when (lang) {
            Lang.EN -> listOf("~ ` | • √ π ÷ × § ∆", "£ ¢ € ¥ ^ ° = { } \\", "% © ® ™ ✓ [ ]")
            else -> listOf(local("【 】 《 》 『 』 「 」 〈 〉", lang), local("$ € £ % ‰ ° = { } \\", lang), "…… —— · + × ÷ *") }
        return Layout("sym${page}_$lang", "符号 $page", Layout.Kind.SYMBOL, listOf(Row(syms(rows[0]), 5), Row(syms(rows[1]), 5, tuck = true), Row(syms(rows[2], sw, del, if (lang == Lang.HANT) quotes else emptyMap()).mapIndexed { i, k -> if (i == 4) k.copy(dup = true) else k }, 5),
            bottom(lang, abc, Key(K.NUM, label = "12\n34"), dot(lang))))
    }

    private fun number(): Layout { fun n(s: String, l: String = s, m: List<String> = emptyList()) = Key(text = s, label = l, w = 1.5f, more = m)
        return Layout("number", "数字键盘", Layout.Kind.NUMBER, listOf(
            Row(listOf(Key(text = "+"), n("1"), n("2"), n("3"), Key(K.DEL)), 3), Row(listOf(Key(text = "-"), n("4"), n("5"), n("6"), Key(text = " ", label = "␣")), 3),
            Row(listOf(Key(text = "*"), n("7"), n("8"), n("9"), Key(text = ",", more = listOf(";", ":"))), 3), Row(listOf(Key(K.ABC, label = "ABC"), n("/", "/", listOf("(", ")", "%")), n("0"), n(".", ".", listOf(":", "#")), Key(K.ENTER)), 3)), 6.5f) }

    /** The digits for a kind of field, with only what it takes. Everything else is behind ABC, and the whole keyboard of digits behind that. */
    private fun made(d: Digit): Layout {
        fun n(s: String, m: List<String> = emptyList(), w: Float = 1.5f) = Key(text = s, w = w, more = m)
        fun three(i: Int) = (i..i + 2).map { n("$it") }
        val id = "number_" + d.name.lowercase(); val space = Key(text = " ", label = "␣"); val abc = Key(K.ABC, label = "ABC"); val del = Key(K.DEL); val enter = Key(K.ENTER)
        fun wide(a: String, b: String, c: String, right: Key, last: Row) = Layout(id, "数字键盘", Layout.Kind.NUMBER, listOf(Row(listOf(Key(text = a)) + three(1) + del, 3), Row(listOf(Key(text = b)) + three(4) + space, 3), Row(listOf(Key(text = c)) + three(7) + right, 3), last), 6.5f)
        return when (d) {
            Digit.ANY -> num
            Digit.PHONE -> wide("+", "(", ")", Key(text = "-", more = listOf(",", ";")), Row(listOf(abc, n("*"), n("0", listOf("+")), n("#"), enter), 3))
            Digit.TIME -> wide("/", "-", ":", Key(text = "."), Row(listOf(abc, n("0", w = 4.5f), enter), 2))
            else -> { val minus = d == Digit.SIGNED || d == Digit.SIGNED_DECIMAL; val point = d == Digit.DECIMAL || d == Digit.SIGNED_DECIMAL
                // Some apps take more than they say.
                val zero = n("0", listOf(".", "-", ",").filter { (it != "." || !point) && (it != "-" || !minus) }, 4.5f - (if (minus) 1.5f else 0f) - if (point) 1.5f else 0f)
                Layout(id, "数字键盘", Layout.Kind.NUMBER, listOf(Row(three(1) + del, 2), Row(three(4) + space, 2), Row(three(7) + abc, 2), Row(listOfNotNull(if (minus) n("-") else null, zero, if (point) n(".", listOf(",")) else null, enter), if (minus && point) 2 else 1)), 5.5f) }
        } }
    private val perDigit by lazy { Digit.entries.map(::made) }
    fun digits(d: Digit): Layout = perDigit[d.ordinal]

    val builtin: List<Layout> by lazy { listOf(qwerty(Lang.ZH), t9(), qwerty(Lang.EN), qwerty(Lang.JA), kana()) }
    private val sym by lazy { Array(4) { l -> arrayOf(symbols(l, 1), symbols(l, 2)) } }
    private val num by lazy { number() }
    /** [K.PAD_NUM]: four rows of four. */
    val pad by lazy { fun d(vararg k: String) = k.map { Key(text = it) }
        listOf(d("1", "2", "3") + Key(K.DEL), d("4", "5", "6") + Key(text = "-", more = listOf("+", "*", "=")), d("7", "8", "9") + Key(text = "/", more = listOf(":", "%", "(", ")")), listOf(Key(text = ",", more = listOf(";", " ")), Key(text = "0"), Key(text = ".", more = listOf(":", "#")), Key(K.ENTER))) }
    private var customs: List<Layout>? = null
    /** Bumped on every change so that a running keyboard notices. */
    @Volatile var version = 0; private set

    private fun file(ctx: Context) = File(ctx.filesDir, "layouts.json")
    fun custom(ctx: Context): List<Layout> = customs ?: runCatching { val a = JSONArray(file(ctx).readText()); List(a.length()) { runCatching { Layout.fromJson(a.getJSONObject(it)) }.getOrNull() }.filterNotNull() }.getOrDefault(emptyList()).also { customs = it }
    fun save(ctx: Context, l: Layout) = store(ctx, custom(ctx).filter { it.id != l.id } + l)
    fun delete(ctx: Context, id: String) { store(ctx, custom(ctx).filter { it.id != id }); for (f in Form.entries) for (i in listOf(true, false)) if (Prefs.layoutId(f, i) == id) Prefs.setLayoutId(f, i, null) }
    fun replace(ctx: Context, v: List<Layout>) = store(ctx, v)
    private fun store(ctx: Context, v: List<Layout>) { val f = file(ctx); val t = File(f.path + ".tmp"); t.writeText(JSONArray(v.map(Layout::toJson)).toString()); t.renameTo(f); customs = v; version++ }
    fun import(ctx: Context, text: String): Layout { val l = Layout.fromJson(JSONObject(text)); val n = own(l, l.name); save(ctx, n); return n }
    /** A copy of [l] to change. */
    fun own(l: Layout, name: String) = Layout("c" + System.currentTimeMillis(), name, l.kind, l.rows, l.units, true, l.halves)

    fun byId(ctx: Context, id: String?): Layout? = if (id == null) null else builtin.find { it.id == id } ?: custom(ctx).find { it.id == id }
    fun main(ctx: Context, lang: Int, p: Posture): Layout { val f = Form.of(lang, p); return (chosen(ctx, f, p.inner) ?: if (f == Form.PINYIN && Prefs.scheme(p) in 3..4) semicolon else standard(f)).let { if (lang == Lang.HANT) hant[it] ?: it else it } }
    /** What was picked for [f], unless its keys are of no use there: digits where letters are typed. */
    fun chosen(ctx: Context, f: Form, inner: Boolean): Layout? = byId(ctx, Prefs.layoutId(f, inner))?.takeIf { Lang.base(f.lang) != Lang.ZH || (it.kind == Layout.Kind.T9) == (f == Form.NINE) }
    /** What [f] comes with. */
    fun standard(f: Form): Layout = when (f) { Form.PINYIN -> builtin[0]; Form.NINE -> builtin[1]; Form.ENGLISH -> builtin[2]; Form.ROMAJI -> builtin[3]; Form.KANA -> builtin[4]; Form.ZHUYIN -> zhuyin }
    /** Microsoft and Sogou double pinyin type "ing" with the key right of L. */
    private val semicolon by lazy { semicolon(builtin[0]) }
    private fun semicolon(b: Layout) = Layout(b.id + "+s", b.name, b.kind, b.rows.mapIndexed { i, r -> if (i == 1) Row(r.keys + Key(text = ";", label = "；", more = listOf("；", "：")), 5, tuck = true) else r }, b.units)
    /** What traditional Chinese has in place of a layout of the simplified. */
    private val hant by lazy { val q = qwerty(Lang.HANT); mapOf(builtin[0] to q, builtin[1] to t9("分詞", "重輸"), semicolon to semicolon(q)) }
    private val zhuyin by lazy { zhuyin() }; private val zhuyinSym by lazy { Array(2) { symbols(Lang.HANT, it + 1, "注音") } }
    fun symbol(lang: Int, page: Int) = if (Prefs.zhuyin(lang)) zhuyinSym[page - 1] else sym[lang][page - 1]
    fun numbers() = num
    fun withNumberRow(l: Layout): Layout = if (l.kind != Layout.Kind.QWERTY || l.custom) l else Layout(l.id + "+n", l.name, l.kind, listOf(Row("1234567890".map { Key(text = it.toString(), more = digit(it - '0')) }, 5, .8f)) + l.rows, l.units)
}
