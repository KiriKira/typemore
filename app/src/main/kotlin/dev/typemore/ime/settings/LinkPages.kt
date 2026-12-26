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
import dev.typemore.ime.ui.dp
import org.json.JSONArray

/** Cleaning links: the switches for all of it, one list with every rule, and a page for each rule, whether it came with the app or not. */
class LinkPages(private val act: SettingsScreen) {
    fun main(p: Page) {
        p.section("复制时"); p.toggle("自动净化链接", "复制的内容里有链接时，按规则去掉跟踪参数、换成干净的，再放回剪贴板。长按剪贴板里的条目可以粘贴原文", Prefs.links) { Prefs.links = it; act.show() }
        if (!Prefs.links) return
        p.toggle("展开短链接", "联网查询短链接指向哪里。只访问短链接自己的网站，不会打开它指向的页面。关闭后只在本机处理", Prefs.linksExpand) { Prefs.linksExpand = it }
        p.section("规则"); p.row("管理规则", "内置的和自己的都在这里，可以开关、修改、添加、导入", "${Links.count} 条在用") { act.go("rules") }
        p.section("试一试"); trial(p, p.field("链接或一段文字", "https://…", "", lines = 2, uri = true)) { null }
        p.note("密码等敏感内容不处理。")
    }

    fun rules(p: Page) {
        val own = Links.own; p.section("自己的规则")
        for ((i, r) in own.withIndex()) { val bad = r.trouble(); p.entry(0, r.name, bad ?: r.sum(), bad != null, r.on, bad == null, if (i == 0) null else ({ Links.store(own.toMutableList().also { it.removeAt(i); it.add(i - 1, r) }); act.show() }), { on -> Links.store(Links.own.mapIndexed { k, x -> if (k == i) x.turned(on) else x }) }) { edit(i, r) } }
        p.row("新建规则", "先于内置规则使用") { edit(-1, null) }; p.row("导入规则", "粘贴 Tarnhelm 的规则链接，或这里导出的规则") { import() }
        if (own.isNotEmpty()) p.row("导出自己的规则", "复制成文字，可以发给别人或存起来") { ClipStore.get(act).hand(JSONArray(own.map { it.toJson() }).toString()); act.toast("已复制") }
        for (g in LinkRules.groups) { p.section(g); for (r in LinkRules.all) if (r.group == g) p.entry(0, r.name, r.sum(), false, Links.on(r.id), true, null, { Links.turn(r.id, it) }) { edit(-1, r) } }
    }

    /** What becomes of the text in [e] while it is typed, by the rules in use, or by what [rules] gives instead. */
    private fun trial(p: Page, e: EditText, rules: () -> Rules?): () -> Unit {
        val out = p.line("结果会显示在这里"); val ui = Handler(Looper.getMainLooper()); var turn = 0
        fun show(t: String, wait: Boolean) { val l = rules(); val d = if (l == null) Links.clean(t) else Links.clean(t, rules = l); out.text = when { t.isBlank() -> "结果会显示在这里"; d.used.isEmpty() -> if (wait) "正在展开短链接…" else if (d.short.isNotEmpty()) "短链接没有展开，可能是网络不通或链接已失效" else "没有变化"; else -> d.text + "\n\n用到：" + d.used.joinToString("、") + if (wait) "\n正在展开短链接…" else if (d.short.isNotEmpty()) "\n还有短链接没有展开" else "" } }
        val later = Runnable { val t = e.text.toString(); val n = turn; val l = rules(); kotlin.concurrent.thread { runCatching { if (l == null) Links.settle(listOf(t to false)) else Links.settle(listOf(t to false), l) }; ui.post { if (n == turn && !act.isDestroyed) show(t, false) } } }
        val run = { turn++; ui.removeCallbacks(later); val t = e.text.toString(); val l = rules(); val s = (if (l == null) Links.clean(t) else Links.clean(t, rules = l)).short.isNotEmpty(); show(t, s); if (s) ui.postDelayed(later, 700); Unit }
        e.watch { run() }; return run
    }

    // ---------------------------------------------------------------- one of them

    private var at = -1; private var from: LinkRule? = null; /** What happens to the parameters: an index into the choices for it. */ private var mode = 0
    private fun edit(i: Int, r: LinkRule?) { at = i; from = r; mode = if (r == null || r.keep != null) 1 else if (r.drop.isNotEmpty()) 2 else 0; act.go("rule") }

    fun edit(p: Page) {
        val x = from; val built = x != null && x.group.isNotEmpty(); if (built) p.note("这是内置规则。改动会存成自己的规则，内置的这一条随之关闭。")
        fun lines(l: List<String>?) = l?.joinToString("\n") ?: ""
        p.section("哪些链接"); val name = p.field("名称", "例如：某某网站", x?.name ?: ""); val where = p.field("网站", "example.com", lines(x?.where), lines = 2, uri = true)
        val short = p.field("短链接", "这个网站的短域名，会先展开。没有就不填", lines(x?.short), lines = 2, uri = true); val jump = p.field("中转页", "link.example.com?url（真实地址在哪个参数里）", lines(x?.jump), lines = 2, uri = true)
        p.note("一行一个，包括它的子域名。可以接着写路径的开头，用 * 代替一段：x.com/*/status。amazon.* 是各国的域名。前面加 ! 表示除外。")
        p.section("怎么改"); var again = {}
        val modes = listOf("都保留", "只留下面这些", "去掉下面这些"); var pick: TextView? = null
        pick = p.row("链接里的参数", "问号后面的部分", modes[mode]) { AlertDialog.Builder(act).setTitle("链接里的参数").setSingleChoiceItems(modes.toTypedArray(), mode) { d, i -> d.dismiss(); mode = i; pick!!.text = modes[i]; again() }.show() }.findViewWithTag("value")
        val names = p.field("参数名", "id, utm_*（选了“只留”又不填，就是全部去掉）", (x?.keep ?: x?.drop ?: emptyList()).joinToString(", "), uri = true)
        val host = p.field("换成域名", "不填就不换", x?.host ?: "", uri = true)
        val swap = p.field("正则替换", "一行一条：正则 => 替换成", x?.swap?.joinToString("\n") { "${it.first} => ${it.second}" } ?: "", lines = 2, uri = true)
        val web = Regex("^(!?)https?://", RegexOption.IGNORE_CASE); fun EditText.list() = text.split(Regex("[,，、\\s]+")).map { it.replace(web, "$1").trimEnd('/') }.filter { it.isNotEmpty() }
        // The few that say both what stays and what goes keep the second list as it is.
        fun read(): LinkRule { val n = names.list()
            return LinkRule("", name.text.toString().trim().take(60).ifEmpty { "未命名" }, where.list(), short.list(), jump.list(), keep = if (mode == 1 && (n.isNotEmpty() || where.text.isNotBlank())) n else null, drop = if (mode == 2) n else if (mode == 1 && x?.keep != null) x.drop else emptyList(), host = host.list().firstOrNull() ?: "",
                swap = swap.text.lines().filter { it.isNotBlank() }.map { l -> val i = l.lastIndexOf("=>"); if (i < 0) l.trim() to "" else l.substring(0, i).trim() to l.substring(i + 2).trim() }, on = built || x?.on ?: true) }
        p.section("试一试"); again = trial(p, p.field("链接", "https://…", "", lines = 2, uri = true)) { read().let { Rules(if (it.trouble() == null) listOf(it) else emptyList()) } }; for (e in listOf(where, short, jump, names, host, swap)) e.watch { again() }
        p.button("保存") { val r = read(); val bad = r.trouble(); if (bad != null) { act.toast(bad); return@button }; if (built && r.toJson().toString() == x!!.toJson().toString()) { act.back(); return@button }
            val l = Links.own.toMutableList(); if (at in l.indices) l[at] = r else l += r; Links.store(l); if (built) Links.turn(x!!.id, false); act.toast("已保存"); act.back() }
        if (x != null && !built) p.button("删除", false) { p.confirm("删除「${x.name}」？", "删除后无法恢复。", "删除") { Links.store(Links.own.filterIndexed { i, _ -> i != at }); act.back() } }
    }

    private fun import() {
        val e = EditText(act).apply { hint = "tarnhelm://rule?…"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; minLines = 3; maxLines = 8; gravity = Gravity.TOP }
        AlertDialog.Builder(act).setTitle("导入规则").setMessage("可以一次粘贴多条。").setView(FrameLayout(act).apply { setPadding(dp(20), 0, dp(20), 0); addView(e) }).setNegativeButton("取消", null).setPositiveButton("导入") { _, _ ->
            val l = LinkRule.read(e.text.toString()) { "" }; if (l.isEmpty()) act.toast("没有找到可以使用的规则") else { val own = Links.own; val new = l.filter { r -> own.none { it.toJson().toString() == r.toJson().toString() } }; Links.store(own + new); act.toast(if (new.isEmpty()) "这些规则已经有了" else "已导入 ${new.size} 条规则"); act.show() } }.show()
    }
}
