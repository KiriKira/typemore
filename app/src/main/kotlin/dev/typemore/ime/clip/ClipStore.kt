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
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.OpenableColumns
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BulletSpan
import android.webkit.MimeTypeMap
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.appId
import dev.typemore.ime.str
import java.io.File
import java.security.MessageDigest

class Clip(@JvmField val id: Long, @JvmField val text: String, @JvmField val html: String?, @JvmField val file: String?, @JvmField val mime: String?, @JvmField val time: Long, @JvmField val pinned: Boolean, @JvmField val w: Int, @JvmField val h: Int, @JvmField val secret: Boolean = false, /** What was copied, if its links were changed. */ @JvmField val raw: String? = null) {
    val image get() = file != null
    /** Goes by itself after a few minutes. */
    val brief get() = secret || image && !pinned
    /** Of a picture [text] says what it is, unless that is not known. */
    val name get() = if (text == ClipStore.SHOT) str(S.clip_shot) else text.ifEmpty { str(S.clip_image) }
    fun uri(): Uri = Uri.parse("content://$appId.clips/$file")
    /**
     * What to paste. A few characters out of a list or a paragraph often bring all of that along, and would have bullets in front. So a part of a line keeps only how its characters look,
     * and is plain text if that is nothing special. A whole line stays what it was. Code stays code. A changed copy is no entry of the history and has no id.
     */
    fun piece(): Clip {
        val h = html ?: return this; if ('\n' in text.trim()) return this; val names = HashSet<String>(); var rest = false
        val s = TAG.replace(h) { m -> val n = m.groupValues[1].lowercase(); if (n.isEmpty() || n in BLOCKS) { names += n; "" } else { rest = true; m.value } }
        if (names.isEmpty() || whole(h, names)) return this
        return Clip(0, if ("li" in names) text.trim('\n', '\r') else text, if (rest) s.trim() else null, null, null, time, pinned, 0, 0, false, raw)
    }
    /**
     * Nobody says whether one line was copied completely. Chromium only puts a list around it then, though it always does so with a heading. Other apps may do it for a single character:
     * there it counts as complete if it ends as a sentence does.
     */
    private fun whole(html: String, names: Set<String>) = CHROMIUM in html && names.none { it.length == 2 && it[0] == 'h' && it[1].isDigit() } || text.trimEnd { it.isWhitespace() || it in CLOSING }.let { it.isNotEmpty() && it.last() in ENDING }
    /**
     * [html] as Android's own text fields show it. They would make this of it themselves, but with an empty line after every entry of a list, two at the end, and a bullet for every list around a list.
     * Null if there is none, or if it has code in it, of which they would only keep the words.
     */
    fun styled(): Spanned? {
        val h = html ?: return null; if (PRE.containsMatchIn(h)) return null
        val s = SpannableStringBuilder(Html.fromHtml(h, SEPARATORS)); trim(s); return s
    }
    internal companion object {
        const val SEPARATORS = Html.FROM_HTML_SEPARATOR_LINE_BREAK_LIST_ITEM or Html.FROM_HTML_SEPARATOR_LINE_BREAK_LIST
        /** Without empty lines around it, and with one bullet for each entry of a list. */
        fun trim(s: SpannableStringBuilder) {
            var b = s.length; while (b > 0 && s[b - 1] == '\n') b--; s.delete(b, s.length); var a = 0; while (a < s.length && s[a] == '\n') a++; s.delete(0, a)
            val at = HashSet<Int>(); for (x in s.getSpans(0, s.length, BulletSpan::class.java).sortedBy { s.getSpanEnd(it) }) if (!at.add(s.getSpanStart(x))) s.removeSpan(x)
        }
        /** A tag with its name, or a comment without one. */
        val TAG = Regex("<!--[\\s\\S]*?-->|</?([a-zA-Z!][a-zA-Z0-9-]*+)(?:[^>\"']++|\"[^\"]*+\"|'[^']*+')*+>")
        val BLOCKS = setOf("ul", "ol", "li", "dl", "dt", "dd", "p", "div", "blockquote", "h1", "h2", "h3", "h4", "h5", "h6", "br", "html", "head", "body", "meta", "!doctype")
        /** Among the styles that it writes into everything it copies. */
        const val CHROMIUM = "-webkit-text-stroke-width"
        const val ENDING = "。！？；：…｡.!?;:"; const val CLOSING = "”’」』】）》〉)]}\"'"
        val PRE = Regex("<pre[\\s>]", RegexOption.IGNORE_CASE)
    }
}

/**
 * Clipboard history that survives reboots. Text and rich text live in SQLite, pictures as files next to it.
 * What an app marked as sensitive, a password mostly, stays in memory and is never written anywhere.
 */
class ClipStore private constructor(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "clips").apply { mkdirs() }
    private val db = object : SQLiteOpenHelper(ctx, "clips.db", null, 2) {
        override fun onCreate(d: SQLiteDatabase) { d.execSQL("CREATE TABLE clip(id INTEGER PRIMARY KEY, text TEXT NOT NULL, html TEXT, file TEXT, mime TEXT, time INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, w INTEGER NOT NULL DEFAULT 0, h INTEGER NOT NULL DEFAULT 0, hash TEXT NOT NULL UNIQUE, raw TEXT)"); d.execSQL("CREATE INDEX clip_order ON clip(pinned DESC, time DESC)") }
        override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) { if (a < 2) d.execSQL("ALTER TABLE clip ADD COLUMN raw TEXT") }
    }.apply { setWriteAheadLoggingEnabled(true) }
    private val thread = HandlerThread("clips", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }; private val io = Handler(thread.looper); private val ui = Handler(Looper.getMainLooper())
    private val manager = ctx.getSystemService(ClipboardManager::class.java)
    /** UI thread. Called with the newest entry whenever something was copied. */
    var onCopied: ((Clip) -> Unit)? = null
    var onChanged: (() -> Unit)? = null
    /** UI thread. An entry says something else now: somebody answered where its short links lead. */
    var onEdited: ((Clip) -> Unit)? = null
    /** UI thread. An entry was rewritten by hand, most likely to be pasted next. */
    var onWritten: ((Clip) -> Unit)? = null

    private val listener = ClipboardManager.OnPrimaryClipChangedListener { if (Prefs.clip || Prefs.links) capture() }
    private val shots = Shots(ctx, io) { u, m -> new { listOfNotNull(image(u, m, SHOT)) } }; private var listening = false
    fun listen() { listening = true; manager.addPrimaryClipChangedListener(listener); io.post { tidy(); expire() }; watch() }
    fun unlisten() { listening = false; manager.removePrimaryClipChangedListener(listener); watch() }
    /** Settings or permissions may have changed. */
    fun watch() { shots.set(listening && Prefs.clip && Prefs.clipImages && Prefs.clipShots); io.post { expire() } }

    /** Whatever was copied while nobody listened, as long as that was only just now. */
    fun catchUp() { if (!Prefs.clip && !Prefs.links) return; io.post { val t = runCatching { manager.primaryClipDescription?.timestamp }.getOrNull() ?: return@post; if (t > Prefs.clipSeen && now() - t in 0..FRESH) capture() } }
    fun capture() {
        val c = runCatching { manager.primaryClip }.getOrNull() ?: return; val d = c.description; val at = d?.timestamp ?: 0L; if (d != null) Prefs.clipSeen = at; held = null
        if (c.itemCount == 0 || d?.label == OWN) return
        if (d?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true) { val t = c.getItemAt(0).text?.toString(); if (Prefs.clip && Prefs.clipSensitive && !t.isNullOrBlank()) new { listOf(secret(t.take(MAX_TEXT))) }; return }
        new { val f = runCatching { cleaned(c) }.getOrNull(); if (f != null && f.any) swap(c, f.clip); val got = if (!Prefs.clip) emptyList() else (0 until minOf(c.itemCount, 20)).map { i -> runCatching { store(f?.clip ?: c, i, f?.raw?.get(i)) }.getOrNull() }; if (c.itemCount == 1 && at > 0 && f?.any != true) held = got.firstOrNull()?.let { it.id to at }; if (f != null && f.short) later(c, f, got); got.filterNotNull() }
    }

    /** A copy with its links cleaned, what each changed text was before, and whether some links only the network knows. */
    private class Cleaned(val clip: ClipData, val raw: List<String?>, val any: Boolean, val short: Boolean)
    private fun cleaned(c: ClipData): Cleaned? {
        if (!Prefs.links) return null; var any = false; var short = false; val raw = ArrayList<String?>()
        val items = List(c.itemCount) { i -> val it = c.getItemAt(i); val t = it.text; val html = html(it); val a = Links.clean(t?.toString() ?: ""); val b = html?.let { h -> Links.clean(h, true) }
            if (a.short.isNotEmpty() || b != null && b.short.isNotEmpty()) short = true; val new = t != null && a.text != t.toString(); raw += if (new) t.toString().take(MAX_TEXT) else null
            if (!new && b?.text == html) it else { any = true; ClipData.Item(a.text, b?.text, it.intent, it.uri) } }
        if (!any) return Cleaned(c, raw, false, short)
        return Cleaned(ClipData(ClipDescription(OWN, c.description.let { d -> Array(d.mimeTypeCount) { d.getMimeType(it) } }), items[0]).apply { for (i in 1 until items.size) addItem(items[i]) }, raw, true, short)
    }
    private fun html(i: ClipData.Item): String? { val t = i.text; return i.htmlText ?: (t as? Spanned)?.takeIf { s -> s.getSpans(0, s.length, Any::class.java).any { x -> x is android.text.style.CharacterStyle } }?.let { s -> Html.toHtml(s, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE) } }
    /** For every other way to paste. Not if something else was copied in the meantime. */
    private fun swap(old: ClipData, new: ClipData) { runCatching { val n = manager.primaryClip; if (n != null && n.itemCount == old.itemCount && (0 until n.itemCount).all { n.getItemAt(it).text?.toString() == old.getItemAt(it).text?.toString() }) manager.setPrimaryClip(new) } }
    /** Short links are followed on a thread of their own, the history does not wait. The entries and the system's clipboard change once it is known where they lead. */
    private fun later(c: ClipData, was: Cleaned, got: List<Clip?>) = kotlin.concurrent.thread(name = "links") { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val all = (0 until c.itemCount).flatMap { i -> val it = c.getItemAt(i); listOfNotNull(it.text?.let { t -> t.toString() to false }, html(it)?.let { h -> h to true }) }
        if (runCatching { Links.settle(all) }.getOrDefault(false)) io.post { runCatching { val f = cleaned(c) ?: return@post; if (!f.any) return@post; held = null; swap(was.clip, f.clip)
            val new = got.mapIndexedNotNull { i, x -> if (x == null || x.image) null else f.clip.getItemAt(i).let { replace(x, (it.text ?: "").toString().take(MAX_TEXT), html(it)?.takeIf { h -> h.length < MAX_TEXT * 2 }, f.raw[i]) } }; if (new.isNotEmpty()) ui.post { new.forEach { onEdited?.invoke(it) }; onChanged?.invoke() } } } }
    /** The entry stays the same one. An older one that says just this goes, and hands on its pin. */
    private fun replace(x: Clip, text: String, html: String?, raw: String?): Clip? {
        if (text == x.text && html == x.html) return null; val d = db.writableDatabase; val h = hash(text, html); val at = arrayOf(x.id.toString()); val now = d.query("clip", COLS, "id=?", at, null, null, null).use { if (it.moveToFirst()) read(it) else null } ?: return null
        val other = d.query("clip", COLS, "hash=? AND id<>?", arrayOf(h, at[0]), null, null, null).use { if (it.moveToFirst()) read(it) else null }; val pin = now.pinned || other?.pinned == true
        d.beginTransaction(); try { if (other != null) d.delete("clip", "id=?", arrayOf(other.id.toString())); d.update("clip", ContentValues().apply { put("text", text); put("html", html); put("raw", raw); put("hash", h); put("pinned", if (pin) 1 else 0) }, "id=?", at); d.setTransactionSuccessful() } finally { d.endTransaction() }
        return Clip(x.id, text, html, null, null, now.time, pin, 0, 0, false, raw)
    }
    private fun new(f: () -> List<Clip>) { io.post { val got = runCatching(f).getOrDefault(emptyList()); expire(); if (got.isNotEmpty()) ui.post { onCopied?.invoke(got.last()); onChanged?.invoke() } } }
    /** Several within one millisecond still have an order. */
    private var last = 0L
    private fun stamp(): Long { val n = now(); last = if (last - n in 0..999) last + 1 else n; return last }
    /** Latest first. Their ids are negative. */
    private val secrets = ArrayList<Clip>(); private var secretId = 0L
    private fun secret(t: String): Clip { secrets.removeAll { it.text == t }; return Clip(--secretId, t, null, null, null, stamp(), false, 0, 0, true).also { secrets.add(0, it) } }
    internal fun store(c: ClipData, i: Int, raw: String? = null): Clip? {
        val it = c.getItemAt(i); val uri = it.uri
        if (uri != null && it.text.isNullOrEmpty()) {
            val mime = ctx.contentResolver.getType(uri) ?: c.description.let { d -> (0 until d.mimeTypeCount).map(d::getMimeType).firstOrNull { m -> m.startsWith("image/") } }
            if (mime != null && mime.startsWith("image/")) return if (Prefs.clipImages) image(uri, mime) else null
        }
        val t = it.text ?: it.coerceToText(ctx) ?: return null; if (t.isBlank()) return null
        val html = html(it)
        return put(t.toString().take(MAX_TEXT), html?.takeIf { h -> h.length < MAX_TEXT * 2 }, null, null, 0, 0, hash(t.toString(), html), raw)
    }
    private fun hash(text: String, html: String?) = sha(("t" + text + "\u0000" + (html ?: "")).toByteArray())
    private fun image(uri: Uri, mime: String, what: String = ""): Clip? {
        val tmp = File.createTempFile("new", null, dir); val md = MessageDigest.getInstance("SHA-256")
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { s -> tmp.outputStream().use { o -> val b = ByteArray(65536); var total = 0L; while (true) { val n = s.read(b); if (n < 0) break; total += n; if (total > MAX_IMAGE) return null; md.update(b, 0, n); o.write(b, 0, n) } } }
            val h = md.digest().joinToString("") { "%02x".format(it) }; val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(tmp.path, o); if (o.outWidth <= 0) return null
            val name = h.take(24) + "." + (MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "img"); tmp.renameTo(File(dir, name)); return put(what, null, name, mime, o.outWidth, o.outHeight, h)
        } finally { tmp.delete() }
    }
    private fun put(text: String, html: String?, file: String?, mime: String?, w: Int, h: Int, hash: String, raw: String? = null): Clip {
        val d = db.writableDatabase; val now = stamp()
        d.query("clip", COLS, "hash=?", arrayOf(hash), null, null, null).use { if (it.moveToFirst()) { val x = read(it); d.update("clip", ContentValues().apply { put("time", now); if (raw != null) put("raw", raw) }, "id=?", arrayOf(x.id.toString())); return Clip(x.id, x.text, x.html, x.file, x.mime, now, x.pinned, x.w, x.h, false, raw ?: x.raw) } }
        val id = d.insertOrThrow("clip", null, ContentValues().apply { put("text", text); put("html", html); put("file", file); put("mime", mime); put("time", now); put("w", w); put("h", h); put("hash", hash); put("raw", raw) })
        return Clip(id, text, html, file, mime, now, false, w, h, false, raw)
    }
    private fun read(c: Cursor) = Clip(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getInt(6) != 0, c.getInt(7), c.getInt(8), false, c.getString(9))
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
    fun list(query: String, done: (List<Clip>) -> Unit) { io.post { expire(); val out = ArrayList<Clip>(); val cols = COLS.copyOf().also { it[1] = "substr(text,1,400)"; it[2] = "CASE WHEN html IS NULL THEN NULL ELSE '' END"; it[9] = "CASE WHEN raw IS NULL THEN NULL ELSE '' END" }
        db.readableDatabase.query("clip", cols, if (query.isEmpty()) null else "text LIKE ? ESCAPE '\\'", if (query.isEmpty()) null else arrayOf("%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"), null, null, "pinned DESC, time DESC", "2000").use { while (it.moveToNext()) out += read(it) }
        // Without what they say: nothing that only shows the history has any use for it.
        if (query.isEmpty()) for (s in secrets) { val i = out.indexOfFirst { !it.pinned && it.time < s.time }; out.add(if (i < 0) out.size else i, Clip(s.id, "", null, null, null, s.time, false, 0, 0, true)) }
        ui.post { done(out) } } }
    fun full(id: Long, done: (Clip) -> Unit) = full(id, { it }, done)
    /** With [work] done on it first, away from the screen. */
    fun <T> full(id: Long, work: (Clip) -> T, done: (T) -> Unit) { io.post { if (id < 0) { val s = secrets.find { it.id == id }; if (s != null) { val r = work(s); ui.post { done(r) } }; return@post }; db.readableDatabase.query("clip", COLS, "id=?", arrayOf(id.toString()), null, null, null).use { if (it.moveToFirst()) { val r = work(read(it)); ui.post { done(r) } } } } }
    fun has(id: Long, done: (Boolean) -> Unit) { io.post { val r = if (id < 0) secrets.any { it.id == id } else db.readableDatabase.query("clip", arrayOf("id"), "id=?", arrayOf(id.toString()), null, null, null).use { it.moveToFirst() }; ui.post { done(r) } } }
    /** Not for secrets: they are not to be kept. An unpinned picture starts its few minutes anew. */
    fun pin(id: Long, on: Boolean) = change { db.writableDatabase.update("clip", ContentValues().apply { put("pinned", if (on) 1 else 0); if (!on) put("time", now()) }, "id=?", arrayOf(id.toString())); expire() }
    fun delete(id: Long) = change { secrets.removeAll { it.id == id }; remove("id=?", arrayOf(id.toString())) }
    fun clearUnpinned() = change { secrets.clear(); remove("pinned=0", emptyArray()) }
    /** Other words for an entry, which keeps its place in the history. If it is gone by now it becomes a new one. What the system's clipboard has of it changes along. */
    fun edit(id: Long, text: String, html: () -> String? = { null }) { val t = text.take(MAX_TEXT); if (t.isBlank() || id < 0) return; io.post { runCatching { val f = runCatching(html).getOrNull()?.takeIf { it.length < MAX_TEXT * 2 };
        val old = db.readableDatabase.query("clip", COLS, "id=?", arrayOf(id.toString()), null, null, null).use { if (it.moveToFirst()) read(it) else null }; if (old != null && (old.image || old.text == t && old.html == f)) return@post
        val c = (if (old == null) put(t, f, null, null, 0, 0, hash(t, f)) else replace(old, t, f, null)) ?: return@post; if (held?.first == id) held = null
        if (old != null && manager.primaryClip?.let { it.itemCount == 1 && it.getItemAt(0).text?.toString() == old.text } == true) manager.setPrimaryClip(if (f != null) ClipData.newHtmlText(OWN, t, f) else ClipData.newPlainText(OWN, t))
        ui.post { onWritten?.invoke(c); onChanged?.invoke() } } } }
    private fun change(f: () -> Unit) { io.post { f(); ui.post { onChanged?.invoke() } } }

    /** The entry that the system clipboard has as its app copied it, and since when. */
    @Volatile private var held: Pair<Long, Long>? = null
    private fun holds(c: Clip) = held.let { it != null && it.first == c.id && it.second == runCatching { manager.primaryClipDescription?.timestamp }.getOrNull() }
    /**
     * Put an entry back on the system clipboard without recording it again, and say what will be pasted. Text that is still there stays as it is: its app may have said more about it than is kept here.
     * Except that a field that is not on a [web] page gets formatted text as it is to look, see [Clip.styled].
     */
    fun toSystem(c: Clip, web: Boolean = true): String {
        val s = if (web || c.image) null else c.styled()
        if (!c.image && holds(c) && (s == null || manager.primaryClip?.getItemAt(0)?.text is Spanned)) return c.text
        manager.setPrimaryClip(if (c.image) ClipData(ClipDescription(OWN, arrayOf(c.mime ?: "image/*")), ClipData.Item(c.uri())) else if (c.html != null) ClipData.newHtmlText(OWN, s ?: c.text, c.html) else ClipData.newPlainText(OWN, c.text))
        return s?.toString() ?: c.text
    }
    fun copyText(s: String) = manager.setPrimaryClip(ClipData.newPlainText("text", s))
    /** Exactly this, for other apps only: neither recorded nor cleaned. */
    fun hand(s: String) = manager.setPrimaryClip(ClipData.newPlainText(OWN, s))
    fun thumb(c: Clip, px: Int, done: (Bitmap?) -> Unit) { io.post { val f = File(dir, c.file!!).path; var s = 1; while (c.w / (s * 2) >= px && c.h / (s * 2) >= px / 2) s *= 2; val b = runCatching { BitmapFactory.decodeFile(f, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.RGB_565 }) }.getOrNull(); ui.post { done(b) } } }

    /** To look at: up to about four million pixels of it, the right way up. */
    fun picture(c: Clip, done: (Bitmap?) -> Unit) { io.post { val b = runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(dir, c.file!!))) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; var s = 1; while (i.size.width.toLong() / s * (i.size.height / s) > 4_000_000) s++; d.setTargetSampleSize(s) } }.getOrNull(); ui.post { done(b) } } }

    /** To edit: all of it, except that more than twelve million pixels, which is what most cameras take, are made fewer. */
    fun open(c: Clip, done: (Retouch?) -> Unit) { io.post { val r = runCatching { Retouch(ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(dir, c.file!!))) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        val w = i.size.width; val h = i.size.height; val s = Math.sqrt(MOST / (w.toDouble() * h)); if (s < 1) d.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1)) }) }.getOrNull(); ui.post { done(r) } } }
    /** What [r] has become, as an entry of its own: [c] stays. The system's clipboard has it too, so that it is not the picture from before that gets pasted. */
    fun keep(c: Clip, r: Retouch, done: (Boolean) -> Unit) { val s = r.now; io.post { val tmp = File.createTempFile("new", null, dir)
        val new = runCatching { val b = r.result(s); val png = b.hasAlpha() || c.mime in EXACT; tmp.outputStream().use { check(b.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)) }
            val h = sha(tmp.readBytes()); val name = h.take(24) + if (png) ".png" else ".jpg"; check(tmp.renameTo(File(dir, name))); put(c.text, null, name, if (png) "image/png" else "image/jpeg", b.width, b.height, h) }.getOrNull(); tmp.delete()
        if (new != null) { runCatching { toSystem(new) }; expire() }; ui.post { if (new != null) { onWritten?.invoke(new); onChanged?.invoke() }; done(new != null) } } }

    companion object {
        /** Tests move it. */
        internal var skew = 0L; fun now() = System.currentTimeMillis() + skew
        /** How long something counts as just copied. */
        const val FRESH = 5 * 60_000L; /** Marks screenshots, in whatever language they are shown. */ const val SHOT = "屏幕截图"; private const val GIVEN = 10 * 60_000L; private const val PICTURE = "pinned=0 AND file IS NOT NULL"
        private const val OWN = "typemore-clip"; private const val MAX_TEXT = 500_000; private const val MAX_IMAGE = 40L shl 20; private const val MOST = 12_500_000.0
        /** Kinds of pictures that lose nothing, and are not to when they are edited. */ private val EXACT = setOf("image/png", "image/gif", "image/bmp", "image/x-ms-bmp")
        private val COLS = arrayOf("id", "text", "html", "file", "mime", "time", "pinned", "w", "h", "raw")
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
