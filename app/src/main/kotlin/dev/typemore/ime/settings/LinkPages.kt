package dev.typemore.ime.settings

import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import dev.typemore.ime.Prefs
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.LinkRule
import dev.typemore.ime.clip.LinkRules
import dev.typemore.ime.clip.Links
import dev.typemore.ime.clip.Rules
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.R.string as S
import dev.typemore.ime.listed
import dev.typemore.ime.str
import dev.typemore.ime.ui.dp
import org.json.JSONArray

/** Cleaning links: the switches for all of it, one list with every rule, and a page for each rule, whether it came with the app or not. */
class LinkPages(private val act: SettingsScreen) {
    fun main(p: Page) {
        p.section(str(S.links_copying)); p.toggle(str(S.links_on), str(S.links_on_sub), Prefs.links) { Prefs.links = it; act.show() }
        if (!Prefs.links) return
        p.toggle(str(S.links_expand), str(S.links_expand_sub), Prefs.linksExpand) { Prefs.linksExpand = it }
        p.section(str(S.links_rules)); p.row(str(S.page_rules), null, str(S.links_in_use, Links.count)) { act.go("rules") }
        p.section(str(S.try_it)); trial(p, p.field(str(S.links_try), "https://…", "", lines = 2, uri = true)) { null }
    }

    fun rules(p: Page) {
        val own = Links.own; p.section(str(S.rules_own))
        for ((i, r) in own.withIndex()) { val bad = r.trouble(); p.entry(0, r.name, bad ?: r.sum(), bad != null, r.on, bad == null, if (i == 0) null else ({ Links.store(own.toMutableList().also { it.removeAt(i); it.add(i - 1, r) }); act.show() }), { on -> Links.store(Links.own.mapIndexed { k, x -> if (k == i) x.turned(on) else x }) }) { edit(i, r) } }
        p.row(str(S.rules_new)) { edit(-1, null) }; p.row(str(S.rules_import), str(S.rules_import_sub)) { import() }
        if (own.isNotEmpty()) p.row(str(S.rules_export)) { ClipStore.get(act).hand(JSONArray(own.map { it.toJson() }).toString()); act.toast(str(S.copied)) }
        for ((g, title) in LinkRules.groups) { p.section(str(title)); for (r in LinkRules.all) if (r.group == g) p.entry(0, r.name, r.sum(), false, Links.on(r.id), true, null, { Links.turn(r.id, it) }) { edit(-1, r) } }
    }

    /** What becomes of the text in [e] while it is typed, by the rules in use, or by what [rules] gives instead. */
    private fun trial(p: Page, e: EditText, rules: () -> Rules?): () -> Unit {
        val out = p.line(str(S.links_result)); val ui = Handler(Looper.getMainLooper()); var turn = 0
        fun show(t: String, wait: Boolean) { val l = rules(); val d = if (l == null) Links.clean(t) else Links.clean(t, rules = l); out.text = when { t.isBlank() -> str(S.links_result); d.used.isEmpty() -> str(if (wait) S.links_expanding else if (d.short.isNotEmpty()) S.links_dead else S.links_same); else -> d.text + "\n\n" + str(S.links_used, d.used.listed()) + if (wait) "\n" + str(S.links_expanding) else if (d.short.isNotEmpty()) "\n" + str(S.links_some_left) else "" } }
        val later = Runnable { val t = e.text.toString(); val n = turn; val l = rules(); kotlin.concurrent.thread { runCatching { if (l == null) Links.settle(listOf(t to false)) else Links.settle(listOf(t to false), l) }; ui.post { if (n == turn && !act.isDestroyed) show(t, false) } } }
        val run = { turn++; ui.removeCallbacks(later); val t = e.text.toString(); val l = rules(); val s = (if (l == null) Links.clean(t) else Links.clean(t, rules = l)).short.isNotEmpty(); show(t, s); if (s) ui.postDelayed(later, 700); Unit }
        e.watch { run() }; return run
    }

    // ---------------------------------------------------------------- one of them

    private var at = -1; private var from: LinkRule? = null; /** What happens to the parameters: an index into the choices for it. */ private var mode = 0
    private fun edit(i: Int, r: LinkRule?) { at = i; from = r; mode = if (r == null || r.keep != null) 1 else if (r.drop.isNotEmpty()) 2 else 0; act.go("rule") }

    fun edit(p: Page) {
        val x = from; val built = x != null && x.group.isNotEmpty(); if (built) p.note(str(S.rule_built))
        fun lines(l: List<String>?) = l?.joinToString("\n") ?: ""
        p.section(str(S.rule_where_section)); val name = p.field(str(S.name), str(S.rule_name_hint), x?.name ?: ""); val where = p.field(str(S.rule_where), "example.com", lines(x?.where), lines = 2, uri = true)
        val short = p.field(str(S.rule_short), str(S.rule_short_hint), lines(x?.short), lines = 2, uri = true); val jump = p.field(str(S.rule_jump), str(S.rule_jump_hint), lines(x?.jump), lines = 2, uri = true)
        p.note(str(S.rule_where_note))
        p.section(str(S.rule_do_section)); var again = {}
        val modes = listOf(str(S.rule_params_all), str(S.rule_params_keep), str(S.rule_params_drop)); var pick: TextView? = null
        pick = p.row(str(S.rule_params), null, modes[mode]) { AlertDialog.Builder(act).setTitle(str(S.rule_params)).setSingleChoiceItems(modes.toTypedArray(), mode) { d, i -> d.dismiss(); mode = i; pick!!.text = modes[i]; again() }.show() }.findViewWithTag("value")
        val names = p.field(str(S.rule_names), str(S.rule_names_hint), (x?.keep ?: x?.drop ?: emptyList()).joinToString(", "), uri = true)
        val host = p.field(str(S.rule_host), "", x?.host ?: "", uri = true)
        val swap = p.field(str(S.rule_swap), str(S.rule_swap_hint), x?.swap?.joinToString("\n") { "${it.first} => ${it.second}" } ?: "", lines = 2, uri = true)
        val web = Regex("^(!?)https?://", RegexOption.IGNORE_CASE); fun EditText.list() = text.split(Regex("[,，、\\s]+")).map { it.replace(web, "$1").trimEnd('/') }.filter { it.isNotEmpty() }
        // The few that say both what stays and what goes keep the second list as it is.
        fun read(): LinkRule { val n = names.list()
            return LinkRule("", name.text.toString().trim().take(60).ifEmpty { str(S.unnamed) }, where.list(), short.list(), jump.list(), keep = if (mode == 1 && (n.isNotEmpty() || where.text.isNotBlank())) n else null, drop = if (mode == 2) n else if (mode == 1 && x?.keep != null) x.drop else emptyList(), host = host.list().firstOrNull() ?: "",
                swap = swap.text.lines().filter { it.isNotBlank() }.map { l -> val i = l.lastIndexOf("=>"); if (i < 0) l.trim() to "" else l.substring(0, i).trim() to l.substring(i + 2).trim() }, on = built || x?.on ?: true) }
        p.section(str(S.try_it)); again = trial(p, p.field(str(S.links_try_link), "https://…", "", lines = 2, uri = true)) { read().let { Rules(if (it.trouble() == null) listOf(it) else emptyList()) } }; for (e in listOf(where, short, jump, names, host, swap)) e.watch { again() }
        p.button(str(S.save)) { val r = read(); val bad = r.trouble(); if (bad != null) { act.toast(bad); return@button }; if (built && r.toJson().toString() == x!!.toJson().toString()) { act.back(); return@button }
            val l = Links.own.toMutableList(); if (at in l.indices) l[at] = r else l += r; Links.store(l); if (built) Links.turn(x!!.id, false); act.toast(str(S.saved)); act.back() }
        if (x != null && !built) p.button(str(S.delete), false) { p.confirm(str(S.delete_ask, x.name), str(S.no_undo), str(S.delete)) { Links.store(Links.own.filterIndexed { i, _ -> i != at }); act.back() } }
    }

    private fun import() {
        val e = EditText(act).apply { hint = "tarnhelm://rule?…"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; minLines = 3; maxLines = 8; gravity = Gravity.TOP }
        AlertDialog.Builder(act).setTitle(str(S.rules_import)).setMessage(str(S.rules_import_msg)).setView(FrameLayout(act).apply { setPadding(dp(20), 0, dp(20), 0); addView(e) }).setNegativeButton(str(S.cancel), null).setPositiveButton(str(S.import_)) { _, _ ->
            val l = LinkRule.read(e.text.toString()) { "" }; if (l.isEmpty()) act.toast(str(S.rules_import_none)) else { val own = Links.own; val new = l.filter { r -> own.none { it.toJson().toString() == r.toJson().toString() } }; Links.store(own + new); act.toast(if (new.isEmpty()) str(S.rules_import_same) else str(S.rules_imported, new.size)); act.show() } }.show()
    }
}
