package dev.typemore.ime.layout

import org.json.JSONArray
import org.json.JSONObject
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str

/** Function keys. Text keys have code 0. These numbers are stored in exported layouts: never renumber. */
object K {
    const val TEXT = 0; const val SHIFT = -1; const val DEL = -2; const val ENTER = -3; const val SPACE = -4; const val SYM = -5; const val SYM2 = -6; const val ABC = -7; const val LANG = -8
    const val EMOJI = -9; const val KANA = -10; const val LEFT = -11; const val RIGHT = -12; const val CLEAR = -13; const val SIDE = -14; const val NUM = -15; const val CLIP = -16
    const val TRANSLATE = -17; const val SEP = -18; const val HOLE = -19; const val UNDO = -20; const val REDO = -21; const val HOME = -22; const val END = -23; const val ALL = -24
    const val COPY = -25; const val CUT = -26; const val PASTE = -27; const val SETTINGS = -28; const val HIDE = -29; const val UP = -30; const val DOWN = -31; const val TAB = -32
    const val ESC = -33; const val HAND = -34; const val FULL = -35; const val SEND = -36; const val HANT = -37
    /** Not keys but as large as many of them, for the empty space beside or between the keys only: digits, the clipboard, a touchpad for the cursor. */ const val PAD_NUM = -38; const val PAD_CLIP = -39; const val PAD_TOUCH = -40
    /** Goes together with the next key, or with all of them until it is tapped again. */ const val CTRL = -41
    val WIDGETS = setOf(PAD_NUM, PAD_CLIP, PAD_TOUCH)

    val names = linkedMapOf(TEXT to S.key_text, SHIFT to S.key_shift, DEL to S.key_del, ENTER to S.key_enter, SEND to S.key_send, SPACE to S.key_space, SYM to S.key_sym, SYM2 to S.key_sym2, ABC to S.key_abc, LANG to S.key_lang, HANT to S.key_hant, EMOJI to S.key_emoji, CLIP to S.key_clip,
        TRANSLATE to S.key_translate, NUM to S.key_num, KANA to S.key_kana, CLEAR to S.key_clear, SEP to S.key_sep, LEFT to S.key_left, RIGHT to S.key_right, UP to S.key_up, DOWN to S.key_down, HOME to S.key_home, END to S.key_end, ALL to S.key_all, COPY to S.key_copy, CUT to S.key_cut, PASTE to S.key_paste,
        UNDO to S.key_undo, REDO to S.key_redo, TAB to S.key_tab, ESC to S.key_esc, CTRL to S.key_ctrl, HAND to S.key_hand, FULL to S.key_full, SETTINGS to S.key_settings, HIDE to S.key_hide, SIDE to S.key_side, HOLE to S.key_hole, PAD_NUM to S.pad_num, PAD_CLIP to S.pad_clip, PAD_TOUCH to S.pad_touch)
    fun name(code: Int) = names[code]?.let { str(it) } ?: ""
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
    /** A tone of zhuyin. */ val tone = code == K.TEXT && text.length == 1 && text[0] in "ˊˇˋ˙"
    /** What the engine calls it when it may have been meant in place of the key beside it: the letter, 0x80 for ㄅ and so on in the order of Unicode, 0 if it cannot be. */
    val near: Int = if (letter == 0 && code == K.TEXT && text.length == 1 && text[0] in 'ㄅ'..'ㄩ') 0x80 + (text[0] - 'ㄅ') else letter
    /** One of [K.WIDGETS]. */ val wide = code in K.WIDGETS
    /** One of the nine keys: it stands for the letters it shows, though what it types is a digit. A key that shows a digit means the digit. */
    val nine = code == K.TEXT && label != text && text.length == 1 && text[0] in '1'..'9'
    fun copy(code: Int = this.code, text: String = this.text, label: String = this.label, w: Float = this.w, hint: String = this.hint, more: List<String> = this.more, flick: List<String> = this.flick, dup: Boolean = this.dup, stretch: Boolean = this.stretch, rows: Int = this.rows) =
        Key(code, text, label, w, hint, more, flick, dup, stretch, rows)
}
private fun list(a: JSONArray?) = if (a == null) emptyList() else List(minOf(a.length(), 32)) { a.getString(it).take(64) }
private fun num(o: JSONObject, k: String, d: Double, lo: Double, hi: Double): Float { val v = o.optDouble(k, d); require(v in lo..hi) { str(S.layout_bad_range, k) }; return v.toFloat() }
fun Key.toJson(): JSONObject { val k = this; return JSONObject().apply {
    if (k.code != 0) put("code", k.code); if (k.text.isNotEmpty()) put("text", k.text); if (k.label != k.text) put("label", k.label); if (k.w != 1f) put("w", k.w.toDouble()); if (k.hint.isNotEmpty()) put("hint", k.hint)
    if (k.more.isNotEmpty()) put("more", JSONArray(k.more)); if (k.flick.isNotEmpty()) put("flick", JSONArray(k.flick)); if (k.dup) put("dup", true); if (k.stretch) put("stretch", true); if (k.rows != 1) put("rows", k.rows) } }
fun keyFromJson(k: JSONObject): Key { val t = k.optString("text").take(256); val c = k.optInt("code"); require(c == 0 || c in K.names) { str(S.layout_bad_key, c) }
    return Key(c, t, k.optString("label", t).take(32), num(k, "w", 1.0, 0.25, 10.0), k.optString("hint").take(8), list(k.optJSONArray("more")), list(k.optJSONArray("flick")), k.optBoolean("dup"), k.optBoolean("stretch"), k.optInt("rows", 1).coerceIn(1, 4)) }

/** Keys from [split] on belong to the right half. When split, a [tuck]ed row begins a little further in, however many keys it has. */
class Row(val keys: List<Key>, val split: Int = -1, val h: Float = 1f, val tuck: Boolean = false)

/** Part of a pad on a split keyboard. [at] and [w] count key widths of the split letter keyboard, so that keys can line up with it. */
class Block(val rows: List<Row>, val units: Float, val at: Float, val w: Float, /** Also takes most of the empty margin beside it. */ val bleed: Boolean = false)

class Layout(val id: String, val name: String, val kind: Kind, val rows: List<Row>, val units: Float = 10f, val custom: Boolean = false,
    /** What the left and the right thumb get when split; without it both get everything. */
    val halves: Pair<List<Block>, List<Block>>? = null) {
    /** What to call it: those that came with the app go by the language of the system. */
    val title get() = when (id) { "zh_qwerty" -> str(S.layout_zh_qwerty); "zh_t9" -> str(S.layout_zh_t9); "en_qwerty" -> str(S.layout_en_qwerty); "ja_romaji" -> str(S.layout_ja_romaji); "ja_kana" -> str(S.layout_ja_kana); "zh_zhuyin" -> str(S.zhuyin); else -> name }
    enum class Kind { QWERTY, T9, KANA, SYMBOL, NUMBER, ZHUYIN }
    /** The comma or the full stop beside the space bar. The same character among the symbols is one of many. */
    fun mark(k: Key) = k.code == K.TEXT && k.text.length == 1 && k.text[0] in "，。、,." && (kind == Kind.QWERTY || kind == Kind.ZHUYIN || kind == Kind.SYMBOL && rows.last().keys.any { it.text == k.text })
    val heightUnits: Float get() { var s = 0f; for (r in rows) s += r.h; return s }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("kind", kind.name).put("units", units.toDouble()).put("rows", JSONArray().also { a ->
        for (r in rows) a.put(json(r))
    }).also { j -> halves?.let { h -> j.put("halves", JSONArray(h.toList().map { b -> JSONArray(b.map { JSONObject().put("units", it.units.toDouble()).put("at", it.at.toDouble()).put("w", it.w.toDouble()).put("bleed", it.bleed).put("rows", JSONArray(it.rows.map(::json))) }) })) } }
    private fun json(r: Row) = JSONObject().put("split", r.split).put("h", r.h.toDouble()).also { j -> if (r.tuck) j.put("tuck", true) }.put("keys", JSONArray(r.keys.map { it.toJson() }))

    companion object {
        /** Throws on anything that could make the keyboard unusable: a bad import must not lock the user out. */
        fun fromJson(j: JSONObject): Layout {
            fun rows(rs: JSONArray): List<Row> { require(rs.length() in 1..8) { str(S.layout_bad_rows) }; return List(rs.length()) { i ->
                val r = rs.getJSONObject(i); val ks = r.getJSONArray("keys"); require(ks.length() in 1..20) { str(S.layout_bad_keys) }
                val keys = List(ks.length()) { n -> keyFromJson(ks.getJSONObject(n)) }
                Row(keys, r.optInt("split", -1).coerceIn(-1, keys.size), num(r, "h", 1.0, 0.4, 2.0), r.optBoolean("tuck"))
            } }
            val rows = rows(j.getJSONArray("rows"))
            val halves = j.optJSONArray("halves")?.takeIf { it.length() == 2 }?.let { h -> List(2) { i -> val b = h.getJSONArray(i); require(b.length() in 1..4) { str(S.layout_bad_rows) }; List(b.length()) { n -> val o = b.getJSONObject(n); Block(rows(o.getJSONArray("rows")), num(o, "units", 5.0, .5, 20.0), num(o, "at", 0.0, 0.0, 5.0), num(o, "w", 5.0, .3, 5.0), o.optBoolean("bleed")) } }.let { it[0] to it[1] } }
            val all = rows.flatMap { it.keys }; require((all + listOfNotNull(halves?.first, halves?.second).flatMap { h -> h.flatMap { b -> b.rows.flatMap { it.keys } } }).none { it.wide }) { str(S.layout_bad_key, K.PAD_NUM) }; require(all.any { it.code == K.DEL } && all.any { it.code == K.ENTER } && all.any { it.code == K.LANG || it.code == K.SYM || it.code == K.ABC || it.code == K.SETTINGS }) { str(S.layout_bad_missing) }
            return Layout(j.getString("id").take(64), j.optString("name", str(S.layout_custom)).take(40), Kind.valueOf(j.optString("kind", "QWERTY")), rows, num(j, "units", 10.0, 3.0, 20.0), true, halves)
        }
    }
}
