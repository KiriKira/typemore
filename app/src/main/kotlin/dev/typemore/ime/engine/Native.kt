package dev.typemore.ime.engine

import java.nio.ByteBuffer

/** Rust engine. `create` and everything that takes its result must run on one thread. */
internal object Native {
    init { System.loadLibrary("typemore") }
    /** Decompresses [xz] into the file [path], which must exist, from byte [at] on. Returns the bytes written, or -1. Any thread. */
    @JvmStatic external fun unpack(xz: ByteBuffer, path: String, at: Long): Long
    @JvmStatic external fun create(dir: String, buffer: ByteBuffer): Long
    @JvmStatic external fun load(h: Long, lang: Int, path: String): Boolean
    @JvmStatic external fun prefetch(h: Long, lang: Int)
    /** [scheme] is for simplified, [hant] for traditional Chinese. */
    @JvmStatic external fun config(h: Long, scheme: Int, hant: Int, fuzzy: Int, flags: Int, tzMinutes: Int)
    @JvmStatic external fun lang(h: Long, lang: Int)
    @JvmStatic external fun keys(h: Long, xy: FloatArray, high: Float)
    @JvmStatic external fun key(h: Long, c: Int, near: Long): Boolean
    @JvmStatic external fun glide(h: Long, xy: FloatArray, /** When each point was reached, in ms, if that is known. */ ms: IntArray?, n: Int, caps: Boolean): Boolean
    /** How the user slides with this keyboard, and then with others, see [dev.typemore.ime.ui.TouchModel.lean]. */
    @JvmStatic external fun habit(h: Long, v: FloatArray)
    /** What the strokes of words that were chosen showed of it since the last call: [dev.typemore.ime.ui.TouchModel.MOVES] numbers, then letter, right, down, and so on. */
    @JvmStatic external fun traced(h: Long): FloatArray?
    /** Since the last call: how often each of the nine pairs of fuzzy pinyin mattered in what was chosen, how often the wrong sound was typed, and how many syllables there were. Null if there were none. */
    @JvmStatic external fun sounds(h: Long): IntArray?
    @JvmStatic external fun op(h: Long, op: Int, arg: Int): Boolean
    /** What candidate [i] can be divided into, one a line. */
    @JvmStatic external fun pieces(h: Long, i: Int): String
    @JvmStatic external fun result(h: Long, from: Int, max: Int): Int
    @JvmStatic external fun context(h: Long, word: String?)
    @JvmStatic external fun reverted(h: Long, word: String)
    @JvmStatic external fun destroy(h: Long)
    /** Word lists. These only touch files: any thread. [dicts] are the paths of zh, moe, ja, en, hant and jp, one a line. */
    @JvmStatic external fun importBook(dir: String, dicts: String, file: String, name: String): String
    @JvmStatic external fun prepareBooks(dir: String, dicts: String)
    @JvmStatic external fun books(dir: String): String
    /** What was learned, as it was last saved, see the engine. */
    @JvmStatic external fun learned(dir: String, query: String, max: Int): String
    /** Only while nobody has the files open, see [dev.typemore.ime.ime.TypemoreService.instead]. */
    @JvmStatic external fun relearn(dir: String, kind: String, words: String, how: Int): String
    /** For what somebody suggests to add, see the engine. */
    @JvmStatic external fun checkWords(dicts: String, rows: String): String
    /** The same for something Japanese: how it is written, its Chinese names, its Latin letters. */
    @JvmStatic external fun checkNames(dicts: String, rows: String): String
    @JvmStatic external fun makeBook(dir: String, dicts: String, format: String, title: String, words: String): String
    @JvmStatic external fun shipped(dicts: String, words: String): String
    @JvmStatic external fun teach(dir: String, words: String): Boolean
    @JvmStatic external fun exportBook(dir: String, from: String, format: Int, file: String): Int
}
