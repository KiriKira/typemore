package dev.typemore.ime.layout

import org.json.JSONArray
import org.json.JSONObject

/** Function keys. Text keys have code 0. These numbers are stored in exported layouts: never renumber. */
object K {
    const val TEXT = 0; const val SHIFT = -1; const val DEL = -2; const val ENTER = -3; const val SPACE = -4; const val SYM = -5; const val SYM2 = -6; const val ABC = -7; const val LANG = -8
    const val EMOJI = -9; const val KANA = -10; const val LEFT = -11; const val RIGHT = -12; const val CLEAR = -13; const val SIDE = -14; const val NUM = -15; const val CLIP = -16
    const val TRANSLATE = -17; const val SEP = -18; const val HOLE = -19; const val UNDO = -20; const val REDO = -21; const val HOME = -22; const val END = -23; const val ALL = -24
    const val COPY = -25; const val CUT = -26; const val PASTE = -27; const val SETTINGS = -28; const val HIDE = -29; const val UP = -30; const val DOWN = -31; const val TAB = -32
    const val ESC = -33; const val HAND = -34; const val FULL = -35; const val SEND = -36

    val names = linkedMapOf(TEXT to "输入文字", SHIFT to "Shift", DEL to "退格", ENTER to "回车", SEND to "发送", SPACE to "空格", SYM to "符号页", SYM2 to "更多符号", ABC to "返回字母", LANG to "切换语言", EMOJI to "表情", CLIP to "剪贴板",
        TRANSLATE to "翻译", NUM to "数字键盘", KANA to "゛゜小", CLEAR to "重输", SEP to "分词", LEFT to "光标 ←", RIGHT to "光标 →", UP to "光标 ↑", DOWN to "光标 ↓", HOME to "行首", END to "行尾", ALL to "全选", COPY to "复制", CUT to "剪切", PASTE to "粘贴",
        UNDO to "撤销", REDO to "重做", TAB to "Tab", ESC to "Esc", HAND to "单手换边", FULL to "退出单手", SETTINGS to "设置", HIDE to "收起键盘", SIDE to "拼音选择栏", HOLE to "空位")
}

class Key(
    val code: Int = K.TEXT, val text: String = "", val label: String = text, val w: Float = 1f, val hint: String = "", val more: List<String> = emptyList(),
    /** Flick results: left, up, right, down. */
    val flick: List<String> = emptyList(),
    /** Shown on both halves when the keyboard is split. */
    val dup: Boolean = false,
    /** Takes the remaining space, and bridges the gap when split. */
    val stretch: Boolean = false, val rows: Int = 1,
) {
    val letter: Int = if (code == K.TEXT && text.length == 1 && text[0] in 'a'..'z') text[0].code else 0
    fun copy(code: Int = this.code, text: String = this.text, label: String = this.label, w: Float = this.w, hint: String = this.hint, more: List<String> = this.more, flick: List<String> = this.flick, dup: Boolean = this.dup, stretch: Boolean = this.stretch, rows: Int = this.rows) =
        Key(code, text, label, w, hint, more, flick, dup, stretch, rows)
}
private fun list(a: JSONArray?) = if (a == null) emptyList() else List(minOf(a.length(), 32)) { a.getString(it).take(64) }
private fun num(o: JSONObject, k: String, d: Double, lo: Double, hi: Double): Float { val v = o.optDouble(k, d); require(v in lo..hi) { "$k 超出范围" }; return v.toFloat() }
fun Key.toJson(): JSONObject { val k = this; return JSONObject().apply {
    if (k.code != 0) put("code", k.code); if (k.text.isNotEmpty()) put("text", k.text); if (k.label != k.text) put("label", k.label); if (k.w != 1f) put("w", k.w.toDouble()); if (k.hint.isNotEmpty()) put("hint", k.hint)
    if (k.more.isNotEmpty()) put("more", JSONArray(k.more)); if (k.flick.isNotEmpty()) put("flick", JSONArray(k.flick)); if (k.dup) put("dup", true); if (k.stretch) put("stretch", true); if (k.rows != 1) put("rows", k.rows) } }
fun keyFromJson(k: JSONObject): Key { val t = k.optString("text").take(256); val c = k.optInt("code"); require(c == 0 || c in K.names) { "未知功能键 $c" }
    return Key(c, t, k.optString("label", t).take(32), num(k, "w", 1.0, 0.25, 10.0), k.optString("hint").take(8), list(k.optJSONArray("more")), list(k.optJSONArray("flick")), k.optBoolean("dup"), k.optBoolean("stretch"), k.optInt("rows", 1).coerceIn(1, 4)) }

/** Keys from [split] on belong to the right half. When split, a [tuck]ed row begins a little further in, however many keys it has. */
class Row(val keys: List<Key>, val split: Int = -1, val h: Float = 1f, val tuck: Boolean = false)

/** Part of a pad on a split keyboard. [at] and [w] count key widths of the split letter keyboard, so that keys can line up with it. */
class Block(val rows: List<Row>, val units: Float, val at: Float, val w: Float, /** Also takes most of the empty margin beside it. */ val bleed: Boolean = false)

class Layout(val id: String, val name: String, val kind: Kind, val rows: List<Row>, val units: Float = 10f, val custom: Boolean = false,
    /** What the left and the right thumb get when split; without it both get everything. */
    val halves: Pair<List<Block>, List<Block>>? = null) {
    enum class Kind { QWERTY, T9, KANA, SYMBOL, NUMBER }
    /** The comma or the full stop beside the space bar. The same character among the symbols is one of many. */
    fun mark(k: Key) = k.code == K.TEXT && k.text.length == 1 && k.text[0] in "，。、,." && (kind == Kind.QWERTY || kind == Kind.SYMBOL && rows.last().keys.any { it.text == k.text })
    val heightUnits: Float get() { var s = 0f; for (r in rows) s += r.h; return s }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("kind", kind.name).put("units", units.toDouble()).put("rows", JSONArray().also { a ->
        for (r in rows) a.put(JSONObject().put("split", r.split).put("h", r.h.toDouble()).also { j -> if (r.tuck) j.put("tuck", true) }.put("keys", JSONArray().also { ks ->
            for (k in r.keys) ks.put(k.toJson())
        }))
    })

    companion object {
        /** Throws on anything that could make the keyboard unusable: a bad import must not lock the user out. */
        fun fromJson(j: JSONObject): Layout {
            val rs = j.getJSONArray("rows"); require(rs.length() in 1..8) { "行数应为 1–8" }
            val rows = List(rs.length()) { i ->
                val r = rs.getJSONObject(i); val ks = r.getJSONArray("keys"); require(ks.length() in 1..20) { "每行应有 1–20 个键" }
                val keys = List(ks.length()) { n -> keyFromJson(ks.getJSONObject(n)) }
                Row(keys, r.optInt("split", -1).coerceIn(-1, keys.size), num(r, "h", 1.0, 0.4, 2.0), r.optBoolean("tuck"))
            }
            val all = rows.flatMap { it.keys }; require(all.any { it.code == K.DEL } && all.any { it.code == K.ENTER } && all.any { it.code == K.LANG || it.code == K.SYM || it.code == K.ABC || it.code == K.SETTINGS }) { "至少要有退格、回车，以及切换语言/符号/设置之一" }
            return Layout(j.getString("id").take(64), j.optString("name", "自定义").take(40), Kind.valueOf(j.optString("kind", "QWERTY")), rows, num(j, "units", 10.0, 3.0, 20.0), true)
        }
    }
}
