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
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.ui.dp
import org.json.JSONArray

/** Cleaning links: what most people decide about is on the first page, the many sites have one of their own, and so has each rule made here. */
class LinkPages(private val act: SettingsScreen) {
    fun main(p: Page) {
        p.section("复制时"); p.toggle("自动净化链接", "复制的内容里有链接时，去掉跟踪参数，换成干净的再放回剪贴板。长按剪贴板里的条目可以粘贴原文", Prefs.links) { Prefs.links = it; act.show() }
        if (!Prefs.links) return
        p.section("改写"); rule(p, "x", "X 换成 fixupx", "x.com 和 twitter.com 的帖子换成 fixupx.com，发到聊天软件里能直接看到内容"); rule(p, "xhs", "小红书", "展开 xhslink 短链接，只留打开笔记要用的 xsec_token")
        p.section("清理"); rule(p, "common", "通用跟踪参数", "所有网站的 utm_source、fbclid、gclid、spm 等"); rule(p, "short", "展开短链接", "b23.tv、v.douyin.com、t.cn 等，展开后再清理"); rule(p, "jump", "跳过中转页", "知乎、豆瓣、Google 等“即将离开本站”的链接换成真正的地址")
        val sites = sites(); p.row("按网站清理", "哔哩哔哩、YouTube、淘宝、微信公众号等", sites.count { Links.on(it.id) }.let { if (it == sites.size) "$it 个" else "$it / ${sites.size}" }) { act.go("sites") }
        p.section("自己的规则"); val own = Links.own
        for ((i, r) in own.withIndex()) { val bad = r.trouble(); p.entry(0, r.name, bad ?: (r.where.take(2) + r.sum()).joinToString(" · "), bad != null, r.on, bad == null, if (i == 0) null else ({ Links.store(own.toMutableList().also { it.removeAt(i); it.add(i - 1, r) }); act.show() }), { on -> Links.store(Links.own.mapIndexed { k, x -> if (k == i) x.turned(on) else x }) }) { edit(i, r) } }
        p.row("新建规则", "去掉参数、换域名、展开短链、正则替换") { edit(-1, null) }; p.row("导入规则", "粘贴 Tarnhelm 的规则链接，或这里导出的规则") { import() }
        if (own.isNotEmpty()) p.row("导出全部规则", "复制成文字，可以发给别人或存起来") { ClipStore.get(act).hand(JSONArray(own.map { it.toJson() }).toString()); act.toast("已复制") }
        p.section("试一试"); trial(p, p.field("链接或一段文字", "https://…", "", lines = 2, uri = true)) { null }
        p.note("自己的规则先于内置规则。展开短链接要联网，只访问短链接自己的网站，不会打开它指向的页面。密码等敏感内容不处理。")
    }
    private fun rule(p: Page, id: String, title: String, sub: String?) = p.toggle(title, sub, Links.on(id)) { Links.turn(id, it) }
    private fun sites() = LinkRules.all.filter { it.group.isNotEmpty() }.distinctBy { it.id }

    fun sites(p: Page) {
        val all = sites(); for (g in LinkRules.groups) { p.section(g); for (r in all) if (r.group == g) rule(p, r.id, r.name, r.sum().takeIf { r.swap.isEmpty() || r.keep != null || r.drop.isNotEmpty() }?.substringBefore("，${r.swap.size} 条正则") ?: "去掉链接末尾的分享者编号") }
        p.section("全部"); p.row(if (all.all { Links.on(it.id) }) "全部关闭" else "全部打开") { val on = !all.all { Links.on(it.id) }; all.forEach { Links.turn(it.id, on) }; act.show() }
    }

    /** What becomes of the text in [e] while it is typed, by the rules in use, or by what [rules] gives instead. */
    private fun trial(p: Page, e: EditText, rules: () -> List<LinkRule>?): () -> Unit {
        val out = p.line("结果会显示在这里"); val ui = Handler(Looper.getMainLooper()); var turn = 0
        fun show(t: String, wait: Boolean) { val l = rules(); val d = if (l == null) Links.clean(t) else Links.clean(t, rules = l); out.text = when { t.isBlank() -> "结果会显示在这里"; d.used.isEmpty() -> if (wait) "正在展开短链接…" else if (d.short.isNotEmpty()) "短链接没有展开，可能是网络不通或链接已失效" else "没有变化"; else -> d.text + "\n\n用到：" + d.used.joinToString("、") + if (wait) "\n正在展开短链接…" else if (d.short.isNotEmpty()) "\n还有短链接没有展开" else "" } }
        val later = Runnable { val t = e.text.toString(); val n = turn; val l = rules(); kotlin.concurrent.thread { runCatching { if (l == null) Links.settle(listOf(t to false)) else Links.settle(listOf(t to false), l) }; ui.post { if (n == turn && !act.isDestroyed) show(t, false) } } }
        val run = { turn++; ui.removeCallbacks(later); val t = e.text.toString(); val l = rules(); val s = (if (l == null) Links.clean(t) else Links.clean(t, rules = l)).short.isNotEmpty(); show(t, s); if (s) ui.postDelayed(later, 700); Unit }
        e.watch { run() }; return run
    }

    // ---------------------------------------------------------------- one of them

    private var at = -1; private var from: LinkRule? = null
    private fun edit(i: Int, r: LinkRule?) { at = i; from = r; act.go("rule") }

    fun edit(p: Page) {
        val x = from; p.section("哪些链接"); val name = p.field("名称", "例如：某某网站", x?.name ?: "")
        val where = p.field("网站", "example.com", x?.where?.joinToString("\n") ?: "", lines = 2, uri = true)
        p.note("一行一个，包括它的子域名。可以接着写路径的开头，用 * 代替一段：x.com/*/status。前面加 ! 表示除外。")
        p.section("怎么改"); var mode = if (x == null || x.keep == null && x.drop.isEmpty() && (x.expand || x.host.isNotEmpty() || x.swap.isNotEmpty())) 0 else if (x.keep != null) 1 else 2; if (x == null) mode = 1
        var expand = x?.expand == true; p.toggle("展开短链接", "联网查询它指向哪里，再处理展开后的链接", expand) { expand = it; again() }
        val modes = listOf("都保留", "只留下面这些", "去掉下面这些"); var pick: TextView? = null
        pick = p.row("链接里的参数", "问号后面的部分", modes[mode]) { AlertDialog.Builder(act).setTitle("链接里的参数").setSingleChoiceItems(modes.toTypedArray(), mode) { d, i -> d.dismiss(); mode = i; pick!!.text = modes[i]; again() }.show() }.findViewWithTag("value")
        val names = p.field("参数名", "id, utm_*（选了“只留”又不填，就是全部去掉）", (x?.keep ?: x?.drop ?: emptyList()).joinToString(", "), uri = true)
        val host = p.field("换成域名", "不填就不换", x?.host ?: "", uri = true)
        val swap = p.field("正则替换", "一行一条：正则 => 替换成", x?.swap?.joinToString("\n") { "${it.first} => ${it.second}" } ?: "", lines = 2, uri = true)
        fun read(): LinkRule { val n = names.text.split(Regex("[,，、\\s]+")).filter { it.isNotEmpty() }
            return LinkRule("", name.text.toString().trim().take(60).ifEmpty { "未命名" }, where.text.split(Regex("[,，\\s]+")).map { it.replace(Regex("^(!?)https?://", RegexOption.IGNORE_CASE), "$1").trimEnd('/') }.filter { it.isNotEmpty() }, expand = expand, keep = if (mode == 1) n else null, drop = if (mode == 2) n else emptyList(), host = host.text.toString().trim().replace(Regex("^https?://", RegexOption.IGNORE_CASE), "").trimEnd('/'),
                swap = swap.text.lines().filter { it.isNotBlank() }.map { l -> val i = l.lastIndexOf("=>"); if (i < 0) l.trim() to "" else l.substring(0, i).trim() to l.substring(i + 2).trim() }, on = x?.on ?: true) }
        p.section("试一试"); val run = trial(p, p.field("链接", "https://…", "", lines = 2, uri = true)) { read().let { if (it.trouble() == null) listOf(it) else emptyList() } }; again = run; for (e in listOf(where, names, host, swap)) e.watch { run() }
        p.button("保存") { val r = read(); val bad = r.trouble(); if (bad != null) { act.toast(bad); return@button }; val l = Links.own.toMutableList(); if (at in l.indices) l[at] = r else l += r; Links.store(l); act.toast("已保存"); act.back() }
        if (x != null) p.button("删除", false) { p.confirm("删除「${x.name}」？", "删除后无法恢复。", "删除") { Links.store(Links.own.filterIndexed { i, _ -> i != at }); act.back() } }
    }
    private var again: () -> Unit = {}

    private fun import() {
        val e = EditText(act).apply { hint = "tarnhelm://rule?…"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; minLines = 3; maxLines = 8; gravity = Gravity.TOP }
        AlertDialog.Builder(act).setTitle("导入规则").setMessage("可以一次粘贴多条。").setView(FrameLayout(act).apply { setPadding(dp(20), 0, dp(20), 0); addView(e) }).setNegativeButton("取消", null).setPositiveButton("导入") { _, _ ->
            val l = LinkRule.read(e.text.toString()) { "" }; if (l.isEmpty()) act.toast("没有找到可以使用的规则") else { val own = Links.own; val new = l.filter { r -> own.none { it.toJson().toString() == r.toJson().toString() } }; Links.store(own + new); act.toast(if (new.isEmpty()) "这些规则已经有了" else "已导入 ${new.size} 条规则"); act.show() } }.show()
    }
}
