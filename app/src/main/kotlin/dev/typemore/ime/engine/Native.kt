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
    @JvmStatic external fun config(h: Long, scheme: Int, fuzzy: Int, flags: Int, tzMinutes: Int)
    @JvmStatic external fun lang(h: Long, lang: Int)
    @JvmStatic external fun keys(h: Long, xy: FloatArray)
    @JvmStatic external fun key(h: Long, c: Int, near: Long): Boolean
    @JvmStatic external fun glide(h: Long, xy: FloatArray, n: Int, caps: Boolean): Boolean
    @JvmStatic external fun op(h: Long, op: Int, arg: Int): Boolean
    @JvmStatic external fun result(h: Long, from: Int, max: Int): Int
    @JvmStatic external fun context(h: Long, word: String?)
    @JvmStatic external fun reverted(h: Long, word: String)
    @JvmStatic external fun destroy(h: Long)
}
