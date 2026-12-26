package dev.typemore.ime.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import dev.typemore.ime.Prefs
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Row
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.baseline
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.ellipsize
import dev.typemore.ime.ui.nudge
import dev.typemore.ime.ui.textPaint

/** Tap a key on the picture of the keyboard, change it below. Drag a key onto another to swap them. */
class LayoutEditorActivity : Activity() {
    private lateinit var theme: Theme; private lateinit var name: String; private lateinit var id: String; private lateinit var kind: Layout.Kind; private var units = 10f
    private var rows: List<Row> = emptyList(); private var r = 0; private var k = 0; private var split = false; private val undo = ArrayList<List<Row>>(); private lateinit var view: Preview; private var saved: List<Row> = emptyList(); private var scrollY = 0

    override fun onCreate(b: Bundle?) { super.onCreate(b); Prefs.init(this); theme = Theme(this); Page.bars(this, theme); val l = Layouts.custom(this).find { it.id == intent.getStringExtra("id") } ?: run { finish(); return }
        id = l.id; name = l.name; kind = l.kind; units = l.units; rows = l.rows; saved = rows; b?.getString("draft")?.let { d -> runCatching { rows = Layout.fromJson(org.json.JSONObject(d)).rows } }; view = Preview(this); show() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); if (rows.isNotEmpty()) o.putString("draft", layout().toJson().toString()) }
    @Suppress("OVERRIDE_DEPRECATION") override fun onBackPressed() { if (rows === saved) finish() else AlertDialog.Builder(this).setTitle("保存修改？").setPositiveButton("保存") { _, _ -> if (save()) finish() }.setNegativeButton("不保存") { _, _ -> finish() }.setNeutralButton("继续编辑", null).show() }
    @Suppress("DEPRECATION") private val guard = BackGuard(this) { onBackPressed() }
    private fun layout() = Layout(id, name, kind, rows, units, true)
    private fun key() = rows[r].keys[k]
    private fun change(n: List<Row>) { undo += rows; if (undo.size > 60) undo.removeAt(0); rows = n; r = r.coerceIn(rows.indices); k = k.coerceIn(rows[r].keys.indices); show() }
    private fun row(f: (Row) -> Row) = change(rows.mapIndexed { i, x -> if (i == r) f(x) else x })
    private fun edit(f: (Key) -> Key) = row { x -> Row(x.keys.mapIndexed { i, y -> if (i == k) f(y) else y }, x.split, x.h) }
    private fun save(): Boolean = try { val ok = Layout.fromJson(layout().toJson()); Layouts.save(this, ok); saved = rows; guard.on = false; Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show(); true } catch (e: Exception) { Toast.makeText(this, e.message ?: "布局无效", Toast.LENGTH_LONG).show(); false }
    private fun ask(title: String, now: String, hint: String, f: (String) -> Unit) { val e = android.widget.EditText(this).apply { setText(now); this.hint = hint; setSelection(text.length) }; AlertDialog.Builder(this).setTitle(title).setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) }).setPositiveButton("确定") { _, _ -> f(e.text.toString()) }.setNegativeButton("取消", null).show() }

    private var page: Page? = null
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (page != null) show() }
    private fun show() {
        page?.let { scrollY = it.scroll }; (view.parent as? android.view.ViewGroup)?.removeView(view); val p = Page(this, theme, name) { @Suppress("DEPRECATION") onBackPressed() }; page = p
        // On a phone on its side the keys go beside their settings: above them they would take most of the height.
        val c = resources.configuration; if (c.screenWidthDp >= 600 && c.screenHeightDp < 600) { val s = p.list.parent as View; p.root.removeView(s); p.root.addView(LinearLayout(this).apply { addView(view, LinearLayout.LayoutParams(0, dp(230), 1f)); addView(s, LinearLayout.LayoutParams(0, -1, 1f)) }, LinearLayout.LayoutParams(-1, 0, 1f)) } else p.root.addView(view, 1, LinearLayout.LayoutParams(-1, dp(230))); view.rebuild(); val x = key(); guard.on = rows !== saved
        p.section("选中的键"); val codes = K.names.keys.toList(); p.choice("功能", null, K.names.values.toList(), codes.indexOf(x.code)) { i -> edit { it.copy(code = codes[i], label = if (codes[i] == K.TEXT) it.text else "") } }
        if (x.code == K.TEXT) p.row("输入的内容", "可以是一个字、一个词或一段话", x.text) { ask("输入的内容", x.text, "") { s -> if (s.isNotEmpty()) edit { it.copy(text = s, label = if (it.label == it.text) s else it.label) } } }
        p.row("显示的文字", null, x.label.ifEmpty { "默认图标" }) { ask("显示的文字", x.label, "留空用默认") { s -> edit { it.copy(label = if (s.isEmpty() && it.code == K.TEXT) it.text else s) } } }
        p.row("长按菜单", "用空格分开", x.more.joinToString(" ")) { ask("长按菜单", x.more.joinToString(" "), "例如：1 ! ①") { s -> edit { it.copy(more = s.split(' ').filter(String::isNotEmpty), hint = if (it.hint.isEmpty() || it.hint == x.more.firstOrNull()) s.split(' ').first() else it.hint) } } }
        p.row("滑动输入（左 上 右 下）", "用空格分开，用 _ 表示没有", x.flick.joinToString(" ") { it.ifEmpty { "_" } }) { ask("左 上 右 下", x.flick.joinToString(" ") { it.ifEmpty { "_" } }, "い う え お") { s -> edit { it.copy(flick = s.split(' ').filter(String::isNotEmpty).take(4).map { c -> if (c == "_") "" else c }) } } }
        p.slider("宽度", 5, 60, 1, (x.w * 10).toInt(), { "${it / 10f}" }) { v -> edit { it.copy(w = v / 10f) } }
        p.toggle("分体时两侧重复", "需要是左右分界处的键", x.dup) { v -> edit { it.copy(dup = v) } }; p.toggle("自动占满剩余宽度", "一般用于空格", x.stretch) { v -> edit { it.copy(stretch = v) } }
        p.section("键的位置"); p.row("在左边加一个键") { row { a -> Row(a.keys.toMutableList().also { it.add(k, Key(text = "、")) }, a.split.let { if (it > k) it + 1 else it }, a.h) } }; p.row("在右边加一个键") { val at = k + 1; row { a -> Row(a.keys.toMutableList().also { it.add(at, Key(text = "、")) }, a.split.let { if (it >= at) it + 1 else it }, a.h) }; k = at; show() }
        p.row("删除这个键") { if (rows[r].keys.size > 1) row { a -> Row(a.keys.filterIndexed { i, _ -> i != k }, a.split.let { if (it > k) it - 1 else it }, a.h) } }
        p.section("这一行"); p.slider("左右分界（左半几个键）", 0, rows[r].keys.size, 1, rows[r].split.let { if (it < 0) rows[r].keys.size / 2 else it }, { "$it" }) { v -> row { Row(it.keys, v, it.h) } }; p.slider("行高", 5, 16, 1, (rows[r].h * 10).toInt(), { "${it * 10}%" }) { v -> row { Row(it.keys, it.split, v / 10f) } }
        p.row("在下面加一行") { if (rows.size < 8) { change(rows.toMutableList().also { it.add(r + 1, Row(List(10) { i -> Key(text = "1234567890"[i].toString()) }, 5)) }) } }; p.row("上移") { if (r > 0) { val n = rows.toMutableList(); val t = n[r]; n[r] = n[r - 1]; n[r - 1] = t; r--; change(n) } }; p.row("删除这一行") { if (rows.size > 1) change(rows.filterIndexed { i, _ -> i != r }) }
        p.section("整个布局"); p.row("名称", null, name) { ask("名称", name, "") { s -> if (s.isNotBlank()) { name = s.trim().take(40); saved = emptyList(); show() } } }; p.toggle("预览左右分体", null, split) { split = it; view.rebuild() }; p.slider("每行标准宽度", 30, 200, 5, (units * 10).toInt(), { "${it / 10f}" }) { units = it / 10f; saved = emptyList(); show() }
        if (undo.isNotEmpty()) p.button("撤销上一步", false) { rows = undo.removeAt(undo.size - 1); r = r.coerceIn(rows.indices); k = k.coerceIn(rows[r].keys.indices); show() }; p.button("保存") { save() }
        p.scroll = scrollY; setContentView(p.root); p.root.requestApplyInsets()
    }

    private inner class Preview(ctx: Context) : View(ctx) {
        private var g: Geometry? = null; private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val text = textPaint(dp(15f)); private var from: Key? = null; private var dx = 0f; private var dy = 0f; private var x0 = 0f; private var y0 = 0f
        fun rebuild() { if (width > 0) g = Geometry.build(layout(), width - dp(12f), height - dp(12f), 0f, width - dp(12f), if (split) width * .2f else 0f, true, false); invalidate() }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = rebuild()
        override fun onDraw(c: Canvas) { val gg = g ?: return; val sel = key(); c.translate(dp(6f), dp(6f)); for (x in gg.cells) if (x.key !== from) cell(c, x.key, x.l, x.t, x.r, x.b, x.key === sel); val f = from; if (f != null) gg.cells.first { it.key === f }.let { cell(c, f, it.l + dx, it.t + dy, it.r + dx, it.b + dy, true) } }
        private fun cell(c: Canvas, k: Key, l: Float, t: Float, r: Float, b: Float, sel: Boolean) { val m = dp(1.8f); fill.color = if (sel) theme.accent else if (k.code == K.TEXT || k.code == K.SPACE) theme.key else theme.keyFn; c.drawRoundRect(l + m, t + m, r - m, b - m, dp(7f), dp(7f), fill); text.color = if (sel) theme.onAccent else if (k.code == K.TEXT || k.code == K.SPACE) theme.onKey else theme.onFn; val s = k.label.ifEmpty { if (k.code == K.TEXT) k.text else K.names[k.code] ?: "" }; text.textSize = if (s.length > 2) dp(10f) else dp(15f); c.drawText(text.ellipsize(s, r - l - dp(4f)), (l + r) / 2 + text.nudge(s), text.baseline((t + b) / 2), text) }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { val gg = g ?: return false; val x = e.x - dp(6f); val y = e.y - dp(6f)
            fun find(key: Key) { for ((i, a) in rows.withIndex()) { val j = a.keys.indexOfFirst { it === key }; if (j >= 0) { r = i; k = j } } }
            fun at() = gg.cells.minByOrNull { it.dist(x, y) }?.key
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = x; y0 = y; at()?.let { find(it) }; invalidate() }
                MotionEvent.ACTION_MOVE -> { dx = x - x0; dy = y - y0; if (from == null && dx * dx + dy * dy > dp(12f) * dp(12f)) from = key(); invalidate() }
                MotionEvent.ACTION_UP -> { val f = from; from = null; val t = at(); if (f != null && t != null && t !== f) { val n = rows.map { a -> Row(a.keys.map { q -> if (q === f) t else if (q === t) f else q }, a.split, a.h) }; change(n); find(f); invalidate(); post { show() } } else show() }
                MotionEvent.ACTION_CANCEL -> { from = null; invalidate() } }; return true }
    }
}
