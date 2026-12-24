package dev.typemore.ime.settings

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.ui.Look
import dev.typemore.ime.ui.Looks
import dev.typemore.ime.ui.Part
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.Tone
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium
import org.json.JSONObject

/** Choosing colours, and making them. */
class LookPages(private val act: SettingsScreen) {
    private val wallpaper = Build.VERSION.SDK_INT >= 31
    val name get() = Looks.now?.name ?: if (wallpaper && Prefs.dynamicColor) WALL else PLAIN

    // ---------------------------------------------------------------- all of them

    /** One card: a set, or with null the app's own colours, or the wallpaper's. */
    private class Entry(val look: Look?, val wall: Boolean, val name: String)

    fun list(p: Page) {
        val mine = Looks.custom; p.section("我的配色"); if (mine.isNotEmpty()) grid(p, mine.map { Entry(it, false, it.name) })
        else p.note("选一个颜色当键盘背景，其余的自动搭配。在浅色模式下选，深色的那一半也会一起生成，反过来也一样。")
        p.button("新建配色") { edit(Look("", "我的配色", Theme.night(act), mapOf(Part.BG to act.theme.bg))) }
        p.section("内置"); grid(p, (if (wallpaper) listOf(Entry(null, true, WALL)) else emptyList()) + Entry(null, false, PLAIN) + Looks.builtin.map { Entry(it, false, it.name) })
        p.section("更多"); p.row("从文件导入", "别人导出的配色文件") { @Suppress("DEPRECATION") act.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 5) }
    }
    /** Puts a copy into use and opens it. */
    private fun edit(l: Look) { val n = Looks.fresh(l); Looks.save(n); Prefs.look = n.id; act.go("look:${n.id}", true) }

    private fun grid(p: Page, all: List<Entry>) {
        val cols = maxOf(2, (act.resources.configuration.screenWidthDp - 32) / 190); var row: LinearLayout? = null
        for ((i, e) in all.withIndex()) { if (i % cols == 0) row = LinearLayout(act).also { p.list.addView(it, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(12) }) }; row!!.addView(card(p, e), LinearLayout.LayoutParams(0, -2, 1f).apply { if (i % cols > 0) marginStart = dp(12) }) }
        repeat((cols - all.size % cols) % cols) { row!!.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(12) }) }
    }
    private fun card(p: Page, e: Entry): View {
        val t = p.theme; val on = if (e.look != null) Prefs.look == e.look.id else Looks.now == null && e.wall == (wallpaper && Prefs.dynamicColor); val own = e.look != null && e.look.id.startsWith("c")
        fun half(night: Boolean) = Theme(act, e.look, night, false, e.wall)
        val back = GradientDrawable().apply { setColor(t.card); cornerRadius = dp(18f); setStroke(dp(2), if (on) t.link else t.card) }
        return LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = RippleDrawable(ColorStateList.valueOf(t.press), back, null); setPadding(dp(8), dp(8), dp(8), 0); isSelected = on; contentDescription = e.name + if (on) "，当前" else ""
            addView(LookPreview(act, half(false), half(true)).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(p.label(e.name, 15f, if (on) t.link else t.text).apply { typeface = medium; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(6), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(p.icon(R.drawable.ic_edit, if (own) "编辑${e.name}" else "以${e.name}为基础自己配") { if (own) act.go("look:${e.look!!.id}") else edit(e.look ?: Theme(act, null, Theme.night(act), false, e.wall).let { Look("", "我的配色", Theme.night(act), it.parts()) }) }, dp(44), dp(44)) }, LinearLayout.LayoutParams(-1, -2))
            setOnClickListener { Prefs.look = e.look?.id ?: ""; if (e.look == null && wallpaper) Prefs.dynamicColor = e.wall; act.retheme(); act.show() } }
    }

    // ---------------------------------------------------------------- one of them

    private var look = Looks.builtin[0]; private var half = false; private var part = Part.BG; /** Every part by itself, instead of one colour for everything. */ private var more = false; private val undo = ArrayList<Look>()
    /** What it was before the finger went down. */
    private var before: Look? = null; private var refresh: (Boolean) -> Unit = {}

    fun edit(p: Page, id: String) {
        val l = Looks.custom.find { it.id == id }; if (l == null) { list(p); return }
        if (look.id != l.id) { undo.clear(); half = Theme.night(act); part = Part.BG; more = !l.plain }; look = l; before = null; if (!more) part = Part.BG; val t = p.theme; val c = act.resources.configuration; val wide = c.screenWidthDp >= 640
        val big = LookPreview(act, Theme(act, l, half, false), null, true, if (more) ({ part = it; refresh(true) }) else null); val sides = listOf(false, true).map { Side(p, it) }
        val top = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(6)); addView(big, LinearLayout.LayoutParams(-1, -2)); addView(LinearLayout(act).apply { for ((i, s) in sides.withIndex()) addView(s.view, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(10) }) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }
        // The preview stays in sight while the colours below are scrolled, unless that would leave no room for them.
        val scroll = p.list.parent as View
        if (wide) { p.root.removeView(scroll); p.root.addView(LinearLayout(act).apply { addView(top, LinearLayout.LayoutParams(0, -2, 1f)); addView(scroll, LinearLayout.LayoutParams(0, -1, 1f)) }, LinearLayout.LayoutParams(-1, 0, 1f)) } else if (c.screenHeightDp >= 600) p.root.addView(top, 1) else p.list.addView(top.apply { setPadding(0, 0, 0, dp(6)) })
        val back = p.icon(R.drawable.ic_undo, "撤销") { undo.removeLastOrNull2()?.let { look = it; Looks.save(it); if (!more && !it.plain) { more = true; act.show() } else refresh(true) } }; p.bar.addView(back)

        // One swatch for every part.
        val swatches = if (more) Part.entries.map { Swatch(p, it) } else emptyList(); if (more) p.add(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(10), dp(6), dp(6))
            for (r in listOf(swatches.filter { !it.part.text }, swatches.filter { it.part.text }).flatMap { it.chunked(5) }) addView(LinearLayout(act).apply { for (i in 0 until 5) { val v = r.getOrNull(i)?.view; addView(v ?: View(act), LinearLayout.LayoutParams(0, if (v == null) 0 else -2, 1f)) } }) })
        val title = p.label("", 16f, t.text).apply { typeface = medium }; val state = p.label("", 13f, t.textDim)
        fun pill(s: String, desc: String, f: () -> Unit) = p.label(s, 14f, t.text).apply { gravity = Gravity.CENTER; minWidth = dp(64); setPadding(dp(14), 0, dp(14), 0); contentDescription = desc; background = RippleDrawable(ColorStateList.valueOf(t.press), GradientDrawable().apply { setColor(t.chip); cornerRadius = dp(18f) }, null); setOnClickListener { f() } }
        val code = pill("", "色号") { type() }; val auto = pill("改回自动", "改回自动搭配") { set(look.with(part, null, half)) }
        val pick = ColorPick(act, t.divider, { x -> val b = before ?: look.also { before = it }; look = b.painted(x); refresh(false) }, ::keep)
        val ideas = LinearLayout(act).apply { setPadding(dp(8), 0, dp(8), 0) }; val warn = p.label("", 13f, t.danger).apply { setPadding(dp(16), 0, dp(16), dp(12)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        p.add(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(14), dp(4)); addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(state) }, LinearLayout.LayoutParams(0, -2, 1f)); addView(auto, LinearLayout.LayoutParams(-2, dp(36))); addView(code, LinearLayout.LayoutParams(-2, dp(36)).apply { marginStart = dp(8) }) })
            addView(pick, LinearLayout.LayoutParams(-1, -2)); addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(ideas) }, LinearLayout.LayoutParams(-1, dp(52))); addView(warn) })

        fun live(f: (Look) -> Look) { val b = before ?: look.also { before = it }; look = f(b); refresh(true) }
        if (!more) { p.section("更多"); p.row("高级设置", "逐个部位选色，调整体深浅和按键圆角，单独改浅色或深色") { more = true; act.show() } }
        else p.section("整套一起调"); val shade: SeekBar? = if (!more) null else p.slider("整体深浅", 0, 100, 1, 0, { "$it" }, { v -> live { it.shade(v / 100f, half) } }) { keep() }
        val round: SeekBar? = if (!more) null else p.slider("按键圆角", 0, 24, 1, l.radius.toInt(), { if (it == 0) "直角" else "$it" }, { v -> live { it.copy(radius = v.toFloat()) } }) { keep() }
        val again = if (!more) null else p.row("重新生成这一半", "放弃在这一半单独改过的颜色") { set(look.copy(tweak = emptyMap())) }
        val swap = if (!more) null else p.row("以这一半为准", "另一半改为由它自动生成") { set(look.copy(dark = half, own = Part.entries.associateWith { look.half(half)[it.ordinal] }, tweak = emptyMap())) }
        if (more) p.row("只用一个主题色", "收起高级设置。只留下背景的颜色，其余部位和另一半都重新自动搭配") { if (!look.plain) set(look.from(look.half(half)[0], half)); more = false; act.show() }
        p.section("这套配色"); if (Prefs.look != l.id) p.row("使用这套配色") { Prefs.look = l.id; act.toast("已换上「${look.name}」"); act.show() }
        p.row("名称", null, l.name) { ask("名称", look.name, "") { s -> if (s.isNotBlank()) { set(look.copy(name = s.trim().take(24))); act.show() } } }
        p.row("复制一份") { edit(look) }; p.row("导出为文件", "可以发给别人，或在另一台手机上导入") { @Suppress("DEPRECATION") act.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "${look.name}.json"), 6) }
        p.row("删除") { p.confirm("删除「${look.name}」？", if (Prefs.look == look.id) "正在使用这套配色，删除后换回${if (wallpaper && Prefs.dynamicColor) WALL else PLAIN}。" else "无法恢复。", "删除") { val i = look.id; act.back(); Looks.delete(i); act.retheme(); act.show() } }

        refresh = { moved -> // [moved]: something else than the colour field changed the colour
            val now = look.half(half); val x = now[part.ordinal]; val own = part in look.chosen(half)
            big.set(Theme(act, look, half, false)); big.part = if (more) part else null; for (s in sides) s.show(); for (s in swatches) s.show(now[s.part.ordinal]); if (moved) { pick.set(x); ideas(ideas, p, x) }
            title.text = if (more) part.title else "主题色"; state.text = if (!more) (if (half == look.dark) "就是键盘背景，其余自动搭配" else "在这里选色，另一半会跟着重新生成") else if (own) "自己选的" else if (half == look.dark) "自动搭配" else "自动生成"; code.text = Look.hex(x); auto.visibility = if (more && own) View.VISIBLE else View.GONE
            // Only what someone chose can clash: the rest makes way.
            val bad = Part.entries.filter { k -> k.text && k.on.any { Tone.contrast(now[k.ordinal], now[it.ordinal]) < k.clear - 1.2f } }; warn.visibility = if (bad.isEmpty()) View.GONE else View.VISIBLE; warn.text = bad.joinToString("、", postfix = "和底色太接近，可能看不清。") { "“${it.title}”" }
            if (before == null) { shade?.progress = Math.round(Tone.of(now[0]).l * 100); round?.progress = look.radius.toInt() }; back.alpha = if (undo.isEmpty()) .3f else 1f; back.isEnabled = undo.isNotEmpty()
            if (again != null) shown(again, half != look.dark && look.tweak.isNotEmpty()); if (swap != null) shown(swap, half != look.dark)
        }
        refresh(true)
    }
    /** A row, with the line above it. */
    private fun shown(v: View, on: Boolean) { val g = v.parent as ViewGroup; val i = g.indexOfChild(v); for (x in listOf(v, g.getChildAt(i - 1))) x.visibility = if (on) View.VISIBLE else View.GONE }
    private fun <T> ArrayList<T>.removeLastOrNull2(): T? = if (isEmpty()) null else removeAt(size - 1)
    /** The finger is up: worth remembering. */
    private fun keep() { val b = before ?: return; before = null; if (b !== look) { undo += b; if (undo.size > 100) undo.removeAt(0); Looks.save(look) }; refresh(true) }
    /** With [c] for the chosen part, or for everything. */
    private fun Look.painted(c: Int) = if (more) with(part, c, half) else from(c, half)
    private fun set(n: Look) { if (before == null) before = look; look = n; keep() }

    /** Small, beside each other: the half being worked on is marked, the other one keeps up. */
    private inner class Side(p: Page, val night: Boolean) {
        private val t = p.theme; private val mini = LookPreview(act, Theme(act, look, night, false)); private val sub = p.label("", 12f, t.textDim); private val back = GradientDrawable().apply { setColor(t.card); cornerRadius = dp(14f) }
        val view = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(7), dp(7), dp(7), dp(7)); background = RippleDrawable(ColorStateList.valueOf(t.press), back, null); addView(mini.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, dp(84), ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, 0, 0); addView(p.label(if (night) "深色" else "浅色", 14f, t.text).apply { typeface = medium }); addView(sub) }, LinearLayout.LayoutParams(0, -2, 1f)); setOnClickListener { half = night; refresh(true) } }
        fun show() { mini.set(Theme(act, look, night, false)); val on = half == night; back.setStroke(dp(2), if (on) t.link else t.card); view.isSelected = on; sub.text = if (night == look.dark) "设计的一半" else if (look.tweak.isEmpty()) "自动生成" else "自动生成，改过 ${look.tweak.size} 处" }
    }
    private inner class Swatch(p: Page, val part: Part) {
        private val t = p.theme; private val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL }; private val ring = GradientDrawable().apply { shape = GradientDrawable.OVAL }; private val name = p.label(part.title, 11.5f, t.text).apply { gravity = Gravity.CENTER; isSingleLine = true }
        val view = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(5), 0, dp(6)); background = RippleDrawable(ColorStateList.valueOf(t.press), null, GradientDrawable().apply { setColor(-1); cornerRadius = dp(12f) })
            addView(FrameLayout(act).apply { background = ring; addView(View(act).apply { background = dot }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)) }, dp(38), dp(38)); addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) }); setOnClickListener { this@LookPages.part = part; refresh(true) } }
        /** Those that find their own colour are named in grey. */
        fun show(c: Int) { val on = this@LookPages.part == part; dot.setColor(c); dot.setStroke(maxOf(1, dp(1)), t.text and 0xFFFFFF or 0x33000000); ring.setStroke(dp(2), if (on) t.link else 0); val own = part in look.chosen(half); name.setTextColor(if (on) t.link else if (own) t.text else t.textDim); view.isSelected = on; view.contentDescription = part.title + if (own) "" else "，自动" }
    }
    /** Twelve hues as light and as strong as suits the part, after white, grey and black. For the one colour of everything, stronger ones as well. */
    private fun ideas(v: LinearLayout, p: Page, now: Int) {
        val night = Tone.dark(look.half(half)[0]); val strong = part == Part.ACCENT || part == Part.TRAIL; val b = Tone.of(now)
        val l = if (strong) (if (night) .8f else .56f) else if (part.text) (if (Tone.dark(look.half(half)[part.on[0].ordinal])) .88f else .36f) else b.l.coerceIn(if (night) .2f else .86f, if (night) .45f else .96f); val s = if (strong) .15f else if (part.text) .08f else if (night) .05f else .045f
        val all = listOf(-1, Tone(l, 0f, 0f).argb(), 0xFF000000.toInt()) + List(12) { Tone(l, s, it * .5236f + .35f).argb() } + if (more) emptyList() else List(12) { Tone(if (night) .42f else .72f, .15f, it * .5236f + .35f).argb() }
        v.removeAllViews(); for (c in all) v.addView(FrameLayout(act).apply { contentDescription = Look.hex(c); addView(View(act).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); setStroke(maxOf(1, dp(1)), p.theme.text and 0xFFFFFF or 0x33000000) } }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)); setOnClickListener { set(look.painted(c)) } }, dp(44), dp(46))
    }
    private fun type() = ask(if (more) "${part.title}的色号" else "主题色的色号", Look.hex(look.half(half)[part.ordinal]), "#RRGGBB") { s -> val c = Look.hex(s); if (c == null) act.toast("请输入 6 位色号，例如 #3F6FD8") else set(look.painted(c)) }
    private fun ask(title: String, now: String, hint: String, f: (String) -> Unit) { val e = EditText(act).apply { setText(now); this.hint = hint; isSingleLine = true; selectAll() }; AlertDialog.Builder(act).setTitle(title).setView(LinearLayout(act).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) }).setPositiveButton("确定") { _, _ -> f(e.text.toString()) }.setNegativeButton("取消", null).show() }

    /** A file was chosen: to read a set from, or to write this one to. */
    fun file(req: Int, u: Uri) { try {
        if (req == 6) { act.contentResolver.openOutputStream(u, "wt")!!.use { it.write(look.toJson().apply { remove("id") }.toString(2).toByteArray()) }; act.toast("已导出") }
        else { val s = act.contentResolver.openInputStream(u)!!.use { with(act) { String(it.readNBytesCompat(1 shl 16)) } }; val l = Looks.fresh(Look.fromJson(try { JSONObject(s) } catch (_: Exception) { throw java.io.IOException("这不是配色文件") })); Looks.save(l); Prefs.look = l.id; act.retheme(); act.show(); act.toast("已导入「${l.name}」") } } catch (e: Exception) { act.toast("失败：${e.message ?: "文件无法读取"}") } }

    private companion object { const val WALL = "壁纸配色"; const val PLAIN = "默认" }
}
