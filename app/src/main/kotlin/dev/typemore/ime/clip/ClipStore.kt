package dev.typemore.ime.clip

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.OpenableColumns
import android.text.Html
import android.text.Spanned
import android.webkit.MimeTypeMap
import dev.typemore.ime.Prefs
import java.io.File
import java.security.MessageDigest

class Clip(@JvmField val id: Long, @JvmField val text: String, @JvmField val html: String?, @JvmField val file: String?, @JvmField val mime: String?, @JvmField val time: Long, @JvmField val pinned: Boolean, @JvmField val w: Int, @JvmField val h: Int) {
    val image get() = file != null
    fun uri(): Uri = Uri.parse("content://${ClipStore.AUTHORITY}/$file")
}

/** Clipboard history that survives reboots. Text and rich text live in SQLite, pictures as files next to it. */
class ClipStore private constructor(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "clips").apply { mkdirs() }
    private val db = object : SQLiteOpenHelper(ctx, "clips.db", null, 1) {
        override fun onCreate(d: SQLiteDatabase) { d.execSQL("CREATE TABLE clip(id INTEGER PRIMARY KEY, text TEXT NOT NULL, html TEXT, file TEXT, mime TEXT, time INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, w INTEGER NOT NULL DEFAULT 0, h INTEGER NOT NULL DEFAULT 0, hash TEXT NOT NULL UNIQUE)"); d.execSQL("CREATE INDEX clip_order ON clip(pinned DESC, time DESC)") }
        override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {}
    }.apply { setWriteAheadLoggingEnabled(true) }
    private val thread = HandlerThread("clips", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }; private val io = Handler(thread.looper); private val ui = Handler(Looper.getMainLooper())
    private val manager = ctx.getSystemService(ClipboardManager::class.java)
    /** UI thread. Called with the newest entry whenever something was copied. */
    var onCopied: ((Clip) -> Unit)? = null
    var onChanged: (() -> Unit)? = null

    private val listener = ClipboardManager.OnPrimaryClipChangedListener { if (Prefs.clip) capture() }
    fun listen() { manager.addPrimaryClipChangedListener(listener) }
    fun unlisten() { manager.removePrimaryClipChangedListener(listener) }

    fun capture() {
        val c = runCatching { manager.primaryClip }.getOrNull() ?: return; val d = c.description
        if (!Prefs.clipSensitive && d?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true) return
        if (c.itemCount == 0 || d?.label == OWN) return
        io.post { val got = (0 until minOf(c.itemCount, 20)).mapNotNull { runCatching { store(c, it) }.getOrNull() }; expire(); if (got.isNotEmpty()) ui.post { onCopied?.invoke(got.last()); onChanged?.invoke() } }
    }
    internal fun store(c: ClipData, i: Int): Clip? {
        val it = c.getItemAt(i); val uri = it.uri
        if (uri != null && it.text.isNullOrEmpty()) {
            val mime = ctx.contentResolver.getType(uri) ?: c.description.let { d -> (0 until d.mimeTypeCount).map(d::getMimeType).firstOrNull { m -> m.startsWith("image/") } }
            if (mime != null && mime.startsWith("image/")) return if (Prefs.clipImages) image(uri, mime) else null
        }
        val t = it.text ?: it.coerceToText(ctx) ?: return null; if (t.isBlank()) return null
        val html = it.htmlText ?: (t as? Spanned)?.takeIf { s -> s.getSpans(0, s.length, Any::class.java).any { x -> x is android.text.style.CharacterStyle } }?.let { s -> Html.toHtml(s, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE) }
        return put(t.toString().take(MAX_TEXT), html?.takeIf { h -> h.length < MAX_TEXT * 2 }, null, null, 0, 0, sha(("t" + t + "\u0000" + (html ?: "")).toByteArray()))
    }
    private fun image(uri: Uri, mime: String): Clip? {
        val tmp = File.createTempFile("new", null, dir); val md = MessageDigest.getInstance("SHA-256")
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { s -> tmp.outputStream().use { o -> val b = ByteArray(65536); var total = 0L; while (true) { val n = s.read(b); if (n < 0) break; total += n; if (total > MAX_IMAGE) return null; md.update(b, 0, n); o.write(b, 0, n) } } }
            val h = md.digest().joinToString("") { "%02x".format(it) }; val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(tmp.path, o); if (o.outWidth <= 0) return null
            val name = h.take(24) + "." + (MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "img"); tmp.renameTo(File(dir, name)); return put("", null, name, mime, o.outWidth, o.outHeight, h)
        } finally { tmp.delete() }
    }
    private fun put(text: String, html: String?, file: String?, mime: String?, w: Int, h: Int, hash: String): Clip {
        val d = db.writableDatabase; val now = System.currentTimeMillis()
        d.query("clip", COLS, "hash=?", arrayOf(hash), null, null, null).use { if (it.moveToFirst()) { val x = read(it); d.update("clip", ContentValues().apply { put("time", now) }, "id=?", arrayOf(x.id.toString())); return Clip(x.id, x.text, x.html, x.file, x.mime, now, x.pinned, x.w, x.h) } }
        val id = d.insertOrThrow("clip", null, ContentValues().apply { put("text", text); put("html", html); put("file", file); put("mime", mime); put("time", now); put("w", w); put("h", h); put("hash", hash) })
        return Clip(id, text, html, file, mime, now, false, w, h)
    }
    private fun read(c: Cursor) = Clip(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getInt(6) != 0, c.getInt(7), c.getInt(8))
    private fun expire() { val days = Prefs.clipDays; if (days > 0) remove("pinned=0 AND time<?", arrayOf((System.currentTimeMillis() - days * 86_400_000L).toString())) }
    private fun remove(where: String, args: Array<String>) { val d = db.writableDatabase; d.query("clip", arrayOf("file"), "$where AND file IS NOT NULL", args, null, null, null).use { while (it.moveToNext()) File(dir, it.getString(0)).delete() }; d.delete("clip", where, args) }

    /** Long texts are cut for display; [full] has everything. */
    fun list(query: String, done: (List<Clip>) -> Unit) { io.post { val out = ArrayList<Clip>(); val cols = COLS.copyOf().also { it[1] = "substr(text,1,400)"; it[2] = "CASE WHEN html IS NULL THEN NULL ELSE '' END" }
        db.readableDatabase.query("clip", cols, if (query.isEmpty()) null else "text LIKE ? ESCAPE '\\'", if (query.isEmpty()) null else arrayOf("%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"), null, null, "pinned DESC, time DESC", "2000").use { while (it.moveToNext()) out += read(it) }; ui.post { done(out) } } }
    fun full(id: Long, done: (Clip) -> Unit) { io.post { db.readableDatabase.query("clip", COLS, "id=?", arrayOf(id.toString()), null, null, null).use { if (it.moveToFirst()) { val c = read(it); ui.post { done(c) } } } } }
    fun pin(id: Long, on: Boolean) = change { db.writableDatabase.update("clip", ContentValues().apply { put("pinned", if (on) 1 else 0) }, "id=?", arrayOf(id.toString())) }
    fun delete(id: Long) = change { remove("id=?", arrayOf(id.toString())) }
    fun clearUnpinned() = change { remove("pinned=0", emptyArray()) }
    private fun change(f: () -> Unit) { io.post { f(); ui.post { onChanged?.invoke() } } }

    /** Put an entry back on the system clipboard without recording it again. */
    fun toSystem(c: Clip) {
        manager.setPrimaryClip(if (c.image) ClipData(ClipDescription(OWN, arrayOf(c.mime ?: "image/*")), ClipData.Item(c.uri())) else if (c.html != null) ClipData.newHtmlText(OWN, c.text, c.html) else ClipData.newPlainText(OWN, c.text)) }
    fun copyText(s: String) = manager.setPrimaryClip(ClipData.newPlainText("text", s))
    fun thumb(c: Clip, px: Int, done: (Bitmap?) -> Unit) { io.post { val f = File(dir, c.file!!).path; var s = 1; while (c.w / (s * 2) >= px && c.h / (s * 2) >= px / 2) s *= 2; val b = runCatching { BitmapFactory.decodeFile(f, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.RGB_565 }) }.getOrNull(); ui.post { done(b) } } }

    companion object {
        const val AUTHORITY = "dev.typemore.ime.clips"; private const val OWN = "typemore-clip"; private const val MAX_TEXT = 500_000; private const val MAX_IMAGE = 40L shl 20
        private val COLS = arrayOf("id", "text", "html", "file", "mime", "time", "pinned", "w", "h")
        private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        @Volatile private var it: ClipStore? = null
        fun get(c: Context) = it ?: synchronized(this) { it ?: ClipStore(c.applicationContext).also { s -> it = s } }
    }
}

/** Hands a picture to the one app it is pasted into. Not exported: access is granted per URI. */
class ClipProvider : ContentProvider() {
    override fun onCreate() = true
    private fun file(u: Uri): File { val n = u.lastPathSegment ?: ""; require(NAME.matches(n)); return File(File(context!!.filesDir, "clips"), n) }
    override fun getType(u: Uri) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file(u).extension) ?: "image/*"
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor { require(mode == "r"); return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor { val f = file(u); val cols = p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE); return MatrixCursor(cols, 1).apply { addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } }) } }
    override fun insert(u: Uri, v: ContentValues?) = null; override fun delete(u: Uri, s: String?, a: Array<String>?) = 0; override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    companion object { private val NAME = Regex("[0-9a-f]{24}\\.[A-Za-z0-9]{1,8}") }
}
