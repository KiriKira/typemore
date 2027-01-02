package dev.typemore.ime.ime

import android.annotation.TargetApi
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Region
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import dev.typemore.ime.Crash
import dev.typemore.ime.Form
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.Schemes
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.code.Code
import dev.typemore.ime.code.Codes
import dev.typemore.ime.layout.Arrange
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Bare
import dev.typemore.ime.layout.Digit
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.layout.Screen
import dev.typemore.ime.settings.LayoutEditorActivity
import dev.typemore.ime.llm.Incoming
import dev.typemore.ime.llm.Into
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.llm.Outgoing
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.nextLang
import dev.typemore.ime.sensor.HandDetector
import dev.typemore.ime.sensor.HandLogic
import dev.typemore.ime.settings.ClipEditActivity
import dev.typemore.ime.settings.PictureEditActivity
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.str
import dev.typemore.ime.ui.Adjust
import dev.typemore.ime.ui.CandPanel
import dev.typemore.ime.ui.ClipPanel
import dev.typemore.ime.ui.EmojiPanel
import dev.typemore.ime.ui.EmojiSearch
import dev.typemore.ime.ui.rememberEmoji
import dev.typemore.ime.ui.Flight
import dev.typemore.ime.ui.Floats
import dev.typemore.ime.ui.KeyBar
import dev.typemore.ime.ui.Icons
import dev.typemore.ime.ui.KeyPicker
import dev.typemore.ime.ui.KeyboardView
import dev.typemore.ime.ui.Pad
import dev.typemore.ime.ui.ResultPanel
import dev.typemore.ime.ui.Sheet
import dev.typemore.ime.ui.Shown
import dev.typemore.ime.ui.Stage
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.TilePanel
import dev.typemore.ime.ui.ToolPanel
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.modeTiles

class TypemoreService : InputMethodService(), KeyboardView.Host, StripView.Host, Stage.Host, Adjust.Host, ClipPanel.Host, Controller.Out, Pad.Host, Sheet.Host, SharedPreferences.OnSharedPreferenceChangeListener {
    /** Asynchronous messages overtake pending layout passes, so results are drawn in the very next frame. */
    private val ui = Handler.createAsync(Looper.getMainLooper())
    private lateinit var ctl: Controller; private lateinit var store: ClipStore; private lateinit var hands: HandDetector
    private lateinit var theme: Theme; private var stage: Stage? = null
    private var posture = Posture.OUTER_PORT; private var field: Field? = null
    private enum class Page { MAIN, SYM1, SYM2, NUM, /** The digits that suit the field, see [Field.digit]. */ DIGITS }
    private var page = Page.MAIN; private var lang = 0; /** The language it starts with. */ private var first = 0; private var incognito = false; private var lastKey = 0L; private var layoutVersion = 0; private var translating = false
    private var visible = false

    // panels are built on first use and dropped when memory gets tight
    private var emoji: EmojiPanel? = null; private var clips: ClipPanel? = null; private var cands: CandPanel? = null; private var tiles: TilePanel? = null; private var result: ResultPanel? = null

    override fun onCreate() {
        super.onCreate(); live = this; Prefs.init(this); posture = Posture.of(resources.configuration); first = Prefs.languages[0]; lang = first; theme = Theme(this)
        dev.typemore.ime.engine.Dicts.prepare(this); ctl = Controller(this, this); store = ClipStore.get(this); store.onCopied = ::copied; store.onEdited = ::edited; store.onWritten = ::written; store.onChanged = { if (stage?.panel === clips) clips?.load(true); beside()?.load(true); fresh?.let { f -> store.has(f.id) { if (!it && fresh === f) { fresh = null; retract.run() } } } }; store.listen(); Codes.onFound = ::found
        hands = HandDetector(this, { Prefs.flickLevel / 100f }, { stage?.display?.rotation ?: 0 }, ::flicked) { w -> stage?.keyboard?.walking = w }; Prefs.sp.registerOnSharedPreferenceChangeListener(this)
    }
    override fun onDestroy() { endSearch(); live = null; Prefs.sp.unregisterOnSharedPreferenceChangeListener(this); hands.set(false, false); store.unlisten(); store.onCopied = null; store.onEdited = null; store.onWritten = null; floats?.clear(); store.onChanged = null; Codes.onFound = null; super.onDestroy(); /* ends the input first, if the keyboard is still open */ ctl.shutdown() }

    override fun onCreateInputView(): View {
        endSearch()
        window?.window?.let { w ->
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false); w.navigationBarColor = if (Build.VERSION.SDK_INT >= 30) Color.TRANSPARENT else theme.bg; if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false }
        theme = Theme(this); val s = Stage(this, theme, this, this, this); stage = s; emoji = null; clips = null; cands = null; tiles = null; result = null; picker = null; trial = null
        s.setOnApplyWindowInsetsListener { _, i -> val b = if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars()).bottom else 0; inset = b; if (s.setBottomInset(b)) arrange(false); i }
        if (Build.VERSION.SDK_INT >= 35) for (v in listOf(s, s.keyboard, s.overlay, s.strip)) v.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        arrange(false); kept?.let { s.openBoard(Sheet(this, theme, it, this), false) }; floats?.restyle(theme); return s
    }
    override fun setInputView(view: View) { super.setInputView(view); navIcons() }
    private fun navIcons() { if (Build.VERSION.SDK_INT >= 30) { val f = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; window?.window?.insetsController?.setSystemBarsAppearance(if (theme.dark) 0 else f, f) } }
    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        if (!goesOn(info, restarting)) endSearch(); super.onStartInputView(info, restarting); visible = true; val f = Field(currentInputConnection, info).also { field = it }
        if (Layouts.version != layoutVersion) layoutVersion = Layouts.version
        if (!restarting) { page = if (f.numeric) Page.DIGITS else Page.MAIN; stage?.closePanel(); if (translating) translate(false) }
        visit(f, info.packageName, restarting); val l = suited(f); debug(); posture = Posture.of(resources.configuration); ctl.begin(f, l, posture, restarting); attend(); if (search == null) { shownLang = l; arrange(false); enterKey(f); stage?.keyboard?.canGlide = f.compose }; if (adjustNext) { adjustNext = false; ui.post { adjust() } }; stage?.hushed = locked(); sense(); floatAsked(); beside()?.opened(); if (!restarting) { late = false; store.catchUp(); offer(); crashed(); again(f) }
    }
    private var shownLang = 0
    /** Addresses are in English letters, whatever else is being written. Browsers ask for one where many people search in their own language, so there the one chosen last stays. */
    private fun suited(f: Field?) = if (f?.latin != true) lang else if (f.uri && Prefs.enabled(Prefs.uriLang)) Prefs.uriLang else Lang.EN
    /** Says so once if the app crashed. It gives way as soon as something is typed; the settings ask again. */
    private fun crashed() { if (!Crash.due || locked()) return; val s = stage?.strip ?: return; if (s.prompting || stage?.adjust != null) return; Crash.told(); s.prompt(StripView.Prompt(R.drawable.ic_info, str(S.crash_strip), null, listOf(str(S.crash_look) to { openSettings("debug", "crash") }))) }
    // Some apps have keys of their own and keep their own language, see [Apps]. The one that all the others share waits meanwhile.
    private var home: String? = null; private var rule: Apps.Rule? = null; private var common = 0
    private fun visit(f: Field, app: String?, again: Boolean) {
        val was = rule; val r = Apps.of(app); rule = r; if (app != home) { home = app; if (was == null) common = lang; lang = r?.let { Apps.start(app!!, it) } ?: common; if (!Prefs.enabled(lang)) lang = first } else if (was != null && r == null) lang = common else if (was == null && r != null) common = lang
        f.terminal = r?.kind == Apps.Kind.TERMINAL; if (!again) ctrl = 0
        // Whatever kind of field it is comes first: digits, a password and an address need none of these keys. Terminals like to say that they are a password that can be read.
        val keys = if (r == null || f.numeric || f.password && !(f.terminal && f.visible) || f.latin && !f.password && !f.terminal) emptyList() else r.kind.keys; val s = stage ?: return
        if (s.keys?.keys ?: emptyList<Key>() !== keys) s.setKeys(if (keys.isEmpty()) null else KeyBar(this, theme, keys, s.strip, ::onBar)); s.keys?.ctrl = ctrl
    }
    /** [K.CTRL] goes together with the next key (1) or with all of them (2). */
    private var ctrl = 0; set(v) { field = v; stage?.keyboard?.ctrl = v; stage?.keys?.ctrl = v }
    private fun onBar(k: Key) { settled.run(); if (k.code != K.TEXT) onKey(k, "", 0) else if (rule?.kind == Apps.Kind.NOTES) ctl.mark(k.text) else if (!chord(k, k.text)) ctl.insert(k.text) }
    /** Whether it went out together with Ctrl. */
    private fun chord(k: Key, text: String): Boolean {
        if (ctrl == 0 || k.nine) return false; var meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val code = when (k.code) { K.TEXT -> { val c = text.singleOrNull() ?: return false; if (c in 'A'..'Z') meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON; coded(c) }; K.SPACE -> KeyEvent.KEYCODE_SPACE; K.DEL -> KeyEvent.KEYCODE_DEL; K.ENTER -> KeyEvent.KEYCODE_ENTER; K.TAB -> KeyEvent.KEYCODE_TAB; K.ESC -> KeyEvent.KEYCODE_ESCAPE
            K.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT; K.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT; K.UP -> KeyEvent.KEYCODE_DPAD_UP; K.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN; K.HOME -> KeyEvent.KEYCODE_MOVE_HOME; K.END -> KeyEvent.KEYCODE_MOVE_END; else -> 0 }
        if (code == 0) return false; if (ctrl == 1) ctrl = 0; ctl.press(code, meta); return true
    }
    private fun coded(c: Char) = when (c) { in 'a'..'z' -> KeyEvent.KEYCODE_A + (c - 'a'); in 'A'..'Z' -> KeyEvent.KEYCODE_A + (c - 'A'); in '0'..'9' -> KeyEvent.KEYCODE_0 + (c - '0'); '/' -> KeyEvent.KEYCODE_SLASH; '-' -> KeyEvent.KEYCODE_MINUS; '\\' -> KeyEvent.KEYCODE_BACKSLASH; '[' -> KeyEvent.KEYCODE_LEFT_BRACKET; ']' -> KeyEvent.KEYCODE_RIGHT_BRACKET
        ',' -> KeyEvent.KEYCODE_COMMA; '.' -> KeyEvent.KEYCODE_PERIOD; ';' -> KeyEvent.KEYCODE_SEMICOLON; '\'' -> KeyEvent.KEYCODE_APOSTROPHE; '`' -> KeyEvent.KEYCODE_GRAVE; '=' -> KeyEvent.KEYCODE_EQUALS; else -> 0 }
    private fun debug() { if (Prefs.debug) Diary.init(this) }
    override fun onStartInput(info: EditorInfo, restarting: Boolean) { if (!goesOn(info, restarting)) endSearch(); super.onStartInput(info, restarting); if (!restarting) fill(emptyList(), emptyList()); if (info.packageName != asked?.packageName) away = true }
    override fun onUnbindInput() { endSearch(); super.onUnbindInput(); away = true }
    override fun onFinishInputView(finishing: Boolean) { endSearch(); super.onFinishInputView(finishing); visible = false; stage?.run { if (finishing) pad?.cancel() else dropPad() }; retract.run(); settled.run(); flight?.drop(); drop(); fill(emptyList(), emptyList()); adjusted(); stage?.dismiss(); heard = ""; if (translating) translate(false); ctl.end(); hands.set(false, false); stage?.run { keyboard.cancelTouches(); keyboard.touches.save(); overlay.reset(); (widget(K.PAD_CLIP) as? ClipPanel)?.closed(); (widget(K.PAD_TOUCH) as? Pad)?.cancel(); if (panel === clips) clips?.closed(); closePanel() } }
    override fun onWindowHidden() { endSearch(); super.onWindowHidden(); stage?.dropPad(); floats?.keyboard(Int.MAX_VALUE) }
    override fun onUpdateSelection(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) { super.onUpdateSelection(os, oe, ns, ne, cs, ce); ctl.selectionChanged(os, oe, ns, ne, cs, ce) }
    override fun onConfigurationChanged(c: Configuration) { posture = Posture.of(c); Icons.clear(); super.onConfigurationChanged(c); floats?.let { ui.post(it::refit) } }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= TRIM_MEMORY_UI_HIDDEN) { val p = stage?.panel; if (p !== emoji) emoji = null; if (p !== clips) clips = null; if (p !== cands) cands = null; if (p !== tiles) tiles = null; if (p !== result) result = null; if (p !== picker) picker = null; if (!visible) stage?.dropWidgets() } }
    override fun onComputeInsets(o: Insets) { super.onComputeInsets(o); val s = stage ?: return; if (s.height == 0) return; val c = IntArray(1); s.insets(c, o.touchableRegion); o.contentTopInsets = c[0]; o.visibleTopInsets = c[0]; o.touchableInsets = Insets.TOUCHABLE_INSETS_REGION; if (floats != null) { val top = top(s, c[0]); ui.post { if (visible) floats?.keyboard(top) } } }
    private val place = IntArray(2)
    /** Upper edge of the keyboard on the screen. A floating one has none. */
    private fun top(s: Stage, inset: Int): Int { if (inset >= s.height) return Int.MAX_VALUE; s.getLocationOnScreen(place); return place[1] + inset }
    override fun onInsetsChanged() { window?.window?.decorView?.requestLayout() }

    // ---------------------------------------------------------------- arrangement

    private val password get() = search == null && field?.password == true
    private fun layout(): Layout = when (page) { Page.MAIN -> Layouts.main(this, shownLang, posture).let { if (password && it.kind != Layout.Kind.QWERTY) Layouts.main(this, Lang.EN, posture) else it }.let { if (Prefs.numberRow || password) numbered(it) else it }
        Page.SYM1 -> Layouts.symbol(shownLang, 1); Page.SYM2 -> Layouts.symbol(shownLang, 2); Page.NUM -> Layouts.numbers(); Page.DIGITS -> Layouts.digits(field?.digit ?: Digit.ANY) }
    private val numberedCache = HashMap<Layout, Layout>()
    private fun numbered(l: Layout) = numberedCache.getOrPut(l) { Layouts.withNumberRow(l) }
    /** What the system keeps free below the keyboard, in px. */
    private var inset = 0; private fun insetDp() = inset / dp(1f)
    private fun screen(): Screen { val c = resources.configuration; val main = Layouts.main(this, shownLang, posture); val rows = if (page == Page.MAIN) layout().heightUnits else main.heightUnits + if (Prefs.numberRow && main.kind == Layout.Kind.QWERTY) .8f else 0f
        val mode = Prefs.mode(posture); val max = c.screenHeightDp * .62f
        val height = if (search == null) max else minOf(max, c.screenHeightDp - Stage.STRIP - EmojiSearch.HEIGHT - if (mode == Mode.FLOAT) 18f else insetDp())
        return Screen(mode, c.screenWidthDp.toFloat(), maxOf(4f, rows), !Prefs.splitSpace, height) }
    /** Puts mode, size and keys in line with the preferences. Animates when the user caused it. */
    private fun arrange(animate: Boolean) {
        val s = stage ?: return; val c = screen(); val m = c.mode
        // A terminal has no text to undo changes in. While the keys are being arranged all of them are there.
        val a = trial ?: Arranges.get(posture, c, insetDp(), Form.of(shownLang, posture)); val l = layout(); val bare = search == null && field?.raw == true && s.adjust == null
        // Thumbs miss the keys of bent rows in other ways than those of straight ones.
        s.keyboard.touches.use(posture.id + when (m) { Mode.LEFT -> "l"; Mode.RIGHT -> "r"; Mode.SPLIT -> if (a.arches(c) != null) "b" else "s"; else -> "" })
        s.configure(if (bare) Bare.of(l) else l, shownLang, if (bare) Bare.of(a) else a, c, animate); if (page != Page.MAIN || !Lang.han(shownLang)) s.keyboard.side = emptyArray()
    }
    private fun enterKey(f: Field) { val i = when (f.action) { EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_search; EditorInfo.IME_ACTION_SEND -> R.drawable.ic_send; EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> R.drawable.ic_arrow_forward; EditorInfo.IME_ACTION_DONE -> R.drawable.ic_done; else -> R.drawable.ic_keyboard_return }
        breaks = f.acts; val up = !f.raw && !f.password && !f.numeric && f.lines; stage?.keyboard?.setEnter(i, "", if (!up) 0 else if (breaks) R.drawable.ic_keyboard_return else R.drawable.ic_send, up && !breaks) }
    /** Enter already does what the app asked for, so upwards it starts a new line. Otherwise that sends, and so does holding it. */ private var breaks = false
    override fun onEnterUp() { if (search != null) input.enter() else if (breaks) ctl.newline() else ctl.send() }
    /** Whether the touches may be learned from. */ private fun attend() { stage?.keyboard?.touches?.quiet = search != null || incognito || field?.learn == false }
    private fun setPage(p: Page) { page = p; arrange(true) }
    private fun setLang(l: Int) { if (l != shownLang) { input.language(l); shownLang = l }; if (search == null && field?.latin != true) { lang = l; val a = home; if (rule == null || a == null) Prefs.lang = l else Apps.leave(a, l) } else if (search == null && field?.uri == true) Prefs.uriLang = l; page = Page.MAIN; stage?.keyboard?.shift = 0; arrange(true) }
    /** Between simplified and traditional. Whoever has only one of them switched on has the other one from then on. */
    private fun turnHan() { val to = when (shownLang) { Lang.HANT -> Lang.ZH; Lang.ZH -> Lang.HANT; else -> Prefs.languages.firstOrNull(Lang::han) ?: Lang.ZH }; setLang(to); if (search == null) Prefs.swapHan(to) }
    override fun language(l: Int) { ui.post { setLang(l) } }
    private fun setMode(m: Int) { Prefs.setMode(posture, m); arrange(true); sense(); if (stage?.panel === tiles && tiles?.menu == false) fillTiles() }
    private fun sense() { val m = Prefs.mode(posture); val one = m == Mode.LEFT || m == Mode.RIGHT; hands.set(one && Prefs.flickHand || Prefs.walkAssist && !posture.inner, one && Prefs.flickHand) }
    private fun flicked(side: HandLogic.Side, h: HandLogic) {
        val s = stage ?: return; val to = if (side == HandLogic.Side.LEFT) Mode.LEFT else Mode.RIGHT; if (!visible || s.adjust != null || Prefs.mode(posture) == to) return
        // The thumb often rests on the keyboard while the arm swings. Tapping shakes the phone too, though, so then it takes a clearer flick.
        if (s.keyboard.isTouched || SystemClock.uptimeMillis() - lastKey < 350) { if (h.force < maxOf(Prefs.flickLevel / 100f + .13f, .31f)) return; s.keyboard.cancelTouches() }
        s.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.CLOCK_TICK)
        s.push = (if (to == Mode.RIGHT) 1 else -1) * dp(900).toFloat() * minOf(h.speed, 1.5f); setMode(to)
    }

    // ---------------------------------------------------------------- rearranging the keyboard on the keyboard itself

    /** What is being tried out while a finger is down. */
    private var trial: Arrange? = null; private var picker: KeyPicker? = null
    fun adjust() { val s = stage ?: return; if (s.adjust != null) return; closePanel(); if (translating) translate(false); s.keyboard.shift = 0; if (page != Page.MAIN) setPage(Page.MAIN); s.startAdjust(Adjust(this, theme, s, this)); if (field?.raw == true) arrange(false) }
    override fun adjusted() { val s = stage ?: return; if (s.adjust == null) return; trial = null; if (s.panel === picker) closePanel(); s.stopAdjust(); arrange(false) }
    override fun arranged(a: Arrange, keep: Boolean) { if (keep) { trial = null; Arranges.put(posture, Prefs.mode(posture), a, Form.of(shownLang, posture)) } else trial = a; arrange(false) }
    override fun shape(m: Int): String { trial = null; setMode(m); return posture.title }
    override fun startingArrange() = Arranges.default(posture, screen(), insetDp())
    override fun editKey(k: Key) { if (locked()) return; val l = layout(); adjusted(); requestHideSelf(0); startActivity(LayoutEditorActivity.ask(this, l, shownLang, posture, k).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    override fun asExtra(k: Key) = Layouts.asExtra(k, shownLang)
    override fun pickKey(wide: Boolean, then: (Key) -> Unit) {
        val s = stage ?: return; val p = picker ?: KeyPicker(this, theme) { c, k, r -> stage?.keyboard?.paint(c, k, r) }.also { picker = it }; fun f(vararg k: Int) = k.map { Key(it) }
        s.pauseAdjust(true); show(p); s.strip.prompt(StripView.Prompt(R.drawable.ic_add, str(S.pick_key), null, emptyList()) { closePanel() })
        val own = layout().rows.flatMap { it.keys }.filter { it.code == K.TEXT }.map(::asExtra).distinctBy { it.text }; val clip = latestCopy?.takeIf { it.isNotBlank() }?.let { listOf(Key(text = it.take(200), label = it.trim().replace('\n', ' ').let { t -> if (t.length > 4) t.take(3) + "…" else t })) } ?: emptyList()
        p.set(listOf(str(S.pick_common) to f(K.SPACE, K.DEL, K.ENTER, K.SEND, K.LANG, K.HANT) + Key(text = "，") + Key(text = "。") + Key(K.SYM, label = "?123") + Key(K.NUM, label = "123") + f(K.SHIFT, K.EMOJI, K.CLIP, K.TRANSLATE, K.HAND, K.HIDE), str(S.pick_cursor) to f(K.LEFT, K.RIGHT, K.UP, K.DOWN, K.HOME, K.END, K.ALL, K.COPY, K.CUT, K.PASTE, K.UNDO, K.REDO, K.TAB, K.ESC, K.CTRL)) + (if (wide) listOf(str(S.pick_pads) to K.WIDGETS.map { Key(it) }) else emptyList()) + (if (clip.isEmpty()) emptyList() else listOf(str(S.pick_copied) to clip)) + (str(S.pick_own) to own)) { k -> closePanel(); then(k) }
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences, k: String?) {
        // Only what is listed here may touch a running keyboard: other settings change while someone is typing into them.
        when { k == null -> return
            k in setOf("theme", "dynamic", "borders", "hints", "look", "looks") -> { theme = Theme(this); Icons.clear(); stage?.restyle(theme); floats?.restyle(theme); navIcons() }
            k in setOf("split_bar", "twin") -> { stage?.strip?.invalidate(); stage?.fills?.refresh(); stage?.fitPad() }
            k == "tools" -> stage?.strip?.tools = StripView.Tool.chosen
            k == "rail" -> arrange(false)
            k in setOf("dup_keys", "split_space") -> { setInputView(onCreateInputView()) }
            k in setOf("clip", "clip_images", "clip_shots", "clip_days", "clip_brief") -> store.watch()
            k == "debug" -> { debug(); ctl.debug() }
            k == "flick_hand" || k == "walk_assist" -> sense()
            ENGINE.has(k) || KEYS.has(k) -> { if (ENGINE.has(k)) ctl.reconfigure(); val to = Prefs.languages[0]; if (!Prefs.enabled(lang) || to != first) { lang = to; common = to; Prefs.lang = to; val l = suited(field); if (l != shownLang) { shownLang = l; ctl.language(l) } }; first = to; arrange(false) } }
    }

    // ---------------------------------------------------------------- keys

    override fun onTouch(down: Boolean) { lastKey = SystemClock.uptimeMillis(); if (down) { retract.run(); if (!erasing) settled.run() }; erasing = false }
    /** Backspace was touched: the button to take it back stays where it is, instead of going and coming with every touch. */ private var erasing = false
    // ---- the touchpad between the halves
    override fun onGap(x: Float, y: Float) { if (search == null) stage?.openPad(x, y, this) }
    override fun onPad(dx: Int, dy: Int, on: Boolean) = ctl.roam(dx, dy, on)
    /** Whether the app lets the cursor float with the finger. What is being translated is not in the app. */
    override val drifts get() = search == null && field?.drifts == true && !translating
    override fun onDrift(dx: Float, dy: Float, on: Boolean) = ctl.drift(dx, dy, on)
    override fun onPadSentence() { ctl.sentence { ok -> if (ok) ui.post { pads()?.selected() } } }
    private fun pads() = stage?.let { it.pad ?: it.widget(K.PAD_TOUCH) as? Pad }
    /** The clipboard beside the keys. */ private fun beside() = if (visible) stage?.widget(K.PAD_CLIP) as? ClipPanel else null
    override fun widget(code: Int): View? = when (code) { K.PAD_TOUCH -> stage?.let { Pad(this, theme, this, {}, true) {}.apply { rest() } }; K.PAD_CLIP -> ClipPanel(this, theme, store, this, true).apply { opened() }; else -> null }
    override fun unsent() { ui.post { Toast.makeText(this, str(S.unsent), Toast.LENGTH_SHORT).show() } }
    override fun onPadLeap(to: Leap) = ctl.leap(to)
    override fun slid(v: FloatArray) { ui.post { stage?.keyboard?.touches?.slid(v) } }
    override fun roamed() { ui.post { pads()?.moved(); stage?.keyboard?.drifted() } }
    override fun onLetters(xy: FloatArray?) { val g = stage?.keyboard?.geometry ?: return; input.board(Board(g.layout.id, g.unit, g.rowH, g.w, g.split, xy, g.bent)) }
    override fun onKey(key: Key, text: String, near: Long) {
        if (search != null) {
            when (key.code) {
                K.EMOJI, K.ESC -> return openEmoji()
                K.SEND -> { input.enter(); return }
                K.CLIP, K.TRANSLATE, K.SETTINGS, K.HIDE -> endSearch()
                K.CTRL, K.COPY, K.CUT, K.ALL, K.UNDO, K.REDO, K.TAB -> return
            }
        } else {
            if (key.code == K.SPACE && heard == CODE && Prefs.mode(posture) == Mode.SPLIT) { heard = ""; ctl.discard(CODE); stage?.summon(); return }
            if (key.code != K.TEXT) heard = "" else heard = (heard + text.lowercase()).takeLast(CODE.length)
            if (chord(key, text)) return
        }
        when (key.code) {
            K.CTRL -> ctrl = (ctrl + 1) % 3
            K.TEXT -> if (text.isNotEmpty()) { if (text.length > 1) input.insert(text) else { val k = stage?.keyboard; if (k == null) input.type(text, near, nine = key.nine) else input.type(text, near, k.tapX, k.tapY, key.nine) } }
            K.DEL -> { erasing = true; input.delete() }; K.SPACE -> { input.space(); stage?.mascot?.jump(); if (page == Page.SYM1 || page == Page.SYM2) setPage(Page.MAIN) }; K.ENTER -> input.enter(); K.SEND -> ctl.send()
            K.SYM -> setPage(Page.SYM1); K.SYM2 -> setPage(Page.SYM2); K.NUM -> setPage(Page.NUM); K.ABC -> setPage(Page.MAIN); K.LANG -> setLang(nextLang(shownLang)); K.HANT -> turnHan(); K.EMOJI -> openEmoji(); K.CLIP -> openClips(); K.TRANSLATE -> translate(!translating)
            K.KANA -> input.modify(); K.CLEAR -> input.clearComposing(); K.SEP -> input.type("'", 0); K.HAND -> { val m = Prefs.mode(posture); setMode(if (m == Mode.RIGHT) Mode.LEFT else if (m == Mode.LEFT) Mode.RIGHT else Prefs.lastHand) }
            K.LEFT -> input.press(KeyEvent.KEYCODE_DPAD_LEFT); K.RIGHT -> input.press(KeyEvent.KEYCODE_DPAD_RIGHT); K.UP -> input.climb(true); K.DOWN -> input.climb(false); K.HOME -> input.press(KeyEvent.KEYCODE_MOVE_HOME); K.END -> input.press(KeyEvent.KEYCODE_MOVE_END)
            K.TAB -> ctl.press(KeyEvent.KEYCODE_TAB); K.ESC -> ctl.press(KeyEvent.KEYCODE_ESCAPE); K.ALL -> ctl.edit(android.R.id.selectAll); K.COPY -> ctl.edit(android.R.id.copy); K.CUT -> ctl.edit(android.R.id.cut); K.PASTE -> input.edit(android.R.id.paste); K.UNDO -> ctl.undo(false); K.REDO -> ctl.undo(true)
            K.SETTINGS -> openSettings(null); K.HIDE -> requestHideSelf(0); K.FULL -> setMode(Mode.FULL)
        }
    }
    /** Up, up, down, down, left, right, left, right, B, A, and the space bar for Start. */
    private var heard = ""
    /** Among the symbols it is meant as it stands: the engine must not make a full-width ； of ; or a ー of -. */
    override fun onPick(text: String) { if (text.isNotEmpty() && (page == Page.SYM1 || page == Page.SYM2)) { heard = ""; input.insert(text) } else onKey(Key(text = text), text, 0) }
    override fun onHold(key: Key) { when (key.code) { K.ENTER -> if (search == null) ctl.send() else input.enter(); K.LANG, K.SPACE -> getSystemService(InputMethodManager::class.java).showInputMethodPicker(); K.SYM -> setPage(Page.NUM); K.CLEAR -> input.clearComposing(); K.LEFT -> input.press(KeyEvent.KEYCODE_MOVE_HOME); K.RIGHT -> input.press(KeyEvent.KEYCODE_MOVE_END) } }
    override fun onRepeat(key: Key, count: Int) { if (key.code == K.DEL) input.delete(count) }
    override fun onCursor(dx: Int) = input.moveCursor(dx).let {}
    override fun onDeleteDrag(chars: Int, done: Boolean) { input.deleteDrag(chars, done) }
    override fun onSide(index: Int) { input.syllable(index) }
    override fun onGlide(path: FloatArray, points: Int, done: Boolean) { val k = stage?.keyboard; input.glide(path.copyOf(points * 2), points, done, k != null && k.shift != 0, k?.times?.copyOf(points), k?.touches?.lean()); if (done && k?.shift == 1) k.shift = 0 }

    // ---------------------------------------------------------------- results (called on the engine thread)

    @Volatile private var latest: Snap? = null
    private val showLatest = Runnable { if (search == null) latest?.let(::render) }
    private fun render(s: Snap) { val st = stage ?: return; val p = cands?.takeIf { it === st.panel }; val some = s.total > 0 && (s.composing || s.cands.isNotEmpty())
        // Before the strip: how many it has room for belongs to the new ones.
        if (p != null && some) { p.firsts(s.side, s.picked); p.set(s.total) }; st.strip.show(s); st.keyboard.spelling = s.composing && page == Page.MAIN && Lang.han(s.lang); st.keyboard.side = if (page == Page.MAIN && st.keyboard.current?.kind == Layout.Kind.T9) s.side else emptyArray()
        if (p != null) { if (!some) closePanel() } else if (listing) { listing = false; input.firsts(false) }; if (search == null && late && !s.composing) { late = false; offer() } }
    /** The engine was told to say what the characters may be read as. */
    private var listing = false
    override fun publish(s: Snap) { latest = s; ui.removeCallbacks(showLatest); ui.post(showLatest) }
    override fun caps(on: Boolean) { ui.post { if (search == null) stage?.keyboard?.let { if (it.shift != 2) it.shift = if (on) 1 else 0 } } }
    override fun dictionary(waiting: Boolean, ready: Boolean) { ui.post { val s = stage?.strip ?: return@post
        s.prompt(if (waiting) StripView.Prompt(R.drawable.ic_history, str(S.dicts_wait), null, emptyList()) else if (ready) null else StripView.Prompt(R.drawable.ic_info, str(S.dicts_full), null, listOf(str(S.retry) to { ctl.language(lang) }))); if (ready) offer() } }
    override fun marked(n: Int) { ui.post { stage?.translate?.marked = n } }
    override fun outgoing(text: String, at: Int, state: Outgoing.State, message: String, from: String) { ui.post { stage?.translate?.set(text, at, state, message, from) } }

    // ---------------------------------------------------------------- strip and panels

    override fun onPoint(i: Int) { settled.run(); input.point(i) }
    override fun onPick(i: Int) { settled.run(); input.select(i); collapse() }
    /** From all candidates back to the keys. */
    private fun collapse() { if (cands != null && stage?.panel === cands) closePanel() }
    // Three signs that somebody tapped the text: the cursor went elsewhere, the field says so, or the app asks for the keyboard that is already there. No kind of text field gives all of them.
    override fun cursorMoved() { ui.post(::collapse) }
    @Deprecated("Deprecated in Java") override fun onViewClicked(focusChanged: Boolean) { @Suppress("DEPRECATION") super.onViewClicked(focusChanged); collapse() }
    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean { collapse(); return super.onShowInputRequested(flags, configChange) }
    /** A candidate can be divided, to keep what is right of it; or, like one that cannot, not be recommended any more. */
    override fun onCandHold(i: Int, text: String) { if (search != null) return; val was = latest; ctl.pieces(i) { v -> ui.post { if (search == null && latest === was) { if (v.size > 1 && v.joinToString("") == text) stage?.strip?.divide(i, text, v) else onForget(i, text) } } } }
    override fun onKeep(i: Int, n: Int) { input.keep(i, n); collapse() }
    override fun onForget(i: Int, text: String) { stage?.strip?.prompt(StripView.Prompt(R.drawable.ic_delete, str(S.forget_word, text), null, listOf(str(S.remove) to { ctl.forget(i) }))) }
    override fun onExpand() { val s = stage ?: return; if (s.panel === cands && cands != null) { closePanel(); return }; val snap = search?.snap ?: latest ?: return
        val p = cands ?: CandPanel(this, theme, { from -> val target = input; target.page(from, 120) { a -> ui.post { if (input === target) cands?.add(from, a) } } }, ::onPick, ::onCandHold, ::onSide).also { cands = it }; p.restyle(theme); listing = true; input.firsts(true); p.firsts(snap.side, snap.picked, Lang.han(snap.lang) && snap.composing); show(p); arrange(false); p.set(snap.total, true); s.strip.expanded = true; p.flow.skip = s.strip.above; s.strip.onAbove = { p.flow.skip = it } }
    override fun onTool(t: StripView.Tool) { val s = stage ?: return; settled.run()
        if (search != null && t != StripView.Tool.HAND && t != StripView.Tool.HANT) endSearch()
        when (t) { StripView.Tool.EMOJI -> if (s.panel === emoji && emoji != null) closePanel() else openEmoji(); StripView.Tool.CLIP -> if (s.panel === clips && clips != null) closePanel() else openClips(); StripView.Tool.TRANSLATE -> translate(!translating)
            // Both hands, one hand, the whole width, and around again. A screen too narrow for halves goes without them.
            StripView.Tool.HAND -> setMode(when (Prefs.mode(posture)) { Mode.SPLIT -> Prefs.lastHand; Mode.LEFT, Mode.RIGHT -> Mode.FULL; else -> if (posture.inner || posture.land) Mode.SPLIT else Prefs.lastHand })
            StripView.Tool.MODES -> if (s.panel === tiles && tiles != null) closePanel() else openModes(); StripView.Tool.SETTINGS -> openSettings(null); StripView.Tool.HIDE -> requestHideSelf(0)
            StripView.Tool.HANT -> turnHan(); StripView.Tool.UNDO -> ctl.undo(false); StripView.Tool.REDO -> ctl.undo(true); StripView.Tool.ALL -> ctl.edit(android.R.id.selectAll); StripView.Tool.COPY -> ctl.edit(android.R.id.copy); StripView.Tool.CUT -> ctl.edit(android.R.id.cut); StripView.Tool.PASTE -> ctl.edit(android.R.id.paste) } }
    private fun show(v: View) { stage?.openPanel(v) }
    override fun closePanel() { val s = stage ?: return; if (s.panel === clips) clips?.closed(); if (s.panel === result) result?.closed(); if (picker != null && s.panel === picker) { s.pauseAdjust(false); s.strip.prompt(null) }; if (s.panel is ToolPanel) s.strip.prompt(null); s.strip.expanded = false; s.closePanel() }
    private fun openEmoji() { endSearch(); val p = emoji ?: EmojiPanel(this, theme, stage!!.overlay, { settled.run(); ctl.insert(it) }, { ctl.delete() }, { closePanel() }, ::startSearch).also { emoji = it }; p.restyle(theme); show(p); p.post { p.opened() } }
    private fun openClips() { if (locked()) { Toast.makeText(this, str(S.clip_locked), Toast.LENGTH_SHORT).show(); return }; retract.run(); val p = clips ?: ClipPanel(this, theme, store, this).also { clips = it }; p.restyle(theme); show(p); p.opened() }
    private fun openModes() { val p = tiles ?: TilePanel(this, theme).also { tiles = it }; p.theme = theme; show(p); fillTiles() }
    private fun fillTiles() { tiles?.set(modeTiles(posture, ::setMode, { k -> when (k) { "flick" -> { Prefs.flickHand = !Prefs.flickHand; sense() }; "glide" -> Prefs.glide = !Prefs.glide; "numrow" -> Prefs.numberRow = !Prefs.numberRow; "incognito" -> { incognito = !incognito; ctl.incognito(incognito); attend() } }; tiles?.post { fillTiles() } }, ::openSchemes, ::onTools, { adjust() }, { openSettings(null) }, incognito), true) }
    override fun onTools() { endSearch(); val s = stage ?: return; val p = ToolPanel(this, theme, s.strip) { say(str(S.tools_full, StripView.Tool.MOST)) }; show(p); ask(p) }
    private fun ask(p: ToolPanel) { stage?.strip?.prompt(StripView.Prompt(R.drawable.ic_tune, str(S.tools_tip), null, listOf(str(S.arr_reset) to { p.reset(); ask(p) })) { closePanel() }) }
    /** For the screen as it is held now, like the modes. */
    private fun openSchemes() { val now = Prefs.scheme(posture); tiles?.set(Schemes.names.mapIndexed { i, s -> TilePanel.Tile(0, s, i == now) { closePanel(); Prefs.setScheme(posture, i) } }, roomy = true) }
    private fun openSettings(section: String?, ask: String? = null) { requestHideSelf(0); startActivity(Intent(this, SettingsScreen::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("section", section).putExtra("ask", ask)) }

    // ---------------------------------------------------------------- emoji search

    private var search: Search? = null
    /** Key and candidate events use this target. App notifications and emoji picks always use ctl. */
    private val input get() = search?.query?.input ?: ctl
    private inner class Search(s: Stage, picker: EmojiPanel) {
        val language = shownLang; val from = page; val shift = s.keyboard.shift; val control = ctrl; var picked = -PICKED
        var snap = Snap(language, false, false, "", 0, emptyArray(), emptyArray(), -1)
        val view = EmojiSearch(this@TypemoreService, theme, picker.rows, { if (search === this) { picked = SystemClock.uptimeMillis(); ctl.insert(it); rememberEmoji(it) } },
            { if (search === this) { collapse(); reset() } }, { if (search === this) openEmoji() })
        val query = EmojiQuery(view, picker, ctl, this@TypemoreService) { state, text, at, rows ->
            ui.post { if (search === this) { snap = state; render(state); view.show(text, at, rows) } }
        }
        fun reset() { query.reset(shownLang, posture) }
    }
    /** Some apps start the same field over after every text they get. A web page does it too when another of its fields has the focus, and is that field for Android, so only what follows a pick at once counts. */
    private fun goesOn(info: EditorInfo, restarting: Boolean): Boolean { val q = search ?: return false; val was = field?.info ?: return false
        return restarting && SystemClock.uptimeMillis() - q.picked < PICKED && same(was, info) }
    private fun startSearch() {
        val s = stage ?: return; val p = s.panel as? EmojiPanel ?: return
        s.keyboard.cancelTouches(); closePanel(); retract.run(); settled.run(); s.strip.prompt(null)
        if (listing) { listing = false; ctl.firsts(false) }
        val q = Search(s, p); search = q; heard = ""; ctrl = 0; page = Page.MAIN
        s.keyboard.shift = 0; s.keyboard.canGlide = true; s.keyboard.setEnter(R.drawable.ic_search, "", 0, false)
        s.showSearch(q.view); attend(); arrange(false); render(q.snap); q.reset()
    }
    private fun endSearch() {
        val q = search ?: return; val s = stage ?: return
        s.keyboard.cancelTouches(); collapse(); listing = false; search = null; q.query.input.shutdown()
        shownLang = q.language; page = q.from; ctrl = q.control; s.keyboard.shift = q.shift
        s.showSearch(null); field?.let { enterKey(it); s.keyboard.canGlide = it.compose }
        attend(); arrange(false); showLatest.run()
    }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (search == null) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> return true
            KeyEvent.KEYCODE_DEL -> input.delete(event.repeatCount)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> input.enter()
            KeyEvent.KEYCODE_SPACE -> input.space()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END -> input.press(keyCode)
            else -> {
                if (event.isSystem) return super.onKeyDown(keyCode, event)
                val c = event.unicodeChar
                if (c > 0 && event.isPrintingKey) input.type(String(Character.toChars(c)), 0)
            }
        }
        return true
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (search == null) return super.onKeyUp(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (!event.isCanceled) openEmoji()
            return true
        }
        return !event.isSystem || super.onKeyUp(keyCode, event)
    }

    // ---------------------------------------------------------------- taking back, and what is selected

    private val settled = Runnable { stage?.run { strip.undoable = false; fills?.requestLayout() } }
    override fun undoable() { ui.post { val s = stage ?: return@post; if (!visible || s.strip.prompting) return@post; s.strip.undoable = true; s.fills?.requestLayout(); ui.removeCallbacks(settled); ui.postDelayed(settled, 8_000) } }
    override fun onTakeBack() { settled.run(); ctl.takeBack() }

    private var chosen: Chosen? = null; /** Its translation, while that is on the way. */ private var job: Llm.Call? = null; private var busy = false; private var jobs = 0
    override fun chosen(c: Chosen?) { ui.post { chosen = c; if (visible) offerPicks() } }
    private fun drop() { stopJob(); chosen = null; offerPicks() }
    private fun stopJob() { jobs++; job?.cancel(); job = null; busy = false }
    private fun offerPicks() { val s = stage?.strip ?: return; val c = chosen; if (c == null) { s.picks = emptyList(); return }
        val pair = if (c.wide) Prefs.wrapWide else Prefs.wrapPlain; val pairs = if (c.wide) Chosen.WIDE + Chosen.PLAIN else Chosen.PLAIN + Chosen.WIDE
        s.picks = listOfNotNull(if (Profiles.active().isEmpty()) null else way(c.text).let { w -> StripView.Pick(R.drawable.ic_translate, w.to, busy, onHold = { pickTarget(c, w) }) { if (busy) { stopJob(); offerPicks() } else translate(c, w) } },
            c.turned?.let { StripView.Pick(0, if (it.old) "繁" else "简") { ctl.turned(c) } }, if (c.cased) StripView.Pick(0, "Aa") { ctl.cased(c) } else null,
            StripView.Pick(0, pair, menu = (listOf(pair) + pairs).distinct(), onMenu = { if (c.wide) Prefs.wrapWide = it else Prefs.wrapPlain = it; ctl.wrap(c, it); offerPicks() }) { ctl.wrap(c, pair) }) }
    /** What is selected was mostly typed here, so what may be in the default language is taken for that. */
    private fun way(text: String) = Incoming.way(text).let { if (it.back != null && Into.maybe(text)) Incoming.Way(null, Into.abroad, Into.own) else it }
    private fun translate(c: Chosen, w: Incoming.Way) {
        stopJob(); busy = true; offerPicks(); val n = jobs; fun now(f: () -> Unit) { ui.post { if (n == jobs) { busy = false; job = null; f(); offerPicks() } } }
        job = Incoming.start(c.text, object : Llm.Listener {
            override fun onSwitch(note: String) = Incoming.notice(this@TypemoreService, note)
            override fun onText(soFar: String) {}
            override fun onDone(text: String) = now { ctl.replace(c, text) { ok -> if (!ok) ui.post { left(text) } } }
            override fun onError(message: String) = now { say(message) }
        }, w)
    }
    /** The text went on while it was translated. What came of it is not lost, but it has no place any more. */
    private fun left(text: String) { stage?.strip?.prompt(StripView.Prompt(R.drawable.ic_translate, text.replace('\n', ' ').take(120), null, listOf(str(S.key_copy) to { store.copyText(text); say(str(S.copied)) }))) }
    private fun pickTarget(c: Chosen, w: Incoming.Way) { val p = tiles ?: TilePanel(this, theme).also { tiles = it }; p.theme = theme; show(p)
        p.set(Langs.ALL.filter { it != w.from }.map { l -> TilePanel.Tile(0, l, l == w.to) { closePanel(); Into.keep(w.from, c.text, l); translate(c, Incoming.Way(w.from, l)) } }) }

    // ---------------------------------------------------------------- clipboard

    /** What was copied last, until it is pasted or waved away. Typing only hides it: after the user name comes the password. */
    private var fresh: Clip? = null
    private var latestCopy: String? = null
    private fun copied(c: Clip) {
        Codes.now()?.let { if (it.text == c.text.trim()) Codes.done(it) }
        latestCopy = if (c.image || c.secret) null else c.text; fresh = c; if (!visible || search != null) return
        // A secret never leaves for a translator.
        if (!c.image && !c.secret && Prefs.trAutoClip && stage != null && !locked()) { fresh = null; translateIncoming(c.text) } else offer()
    }
    /** The offer to paste it goes on with what it says now, unless it is gone already. */
    private fun edited(c: Clip) { if (fresh?.id != c.id) return; latestCopy = c.text; fresh = c; if (stage?.strip?.offering == true) offer() }
    /** Offered in the field that the user comes back to. */
    private fun written(c: Clip) { latestCopy = if (c.image) null else c.text; fresh = if (c.image) c else Clip(c.id, c.text, null, null, null, ClipStore.now(), c.pinned, 0, 0) }
    private fun locked() = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
    private val retract = Runnable { offered = null; stage?.fills?.unlead(); stage?.strip?.let { if (it.offering) it.prompt(null) } }
    /** [news]: a code came this moment. */
    private fun offer(news: Boolean = false) {
        val s = stage?.strip ?: return; if (!visible || search != null || s.asking || stage?.adjust != null || clips != null && stage?.panel === clips || locked()) return
        val k = Codes.now(); if (k != null && k.time >= (fresh?.time ?: 0L)) { offer(k, s); enter(k, news); return }
        offered = null; val c = fresh ?: return; if (!Prefs.clip || !Prefs.clipSuggest) return
        if (ClipStore.now() - c.time > ClipStore.FRESH) { fresh = null; return }
        val icon = if (c.secret) R.drawable.ic_key else if (c.image) R.drawable.ic_image else R.drawable.ic_content_paste
        // Next to what a password manager offers there is only room for a button.
        stage?.fills?.let { f -> f.lead(icon, if (c.secret) str(S.paste_password) else str(S.key_paste), theme, c.secret && Prefs.moe) { fresh = null; paste(c, false) }; ui.removeCallbacks(retract); ui.postDelayed(retract, 60_000); return }
        val o = StripView.Offer(icon, if (c.secret) ClipPanel.DOTS else if (c.image) c.name else c.text.trim().take(120).replace(Regex("\\s+"), " "),
            { fresh = null; paste(c, false) }, if (c.image || c.secret) null else R.drawable.ic_translate to { fresh = null; translateIncoming(c.text) }) { fresh = null }
        o.shy = c.secret && Prefs.moe; s.prompt(o); if (c.image) store.thumb(c, dp(28)) { o.thumb = it; s.invalidate() }; ui.removeCallbacks(retract); ui.postDelayed(retract, 60_000)
    }
    /** A code came while something was being typed. It must not take the place of the candidates just as one of them is tapped. */
    private var late = false
    private fun found() { if (!visible) return; if (latest?.composing == true) late = true else offer(true) }
    private var offered: Code? = null
    /** Whatever came last is offered, a copy or a code. A code is a secret like a password: neither translated nor written down. */
    private fun offer(k: Code, s: StripView) {
        val text = str(S.code_offer, k.text); val take: () -> Unit = { Codes.done(k); if (translating) translate(false); field?.let { ctl.fill(it, k.text, true) } }
        offered = k; stage?.fills?.lead(R.drawable.ic_key, text, theme, f = take) ?: s.prompt(StripView.Offer(R.drawable.ic_key, text, take, null) { Codes.done(k) }); ui.removeCallbacks(retract); ui.postDelayed(retract, 60_000)
    }
    /** Typed in by itself where a code is asked for. A field for digits that does not say so has to be waiting for it: what was on the screen when it came. The offer stays until the code is really there. */
    private fun enter(k: Code, news: Boolean) {
        val f = field ?: return; if (k.tried || translating || !f.code && !(news && f.digits)) return
        k.tried = true; ctl.fill(f, k.text, false) { there -> if (there) ui.post { Codes.done(k); if (offered === k) retract.run() } }
    }
    /** From the list back to the keys, once an entry was pasted. The list beside the keys is no panel and stays. */
    private fun backToKeys() { if (clips != null && stage?.panel === clips) closePanel() }
    override fun paste(c: Clip, plain: Boolean) { if (!c.image) backToKeys(); if (fresh?.id == c.id) { fresh = null; retract.run() }; store.full(c.id) { all -> val x = if (plain) all else all.piece()
        if (x.secret) { if (translating) translate(false); ctl.paste(x.text, true) }
        else if (x.image) { store.given(x); store.toSystem(x); ctl.pasteImage(x.uri(), x.mime ?: "image/*") { ok -> ui.post { if (ok) backToKeys() else Toast.makeText(this, str(S.no_images), Toast.LENGTH_SHORT).show() } } }
        // The app's own paste keeps formatting. Web pages also do more with several lines that are pasted than with typed ones: they make a code block of them, or keep them in one item of a list.
        else { val web = field?.web == true || ctl.gecko(field); if (!plain && (x.html != null || '\n' in x.text && web)) ctl.pasteSystem(store.toSystem(x, web)) else ctl.paste(x.text) } } }
    override fun translate(c: Clip) { if (!c.secret) store.full(c.id) { translateIncoming(it.text) } }
    override fun original(c: Clip) { store.full(c.id) { ctl.paste(it.raw ?: it.text) } }
    override fun edit(c: Clip) { if (!c.secret) startActivity(Intent(this, if (c.image) PictureEditActivity::class.java else ClipEditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK).putExtra(ClipEditActivity.ID, c.id)) }

    // ---- entries to look at while typing: in windows of their own, or between the halves
    private var floats: Floats? = null
    /** What is between the halves. A new view gets it again. */ private var kept: Shown? = null
    /** What is to float as soon as the user has allowed it, and until when. */ private var wanted: Clip? = null; private var wantedTill = 0L
    private fun look(c: Clip, fail: () -> Unit = {}, done: (Shown) -> Unit) { if (c.secret) return; if (c.image) store.picture(c) { if (it == null) { say(str(S.image_broken)); fail() } else done(Shown(c.id, null, it)) } else store.full(c.id) { done(Shown(c.id, it.text, null)) } }
    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun windows() = floats ?: Floats(applicationContext) { store.copyText(it); say(str(S.copied)) }.also { floats = it }
    override fun float(c: Clip) {
        if (Floats.allowed(this)) { look(c) { w -> if (windows().show(w, theme) != null) { closePanel(); onInsetsChanged() } else say(str(S.float_denied)) }; return }
        stage?.strip?.prompt(StripView.Prompt(R.drawable.ic_picture_in_picture_alt, str(S.float_ask), null, listOf(str(S.float_allow) to { wanted = c; wantedTill = SystemClock.elapsedRealtime() + 5 * 60_000; requestHideSelf(0); allow() })) {})
    }
    /** Since Android 11 this is the list of all apps, whatever is asked for. */
    private fun allow() { val i = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (Build.VERSION.SDK_INT >= 30) Toast.makeText(this, str(S.float_find, str(S.app_name)), Toast.LENGTH_LONG).show(); runCatching { startActivity(i) }.onFailure { say(str(S.no_setting)) } }
    private fun floatAsked() { val c = wanted ?: return; if (SystemClock.elapsedRealtime() > wantedTill) wanted = null else if (Floats.allowed(this)) { wanted = null; float(c) } }
    override val roomy get() = stage?.roomy == true
    /** What is under the finger or on its way from there. What it holds is read right away, so that it is there when the finger lets go. */
    private var flight: Flight? = null; private var load: Clip? = null; private var loaded: Shown? = null; /** Let go of before it was read. */ private var early = false
    override fun lift(c: Clip, card: View, at: RectF, e: MotionEvent, hidden: (Boolean) -> Unit) {
        val s = stage ?: return; flight?.drop(); load = c; loaded = null; early = false; lateinit var f: Flight
        f = Flight(this, theme, card, c.image, at, e.rawX, e.rawY, s.gap(), s.edge, object : Flight.Host { override fun onLifted() { hidden(true); s.peek(true) }; override fun onLanded() { hidden(false); if (flight === f) { flight = null; load = null; loaded = null } } }); flight = f; f.start(s)
        look(c, { if (flight === f) { s.peek(false); f.back() } }) { w -> if (flight !== f) return@look; loaded = w; if (Floats.allowed(this)) { val o = windows(); val top = IntArray(1); s.insets(top, Region()); o.keyboard(top(s, top[0])); o.preview(f, w, theme) }; if (f.gap != null) f.asBoard(Sheet(this, theme, Shown(w.id, w.text?.take(4000), w.picture), this)); if (early) land(f, w) }
    }
    override fun carry(e: MotionEvent) {
        val f = flight ?: return
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (f.move(e.rawX, e.rawY)) stage?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            MotionEvent.ACTION_UP -> { f.move(e.rawX, e.rawY); val w = loaded; if (f.over == null) back(f) else if (w == null) early = true else land(f, w) }
            else -> back(f)
        }
    }
    private fun back(f: Flight) { stage?.peek(false); f.back() }
    private fun land(f: Flight, w: Shown) {
        val s = stage ?: return f.drop()
        if (f.over == Flight.Place.GAP) { kept = w; closePanel(); val b = Sheet(this, theme, w, this); s.openBoard(b, false); b.alpha = 0f; f.land { b.alpha = 1f }; return }
        // Without the permission it goes back, and the keyboard asks for that.
        val at = f.window(); if (at == null) { val c = load; back(f); if (c != null) float(c); return }
        val v = windows().show(w, theme, at); if (v == null) { back(f); say(str(S.float_denied)); return }; v.alpha = 0f; closePanel(); onInsetsChanged(); f.land { v.alpha = 1f }
    }
    override fun between(c: Clip) = look(c) { w -> kept = w; closePanel(); stage?.openBoard(Sheet(this, theme, w, this), true) }
    override fun onSheetClosed(s: Sheet) { kept = null; stage?.dropBoard() }
    override fun onSheetCopied(text: String) { store.copyText(text); say(str(S.copied)) }
    override fun openClipSettings() = openSettings("clip")
    override fun askForShots() = openSettings("clip", "shots")

    // ---------------------------------------------------------------- password managers

    /** Counts answers, so that a late part of an old one is not shown with the new. */
    private var fillRound = 0
    @TargetApi(30) override fun onCreateInlineSuggestionsRequest(extras: Bundle): InlineSuggestionsRequest? = if (Prefs.fills) Fills.request(this, theme, stage?.strip?.let { if (it.width == 0) 0 else { val (l, r, hl, hr) = it.room(); (if (hr > hl) hl - l else r - l).toInt() } } ?: 0) else null
    @TargetApi(30) override fun onInlineSuggestionsResponse(r: InlineSuggestionsResponse): Boolean {
        val all = r.inlineSuggestions; if (!Prefs.fills || all.isEmpty()) { fill(emptyList(), emptyList()); return true }
        val g = Gather(all.map { it.info.isPinned }); val round = ++fillRound
        field?.info?.let { now -> if (all.any { it.info.type == InlineSuggestionInfo.TYPE_ACTION }) { if (asked.let { it == null || !same(it, now) }) away = false; asked = now } else if (asked?.let { same(it, now) } == true) asked = null }
        g.show = { rest, pin -> if (round == fillRound) put(rest, pin) }
        for ((i, x) in all.withIndex()) runCatching { x.inflate(this, Fills.size(), mainExecutor) { v -> g.got(i, v) } }.onFailure { g.got(i, null) }
        ui.postDelayed(g::late, 400); return true
    }
    /** Entries are drawn by other processes, each in its own time. They appear together, except that nobody waits for one that takes too long. */
    internal class Gather(private val pinned: List<Boolean>) {
        lateinit var show: (List<View>, List<View>) -> Unit
        private val views = arrayOfNulls<View>(pinned.size); private var left = pinned.size; private var late = false
        fun got(i: Int, v: View?) { views[i] = v; left--; if (left == 0 || late && v != null) all() }
        fun late() { late = true; if (left > 0 && views.any { it != null }) all() }
        private fun all() { val (p, r) = views.indices.filter { views[it] != null }.partition { pinned[it] }; show(r.map { views[it]!! }, p.map { views[it]!! }) }
    }
    private fun fill(views: List<View>, pinned: List<View>) { fillRound++; put(views, pinned) }
    private fun put(views: List<View>, pinned: List<View>) { val s = stage ?: return; val had = s.fills != null; s.fill(views, pinned); if (!had && s.fills != null) { if (s.strip.offering) s.strip.prompt(null); offer() } }
    override fun onFillsClosed() = fill(emptyList(), emptyList())

    /** The field that entries leading elsewhere were last shown for, such as "vault is locked", and whether another app has been in front since. */
    private var asked: EditorInfo? = null; private var away = false
    private fun same(a: EditorInfo, b: EditorInfo) = a.packageName == b.packageName && a.fieldId == b.fieldId && a.fieldName == b.fieldName && a.inputType == b.inputType
    /** The system keeps the first answer for a field as long as its app is open. Whoever unlocks the vault elsewhere and comes back would still read that it is locked. */
    private fun again(f: Field) { val was = asked ?: return; if (!same(was, f.info)) return; if (away && Prefs.fills) ui.postDelayed({ if (visible && field === f) ctl.refill(f) }, 500); away = false }

    // ---------------------------------------------------------------- translation

    private fun translateIncoming(text: String) { val s = stage ?: return; if (s.panel === clips) clips?.closed(); val p = result ?: ResultPanel(this, theme, { ctl.paste(it); closePanel() }, { store.copyText(it) }, { closePanel() }).also { result = it }; p.restyle(theme); show(p); p.start(text) }
    private fun translate(on: Boolean) { translating = on; ctl.translate(on); stage?.showTranslate(on); if (on && page != Page.MAIN) setPage(Page.MAIN) }
    override fun translateClose() = translate(false)
    override fun translateCursor(at: Int) { settled.run(); ctl.place(at) }
    override fun translateRetry() { ctl.retranslate() }
    override fun translateTarget() { val p = tiles ?: TilePanel(this, theme).also { tiles = it }; p.theme = theme; show(p); val from = stage?.translate?.from ?: return; val to = Into.of(from)
        p.set(Langs.ALL.filter { it != from }.map { l -> TilePanel.Tile(0, l, l == to) { Into.keep(from, "", l); stage?.translate?.invalidate(); ctl.retranslate(); closePanel() } }) }

    companion object {
        private const val CODE = "wwssadadba"
        /** How soon after a pick an app that starts its field over does it, in ms. */ private const val PICKED = 1000L
        @Volatile private var live: TypemoreService? = null
        /** The keyboard opens ready to be rearranged the next time it appears. */
        @Volatile var adjustNext = false
        /** The engine owns the learned data while the keyboard runs; otherwise the files are simply removed. */
        fun clearLearned(c: android.content.Context, done: () -> Unit) { dev.typemore.ime.tune.Plans.run { init(c); clear() }; val e = Prefs.sp.edit(); for (k in Prefs.sp.all.keys) if (k.startsWith("touch_")) e.remove(k); e.remove("mail_domains"); e.remove("sites"); e.apply(); val s = live; if (s != null) { s.stage?.keyboard?.touches?.forget(); s.ctl.clearLearned(done) } else { for (n in listOf("zh.user", "en.user", "ja.user", "hant.user", "zh.jp", "hant.jp")) for (x in listOf("", ".bak", ".damaged", ".tmp")) java.io.File(c.filesDir, n + x).delete(); for (n in listOf("zh", "en", "ja")) for (x in listOf(".damaged", ".tmp")) java.io.File(c.filesDir, n + x).delete(); java.io.File(c.filesDir, "books").listFiles()?.forEach { if (it.extension == "used") it.delete() }; done() } }
        /** Only how the keys are hit, and how the typing goes. */
        fun clearTouch(done: () -> Unit) { val e = Prefs.sp.edit(); for (k in Prefs.sp.all.keys) if (k.startsWith("touch_")) e.remove(k); e.apply(); val s = live ?: return done(); s.stage?.keyboard?.touches?.forget(); s.ctl.run { Habits.drop(); done() } }
        /** Runs [done] once what the keyboard has learned is on disk; on whatever thread. */
        fun saved(done: () -> Unit) { val s = live; if (s != null) s.ctl.saved(done) else done() }
        /** Runs [f] while nothing uses the files with the learned words, and waits for it. */
        fun instead(f: () -> Unit) { val s = live ?: return f(); val w = java.util.concurrent.CountDownLatch(1); s.ui.post { s.stage?.keyboard?.touches?.reload() }; s.ctl.instead(f) { w.countDown() }; w.await() }
        fun booksChanged() { live?.ctl?.booksChanged() }
        private val ENGINE = setOf("langs", "lang_order", "scheme_", "zhuyin", "fuzzy", "typos", "mix_en", "zh_japanese", "emoji_cands", "predict", "learn", "autocorrect", "inline_preedit")
        private val KEYS = setOf("ja_romaji", "number_row", "per_form", "arr_", "layout_")
        /** Those that end in _ stand for all that begin with them. */ private fun Set<String>.has(k: String) = k in this || any { it.endsWith("_") && k.startsWith(it) }
    }
}
