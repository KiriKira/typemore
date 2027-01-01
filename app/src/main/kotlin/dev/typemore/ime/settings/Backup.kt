package dev.typemore.ime.settings

import android.content.Context
import android.net.Uri
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.engine.Books
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.str
import dev.typemore.ime.ui.Girls
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Everything the user has set, in one file, with or without what the keyboard has learned. API keys, the clipboard and the debug log are never in it.
 * The file is a zip: [MAIN] with settings, layouts and translation providers, and the learned words as the engine keeps them under [WORDS].
 */
object Backup {
    const val FORMAT = 1; private const val MAIN = "typemore.json"; private const val WORDS = "words/"
    /** What is about this phone, or about something that happened on it, and no setting. */
    private val HERE = setOf("guide", "news", "debug", "lang", "apps_left", "clip_seen", "shot_sec", "shot_id", "shots_hint", "pad_known", "emoji_recent")
    /** Goes with the words: it tells something about their owner. */
    private fun personal(k: String) = k == "emoji_recent" || k == "mail_domains" || k == "sites" || k.startsWith("touch_")
    /** Whole numbers and what they may be. One that is not here is not taken from a file. */
    internal val RANGES = mapOf("theme" to 0..3, "girl" to Girls.entries.indices, "haptic" to 0..2, "scheme" to 0..5, "zh_japanese" to 0..2, "fuzzy" to 0..0xffff, "langs" to 1..(1 shl Lang.names.size) - 1, "uri_lang" to Lang.names.indices, "long_press" to 150..600, "flick_level" to 0..100,
        "clip_days" to 0..36500, "clip_brief" to 0..100000, "tr_delay" to 0..10000, "tune_most" to 50..5000, "tune_level" to 0..2, "hand" to Mode.LEFT..Mode.RIGHT, "split_gap" to 0..80, "mode_" to 0..Mode.FLOAT, "scheme_" to 0..5, "height_" to 30..200, "hand_w_" to 30..100)
    private fun range(k: String) = RANGES[k] ?: RANGES.entries.firstOrNull { it.key.endsWith("_") && k.startsWith(it.key) }?.value
    private val TEXTS = listOf("arr_", "layout_", "tr_home_")
    /** Whether [v] is something that [k] may be. */
    private fun fits(k: String, v: Any): Boolean = when {
        k in HERE && !personal(k) -> false
        v is Boolean -> Prefs.kinds[k] == 'b'
        v is Int -> (Prefs.kinds[k] ?: 'i') == 'i' && range(k)?.contains(v) == true
        v is String -> v.length < 1 shl 20 && (Prefs.kinds[k] == 's' || k !in Prefs.kinds && (personal(k) || TEXTS.any(k::startsWith))) && (!k.startsWith("arr_") || runCatching { Arrange.fromJson(JSONObject(v)) }.isSuccess)
        else -> false }
    private val LEARNED = listOf("zh.user", "en.user", "ja.user", "hant.user", "zh.jp", "hant.jp"); private val BOOK = Regex("books/[A-Za-z0-9_-]{1,64}\\.(book|used)")
    private fun words(c: Context) = LEARNED.map { File(c.filesDir, it) }.filter(File::exists) + (File(c.filesDir, "books").listFiles()?.filter { BOOK.matches("books/${it.name}") } ?: emptyList())

    /** What is in a file, checked and ready to be used. The words lie in [dir] until then. */
    class Content(val prefs: Map<String, Any>, val layouts: List<Layout>, val profiles: List<Profile>, val dir: File?) { fun drop() { dir?.deleteRecursively() } }

    fun write(c: Context, words: Boolean, to: OutputStream) {
        val p = JSONObject(); for ((k, v) in Prefs.sp.all) if (v != null && fits(k, v) && (words || !personal(k))) p.put(k, v)
        val a = JSONArray(Profiles.all().map { JSONObject().put("name", it.name).put("anthropic", it.anthropic).put("url", bare(it.url)).put("model", it.model) })
        val j = JSONObject().put("format", FORMAT).put("app", runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "").put("words", words).put("prefs", p).put("layouts", JSONArray(Layouts.custom(c).map { it.toJson() })).put("providers", a)
        ZipOutputStream(to).use { z -> z.putNextEntry(ZipEntry(MAIN)); z.write(j.toString(1).toByteArray()); z.closeEntry()
            if (words) for (f in words(c)) { z.putNextEntry(ZipEntry(WORDS + f.relativeTo(c.filesDir).path)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } }
    }
    /** Some put a key into the address. */
    private fun bare(u: String) = runCatching { Uri.parse(u).let { it.buildUpon().clearQuery().fragment(null).encodedAuthority(it.encodedAuthority?.substringAfterLast('@')).build().toString() } }.getOrDefault("")

    class Unfit(m: String) : IOException(m)
    /** Throws [Unfit] with a reason to show. Single settings that make no sense are left out. */
    fun read(c: Context, from: InputStream): Content {
        val dir = File(c.cacheDir, "backup").apply { deleteRecursively(); mkdirs() }; var main: JSONObject? = null; var any = false; var left = 256L shl 20
        fun take(i: InputStream, o: OutputStream, most: Long) { val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = i.read(b); if (k < 0) break; n += k; left -= k; if (n > most || left < 0) throw Unfit(str(S.too_big)); o.write(b, 0, k) } }
        try {
            ZipInputStream(from).use { z -> while (true) { val e = z.nextEntry ?: break; val n = e.name.removePrefix(WORDS)
                if (e.name == MAIN) main = JSONObject(ByteArrayOutputStream().also { take(z, it, 8L shl 20) }.toString("UTF-8")) else if (e.name.startsWith(WORDS) && (n in LEARNED || BOOK.matches(n))) { any = true; val f = File(dir, n); f.parentFile!!.mkdirs(); f.outputStream().use { take(z, it, 128L shl 20) } } } }
            val j = main ?: throw Unfit(str(S.backup_other)); if (j.getInt("format") > FORMAT) throw Unfit(str(S.backup_newer)); if (j.optBoolean("words")) any = true // Even if there were none.
            val p = j.getJSONObject("prefs"); val prefs = HashMap<String, Any>(); for (k in p.keys()) { val v = p.get(k); if (fits(k, v) && (any || !personal(k))) prefs[k] = v }
            fun <T> each(n: String, f: (JSONObject) -> T): List<T> { val a = j.optJSONArray(n) ?: return emptyList(); return List(minOf(a.length(), 200)) { i -> runCatching { f(a.getJSONObject(i)) }.getOrNull() }.filterNotNull() }
            return Content(prefs, each("layouts") { Layout.fromJson(it) }, each("providers") { Profile(0, it.getString("name").take(100), it.getBoolean("anthropic"), it.getString("url").take(1000), it.getString("model").take(200), "", "", false) }, if (any) dir else null)
        } catch (e: Unfit) { dir.deleteRecursively(); throw e } catch (_: Exception) { dir.deleteRecursively(); throw Unfit(str(S.backup_other)) }
    }

    /** What there was before the last import. */
    fun before(c: Context) = File(c.filesDir, "before.zip")
    /**
     * [n] takes the place of what is set, after that was put aside. Providers are only ever added, switched off, so that nobody loses a key and a file from somebody else sends nothing anywhere.
     * Not on the main thread.
     * @return how many providers are new and wait for a key.
     */
    fun use(c: Context, n: Content): Int {
        learned(); val tmp = File(c.filesDir, "before.tmp"); tmp.outputStream().use { write(c, n.dir != null, it) }; if (!tmp.renameTo(before(c))) throw IOException(str(S.cannot_write))
        val e = Prefs.sp.edit(); for ((k, v) in Prefs.sp.all) if (v != null && fits(k, v) && (n.dir != null || !personal(k))) e.remove(k)
        for ((k, v) in n.prefs) when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is String -> e.putString(k, v) }
        Layouts.replace(c, n.layouts); Arranges.forget(); e.apply()
        val own = Profiles.all(); val new = n.profiles.filter { x -> own.none { it.url == x.url && it.model == x.model } }; if (new.isNotEmpty()) { val t = System.currentTimeMillis(); Profiles.store(own + new.mapIndexed { i, x -> Profile(t + i, x.name, x.anthropic, x.url, x.model, "", "", false) }) }
        val d = n.dir ?: return new.size; TypemoreService.instead { for (f in words(c)) f.delete(); for (x in LEARNED) File(c.filesDir, "$x.bak").delete(); d.walk().filter(File::isFile).forEach { val f = File(c.filesDir, it.relativeTo(d).path); f.parentFile!!.mkdirs(); if (!it.renameTo(f)) it.copyTo(f, true) }; Books.prepare(c) }; n.drop(); return new.size
    }
    /** Waits until everything learned is on disk. */
    private fun learned() { val w = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { w.countDown() }; w.await(10, java.util.concurrent.TimeUnit.SECONDS) }

    fun export(ctx: Context, words: Boolean, to: Uri) { val c = ctx.applicationContext; Books.job(str(S.backup_exporting)) { if (words) learned(); write(c, words, c.contentResolver.openOutputStream(to, "wt") ?: throw IOException(str(S.cannot_write))); str(S.backup_exported) to str(if (words) S.backup_with else S.backup_without) } }
    fun import(ctx: Context, n: Content) { val c = ctx.applicationContext; Books.job(str(S.backup_importing)) { val k = use(c, n); str(S.backup_imported) to if (k > 0) str(S.backup_imported_msg) else "" } }
}
