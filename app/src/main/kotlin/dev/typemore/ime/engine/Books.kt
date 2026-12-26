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

/** Word lists the user imported. Work happens on a thread of its own and goes on when the settings are closed. */
object Books {
    class Book(line: String) {
        private val f = line.split('\t'); private fun n(i: Int) = f.getOrNull(i)?.toIntOrNull() ?: 0
        val id = f[0]; val format = f.getOrElse(1) { "" }; val title = f.getOrElse(2) { "" }
        val words = n(3) + n(4) + n(5); val known = n(6); val learned = n(7); val bad = n(8); val cut = n(9) == 1
    }
    /** In the order of the engine's list. */
    class Format(val title: String, val ext: String, val mime: String, val zh: Boolean, val ja: Boolean)
    val formats = listOf(
        Format("Rime（小狼毫、鼠须管、同文）", "dict.yaml", "application/octet-stream", true, false), Format("搜狗拼音", "txt", "text/plain", true, false), Format("QQ 拼音", "txt", "text/plain", true, false), Format("百度拼音", "txt", "text/plain", true, false),
        Format("Fcitx 5", "txt", "text/plain", true, false), Format("Gboard", "zip", "application/zip", true, true), Format("Google 日文输入法、Mozc", "txt", "text/plain", false, true), Format("微软日文输入法", "txt", "text/plain", false, true), Format("纯文字，一行一个词", "txt", "text/plain", true, true), Format("文乃输入法", "txt", "text/plain", true, true))
    const val OWN = 9

    private val ui = Handler(Looper.getMainLooper()); private val work = Executors.newSingleThreadExecutor { Thread(it, "typemore-books") }
    /** What is being done right now, for the settings to show. */
    @Volatile var busy: String? = null; private set
    /** How the last job ended, until somebody has seen it. */
    var news: Pair<String, String>? = null; private set
    var watcher: (() -> Unit)? = null
    fun read() { news = null }

    fun list(c: Context): List<Book> = Native.books(c.filesDir.path).lines().filter { it.isNotEmpty() }.map { Book(it) }
    private fun dicts(c: Context) = listOf("zh", "moe", "ja", "en", "hant").joinToString("\n") { if (Dicts.wanted(it)) Dicts.await(c, it)?.path ?: "" else "" }
    private fun job(what: String, f: () -> Pair<String, String>?) { busy = what; watcher?.invoke(); work.execute { val r = try { f() } catch (e: Exception) { "没有完成" to (e.message ?: "文件无法读取") }; ui.post { busy = null; if (r != null) news = r; watcher?.invoke() } } }

    fun import(ctx: Context, files: List<Uri>) { val c = ctx.applicationContext; job("正在导入…") {
        val d = dicts(c); val out = ArrayList<String>(); var got = false; var asked = false
        for (u in files) {
            val name = name(c, u); val tmp = File(c.cacheDir, "import"); val r = try { copy(c, u, tmp); Native.importBook(c.filesDir.path, d, tmp.path, name) } catch (_: Big) { "!big" } catch (_: Exception) { "!read" } finally { tmp.delete() }
            if (!r.startsWith("!")) got = true; if (r == "!unknown") asked = true; out += "$name\n${tell(r)}"
        }
        if (got) { Native.prepareBooks(c.filesDir.path, d); TypemoreService.booksChanged() }
        if (asked) out += "加密或专用的备份文件（例如搜狗的 .bin）无法读取，请在原来的输入法里导出为文本，再导入。"
        (if (got) "导入完成" else "没有导入") to out.joinToString("\n\n")
    } }
    private fun tell(r: String): String = when (r.substringBefore('\t')) {
        "!big" -> "文件超过 128 MB。"; "!unknown" -> "无法识别的格式。"; "!empty" -> "里面没有词。"; "!io" -> "无法保存，请检查存储空间。"; "!read" -> "文件无法读取。"
        "!refers" -> "这个词典只引用了其他文件：${r.split('\t').drop(1).let { l -> l.take(8).joinToString("、") + if (l.size > 8) "等 ${l.size} 个" else "" }}。请直接导入那些文件。"
        else -> Book(r).run { buildString {
            append(format); if (words > 0) { append("，$words 个词"); if (known > 0) append(if (known == words) "，自带词库里都有" else "，其中 $known 个自带词库里已有") }
            if (learned > 0) append(if (words > 0) "；另有 $learned 个常用词记入个人词" else "，$learned 个词和使用次数记入个人词"); append('。')
            if (bad > 0) append("$bad 行无法识别，已跳过。"); if (cut) append("词太多，只导入了前 100 万个。") } }
    }
    fun delete(ctx: Context, b: Book) { val c = ctx.applicationContext; job("正在删除…") { File(c.filesDir, "books/${b.id}.book").delete(); Native.prepareBooks(c.filesDir.path, dicts(c)); TypemoreService.booksChanged(); null } }
    /** [from]: a book, "" for what the keyboard has learned, "*" for that and all books. */
    fun export(ctx: Context, from: String, format: Int, to: Uri) { val c = ctx.applicationContext; job("正在导出…") {
        val wait = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { wait.countDown() }; wait.await(10, java.util.concurrent.TimeUnit.SECONDS)
        val tmp = File(c.cacheDir, "export"); try { val n = Native.exportBook(c.filesDir.path, from, format, tmp.path); if (n < 0) throw IOException("无法写入文件")
            // The system has made the file already, before anybody knew.
            if (n == 0) { runCatching { android.provider.DocumentsContract.deleteDocument(c.contentResolver, to) }; return@job "没有可导出的词" to "里面还没有适合“${formats[format].title}”的词。" }
            (c.contentResolver.openOutputStream(to, "wt") ?: throw IOException("无法写入文件")).use { o -> tmp.inputStream().use { it.copyTo(o) } }
            "导出完成" to "共 $n 个词。" } finally { tmp.delete() }
    } }

    private class Big : IOException()
    private fun copy(c: Context, u: Uri, to: File) { (c.contentResolver.openInputStream(u) ?: throw IOException()).use { i -> to.outputStream().use { o -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = i.read(b); if (k < 0) break; n += k; if (n > 128L shl 20) throw Big(); o.write(b, 0, k) } } } }
    private fun name(c: Context, u: Uri): String = runCatching { c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/') ?: "词库"
}
