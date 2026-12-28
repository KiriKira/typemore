package dev.typemore.ime.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import dev.typemore.ime.Lang
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.listed
import dev.typemore.ime.str
import dev.typemore.ime.ui.Icons
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium

/**
 * From Android 16 on the system does not call onBackPressed any more. It asks here instead, and only while [on]:
 * with nothing to go back to it leaves the app by itself, and shows what is behind while the finger moves.
 */
class BackGuard(private val act: Activity, private val back: () -> Unit) {
    private var held: Any? = null
    var on = false; set(v) {
        if (Build.VERSION.SDK_INT < 33 || v == field) return; field = v; val d = act.onBackInvokedDispatcher
        if (v) held = OnBackInvokedCallback { back() }.also { d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) } else d.unregisterOnBackInvokedCallback(held as OnBackInvokedCallback)
    }
}

/** A handful of helpers instead of a UI framework: settings share the keyboard's process, so every class here costs it memory. */
class Page(val act: Activity, val theme: Theme, title: String, onBack: (() -> Unit)?) {
    private val ctx: Context = act
    val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(32)) }
    val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(theme.bg) }
    private var group: LinearLayout? = null
    val bar = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(10), dp(16), dp(6)) }

    private val scroller = ScrollView(ctx).apply { isFillViewport = true; clipToPadding = false; addView(list) }
    private val rows = HashMap<String, View>(); private val fields = ArrayList<EditText>()
    var scroll: Int
        get() = scroller.scrollY
        /** Set as soon as there is something to scroll, and before it is first seen. */
        set(y) { if (y > 0) scroller.addOnLayoutChangeListener(object : View.OnLayoutChangeListener { override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) { v.removeOnLayoutChangeListener(this); v.scrollY = y } }) }
    /** Whether the end of the page is in sight, or almost. */
    val low get() = list.height - scroller.height - scroller.scrollY < dp(80)
    /** Scrolls the page to the bottom after layout, used by the chat view. */
    fun scrollToBottom() { scroller.post { scroller.fullScroll(View.FOCUS_DOWN) } }

    init {
        if (onBack != null) bar.addView(icon(dev.typemore.ime.R.drawable.ic_chevron_left, str(S.back)) { onBack() }) else bar.addView(View(ctx), dp(12), dp(48))
        bar.addView(label(title, 23f, theme.text).apply { typeface = medium; if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, -2, 1f)); root.addView(bar)
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f)); inset(root)
    }
    fun label(s: CharSequence, size: Float, color: Int) = TextView(ctx).apply { text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(color) }
    fun icon(id: Int, desc: String, f: () -> Unit) = ImageView(ctx).apply { setImageDrawable(Icons.get(ctx, id, theme.text).constantState!!.newDrawable().mutate().apply { setTint(theme.text) }); contentDescription = desc; setPadding(dp(12), dp(12), dp(12), dp(12)); background = RippleDrawable(ColorStateList.valueOf(theme.press), null, null); setOnClickListener { f() }; layoutParams = ViewGroup.LayoutParams(dp(48), dp(48)) }
    /** Goes on where [old], the same page before it was built again, was left: what was typed there, and the cursor. */
    fun resume(old: Page) { for ((e, o) in fields.zip(old.fields)) if (e.contentDescription == o.contentDescription) { if (e.text.toString() != o.text.toString()) e.setText(o.text.toString()); if (o.hasFocus()) { e.requestFocus(); e.setSelection(o.selectionStart.coerceAtLeast(0), o.selectionEnd.coerceAtLeast(0)) } } }
    fun has(row: String) = row in rows
    /** Which of the rows with a key is open beside this page. */
    fun mark(row: String?) { for ((s, v) in rows) { val on = s == row; if (v.isSelected != on) { v.isSelected = on; v.background = rippled(if (on) theme.chip else null) } } }
    private fun rippled(fill: Int? = null) = RippleDrawable(ColorStateList.valueOf(theme.press), fill?.let { GradientDrawable().apply { setColor(it); cornerRadius = dp(13f) } }, GradientDrawable().apply { setColor(-1) }).apply { if (fill != null) setLayerInset(0, dp(5), dp(5), dp(5), dp(5)) }
    fun section(s: String) { list.addView(label(s, 13.5f, theme.link).apply { typeface = medium; setPadding(dp(8), dp(20), dp(8), dp(8)) }); group = null }
    /** Sections that are only there as long as what this returns was last told so. */
    fun part(on: Boolean, make: () -> Unit): (Boolean) -> Unit { val from = list.childCount; make(); group = null; val all = (from until list.childCount).map(list::getChildAt); return { v: Boolean -> all.forEach { it.visibility = if (v) View.VISIBLE else View.GONE } }.also { it(on) } }
    fun note(s: CharSequence) { list.addView(label(s, 13f, theme.textDim).apply { setPadding(dp(8), dp(8), dp(8), dp(4)); setLineSpacing(0f, 1.2f) }); group = null }
    /** Without a card around it. */ fun loose(v: View) { list.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) }); group = null }
    fun add(v: View) { val g = group ?: LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = GradientDrawable().apply { setColor(theme.card); cornerRadius = dp(18f) }; clipToOutline = true }.also { group = it; list.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        if (g.childCount > 0) g.addView(View(ctx).apply { setBackgroundColor(theme.divider) }, LinearLayout.LayoutParams(-1, maxOf(1, dp(.6f).toInt())).apply { marginStart = dp(16) }); g.addView(v, LinearLayout.LayoutParams(-1, -2)) }
    private fun line(title: String, sub: String?, end: View?): LinearLayout { val t = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(label(title, 16f, theme.text)); if (!sub.isNullOrEmpty()) addView(label(sub, 13f, theme.textDim).apply { setPadding(0, dp(3), 0, 0); tag = "sub" }) }
        return LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56); setPadding(dp(16), dp(11), dp(12), dp(11)); addView(t, LinearLayout.LayoutParams(0, -2, 1f)); if (end != null) addView(end) } }
    /** With a [key], it can be found again by [has] and [mark], whatever language its title is in. Without [f] it only says something. */
    fun row(title: String, sub: String? = null, value: String? = null, key: String? = null, /** In front of the title. */ lead: View? = null, f: (() -> Unit)?): View { val v = line(title, sub, if (value == null) null else label(value, 14f, theme.link).apply { tag = "value"; setPadding(dp(10), 0, dp(4), 0); maxWidth = dp(170); gravity = Gravity.END }); if (f != null) { v.background = rippled(); v.setOnClickListener { f() } }; if (lead != null) v.addView(lead, 0); add(v); if (key != null) rows[key] = v; return v }
    /**
     * A row that opens a page, with a switch of its own behind a thin line. The line is what tells it from [toggle], where all of the row is the switch,
     * so whatever has both a switch and a page is to be made with this. The switch takes everything behind the line.
     */
    fun both(title: String, sub: String?, on: Boolean, can: Boolean = true, /** In front of the line. */ extra: View? = null, /** What the switch is called for whoever cannot see the row. */ name: String = title, set: (Boolean) -> Unit, f: () -> Unit): View {
        val v = line(title, sub, null); v.getChildAt(0).setPadding(0, dp(11), dp(8), dp(11)); v.setPadding(dp(16), 0, 0, 0); if (extra != null) v.addView(extra)
        v.addView(View(ctx).apply { setBackgroundColor(theme.textDim and 0xFFFFFF or 0x66000000) }, LinearLayout.LayoutParams(maxOf(1, dp(1f).toInt()), dp(26)))
        v.addView(Switch(ctx).apply { isChecked = on; isEnabled = can; contentDescription = str(S.tr_enable, name); gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48); setPadding(dp(14), 0, dp(12), 0); setOnCheckedChangeListener { _, x -> set(x) } }, LinearLayout.LayoutParams(-2, -1))
        v.background = rippled(); v.setOnClickListener { f() }; add(v); return v
    }
    /** One of a list, which an arrow moves up. */
    fun entry(rank: Int, title: String, sub: String, warn: Boolean, on: Boolean, can: Boolean, up: (() -> Unit)?, set: (Boolean) -> Unit, f: () -> Unit) {
        val v = both(if (rank > 0) "$rank. $title" else title, sub, on && can, can, up?.let { icon(dev.typemore.ime.R.drawable.ic_expand_less, str(S.tr_up, title), it) }, title, set, f); if (warn) v.findViewWithTag<TextView>("sub").setTextColor(theme.danger)
    }
    /** Every language with a switch, in an order to be changed by dragging. The first that is on is marked as the one to start with. */
    fun languages(tell: (String) -> Unit, changed: () -> Unit) {
        val first = HashMap<Int, TextView>(); lateinit var all: Sorter; fun mark() { val f = all.order.firstOrNull { Prefs.enabled(it as Int) } ?: Lang.ZH; for ((l, v) in first) v.visibility = if (l == f) View.VISIBLE else View.GONE }
        all = Sorter(ctx, theme, ::mark) { @Suppress("UNCHECKED_CAST") (all.order as List<Int>).let { if (it != Prefs.order) Prefs.order = it } }
        for (l in Prefs.order) {
            val name = if (l == Lang.ZH) "简体中文" else Lang.names[l]; val s = Switch(ctx).apply { isChecked = Prefs.enabled(l); isClickable = false; isFocusable = false; background = null }
            val grip = icon(dev.typemore.ime.R.drawable.ic_drag_indicator, str(S.reorder, name)) {}.apply { isClickable = false }
            first[l] = label(str(S.standard), 14f, theme.link).apply { setPadding(dp(10), 0, dp(10), 0) }
            val v = line(name, null, LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; addView(first[l]); addView(s); addView(grip) }).apply { setPadding(dp(16), dp(6), dp(4), dp(6)) }
            v.setOnClickListener { val on = !Prefs.enabled(l); if (!on && Prefs.langs == 1 shl l) return@setOnClickListener tell(str(S.one_language)); Prefs.enable(l, on); s.isChecked = on; all.arrange(Prefs.order); mark(); changed(); dev.typemore.ime.engine.Dicts.prepare(ctx) }
            all.row(l, v, grip)
        }
        mark(); add(all)
    }
    fun toggle(title: String, sub: String?, on: Boolean, /** In front of the title. */ lead: View? = null, set: (Boolean) -> Unit) { val s = Switch(ctx).apply { isChecked = on; isClickable = false; isFocusable = false; background = null }; val v = line(title, sub, s); v.background = rippled(); v.setOnClickListener { s.isChecked = !s.isChecked; set(s.isChecked) }; v.contentDescription = null; if (lead != null) v.addView(lead, 0); add(v) }
    fun picture(b: android.graphics.Bitmap?) = ImageView(ctx).apply { setImageBitmap(b); layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(14) } }
    fun slider(title: String, min: Int, max: Int, step: Int, now: Int, show: (Int) -> String, /** Called all the way instead of only at the end. */ live: ((Int) -> Unit)? = null, set: (Int) -> Unit): SeekBar { val value = label(show(now), 14f, theme.link); val top = line(title, null, value).apply { minimumHeight = 0; setPadding(dp(16), dp(12), dp(16), 0) }
        val bar = SeekBar(ctx).apply { this.max = (max - min) / step; progress = (now - min) / step; contentDescription = title; setPadding(dp(18), dp(10), dp(18), dp(14)); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { value.text = show(min + p * step); if (user) live?.invoke(min + p * step) }; override fun onStartTrackingTouch(b: SeekBar) {}; override fun onStopTrackingTouch(b: SeekBar) { set(min + b.progress * step) } }) }
        // Keyboard and accessibility adjustments never start a touch, so save those as they happen.
        bar.setOnKeyListener { _, _, _ -> bar.post { set(min + bar.progress * step) }; false }
        add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(top); addView(bar) }); return bar }
    /** Like a slider, with words instead of numbers at its ends, a line below, and a mark for the value something just reached. */
    class Gauge(ctx: Context, private val color: Int) : SeekBar(ctx) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        /** In units of [progress], or less than 0 for none. */
        var mark = -1; set(v) { field = v; invalidate() }
        override fun onDraw(c: android.graphics.Canvas) { super.onDraw(c); if (mark < 0) return; p.color = color; val w = width - paddingLeft - paddingRight; val x = paddingLeft + w * mark.coerceAtMost(max) / max.toFloat(); val y = paddingTop + (height - paddingTop - paddingBottom) / 2f; c.drawRoundRect(x - dp(2f), y - dp(11f), x + dp(2f), y + dp(11f), dp(2f), dp(2f), p) }
    }
    fun gauge(title: String, low: String, high: String, now: Int, note: String, set: (Int) -> Unit): Pair<Gauge, TextView> {
        val bar = Gauge(ctx, theme.link).apply { max = 100; progress = now; contentDescription = title; setPadding(dp(18), dp(10), dp(18), dp(10)); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { if (user) set(p) }; override fun onStartTrackingTouch(b: SeekBar) {}; override fun onStopTrackingTouch(b: SeekBar) {} }) }
        val ends = LinearLayout(ctx).apply { setPadding(dp(16), 0, dp(16), 0); addView(label(low, 13f, theme.textDim), LinearLayout.LayoutParams(0, -2, 1f)); addView(label(high, 13f, theme.textDim)) }
        val line = label(note, 13f, theme.textDim).apply { setPadding(dp(16), dp(8), dp(16), dp(14)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(line(title, null, null).apply { minimumHeight = 0; setPadding(dp(16), dp(12), dp(16), 0) }); addView(bar); addView(ends); addView(line) }); return bar to line
    }
    fun choice(title: String, sub: String?, names: List<String>, now: Int, set: (Int) -> Unit) { row(title, sub, names.getOrElse(now) { "" }) { AlertDialog.Builder(ctx).setTitle(title).setSingleChoiceItems(names.toTypedArray(), now) { d, i -> d.dismiss(); set(i) }.show() } }
    fun multi(title: String, sub: String?, names: List<String>, flags: Int, atLeastOne: Boolean, set: (Int) -> Unit) { val v = names.filterIndexed { i, _ -> flags shr i and 1 == 1 }.listed().ifEmpty { str(S.none) }
        row(title, sub, v) { var f = flags; AlertDialog.Builder(ctx).setTitle(title).setMultiChoiceItems(names.toTypedArray(), BooleanArray(names.size) { flags shr it and 1 == 1 }) { _, i, on -> f = if (on) f or (1 shl i) else f and (1 shl i).inv() }.setPositiveButton(str(S.ok)) { _, _ -> if (f != 0 || !atLeastOne) set(f) }.setNegativeButton(str(S.cancel), null).show() } }
    fun field(title: String, hint: String, value: String, secret: Boolean = false, lines: Int = 1, uri: Boolean = false): EditText { val e = EditText(ctx).apply { setText(value); this.hint = hint; setTextColor(theme.text); setHintTextColor(theme.textDim); background = null; setPadding(0, dp(4), 0, dp(4)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); contentDescription = title
            inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else if (uri) InputType.TYPE_TEXT_VARIATION_URI or (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0) else if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; if (lines > 1) { minLines = lines; gravity = Gravity.TOP } }
        add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(8)); addView(label(title, 13f, theme.textDim)); addView(e, LinearLayout.LayoutParams(-1, -2)) }); fields += e; return e }
    /** Text that changes, in the same card as what it is about. */
    fun line(s: String): TextView = label(s, 14f, theme.textDim).apply { setPadding(dp(16), dp(10), dp(16), dp(12)); setTextIsSelectable(true); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; add(this) }
    fun button(s: String, primary: Boolean = true, f: () -> Unit) { group = null; list.addView(TextView(ctx).apply { text = s; gravity = Gravity.CENTER; typeface = medium; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); setTextColor(if (primary) theme.onAccent else theme.text); background = RippleDrawable(ColorStateList.valueOf(theme.press), GradientDrawable().apply { cornerRadius = dp(24f); setColor(if (primary) theme.accent else theme.chip) }, null); setOnClickListener { f() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) }) }
    /** A list with a search box; some providers offer hundreds of models. */
    fun search(title: String, items: List<String>, f: (String) -> Unit) {
        val a = android.widget.ArrayAdapter(ctx, android.R.layout.simple_list_item_1, ArrayList(items)); val l = android.widget.ListView(ctx).apply { adapter = a; divider = null }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        if (items.size > 12) box.addView(EditText(ctx).apply { hint = str(S.search); isSingleLine = true; watch { q -> a.clear(); a.addAll(items.filter { it.contains(q.trim(), true) }) } }, LinearLayout.LayoutParams(-1, -2))
        box.addView(l, LinearLayout.LayoutParams(-1, -2)); val d = AlertDialog.Builder(ctx).setTitle(title).setView(box).setNegativeButton(str(S.cancel), null).show(); l.setOnItemClickListener { _, _, i, _ -> val s = a.getItem(i)!!; d.dismiss(); f(s) }
    }
    fun confirm(title: String, msg: String, yes: String, f: () -> Unit) { AlertDialog.Builder(ctx).setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> f() }.setNegativeButton(str(S.cancel), null).show() }

    companion object {
        fun TextView.watch(f: (String) -> Unit) = addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: android.text.Editable) = f(s.toString()) })
        /** Android 15 draws every app edge to edge; keep content clear of the bars and of the keyboard itself. With [all], nothing is left of them for what is inside. */
        fun inset(v: View, all: Boolean = false) { v.setOnApplyWindowInsetsListener { x, i -> if (Build.VERSION.SDK_INT >= 30) { val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()); x.setPadding(b.left, b.top, b.right, b.bottom) } else @Suppress("DEPRECATION") x.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); if (!all) i else if (Build.VERSION.SDK_INT >= 30) WindowInsets.CONSUMED else @Suppress("DEPRECATION") i.consumeSystemWindowInsets() } }
        fun bars(a: Activity, t: Theme) { if (Build.VERSION.SDK_INT >= 30) { a.window.setDecorFitsSystemWindows(false); val f = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; a.window.decorView.post { a.window.insetsController?.setSystemBarsAppearance(if (t.dark) 0 else f, f) } }; @Suppress("DEPRECATION") a.window.statusBarColor = t.bg; @Suppress("DEPRECATION") a.window.navigationBarColor = t.bg }
    }
}
