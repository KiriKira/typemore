package dev.typemore.ime.engine

import android.content.Context
import android.util.Log
import dev.typemore.ime.Lang
import dev.typemore.ime.Prefs
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dictionaries ship compressed and are unpacked once, a second or so of work, into files the engine can map.
 * A file is named after its contents: an update that leaves a dictionary alone does not unpack it again.
 */
object Dicts {
    private class Item(val name: String, val size: Long, val piece: Long, id: String) { val file = "$name-$id.bin"; val pieces = ((size + piece - 1) / piece).toInt() }
    private var items: List<Item>? = null; private val lock = Object(); private var running = false
    /** Host tests keep the files here between runs. */
    @JvmStatic var testDir: File? = System.getProperty("typemore.dict")?.let { File(it) }

    private fun dir(ctx: Context) = testDir ?: File(ctx.noBackupFilesDir, "dict")
    private fun items(ctx: Context) = synchronized(lock) { items ?: ctx.assets.open("dict/index").bufferedReader().useLines { ls -> ls.filter { it.isNotBlank() }.map { val p = it.split(' '); Item(p[0], p[1].toLong(), p[2].toLong(), p[3]) }.toList() }.also { items = it } }
    /** The unpacked file, if it is there. It only gets its name once it is complete. */
    fun find(ctx: Context, name: String): File? = File(dir(ctx), items(ctx).first { it.name == name }.file).takeIf { it.exists() }

    /** Not everybody writes traditional Chinese, so its words stay packed until they are asked for. */
    fun wanted(name: String) = name != "hant" || Prefs.enabled(Lang.HANT) || hant
    @Volatile private var hant = false

    /** Starts unpacking whatever is missing. Returns at once. */
    fun prepare(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        synchronized(lock) {
            if (running || items(app).all { !wanted(it.name) || find(app, it.name) != null }) return; running = true
            Thread({ try { unpack(app) } catch (e: Exception) { Log.w("Typemore", "dictionaries", e) } finally { synchronized(lock) { running = false; lock.notifyAll() } } }, "typemore-unpack").start()
        }
    }
    /** Waits until the file is there; null when it could not be unpacked, which in practice means a full disk. */
    fun await(ctx: Context, name: String): File? {
        find(ctx, name)?.let { return it }; if (name == "hant") hant = true; var tried = false
        synchronized(lock) { while (true) { find(ctx, name)?.let { return it }; if (running) lock.wait() else if (tried) return null else { tried = true; prepare(ctx) } } }
    }

    private fun unpack(ctx: Context) {
        val dir = dir(ctx); dir.mkdirs(); val all = items(ctx)
        // Older versions, and what an interrupted run left behind.
        if (testDir == null) dir.listFiles()?.forEach { f -> if (all.none { it.file == f.name }) f.delete() }
        val todo = all.filter { wanted(it.name) && find(ctx, it.name) == null }
        if (dir.usableSpace < todo.sumOf { it.size } + (32 shl 20)) { Log.w("Typemore", "not enough space for the dictionaries"); return }
        val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        for (d in todo) {
            val tmp = File(dir, d.file + "." + System.nanoTime()); val out = RandomAccessFile(tmp, "rw"); out.setLength(d.size); val left = AtomicInteger(d.pieces); val good = AtomicBoolean(true)
            for (i in 0 until d.pieces) pool.execute {
                val at = i * d.piece
                try {
                    val n = if (!good.get()) -1 else ctx.assets.openFd("dict/${d.name}.$i.xz").use { a -> FileInputStream(a.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, a.startOffset, a.length) }.let { Native.unpack(it, tmp.path, at) }
                    if (n != minOf(d.piece, d.size - at)) good.set(false)
                } catch (e: Exception) { good.set(false); Log.w("Typemore", d.name, e) }
                if (left.decrementAndGet() == 0) {
                    val ok = good.get() && runCatching { out.fd.sync() }.isSuccess; runCatching { out.close() }
                    if (!ok || !tmp.renameTo(File(dir, d.file))) tmp.delete(); synchronized(lock) { lock.notifyAll() }
                }
            }
        }
        pool.shutdown(); pool.awaitTermination(5, TimeUnit.MINUTES)
    }
}
