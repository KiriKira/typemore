package dev.typemore.ime.engine

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import dev.typemore.ime.ime.TypemoreService
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import dev.typemore.ime.R.string as S
import dev.typemore.ime.R
import dev.typemore.ime.count
import dev.typemore.ime.listed
import dev.typemore.ime.str

/** Word lists the user imported. Work happens on a thread of its own and goes on when the settings are closed. */
object Books {
    class Book(line: String) {
        private val f = line.split('\t'); private fun n(i: Int) = f.getOrNull(i)?.toIntOrNull() ?: 0
        val id = f[0]; val format = f.getOrElse(1) { "" }.let { n -> NAMES[n]?.let { str(it) } ?: n }; val title = f.getOrElse(2) { "" }
        val words = n(3) + n(4) + n(5) + n(10); val known = n(6); val learned = n(7); val bad = n(8); val cut = n(9) == 1
    }
    /** What the engine calls the formats it reads. */
    private val NAMES = mapOf("苹果文本替换" to S.book_plist, "微软输入法扩展词典" to S.book_dctx, "Rime 用户词典" to S.book_rime_user, "Rime 词典" to S.book_rime, "Gboard 个人词典" to S.book_gboard, "微软日文输入法词典" to S.book_msime, "ATOK 单词列表" to S.book_atok, "搜狗拼音文本" to S.book_sogou_text,
        "词表文本" to S.book_text, "SKK 辞書" to S.book_skk, "文乃个人词" to S.books_file_own, "搜狗细胞词库" to S.book_scel, "百度分类词库" to S.book_bdict, "QQ 拼音分类词库" to S.book_qcel, "微软自定义短语" to S.book_ms_phrases, "微软拼音自学习词库" to S.book_ms_learned, "AI 词本" to S.page_tune, "日文写法词库" to S.book_japan)
    /** In the order of the engine's list. */
    class Format(private val label: Int, val ext: String, val mime: String, val zh: Boolean, val ja: Boolean) { val title get() = str(label) }
    val formats = listOf(
        Format(S.format_rime, "dict.yaml", "application/octet-stream", true, false), Format(S.format_sogou, "txt", "text/plain", true, false), Format(S.format_qq, "txt", "text/plain", true, false), Format(S.format_baidu, "txt", "text/plain", true, false),
        Format(S.format_fcitx, "txt", "text/plain", true, false), Format(S.format_gboard, "zip", "application/zip", true, true), Format(S.format_mozc, "txt", "text/plain", false, true), Format(S.format_msime, "txt", "text/plain", false, true), Format(S.format_plain, "txt", "text/plain", true, true), Format(S.app_name, "txt", "text/plain", true, true), Format(S.book_japan, "txt", "text/plain", false, true))
    const val OWN = 9

    private val ui = Handler(Looper.getMainLooper()); private val work = Executors.newSingleThreadExecutor { Thread(it, "typemore-books") }
    /** What is being done right now, for the settings to show. */
    @Volatile var busy: String? = null; private set
    /** How the last job ended, until somebody has seen it. */
    var news: Pair<String, String>? = null; private set
    var watcher: (() -> Unit)? = null
    fun read() { news = null }

    fun list(c: Context): List<Book> = Native.books(c.filesDir.path).lines().filter { it.isNotEmpty() }.map { Book(it) }
    internal fun dicts(c: Context) = listOf("zh", "moe", "ja", "en", "hant", "jp").joinToString("\n") { if (Dicts.wanted(it)) Dicts.await(c, it)?.path ?: "" else "" }
    /** [f] says what to tell in the end, if anything. */
    internal fun job(what: String, f: () -> Pair<String, String>?) { busy = what; watcher?.invoke(); work.execute { val r = try { f() } catch (e: Exception) { str(S.books_failed) to (e.message ?: str(S.cannot_read)) }; ui.post { busy = null; if (r != null) news = r; watcher?.invoke() } } }

    fun import(ctx: Context, files: List<Uri>) { val c = ctx.applicationContext; job(str(S.books_importing)) {
        val d = dicts(c); val out = ArrayList<String>(); var got = false; var asked = false
        for (u in files) {
            val name = name(c, u); val tmp = File(c.cacheDir, "import"); val r = try { copy(c, u, tmp); Native.importBook(c.filesDir.path, d, tmp.path, name) } catch (_: Big) { "!big" } catch (_: Exception) { "!read" } finally { tmp.delete() }
            if (!r.startsWith("!")) got = true; if (r == "!unknown") asked = true; out += "$name\n${tell(r)}"
        }
        if (got) { Native.prepareBooks(c.filesDir.path, d); TypemoreService.booksChanged() }
        if (asked) out += str(S.books_locked)
        str(if (got) S.books_import_done else S.books_import_none) to out.joinToString("\n\n")
    } }
    private fun tell(r: String): String = when (r.substringBefore('\t')) {
        "!big" -> str(S.books_big); "!unknown" -> str(S.books_unknown); "!empty" -> str(S.books_empty); "!io" -> str(S.books_io); "!read" -> str(S.books_read)
        "!refers" -> str(S.books_refers, r.split('\t').drop(1).let { l -> val some = l.take(8).listed(); if (l.size > 8) str(S.books_and_more, some, l.size) else some })
        else -> Book(r).run { var got = ""
            if (words > 0) { got = count(R.plurals.n_words, words); if (known == words) got = str(S.books_got_all_known, got) else if (known > 0) got = str(S.books_got_known, got, known); if (learned > 0) got = str(S.books_learned_too, got, learned) } else if (learned > 0) got = str(S.books_learned, learned)
            listOfNotNull(if (got.isEmpty()) format else str(S.books_got, format, got), if (bad > 0) str(S.books_bad, bad) else null, if (cut) str(S.books_cut) else null).joinToString("\n") }
    }
    fun delete(ctx: Context, b: Book) { val c = ctx.applicationContext; job(str(S.books_deleting)) { File(c.filesDir, "books/${b.id}.book").delete(); Native.prepareBooks(c.filesDir.path, dicts(c)); TypemoreService.booksChanged(); null } }
    /** [from]: a book, "" for what the keyboard has learned, "*" for that and all books. */
    fun export(ctx: Context, from: String, format: Int, to: Uri) { val c = ctx.applicationContext; job(str(S.books_exporting)) {
        val wait = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { wait.countDown() }; wait.await(10, java.util.concurrent.TimeUnit.SECONDS)
        val tmp = File(c.cacheDir, "export"); try { val n = Native.exportBook(c.filesDir.path, from, format, tmp.path); if (n < 0) throw IOException(str(S.cannot_write))
            // The system has made the file already, before anybody knew.
            if (n == 0) { runCatching { android.provider.DocumentsContract.deleteDocument(c.contentResolver, to) }; return@job str(S.books_export_none) to str(S.books_export_none_msg, formats[format].title) }
            (c.contentResolver.openOutputStream(to, "wt") ?: throw IOException(str(S.cannot_write))).use { o -> tmp.inputStream().use { it.copyTo(o) } }
            str(S.books_export_done) to count(R.plurals.n_words, n) } finally { tmp.delete() }
    } }

    /** After the files were exchanged. */
    internal fun prepare(c: Context) = Native.prepareBooks(c.filesDir.path, dicts(c))
    private class Big : IOException()
    private fun copy(c: Context, u: Uri, to: File) { (c.contentResolver.openInputStream(u) ?: throw IOException()).use { i -> to.outputStream().use { o -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = i.read(b); if (k < 0) break; n += k; if (n > 128L shl 20) throw Big(); o.write(b, 0, k) } } } }
    private fun name(c: Context, u: Uri): String = runCatching { c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/') ?: str(S.book_named)
}
