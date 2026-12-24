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

class Clip(@JvmField val id: Long, @JvmField val text: String, @JvmField val html: String?, @JvmField val file: String?, @JvmField val mime: String?, @JvmField val time: Long, @JvmField val pinned: Boolean, @JvmField val w: Int, @JvmField val h: Int, @JvmField val secret: Boolean = false) {
    val image get() = file != null
    /** Goes by itself after a few minutes. */
    val brief get() = secret || image && !pinned
    /** Of a picture [text] says what it is, unless that is not known. */
    val name get() = text.ifEmpty { "图片" }
    fun uri(): Uri = Uri.parse("content://${ClipStore.AUTHORITY}/$file")
}

/**
 * Clipboard history that survives reboots. Text and rich text live in SQLite, pictures as files next to it.
 * What an app marked as sensitive, a password mostly, stays in memory and is never written anywhere.
 */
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
    private val shots = Shots(ctx, io) { u, m -> new { listOfNotNull(image(u, m, SHOT)) } }; private var listening = false
    fun listen() { listening = true; manager.addPrimaryClipChangedListener(listener); io.post { tidy(); expire() }; watch() }
    fun unlisten() { listening = false; manager.removePrimaryClipChangedListener(listener); watch() }
    /** Settings or permissions may have changed. */
    fun watch() { shots.set(listening && Prefs.clip && Prefs.clipImages && Prefs.clipShots); io.post { expire() } }

    /** Whatever was copied while nobody listened, as long as that was only just now. */
    fun catchUp() { if (!Prefs.clip) return; io.post { val t = runCatching { manager.primaryClipDescription?.timestamp }.getOrNull() ?: return@post; if (t > Prefs.clipSeen && now() - t in 0..FRESH) capture() } }
    fun capture() {
        val c = runCatching { manager.primaryClip }.getOrNull() ?: return; val d = c.description; val at = d?.timestamp ?: 0L; if (d != null) Prefs.clipSeen = at; held = null
        if (c.itemCount == 0 || d?.label == OWN) return
        if (d?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true) { val t = c.getItemAt(0).text?.toString(); if (Prefs.clipSensitive && !t.isNullOrBlank()) new { listOf(secret(t.take(MAX_TEXT))) }; return }
        new { (0 until minOf(c.itemCount, 20)).mapNotNull { runCatching { store(c, it) }.getOrNull() }.also { l -> if (c.itemCount == 1 && at > 0) held = l.firstOrNull()?.let { it.id to at } } }
    }
    private fun new(f: () -> List<Clip>) { io.post { val got = runCatching(f).getOrDefault(emptyList()); expire(); if (got.isNotEmpty()) ui.post { onCopied?.invoke(got.last()); onChanged?.invoke() } } }
    /** Several within one millisecond still have an order. */
    private var last = 0L
    private fun stamp(): Long { val n = now(); last = if (last - n in 0..999) last + 1 else n; return last }
    /** Latest first. Their ids are negative. */
    private val secrets = ArrayList<Clip>(); private var secretId = 0L
    private fun secret(t: String): Clip { secrets.removeAll { it.text == t }; return Clip(--secretId, t, null, null, null, stamp(), false, 0, 0, true).also { secrets.add(0, it) } }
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
    private fun image(uri: Uri, mime: String, what: String = ""): Clip? {
        val tmp = File.createTempFile("new", null, dir); val md = MessageDigest.getInstance("SHA-256")
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { s -> tmp.outputStream().use { o -> val b = ByteArray(65536); var total = 0L; while (true) { val n = s.read(b); if (n < 0) break; total += n; if (total > MAX_IMAGE) return null; md.update(b, 0, n); o.write(b, 0, n) } } }
            val h = md.digest().joinToString("") { "%02x".format(it) }; val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(tmp.path, o); if (o.outWidth <= 0) return null
            val name = h.take(24) + "." + (MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "img"); tmp.renameTo(File(dir, name)); return put(what, null, name, mime, o.outWidth, o.outHeight, h)
        } finally { tmp.delete() }
    }
    private fun put(text: String, html: String?, file: String?, mime: String?, w: Int, h: Int, hash: String): Clip {
        val d = db.writableDatabase; val now = stamp()
        d.query("clip", COLS, "hash=?", arrayOf(hash), null, null, null).use { if (it.moveToFirst()) { val x = read(it); d.update("clip", ContentValues().apply { put("time", now) }, "id=?", arrayOf(x.id.toString())); return Clip(x.id, x.text, x.html, x.file, x.mime, now, x.pinned, x.w, x.h) } }
        val id = d.insertOrThrow("clip", null, ContentValues().apply { put("text", text); put("html", html); put("file", file); put("mime", mime); put("time", now); put("w", w); put("h", h); put("hash", hash) })
        return Clip(id, text, html, file, mime, now, false, w, h)
    }
    private fun read(c: Cursor) = Clip(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getInt(6) != 0, c.getInt(7), c.getInt(8))
    private val sweep = Runnable { expire(); ui.post { onChanged?.invoke() } }
    /** Removes what has had its time, and comes back when the next one has. */
    private fun expire() {
        val now = now(); val days = Prefs.clipDays; val brief = Prefs.clipBrief * 60_000L; secrets.removeAll { it.time <= now - brief }
        remove("$PICTURE AND time<=?", arrayOf((now - brief).toString())); if (days > 0) remove("pinned=0 AND file IS NULL AND time<?", arrayOf((now - days * 86_400_000L).toString()))
        val first = db.readableDatabase.query("clip", arrayOf("MIN(time)"), PICTURE, null, null, null, null).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
        val next = listOfNotNull(first, secrets.minOfOrNull { it.time }).minOrNull(); io.removeCallbacks(sweep); if (next != null) io.postDelayed(sweep, (next + brief - now).coerceIn(50, brief))
    }
    private fun remove(where: String, args: Array<String>) { val d = db.writableDatabase; d.query("clip", arrayOf("file"), "$where AND file IS NOT NULL", args, null, null, null).use { while (it.moveToNext()) drop(it.getString(0)) }; d.delete("clip", where, args) }
    /** Pictures an app was given, which may still be reading them: they are out of the history at once, but the file goes a little later. */
    private val given = HashMap<String, Long>()
    fun given(c: Clip) { val f = c.file ?: return; io.post { given[f] = now() } }
    private fun drop(f: String) { val wait = (given.remove(f) ?: 0L) + GIVEN - now(); if (wait <= 0) File(dir, f).delete() else io.postDelayed({ if (!db.readableDatabase.query("clip", arrayOf("id"), "file=?", arrayOf(f), null, null, null).use { it.moveToFirst() }) File(dir, f).delete() }, wait) }
    /** Files without an entry: the app ended before their time came, or in the middle of a copy. */
    private fun tidy() { val known = HashSet<String>(); db.readableDatabase.query("clip", arrayOf("file"), "file IS NOT NULL", null, null, null, null).use { while (it.moveToNext()) known += it.getString(0) }; dir.listFiles()?.forEach { if (it.name !in known) it.delete() } }

    /** Long texts are cut for display; [full] has everything. */
    fun list(query: String, done: (List<Clip>) -> Unit) { io.post { expire(); val out = ArrayList<Clip>(); val cols = COLS.copyOf().also { it[1] = "substr(text,1,400)"; it[2] = "CASE WHEN html IS NULL THEN NULL ELSE '' END" }
        db.readableDatabase.query("clip", cols, if (query.isEmpty()) null else "text LIKE ? ESCAPE '\\'", if (query.isEmpty()) null else arrayOf("%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"), null, null, "pinned DESC, time DESC", "2000").use { while (it.moveToNext()) out += read(it) }
        // Without what they say: nothing that only shows the history has any use for it.
        if (query.isEmpty()) for (s in secrets) { val i = out.indexOfFirst { !it.pinned && it.time < s.time }; out.add(if (i < 0) out.size else i, Clip(s.id, "", null, null, null, s.time, false, 0, 0, true)) }
        ui.post { done(out) } } }
    fun full(id: Long, done: (Clip) -> Unit) { io.post { if (id < 0) { val s = secrets.find { it.id == id }; if (s != null) ui.post { done(s) }; return@post }; db.readableDatabase.query("clip", COLS, "id=?", arrayOf(id.toString()), null, null, null).use { if (it.moveToFirst()) { val c = read(it); ui.post { done(c) } } } } }
    fun has(id: Long, done: (Boolean) -> Unit) { io.post { val r = if (id < 0) secrets.any { it.id == id } else db.readableDatabase.query("clip", arrayOf("id"), "id=?", arrayOf(id.toString()), null, null, null).use { it.moveToFirst() }; ui.post { done(r) } } }
    /** Not for secrets: they are not to be kept. An unpinned picture starts its few minutes anew. */
    fun pin(id: Long, on: Boolean) = change { db.writableDatabase.update("clip", ContentValues().apply { put("pinned", if (on) 1 else 0); if (!on) put("time", now()) }, "id=?", arrayOf(id.toString())); expire() }
    fun delete(id: Long) = change { secrets.removeAll { it.id == id }; remove("id=?", arrayOf(id.toString())) }
    fun clearUnpinned() = change { secrets.clear(); remove("pinned=0", emptyArray()) }
    private fun change(f: () -> Unit) { io.post { f(); ui.post { onChanged?.invoke() } } }

    /** The entry that the system clipboard has as its app copied it, and since when. */
    @Volatile private var held: Pair<Long, Long>? = null
    private fun holds(c: Clip) = held.let { it != null && it.first == c.id && it.second == runCatching { manager.primaryClipDescription?.timestamp }.getOrNull() }
    /** Put an entry back on the system clipboard without recording it again. Text that is still there stays as it is: its app may have said more about it than is kept here. */
    fun toSystem(c: Clip) {
        if (!c.image && holds(c)) return
        manager.setPrimaryClip(if (c.image) ClipData(ClipDescription(OWN, arrayOf(c.mime ?: "image/*")), ClipData.Item(c.uri())) else if (c.html != null) ClipData.newHtmlText(OWN, c.text, c.html) else ClipData.newPlainText(OWN, c.text)) }
    fun copyText(s: String) = manager.setPrimaryClip(ClipData.newPlainText("text", s))
    fun thumb(c: Clip, px: Int, done: (Bitmap?) -> Unit) { io.post { val f = File(dir, c.file!!).path; var s = 1; while (c.w / (s * 2) >= px && c.h / (s * 2) >= px / 2) s *= 2; val b = runCatching { BitmapFactory.decodeFile(f, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.RGB_565 }) }.getOrNull(); ui.post { done(b) } } }

    companion object {
        /** Tests move it. */
        internal var skew = 0L; fun now() = System.currentTimeMillis() + skew
        /** How long something counts as just copied. */
        const val FRESH = 5 * 60_000L; const val SHOT = "屏幕截图"; private const val GIVEN = 10 * 60_000L; private const val PICTURE = "pinned=0 AND file IS NOT NULL"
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
