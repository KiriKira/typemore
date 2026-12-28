package dev.typemore.ime.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.PersistableBundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.count
import dev.typemore.ime.ime.Habits
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.llm.Providers
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.str
import dev.typemore.ime.tune.Done
import dev.typemore.ime.tune.Knobs
import dev.typemore.ime.tune.Mcp
import dev.typemore.ime.tune.Plan
import dev.typemore.ime.tune.Plans
import dev.typemore.ime.tune.Share
import dev.typemore.ime.tune.Tuner
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import java.util.concurrent.Executors

/** Has a language model propose changes, here or from a computer, and decides about them. */
class TunePages(private val act: SettingsScreen) {
    init { Plans.init(act) }
    private var goal = Tuner.Goal.CHECKUP; private var more = ""; private var words: List<Share.Word>? = null; private var on: Page? = null; private var asked = 0
    private val work = Executors.newSingleThreadExecutor { Thread(it, "typemore-share").apply { isDaemon = true } }
    private val plans: () -> Unit = { again(); read(::again) }; private val calls: () -> Unit = { again() }; private val run: () -> Unit = { live() }; private var shown: Any? = null
    /** While the settings are in front. */ fun watch(yes: Boolean) { if (yes) { Plans.watchers += plans; Tuner.watchers += run; Mcp.watcher = calls; if (words != null) read(::again) } else { Plans.watchers -= plans; Tuner.watchers -= run; Mcp.watcher = null } }
    private fun again() { on?.let { if (act.showing(it)) act.show(false) } }
    private fun read(then: () -> Unit) { val n = ++asked; work.execute { val l = Share.read(act.applicationContext); act.runOnUiThread { if (n == asked && !act.isDestroyed) { words = l; then() } } } }
    private fun seen() = (words ?: emptyList()).filter { it.on }
    private fun ago(t: Long): String { val s = (System.currentTimeMillis() - t) / 1000; return when { s < 60 -> str(S.ago_now); s < 3600 -> str(S.ago_min, s / 60); s < 86400 -> str(S.ago_h, s / 3600); else -> count(R.plurals.ago_days, (s / 86400).toInt()) } }

    fun main(p: Page) { on = p; if (words == null) read(::again)
        val waiting = Plans.waiting; if (Tuner.active || waiting.isNotEmpty()) { p.section(str(S.tune_waiting)); if (Tuner.active) p.row(str(if (Tuner.state == Tuner.State.ASKING) S.tune_asking else S.tune_running)) { act.go("run") }; for (x in waiting) offered(p, x) }
        val ready = Profiles.all().filter { it.ready }
        if (ready.isEmpty()) { p.note(str(S.tune_no_provider)); p.row(str(S.page_translate)) { act.go("translate") } }
        else if (!Tuner.active) { val x = model(ready)
            p.choice(str(S.tune_goal), null, Tuner.Goal.entries.map { it.title }, goal.ordinal) { goal = Tuner.Goal.entries[it]; act.show(false) }
            p.field(str(S.tune_more), str(S.tune_more_hint), more, lines = 3).watch { more = it }
            p.choice(str(S.tune_model), null, ready.map { "${it.name} · ${it.model}" }, ready.indexOf(x)) { Prefs.tuneModel = ready[it].id; act.show(false) }
            if (Providers.depth(x, 1) != null) p.choice(str(S.tune_level), null, listOf(str(S.tune_low), str(S.tune_mid), str(S.tune_high)), Prefs.tuneLevel) { Prefs.tuneLevel = it; act.show(false) }
            p.section(str(S.tune_sent)); shares(p); p.note(str(S.tune_also)); p.button(str(S.tune_start)) { begin(x) } }
        p.section(str(S.tune_computer)); p.row(str(S.page_mcp), str(S.mcp_sub)) { act.go("mcp") }
        val log = Plans.log; if (log.isNotEmpty()) { p.section(str(S.tune_past)); for (d in log) p.row(d.plan.title, str(S.tune_from, d.plan.from, ago(d.plan.at)), if (d.undone) str(S.tune_undone) else str(S.tune_items, d.plan.items.size)) { act.go("done:${d.plan.id}") } }
        if (Prefs.pairs.isNotEmpty()) { p.section(str(S.tune_pairs)); for ((k, v) in dev.typemore.ime.ui.Pairs.read()) p.row(Knobs.title("pair:$k"), null, Knobs.say("pair:$k", "$v"), f = null); p.row(str(S.tune_pairs_clear)) { Prefs.pairs = ""; act.show(false) } }
    }
    private fun model(l: List<Profile>) = l.firstOrNull { it.id == Prefs.tuneModel } ?: l.firstOrNull { it.on } ?: l[0]
    private fun shares(p: Page) = p.row(str(S.tune_words), null, words?.let { count(R.plurals.n_words, seen().size) } ?: "…") { act.go("share") }
    private fun offered(p: Page, x: Plan) = p.row(x.title, str(S.tune_from, x.from, ago(x.at)), str(S.tune_items, x.items.size)) { act.go("plan:${x.id}") }
    private fun begin(x: Profile) { val w = words; if (w == null) { read { begin(x) }; return }; if (goal == Tuner.Goal.OWN && more.isBlank()) return act.toast(str(S.tune_more_hint)); Tuner.start(act, x, goal, more, seen()); act.go("run") }

    /** Every word is a chip; a tap takes it out. */
    fun share(p: Page) { on = p; val l = words; if (l == null) { read(::again); p.note("…"); return }
        val most = listOf(100, 300, 500, 1000); p.choice(str(S.tune_most), null, most.map { count(R.plurals.n_words, it) }, most.indexOf(Prefs.tuneMost).coerceAtLeast(0)) { Prefs.tuneMost = most[it]; read(::again) }
        if (l.isEmpty()) { p.note(str(S.tune_none)); return }; p.note(str(S.tune_share_note)); val (doubt, rest) = l.partition { it.doubt }
        fun some(l: List<Share.Word>) = chips(p, l.map { it.text to null }, { l[it].on }) { i, v -> Plans.choose(l[i].id, v) }
        if (doubt.isNotEmpty()) { p.section(str(S.tune_doubt)); some(doubt) }; p.section(str(S.tune_words)); some(rest) }
    /** [set] is null where nothing can be chosen. */
    private fun chips(p: Page, l: List<Pair<String, String?>>, on: (Int) -> Boolean, /** One of them, not some taken out. */ one: Boolean = false, set: ((Int, Boolean) -> Unit)?): Flow { val f = Flow(act); val t = p.theme
        for ((i, w) in l.withIndex()) { val v = Chip(act, t, w.first, w.second, on(i), !one); if (set != null) { v.minimumHeight = dp(40); v.isClickable = true; v.setOnClickListener { v.isActivated = !v.isActivated; v.ink(); set(i, v.isActivated) } }; f.addView(v) }
        p.loose(f); return f }

    private var saying: TextView? = null; private var steps: TextView? = null
    fun run(p: Page) { on = p; shown = Tuner.state to Tuner.plan; saying = null; steps = null
        when (Tuner.state) {
            Tuner.State.IDLE -> p.note(str(S.tune_nothing))
            Tuner.State.RUNNING -> { steps = p.line(""); saying = p.line(""); fill(); p.button(str(S.tune_stop), false) { Tuner.stop(); leave() } }
            Tuner.State.ASKING -> { val all = ArrayList<EditText>(); if (Tuner.said.isNotBlank()) p.line(Tuner.said)
                for (q in Tuner.questions) { p.section(q.text); lateinit var e: EditText; if (q.options.isNotEmpty()) { lateinit var f: Flow; f = chips(p, q.options.map { it to null }, { false }, true) { i, v -> for (k in 0 until f.childCount) if (k != i) (f.getChildAt(k) as Chip).run { isActivated = false; ink() }; e.setText(if (v) q.options[i] else "") } }
                    e = p.field(str(S.tune_answer), "", "", lines = 2); all += e }
                p.button(str(S.tune_submit)) { Tuner.answer(all.map { it.text.toString().trim() }) }; p.button(str(S.tune_now), false) { Tuner.answer(null) }; p.button(str(S.tune_stop), false) { Tuner.stop(); leave() } }
            Tuner.State.DONE, Tuner.State.FAILED -> { if (Tuner.steps.isNotEmpty()) { steps = p.line("") }; if (Tuner.said.isNotBlank()) p.line(Tuner.said); fill(); if (Tuner.error.isNotEmpty()) p.note(Tuner.error)
                val x = Tuner.plan?.let(Plans::find); if (x != null) p.button(str(S.tune_look)) { act.turn("plan:${x.id}") }
                if (Tuner.state == Tuner.State.FAILED) { val l = Profiles.all().filter { it.ready }; if (l.isNotEmpty()) p.button(str(S.tune_again), x == null) { Tuner.start(act, model(l), goal, more, seen()) } } }
        } }
    private fun leave() = act.back()
    private fun fill() { steps?.text = Tuner.steps.joinToString("\n") { "✓ $it" }; steps?.visibility = if (Tuner.steps.isEmpty()) View.GONE else View.VISIBLE; saying?.text = Tuner.said.ifBlank { str(S.tune_think) } }
    /** Text that streams in goes into the page as it is; anything else builds it anew. */
    private fun live() { val p = on ?: return; if (!act.showing(p)) return; if (act.at("run") && shown == Tuner.state to Tuner.plan && Tuner.active) fill() else if (!act.at("run") && !act.at("tune")) return else act.show(false) }

    fun plan(p: Page, id: String) { on = p; val x = Plans.find(id); if (x == null) { if (Plans.past(id) != null) done(p, id) else p.note(str(S.tune_nothing)); return }
        p.note(str(S.tune_from, x.from, ago(x.at))); items(p, x, true)
        if (Plans.busy) { p.note(str(S.tune_running)); return }
        p.button(str(S.tune_apply)) { if (x.chosen.isNotEmpty()) Plans.apply(act, x) { ok -> act.toast(str(if (ok) S.tune_applied else S.tune_partly)); if (!act.isDestroyed && act.at("plan:$id")) act.turn("done:$id") } }
        p.button(str(S.tune_reject), false) { Plans.refuse(x); if (act.at("plan:$id")) act.back() } }
    private fun items(p: Page, x: Plan, choose: Boolean) {
        val set = x.of(Plan.What.SET); if (set.isNotEmpty()) p.section(str(S.settings)); for (i in set) { val to = Knobs.say(i.name, i.value); if (choose) p.toggle(str(S.tune_change, Knobs.title(i.name), to), i.why, i.on) { i.on = it; Plans.touched() } else p.row(Knobs.title(i.name), i.why, to, f = null) }
        for ((w, title) in listOf(Plan.What.ADD to S.tune_add, Plan.What.FORGET to S.tune_forget, Plan.What.NEVER to S.tune_never)) { val l = x.of(w); if (l.isEmpty()) continue; p.section(str(title, count(R.plurals.n_words, l.size)))
            for ((why, g) in l.groupBy { it.why }) { if (why.isNotEmpty()) p.note(why); chips(p, g.map { it.name to it.value.takeIf { _ -> w == Plan.What.ADD } }, { g[it].on }, set = if (choose) ({ i, v -> g[i].on = v; Plans.touched() }) else null) } } }

    fun done(p: Page, id: String) { on = p; val d = Plans.past(id) ?: return p.note(str(S.tune_nothing)); p.note(str(S.tune_from, d.plan.from, ago(d.plan.at)) + if (d.undone) " · " + str(S.tune_undone) else ""); if (!d.undone) compare(p, d); items(p, d.plan, false)
        if (!d.undone) if (Plans.busy) p.note(str(S.tune_running)) else p.button(str(S.tune_undo), false) { p.confirm(str(S.tune_undo_ask), str(S.tune_undo_msg), str(S.tune_undo)) { Plans.undo(act, d) { ok -> if (!ok) act.toast(str(S.tune_partly)) } } } }
    private fun compare(p: Page, d: Done) { val now = Plans.after(d); val (keys, back, picks, first) = d.week; fun part(a: Int, b: Int) = "%.1f%%".format(100f * a / b)
        val some = now != null && (now.keys >= Habits.FEW && keys >= Habits.FEW || now.picks >= Habits.FEW && picks >= Habits.FEW); p.section(str(S.tune_compare)); if (!some) { p.note(str(S.tune_compare_wait)); return }
        if (now!!.keys >= Habits.FEW && keys >= Habits.FEW) p.row(str(S.habit_back), str(S.habit_before, part(back, keys)), part(now.back, now.keys), f = null)
        if (now.picks >= Habits.FEW && picks >= Habits.FEW) p.row(str(S.habit_first), str(S.habit_before, part(first, picks)), part(now.first, now.picks), f = null) }

    fun mcp(p: Page) { on = p; if (words == null) read(::again); if (Mcp.on) p.root.keepScreenOn = true
        p.toggle(str(S.mcp_on), str(S.mcp_sub), Mcp.on) { if (it) Mcp.start(act, { words ?: emptyList() }) else Mcp.stop(); act.show(false) }; if (Mcp.trouble.isNotEmpty() && !Mcp.on) p.note(Mcp.trouble); p.note(str(S.mcp_note))
        if (Mcp.on) { p.section(str(S.mcp_command)); p.line(Mcp.command); p.row(str(S.mcp_copy)) { copy(Mcp.command) }; p.section(str(S.mcp_other)); p.row(str(S.mcp_url), Mcp.url) { copy(Mcp.url) }; p.row(str(S.mcp_token), Mcp.token) { copy(Mcp.token) }; p.note(str(S.mcp_token_sub)); p.section(str(S.mcp_who)); p.row(Mcp.client ?: str(S.mcp_nobody), f = null) }
        p.section(str(S.tune_sent)); shares(p); p.note(str(S.tune_also)); val l = Plans.waiting; if (l.isNotEmpty()) { p.section(str(S.tune_waiting)); for (x in l) offered(p, x) } }
    /** Marked as secret, so that it stays in no history for long. */
    private fun copy(s: String) { act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", s).apply { description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } }); act.toast(str(S.copied)) }
}

/** A word that is on or off, with how it is typed below. */
private class Chip(ctx: Context, private val theme: Theme, word: String, sub: String?, on: Boolean, private val strike: Boolean) : TextView(ctx) {
    init { text = if (sub == null) word else android.text.SpannableString("$word\n$sub").apply { setSpan(android.text.style.RelativeSizeSpan(.75f), word.length, length, 0) }; gravity = android.view.Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); setPadding(dp(12), dp(6), dp(12), dp(6)); isActivated = on; ink() }
    fun ink() { val on = isActivated; setTextColor(if (on || !strike) theme.text else theme.textDim); paintFlags = if (on || !strike) paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv() else paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; background = GradientDrawable().apply { cornerRadius = dp(12f); if (on) setColor(theme.chip) else { setColor(0); setStroke(maxOf(1, dp(1f).toInt()), theme.divider) } } }
    override fun onInitializeAccessibilityNodeInfo(i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(i); if (isClickable) { i.isCheckable = true; i.isChecked = isActivated; i.className = "android.widget.CheckBox" } }
}

/** Puts one after the other, in as many lines as it takes. */
private class Flow(ctx: Context) : ViewGroup(ctx) {
    private val gap = dp(6)
    private fun lay(w: Int, set: Boolean): Int { var x = 0; var y = 0; var tall = 0; for (i in 0 until childCount) { val c = getChildAt(i); if (x > 0 && x + c.measuredWidth > w) { x = 0; y += tall + gap; tall = 0 }; if (set) c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight); x += c.measuredWidth + gap; tall = maxOf(tall, c.measuredHeight) }; return y + tall }
    override fun onMeasure(w: Int, h: Int) { val x = MeasureSpec.getSize(w); val s = MeasureSpec.makeMeasureSpec(x, MeasureSpec.AT_MOST); for (i in 0 until childCount) getChildAt(i).measure(s, MeasureSpec.UNSPECIFIED); setMeasuredDimension(x, lay(x, false)) }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { lay(r - l, true) }
}
