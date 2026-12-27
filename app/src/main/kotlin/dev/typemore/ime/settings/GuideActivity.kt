package dev.typemore.ime.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.text.LineBreakConfig
import android.graphics.text.LineBreaker
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroupOverlay
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.Schemes
import dev.typemore.ime.clip.Shots
import dev.typemore.ime.code.Codes
import dev.typemore.ime.engine.Dicts
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Bend
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.settings.GuideStage.Scene
import dev.typemore.ime.str
import dev.typemore.ime.ui.Girls
import dev.typemore.ime.ui.Spring
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.Ticker
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium

/** What the guide goes through: what typing needs, up to [READY], and then for those who want it what is special here. */
enum class Step { LANGUAGES, OUTER, INNER, FOLD, IME, READY, CODES, SHOTS, TRANSLATE, UNFOLD, PAD, BETWEEN, TWIN, END;
    /** Comes after the keyboard is in use, and only when asked for. */ val more get() = this > READY
    /** Waits for the phone to be folded or unfolded. */ val folding get() = this == FOLD || this == UNFOLD
    companion object {
        private val SAME = listOf(CODES, SHOTS, TRANSLATE); private val GAP = listOf(PAD, BETWEEN, TWIN)
        /**
         * What is still to come. First the screen in front of the user, then the phone is to be folded or unfolded for the other one, if there is one. So folding
         * it earlier than asked only changes the order. Past [READY], what lies between the halves needs the large screen and a split keyboard there, [split];
         * the phone is to be unfolded for it unless that was not wanted before.
         */
        fun left(done: Set<Step>, inner: Boolean, folds: Boolean, split: Boolean): List<Step> {
            val here = if (inner) INNER else OUTER; val there = if (inner) OUTER else INNER
            if (READY !in done) return listOf(LANGUAGES, here) - done + (if (folds && there !in done && FOLD !in done) listOf(FOLD, there) else emptyList()) + (listOf(IME) - done) + READY
            val gap = if (split) GAP - done else emptyList(); val same = SAME - done
            return (if (inner) gap + same else if (folds && gap.isNotEmpty() && INNER in done && UNFOLD !in done) same + UNFOLD + gap else same) + END
        }
        /** Whether [s] can be shown on this screen. */
        fun fits(s: Step, inner: Boolean) = when (s) { OUTER, UNFOLD -> !inner; INNER, PAD, BETWEEN, TWIN -> inner; else -> true }
    }
}

/** The first thing someone new sees: a few questions, each with a picture of what it is about, the way to typing, and more questions for those who want to go on. */
class GuideActivity : Activity() {
    private lateinit var theme: Theme; private lateinit var root: LinearLayout; private lateinit var stage: GuideStage; private lateinit var sides: Sides; private lateinit var line: Line; private lateinit var arrow: View; private lateinit var skip: View
    private var step = Step.LANGUAGES; private val done = LinkedHashSet<Step>(); /** What was seen before this one. */ private val seen = ArrayList<Step>()
    private val posture get() = Posture.of(resources.configuration); private val inner get() = posture.inner
    /** A phone that opens upwards has no larger screen to go on with: it is open and stays so while the screen in use is a small one. */
    private var upwards = false; private var angle = -1f; private val folds get() = Prefs.foldable && !upwards
    private fun split() = Prefs.mode(if (inner) posture else Posture.INNER_PORT) == Mode.SPLIT
    private fun left() = Step.left(done, inner, folds, split())
    private val still get() = !ValueAnimator.areAnimatorsEnabled()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Prefs.init(this); runCatching { Girls.settle(this) }; Dicts.prepare(this); theme = Theme(this); Page.bars(this, theme); size = resources.configuration.let { Triple(it.screenWidthDp, it.screenHeightDp, it.densityDpi) }
        b?.getStringArray("done")?.mapTo(done) { Step.valueOf(it) }; b?.getStringArray("seen")?.mapTo(seen) { Step.valueOf(it) }; b?.getString("step")?.let { step = Step.valueOf(it) }; build()
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putStringArray("done", done.map { it.name }.toTypedArray()); o.putStringArray("seen", seen.map { it.name }.toTypedArray()); o.putString("step", step.name) }

    // ------------------------------------------------------------------------------------------ from step to step

    private fun next() { done += step; seen += step; to(left().first(), 1) }
    private fun to(s: Step, way: Int) { step = s; if (s == Step.READY) Prefs.guide = Prefs.GUIDE_DONE; if (s == Step.IME && picked()) { done += s; to(Step.READY, way); return }; show(way) }
    private fun back() { while (seen.isNotEmpty()) { val s = seen.removeAt(seen.size - 1); done -= s; if (!s.folding && s != Step.IME && Step.fits(s, inner)) { to(s, -1); return } }; finish() }
    /** Straight to the keyboard itself, or out of what comes after it; what is not asked stays as it is. */
    private fun skip() { if (step.more) { leave(); return }; seen += step; done += listOf(Step.LANGUAGES, Step.OUTER, Step.INNER, Step.FOLD); to(Step.IME, 1) }
    private fun leave() { Prefs.guide = Prefs.GUIDE_DONE; if (isTaskRoot) startActivity(Intent(this, SettingsScreen::class.java)); finish() }
    private val guard = BackGuard(this) { back() }
    @Suppress("OVERRIDE_DEPRECATION") override fun onBackPressed() = back()

    private lateinit var size: Triple<Int, Int, Int>
    /** Folded or unfolded: on with what belongs to this screen. */
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); val s = Triple(c.screenWidthDp, c.screenHeightDp, c.densityDpi); if (s == size) return; if (s.third != size.third) dev.typemore.ime.ui.Icons.clear(); val was = Posture.of(Configuration(c).apply { screenWidthDp = size.first; screenHeightDp = size.second; smallestScreenWidthDp = minOf(size.first, size.second) }).inner; size = s
        if (was != inner && (step.folding || !Step.fits(step, inner))) { val asked = step.folding; if (asked) seen += step; step = left().first { !asked || !it.folding }; if (step == Step.IME && picked()) { done += step; step = Step.READY; Prefs.guide = Prefs.GUIDE_DONE } }
        build() }

    // ------------------------------------------------------------------------------------------ the system's side

    private fun manager() = getSystemService(InputMethodManager::class.java)
    private fun enabled() = manager().enabledInputMethodList.any { it.packageName == packageName }
    private fun picked() = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true
    /** What a step asks for, when that is the case already. */
    private fun given(s: Step) = when (s) { Step.CODES -> Prefs.codes && Codes.allowed(this); Step.SHOTS -> Prefs.clipShots && Shots.allowed(this); Step.TRANSLATE -> Profiles.all().any { it.ready }; Step.PAD -> Prefs.pad; Step.TWIN -> Prefs.twin; else -> false }
    private var had = false; private var on = false
    /** Something may have been allowed or chosen elsewhere. */
    private fun look() {
        if (step == Step.IME) { val e = enabled(); if (picked()) { done += step; to(Step.READY, 1); stage.cheer() } else if (e != on) show(1) } else if (given(step) != had) { show(0); if (had) stage.cheer() }
    }
    private val watch = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { if (isDestroyed || step != Step.IME) return
        // Switched on in the settings: come back by itself, where the system lets us.
        if (!front && !on && enabled()) runCatching { startActivity(Intent(this@GuideActivity, GuideActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } else if (front) look() } }
    private var front = false
    override fun onStart() { super.onStart(); for (k in listOf(Settings.Secure.ENABLED_INPUT_METHODS, Settings.Secure.DEFAULT_INPUT_METHOD)) contentResolver.registerContentObserver(Settings.Secure.getUriFor(k), false, watch) }
    override fun onDestroy() { super.onDestroy(); contentResolver.unregisterContentObserver(watch) }
    override fun onResume() { super.onResume(); front = true; look(); if (Build.VERSION.SDK_INT >= 30 && Prefs.foldable) sensors()?.let { m -> m.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)?.let { m.registerListener(hinge, it, SensorManager.SENSOR_DELAY_GAME) } } }
    override fun onPause() { super.onPause(); front = false; if (Prefs.foldable) sensors()?.unregisterListener(hinge) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) look() }
    private fun sensors() = getSystemService(SensorManager::class.java)
    private val hinge = object : SensorEventListener { override fun onAccuracyChanged(s: Sensor?, a: Int) {}; override fun onSensorChanged(e: SensorEvent) = bent(e.values[0]) }
    /** The phone is open by [deg] degrees, 180 when flat. While it is being opened, the larger screen may take a moment to come on. */
    internal fun bent(deg: Float) {
        val first = angle < 0f; angle = deg; if (inner) upwards = false else if (!upwards && deg > 120f) { if (first) flat.run() else if (!waiting) { waiting = true; root.postDelayed(flat, 1500) } }
        if (step.folding) stage.hinge((deg / 180f).coerceIn(0f, 1f))
    }
    private var waiting = false
    private val flat = Runnable { waiting = false; if (isDestroyed || inner || angle <= 120f || upwards) return@Runnable; upwards = true
        // One hand is the first choice for the narrow outside of a phone that opens like a book.
        if (Prefs.guide == Prefs.GUIDE_DUE && Prefs.mode(Posture.OUTER_PORT) != Mode.FULL && Step.OUTER !in done && step != Step.OUTER) { Prefs.setMode(Posture.OUTER_PORT, Mode.FULL); stage.form(Mode.FULL, Bend.NONE) }
        if (step.folding) { done += step; to(left().first(), 1) } else if (step == Step.OUTER) show(0) else progress() }

    private fun codes() { Codes.set(this, true); if (given(Step.CODES)) next() else askForCodes() }
    private fun shots() { if (Shots.allowed(this)) { Shots.begin(this); next() } else requestPermissions(Shots.ask, 5) }
    override fun onRequestPermissionsResult(req: Int, names: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(req, names, r); if (req != 5 || names.isEmpty()) return; if (Shots.allowed(this)) { Shots.begin(this); look() } else shotsRefused() }
    private fun enable() { try { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) } catch (_: android.content.ActivityNotFoundException) { toast(str(S.enable_by_hand, getString(S.app_name))) } }
    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------------------------------ how it looks

    /** Everything anew, for a screen of another size. */
    private fun build() {
        stage = GuideStage(this, theme, posture); line = Line(this, theme); arrow = icon(R.drawable.ic_chevron_left, str(S.back)) { back() }; skip = text(str(S.guide_skip), 15f, theme.link).apply { gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); background = RippleDrawable(ColorStateList.valueOf(theme.press), null, null); setOnClickListener { skip() } }
        sides = Sides(this, stage); val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(4), dp(6), 0); addView(arrow, dp(48), dp(48)); addView(line, LinearLayout.LayoutParams(0, dp(5), 1f).apply { setMargins(dp(8), 0, dp(8), 0) }); addView(skip, ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)) }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; setBackgroundColor(theme.bg); addView(bar, LinearLayout.LayoutParams(-1, -2)); addView(sides, LinearLayout.LayoutParams(-1, 0, 1f)); Page.inset(this) }; setContentView(root); root.requestApplyInsets(); show(0)
    }
    /** What comes after [Step.READY] is counted anew. */
    private fun progress() { val was = done.count { it.more == step.more }; val n = left().size - 1 + if (step in done) 1 else 0; line.to(if (step == Step.READY || step == Step.END) 1f else was.toFloat() / (was + n).coerceAtLeast(1)); line.contentDescription = str(S.guide_progress, was + 1, was + n + 1) }

    private fun text(s: CharSequence, size: Float, color: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }
    private fun icon(id: Int, desc: String, f: () -> Unit) = android.widget.ImageView(this).apply { setImageDrawable(getDrawable(id)!!.mutate().apply { setTint(theme.text) }); contentDescription = desc; setPadding(dp(12), dp(12), dp(12), dp(12)); background = RippleDrawable(ColorStateList.valueOf(theme.press), null, null); setOnClickListener { f() } }

    /** Puts [step] on the screen. [way]: 1 further, -1 back, 0 in place. */
    private fun show(way: Int) {
        had = given(step); on = enabled(); guard.on = seen.isNotEmpty(); arrow.visibility = if (seen.isEmpty()) View.INVISIBLE else View.VISIBLE; skip.visibility = if (step == Step.IME || step == Step.READY || step == Step.END) View.INVISIBLE else View.VISIBLE; progress()
        stage.play(when (step) { Step.LANGUAGES -> Scene.WORDS; Step.OUTER, Step.INNER -> Scene.FORM; Step.CODES -> Scene.CODE; Step.SHOTS -> Scene.SHOT; Step.TRANSLATE -> Scene.TRANSLATE; Step.FOLD, Step.UNFOLD -> if (inner) Scene.FOLD else Scene.UNFOLD; Step.PAD -> Scene.PAD; Step.BETWEEN -> Scene.BETWEEN; Step.TWIN -> Scene.TWIN; Step.IME -> if (on) Scene.PICK else Scene.ENABLE; Step.READY, Step.END -> Scene.DONE })
        val p = Sheet(); val name = getString(S.app_name)
        when (step) {
            Step.LANGUAGES -> { p.title(str(S.guide_languages)); languages(p); p.next() }
            Step.OUTER -> form(p, str(if (folds) S.guide_form_outer else S.guide_form)); Step.INNER -> form(p, str(if (folds) S.guide_form_inner else S.guide_form))
            Step.CODES -> p.offer(str(S.guide_codes), str(S.guide_codes_sub)) { codes() }
            Step.SHOTS -> p.offer(str(S.guide_shots), str(S.guide_shots_sub)) { shots() }
            Step.TRANSLATE -> p.offer(str(S.guide_tr), str(S.guide_tr_sub), str(S.guide_tr_key)) { startActivity(Intent(this, SettingsScreen::class.java).putExtra("section", "translate").putExtra("only", true)) }
            Step.FOLD, Step.UNFOLD -> { p.title(str(if (inner) S.guide_fold else S.guide_unfold)); if (inner) p.sub(str(S.guide_fold_sub)); p.button(str(S.guide_later), false) { next() } }
            Step.PAD -> p.offer(str(S.guide_pad), str(S.guide_pad_sub)) { Prefs.pad = true; stage.cheer(); next() }
            Step.BETWEEN -> { p.title(str(S.guide_between)); p.sub(str(S.guide_between_sub)); p.next() }
            Step.TWIN -> p.offer(str(S.guide_twin), str(S.guide_twin_sub)) { Prefs.twin = true; Prefs.splitBar = true; stage.cheer(); next() }
            Step.IME -> { if (on) { p.title(str(S.switch_ime, name)); p.button(str(S.switch_ime, name)) { manager().showInputMethodPicker() } } else { p.title(str(S.enable_ime, name)); p.sub(str(S.home_enable, name)); p.button(str(S.enable_ime, name)) { enable() } }; p.button(str(S.guide_later), false) { leave() } }
            Step.READY -> { p.title(str(S.guide_done)); p.field(); p.sub(str(if (folds && Step.INNER in done && split() || inner && split()) S.guide_more_large else S.guide_more_sub)); p.button(str(S.guide_more)) { next() }; p.button(str(S.guide_start), false) { leave() } }
            Step.END -> { p.title(str(S.guide_end)); p.button(str(S.done)) { leave() } }
        }
        sides.put(p.view, if (still) 0 else way, way != 0); if (way != 0) p.view.accessibilityPaneTitle = p.name
    }

    /** What stands below the picture: a title, a sentence, something to choose from, and buttons that stay in reach when the rest scrolls. */
    private inner class Sheet {
        var name = ""; private val list = LinearLayout(this@GuideActivity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false; setPadding(dp(24), dp(10), dp(24), dp(6)) }; private val buttons = LinearLayout(this@GuideActivity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false; setPadding(dp(24), dp(8), dp(24), dp(12)) }
        val view = LinearLayout(this@GuideActivity).apply { orientation = LinearLayout.VERTICAL; addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(list) }, LinearLayout.LayoutParams(-1, -2, 1f)); addView(buttons, LinearLayout.LayoutParams(-1, -2)) }
        /** All that comes in one after the other. */ val parts get() = (0 until list.childCount).map(list::getChildAt) + (0 until buttons.childCount).map(buttons::getChildAt)
        fun title(s: String) { name = s; list.addView(text(s, 25f, theme.text).apply { typeface = medium; breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED; gravity = Gravity.CENTER; if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }, LinearLayout.LayoutParams(-1, -2)) }
        fun sub(s: String) = text(s, 15f, theme.textDim).apply { gravity = Gravity.CENTER; breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED; setLineSpacing(0f, 1.25f); /* Japanese breaks between phrases. */ if (Build.VERSION.SDK_INT >= 33) lineBreakWordStyle = LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE }.also { list.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }
        fun add(v: View, top: Int = 16) = list.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
        fun button(s: String, primary: Boolean = true, f: () -> Unit) = buttons.addView(text(s, 16f, if (primary) theme.onAccent else theme.link).apply { typeface = medium; gravity = Gravity.CENTER; isAllCaps = false; setPadding(dp(16), 0, dp(16), 0); background = RippleDrawable(ColorStateList.valueOf(theme.press), if (primary) GradientDrawable().apply { cornerRadius = dp(26f); setColor(theme.accent) } else null, GradientDrawable().apply { cornerRadius = dp(26f); setColor(-1) }); setOnClickListener { f() } }, LinearLayout.LayoutParams(-1, dp(if (primary) 52 else 48)).apply { topMargin = dp(if (primary) 8 else 4) })
        fun next() = button(str(S.guide_next)) { this@GuideActivity.next() }
        /** Something to switch on, or not now. What is on already only says so. */
        fun offer(t: String, s: String, yes: String = str(S.guide_on), f: () -> Unit) { title(t); sub(s)
            if (had) { list.addView(LinearLayout(this@GuideActivity).apply { gravity = Gravity.CENTER; addView(android.widget.ImageView(context).apply { setImageDrawable(getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(theme.link) }) }, dp(20), dp(20)); addView(text(str(S.guide_is_on), 15f, theme.link).apply { typeface = medium; setPadding(dp(6), 0, 0, 0) }) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }); next() }
            else { button(yes, true, f); button(str(S.guide_later), false) { this@GuideActivity.next() } } }
        /** To try the keyboard in right away. */
        fun field() = add(EditText(this@GuideActivity).apply { hint = str(S.type_here); contentDescription = str(S.type_here); setTextColor(theme.text); setHintTextColor(theme.textDim); textSize = 17f; background = GradientDrawable().apply { setColor(theme.card); cornerRadius = dp(18f) }; setPadding(dp(18), dp(14), dp(18), dp(14)); maxLines = 3 })
        /** One of several, side by side. */
        fun choice(names: List<String>, now: Int, top: Int = 16, f: (Int) -> Unit): (Int, String?) -> Unit {
            val row = LinearLayout(this@GuideActivity).apply { isBaselineAligned = false }; val all = names.mapIndexed { i, n -> text(n, 14.5f, theme.text).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(8), dp(8), dp(8), dp(8)) }.also { row.addView(it, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(8) }) } }
            fun mark(k: Int, name: String?) { if (name != null) all[k].text = name; for ((i, v) in all.withIndex()) { val me = i == k; v.isSelected = me; v.setTextColor(if (me) theme.link else theme.text); v.typeface = if (me) medium else android.graphics.Typeface.DEFAULT; v.background = RippleDrawable(ColorStateList.valueOf(theme.press), GradientDrawable().apply { cornerRadius = dp(16f); setColor(if (me) theme.chip else theme.card); if (me) setStroke(dp(2), theme.link) }, GradientDrawable().apply { cornerRadius = dp(16f); setColor(-1) }) } }
            for ((i, v) in all.withIndex()) v.setOnClickListener { f(i) }; mark(now, null); add(row, top); return ::mark
        }
    }

    private fun languages(p: Sheet) {
        val l = Page(this, theme, "", null); lateinit var hant: (Boolean) -> Unit; l.languages(::toast) { hant(Prefs.enabled(Lang.HANT)); stage.again() }
        l.part(true) {}; hant = l.part(Prefs.enabled(Lang.HANT)) { l.list.addView(View(this), LinearLayout.LayoutParams(1, dp(10))); l.toggle(str(S.zhuyin), null, Prefs.zhuyin) { Prefs.zhuyin = it; stage.again() } }
        (l.list.parent as ViewGroup).removeView(l.list); l.list.setPadding(0, 0, 0, 0); p.add(l.list)
    }

    // ---- the form of the keyboard on this screen

    private fun arc() = Arranges.get(posture, real(posture), below()).let { !it.left.flat || !it.right.flat }
    private fun below() = if (Build.VERSION.SDK_INT >= 30) (window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0) / dp(1f) else 0f
    /** What a split keyboard is arranged on there, whichever way the phone is held now. */
    private fun real(p: Posture): dev.typemore.ime.layout.Screen { val c = resources.configuration; val turned = p.land != posture.land; return GuideBoard.screen(Layouts.main(this, Prefs.languages[0], p), Mode.SPLIT, (if (turned) c.screenHeightDp else c.screenWidthDp).toFloat(), (if (turned) c.screenWidthDp else c.screenHeightDp) * .62f) }
    /** The larger screen is nearly square, so what is chosen for it goes for both ways of holding it; a folded phone on its side has no use for one hand. */
    private fun both() = if (inner) listOf(Posture.INNER_PORT, Posture.INNER_LAND) else listOf(Posture.OUTER_PORT)
    private fun form(p: Sheet, title: String) {
        p.title(title); val modes = if (inner) listOf(Mode.FULL, Mode.SPLIT, Mode.SPLIT) else listOf(Mode.FULL, Mode.LEFT, Mode.RIGHT); val names = if (inner) listOf(Mode.names[Mode.FULL], Mode.names[Mode.SPLIT], str(S.guide_arc)) else modes.map { Mode.names[it] }
        val was = Prefs.mode(both()[0]); val now = if (inner && was == Mode.SPLIT && arc()) 2 else modes.indexOf(was).coerceAtLeast(0); if (inner && folds) p.sub(str(S.guide_form_each)); lateinit var mark: (Int, String?) -> Unit
        mark = p.choice(names, now) { i -> mark(i, null); for (x in both()) { Prefs.setMode(x, modes[i]); if (modes[i] == Mode.SPLIT) curve(x, i == 2) }; stage.form(modes[i], if (inner && i == 2) GuideBoard.ARC else Bend.NONE); progress() }
        stage.form(modes[now], if (inner && now == 2) GuideBoard.ARC else Bend.NONE)
        if (Lang.HANT != Prefs.languages[0] && Prefs.enabled(Lang.ZH) || Prefs.enabled(Lang.HANT) && !Prefs.zhuyin) scheme(p); p.next()
    }
    private fun curve(x: Posture, on: Boolean) { val s = real(x); val a = Arranges.get(x, s, below()); val flat = a.left.flat && a.right.flat; if (flat != on) return; Arranges.put(x, Mode.SPLIT, (if (on) a.bent(GuideBoard.ARC, GuideBoard.ARC, s) else a.copy(left = Bend.NONE, right = Bend.NONE)) ?: return) }
    /** Double pinyin comes in four kinds, which are asked for only then. */
    private fun scheme(p: Sheet) {
        val all = Schemes.names; val now = Prefs.scheme(both()[0]); fun at(s: Int) = if (s == 0) 0 else if (s == 5) 2 else 1
        lateinit var mark: (Int, String?) -> Unit
        fun put(s: Int) { for (x in Posture.entries) if (x.inner == inner) Prefs.setScheme(x, s); mark(at(s), if (s in 1..4) all[s] else null); stage.again() }
        mark = p.choice(listOf(all[0], if (now in 1..4) all[now] else str(S.guide_double), all[5]), at(now), 10) { i -> if (i != 1) put(if (i == 0) 0 else 5) else AlertDialog.Builder(this).setTitle(str(S.scheme)).setSingleChoiceItems(all.subList(1, 5).toTypedArray(), Prefs.scheme(both()[0]) - 1) { d, k -> d.dismiss(); put(k + 1) }.show() }
    }

    /** How far one has come. */
    @SuppressLint("ViewConstructor")
    private class Line(ctx: Context, private val theme: Theme) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var fresh = true; private val at = Spring(160f, 1f, .001f) { invalidate() }
        fun to(v: Float) { if (fresh) { fresh = false; at.snap(v) } else at.to(v) }
        override fun onDraw(c: Canvas) { val r = height / 2f; p.color = theme.divider; c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p); val w = maxOf(height.toFloat(), width * at.x); p.color = theme.accent; c.drawRoundRect(0f, 0f, w, height.toFloat(), r, r, p) }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); Ticker.stop(at) }
    }

    /** The picture and what belongs to it: one above the other, or side by side where it is low. The picture gets what the text leaves. */
    @SuppressLint("ViewConstructor")
    private class Sides(ctx: Context, private val stage: View) : FrameLayout(ctx) {
        private var sheet: View? = null; private var flat = false
        init { clipChildren = false; addView(stage) }
        override fun onMeasure(ws: Int, hs: Int) {
            val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs); val s = sheet; flat = h < dp(440) && w > h
            fun e(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY)
            if (flat) { stage.measure(e(w / 2), e(h)); s?.measure(e(w - w / 2), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST)) } else { s?.measure(e(minOf(w, dp(600))), MeasureSpec.makeMeasureSpec(h * 7 / 10, MeasureSpec.AT_MOST)); stage.measure(e(w), e(h - (s?.measuredHeight ?: 0))) }; setMeasuredDimension(w, h)
        }
        override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { val w = r - l; val h = b - t; stage.layout(0, 0, stage.measuredWidth, stage.measuredHeight); sheet?.let { if (flat) { val y = (h - it.measuredHeight) / 2; it.layout(w / 2, y, w, y + it.measuredHeight) } else { val x = (w - it.measuredWidth) / 2; it.layout(x, h - it.measuredHeight, x + it.measuredWidth, h) } } }
        /** [v] takes the place of what was there: the old one leaves to one side while the parts of the new one come in from the other, one after the other. */
        fun put(v: LinearLayout, way: Int, @Suppress("UNUSED_PARAMETER") new: Boolean) {
            val old = sheet; sheet = v; if (old != null) { removeView(old); if (way != 0 && isLaidOut) { val o = overlay as ViewGroupOverlay; o.add(old); old.animate().alpha(0f).translationX(-way * dp(56f)).setDuration(170).withEndAction { o.remove(old) }.start() } }; addView(v)
            if (way != 0) { val list = (v.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup; val low = v.getChildAt(1) as ViewGroup; val all = (0 until list.childCount).map(list::getChildAt) + (0 until low.childCount).map(low::getChildAt)
                for ((i, x) in all.withIndex()) { x.alpha = 0f; x.translationX = way * dp(24f); x.animate().alpha(1f).translationX(0f).setStartDelay(90L + 45 * i).setDuration(340).setInterpolator(DecelerateInterpolator(2.2f)).start() } }
        }
    }
}
