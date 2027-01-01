package dev.typemore.ime.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.typemore.ime.Crash
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.Schemes
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.count
import dev.typemore.ime.str
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Shots
import dev.typemore.ime.code.Codes
import dev.typemore.ime.Form
import dev.typemore.ime.engine.Books
import dev.typemore.ime.ime.Diary
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.llm.Into
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.llm.Providers
import dev.typemore.ime.llm.Prompt
import dev.typemore.ime.sensor.HandDetector
import dev.typemore.ime.sensor.HandLogic
import dev.typemore.ime.ui.Girls
import dev.typemore.ime.ui.Icons
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import org.json.JSONObject

class SettingsScreen : Activity() {
    private val name get() = getString(R.string.app_name)
    private val stack = ArrayList<String>(); lateinit var theme: Theme; private set
     private var editing: Profile? = null; private var exporting: Layout? = null; private var withWords = false
    override fun onCreate(b: Bundle?) { super.onCreate(b); Prefs.init(this); if (b == null && Prefs.guide == Prefs.GUIDE_DUE && intent.getStringExtra("section") == null) { Prefs.news = version; startActivity(Intent(this, GuideActivity::class.java)); finish(); return }; runCatching { Girls.settle(this) }; dev.typemore.ime.engine.Dicts.prepare(this); theme = Theme(this); Page.bars(this, theme); size = resources.configuration.let { Triple(it.screenWidthDp, it.screenHeightDp, it.densityDpi) }; val s = b?.getStringArrayList("stack")?.filter { it != "profile" && it != "rule" }; if (s.isNullOrEmpty()) { stack += "home"; intent.getStringExtra("section")?.let { stack += it } } else stack += s; show(); if (b == null) asked(intent); updated(); crashed() }
    override fun onDestroy() { super.onDestroy(); news?.drop(); report?.dismiss() }
    /** The first time after an update: what is new. Whoever was sent here to answer a question is not asked to read it now. */
    private fun updated() { if (Prefs.news == version || intent.getStringExtra("ask") != null || intent.getBooleanExtra("only", false)) return; val l = News.since(Prefs.news, version); if (l.isEmpty()) Prefs.news = version else tell(str(S.news_title, News.plain(version)), l) }
    /** After a crash, what is known of it, until the user has decided what to do with it. */
    private fun crashed() { if (intent.getBooleanExtra("only", false) || intent.getStringExtra("ask") == "shots") return; kotlin.concurrent.thread(name = "crash") { val r = runCatching { Crash.unseen() }.getOrNull() ?: return@thread; runOnUiThread { if (!isDestroyed && !isFinishing && report?.isShowing != true) tell(r, str(S.crash_title, name)) } } }
    private var report: AlertDialog? = null
    /** The report as it would be passed on: issues can be read by anyone, so it is to be seen before. */
    private fun tell(r: Crash.Report, title: String) {
        val b = AlertDialog.Builder(this).setTitle(title); val c = b.context; val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        box.addView(TextView(c).apply { text = str(S.crash_note); textSize = 14f })
        box.addView(android.widget.ScrollView(c).apply { addView(TextView(c).apply { text = r.text.trim(); textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(0, dp(12), 0, dp(4)) }) }, LinearLayout.LayoutParams(-1, -2, 1f))
        fun done() = Crash.seen(r)
        report = b.setView(box).setPositiveButton(str(S.crash_github)) { _, _ -> done(); web(Crash.issue(r, str(S.crash_doing))) }.setNeutralButton(str(S.key_copy)) { _, _ -> done(); ClipStore.get(this).copyText(r.text); toast(str(S.copied)) }.setNegativeButton(str(S.close)) { _, _ -> done() }.setOnCancelListener { done() }.show()
    }
    private var news: NewsWindow? = null; private var again: (() -> Unit)? = null
    private fun tell(title: String, l: List<News.Release>) { again = { tell(title, l) }; news?.drop(); news = NewsWindow(this, theme, title, l, { n -> stack.clear(); stack += "home"; stack += n; show() }) { news = null; again = null; Prefs.news = version } }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); stack.clear(); stack += "home"; i.getStringExtra("section")?.let { stack += it }; show(); asked(i) }
    /** Straight to a question the keyboard cannot ask itself. */
    private fun asked(i: Intent) { if (i.getStringExtra("ask") == "shots") shots(true) }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putStringArrayList("stack", stack) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) menu() }
    override fun onStop() { super.onStop(); if (door && !isChangingConfigurations) dev.typemore.ime.tune.Mcp.stop() }
    /** The page that lets a computer in is open here, or was before the one that is. */ private var door = false
    override fun onResume() { super.onResume(); front = true; tune.watch(true); if (top == "tune" || top == "run" || top == "mcp" || top.startsWith("plan:") || top.startsWith("part:")) show(false); Books.watcher = { books() }; books(); if (top == "layouts" || top == "clip" || top == "codes") show(); ClipStore.get(this).watch(); listen() }
    override fun onPause() { super.onPause(); front = false; tune.watch(false); Books.watcher = null; listen() }
    /** The page with the flick setting shows how hard the phone was just flicked. */
    private var front = false; private var flicked: ((HandLogic.Side, Float) -> Unit)? = null; private var hands: HandDetector? = null
    private fun listen() { val on = front && Prefs.flickHand && stack.last() == "hands"; if (!on && hands == null) return
        @Suppress("DEPRECATION") val h = hands ?: HandDetector(this, { 0f }, { windowManager.defaultDisplay.rotation }, { s, l -> flicked?.invoke(s, l.force) }, {}).also { hands = it }; h.set(on, on) }
    @Suppress("OVERRIDE_DEPRECATION") override fun onBackPressed() { if (stack.size == 2 && intent.getBooleanExtra("only", false)) finish() else if (stack.size > base) { if (stack.removeAt(stack.size - 1).startsWith("look")) retheme(); show(false) } else @Suppress("DEPRECATION") super.onBackPressed() }
    private val guard = BackGuard(this) { back() }
    /** With [instead], in place of a page of the same kind: a copy does not lie on top of what it was copied from. */
    fun go(s: String, instead: Boolean = false) { if (pages["home"]?.has(s) == true) while (stack.size > 1) stack.removeAt(stack.size - 1)
        if (instead && ':' in s && stack.last().substringBefore(':') == s.substringBefore(':')) stack.removeAt(stack.size - 1); stack += s; show(false) }
    /** Another page in the place of this one. */ fun turn(s: String) { stack[stack.size - 1] = s; show(false) }
    fun at(s: String) = top == s
    @Suppress("DEPRECATION") fun back() = onBackPressed()
    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** Unfolded, or a phone on its side: the first page stays on the left as a menu, and what it leads to opens on the right. */
    private val wide get() = resources.configuration.screenWidthDp >= 600
    /** The page being used. Beside the menu there is always one, also before any was chosen. */
    private val top get() = if (wide && stack.size == 1) FIRST else stack.last()
    /** Colours are picked beside a large picture of the keyboard, which needs all of the screen. */
    private val paned get() = wide && !top.startsWith("look:")
    /** How many pages there are when there is nothing to go back to. */
    private val base get() = if (paned) 2 else 1
    private val menuWidth get() = (resources.configuration.screenWidthDp * .38f).toInt().coerceIn(260, 360)
    /** Of the page, in dp. */
    val pageWidth get() = resources.configuration.screenWidthDp - if (paned) menuWidth else 0

    private val scroll = HashMap<String, Int>(); private var page: Page? = null
    /** Everything on the screen by name, and the view that holds the two of them. */
    private var pages = emptyMap<String, Page>(); private var frame: LinearLayout? = null

    private fun build(n: String): Page {
        val title = if (n.startsWith("app:")) apps.name(n.substring(4)) else if (n.startsWith("look:")) dev.typemore.ime.ui.Looks.byId(n.substring(5))?.name ?: str(S.page_looks) else if (n.startsWith("plan:")) dev.typemore.ime.tune.Plans.find(n.substring(5))?.title ?: str(S.page_plan) else if (n.startsWith("done:")) dev.typemore.ime.tune.Plans.past(n.substring(5))?.plan?.title ?: str(S.page_done) else if (n.startsWith("part:")) tune.partTitle(n.substring(5)) else titles[n]?.let { str(it) } ?: name
        val p = Page(this, theme, title, if (n != "home" && stack.size > base) ({ back() }) else null)
        when (n) { "home" -> home(p); "input" -> input(p); "feel" -> feel(p); "girl" -> girl(p); "hands" -> hands(p); "adjust" -> adjust(p); "pad" -> pad(p); "clip" -> clip(p); "words" -> words(p); "backup" -> backup(p); "translate" -> translate(p); "profile" -> profile(p); "layouts" -> layouts(p); "debug" -> debug(p); "about" -> about(p); "licenses" -> licenses(p); "looks" -> colours.list(p); "links" -> links.main(p); "codes" -> codes.main(p); "apps" -> apps.main(p); "touch" -> habits.touch(p); "learned" -> habits.words(p); "tune" -> tune.main(p); "share" -> tune.share(p); "run" -> tune.main(p); "tune_log" -> tune.history(p); "mcp" -> tune.mcp(p); "rules" -> links.rules(p); "rule" -> links.edit(p); else -> if (n.startsWith("look:")) colours.edit(p, n.substring(5)) else if (n.startsWith("app:")) apps.edit(p, n.substring(4)) else if (n.startsWith("plan:")) tune.plan(p, n.substring(5)) else if (n.startsWith("done:")) tune.done(p, n.substring(5)) else if (n.startsWith("part:")) tune.part(p, n.substring(5)) else home(p) }
        pages[n]?.let { p.resume(it) }; p.scroll = scroll[n] ?: 0; return p
    }
    /** With [menu] false, a menu that is there already stays as it is. */
    fun show(menu: Boolean = true) {
        for ((k, p) in pages) scroll[k] = p.scroll; val n = top; if (n != "profile") editing = null; if ("mcp" in stack) door = true else if (door) { door = false; dev.typemore.ime.tune.Mcp.stop() }; guard.on = stack.size > base
        val p = build(n); page = p
        if (!paned) { pages = mapOf(n to p); frame = null; setContentView(p.root) }
        else {
            p.root.accessibilityPaneTitle = titles[n]?.let { str(it) }; val f = if (menu) null else frame; val m = if (f == null) build("home") else pages.getValue("home"); m.mark(stack.getOrNull(1) ?: FIRST); pages = mapOf("home" to m, n to p)
            if (f != null) { f.removeViewAt(1); f.addView(p.root, LinearLayout.LayoutParams(0, -1, 1f)) }
            else frame = LinearLayout(this).apply { setBackgroundColor(theme.bg); addView(m.root, LinearLayout.LayoutParams(dp(menuWidth), -1)); addView(p.root, LinearLayout.LayoutParams(0, -1, 1f)); Page.inset(this, true); setContentView(this) }
        }
        listen(); window.decorView.requestApplyInsets()
    }
    /** Something the first page tells about may have changed. */
    private fun menu() { val f = frame; if (f == null) { if (top == "home") show(); return }
        scroll["home"] = pages.getValue("home").scroll; val m = build("home"); m.mark(stack.getOrNull(1) ?: FIRST); pages = pages + ("home" to m); f.removeViewAt(0); f.addView(m.root, 0, LinearLayout.LayoutParams(dp(menuWidth), -1)) }
    /** Folding and unfolding end up here, and so does every other change of size. */
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); val s = Triple(c.screenWidthDp, c.screenHeightDp, c.densityDpi); if (s == size) return; if (s.third != size.third) Icons.clear(); size = s; show(); again?.invoke() }
    private lateinit var size: Triple<Int, Int, Int>

    fun retheme() { theme = Theme(this); Page.bars(this, theme) }
    private val colours = LookPages(this); private val links = LinkPages(this); private val codes = CodePage(this); private val apps = AppPage(this); private val habits = HabitPages(this); private val tune by lazy { TunePages(this) }
    /** Whether [p] is still what the user is looking at. */
    fun showing(p: Page) = page === p && !isDestroyed
    /** A row that leads to the page [n], under the title that page has. */
    private fun Page.open(n: String, sub: String? = null, value: String? = null) = row(str(titles.getValue(n)), sub, value, n) { go(n) }
    /** The same with a switch, for a page that has the switch for all of it at its top. */
    private fun Page.open(n: String, sub: String?, on: Boolean, set: (Boolean) -> Unit) = both(str(titles.getValue(n)), sub, on, set = set) { go(n) }
    private fun home(p: Page) {
        val m = getSystemService(InputMethodManager::class.java); val on = m.enabledInputMethodList.any { it.packageName == packageName }; val picked = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true
        if (!on) { p.note(str(S.home_enable, name)); p.button(str(S.enable_ime, name)) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) } }
        else if (!picked) p.button(str(S.switch_ime, name)) { m.showInputMethodPicker() }
        else { p.section(str(S.try_it)); p.field(str(S.type_here), "", "", lines = 2) }
        p.section(str(S.settings)); for (n in listOf("input", "words", "feel", "hands", "clip", "translate")) p.open(n); p.open("tune", str(S.tune_sub)); p.open("girl", null, Girls.now.title)
        p.section(str(S.advanced)); p.open("layouts"); p.open("backup"); p.open("debug", null, if (Prefs.debug) str(S.recording) else null); p.open("about"); p.row(str(S.guide)) { startActivity(Intent(this, GuideActivity::class.java)) }
    }

    private fun input(p: Page) {
        p.section(str(S.languages)); lateinit var hant: (Boolean) -> Unit; p.languages(::toast) { hant(Prefs.enabled(Lang.HANT)) }
        p.section(Lang.names[Lang.ZH]); p.multi(str(S.fuzzy), null, FUZZY, Prefs.fuzzy, false) { Prefs.fuzzy = it; show() }
        p.toggle(str(S.pinyin_line), str(S.pinyin_line_sub), Prefs.pinyinLine) { Prefs.pinyinLine = it }
        p.toggle(str(S.typos), null, Prefs.typos) { Prefs.typos = it }; p.toggle(str(S.mix_english), null, Prefs.mixEnglish) { Prefs.mixEnglish = it }; p.toggle(str(S.pangu), null, Prefs.pangu) { Prefs.pangu = it }
        p.choice(str(S.japanese), str(S.japanese_sub), listOf(str(S.off), str(S.japanese_alone), str(S.japanese_always)), Prefs.japanese) { Prefs.japanese = it; show() }
        hant = p.part(Prefs.enabled(Lang.HANT)) { p.section(Lang.names[Lang.HANT]); p.toggle(str(S.zhuyin), null, Prefs.zhuyin) { Prefs.zhuyin = it } }
        p.section(Lang.names[Lang.JA]); p.choice(str(S.ja_input), null, listOf(str(S.ja_romaji), str(S.ja_kana)), if (Prefs.jaRomaji) 0 else 1) { Prefs.jaRomaji = it == 0; show() }
        p.section(Lang.names[Lang.EN]); p.toggle(str(S.autocorrect), null, Prefs.autocorrect) { Prefs.autocorrect = it }; p.toggle(str(S.autocap), null, Prefs.autocap) { Prefs.autocap = it }
        p.section(str(S.general)); p.open("apps", str(S.apps_sub)); p.toggle(str(S.predict), null, Prefs.predict) { Prefs.predict = it }; p.toggle(str(S.emoji_cands), null, Prefs.emojiCands) { Prefs.emojiCands = it }; p.toggle(str(S.mails), null, Prefs.mails) { Prefs.mails = it }; p.toggle(str(S.double_space), null, Prefs.doubleSpace) { Prefs.doubleSpace = it }; p.toggle(str(S.inline_preedit), null, Prefs.inlinePreedit) { Prefs.inlinePreedit = it }
        if (Build.VERSION.SDK_INT >= 30) { p.section(str(S.autofill)); p.toggle(str(S.fills), null, Prefs.fills) { Prefs.fills = it } }
        p.section(str(S.personal)); p.toggle(str(S.learn), null, Prefs.learn) { Prefs.learn = it }; p.open("learned")
        p.row(str(S.forget)) { p.confirm(str(S.forget_ask), str(S.forget_msg), str(S.forget_yes)) { TypemoreService.clearLearned(this) { runOnUiThread { toast(str(S.forgotten)) } } } }
    }

    private fun feel(p: Page) {
        p.section(str(S.appearance)); p.choice(str(S.theme), null, listOf(str(S.theme_system), str(S.theme_light), str(S.theme_dark), str(S.theme_black)), Prefs.theme) { Prefs.theme = it; retheme(); show() }; p.open("looks", null, colours.name)
        p.toggle(str(S.key_borders), null, Prefs.keyBorders) { Prefs.keyBorders = it }; p.toggle(str(S.hints), null, Prefs.hints) { Prefs.hints = it }; p.toggle(str(S.number_row), null, Prefs.numberRow) { Prefs.numberRow = it }
        p.section(str(S.size)); p.open("adjust", str(S.adjust_sub))
        p.section(str(S.touch)); p.toggle(str(S.glide), null, Prefs.glide) { Prefs.glide = it }; p.toggle(str(S.trail), null, Prefs.trail) { Prefs.trail = it }; p.toggle(str(S.preview), null, Prefs.preview) { Prefs.preview = it }; p.open("touch")
        p.choice(str(S.haptic), null, listOf(str(S.off), str(S.haptic_light), str(S.haptic_strong)), Prefs.haptic) { Prefs.haptic = it; show() }; p.toggle(str(S.sound), null, Prefs.sound) { Prefs.sound = it }; p.slider(str(S.long_press), 150, 600, 25, Prefs.longPressMs, { str(S.ms, it) }) { Prefs.longPressMs = it }
    }
    /** Both of them, alive. */
    private fun girl(p: Page) {
        lateinit var c: GirlCards; c = GirlCards(this, theme, Girls.now) { g -> try { Girls.pick(this, g); c.on = g; menu(); toast(str(S.girl_now, g.title)) } catch (e: Exception) { toast(str(S.girl_failed, e.message ?: e.javaClass.simpleName)) } }
        p.section(str(S.girl_pick)); p.list.addView(c, android.widget.LinearLayout.LayoutParams(-1, -2))
        p.note(str(S.girl_note)); p.toggle(str(S.moe), str(S.moe_sub), Prefs.moe) { Prefs.moe = it }
    }
    private fun hasInner() = Prefs.foldable || resources.configuration.smallestScreenWidthDp >= 560

    private fun hands(p: Page) {
        val screens = Posture.entries.filter { !it.inner || hasInner() }
        p.section(str(S.mode_default)); for (x in screens) p.choice(x.title, null, Mode.names, Prefs.mode(x)) { Prefs.setMode(x, it); show() }
        p.section(str(S.scheme)); for (x in screens) p.choice(x.title, null, Schemes.names, Prefs.scheme(x)) { Prefs.setScheme(x, it); show() }
        p.section(str(S.split)); p.toggle(str(S.dup_keys), null, Prefs.dupKeys) { Prefs.dupKeys = it }; p.toggle(str(S.split_space), null, Prefs.splitSpace) { Prefs.splitSpace = it }
        p.choice(str(S.split_bar), null, listOf(str(S.split_bar_all), str(S.split_bar_words)), if (Prefs.splitBar) 0 else 1) { Prefs.splitBar = it == 0; show() }
        if (Prefs.splitBar) p.toggle(str(S.twin), null, Prefs.twin) { Prefs.twin = it }
        p.both(str(S.pad), str(S.pad_sub), Prefs.pad, set = { Prefs.pad = it }) { go("pad") }
        p.section(str(S.one_hand)); p.toggle(str(S.rail), null, Prefs.rail) { Prefs.rail = it }; p.toggle(str(S.flick), str(S.flick_sub), Prefs.flickHand) { Prefs.flickHand = it; listen() }
        val (bar, line) = p.gauge(str(S.flick_level), str(S.flick_low), str(S.flick_high), Prefs.flickLevel, str(S.flick_note)) { Prefs.flickLevel = it }
        flicked = { side, force -> val f = (force * 100).toInt().coerceIn(0, 100); bar.mark = f; val far = f >= Prefs.flickLevel; line.text = str(if (side == HandLogic.Side.LEFT) (if (far) S.flicked_left else S.flicked_left_weak) else if (far) S.flicked_right else S.flicked_right_weak) }
        p.section(str(S.walking)); p.toggle(str(S.walk), str(S.walk_sub), Prefs.walkAssist) { Prefs.walkAssist = it }
    }

    /** Text that is long enough to find one's way in with the touchpad, and what keeps it from opening there. */
    private fun pad(p: Page) {
        val here = Posture.of(resources.configuration)
        p.toggle(str(S.pad), str(S.pad_sub), Prefs.pad) { Prefs.pad = it; show(false) }; if (!Prefs.pad) return
        p.note(str(S.pad_moves))
        if (Prefs.mode(here) != Mode.SPLIT) { p.note(str(S.pad_split)); p.button(str(S.pad_use_split, here.title, Mode.names[Mode.SPLIT])) { Prefs.setMode(here, Mode.SPLIT); show(false) } }
        p.section(str(S.try_it)); p.note(str(S.pad_how))
        lateinit var e: EditText; p.row(str(S.pad_again)) { val was = e.text.toString(); var t = samples(); while (t == was) t = samples(); e.setText(t) }
        e = p.field(str(S.pad_text), "", samples(), lines = 2)
    }
    /** Three of the Chinese pieces and one in another language. */
    private fun samples(): String { val (zh, other) = assets.open("sample.txt").bufferedReader().use { it.readText() }.trim().split("\n\n\n").partition { t -> t[0] in '\u4e00'..'\u9fff' && t.none { it in '\u3040'..'\u30ff' } }
        return (zh.shuffled().take(3) + other.random()).joinToString("\n\n\n") }

    private fun adjust(p: Page) {
        p.section(str(S.try_it)); val e = p.field(str(S.type_here), "", "", lines = 2)
        p.button(str(S.adjust_start)) { val m = getSystemService(InputMethodManager::class.java); val on = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true
            if (!on) toast(str(S.switch_first, name)) else { TypemoreService.adjustNext = true; e.requestFocus(); m.hideSoftInputFromWindow(e.windowToken, 0); e.postDelayed({ m.showSoftInput(e, 0) }, 250) } }
        p.toggle(str(S.per_form), str(S.per_form_sub), Prefs.perForm) { Prefs.perForm = it }
        p.section(str(S.adjust_how)); p.note(str(S.adjust_note))
        p.section(str(S.adjust_reset_section)); p.row(str(S.adjust_reset)) { p.confirm(str(S.adjust_reset_ask), str(S.adjust_reset_msg), str(S.adjust_reset_yes)) { dev.typemore.ime.layout.Arranges.clear(); toast(str(S.adjust_reset_done)) } }
    }

    private fun clip(p: Page) {
        p.section(str(S.clip_history)); p.toggle(str(S.clip_keep), null, Prefs.clip) { Prefs.clip = it }; p.toggle(str(S.clip_images), null, Prefs.clipImages) { Prefs.clipImages = it }
        p.toggle(str(S.clip_shots), str(S.clip_shots_sub), Prefs.clipShots && Shots.allowed(this)) { shots(it) }
        p.toggle(str(S.clip_suggest), null, Prefs.clipSuggest) { Prefs.clipSuggest = it }
        p.toggle(str(S.clip_sensitive), str(S.clip_sensitive_sub), Prefs.clipSensitive) { Prefs.clipSensitive = it }
        p.section(str(S.clip_links)); p.open("links", str(S.clip_links_sub), Prefs.links) { Prefs.links = it }; p.open("codes", null, Prefs.codes && Codes.allowed(this), codes::turn)
        p.section(str(S.clip_time))
        val days = listOf(0, 1, 7, 30, 90, 365); p.choice(str(S.clip_text), null, days.map { if (it == 0) str(S.clip_forever) else count(R.plurals.days, it) }, days.indexOf(Prefs.clipDays).coerceAtLeast(0)) { Prefs.clipDays = days[it]; show() }
        val mins = listOf(5, 10, 30, 60, 1440); p.choice(str(S.clip_brief), null, mins.map { if (it < 60) count(R.plurals.minutes, it) else if (it < 1440) count(R.plurals.hours, it / 60) else count(R.plurals.days, it / 1440) }, mins.indexOf(Prefs.clipBrief).coerceAtLeast(0)) { Prefs.clipBrief = mins[it]; show() }
        p.row(str(S.clip_clear)) { p.confirm(str(S.clip_clear_ask), str(S.clip_clear_msg), str(S.clear)) { ClipStore.get(this).clearUnpinned(); toast(str(S.cleared)) } }
    }

    private fun shots(on: Boolean) {
        if (!on) { Prefs.clipShots = false; return }; if (Shots.allowed(this)) { granted(); return }; requestPermissions(Shots.ask, 5)
    }
    private fun granted() { Shots.begin(this); show(); toast(str(S.shots_on)) }
    override fun onRequestPermissionsResult(req: Int, names: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(req, names, r); if (req != 5 || names.isEmpty()) return; if (Shots.allowed(this)) granted() else { show(); shotsRefused() } }

    private var saving: Pair<String, Int>? = null
    private fun words(p: Page) {
        val busy = Books.busy; val all = Books.list(this)
        p.section(str(S.import_)); p.row(busy ?: str(S.import_file), if (busy != null) str(S.books_background) else null) { if (Books.busy == null) @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 3) }
        p.note(str(S.books_formats))
        if (all.isNotEmpty()) p.section(str(S.books_mine)); for (b in all) { val title = b.title.ifEmpty { b.format }; p.row(title, "${b.format} · ${count(R.plurals.n_words, b.words)}") { if (Books.busy == null) AlertDialog.Builder(this).setTitle(title).setItems(arrayOf(str(S.export), str(S.delete))) { _, i -> if (i == 0) format(b.id, title) else p.confirm(str(S.delete_ask, title), str(S.books_delete_msg), str(S.delete)) { Books.delete(this, b) } }.show() } }
        p.section(str(S.export)); p.row(str(S.books_export_own)) { if (Books.busy == null) format("", str(S.books_file_own)) }; if (all.isNotEmpty()) p.row(str(S.books_export_all)) { if (Books.busy == null) format("*", str(S.books_file_all)) }
        p.note(str(S.books_own_note, Books.formats[Books.OWN].title))
    }
    private fun backup(p: Page) {
        val busy = Books.busy; if (busy != null) p.note(busy); fun free(f: () -> Unit) { if (Books.busy == null) f() }
        p.section(str(S.export)); p.toggle(str(S.backup_words), null, withWords) { withWords = it }
        p.button(str(S.export)) { free { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE, "typemore-${java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date())}.zip"), 8) } }
        p.note(str(S.backup_never)); p.section(str(S.import_)); p.row(str(S.import_file)) { free { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 9) } }
        val f = Backup.before(this); if (f.exists()) p.row(str(S.backup_before), java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(f.lastModified()))) { free { restore { f.inputStream() } } }
    }
    /** Asks before anything is replaced. */
    private fun restore(open: () -> java.io.InputStream) = Books.job(str(S.backup_importing)) { val n = open().use { Backup.read(this, it) }; runOnUiThread { if (isDestroyed) n.drop() else ask(n) }; null }
    private fun ask(n: Backup.Content) { AlertDialog.Builder(this).setTitle(str(S.backup_ask)).setMessage(str(if (n.dir != null) S.backup_ask_all else S.backup_ask_msg)).setPositiveButton(str(S.backup_yes)) { _, _ -> Backup.import(this, n) }.setNegativeButton(str(S.cancel)) { _, _ -> n.drop() }.setOnCancelListener { n.drop() }.show() }
    private fun format(from: String, title: String) { val f = Books.formats; val order = listOf(Books.OWN) + f.indices.filter { it != Books.OWN }
        AlertDialog.Builder(this).setTitle(str(S.books_format)).setItems(order.map { if (f[it].zh && f[it].ja) f[it].title else str(if (f[it].zh) S.books_only_zh else S.books_only_ja, f[it].title) }.toTypedArray()) { _, i -> val x = f[order[i]]; saving = from to order[i]
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(x.mime).putExtra(Intent.EXTRA_TITLE, "${title.replace(Regex("[/\\\\:*?\"<>|]"), " ")}.${x.ext}"), 4) }.show() }
    /** A job began or ended, maybe while this was in the background. */
    private fun books() { if (stack.last() == "words") show() else if (stack.last() == "backup") { runCatching { dev.typemore.ime.ui.Girls.settle(this) }; retheme(); show() }; val (t, m) = Books.news ?: return; Books.read(); AlertDialog.Builder(this).setTitle(t).setMessage(m.ifEmpty { null }).setPositiveButton(str(S.got_it), null).show() }

    private fun translate(p: Page) {
        p.section(str(S.tr_providers)); val all = Profiles.all()
        for ((i, x) in all.withIndex()) { val bad = Llm.trouble(x)
            p.entry(if (all.size > 1) i + 1 else 0, x.name, if (!x.ready) (str(if (x.model.isBlank()) S.tr_no_model else S.tr_no_key)) else bad ?: x.model, bad != null || !x.ready, x.on, x.ready, if (i == 0) null else ({ Profiles.store(all.toMutableList().also { it.removeAt(i); it.add(i - 1, x) }); show() }), { on -> x.on = on; Profiles.store(all) }) { editing = x.copy(); go("profile") } }
        p.row(str(S.tr_add)) { AlertDialog.Builder(this).setTitle(str(S.tr_pick)).setItems(Providers.all.map { it.name }.toTypedArray()) { _, i -> val s = Providers.all[i]; editing = Profile(System.currentTimeMillis(), s.name.substringBefore("（").substringBefore(" ("), s.anthropic, s.url, s.model, "", ""); go("profile") }.show() }
        if (all.isEmpty()) p.note(str(S.tr_own_key)) else if (all.size > 1) p.note(str(S.tr_order))
        fun into(title: String, now: String, l: List<String>, set: (String) -> Unit) = p.row(title, null, now) { pick(title, now, l) { set(it); show() } }
        p.section(str(S.tr_target)); into(str(S.tr_from_own, Into.own), Into.abroad, Langs.ALL - Into.own, Into::abroad); into(str(S.tr_from_other), Into.home, Langs.ALL, Into::home)
        p.section(str(S.tr_live))
        p.slider(str(S.tr_delay), 150, 1500, 50, Prefs.trDelay, { str(S.ms, it) }) { Prefs.trDelay = it }; p.note(str(S.tr_live_sub))
        p.section(str(S.tr_clip)); p.toggle(str(S.tr_auto), null, Prefs.trAutoClip) { Prefs.trAutoClip = it }
        p.section(str(S.tr_prefs)); val e = p.field(str(S.tr_style), str(S.tr_style_hint), Prefs.trStyle, lines = 3); e.watch { Prefs.trStyle = it.trim() }
        p.note(str(S.tr_menu, str(S.translate_action)))
    }
    private fun pick(title: String, now: String, l: List<String>, set: (String) -> Unit) { AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(l.toTypedArray(), l.indexOf(now)) { d, i -> d.dismiss(); set(l[i]) }.setNeutralButton(str(S.tr_other)) { _, _ -> val e = EditText(this).apply { setText(now) }; AlertDialog.Builder(this).setTitle(str(S.tr_other_title)).setView(e).setPositiveButton(str(S.ok)) { _, _ -> e.text.toString().trim().take(40).takeIf { it.isNotEmpty() }?.let(set) }.show() }.show() }

    private fun profile(p: Page) {
        val x = editing ?: run { back(); return }
        val known = Providers.of(x.url); lateinit var url: EditText; lateinit var name: EditText
        fun address() { url = p.field(str(S.api_url), "https://…", x.url, uri = true) }
        p.section(if (known != null) x.name else str(if (x.anthropic) S.api_anthropic else S.api_openai)); if (known == null) address()
        val key = p.field(str(S.api_key), if (known != null) "" else str(S.api_key_local), x.key, secret = true)
        if (known != null) p.row(str(S.api_key_get), Uri.parse(known.console).host) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(known.console))) }
        val model = p.field(str(S.api_model), str(S.api_model_hint), x.model); var ids = emptyList<String>(); var asked = ""; var choose: () -> Unit = {}
        val status = p.row(str(S.api_model_pick), str(S.api_model_wait)) { choose() }.findViewWithTag<android.widget.TextView>("sub")
        p.section(str(S.advanced)); name = p.field(str(S.name), "", x.name); if (known != null) address(); val extra = p.field(str(S.api_extra), str(S.api_extra_hint), x.extra)
        // The key goes only to the address shown, and never to one that is still being typed.
        fun refresh(open: Boolean = false) {
            val u = url.text.toString().trim(); val k = key.text.toString().trim(); val host = Uri.parse(u).host; if (host.isNullOrEmpty() || known != null && k.length < 8) { if (open) toast(str(if (host.isNullOrEmpty()) S.api_need_url else S.api_need_key)); return }
            val q = "$u|$k"; if (!open && q == asked) return; asked = q; status.text = str(S.api_models_loading)
            Llm.models(Profile(0, "", x.anthropic, u, "", k, "")) { l, e, denied -> runOnUiThread { if (isDestroyed || asked != q || page !== p) return@runOnUiThread
                val now = model.text.toString().trim()
                if (l == null) { status.text = (e ?: str(S.api_models_failed)).let { if (now.isEmpty() || denied) it else str(S.api_models_none, it) }; return@runOnUiThread }
                ids = l
                status.text = when { now.isEmpty() -> str(S.api_models_pick, l.size); now !in l -> str(S.api_model_gone, now); else -> str(S.api_models, l.size) }
                if (open) choose() } }
        }
        choose = { if (ids.isEmpty()) refresh(true) else p.search(str(S.api_model_pick), ids) { model.setText(it); status.text = str(S.api_models, ids.size) } }
        // Built again after folding, the address may be half typed.
        val later = Runnable { if (page === p && !(url.hasFocus() && url.text.toString() != x.url)) refresh() }; key.watch { key.removeCallbacks(later); key.postDelayed(later, 600) }; url.setOnFocusChangeListener { _, f -> if (!f && page === p) refresh() }
        // A new local entry still shows the example address, which is not theirs to contact.
        if (x.key.isNotEmpty() || x.model.isNotEmpty()) key.post(later)
        fun read(): Profile? { x.name = name.text.toString().trim().ifEmpty { str(S.api_unnamed) }; x.url = url.text.toString().trim(); x.key = key.text.toString().trim(); x.model = model.text.toString().trim(); x.extra = extra.text.toString().trim()
            val u = Uri.parse(x.url); if (u.scheme !in listOf("http", "https") || u.host.isNullOrEmpty()) { toast(str(S.api_bad_url)); return null }; if (x.extra.isNotEmpty() && runCatching { JSONObject(x.extra) }.isFailure) { toast(str(S.api_bad_extra)); return null }; return x }
        p.row(str(S.api_test)) { val r = read() ?: return@row; if (!r.ready) { toast(str(S.api_need_all)); return@row }; val t0 = System.currentTimeMillis(); var first = 0L; val d = AlertDialog.Builder(this).setTitle(str(S.api_test)).setMessage(str(S.api_testing)).setPositiveButton(str(S.got_it), null).show()
            val call = Llm.start(r.copy(), Prompt.system("日本語", null, false), Prompt.user("今天天气真好，要不要一起去秋叶原？"), object : Llm.Listener { override fun onText(soFar: String) { if (first == 0L) first = System.currentTimeMillis() - t0; runOnUiThread { d.setMessage(soFar) } }; override fun onDone(text: String) { val all = System.currentTimeMillis() - t0; runOnUiThread { d.setMessage("$text\n\n" + str(S.api_timing, if (first == 0L) all else first, all)) } }; override fun onError(message: String) { runOnUiThread { d.setMessage(message) } } }); d.setOnDismissListener { call.cancel() } }
        if (x.url.startsWith("http://")) p.note(str(S.api_plain))
        if (x.anthropic) p.note(str(S.api_claude))
        p.note(str(S.api_safe))
        p.button(str(S.save)) { val r = read() ?: return@button; val a = Profiles.all(); val i = a.indexOfFirst { it.id == r.id }; val n = if (i < 0) a + r else a.toMutableList().also { it[i] = r }; val ok = Profiles.store(n); toast(str(if (ok) S.saved else S.api_no_store)); back() }
        if (Profiles.all().any { it.id == x.id }) p.button(str(S.delete), false) { p.confirm(str(S.delete_ask, x.name), str(S.api_delete_msg), str(S.delete)) { Profiles.store(Profiles.all().filter { it.id != x.id }); back() } }
    }

    private fun layouts(p: Page) {
        val on = Prefs.languages; for (f in Form.entries) { if (!(if (f == Form.ZHUYIN) Prefs.zhuyin && Lang.HANT in on else on.any { Lang.base(it) == f.lang })) continue; val s = Layouts.standard(f); p.section(s.title)
            for (inner in if (hasInner()) listOf(false, true) else listOf(false)) { val now = Layouts.chosen(this, f, inner); val opts = listOf<Layout?>(null) + (listOfNotNull(now) + Layouts.custom(this).filter { it.kind == s.kind }).distinctBy { it.id }; p.choice(str(if (inner) S.layout_inner else S.layout_outer), null, opts.map { it?.title ?: str(S.standard) }, opts.indexOfFirst { it?.id == now?.id }.coerceAtLeast(0)) { Prefs.setLayoutId(f, inner, opts[it]?.id); show() } } }
        p.section(str(S.layouts_mine)); val mine = Layouts.custom(this); for (x in mine) p.row(x.name, str(S.layout_size, x.rows.size, x.rows.sumOf { it.keys.size })) { AlertDialog.Builder(this).setTitle(x.name).setItems(arrayOf(str(S.edit), str(S.export), str(S.delete))) { _, i -> when (i) { 0 -> edit(x.id); 1 -> { exporting = x; @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "${x.name}.json"), 2) }; else -> p.confirm(str(S.delete_ask, x.name), str(S.layout_delete_msg), str(S.delete)) { Layouts.delete(this, x.id); show() } } }.show() }
        p.row(str(S.layout_new)) { val b = Form.entries.map(Layouts::standard); AlertDialog.Builder(this).setTitle(str(S.layout_base)).setItems(b.map { it.title }.toTypedArray()) { _, i -> val n = Layouts.own(b[i], str(S.mine, b[i].title)); Layouts.save(this, n); edit(n.id) }.show() }
        p.row(str(S.import_file)) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) }
    }
    private fun edit(id: String) = startActivity(Intent(this, LayoutEditorActivity::class.java).putExtra("id", id))
    /** Every way of opening another app ends up here; some devices lack the one asked for. */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION") override fun startActivityForResult(i: Intent, req: Int, o: Bundle?) { try { super.startActivityForResult(i, req, o) } catch (_: android.content.ActivityNotFoundException) { toast(if (i.action == Settings.ACTION_INPUT_METHOD_SETTINGS) str(S.enable_by_hand, name) else str(S.no_app)) } }
    @Suppress("OVERRIDE_DEPRECATION") override fun onActivityResult(req: Int, res: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(req, res, d); if (res != RESULT_OK) return
        if (req == 8) { d?.data?.let { Backup.export(this, withWords, it) }; return }; if (req == 9) { d?.data?.let { u -> restore { contentResolver.openInputStream(u) ?: throw java.io.IOException(str(S.cannot_read)) } }; return }
        if (req == 3) { val many = d?.clipData; val l = if (many != null) List(many.itemCount) { many.getItemAt(it).uri }.filterNotNull() else listOfNotNull(d?.data); if (l.isNotEmpty()) Books.import(this, l); return }
        val u = d?.data ?: return; if (req == 5 || req == 6) { colours.file(req, u); return }; if (req == 7) { Diary.export(this, u) { e -> runOnUiThread { toast(if (e == null) str(S.exported) else str(S.failed, e)) } }; return }; if (req == 4) { val (from, f) = saving ?: return; Books.export(this, from, f, u); return }
        try { if (req == 1) { val t = contentResolver.openInputStream(u)!!.use { val b = it.readNBytesCompat(1 shl 20); String(b) }; val l = Layouts.import(this, t); toast(str(S.imported, l.name)); show() } else if (req == 10) { contentResolver.openOutputStream(u, "wt")!!.use { it.write(Crash.all().joinToString("\n\n") { r -> r.text }.toByteArray()) }; toast(str(S.exported)) } else if (req == 2) { val x = exporting ?: return; contentResolver.openOutputStream(u, "wt")!!.use { it.write(x.toJson().toString(2).toByteArray()) }; toast(str(S.exported)) } } catch (e: Exception) { toast(str(S.failed, e.message ?: str(S.cannot_read))) } }
    fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (o.size() <= max) { val n = read(b); if (n < 0) return o.toByteArray(); o.write(b, 0, n) }; throw java.io.IOException(str(S.too_big)) }

    private fun debug(p: Page) {
        Diary.init(this); p.section(str(S.debug_record)); p.toggle(str(S.debug_on), null, Prefs.debug) { Prefs.debug = it; menu() }
        p.section(str(S.debug_file)); val size = p.row(str(S.export), str(S.debug_reading)) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "typemore-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.ROOT).format(java.util.Date())}.jsonl"), 7) }
        Diary.look { n, since -> runOnUiThread { size.isEnabled = n > 0; size.findViewWithTag<android.widget.TextView>("sub").text = if (n == 0L) str(S.debug_empty) else str(S.debug_since, android.text.format.Formatter.formatShortFileSize(this, n), android.text.format.DateUtils.formatDateTime(this, since, android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_NO_YEAR or android.text.format.DateUtils.FORMAT_ABBREV_MONTH)) } }
        p.row(str(S.clear)) { p.confirm(str(S.debug_clear_ask), str(S.debug_clear_msg), str(S.clear)) { Diary.clear { runOnUiThread { toast(str(S.cleared)); if (stack.last() == "debug") show() } } } }
        p.note(str(S.debug_note))
        p.section(str(S.crash_section)); val all = Crash.all(); if (all.isEmpty()) { p.row(str(S.crash_none), f = null); return }
        for (r in all) { val at = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(r.time)); p.row(at, r.head) { tell(r, at) } }
        p.row(str(S.export)) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "typemore-crash-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.ROOT).format(java.util.Date())}.txt"), 10) }
        p.row(str(S.clear)) { p.confirm(str(S.crash_clear_ask), str(S.debug_clear_msg), str(S.clear)) { Crash.clear(); toast(str(S.cleared)); show() } }
    }

    private fun about(p: Page) {
        p.section(if (name == "Typemore") name else "$name · Typemore"); p.row(str(S.version), null, version, f = null); News.since("", version).let { l -> if (l.isNotEmpty()) p.row(str(S.news)) { tell(str(S.news), l) } }
        update = p.row(str(S.update_check), null, "") { look() }.findViewWithTag<TextView>("value").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }; found()
        p.row(str(S.source), Updates.HOME.substringAfter("//")) { web(Updates.HOME) }
        // Written by the engine, see engine/crates/jni/src/host.rs: places in the source, nothing of what was typed.
        val broke = java.io.File(filesDir, "engine-errors.txt").takeIf { it.exists() }?.readLines().orEmpty(); if (broke.isNotEmpty()) p.row(str(S.engine_errors), str(S.engine_errors_sub), "×${broke.size}") { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", "Typemore $version\n" + broke.groupingBy { it }.eachCount().entries.joinToString("\n") { (l, n) -> "$l ×$n" })); toast(str(S.copied)) }
        p.section(str(S.about_data)); p.note(resources.openRawResource(R.raw.notice).bufferedReader().use { it.readText() }); p.open("licenses")
    }
    private val version get() = Prefs.version(this)
    /** What came of looking for a new version: here and not on the page, which folding builds again. */
    private var found: () -> Unit = {}; private var update: TextView? = null; private var looking = false
    private fun look() {
        if (looking) return; looking = true; fun say(f: () -> String) { found = { update?.text = f() }; found() }; say { str(S.update_busy) }
        kotlin.concurrent.thread(name = "update") { val r = runCatching { Updates.latest() }.getOrNull(); runOnUiThread { looking = false; if (isDestroyed) return@runOnUiThread
            if (r == null) say { str(S.update_failed) } else if (!Updates.newer(r.version, version)) say { str(S.update_none) }
            else { say { str(S.update_new, r.version) }; if (top == "about") AlertDialog.Builder(this).setTitle(str(S.update_new, r.version)).setMessage(r.notes).setPositiveButton(str(S.update_get)) { _, _ -> web(r.url) }.setNegativeButton(str(S.cancel), null).show() } } }
    }
    private fun web(url: String) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: android.content.ActivityNotFoundException) { toast(str(S.no_browser)) } }
    private fun licenses(p: Page) { for (s in assets.open("LICENSES.txt").bufferedReader().use { it.readText() }.split("=".repeat(60) + "\n").filter { it.isNotBlank() }) p.note(s.trim()) }

    companion object {
        private const val FIRST = "input"
        internal val titles = mapOf("input" to S.page_input, "feel" to S.page_feel, "girl" to S.page_girl, "hands" to S.page_hands, "adjust" to S.page_adjust, "pad" to S.pad_what, "clip" to S.page_clip, "words" to S.page_words, "backup" to S.page_backup, "translate" to S.page_translate, "profile" to S.page_profile, "layouts" to S.page_layouts, "debug" to S.page_debug, "about" to S.page_about, "licenses" to S.page_licenses, "looks" to S.page_looks, "links" to S.page_links, "codes" to S.page_codes, "apps" to S.page_apps, "touch" to S.page_touch, "learned" to S.page_learned, "tune" to S.page_tune, "share" to S.page_share, "run" to S.page_run, "tune_log" to S.tune_chat_history, "mcp" to S.page_mcp, "rules" to S.page_rules, "rule" to S.page_rule)
        internal val FUZZY = listOf("zh = z", "ch = c", "sh = s", "n = l", "f = h", "r = l", "ang = an", "eng = en", "ing = in")
    }
}
