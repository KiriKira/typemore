package dev.typemore.ime

import android.annotation.TargetApi
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * Keeps on this phone where the app crashed, for the user to pass on, see docs/crash-reports.md. A report may end up in a public issue, so nothing that was typed may be in it:
 * places in the code are always kept, what an exception says only where it cannot quote anything.
 */
object Crash {
    class Report(@JvmField val time: Long, @JvmField val text: String) {
        /** What went wrong, in one line. */ val head get() = text.substringAfter("\n\n").lineSequence().first()
    }
    private const val MOST = 5; private const val LOG = "crash"
    private lateinit var app: Context; private val dir get() = File(app.filesDir, LOG)
    /** There is a crash that the keyboard has not told of yet. */ @Volatile var due = false; private set

    /** Listens for crashes from now on, and looks in the background for those that only the system noticed. */
    fun init(c: Context) {
        val first = !::app.isInitialized; app = c.applicationContext; if (!first) return; val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> try { caught(t, e) } catch (_: Throwable) {}; next?.uncaughtException(t, e) }
        thread(name = "typemore-crash", priority = Thread.MIN_PRIORITY) { runCatching { if (Build.VERSION.SDK_INT >= 30) collect(); look() } }
    }
    /** Whether one is [due]. */
    internal fun look() { val t = times().firstOrNull() ?: 0L; due = t > mark(SEEN) && t > mark(TOLD) }

    // ---------------------------------------------------------------- what there is

    private fun times() = dir.list()?.mapNotNull { it.removeSuffix(".txt").toLongOrNull() }?.sortedDescending() ?: emptyList()
    private fun file(time: Long) = File(dir, "$time.txt")
    /** The newest first. */
    fun all(): List<Report> = times().mapNotNull { t -> runCatching { Report(t, file(t).readText()) }.getOrNull() }
    /** The newest, if the user has not been asked about it. */
    fun unseen(): Report? = all().firstOrNull()?.takeIf { it.time > mark(SEEN) }
    fun seen(r: Report) { mark(SEEN, maxOf(r.time, mark(SEEN))); due = false }
    /** Once on the keyboard is enough. The settings go on asking until there is an answer. */
    fun told() { due = false; times().firstOrNull()?.let { mark(TOLD, it) } }
    fun clear() { times().forEach { file(it).delete() }; due = false }

    private const val SEEN = "seen"; private const val TOLD = "told"; private const val LOOKED = "looked"
    private fun mark(n: String) = runCatching { File(dir, n).readText().toLong() }.getOrDefault(0L)
    private fun mark(n: String, v: Long) { runCatching { dir.mkdirs(); File(dir, n).writeText("$v") } }

    // ---------------------------------------------------------------- writing

    private fun write(time: Long, text: String) { dir.mkdirs(); file(time).writeText(text); times().drop(MOST).forEach { file(it).delete() } }
    private fun top(time: Long, up: Long?, thread: String?): String {
        val v = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).let { "${it.versionName} (${if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else 0})" } }.getOrDefault("?")
        val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(time))
        return "typemore $v\nAndroid ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.DISPLAY}\n$at${if (up != null) ", up $up s" else ""}${if (thread != null) ", thread $thread" else ""}\n\n"
    }

    /** On the thread that is about to die, and with it the process. */
    internal fun caught(t: Thread, e: Throwable) { val now = System.currentTimeMillis(); write(now, top(now, (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()) / 1000, t.name) + trace(e)) }

    internal fun trace(e: Throwable): String {
        val b = StringBuilder(); var x: Throwable? = e; val done = HashSet<Throwable>()
        while (x != null && done.add(x)) {
            if (b.isNotEmpty()) b.append("Caused by: "); b.append(x.javaClass.name); said(x)?.let { b.append(": ").append(it) }; b.append('\n'); val s = x.stackTrace
            // Running out of stack makes the same few lines a thousand times over.
            for (i in s.indices) if (s.size <= 120 || i < 60 || i >= s.size - 60) b.append("\tat ").append(s[i]).append('\n') else if (i == 60) b.append("\t... ${s.size - 120} more\n")
            x = x.cause
        }
        return b.toString()
    }
    /** Exactly these, and not what is made from them: a NumberFormatException is an IllegalArgumentException that quotes the text. */
    private val PLAIN = setOf(NullPointerException::class.java, IndexOutOfBoundsException::class.java, ArrayIndexOutOfBoundsException::class.java, StringIndexOutOfBoundsException::class.java, NegativeArraySizeException::class.java, ArithmeticException::class.java,
        ClassCastException::class.java, ConcurrentModificationException::class.java, IllegalStateException::class.java, IllegalArgumentException::class.java, RuntimeException::class.java, OutOfMemoryError::class.java, UnsatisfiedLinkError::class.java)
    private val SYSTEM = listOf("android.app.", "android.view.", "android.os.", "android.content.res.")
    /** What [x] says, or null if that might be something the user typed, copied or opened. */
    private fun said(x: Throwable): String? {
        var m = x.message ?: return null; if (quotes(x)) return OMITTED
        // Some repeat what the exception behind them says.
        var c = x.cause; var n = 0; while (c != null && n++ < 20) { val s = c.message; if (!s.isNullOrEmpty() && quotes(c)) m = m.replace(s, OMITTED); c = c.cause }
        return if ("://" in m || m.any { it.code !in 32..126 && it != '\n' && it != '…' }) OMITTED else m.take(500)
    }
    private fun quotes(x: Throwable) = x.javaClass !in PLAIN && SYSTEM.none(x.javaClass.name::startsWith)
    private const val OMITTED = "…"

    // ---------------------------------------------------------------- crashes of the engine and of other native code, which no exception tells of

    @TargetApi(30)
    internal fun collect() {
        // Those of the version before this one would be told of under the wrong number.
        val since = maxOf(mark(LOOKED), app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime)
        val l = app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 16).filter { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && it.timestamp > since }; if (l.isEmpty()) return
        for (i in l.take(MOST)) { val s = runCatching { i.traceInputStream?.use { Tombstone(it.readBytes()) } }.getOrNull(); write(i.timestamp, top(i.timestamp, s?.up, s?.thread) + native(i.timestamp, s)) }; mark(LOOKED, l.maxOf { it.timestamp })
    }
    /** The engine leaves behind where in its source it broke, see engine/crates/jni. */
    private fun native(time: Long, s: Tombstone?): String { val f = File(app.filesDir, "engine-errors.txt"); val at = if (f.exists() && f.lastModified() in time - 10_000..time + 10_000) runCatching { f.readLines().lastOrNull() }.getOrNull() else null
        return "Native crash" + (s?.signal?.let { ": $it" } ?: "") + (if (at != null) " in the engine at $at" else "") + "\n" + (s?.trace ?: "") }

    // ---------------------------------------------------------------- passing one on

    /** The page for a new issue on GitHub, filled in. An address can only be so long: inner lines go first, and what remains says so. */
    fun issue(r: Report, ask: String, most: Int = 6000): String {
        fun url(t: String) = "${dev.typemore.ime.settings.Updates.HOME}/issues/new?title=" + enc("[Crash] " + r.head.take(120)) + "&body=" + enc("$ask\n\n\n```\n${t.trim()}\n```\n")
        for (n in intArrayOf(1000, 40, 20, 10, 5)) url(brief(r.text, n)).let { if (it.length <= most) return it }
        var t = brief(r.text, 5); while (t.isNotEmpty()) { t = t.take(t.length * 3 / 4); url("$t\n...").let { if (it.length <= most) return it } }; return url("")
    }
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    /** With no more than [n] places in the code in a row. */
    internal fun brief(s: String, n: Int): String { val out = StringBuilder(); var run = 0
        for (l in s.lines() + "") { val frame = l.startsWith("\t"); if (!frame && run > n) out.append("\t... ${run - n} left out\n"); run = if (frame) run + 1 else 0; if (run <= n) out.append(l).append('\n') }; return out.toString().trimEnd() + "\n" }
}

/**
 * What the system writes down about a crash of native code, from Android 12 on: debuggerd/proto/tombstone.proto. Only the way to the place that broke is read.
 * The rest holds memory, logs and the message of the engine, any of which may have text of the user in it.
 */
internal class Tombstone(b: ByteArray) {
    var signal: String? = null; private set
    var thread: String? = null; private set
    var up: Long? = null; private set
    var trace = ""; private set
    init {
        var tid = 0L; val threads = HashMap<Long, Proto>(); var cause: String? = null
        Proto(b).each { f, n, p -> when (f) { 6 -> tid = n; 20 -> up = n; 10 -> { var name = ""; var code = ""; p?.each { g, _, q -> if (g == 2) name = q.text() else if (g == 4) code = q.text() }; signal = if (code.isEmpty()) name else "$name ($code)" }
            15 -> p?.each { g, _, q -> if (g == 1 && cause == null) cause = q.text() }; 16 -> { var id = 0L; var t: Proto? = null; p?.each { g, m, q -> if (g == 1) id = m else if (g == 2) t = q }; t?.let { threads[id] = it } } } }
        val out = StringBuilder(); cause?.let { out.append(it).append('\n') }; var i = 0
        threads[tid]?.each { f, _, p -> if (f == 2) thread = p.text() else if (f == 4 && i < 64) { var pc = 0L; var fn = ""; var off = 0L; var file = ""; var id = ""; p?.each { g, n, q -> when (g) { 1 -> pc = n; 4 -> fn = q.text(); 5 -> off = n; 6 -> file = q.text(); 8 -> id = q.text() } }
            out.append("\t#%02d pc %08x ".format(Locale.ROOT, i++, pc)).append(file.substringAfterLast('/')); if (fn.isNotEmpty()) out.append(" ($fn+$off)"); if (id.isNotEmpty() && "typemore" in file) out.append(" BuildId $id"); out.append('\n') } }
        trace = out.toString()
    }
    private fun Proto?.text() = this?.toString() ?: ""
}

/** The least there is to know of protocol buffers. Throws if it is something else. */
private class Proto(private val b: ByteArray, private val from: Int = 0, private val to: Int = b.size) {
    /** [f] gets the number of every field, its value if it is a number, and what is in it if it is not. */
    fun each(f: (Int, Long, Proto?) -> Unit) { var i = from
        fun next(): Long { var v = 0L; var s = 0; while (true) { require(i < to && s < 64); val x = b[i++].toInt(); v = v or ((x and 127).toLong() shl s); if (x >= 0) return v; s += 7 } }
        while (i < to) { val k = next(); val n = (k ushr 3).toInt(); when ((k and 7).toInt()) { 0 -> f(n, next(), null); 1 -> i += 8; 5 -> i += 4; 2 -> { val l = next(); require(l in 0..(to - i).toLong()); val at = i; i += l.toInt(); f(n, 0, Proto(b, at, i)) }; else -> throw IllegalArgumentException() } } }
    override fun toString() = String(b, from, to - from)
}
