package dev.typemore.ime.engine

import android.content.Context
import dev.typemore.ime.Lang
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TimeZone

/** Owns the native engine and decodes its result buffer. One thread only. */
class Engine(private val ctx: Context) {
    private val buf = ByteBuffer.allocateDirect(1 shl 17).order(ByteOrder.nativeOrder()); private val chars = buf.asCharBuffer(); private val tmp = CharArray(4096)
    private var h = 0L; private var loaded = 0; private var pos = 0
    var lang = -1; private set
    var composing = false; private set
    var willFix = false; private set
    var total = 0; private set
    var commit = ""; private set
    var preedit = ""; private set
    /** The syllables that were picked, and what the next one may be; [picked] is the last of the former. */ var side: Array<String> = NONE; private set
    var picked = -1; private set
    /** What is being composed, in pieces to point at: characters that were chosen, [chosen] pieces of them, then syllables. */ var line: Array<String> = NONE; private set
    var chosen = 0; private set
    /** How many pieces stand before the place where keys go, -1 at the end of them all; [anew]: the last of those is typed anew. */ var place = -1; private set
    var anew = false; private set
    var cands: Array<String> = NONE; private set

    private var centres: FloatArray? = null; private var high = 0f; private var lists = false
    fun open() { h = Native.create(ctx.filesDir.path, buf); centres?.let { Native.keys(h, it, high) }; lean?.let { Native.habit(h, it) }; if (lists) firsts(true) }
    fun has(l: Int) = loaded shr l and 1 == 1
    /** True when using [l] has to wait for its dictionary to be unpacked. */
    fun waits(l: Int) = !has(l) && Dicts.find(ctx, NAMES[l]) == null

    /** [soon]: read it ahead, it is about to be used all the time. */
    private fun ensure(l: Int, soon: Boolean = true) {
        if (has(l)) return
        if (l == Lang.ZH) read("moe", PACK) // optional, as is the next one
        if (Lang.han(l) && !has(JAPAN) && read("jp", JAPAN)) loaded = loaded or (1 shl JAPAN)
        if (read(NAMES[l], l)) { loaded = loaded or (1 shl l); if (soon) Native.prefetch(h, l); configure(learning) }
    }
    private fun read(name: String, l: Int) = Dicts.await(ctx, name)?.let { Native.load(h, l, it.path) } ?: false
    private var learning = true
    private var address = false
    /** The screen being typed on, which has an input scheme of its own. In force from the next [configure]. */ var posture = Posture.OUTER_PORT
    fun configure(learn: Boolean, email: Boolean = address) {
        learning = learn; address = email; val f = (if (Prefs.typos) 1 else 0) or (if (Prefs.emojiCands) 2 else 0) or (if (Prefs.mixEnglish) 4 else 0) or (if (learn && Prefs.learn) 8 else 0) or (if (Prefs.predict) 16 else 0) or (if (Prefs.autocorrect) 32 else 0) or (Prefs.japanese shl 6) or (if (email) 1 shl 8 else 0)
        Native.config(h, Prefs.scheme(Lang.ZH, posture), Prefs.scheme(Lang.HANT, posture), Prefs.fuzzy, f, TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000)
    }
    fun use(l: Int) { ensure(l); if (Lang.han(l) && Prefs.mixEnglish) ensure(Lang.EN); if (Lang.han(l) && Prefs.japanese > 0 && !waits(Lang.JA)) ensure(Lang.JA, false); if (l != lang) { lang = l; Native.lang(h, l) } }

    fun key(c: Int, near: Long) = Native.key(h, c, near)
    /** The centres of a to z in key units, [high]: how much higher than wide such a unit is. */
    fun keys(xy: FloatArray, high: Float) { centres = xy; this.high = high; Native.keys(h, xy, high) }
    fun glide(xy: FloatArray, ms: IntArray?, n: Int, caps: Boolean): Boolean { drew = true; return Native.glide(h, xy, ms, n, caps) }
    private var lean: FloatArray? = null; private var drew = false
    /** How the user slides, see [dev.typemore.ime.ui.TouchModel.lean]. The same array says the same. */
    fun habit(v: FloatArray) { if (v !== lean) { lean = v; Native.habit(h, v) } }
    /** Hears where the letters of strokes were drawn once their words are written. */ var traced: ((FloatArray) -> Unit)? = null
    /** Hears which sounds were mixed up in what was just written, see [Native.sounds]. */ var heard: ((IntArray) -> Unit)? = null
    fun backspace() = Native.op(h, 0, 0)
    fun select(i: Int) = Native.op(h, 1, i)
    /** The parts of candidate [i], mostly characters, or none if it cannot be divided; and the first [n] of them are right, the rest is still open. */
    fun pieces(i: Int): List<String> = Native.pieces(h, i).let { if (it.isEmpty()) emptyList() else it.split('\n') }
    fun keep(i: Int, n: Int) = Native.op(h, 17, i shl 8 or n)
    fun raw() = Native.op(h, 2, 0)
    fun reset() = Native.op(h, 3, 0)
    fun other() = Native.op(h, 4, 0)
    fun forget(i: Int) = Native.op(h, 5, i)
    fun modify() = Native.op(h, 6, 0)
    fun clearLearned() = Native.op(h, 7, 0)
    /** Everything learned is on disk once this returns. */
    fun save() = Native.op(h, 8, 0)
    /** The same while typing goes on. */
    fun saveSoon() = Native.op(h, 15, 0)
    fun syllable(i: Int) = Native.op(h, 9, i)
    /** Keys go to piece [i] of [line] from now on, or behind them all. */
    fun point(i: Int) = Native.op(h, 16, i)
    /** Whether [side] is wanted on keyboards with letters too. */
    fun firsts(on: Boolean) { lists = on; Native.op(h, 13, if (on) 1 else 0) }
    fun endStroke() = Native.op(h, 10, 0)
    /** Give dictionary pages back to the system while nobody types. */
    fun release() = Native.op(h, 11, 0)
    /** Word lists were imported or deleted. */
    fun booksChanged() = Native.op(h, 12, 0)
    /** [n] characters in front of the cursor were deleted by hand, spaces not counted. */
    fun erased(n: Int) = Native.op(h, 14, n)
    fun context(word: String?) = Native.context(h, word)
    fun reverted(word: String) = Native.reverted(h, word)
    fun close() { if (h != 0L) { save(); Native.destroy(h); h = 0; loaded = 0; lang = -1 } }

    fun read(from: Int, max: Int) {
        Native.result(h, from, max); pos = 0; val f = u(); composing = f and 1 != 0; willFix = f and 2 != 0; total = u(); commit = s(); preedit = s()
        if (drew && commit.isNotEmpty()) { drew = composing; Native.traced(h)?.let { traced?.invoke(it) } }
        if (commit.isNotEmpty() && Lang.han(lang)) Native.sounds(h)?.let { heard?.invoke(it) }
        val n = u(); picked = -1; side = if (n == 0) NONE else Array(n) { if (u() == 1) picked = it; s() }; val p = u(); place = if (p == 65535) -1 else p shr 1; anew = place >= 0 && p and 1 == 1; val m = u(); chosen = 0; line = if (m == 0) NONE else Array(m) { chosen += u(); s() }; val k = u(); cands = if (k == 0) NONE else Array(k) { s() }
    }
    private fun u() = chars.get(pos++).code
    private fun s(): String { val n = u(); if (n == 0) return ""; if (n > tmp.size) { val a = CharArray(n); for (i in 0 until n) a[i] = chars.get(pos + i); pos += n; return String(a) }; chars.position(pos); chars.get(tmp, 0, n); pos += n; return String(tmp, 0, n) }

    companion object { private const val PACK = 16; private const val JAPAN = 17; private val NAMES = arrayOf("zh", "en", "ja", "hant"); val NONE = emptyArray<String>() }
}
