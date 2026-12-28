package dev.typemore.ime.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import dev.typemore.ime.Form
import dev.typemore.ime.Lang
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.layout.Block
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Row
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.baseline
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.ellipsize
import dev.typemore.ime.ui.nudge
import dev.typemore.ime.ui.textPaint

private typealias Halves = Pair<List<Block>, List<Block>>

/** Tap a key on the picture of the keyboard, change it below. Drag a key onto another to swap them. */
class LayoutEditorActivity : Activity() {
    private lateinit var theme: Theme; private lateinit var name: String; private lateinit var id: String; private lateinit var kind: Layout.Kind; private var units = 10f
    private var rows: List<Row> = emptyList(); private var r = 0; private var k = 0; private var split = false; private var halves: Halves? = null; private val undo = ArrayList<Pair<List<Row>, Halves?>>(); private lateinit var view: Preview; private var saved: List<Row> = emptyList(); private var scrollY = 0

    override fun onCreate(b: Bundle?) { super.onCreate(b); Prefs.init(this); theme = Theme(this); Page.bars(this, theme)
        val given = intent.getStringExtra("layout")?.let { d -> runCatching { Layout.fromJson(org.json.JSONObject(d)) }.getOrNull() }; val l = Layouts.custom(this).find { it.id == intent.getStringExtra("id") } ?: given ?: run { finish(); return }
        id = l.id; name = l.name; kind = l.kind; units = l.units; rows = l.rows; halves = l.halves; r = intent.getIntExtra("r", 0).coerceIn(rows.indices); k = intent.getIntExtra("k", 0).coerceIn(rows[r].keys.indices); saved = rows; b?.getString("draft")?.let { d -> runCatching { Layout.fromJson(org.json.JSONObject(d)).let { rows = it.rows; halves = it.halves } } }; view = Preview(this); show() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); if (rows.isNotEmpty()) o.putString("draft", layout().toJson().toString()) }
    @Suppress("OVERRIDE_DEPRECATION") override fun onBackPressed() { if (rows === saved) finish() else AlertDialog.Builder(this).setTitle(str(S.editor_keep)).setPositiveButton(str(S.save)) { _, _ -> if (save()) finish() }.setNegativeButton(str(S.editor_drop)) { _, _ -> finish() }.setNeutralButton(str(S.editor_stay), null).show() }
    @Suppress("DEPRECATION") private val guard = BackGuard(this) { onBackPressed() }
    private fun layout() = Layout(id, name, kind, rows, units, true, halves)
    private fun key() = rows[r].keys[k]
    /** The two hands of a split keyboard may have other rows made of the same keys; they lose them once there are more or fewer keys. */
    private fun change(n: List<Row>, h: Halves? = null) { undo += rows to halves; halves = h; if (undo.size > 60) undo.removeAt(0); rows = n; r = r.coerceIn(rows.indices); k = k.coerceIn(rows[r].keys.indices); show() }
    private fun row(h: Halves? = null, f: (Row) -> Row) = change(rows.mapIndexed { i, x -> if (i == r) f(x) else x }, h)
    private fun edit(f: (Key) -> Key) { val was = key(); val now = f(was); row(swapped(was to now)) { x -> Row(x.keys.mapIndexed { i, y -> if (i == k) now else y }, x.split, x.h, x.tuck) } }
    /** Both halves with other keys in the places of some. How wide a key is there stays. */
    private fun swapped(vararg by: Pair<Key, Key>): Halves? { fun key(q: Key): Key { val n = by.firstOrNull { (a, _) -> a.code == q.code && a.text == q.text && a.label == q.label }?.second ?: return q; return n.copy(w = q.w, dup = q.dup, stretch = q.stretch) }
        fun half(l: List<Block>) = l.map { b -> Block(b.rows.map { x -> Row(x.keys.map(::key), x.split, x.h, x.tuck) }, b.units, b.at, b.w, b.bleed) }
        return halves?.let { half(it.first) to half(it.second) } }
    private fun save(): Boolean = try { val ok = Layout.fromJson(layout().toJson()); Layouts.save(this, ok); intent.getStringExtra("form")?.let { f -> Prefs.setLayoutId(Form.valueOf(f), intent.getBooleanExtra("inner", false), id) }; saved = rows; guard.on = false; Toast.makeText(this, str(S.saved), Toast.LENGTH_SHORT).show(); true } catch (e: Exception) { Toast.makeText(this, e.message ?: str(S.layout_bad), Toast.LENGTH_LONG).show(); false }
    private fun ask(title: String, now: String, hint: String, f: (String) -> Unit) { val e = android.widget.EditText(this).apply { setText(now); this.hint = hint; setSelection(text.length) }; AlertDialog.Builder(this).setTitle(title).setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) }).setPositiveButton(str(S.ok)) { _, _ -> f(e.text.toString()) }.setNegativeButton(str(S.cancel), null).show() }

    private var page: Page? = null
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (page != null) show() }
    private fun show() {
        page?.let { scrollY = it.scroll }; (view.parent as? android.view.ViewGroup)?.removeView(view); val p = Page(this, theme, name) { @Suppress("DEPRECATION") onBackPressed() }; page = p
        // On a phone on its side the keys go beside their settings: above them they would take most of the height.
        val c = resources.configuration; if (c.screenWidthDp >= 600 && c.screenHeightDp < 600) { val s = p.list.parent as View; p.root.removeView(s); p.root.addView(LinearLayout(this).apply { addView(view, LinearLayout.LayoutParams(0, dp(230), 1f)); addView(s, LinearLayout.LayoutParams(0, -1, 1f)) }, LinearLayout.LayoutParams(-1, 0, 1f)) } else p.root.addView(view, 1, LinearLayout.LayoutParams(-1, dp(230))); view.rebuild(); val x = key(); guard.on = rows !== saved
        p.section(str(S.editor_key)); val codes = (K.names.keys - K.WIDGETS).toList(); p.choice(str(S.editor_does), null, codes.map(K::name), codes.indexOf(x.code)) { i -> edit { it.copy(code = codes[i], label = if (codes[i] == K.TEXT) it.text else "") } }
        if (x.code == K.TEXT) p.row(str(S.editor_text), null, x.text) { ask(str(S.editor_text), x.text, "") { s -> if (s.isNotEmpty()) edit { it.copy(text = s, label = if (it.label == it.text) s else it.label) } } }
        p.row(str(S.editor_label), null, x.label.ifEmpty { str(S.editor_label_none) }) { ask(str(S.editor_label), x.label, str(S.editor_label_hint)) { s -> edit { it.copy(label = if (s.isEmpty() && it.code == K.TEXT) it.text else s) } } }
        p.row(str(S.editor_more), null, x.more.joinToString(" ")) { ask(str(S.editor_more), x.more.joinToString(" "), str(S.editor_more_hint)) { s -> edit { it.copy(more = s.split(' ').filter(String::isNotEmpty), hint = if (it.hint.isEmpty() || it.hint == x.more.firstOrNull()) s.split(' ').first() else it.hint) } } }
        p.row(str(S.editor_flick), null, x.flick.joinToString(" ") { it.ifEmpty { "_" } }) { ask(str(S.editor_flick_title), x.flick.joinToString(" ") { it.ifEmpty { "_" } }, "い う え お") { s -> edit { it.copy(flick = s.split(' ').filter(String::isNotEmpty).take(4).map { c -> if (c == "_") "" else c }) } } }
        p.slider(str(S.editor_width), 5, 60, 1, (x.w * 10).toInt(), { "${it / 10f}" }) { v -> edit { it.copy(w = v / 10f) } }
        p.toggle(str(S.editor_dup), str(S.editor_dup_sub), x.dup) { v -> edit { it.copy(dup = v) } }; p.toggle(str(S.editor_stretch), null, x.stretch) { v -> edit { it.copy(stretch = v) } }
        p.section(str(S.editor_place)); p.row(str(S.editor_add_left)) { row { a -> Row(a.keys.toMutableList().also { it.add(k, Key(text = "、")) }, a.split.let { if (it > k) it + 1 else it }, a.h, a.tuck) } }; p.row(str(S.editor_add_right)) { val at = k + 1; row { a -> Row(a.keys.toMutableList().also { it.add(at, Key(text = "、")) }, a.split.let { if (it >= at) it + 1 else it }, a.h, a.tuck) }; k = at; show() }
        p.row(str(S.editor_remove)) { if (rows[r].keys.size > 1) row { a -> Row(a.keys.filterIndexed { i, _ -> i != k }, a.split.let { if (it > k) it - 1 else it }, a.h, a.tuck) } }
        p.section(str(S.editor_row)); p.slider(str(S.editor_split), 0, rows[r].keys.size, 1, rows[r].split.let { if (it < 0) rows[r].keys.size / 2 else it }, { "$it" }) { v -> row(halves) { Row(it.keys, v, it.h, it.tuck) } }; p.slider(str(S.editor_height), 5, 16, 1, (rows[r].h * 10).toInt(), { "${it * 10}%" }) { v -> row(halves) { Row(it.keys, it.split, v / 10f, it.tuck) } }
        p.row(str(S.editor_row_add)) { if (rows.size < 8) { change(rows.toMutableList().also { it.add(r + 1, Row(List(10) { i -> Key(text = "1234567890"[i].toString()) }, 5)) }) } }; p.row(str(S.editor_row_up)) { if (r > 0) { val n = rows.toMutableList(); val t = n[r]; n[r] = n[r - 1]; n[r - 1] = t; r--; change(n, halves) } }; p.row(str(S.editor_row_remove)) { if (rows.size > 1) change(rows.filterIndexed { i, _ -> i != r }) }
        p.section(str(S.editor_whole)); p.row(str(S.name), null, name) { ask(str(S.name), name, "") { s -> if (s.isNotBlank()) { name = s.trim().take(40); saved = emptyList(); show() } } }; p.toggle(str(S.editor_split_view), null, split) { split = it; view.rebuild() }; p.slider(str(S.editor_units), 30, 200, 5, (units * 10).toInt(), { "${it / 10f}" }) { units = it / 10f; saved = emptyList(); show() }
        if (undo.isNotEmpty()) p.button(str(S.editor_undo), false) { undo.removeAt(undo.size - 1).let { (a, h) -> rows = a; halves = h }; r = r.coerceIn(rows.indices); k = k.coerceIn(rows[r].keys.indices); show() }; p.button(str(S.save)) { save() }
        p.scroll = scrollY; setContentView(p.root); p.root.requestApplyInsets()
    }

    companion object {
        /** To change key [k] of [l], which is what [lang] is typed on. One that came with the app is copied, and once that is saved it takes its place on this screen. */
        fun ask(c: Context, l: Layout, lang: Int, p: Posture, k: Key): Intent { val i = Intent(c, LayoutEditorActivity::class.java); fun same(a: Key) = a.code == k.code && a.text == k.text && a.label == k.label
            val r = l.rows.indexOfFirst { x -> x.keys.any { it === k } }.let { if (it >= 0) it else l.rows.indexOfFirst { x -> x.keys.any(::same) } }; if (r >= 0) i.putExtra("r", r).putExtra("k", l.rows[r].keys.run { indexOfFirst { it === k }.let { if (it >= 0) it else indexOfFirst(::same) } })
            if (l.custom) return i.putExtra("id", l.id); val f = Form.of(lang, p); return i.putExtra("layout", Layouts.own(l, str(S.mine, Layouts.standard(f).title)).toJson().toString()).putExtra("form", f.name).putExtra("inner", p.inner) }
    }

    private inner class Preview(ctx: Context) : View(ctx) {
        private var g: Geometry? = null; private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val text = textPaint(dp(15f)); private var from: Key? = null; private var dx = 0f; private var dy = 0f; private var x0 = 0f; private var y0 = 0f
        fun rebuild() { if (width > 0) g = Geometry.build(layout(), width - dp(12f), height - dp(12f), 0f, width - dp(12f), if (split) width * .2f else 0f, true, false); invalidate() }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = rebuild()
        override fun onDraw(c: Canvas) { val gg = g ?: return; val sel = key(); c.translate(dp(6f), dp(6f)); for (x in gg.cells) if (x.key !== from) cell(c, x.key, x.l, x.t, x.r, x.b, x.key === sel); val f = from; if (f != null) gg.cells.first { it.key === f }.let { cell(c, f, it.l + dx, it.t + dy, it.r + dx, it.b + dy, true) } }
        private fun cell(c: Canvas, k: Key, l: Float, t: Float, r: Float, b: Float, sel: Boolean) { val m = dp(1.8f); fill.color = if (sel) theme.accent else if (k.code == K.TEXT || k.code == K.SPACE) theme.key else theme.keyFn; c.drawRoundRect(l + m, t + m, r - m, b - m, dp(7f), dp(7f), fill); text.color = if (sel) theme.onAccent else if (k.code == K.TEXT || k.code == K.SPACE) theme.onKey else theme.onFn; val s = k.label.ifEmpty { if (k.code == K.TEXT) k.text else K.name(k.code) }; text.textSize = if (s.length > 2) dp(10f) else dp(15f); c.drawText(text.ellipsize(s, r - l - dp(4f)), (l + r) / 2 + text.nudge(s), text.baseline((t + b) / 2), text) }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { val gg = g ?: return false; val x = e.x - dp(6f); val y = e.y - dp(6f)
            fun find(key: Key) { for ((i, a) in rows.withIndex()) { val j = a.keys.indexOfFirst { it === key }; if (j >= 0) { r = i; k = j } } }
            fun at() = gg.cells.minByOrNull { it.dist(x, y) }?.key
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = x; y0 = y; at()?.let { find(it) }; invalidate() }
                MotionEvent.ACTION_MOVE -> { dx = x - x0; dy = y - y0; if (from == null && dx * dx + dy * dy > dp(12f) * dp(12f)) from = key(); invalidate() }
                MotionEvent.ACTION_UP -> { val f = from; from = null; val t = at(); if (f != null && t != null && t !== f) { val n = rows.map { a -> Row(a.keys.map { q -> if (q === f) t else if (q === t) f else q }, a.split, a.h, a.tuck) }; change(n, swapped(f to t, t to f)); find(f); invalidate(); post { show() } } else show() }
                MotionEvent.ACTION_CANCEL -> { from = null; invalidate() } }; return true }
    }
}
