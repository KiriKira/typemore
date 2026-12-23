package dev.typemore.ime.ime

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Html
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.llm.Outgoing
import dev.typemore.ime.nextLang
import dev.typemore.ime.sensor.HandDetector
import dev.typemore.ime.sensor.HandLogic
import dev.typemore.ime.settings.SettingsActivity
import dev.typemore.ime.ui.CandPanel
import dev.typemore.ime.ui.ClipPanel
import dev.typemore.ime.ui.EmojiPanel
import dev.typemore.ime.ui.Icons
import dev.typemore.ime.ui.KeyboardView
import dev.typemore.ime.ui.ResultPanel
import dev.typemore.ime.ui.Stage
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.TilePanel
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.modeTiles

class TypemoreService : InputMethodService(), KeyboardView.Host, StripView.Host, Stage.Host, ClipPanel.Host, Controller.Out, SharedPreferences.OnSharedPreferenceChangeListener {
    /** Asynchronous messages overtake pending layout passes, so results are drawn in the very next frame. */
    private val ui = Handler.createAsync(Looper.getMainLooper())
    private lateinit var ctl: Controller; private lateinit var store: ClipStore; private lateinit var hands: HandDetector
    private lateinit var theme: Theme; private var stage: Stage? = null
    private var posture = Posture.OUTER_PORT; private var field: Field? = null
    private enum class Page { MAIN, SYM1, SYM2, NUM }
    private var page = Page.MAIN; private var lang = 0; private var incognito = false; private var lastKey = 0L; private var layoutVersion = 0; private var translating = false
    private var visible = false

    // panels are built on first use and dropped when memory gets tight
    private var emoji: EmojiPanel? = null; private var clips: ClipPanel? = null; private var cands: CandPanel? = null; private var tiles: TilePanel? = null; private var result: ResultPanel? = null

    override fun onCreate() {
        super.onCreate(); live = this; Prefs.init(this); posture = Posture.of(resources.configuration); lang = Prefs.lang.takeIf { Prefs.langs shr it and 1 == 1 } ?: nextLang(Prefs.lang); theme = Theme(this)
        dev.typemore.ime.engine.Dicts.prepare(this); ctl = Controller(this, this); store = ClipStore.get(this); store.onCopied = ::copied; store.onChanged = { if (stage?.panel === clips) clips?.load(true) }; store.listen()
        hands = HandDetector(this, ::flicked) { w -> stage?.keyboard?.walking = w }; Prefs.sp.registerOnSharedPreferenceChangeListener(this)
    }
    override fun onDestroy() { live = null; Prefs.sp.unregisterOnSharedPreferenceChangeListener(this); hands.set(false, false); store.unlisten(); store.onCopied = null; store.onChanged = null; ctl.shutdown(); super.onDestroy() }

    override fun onCreateInputView(): View {
        window?.window?.let { w ->
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false); w.navigationBarColor = if (Build.VERSION.SDK_INT >= 30) Color.TRANSPARENT else theme.bg; if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false }
        theme = Theme(this); val s = Stage(this, theme, this, this, this); stage = s; emoji = null; clips = null; cands = null; tiles = null; result = null
        s.setOnApplyWindowInsetsListener { _, i -> s.setBottomInset(if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars()).bottom else 0); i }
        if (Build.VERSION.SDK_INT >= 35) for (v in listOf(s, s.keyboard, s.overlay, s.strip)) v.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        arrange(false); return s
    }
    override fun setInputView(view: View) { super.setInputView(view); navIcons() }
    private fun navIcons() { if (Build.VERSION.SDK_INT >= 30) { val f = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; window?.window?.insetsController?.setSystemBarsAppearance(if (theme.dark) 0 else f, f) } }
    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting); visible = true; val f = Field(currentInputConnection, info).also { field = it }
        if (Layouts.version != layoutVersion) layoutVersion = Layouts.version
        if (!restarting) { page = if (f.numeric) Page.NUM else Page.MAIN; stage?.closePanel(); if (translating) translate(false) }
        val l = if (f.latin && lang != Lang.EN) Lang.EN else lang; ctl.begin(f, l); shownLang = l; posture = Posture.of(resources.configuration); arrange(false); enterKey(f); stage?.keyboard?.canGlide = f.compose; sense()
    }
    private var shownLang = 0
    override fun onFinishInputView(finishing: Boolean) { super.onFinishInputView(finishing); visible = false; if (translating) translate(false); ctl.end(); hands.set(false, false); stage?.run { keyboard.cancelTouches(); keyboard.touches.save(); overlay.reset(); if (panel === clips) clips?.closed(); closePanel() } }
    override fun onUpdateSelection(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) { super.onUpdateSelection(os, oe, ns, ne, cs, ce); ctl.selectionChanged(os, oe, ns, ne, cs, ce) }
    override fun onConfigurationChanged(c: Configuration) { posture = Posture.of(c); Icons.clear(); super.onConfigurationChanged(c) }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= TRIM_MEMORY_UI_HIDDEN) { val p = stage?.panel; if (p !== emoji) emoji = null; if (p !== clips) clips = null; if (p !== cands) cands = null; if (p !== tiles) tiles = null; if (p !== result) result = null } }
    override fun onComputeInsets(o: Insets) { super.onComputeInsets(o); val s = stage ?: return; if (s.height == 0) return; val c = IntArray(1); s.insets(c, o.touchableRegion); o.contentTopInsets = c[0]; o.visibleTopInsets = c[0]; o.touchableInsets = Insets.TOUCHABLE_INSETS_REGION }
    override fun onInsetsChanged() { window?.window?.decorView?.requestLayout() }

    // ---------------------------------------------------------------- arrangement

    private fun layout(): Layout = when (page) { Page.MAIN -> Layouts.main(this, shownLang, posture.inner).let { if (field?.password == true && it.kind != Layout.Kind.QWERTY) Layouts.main(this, Lang.EN, posture.inner) else it }.let { if (Prefs.numberRow || field?.password == true) numbered(it) else it }
        Page.SYM1 -> Layouts.symbol(shownLang, 1); Page.SYM2 -> Layouts.symbol(shownLang, 2); Page.NUM -> Layouts.numbers() }
    private val numberedCache = HashMap<Layout, Layout>()
    private fun numbered(l: Layout) = numberedCache.getOrPut(l) { Layouts.withNumberRow(l) }
    private fun rowHeight() = dp(when (posture) { Posture.OUTER_PORT -> 54f; Posture.OUTER_LAND -> 39f; Posture.INNER_PORT -> 56f; Posture.INNER_LAND -> 49f }) * Prefs.height(posture) / 100
    /** Puts mode, size and keys in line with the preferences. Animates when the user caused it. */
    private fun arrange(animate: Boolean) {
        val s = stage ?: return; val m = Prefs.mode(posture); val main = Layouts.main(this, shownLang, posture.inner); val rows = if (page == Page.MAIN) layout().heightUnits else main.heightUnits + if (Prefs.numberRow && main.kind == Layout.Kind.QWERTY) .8f else 0f
        s.configure(m, (rowHeight() * maxOf(4f, rows)).toInt() + dp(4), Prefs.oneHandWidth(posture), animate)
        s.keyboard.touches.use(posture.id + when (m) { Mode.LEFT -> "l"; Mode.RIGHT -> "r"; Mode.SPLIT -> "s"; else -> "" })
        val w = resources.configuration.screenWidthDp; s.keyboard.setKeys(layout(), shownLang, m == Mode.SPLIT, dp(w * Prefs.splitGap / 100f), animate); if (page != Page.MAIN || shownLang != Lang.ZH) s.keyboard.side = emptyArray()
    }
    private fun enterKey(f: Field) { val i = when (f.action) { EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_search; EditorInfo.IME_ACTION_SEND -> R.drawable.ic_send; EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> R.drawable.ic_arrow_forward; EditorInfo.IME_ACTION_DONE -> R.drawable.ic_done; else -> R.drawable.ic_keyboard_return }; stage?.keyboard?.setEnter(i, "") }
    private fun setPage(p: Page) { page = p; arrange(true) }
    private fun setLang(l: Int) { if (l != shownLang) { ctl.language(l); shownLang = l }; if (field?.latin != true) { lang = l; Prefs.lang = l }; page = Page.MAIN; stage?.keyboard?.shift = 0; arrange(true) }
    override fun language(l: Int) { ui.post { setLang(l) } }
    private fun setMode(m: Int) { Prefs.setMode(posture, m); arrange(true); sense(); if (stage?.panel === tiles) fillTiles() }
    private fun sense() { val m = Prefs.mode(posture); val one = m == Mode.LEFT || m == Mode.RIGHT; hands.set(one && Prefs.flickHand || Prefs.walkAssist && !posture.inner, one && Prefs.flickHand) }
    private fun flicked(side: HandLogic.Side, speed: Float) { val s = stage ?: return; if (!visible || s.keyboard.isTouched || SystemClock.uptimeMillis() - lastKey < 350) return; val to = if (side == HandLogic.Side.LEFT) Mode.LEFT else Mode.RIGHT; if (Prefs.mode(posture) != to) { s.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.CLOCK_TICK); s.push = (if (to == Mode.RIGHT) 1 else -1) * dp(900).toFloat() * minOf(speed, 1.5f); setMode(to) } }
    override fun onHand(mode: Int) = setMode(mode)
    override fun onLeaveOneHand() = setMode(Mode.FULL)

    override fun onSharedPreferenceChanged(sp: SharedPreferences, k: String?) {
        when { k == null || k.startsWith("touch_") || k.startsWith("mode_") || k == "hand" || k == "lang" || k == "emoji_recent" -> return
            k in setOf("theme", "dynamic", "borders", "hints") -> { theme = Theme(this); Icons.clear(); stage?.restyle(theme); navIcons() }
            k in setOf("dup_keys", "split_space") -> { setInputView(onCreateInputView()) }
            else -> { ctl.reconfigure(); if (Prefs.langs shr lang and 1 == 0) { lang = nextLang(lang); shownLang = lang; ctl.language(lang) }; arrange(false) } }
    }

    // ---------------------------------------------------------------- keys

    override fun onTouch(down: Boolean) { lastKey = SystemClock.uptimeMillis(); if (down && stage?.strip?.prompting == true && clipPrompt) { clipPrompt = false; stage?.strip?.prompt(null) } }
    override fun onLetters(xy: FloatArray?) { if (xy != null) ctl.letters(xy) }
    override fun onKey(key: Key, text: String, near: Long) {
        when (key.code) {
            K.TEXT -> { if (text.isNotEmpty()) { if (text.length > 1) ctl.insert(text) else ctl.type(text, near); if (page == Page.SYM1 && text in "，。？！、,?!'" && shownLang != Lang.EN) setPage(Page.MAIN) } }
            K.DEL -> ctl.delete(); K.SPACE -> { ctl.space(); if (page == Page.SYM1 || page == Page.SYM2) setPage(Page.MAIN) }; K.ENTER -> ctl.enter()
            K.SYM -> setPage(Page.SYM1); K.SYM2 -> setPage(Page.SYM2); K.NUM -> setPage(Page.NUM); K.ABC -> setPage(Page.MAIN); K.LANG -> setLang(nextLang(shownLang)); K.EMOJI -> openEmoji(); K.CLIP -> openClips(); K.TRANSLATE -> translate(!translating)
            K.KANA -> ctl.modify(); K.CLEAR -> ctl.clearComposing(); K.SEP -> ctl.type("'", 0); K.HAND -> { val m = Prefs.mode(posture); setMode(if (m == Mode.RIGHT) Mode.LEFT else if (m == Mode.LEFT) Mode.RIGHT else Prefs.lastHand) }
            K.LEFT -> ctl.press(KeyEvent.KEYCODE_DPAD_LEFT); K.RIGHT -> ctl.press(KeyEvent.KEYCODE_DPAD_RIGHT); K.UP -> ctl.press(KeyEvent.KEYCODE_DPAD_UP); K.DOWN -> ctl.press(KeyEvent.KEYCODE_DPAD_DOWN); K.HOME -> ctl.press(KeyEvent.KEYCODE_MOVE_HOME); K.END -> ctl.press(KeyEvent.KEYCODE_MOVE_END)
            K.TAB -> ctl.press(KeyEvent.KEYCODE_TAB); K.ESC -> ctl.press(KeyEvent.KEYCODE_ESCAPE); K.ALL -> ctl.edit(android.R.id.selectAll); K.COPY -> ctl.edit(android.R.id.copy); K.CUT -> ctl.edit(android.R.id.cut); K.PASTE -> ctl.edit(android.R.id.paste); K.UNDO -> ctl.edit(android.R.id.undo); K.REDO -> ctl.edit(android.R.id.redo)
            K.SETTINGS -> openSettings(null); K.HIDE -> requestHideSelf(0)
        }
    }
    override fun onHold(key: Key) { when (key.code) { K.ENTER -> openEmoji(); K.LANG, K.SPACE -> getSystemService(InputMethodManager::class.java).showInputMethodPicker(); K.SYM -> setPage(Page.NUM); K.CLEAR -> ctl.clearComposing(); K.LEFT -> ctl.press(KeyEvent.KEYCODE_MOVE_HOME); K.RIGHT -> ctl.press(KeyEvent.KEYCODE_MOVE_END) } }
    override fun onRepeat(key: Key, count: Int) { if (key.code == K.DEL) ctl.delete(count) }
    override fun onCursor(dx: Int) = ctl.moveCursor(dx).let {}
    override fun onDeleteDrag(chars: Int, done: Boolean) { ctl.deleteDrag(chars, done) }
    override fun onSide(index: Int) { ctl.syllable(index) }
    override fun onGlide(path: FloatArray, points: Int, done: Boolean) { val k = stage?.keyboard; ctl.glide(path.copyOf(points * 2), points, done, k != null && k.shift != 0); if (done && k?.shift == 1) k.shift = 0 }

    // ---------------------------------------------------------------- results (called on the engine thread)

    @Volatile private var latest: Snap? = null
    private val showLatest = Runnable { val s = latest ?: return@Runnable; val st = stage ?: return@Runnable; st.strip.show(s); st.keyboard.side = if (page == Page.MAIN && st.keyboard.current?.kind == Layout.Kind.T9) s.side else emptyArray()
        if (st.panel === cands && cands != null) { if (s.total == 0 || !s.composing && s.cands.isEmpty()) closePanel() else cands!!.set(s.total) } }
    override fun publish(s: Snap) { latest = s; ui.removeCallbacks(showLatest); ui.post(showLatest) }
    override fun caps(on: Boolean) { ui.post { stage?.keyboard?.let { if (it.shift != 2) it.shift = if (on) 1 else 0 } } }
    override fun dictionary(waiting: Boolean, ready: Boolean) { ui.post { val s = stage?.strip ?: return@post; clipPrompt = false
        s.prompt(if (waiting) StripView.Prompt(R.drawable.ic_history, "首次使用，正在准备词库…", null, emptyList()) else if (ready) null else StripView.Prompt(R.drawable.ic_info, "存储空间不足，词库无法使用", null, listOf("重试" to { ctl.language(lang) }))) } }
    override fun outgoing(text: String, state: Outgoing.State, message: String) { ui.post { stage?.translate?.set(text, state, message) } }

    // ---------------------------------------------------------------- strip and panels

    override fun onPick(i: Int) { ctl.select(i) }
    override fun onCandHold(i: Int, text: String) { stage?.strip?.prompt(StripView.Prompt(R.drawable.ic_delete, "不再推荐「$text」？", null, listOf("移除" to { ctl.forget(i) }))) }
    override fun onExpand() { val s = stage ?: return; if (s.panel === cands && cands != null) { closePanel(); return }; val snap = latest ?: return
        val p = cands ?: CandPanel(this, theme, { from -> ctl.page(from, 120) { a -> ui.post { cands?.add(from, a) } } }, { i -> ctl.select(i) }, { i, t -> onCandHold(i, t) }).also { cands = it }; p.theme = theme; show(p); p.set(snap.total); s.strip.expanded = true }
    override fun onTool(t: StripView.Tool) { val s = stage ?: return
        when (t) { StripView.Tool.EMOJI -> if (s.panel === emoji && emoji != null) closePanel() else openEmoji(); StripView.Tool.CLIP -> if (s.panel === clips && clips != null) closePanel() else openClips(); StripView.Tool.TRANSLATE -> translate(!translating)
            StripView.Tool.HAND -> { val m = Prefs.mode(posture); setMode(if (m == Mode.LEFT || m == Mode.RIGHT) (if (posture.inner) Mode.SPLIT else Mode.FULL) else Prefs.lastHand) }
            StripView.Tool.MODES -> if (s.panel === tiles && tiles != null) closePanel() else openModes(); StripView.Tool.SETTINGS -> openSettings(null); StripView.Tool.HIDE -> requestHideSelf(0) } }
    private fun show(v: View) { stage?.openPanel(v) }
    override fun closePanel() { val s = stage ?: return; if (s.panel === clips) clips?.closed(); if (s.panel === result) result?.closed(); s.strip.expanded = false; s.closePanel() }
    private fun openEmoji() { val p = emoji ?: EmojiPanel(this, theme, stage!!.overlay, { ctl.insert(it) }, { ctl.delete() }, { closePanel() }).also { emoji = it }; p.restyle(theme); show(p); p.post { p.opened() } }
    private fun openClips() { val p = clips ?: ClipPanel(this, theme, store, this).also { clips = it }; p.restyle(theme); show(p); p.opened() }
    private fun openModes() { val p = tiles ?: TilePanel(this, theme).also { tiles = it }; p.theme = theme; show(p); fillTiles() }
    private fun fillTiles() { tiles?.set(modeTiles(posture, ::setMode, { k -> when (k) { "flick" -> { Prefs.flickHand = !Prefs.flickHand; sense() }; "glide" -> Prefs.glide = !Prefs.glide; "numrow" -> Prefs.numberRow = !Prefs.numberRow; "incognito" -> { incognito = !incognito; ctl.incognito(incognito) } }; tiles?.post { fillTiles() } }, { d -> Prefs.setHeight(posture, (Prefs.height(posture) + d).coerceIn(70, 150)) }, { openSettings(null) }, incognito), true) }
    private fun openSettings(section: String?) { requestHideSelf(0); startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("section", section)) }

    // ---------------------------------------------------------------- clipboard

    private var clipPrompt = false
    private fun copied(c: Clip) {
        if (!visible) return; val s = stage ?: return
        if (!c.image && Prefs.trAutoClip) { translateIncoming(c.text); return }
        if (!Prefs.clipSuggest) return; clipPrompt = true
        s.strip.prompt(StripView.Prompt(if (c.image) R.drawable.ic_image else R.drawable.ic_content_paste, if (c.image) "刚复制的图片" else c.text.replace('\n', ' '), { paste(c, false) }, if (c.image) emptyList() else listOf("翻译" to { translateIncoming(c.text) }))); s.postDelayed({ if (clipPrompt) { clipPrompt = false; s.strip.prompt(null) } }, 30_000)
    }
    override fun paste(c: Clip, plain: Boolean) { store.full(c.id) { x ->
        if (x.image) { store.toSystem(x); ctl.pasteImage(x.uri(), x.mime ?: "image/*") { ok -> if (!ok) ui.post { Toast.makeText(this, "此输入框不支持图片，已复制到系统剪贴板", Toast.LENGTH_SHORT).show() } } }
        else if (x.html != null && !plain) { store.toSystem(x); ctl.pasteRich(Html.fromHtml(x.html, Html.FROM_HTML_MODE_COMPACT)) } else ctl.paste(x.text) } }
    override fun translate(c: Clip) { store.full(c.id) { translateIncoming(it.text) } }
    override fun openClipSettings() = openSettings("clip")

    // ---------------------------------------------------------------- translation

    private fun translateIncoming(text: String) { val s = stage ?: return; if (s.panel === clips) clips?.closed(); val p = result ?: ResultPanel(this, theme, { ctl.paste(it); closePanel() }, { store.copyText(it) }, { closePanel() }).also { result = it }; p.restyle(theme); show(p); p.start(text) }
    private fun translate(on: Boolean) { translating = on; ctl.translate(on); stage?.showTranslate(on); if (on && page != Page.MAIN) setPage(Page.MAIN) }
    override fun translateClose() = translate(false)
    override fun translateRetry() { ctl.retranslate() }
    override fun translateTarget() { val p = tiles ?: TilePanel(this, theme).also { tiles = it }; p.theme = theme; show(p); p.set(TARGETS.map { l -> TilePanel.Tile(0, l, l == Prefs.trTarget) { Prefs.trTarget = l; stage?.translate?.requestLayout(); stage?.translate?.invalidate(); ctl.retranslate(); closePanel() } }) }

    companion object {
        @Volatile private var live: TypemoreService? = null
        /** The engine owns the learned data while the keyboard runs; otherwise the files are simply removed. */
        fun clearLearned(c: android.content.Context, done: () -> Unit) { val e = Prefs.sp.edit(); for (k in Prefs.sp.all.keys) if (k.startsWith("touch_")) e.remove(k); e.apply(); val s = live; if (s != null) { s.stage?.keyboard?.touches?.forget(); s.ctl.clearLearned(done) } else { for (n in listOf("zh.user", "en.user", "ja.user")) java.io.File(c.filesDir, n).delete(); done() } }
        val TARGETS = listOf("日本語", "English", "简体中文", "繁體中文", "한국어", "Français", "Deutsch", "Español", "Italiano", "Português", "Русский", "Tiếng Việt", "ไทย", "Bahasa Indonesia", "العربية", "Українська")
    }
}
