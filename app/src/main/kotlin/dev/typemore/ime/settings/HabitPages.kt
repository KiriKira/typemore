package dev.typemore.ime.settings

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.widget.LinearLayout
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.engine.Native
import dev.typemore.ime.ime.Habits
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Geometry
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.Form
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.str
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.TouchModel
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.textPaint
import java.util.concurrent.Executors
import kotlin.math.sqrt

/** What the keyboard has learned: how the keys are hit, and which words are used. */
class HabitPages(private val act: SettingsScreen) {
    fun touch(p: Page) {
        TypemoreService.saved { act.runOnUiThread { if (act.showing(p) && state() != seen) act.show(false) } }; seen = state()
        p.toggle(str(S.adapt), str(S.adapt_sub), Prefs.adapt) { Prefs.adapt = it }
        val now = Habits.over(7); val was = Habits.over(7, 7); fun part(a: Int, b: Int) = "%.1f%%".format(100f * a / b)
        if (now.keys >= FEW || now.picks >= FEW) { p.section(str(S.habit_week))
            if (now.keys >= FEW) p.row(str(S.habit_back), if (was.keys >= FEW) str(S.habit_before, part(was.back, was.keys)) else null, part(now.back, now.keys), f = null)
            if (now.picks >= FEW) p.row(str(S.habit_first), if (was.picks >= FEW) str(S.habit_before, part(was.first, was.picks)) else null, part(now.first, now.picks), f = null) }
        val all = TouchModel.known().sortedWith(compareBy({ k -> Posture.entries.indexOfFirst { k.startsWith(it.id) } }, { it }))
        if (all.isEmpty()) p.note(str(S.touch_none))
        for (k in all) { val m = TouchModel.read(k); p.section(title(k))
            if ((0 until 26).any { m.n[it] > 0 }) p.add(TouchMap(act, p.theme, Layouts.standard(Form.ENGLISH), m)); if ((26 until TouchModel.KEYS).any { m.n[it] > 0 }) p.add(TouchMap(act, p.theme, Layouts.standard(Form.ZHUYIN), m)) }
        val slips = TouchModel.slips().entries.filter { it.value > 1 }.sortedByDescending { it.value }.take(8)
        if (slips.isNotEmpty()) { p.section(str(S.touch_slips)); for (s in slips) p.row(str(S.touch_slip, TouchModel.name(s.key / TouchModel.KEYS), TouchModel.name(s.key % TouchModel.KEYS)), null, str(S.touch_times, s.value), f = null) }
        val h = Habits.sounds(); val mix = h.mixed.indices.filter { h.mixed[it] > 1 }.sortedByDescending { h.mixed[it] }; if (mix.isNotEmpty()) { p.section(str(S.touch_sounds)); for (i in mix) p.row(SettingsScreen.FUZZY[i], null, str(S.touch_of, h.mixed[i], h.seen[i]), f = null) }
        if (all.isNotEmpty() || Prefs.days.isNotEmpty() || Prefs.sounds.isNotEmpty()) { p.section(str(S.touch_data)); p.row(str(S.touch_clear)) { p.confirm(str(S.touch_clear_ask), str(S.touch_clear_msg), str(S.forget_yes)) { TypemoreService.clearTouch { act.runOnUiThread { act.show(false) } } } } }
    }
    private var seen = 0; private fun state() = Prefs.sp.all.filterKeys { it.startsWith("touch_") }.hashCode()
    /** How the phone was held, the way [TypemoreService] names it. */
    private fun title(name: String): String { val k = name.removeSuffix(TouchModel.SLIDE); val p = Posture.entries.firstOrNull { k.startsWith(it.id) } ?: return k; val how = when (k.removePrefix(p.id)) { "l" -> Mode.names[Mode.LEFT]; "r" -> Mode.names[Mode.RIGHT]; "s", "b" -> Mode.names[Mode.SPLIT] + if (k.endsWith("b")) " · " + str(S.touch_bent) else ""; else -> null }; return listOfNotNull(if (Prefs.foldable || p.land || p.inner) p.title else null, how, if (k != name) str(S.glide) else null).joinToString(" · ").ifEmpty { str(S.touch_where) } }

    private val work = Executors.newSingleThreadExecutor { Thread(it, "typemore-learned") }; private var asked = 0
    fun words(p: Page) {
        val e = p.field(str(S.search), str(S.learned_hint), ""); val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }; p.list.addView(box)
        fun look() { val q = e.text.toString(); val n = ++asked; TypemoreService.saved { work.execute { val l = Native.learned(act.filesDir.path, q, MOST).lines().filter { it.isNotEmpty() }.map { it.split('\t') }.filter { it.size == 4 }; act.runOnUiThread { if (n == asked && act.showing(p)) fill(p, box, l, q.isBlank(), ::look) } } } }
        e.watch { look() }; look()
    }
    private fun fill(on: Page, box: LinearLayout, l: List<List<String>>, all: Boolean, again: () -> Unit) {
        val p = Page(act, on.theme, "", null); val v = p.list; (v.parent as android.view.ViewGroup).removeView(v); v.setPadding(0, 0, 0, 0); val (never, words) = l.partition { it[0].startsWith("!") }
        fun change(kind: String, word: String, how: Int) = work.execute { TypemoreService.instead { Native.relearn(act.filesDir.path, kind, word, how) }; act.runOnUiThread { again() } }
        if (l.isEmpty()) p.note(str(if (all) S.learned_none else S.learned_no_match))
        if (words.isNotEmpty()) { p.section(str(S.learned_words)); for ((kind, key, word) in words) p.row(word, key.takeIf { kind != "abc" }) { AlertDialog.Builder(act).setTitle(word).setItems(arrayOf(str(S.delete), str(S.learned_never))) { _, i -> change(kind, word, i) }.show() }; if (words.size == MOST) p.note(str(S.learned_most, MOST)) }
        if (never.isNotEmpty()) { p.section(str(S.learned_blocked)); for ((kind, _, word) in never) p.row(word) { AlertDialog.Builder(act).setTitle(word).setItems(arrayOf(str(S.learned_again))) { _, _ -> change(kind.drop(1), word, 2) }.show() } }
        box.removeAllViews(); box.addView(v)
    }
    companion object { private const val FEW = Habits.FEW; private const val MOST = 200 }
}

/** The letter keys, and in each of them where it is hit: the dot is the middle, two out of three touches are within the shape around it. */
class TouchMap(ctx: Context, private val theme: Theme, private val layout: Layout, private val m: TouchModel.Marks) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val text = textPaint(dp(13f)); private var g: Geometry? = null
    init { contentDescription = str(S.touch_where) }
    override fun onMeasure(w: Int, h: Int) { val x = MeasureSpec.getSize(w); setMeasuredDimension(x, (minOf(x.toFloat(), dp(480f)) / 10 * 1.25f * layout.rows.count { r -> r.keys.any { it.near != 0 } } + dp(20f)).toInt()) }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { val x = minOf(w - dp(16f), dp(480f)); val rows = layout.rows.count { r -> r.keys.any { it.near != 0 } }; g = Geometry.build(layout, w.toFloat(), (h - dp(20f)) / rows * layout.heightUnits, (w - x) / 2, (w + x) / 2, 0f, false, false) }
    override fun onDraw(c: Canvas) {
        val g = g ?: return; val cells = g.cells.filter { it.key.near != 0 }; if (cells.isEmpty()) return; c.save(); c.translate(0f, dp(10f) - cells.minOf { it.t }); val r = dp(6f); val e = dp(2f)
        for (k in cells) { fill.color = theme.bg; c.drawRoundRect(k.l + e, k.t + e, k.r - e, k.b - e, r, r, fill); text.color = theme.textDim; text.textAlign = Paint.Align.LEFT; c.drawText(TouchModel.name(TouchModel.slot(k.key.near)), k.l + e * 3, k.t + e * 2 + text.textSize * .9f, text) }
        for (k in cells) { val i = TouchModel.slot(k.key.near); if (m.n[i] < 3) continue; val x = k.cx + m.o[i * 2] * k.w; val y = k.cy + m.o[i * 2 + 1] * k.h; val a = sqrt(m.v[i * 2]) * 1.5f * k.w; val b = sqrt(m.v[i * 2 + 1]) * 1.5f * k.h
            fill.color = theme.link and 0xFFFFFF or 0x40000000; c.drawOval(x - a, y - b, x + a, y + b, fill); fill.color = theme.link; c.drawCircle(x, y, dp(2.5f), fill) }
        c.restore()
    }
}
