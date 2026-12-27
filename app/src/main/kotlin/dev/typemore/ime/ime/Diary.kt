package dev.typemore.ime.ime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.Log
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str

/** Where the keys are, in the units that strokes and touches are told in: [unit] and [row] are the width and height of a key in px, [xy] the centres of a to z if this keyboard has them. [bent]: whether its rows are. */
class Board(@JvmField val layout: String, @JvmField val unit: Float, @JvmField val row: Float, @JvmField val width: Float, @JvmField val split: Boolean, @JvmField val xy: FloatArray?, @JvmField val bent: Boolean = false)

/**
 * What was typed, touched and offered, for finding out later why something was not recognised. Only while it is turned on in the settings, see docs/debug-log.md for the format.
 * [Controller] decides which fields may be written down. Typing only leaves what happened in a list; every two seconds another thread turns that into text and writes it.
 */
object Diary {
    private class Entry(val time: Long, val kind: String, val more: StringBuilder.() -> Unit)
    /** Once the newer of the two files is this long it takes the place of the older one. */
    internal var half = 4L shl 20
    private const val TOP = 10; private const val WAIT = 2000L

    private val io = ScheduledThreadPoolExecutor(1) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "typemore-diary") }.apply { setKeepAliveTime(10, TimeUnit.SECONDS); allowCoreThreadTimeOut(true) }
    private val lock = Any(); private var list = ArrayList<Entry>(); private var waiting = false // guarded by lock

    // ---------------------------------------------------------------- from the engine thread

    fun add(kind: String, more: StringBuilder.() -> Unit = {}) {
        val e = Entry(System.currentTimeMillis(), kind, more)
        if (synchronized(lock) { list.add(e); !waiting.also { waiting = true } }) io.schedule(::drain, WAIT, TimeUnit.MILLISECONDS)
    }
    /** The keyboard is gone, and its process may be next. */
    fun flush() { io.execute(::drain) }

    fun field(f: Field, lang: Int, on: Posture) {
        val app = f.info.packageName ?: ""; val type = f.info.inputType; val ime = f.info.imeOptions; seen = null
        add("field") { put("app", app); put("type", type); put("ime", ime); put("lang", lang); put("scheme", Prefs.scheme(lang, on)); put("fuzzy", Prefs.fuzzy); put("japanese", Prefs.japanese)
            put("typos", Prefs.typos); put("english", Prefs.mixEnglish); put("predict", Prefs.predict); put("learn", Prefs.learn); put("correct", Prefs.autocorrect) }
    }
    fun board(b: Board) = add("board") { put("layout", b.layout); put("unit", b.unit); put("row", b.row); put("width", b.width); put("split", b.split); if (b.bent) put("bent", true); b.xy?.let { put("xy", it, it.size) } }
    /** [near]: see KeyboardView.Host.onKey. */
    fun key(text: String, near: Long, x: Float, y: Float) = add("key") {
        put("s", text); if (!x.isNaN()) { put("x", x); put("y", y) }
        if (near != 0L) { append(",\"near\":{"); var n = near; while (n and 0xFF != 0L) { if (n != near) append(','); append('"').append((n and 0xFF).toInt().let { if (it < 0x80) it.toChar() else 'ㄅ' + (it - 0x80) }).append("\":").append((n shr 8 and 0xFF).toInt() / 8f); n = n ushr 16 }; append('}') }
    }
    /** [ms]: when each point was reached, counted from the first. [us]: how long the engine took. */
    fun glide(path: FloatArray, n: Int, ms: IntArray?, caps: Boolean, ok: Boolean, us: Long) = add("glide") { put("xy", path, n * 2); if (ms != null) { append(",\"ms\":["); for (i in 0 until minOf(n, ms.size)) { if (i > 0) append(','); append(ms[i]) }; append(']') }; put("caps", caps); put("ok", ok); put("us", us.toInt()) }
    /** What was shown last: often nothing has changed since. */
    private var seen: Snap? = null
    fun shown(s: Snap) {
        val was = seen; val n = minOf(TOP, s.cands.size); seen = s
        if (was != null && was.preedit == s.preedit && was.total == s.total && was.hl == s.hl && was.cands.size == s.cands.size && (0 until n).all { was.cands[it] == s.cands[it] }) return
        add("show") { put("lang", s.lang); put("typed", s.preedit); put("total", s.total); if (s.hl >= 0) put("at", s.hl); if (s.willFix) put("fix", true); append(",\"top\":["); for (i in 0 until n) { if (i > 0) append(','); append(JSONObject.quote(s.cands[i])) }; append(']') }
    }

    // ---------------------------------------------------------------- lines

    fun StringBuilder.put(k: String, v: String) { append(",\"").append(k).append("\":").append(JSONObject.quote(v)) }
    fun StringBuilder.put(k: String, v: Int) { append(",\"").append(k).append("\":").append(v) }
    fun StringBuilder.put(k: String, v: Boolean) { append(",\"").append(k).append("\":").append(v) }
    private fun StringBuilder.put(k: String, v: Float) { append(",\"").append(k).append("\":"); short(v) }
    private fun StringBuilder.put(k: String, v: FloatArray, n: Int) { append(",\"").append(k).append("\":["); for (i in 0 until n) { if (i > 0) append(','); short(v[i]) }; append(']') }
    private fun StringBuilder.short(v: Float) { append((v * 1000).roundToInt() / 1000f) }
    private fun StringBuilder.line(e: Entry) { append("{\"t\":").append(e.time).append(",\"e\":\"").append(e.kind).append('"'); e.more(this); append("}\n") }

    // ---------------------------------------------------------------- files, on a thread of their own

    private lateinit var dir: File; private var version = ""
    fun init(ctx: Context) { val c = ctx.applicationContext; val d = File(c.filesDir, "debug"); if (::dir.isInitialized && dir == d) return; version = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: ""; dir = d }
    private val older get() = File(dir, "older.jsonl"); private val newer get() = File(dir, "newer.jsonl")
    private var begun = false; private var field: Entry? = null; private var board: Entry? = null
    private fun drain() {
        val all = synchronized(lock) { waiting = false; list.also { list = ArrayList() } }; if (all.isEmpty()) return
        try {
            dir.mkdirs(); if (newer.length() > half) { older.delete(); if (!newer.renameTo(older)) newer.delete() }
            val b = StringBuilder(); val new = !newer.exists()
            if (new || !begun) b.line(Entry(all[0].time, "start") { put("v", 1); put("app", version); put("sdk", Build.VERSION.SDK_INT); put("phone", Build.MODEL ?: "") })
            // Either file can be read without the other.
            if (new && all[0].kind != "field") { field?.let { b.line(it) }; board?.let { b.line(it) } }
            for (e in all) { if (e.kind == "field") field = e else if (e.kind == "board") board = e; b.line(e) }
            FileOutputStream(newer, true).use { it.write(b.toString().toByteArray()) }; begun = true
        } catch (e: IOException) { Log.w("Typemore", "diary", e) }
    }

    /** How many bytes there are, and since when, in ms; on another thread. */
    fun look(done: (Long, Long) -> Unit) = io.execute { drain(); val f = listOf(older, newer).filter { it.length() > 0 }
        done(f.sumOf { it.length() }, f.firstOrNull()?.let { x -> runCatching { x.bufferedReader().use { JSONObject(it.readLine()).getLong("t") } }.getOrNull() } ?: 0L) }
    /** [done] gets what went wrong, or null; on another thread. */
    fun export(ctx: Context, to: Uri, done: (String?) -> Unit) { val c = ctx.applicationContext; io.execute { drain()
        done(try { (c.contentResolver.openOutputStream(to, "wt") ?: throw IOException(str(S.cannot_write))).use { o -> for (f in listOf(older, newer)) if (f.exists()) f.inputStream().use { it.copyTo(o) } }; null } catch (e: Exception) { e.message ?: str(S.cannot_write) }) } }
    fun clear(done: () -> Unit) = io.execute { synchronized(lock) { list = ArrayList() }; older.delete(); newer.delete(); done() }
}
