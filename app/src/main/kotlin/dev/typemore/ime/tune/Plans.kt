package dev.typemore.ime.tune

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.typemore.ime.R.string as S
import dev.typemore.ime.engine.Books
import dev.typemore.ime.engine.Native
import dev.typemore.ime.ime.Habits
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.str
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors

/** What a language model proposes: single changes, of which only those happen that the user leaves ticked. */
class Plan(val id: String, var title: String, /** Who made it. */ val from: String, val at: Long, items: List<Item> = emptyList()) {
    /** Read while more is being proposed. */ val items: MutableList<Item> = java.util.concurrent.CopyOnWriteArrayList(items)
    enum class What { ADD, BOOST, FORGET, NEVER, SET }
    /**
     * [name]: the word or the [Knobs] setting; [value]: how the word is typed, or what the setting is to become; [line]: the word the way the engine writes it,
     * of the others only the kind.
     */
    class Item(val what: What, val name: String, val value: String, val line: String, val why: String, @Volatile var on: Boolean = true) { val kind get() = line.substringBefore('\t'); val id get() = "${if (what == What.NEVER) What.FORGET else what}\t$kind\t$name" }
    val chosen get() = items.filter { it.on }
    fun of(w: What) = items.filter { it.what == w }

    internal fun json() = JSONObject().put("id", id).put("title", title).put("from", from).put("at", at).put("items", JSONArray(items.map { JSONObject().put("what", it.what.name).put("name", it.name).put("value", it.value).put("line", it.line).put("why", it.why).put("on", it.on) }))
    companion object { internal fun of(o: JSONObject) = Plan(o.getString("id"), o.getString("title"), o.getString("from"), o.getLong("at"), o.getJSONArray("items").let { a -> List(a.length()) { i -> a.getJSONObject(i).run { Item(What.valueOf(getString("what")), getString("name"), getString("value"), getString("line"), getString("why"), getBoolean("on")) } } }) }
}

/** What was changed, and all that it takes to undo it. */
class Done(val plan: Plan, val day: Long, /** The settings before. */ val before: Map<String, String>, /** Words that were forgotten, for [Native.teach]. */ val lost: String, /** Of the added words. */ val book: String, /** Keys, taken back, candidates chosen and first ones in the week before. */ val week: List<Int>, var undone: Boolean = false, /** Words boosted (kind\tword) to forget before restoring [boostedOld]. */ val boostedNew: String = "", /** Previous learned lines for words boosted, for [Native.teach] on undo. */ val boostedOld: String = "") {
    internal fun json() = JSONObject().put("plan", plan.json()).put("day", day).put("before", JSONObject(before)).put("lost", lost).put("book", book).put("week", JSONArray(week)).put("undone", undone).put("version", Knobs.VERSION).also { if (boostedNew.isNotEmpty()) it.put("boostedNew", boostedNew); if (boostedOld.isNotEmpty()) it.put("boostedOld", boostedOld) }
    companion object { internal fun of(o: JSONObject) = Done(Plan.of(o.getJSONObject("plan")), o.getLong("day"), o.getJSONObject("before").let { b -> b.keys().asSequence().associateWith(b::getString) }, o.getString("lost"), o.getString("book"), o.getJSONArray("week").let { a -> List(a.length(), a::getInt) }, o.getBoolean("undone"), o.optString("boostedNew"), o.optString("boostedOld")) }
}

/** The plans that wait for an answer and those that were carried out, in a file of their own that is in no backup. */
object Plans {
    /** Carried out, how many are remembered; waiting, how many there may be; and how many words one may add. */
    const val LOG = 20; private const val WAITING = 10; const val WORDS = 500; private const val FORMAT = "AI 词本"
    private val ui = Handler(Looper.getMainLooper()); private val work = Executors.newSingleThreadExecutor { Thread(it, "typemore-plans") }
    private lateinit var file: File; private val open = ArrayList<Plan>(); private val done = ArrayList<Done>(); private val choices = HashMap<String, Boolean>(); /** What became of the plans that are no longer waiting. */ private val ends = LinkedHashMap<String, String>()
    /** On the main thread, after anything changed. */ val watchers = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    @Volatile var busy = false; private set
    val waiting: List<Plan> @Synchronized get() = open.toList()
    /** The latest first. */ val log: List<Done> @Synchronized get() = done.asReversed().toList()
    fun find(id: String) = waiting.firstOrNull { it.id == id }
    fun past(id: String) = log.firstOrNull { it.plan.id == id }

    @Synchronized fun init(c: Context) { val f = File(c.filesDir, "tune/plans.json"); if (::file.isInitialized && file == f) return; file = f; open.clear(); done.clear(); choices.clear(); ends.clear()
        runCatching { val o = JSONObject(f.readText()); o.getJSONArray("open").let { a -> for (i in 0 until a.length()) open += Plan.of(a.getJSONObject(i)) }; o.getJSONArray("done").let { a -> for (i in 0 until a.length()) done += Done.of(a.getJSONObject(i)) }; o.getJSONObject("choices").let { x -> for (k in x.keys()) choices[k] = x.getBoolean(k) } } }
    @Synchronized private fun save() { val o = JSONObject().put("open", JSONArray(open.map { it.json() })).put("done", JSONArray(done.map { it.json() })).put("choices", JSONObject(choices as Map<*, *>)); runCatching { file.parentFile!!.mkdirs(); val t = File(file.path + ".tmp"); t.writeText(o.toString()); t.renameTo(file) } }
    private fun changed() { save(); ui.post { watchers.forEach { it() } } }

    /** Whether the user wants a learned word shown or not; null if that was never said. */
    @Synchronized fun choice(id: String) = choices[id]
    @Synchronized fun choose(id: String, on: Boolean) { choices[id] = on; save() }

    /** @return false if too many are waiting already. */
    @Synchronized fun offer(p: Plan): Boolean { if (p !in open) { if (open.size >= WAITING) return false; open += p }; changed(); return true }
    /** Ticks were set or taken away. */ fun touched() = save()
    @Synchronized private fun end(p: Plan, how: String) { open.remove(p); ends[p.id] = how; while (ends.size > 50) ends.remove(ends.keys.first()) }
    fun refuse(p: Plan) { end(p, "rejected"); changed() }
    /** For who made it: waiting, applied (and what of it), rejected or undone. */
    fun status(id: String): JSONObject = JSONObject().put("id", id).also { o -> val d = past(id); when {
        find(id) != null -> o.put("status", "waiting for the user")
        d != null -> { o.put("status", if (d.undone) "applied, then undone" else "applied"); o.put("applied", JSONArray(d.plan.items.map { "${it.what.name.lowercase()} ${it.name}" + if (it.what == Plan.What.SET) " = ${it.value}" else "" })) }
        else -> o.put("status", synchronized(this) { ends[id] } ?: "unknown") } }

    /** Carries out what is ticked. [then] says whether it worked, on the main thread. */
    fun apply(ctx: Context, p: Plan, then: (Boolean) -> Unit) = job(then) {
        val c = ctx.applicationContext; val dir = c.filesDir.path; val dicts = Books.dicts(c); val v = p.chosen; if (v.isEmpty() || find(p.id) == null) return@job false
        val today = LocalDate.now().toEpochDay(); val wait = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { wait.countDown() }; wait.await(10, java.util.concurrent.TimeUnit.SECONDS)
        val week = Habits.over(7, 1).run { listOf(keys, back, picks, first) }; val lost = StringBuilder(); var ok = true
        val gone = v.filter { it.what == Plan.What.FORGET || it.what == Plan.What.NEVER }
        if (gone.isNotEmpty()) TypemoreService.instead { for ((k, l) in gone.groupBy { it.kind to it.what }) { val r = Native.relearn(dir, k.first, l.joinToString("\n") { it.name }, if (k.second == Plan.What.NEVER) 1 else 0); if (r == "!") ok = false else if (r.isNotEmpty()) lost.append(r).append('\n') } }
        val add = v.filter { it.what == Plan.What.ADD }; val book = if (add.isEmpty()) "" else Native.makeBook(dir, dicts, FORMAT, p.title, add.joinToString("\n") { it.line }); if (add.isNotEmpty() && book.isEmpty()) ok = false
        val boost = v.filter { it.what == Plan.What.BOOST }; val boostedNew = StringBuilder(); val boostedOld = StringBuilder()
        if (boost.isNotEmpty()) {
            val prev = Native.learned(dir, "", Int.MAX_VALUE).lines().map { it.split('\t') }.filter { it.size == 4 && !it[0].startsWith("!") }.groupBy { it[0] to it[2] }
            for (b in boost) { boostedNew.append(b.kind).append('\t').append(b.name).append('\n'); prev[b.kind to b.name]?.forEach { r -> boostedOld.append(r.joinToString("\t")).append('\n') } }
            if (!Native.teach(dir, boost.joinToString("\n") { it.line })) ok = false
        }
        val set = v.filter { it.what == Plan.What.SET }; val before = LinkedHashMap<String, String>(); for (i in set) { Knobs.get(i.name)?.let { before[i.name] = it }; Knobs.set(i.name, i.value) }
        // Whatever happened is written down, also if it was not all, so that it can be undone.
        synchronized(this) { end(p, "applied"); done += Done(Plan(p.id, p.title, p.from, p.at, v), today, before, lost.toString().trim(), book, week, boostedNew = boostedNew.toString().trim(), boostedOld = boostedOld.toString().trim()); while (done.size > LOG) done.removeAt(0) }; save()
        if (book.isNotEmpty() || boost.isNotEmpty()) { Native.prepareBooks(dir, dicts); TypemoreService.booksChanged() }; ok }

    /** Everything back to how it was before [d]; what the user has changed since stays as it is. */
    fun undo(ctx: Context, d: Done, then: (Boolean) -> Unit) = job(then) {
        val c = ctx.applicationContext; val dir = c.filesDir.path; if (d.undone) return@job false; var ok = true
        for (i in d.plan.of(Plan.What.SET)) { val was = d.before[i.name] ?: continue; if (Knobs.get(i.name) == i.value) Knobs.set(i.name, was) }
        val never = d.plan.of(Plan.What.NEVER); if (never.isNotEmpty()) TypemoreService.instead { for ((k, l) in never.groupBy { it.kind }) if (Native.relearn(dir, k, l.joinToString("\n") { it.name }, 2) == "!") ok = false }
        val bNew = d.boostedNew.lines().map { it.split('\t') }.filter { it.size == 2 }
        if (bNew.isNotEmpty()) TypemoreService.instead { for ((k, l) in bNew.groupBy { it[0] }) if (Native.relearn(dir, k, l.joinToString("\n") { it[1] }, 0) == "!") ok = false }
        if (d.boostedOld.isNotEmpty() && !Native.teach(dir, d.boostedOld)) ok = false
        if (d.lost.isNotEmpty() && !Native.teach(dir, d.lost)) ok = false
        if (d.book.isNotEmpty()) File(dir, "books/${d.book}.book").delete()
        if (d.book.isNotEmpty() || d.lost.isNotEmpty() || bNew.isNotEmpty() || d.boostedOld.isNotEmpty()) { Native.prepareBooks(dir, Books.dicts(c)); TypemoreService.booksChanged() }
        d.undone = true; save(); ok }
    private fun job(then: (Boolean) -> Unit, f: () -> Boolean) { if (busy) return; busy = true; ui.post { watchers.forEach { it() } }; work.execute { val r = runCatching(f).getOrDefault(false); ui.post { busy = false; then(r); watchers.forEach { it() } } } }

    /** The week after [d], without the day it happened on; null as long as there is nothing to say. */
    fun after(d: Done): Habits.Day? { val today = LocalDate.now().toEpochDay(); val to = minOf(today, d.day + 7); return if (to <= d.day) null else Habits.over((to - d.day).toInt(), (today - to).toInt()) }
    /** With everything the keyboard has learned. */
    @Synchronized fun clear() { if (!::file.isInitialized) return; open.clear(); done.clear(); choices.clear(); file.delete(); ui.post { watchers.forEach { it() } } }
}
