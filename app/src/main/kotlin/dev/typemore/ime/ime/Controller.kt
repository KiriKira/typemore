package dev.typemore.ime.ime

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.icu.text.BreakIterator
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import dev.typemore.ime.Lang
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.engine.Engine
import dev.typemore.ime.layout.Digit
import dev.typemore.ime.llm.Outgoing
import dev.typemore.ime.ime.Diary.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** Everything the UI needs to draw one state of the candidate bar. Immutable, handed over by reference. */
class Snap(@JvmField val lang: Int, @JvmField val composing: Boolean, @JvmField val willFix: Boolean, @JvmField val preedit: String, @JvmField val total: Int, @JvmField val cands: Array<String>, @JvmField val side: Array<String>, @JvmField val hl: Int, /** Which one of [side] was picked. */ @JvmField val picked: Int = -1, /** See [Engine.line]. */ @JvmField val line: Array<String> = Engine.NONE, @JvmField val chosen: Int = 0, @JvmField val place: Int = -1, @JvmField val anew: Boolean = false)

/** What kind of field we are typing into. */
class Field(val ic: InputConnection?, val info: EditorInfo) {
    private val cls = info.inputType and InputType.TYPE_MASK_CLASS; private val v = info.inputType and InputType.TYPE_MASK_VARIATION
    val password = cls == InputType.TYPE_CLASS_TEXT && (v == InputType.TYPE_TEXT_VARIATION_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) || cls == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD
    val numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME
    val latin = password || cls == InputType.TYPE_CLASS_TEXT && (v == InputType.TYPE_TEXT_VARIATION_URI || v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
    /** Not a text field at all but something that takes keys, like a terminal. */
    val raw = info.inputType == InputType.TYPE_NULL
    /** Terminals use this too. */
    val visible = cls == InputType.TYPE_CLASS_TEXT && v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    /** Text on a web page. */
    val web = cls == InputType.TYPE_CLASS_TEXT && v == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
    /** Asks for a person's name. Web pages do not tell the keyboard what a field is for, only whether they want [words]. */
    val name = cls == InputType.TYPE_CLASS_TEXT && !latin && (v == InputType.TYPE_TEXT_VARIATION_PERSON_NAME || info.hintText?.let { NAME.containsMatchIn(it) } == true)
    /** Every English word starts with a capital. */
    val words = name || cls == InputType.TYPE_CLASS_TEXT && !latin && info.inputType and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0
    /** Where to start with a capital. Asked for both, Android looks at the sentences only. */
    val caps = if (words) info.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES.inv() or InputType.TYPE_TEXT_FLAG_CAP_WORDS else if (cls == InputType.TYPE_CLASS_TEXT) info.inputType or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else info.inputType
    val compose = !password && !numeric
    /** What belongs to the digits here. */
    val digit = when (cls) { InputType.TYPE_CLASS_PHONE -> Digit.PHONE; InputType.TYPE_CLASS_DATETIME -> Digit.TIME
        InputType.TYPE_CLASS_NUMBER -> { val minus = info.inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0; if (info.inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0) (if (minus) Digit.SIGNED_DECIMAL else Digit.DECIMAL) else if (minus) Digit.SIGNED else Digit.WHOLE }; else -> Digit.ANY }
    val learn = !password && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
    val fixes get() = !terminal && !latin && !mail && !raw && info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0
    val action = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE else info.imeOptions and EditorInfo.IME_MASK_ACTION
    /** Enter does what the app has asked for, instead of starting a new line. */
    val acts = action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
    /** The app is a terminal, see [Apps]: what is typed is not prose. */ var terminal = false
    /** May be one of several boxes that a number is split over. Nothing says so, only some things speak against it. */
    val box get() = !raw && !lines && !latin && !mail && !uri && !terminal && action != EditorInfo.IME_ACTION_SEARCH && action != EditorInfo.IME_ACTION_SEND && (code || info.hintText?.any(Char::isLetter) != true)
    val lines = info.inputType and (InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0
    /** Asks for a code that was sent to the user. Only apps pass on the hint that says so, browsers do not. */
    val code = !raw && !lines && info.hintText?.let { CODE.containsMatchIn(it) && !OTHER.containsMatchIn(it) } == true
    /** Asks for a mail address. Many apps say so only in the hint. */
    val mail = cls == InputType.TYPE_CLASS_TEXT && (v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS || !password && !lines && info.hintText?.let { MAIL.containsMatchIn(it) && !LETTER.containsMatchIn(it) } == true)
    /** Asks for the address of a web page, as browsers do, which also take what to search for. */
    val uri = cls == InputType.TYPE_CLASS_TEXT && !mail && (v == InputType.TYPE_TEXT_VARIATION_URI || !password && !lines && info.hintText?.let { URL.containsMatchIn(it) } == true)
    /** The app says that the entry of its menu undoes everything in here, also what changes only how the text looks, see [UNDO]. */
    val undoes = info.extras?.getBoolean(UNDO) == true
    /** The app lets the cursor float with the finger, see [DRIFT]. */
    val drifts = info.extras?.getBoolean(DRIFT) == true
    /** Takes digits and does not say what for, as on a web page. */
    val digits = info.inputType == InputType.TYPE_CLASS_NUMBER && info.hintText.isNullOrBlank()
    // What the arrow keys up and down turned out to do here.
    /** It has more lines than it says. */ var tall = false
    /** How often in a row they did nothing. */ var deaf = 0
    /** They do nothing at the end of a line. */ var shy = false

    companion object {
        /** What an app puts into [EditorInfo.extras] for that. Written down in docs/development.md, other apps rely on it. */
        const val UNDO = "dev.typemore.ime.UNDO"
        /** The same for the movement of a finger, and the name of the private command that tells it. */
        const val DRIFT = "dev.typemore.ime.DRIFT"
        /** Hints of fields for names, but not for user names, file names or nicknames. */
        private val NAME = Regex("""\b(first|last|middle|full|given|family|legal|real|maiden|your|contact|passenger|recipient|cardholder)('s)? name\b|\bsurname\b|\bname on (the )?card\b|^[\s*＊]*name[\s*＊:：]*$|姓名|姓氏|真名|(?<!文件|用户|群)名字|收[货貨]人|持卡人|氏名|苗字|^[\s*＊]*(お名前|名前|姓|名)[\s*＊:：]*$""", RegexOption.IGNORE_CASE)
        /** Hints of fields for a code from a message. A "security code" may be the one on a card, a "confirmation code" that of a booking. */
        private val CODE = Regex("""验证码|校验码|动态(密?码|口令)|驗證碼|校驗碼|動態(密?碼|口令)|認証(コード|番号)|確認コード|ワンタイム|(?<![a-z])(otp|(verification|authentication|login|sms|[4-8][ -]?digit) code|one[ -]?time (code|pin|password|passcode))(?![a-z])|^[^a-z]*(enter )?(the |your )?code[^a-z]*$""", RegexOption.IGNORE_CASE)
        private val MAIL = Regex("""邮箱|郵箱|(电子|電子)(邮件|郵件|メール)|信箱|メール|(?<![a-z])e-?mail(?![a-z])""", RegexOption.IGNORE_CASE)
        private val URL = Regex("""网址|網址|(?<![a-z])url(?![a-z])|https?://""", RegexOption.IGNORE_CASE)
        /** These are about mail, or want something else along with an address. */
        private val LETTER = Regex("""搜|查找|检索|檢索|検索|主题|主題|主旨|件名|正文|内容|內容|本文|密码|密碼|パスワード|验证码|驗證碼|認証|作成|search|find|subject|body|message|password|code|write|compose""", RegexOption.IGNORE_CASE)
        /** These speak of a code but want a phone number first, or what is written in a picture. */
        private val OTHER = Regex("""手机号|手機號|電話番号|邮箱地址|图[形片]|圖[形片]|画像|captcha|phone number|email address""", RegexOption.IGNORE_CASE)
    }
}

/** Far places the touchpad sends the cursor to. */
enum class Leap { LINE_START, LINE_END, START, END }

/**
 * All text logic. Runs on its own thread together with the engine and every InputConnection call, so a
 * slow app can never make the keyboard drop a frame. Requests are handled strictly in order.
 */
class Controller(private val ctx: Context, private val out: Out, parent: Controller? = null) {
    interface Out { fun publish(s: Snap); fun caps(on: Boolean); fun cursorMoved(); /** The touchpad moved the cursor. */ fun roamed(); /** Where the letters of strokes were drawn, see [Engine.traced]. */ fun slid(v: FloatArray); /** The app did not react to any way of sending. */ fun unsent(); /** [at]: where the cursor is in [text]. */ fun outgoing(text: String, at: Int, state: Outgoing.State, message: String, from: String); fun language(l: Int); /** What is selected now, if it is something to work with. */ fun chosen(c: Chosen?); /** Much is gone or changed at once, which the user may want to take back. */ fun undoable(); /** So many characters in front of the cursor in what is being translated are about to be deleted. */ fun marked(n: Int); fun dictionary(waiting: Boolean, ready: Boolean) }

    // A local editor shares the queue, not the app's composition, translation, personal dictionaries or history.
    private val local = parent != null
    private val thread = if (local) null else HandlerThread("typemore-engine", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    val handler: Handler = Handler.createAsync(parent?.handler?.looper ?: thread!!.looper)
    private val engine = Engine(ctx)
    private var field: Field? = null; private val ic get() = field?.ic
    var tr: Outgoing? = null; private set

    private var hl = -1
    private var shown = ""          // composing text currently in the editor
    private var start = -1          // where it begins, -1 when unknown
    private var cursor = -1         // where we expect the cursor to be
    private var selection = 0       // length of the selected range
    private var autoSpace = false   // the last space was ours: punctuation may eat it
    private var lastSpace = 0L
    private class Fix(val typed: String, val fixed: String, val tail: String)
    private var fix: Fix? = null
    private var stroke = false
    /** The stroke is another word of a name, though shift was off while the word before it was still being written. */
    private var lift = false
    private val gliding = AtomicBoolean(false)
    private val history = History()
    private var tail: String? = ""  // what may be a mail address, or that of a page, in front of what is being composed, null when that has to be looked up
    private var mine = false        // some of that was typed by hand and not there before
    private var told = ""           // the address whose domain was noted last
    private var tips = emptyList<Tip>(); private var tipsAt = 0 // shown among the candidates of the engine, and where
    private var base = ""           // text that was there before the composing text took its place

    init {
        engine.traced = { if (mayLearn()) out.slid(it) }; engine.heard = { if (mayLearn()) Habits.heard(it) }
        handler.post {
            if (parent == null) engine.open() else {
                engine.open(ctx.cacheDir.resolve("emoji"))
                parent.board?.let { b -> b.xy?.let { engine.keys(it, b.row / b.unit) } }
            }
        }
    }
    inline fun run(crossinline f: Controller.() -> Unit) { handler.post { f() } }
    /** What is still waiting behind this is dropped: there is no engine left to ask. */
    fun shutdown() { if (local) handler.removeCallbacksAndMessages(null); handler.post { tr?.close(); engine.close(); thread?.quit() } }

    // ---------------------------------------------------------------- session

    /** [again]: the app only started the same field over. */
    fun begin(f: Field, lang: Int, on: Posture, again: Boolean = false) = handler.post {
        engine.posture = on
        if (!again || place(field) != place(f)) { dropEdits(); own = false; hushed = false } else stopUndo()
        val was = tail.orEmpty() + shown; tail = was; if (!again) { told = ""; mine = false }; val by = mine && mayLearn() && field?.uri != true
        field = f; shown = ""; base = ""; start = -1; hl = -1; fix = null; autoSpace = false; stroke = false; roaming = false; sailing = false; askedAt = 0L; climb = null; columnAt = -1; synchronized(way) { way.fill(0); more = false }; cursor = f.info.initialSelEnd; selection = abs(f.info.initialSelEnd - f.info.initialSelStart)
        use(lang); listen(); engine.configure(mayLearn()); engine.reset(); if (f.compose) wordContext() else know(""); val now = tail.orEmpty(); if (by && (now.isEmpty() || !now.startsWith(was) && !was.startsWith(now))) noteAddress(was) // A page went on to its next field.
        publish(); caps(); span = minOf(f.info.initialSelStart, f.info.initialSelEnd) to maxOf(f.info.initialSelStart, f.info.initialSelEnd); regard(); if (typer?.begun(f) == true && !open) hush()
    }
    /** Keys typed while a dictionary is being unpacked, right after installing, queue up behind this. */
    private fun use(l: Int) { val wait = engine.waits(l); if (wait) out.dictionary(true, false); engine.use(l); if (wait) out.dictionary(false, engine.has(l)) }
    fun end() = handler.post { settle(); learnAddress(); know(""); log?.run { add("end"); flush() }; log = null; tr?.close(); tr = null; engine.reset(); dropEdits(); field = null; typer?.ended(); lost = ""; span = 0 to 0; regard(); Habits.save(); engine.saveSoon(); engine.release() }
    private var hidden = false
    private fun mayLearn() = !local && !hidden && field?.learn != false
    fun incognito(on: Boolean) = handler.post { hidden = on; listen(); if (engine.lang >= 0) engine.configure(mayLearn()) }
    fun reconfigure() = handler.post { if (engine.lang >= 0) { settle(); engine.configure(mayLearn()); engine.reset(); listen(); publish() } }
    /** English that somebody has just changed to goes on without a capital, since that is often in the middle of something. Names keep theirs. */
    fun language(l: Int) = handler.post { val changed = l == Lang.EN && engine.lang != l; settle(); use(l); log?.add("lang") { put("to", l) }; tr?.turned(); wordContext(); publish(); if (!changed || field?.words == true) caps() }
    fun board(b: Board) = handler.post { if (b.xy != null) engine.keys(b.xy, b.row / b.unit); board = b; log?.board(b) }

    // Turned on in the settings, all of this is written down. Never what may be a secret: a password that was pasted into some other field silences that one too.
    private var log: Diary? = null; private var board: Board? = null; private var hushed = false
    private fun listen() { val f = field; log = if (Prefs.debug && f != null && f.compose && !f.raw && !hushed && mayLearn()) Diary else null; log?.run { field(f!!, engine.lang, engine.posture); board?.let(::board) } }
    /** The setting was changed. */
    fun debug() = handler.post { listen() }

    /** Leave whatever is being typed in place, as it is. */
    private fun settle() { if (engine.lang < 0) return; if (shown.isNotEmpty()) { val s = spaced(shown); if (tr != null || s !== shown) commit(s) else leave() }; shown = ""; start = -1; hl = -1; engine.reset() }
    /** Tells the engine what stands before the cursor when that is not just what it committed last. */
    private fun wordContext() {
        if (field?.compose != true) return
        val all = before(64); know(all)
        if (Lang.han(engine.lang)) { val t = all.takeLast(8); engine.context(t); log?.add("before") { put("s", t.takeLastWhile { it > '\u2E7F' }) } } else if (engine.lang == Lang.EN) { val t = all.takeLast(48); val m = WORD.find(t.trimEnd(' ')); engine.context(if (t.endsWith(" ") && m != null) m.value else null) }
    }

    // ---------------------------------------------------------------- editor

    private fun before(n: Int): String = tr?.let { it.before.takeLast(n) } ?: ic?.getTextBeforeCursor(n, 0)?.toString() ?: ""
    private fun commit(s: String) {
        if (s.isEmpty()) return; byHand(); log?.add("commit") { put("s", s) }; extend(s)
        val t = tr; if (t != null) { t.commit(s); shown = ""; return }
        val gone = if (shown.isNotEmpty()) base else selected()
        val at = if (start >= 0) start else if (cursor >= 0) cursor - selection else -1; ic?.commitText(s, 1); cursor = if (at >= 0) at + s.length else -1; selection = 0; shown = ""; start = -1; base = ""; note(gone, s, cursor)
        if (!local) { handler.removeCallbacks(saver); handler.postDelayed(saver, 5000) }
    }
    /** Chinese typography: a space between Chinese characters and the Latin words or numbers beside them. Returns [s] itself when none is due. */
    private fun spaced(s: String): String {
        if (s.isEmpty() || !spacing()) return s; val h = han(s.codePointAt(0)); if (!h && (!latin(s[0]) || s.last() == '\u20E3' /* 1️⃣ is an emoji */)) return s
        val b = before(4 + shown.length); if (!b.endsWith(shown)) return s; val p = b.dropLast(shown.length); return if (if (h) word(p) else ideograph(p)) " $s" else s
    }
    /** The same within a sentence that came out of the engine with English words in it. What is shorter belongs to a word: T恤, 卡拉OK. */
    private fun inner(s: String) = if (Lang.han(engine.lang) && spacing() && s.any { latin(it) }) MIXED.replace(s) { m -> val a = m.range.first; val e = m.range.last + 1; (if (ideograph(s.substring(0, a))) " " else "") + m.value + if (e < s.length && han(s.codePointAt(e))) " " else "" } else s
    /** English typed in the middle of Chinese follows the same rule; in the middle of Japanese it does not. */
    private fun spacing(): Boolean { val f = field ?: return false; return Prefs.pangu && !f.raw && !f.terminal && !f.latin && f.compose && (Lang.han(engine.lang) || engine.lang == Lang.EN && Lang.han(east)) }
    private var east = -1
    /** Length of the last character of [s], along with the space that is only there because of it. */
    private fun last(s: String): Int { val n = lastCluster(s); if (s.length < n + 2 || s[s.length - n - 1] != ' ' || !spacing()) return n; val p = s.dropLast(n + 1); val c = s.codePointAt(s.length - n); return if (han(c) && word(p) || latin(c.toChar()) && c < 0x10000 && s.last() != '\u20E3' && ideograph(p)) n + 1 else n }
    // ---- addresses, see [Mails] and [Sites]. What stands before the cursor is kept up to date here, so that no key has to ask the app for it.
    private fun part(c: Char) = if (field?.uri == true) Sites.part(c) else Mails.part(c)
    /** The address that [s] ends with, or what may become one. */
    private fun ending(s: String) = s.takeLast(100).takeLastWhile(::part)
    /** The app says that [s] is before the cursor. */
    private fun know(s: String) { val t = ending(s); val was = tail; if (t != was) { if (was != null && !t.startsWith(was) && !was.startsWith(t)) learnAddress(); mine = false }; tail = t }
    private fun extend(s: String) { if (field?.compose != true && tr == null) return; if (s.isEmpty()) return
        if (!part(s[0])) learnAddress(); val b = tail; if (b == null) { if (!s.all(::part)) tail = ending(s) } else tail = ending(b + s); if (part(s.last())) mine = true }
    /** Whether what is being typed is an address, or a name behind an @: nothing to be corrected, and without spaces. Where pages are asked for it may still be words to search for. */
    private val address get() = field.let { f -> if (f?.uri == true) tail?.any { it in "./:" } == true else f?.mail == true || tail?.contains('@') == true }
    /** An address has come to its end. That of a page only counts once it was [sent] off: what is left behind in a browser may be half of one. */
    private fun learnAddress(sent: Boolean = false) { if (mine && mayLearn() && (sent || field?.uri != true)) noteAddress(tail ?: return) }
    private fun noteAddress(s: String) { if (s == told || !Prefs.mails || !Prefs.learn) return; if (field?.uri == true) Sites.used(s) else Mails.used(Mails.domain(s) ?: return); told = s }
    private fun nine() = Lang.han(engine.lang) && Prefs.scheme(engine.lang, engine.posture) == 5
    private fun findTips() {
        val f = field; tips = emptyList(); tipsAt = 0; if (!Prefs.mails || f == null || f.raw || roaming || hl >= 0) return
        if (tail == null) { if (engine.composing || f.mail || f.uri) know(before(64 + shown.length).removeSuffix(shown)) else return }
        val typed = if (engine.composing) engine.preedit.filter { it != '\'' } else ""
        tips = if (f.uri) Sites.find(tail!!, typed, typed.isEmpty() || engine.lang == Lang.EN, nine()) else Mails.find(tail!!, typed, f.mail, nine())
        // Space takes the first one of these languages, and goes on doing that.
        if (engine.composing && engine.lang != Lang.EN) tipsAt = minOf(1, engine.cands.size)
    }
    /** What the engine expects to follow would begin with a space. */ private val idle get() = address && !engine.composing
    private fun total() = (if (idle) 0 else engine.total) + tips.size
    /** What the engine has just read from the beginning, with [tips]. */
    private fun offered(): Array<String> { val c = if (idle) Engine.NONE else engine.cands; return if (tips.isEmpty()) c else (c.take(tipsAt) + tips.map { it.text } + c.drop(tipsAt)).toTypedArray() }
    private fun tip(i: Int) = tips.getOrNull(i - tipsAt)
    /** What the engine calls candidate [i]. */ private fun own(i: Int) = if (i < tipsAt) i else i - tips.size
    private fun take(t: Tip) {
        batch { if (!t.behind) { if (engine.composing) engine.reset(); commit(t.text.substring(t.have)) } else if (engine.composing) { engine.raw(); engine.read(0, 1); commit(engine.commit + t.text) } else commit(t.text) }
        autoSpace = false; engine.other(); publish(); caps()
    }
    private val saver = Runnable { engine.saveSoon() }
    private fun compose(s: String) {
        val t = tr; if (t != null) { t.compose(s, engine.lang == Lang.EN); shown = s; return }
        if (s == shown) return
        if (field?.raw == true || !local && !Prefs.inlinePreedit && Lang.han(engine.lang)) { shown = ""; return }
        if (shown.isEmpty() && s.isNotEmpty()) { start = if (cursor >= 0) cursor - selection else -1; base = selected() }
        ic?.setComposingText(s, 1); selection = 0; if (start >= 0) cursor = start + s.length; shown = s; if (s.isEmpty()) { if (base.isNotEmpty()) note(base, "", cursor, before(History.CTX)); start = -1; base = "" }
    }
    /** Ends composing with the text as it is. */
    private fun leave() { val s = shown; extend(s); log?.add("commit") { put("s", s) }; ic?.finishComposingText(); val at = if (start >= 0) start + shown.length else -1; if (base.startsWith(shown) && base != shown) note(base.drop(shown.length), "", at, before(History.CTX)) else note(base, shown, at); base = "" }
    private inline fun batch(f: () -> Unit) { val c = if (tr == null) ic else null; c?.beginBatchEdit(); history.open(); try { f() } finally { history.close(); c?.endBatchEdit() } }

    /** Push engine output to the editor and the UI. */
    private fun flush() { engine.read(0, PAGE); val c = engine.commit; batch { if (c.isNotEmpty()) commit(spaced(inner(c))); compose(engine.preedit) }; if (c.isNotEmpty() && engine.lang != Lang.EN) east = engine.lang; publish() }
    private fun publish() { if (engine.lang < 0) return; if (field?.compose == false) { out.publish(Snap(engine.lang, false, false, "", 0, Engine.NONE, Engine.NONE, -1)); return }
        engine.read(0, PAGE); findTips(); show(Snap(engine.lang, engine.composing, engine.willFix && field?.fixes == true && !address, engine.preedit, total(), offered(), engine.side, hl, engine.picked, engine.line, engine.chosen, engine.place, engine.anew)) }
    /** What the stroke that is still being drawn looks like so far is not worth a note. */
    private fun show(s: Snap) { out.publish(s); if (!stroke) log?.shown(s) }
    private fun caps() { if (local) return; val f = field ?: return; out.caps(engine.lang == Lang.EN && Prefs.autocap && !f.latin && !f.mail && !f.terminal && !engine.composing && (tr?.before?.let { it.isEmpty() || END.containsMatchIn(it) } ?: ((ic?.getCursorCapsMode(f.caps) ?: 0) != 0))) }

    fun page(from: Int, max: Int, done: (Array<String>) -> Unit) = handler.post { if (engine.lang >= 0) { if (from < tipsAt + tips.size) { engine.read(0, max); done(offered().drop(from).take(max).toTypedArray()) } else { engine.read(from - tips.size, max); done(engine.cands) } } }

    // ---------------------------------------------------------------- typing

    /** [x], [y]: where it was touched, if it was, in the units of [Board]. [nine]: a digit stands for the letters of one of the nine keys, which only the key can tell. */
    fun type(text: String, near: Long, x: Float = Float.NaN, y: Float = Float.NaN, nine: Boolean = false) = handler.post {
        val f = field ?: return@post; byHand(); log?.key(text, near, x, y); if (mayLearn()) Habits.key(); val f0 = fix; fix = null; lastSpace = 0
        if (!f.compose && tr == null) { commit(text); caps(); return@post }
        if (hl >= 0) takeHighlighted()
        if (text.length == 1 && (nine || text[0] !in '0'..'9' || !Lang.han(engine.lang)) && engine.key(text[0].code, near)) { if (autoSpace) autoSpace = false; flush() } else { fix = null; other(if (text == ";" && Lang.han(engine.lang)) "；" else text) }
        if (f0 != null) fix = null
    }
    private fun takeHighlighted() { if (hl >= 0) { val i = hl; hl = -1; picked(i); engine.select(i); flushCommitOnly() } }
    private fun flushCommitOnly() { engine.read(0, 1); val c = engine.commit; if (c.isNotEmpty()) { commit(spaced(inner(c))); if (engine.lang != Lang.EN) east = engine.lang } }

    /** Punctuation, digits, emoji: finish the current word, then insert. */
    private fun other(text: String) {
        // In the address of a page the full stop is a dot, and what stands before it is no pinyin.
        val dot = text == "。" && field?.uri == true && if (engine.composing) Lang.han(engine.lang) && !nine() && engine.preedit.all { it in 'a'..'z' || it == '\'' } else tail?.lastOrNull().let { it != null && it.code < 0x80 && it.isLetterOrDigit() }
        if (dot) { batch { if (engine.composing) { engine.raw(); flushCommitOnly() }; commit(".") }; autoSpace = false; engine.other(); publish(); caps(); return }
        batch {
            if (engine.composing) when (engine.lang) {
                Lang.EN -> finishWord(text != "@")
                Lang.JA -> { engine.raw(); flushCommitOnly() }
                else -> { picked(0); takeAll() }
            } else if (autoSpace && text.length == 1 && text[0] in ".,!?;:)" && before(1) == " ") erase(" ")
            // A digit right behind says that the full stop was a decimal point, and the colon one of a time.
            val dot = if (text.length == 1 && text[0] in '0'..'9' && engine.lang != Lang.EN) before(2).takeIf { it.length == 2 && it[0] in '0'..'9' }?.let { NARROW[it[1]] } else null
            if (dot != null) { erase(before(1)); commit(dot + text) } else commit(spaced(text))
        }
        autoSpace = false; engine.other(); publish(); caps()
    }
    private fun takeAll() { var n = 0; while (engine.composing && n++ < 24) { engine.select(0); flushCommitOnly() } }
    fun insert(text: String) = handler.post { if (field == null) return@post; if (hl >= 0) takeHighlighted(); other(text) }

    /** Commit the English word being typed, corrected when the engine is sure. Returns the correction made. */
    private fun finishWord(allowFix: Boolean = true): Pair<String, String>? {
        engine.read(0, 1); val typed = engine.preedit; val fixing = allowFix && engine.willFix && field?.fixes == true && !address
        if (fixing) engine.select(0) else engine.raw(); engine.read(0, 1); val c = engine.commit; commit(spaced(c)); return if (fixing && c != typed) typed to c else null
    }

    fun space() = handler.post {
        val f = field ?: return@post; val now = SystemClock.uptimeMillis(); log?.add("space")
        if (!f.compose && tr == null) { commit(" "); return@post }
        when {
            engine.composing && Lang.han(engine.lang) -> { picked(0); engine.select(0); flush() }
            engine.composing && engine.lang == Lang.JA -> { hl = (hl + 1) % maxOf(1, engine.total); val t = engineText(hl); batch { compose(t) }; tips = emptyList(); show(Snap(Lang.JA, true, false, t, engine.total, engine.cands, Engine.NONE, hl)) }
            engine.composing -> { batch { val x = finishWord(); commit(" "); fix = x?.let { Fix(it.first, it.second, " ") } }; autoSpace = false; lastSpace = now; publish(); caps() }
            engine.lang == Lang.EN && Prefs.doubleSpace && field?.terminal != true && now - lastSpace < 700 && DOUBLE.containsMatchIn(before(2)) -> { batch { erase(" "); commit(". ") }; lastSpace = 0; engine.other(); publish(); caps() }
            autoSpace -> { autoSpace = false; lastSpace = now }
            else -> { commit(if (engine.lang == Lang.JA) "　" else " "); lastSpace = now; if (engine.lang != Lang.EN) { engine.other(); publish() } else { wordContext(); publish(); caps() } }
        }
    }
    /** English corrects itself instead of being chosen from. */
    private fun picked(i: Int) { if (engine.lang != Lang.EN && mayLearn()) Habits.pick(i) }
    private fun engineText(i: Int): String { engine.read(i, 1); val t = engine.cands.firstOrNull() ?: ""; engine.read(maxOf(0, i - i % PAGE), PAGE); return t }

    fun select(i: Int) = handler.post {
        if (field == null) return@post; log?.add("pick") { put("i", i) }; hl = -1; tip(i)?.let { take(it); return@post }; val own = own(i); val en = engine.lang == Lang.EN; val typing = engine.composing; if (typing) picked(own); engine.select(own)
        // There are no spaces in an address.
        if (en) { val close = address; batch { if (!close && !typing && before(1).let { it.isNotEmpty() && !it[0].isWhitespace() }) commit(" "); flushCommitOnly(); if (!close) commit(" ") }; autoSpace = !close; publish(); caps() } else flush()
    }
    fun pieces(i: Int, done: (List<String>) -> Unit) = handler.post { done(if (Lang.han(engine.lang) && engine.composing && tip(i) == null) engine.pieces(own(i)) else emptyList()) }
    /** Of candidate [i] only the first [n] pieces are right. */
    fun keep(i: Int, n: Int) = handler.post { if (field == null) return@post; log?.add("keep") { put("i", i); put("n", n) }; engine.keep(own(i), n); flush() }
    fun forget(i: Int) = handler.post { log?.add("forget") { put("i", i) }; val t = tip(i); if (t != null) { if (field?.uri == true) Sites.forget(t.text) else Mails.forget(t.text.removePrefix("@")) } else engine.forget(own(i)); publish(); engine.saveSoon() }
    /** The user pointed at a piece of what is being composed. */
    fun point(i: Int) = handler.post { if (!engine.composing) return@post; log?.add("point") { put("i", i) }; engine.point(i); flush() }
    fun syllable(i: Int) = handler.post { log?.add("syllable") { put("i", i); put("s", engine.side.getOrElse(i) { "" }) }; engine.syllable(i); flush() }
    /** All candidates are on screen, with what their characters may be read as, or no longer. */
    fun firsts(on: Boolean) = handler.post { engine.firsts(on); if (on && Lang.han(engine.lang) && engine.composing) publish() }
    /** Has the password manager asked again, if nothing is in the field yet. Fields of the system know this as the entry "Autofill" of their menu; others ignore it. */
    fun refill(f: Field) = handler.post { if (field === f && f.ic != null && f.ic.getTextBeforeCursor(1, 0)?.isEmpty() == true && f.ic.getTextAfterCursor(1, 0)?.isEmpty() == true) f.ic.performContextMenuAction(android.R.id.autofill) }
    fun modify() = handler.post { if (engine.lang == Lang.JA && engine.modify()) flush() }
    /** Drops what is being composed if it is just these [letters]. */
    fun discard(letters: String) = handler.post { if (engine.composing && shown.filter { it.isLetter() }.equals(letters, true)) { engine.reset(); hl = -1; flush() } }
    fun clearComposing() = handler.post { if (engine.composing) { engine.reset(); hl = -1; flush() } }

    fun enter() = handler.post {
        val f = field ?: return@post; log?.add("enter")
        if (local) {
            if (engine.composing) {
                if (hl >= 0) takeHighlighted() else if (engine.lang == Lang.EN || engine.total == 0) engine.raw() else takeAll()
                flush()
            }
        } else if (!finish()) enter(f)
    }
    /** Ends what is being composed, or sends the translation. True when that was all the key is for this time. */
    private fun finish(): Boolean {
        if (engine.lang >= 0 && engine.composing) {
            if (engine.lang == Lang.JA && hl >= 0) { takeHighlighted(); flush(); if (engine.composing) hl = -1; return true }
            if (engine.lang == Lang.EN) finishWord(false) else { engine.raw(); flush(); return true }
        }
        val t = tr; if (t != null && t.text.isNotEmpty()) { t.send(); return true }
        return false
    }
    private fun enter(f: Field) {
        byHand(); learnAddress(true)
        when {
            f.raw -> key(KeyEvent.KEYCODE_ENTER)
            f.acts -> { ic?.performEditorAction(f.action); dropEdits() }
            f.lines -> commit("\n")
            else -> key(KeyEvent.KEYCODE_ENTER)
        }
        engine.other(); publish(); caps()
    }
    /** A new line where Enter does something else. */
    fun newline() = handler.post { if (field == null) return@post; log?.add("line"); if (engine.lang >= 0 && engine.composing) { if (engine.lang == Lang.EN) finishWord(false) else { engine.raw(); flush() } }; commit("\n"); engine.other(); publish(); caps() }
    private fun key(code: Int, meta: Int = 0) { byHand(); tail = null; val c = ic ?: return; val t = SystemClock.uptimeMillis(); val fl = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        c.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, fl)); c.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, fl)) }

    // ---------------------------------------------------------------- deleting and moving

    fun delete(repeat: Int = 0) = handler.post {
        val f = field ?: return@post; byHand(); lastSpace = 0; log?.add("delete") { put("held", repeat) }; if (repeat == 0) { if (tr?.text != lostAt || tr?.before != lostTo) lost = ""; if (mayLearn()) Habits.back() }
        if (hl >= 0) { hl = -1; engine.read(0, PAGE); compose(engine.preedit); publish(); return@post }
        if (engine.lang >= 0 && engine.composing) { engine.backspace(); flush(); if (base.isNotEmpty() && tracks()) out.undoable(); if (!engine.composing) caps(); return@post }
        val x = fix; fix = null
        if (x != null && repeat == 0 && before(x.fixed.length + x.tail.length) == x.fixed + x.tail) { batch { erase(x.fixed + x.tail); commit(x.typed) }; engine.reverted(x.typed); engine.other(); publish(); return@post }
        autoSpace = false
        val t = tr; if (t != null && t.text.isNotEmpty()) { val b = t.before; if (b.isEmpty()) return@post /* nor may it go to the app */; val n = last(b); val s = b.takeLast(n); val gone = letters(s); lost = s + lost; out.undoable(); t.erase(n); lostAt = t.text; lostTo = t.before; engine.erased(gone); publish(); caps(); return@post }
        var gone = 0
        if (selection > 0) { val n = selection; val s = selected(); val c = before(History.CTX); ic?.commitText("", 1); cursor = if (cursor >= 0) cursor - n else -1; selection = 0; note(s, "", cursor, c); if (s.isNotEmpty() && tracks()) out.undoable() }
        else { val long = ic?.getTextBeforeCursor(24 + History.CTX, 0)?.toString(); val b = long?.takeLast(24)
            when {
                // Nothing before the cursor may still be a list that a real key press ends. A key held down stops here.
                b.isNullOrEmpty() -> if (f.raw || b == null || cursor != 0 || repeat == 0) key(KeyEvent.KEYCODE_DEL)
                // At the start of a line only the app knows what goes: the line break, or just the bullet or number in front, which is not in the text. Where the cursor ends up is reported.
                b.last() == '\n' -> { key(KeyEvent.KEYCODE_DEL); note("\n", "", if (cursor > 0) cursor - 1 else -1, long!!.dropLast(1).takeLast(History.CTX)); cursor = -1; if (tracks()) out.undoable() }
                else -> { val n = if (repeat > 24) wordLength(b) else last(b); gone = letters(b.takeLast(n)); erase(b.takeLast(n), long!!.dropLast(n).takeLast(History.CTX)); if (tracks()) out.undoable() }
            } }
        // Words deleted right after they were written were a mistake, and must not come first next time.
        if (gone > 0) engine.erased(gone) else engine.other(); if (engine.lang == Lang.EN && repeat == 0 && f.fixes) resume() else wordContext(); publish(); caps()
    }
    /** Deletes [s], which is what stands before the cursor, behind [ctx]. */
    private fun erase(s: String, ctx: String? = null) { val n = s.length; tail = tail?.let { if (n <= it.length) it.dropLast(n) else null }; val t = tr; if (t != null) { t.erase(n); return }; ic?.deleteSurroundingText(n, 0); if (cursor >= 0) cursor = maxOf(0, cursor - n); note(s, "", cursor, ctx) }
    private fun letters(s: String) = s.codePoints().filter { !Character.isWhitespace(it) }.count().toInt()
    private fun lastCluster(s: String): Int { val b = BreakIterator.getCharacterInstance(); b.setText(s); val e = b.last(); val p = b.previous(); return if (p == BreakIterator.DONE) 1 else e - p }
    private fun wordLength(s: String): Int { val e = s.trimEnd(); val i = e.indexOfLast { it.isWhitespace() || it in "，。！？、,.!?" }; return s.length - (i + 1).coerceAtMost(s.length - 1) }
    /** Back inside a word: make it editable again so that suggestions refer to all of it. */
    private fun resume() {
        val c = ic ?: return; val all = before(64); know(all); if (tr != null || cursor < 0 || selection > 0) return
        val w = WORD.find(all.takeLast(32))?.value ?: return; if (w.length !in 2..24 || c.getTextAfterCursor(1, 0)?.firstOrNull()?.isLetter() == true) return
        for (ch in w) if (!engine.key(ch.code, 0)) { engine.reset(); return }
        c.setComposingRegion(cursor - w.length, cursor); shown = w; base = w; start = cursor - w.length; tail = tail?.removeSuffix(w)
    }

    private var dragFrom = -1; /** What the finger may still reach, from the end backwards, and where each character of it begins. */ private var dragged: String? = null; private val cuts = ArrayList<Int>()
    /** How long the last [n] characters are, in what [String] counts. */
    private fun reach(n: Int): Int { val s = dragged ?: return n; if (cuts.isEmpty()) { val b = BreakIterator.getCharacterInstance(); b.setText(s); var i = b.last(); while (i != BreakIterator.DONE) { cuts += s.length - i; i = b.previous() } }; return if (n < cuts.size) cuts[n] else s.length + if (s.length < REACH) 0 else n - cuts.size + 1 }
    /** What was deleted last while translating, what that left, and how much of it is in front of the cursor. */ private var lost = ""; private var lostAt = ""; private var lostTo = ""
    /** The last [n] characters before the cursor are marked, and deleted once the finger is up. */
    fun deleteDrag(n: Int, done: Boolean) = handler.post {
        val c = ic ?: return@post; val t = tr; if (done) tail = null
        if (t != null) { if (dragged == null) { if (shown.isNotEmpty() || engine.composing) settle(); dragged = t.before; cuts.clear() }; val k = reach(n); if (!done) { out.marked(k); return@post }; dragged = null; out.marked(0); if (k > 0) { lost = t.before.takeLast(k) + lost /* by the touch that the finger began with */; t.erase(k); lostAt = t.text; lostTo = t.before; out.undoable() }; engine.other(); publish(); caps(); return@post }
        if (dragFrom < 0) { settle(); dragFrom = cursor; dragged = if (cursor >= 0) c.getTextBeforeCursor(REACH, 0)?.toString() else null; cuts.clear() }
        if (dragFrom < 0) return@post
        val a = maxOf(0, dragFrom - reach(n)); if (done) dragged = null; if (!done) { c.setSelection(a, dragFrom); cursor = dragFrom; selection = dragFrom - a } else { if (n > 0) { c.setSelection(a, dragFrom); val s = if (tracks()) c.getSelectedText(0)?.toString() else null; c.commitText("", 1); if (s?.length == dragFrom - a) { note(s, "", a, before(History.CTX)); if (s.isNotEmpty()) out.undoable() } else dropEdits() } else c.setSelection(dragFrom, dragFrom); cursor = a; selection = 0; dragFrom = -1; engine.other(); wordContext(); publish(); caps() }
    }
    // While something is being translated the cursor that moves is the one in the text it is made from: in the app there is only what comes out, and the next word replaces that.
    /** That text, if there is any. */ private fun source() = tr?.takeIf { it.text.isNotEmpty() }
    private fun move(t: Outgoing, how: Outgoing.() -> Unit) { settle(); t.how(); tail = null; fix = null; autoSpace = false; lastSpace = 0; if (engine.lang >= 0) { engine.other(); wordContext(); publish(); caps() } }
    /** Behind the first [i] characters of the text that is being translated. */
    fun place(i: Int) = handler.post { val t = source() ?: return@post; val from = t.before.length - shown.length; val all = t.text.length; move(t) { /* What was being composed there may have become longer or shorter. */ place(if (i <= from) i else i + text.length - all) } }
    fun moveCursor(dx: Int) = handler.post { if (tr != null) { source()?.let { move(it) { step(dx) } }; return@post }; if (engine.composing) { settle(); publish() } else if (engine.lang >= 0) { engine.other(); publish() }; repeat(minOf(abs(dx), 40)) { key(if (dx < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }; cursor = -1 }
    /** The keys up and down. Where they do nothing the cursor gets there another way, see [Climb]. */
    fun climb(up: Boolean) = handler.post {
        source()?.let { t -> move(t) { place(if (up) 0 else text.length) }; return@post }
        val f = field ?: return@post; if (tr == null && selection == 0 && !f.raw && !f.web && !gecko(f)) { settle(); val seen = look(); if (seen != null && (if (up) seen[0] != '\u0000' else seen.last() != '\u0000') && (f.lines || seen.any(::breaks))) { roam(0, if (up) -1 else 1, false); return@post } }
        settle(); publish(); key(if (up) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN); cursor = -1
    }
    fun press(code: Int, meta: Int = 0) = handler.post {
        if (meta == 0) source()?.let { t -> val how: (Outgoing.() -> Unit)? = when (code) { KeyEvent.KEYCODE_DPAD_LEFT -> { { step(-1) } }; KeyEvent.KEYCODE_DPAD_RIGHT -> { { step(1) } }; KeyEvent.KEYCODE_MOVE_HOME -> { { place(0) } }; KeyEvent.KEYCODE_MOVE_END -> { { place(text.length) } }; else -> null }; if (how != null) { move(t, how); return@post } }
        settle(); publish(); key(code, meta); cursor = -1 }
    fun edit(menuId: Int) = handler.post { settle(); publish(); val gone = if (menuId == android.R.id.cut) selected() else ""; val c = if (gone.isEmpty()) "" else before(History.CTX)
        if (menuId == android.R.id.paste) { val s = clipped(); if (s != null) { pasteHere(s); return@post }; systemPaste() } else ic?.performContextMenuAction(menuId); tail = null; if (gone.isNotEmpty()) { note(gone, "", if (cursor >= 0) cursor - gone.length else -1, c); out.undoable() }; cursor = -1 }

    // ---------------------------------------------------------------- undoing

    /**
     * No app says whether it can undo, and an answer to an input method is always yes. So each way is tried until the text
     * is seen to change (but see [Field.undoes]): the entry of the app's menu, which only the system's own text fields know; Ctrl+Z, which web pages,
     * Compose and Flutter answer as well; and last the keyboard puts back what it changed itself.
     */
    private enum class Way { MENU, KEYS, OWN }
    private val known = HashMap<String, Way>()
    /** From the first change this keyboard took back itself, the app would only take back that one. */
    private var own = false
    private val asks = ArrayDeque<Boolean>()
    private var check: Runnable? = null
    private fun place(f: Field?) = f?.info?.run { "$packageName/$fieldId/$inputType" }
    private fun dropEdits() { history.clear(); stopUndo() }
    private fun stopUndo() { asks.clear(); check?.let(handler::removeCallbacks); check = null; stopSending() }
    private fun tracks() = !local && tr == null && field.let { it != null && !it.password && !it.raw }
    private fun note(removed: String, added: String, at: Int, ctx: String? = null) { if (asks.isNotEmpty() || delivery != null) stopUndo(); if (tracks()) history.add(Edit(removed, added, at, ctx)) }
    private fun selected() = if (selection > 0 && tracks()) ic?.getSelectedText(0)?.toString() ?: "" else ""

    fun undo(again: Boolean) = handler.post { if (field == null) return@post; log?.add("undo") { put("again", again) }; stopSending(); settle(); publish(); asks.addLast(again); if (asks.size == 1) nextUndo() }
    /** The same for the button that comes up after something was deleted or changed at once: what this keyboard did itself comes first, unless the app knows better. */
    fun takeBack() = handler.post {
        if (field == null) return@post; val t = tr; if (t != null) { if (lost.isNotEmpty()) { settle(); if (t.text == lostAt) t.place(lostTo.length); t.commit(lost, true); lost = ""; engine.other(); publish(); caps() }; return@post }
        log?.add("undo") { put("back", true) }; stopUndo(); settle(); publish(); if (field?.undoes != true && turn(false)) { own = true; undone() } else undo(false)
    }
    private fun nextUndo() {
        val f = field ?: return; val again = asks.firstOrNull() ?: return; val web = f.web || gecko(f); val k = known[place(f)]; val mine = history.peek(again)
        val seen = look(); val empty = seen?.length == 1
        // Where the text cannot be seen something else may be listening, and to a terminal Ctrl+Z means to stop the program.
        val keys = !f.raw && !f.visible && (web || k == Way.KEYS || seen != null && (!empty || history.last?.added?.isEmpty() == true))
        attempt(when { f.undoes -> listOf(Way.MENU); own -> listOf(Way.OWN); k == Way.OWN && mine != null -> listOf(Way.OWN); web || k == Way.KEYS -> listOf(Way.KEYS, Way.OWN); else -> Way.entries }.filter { it != Way.KEYS || keys }, 0, again, seen)
    }
    private fun look(): String? { val c = ic ?: return null; return (c.getTextBeforeCursor(LOOK, 0) ?: return null).toString() + '\u0000' + (c.getTextAfterCursor(LOOK, 0) ?: return null) }
    private fun attempt(ways: List<Way>, i: Int, again: Boolean, seen: String?) {
        val f = field ?: return; val w = ways.getOrNull(i)
        when (w) {
            null -> { undone(); return }
            Way.OWN -> { if (seen != null && turn(again)) { if (Way.KEYS in ways && !f.web && !gecko(f)) place(f)?.let { known[it] = w }; own = true }; undone(); return }
            Way.MENU -> ic?.performContextMenuAction(if (again) android.R.id.redo else android.R.id.undo)
            Way.KEYS -> key(KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or if (again) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0)
        }
        if (seen == null) { cursor = -1; undone(); return }
        // The menu is answered at once, keys take their way through the app.
        val until = SystemClock.uptimeMillis() + if (w == Way.MENU) 40 else 300
        check = object : Runnable { override fun run() {
            check = null; val now = look()
            if (now != null && now != seen) { cursor = -1; selection = 0; history.clear(); if (w == Way.KEYS) place(f)?.let { known[it] = w }; undone() }
            else if (SystemClock.uptimeMillis() < until) { check = this; handler.postDelayed(this, 20) } else attempt(ways, i + 1, again, seen)
        } }.also { it.run() }
    }
    private fun undone() { if (engine.lang >= 0) { fix = null; autoSpace = false; lastSpace = 0; engine.other(); wordContext(); publish(); caps() }; asks.removeFirstOrNull(); if (asks.isNotEmpty()) nextUndo() }
    /** Takes the last change back, or makes it again, if the text is still what that change left. */
    private fun turn(again: Boolean): Boolean {
        val c = ic ?: return false; val e = history.peek(again) ?: return false; if (e.at < 0 && selection > 0) return false
        val was = cursor; val long = selection; val move = e.at >= 0 && (cursor != e.at || long > 0); if (move) c.setSelection(e.at, e.at)
        val b = before(e.added.length + History.CTX); val fits = if (e.added.isEmpty()) e.ctx != null && b == e.ctx else b.endsWith(e.added)
        if (!fits) { if (move && was >= 0) c.setSelection(was - long, was); history.clear(); return false }
        c.beginBatchEdit(); if (e.added.isNotEmpty()) c.deleteSurroundingText(e.added.length, 0); if (e.removed.isNotEmpty()) c.commitText(e.removed, 1); c.endBatchEdit()
        cursor = if (e.at >= 0) e.at - e.added.length + e.removed.length else -1; selection = 0; history.turned(again, Edit(e.added, e.removed, cursor, b.dropLast(e.added.length).takeLast(History.CTX))); return true
    }

    // ---------------------------------------------------------------- sending

    /**
     * Where Enter starts a new line, no app says how else to send. Many chats take the action "send" all the same, others and
     * web pages take Ctrl+Enter as from a real keyboard. That a message has gone shows in the field being empty. Another way
     * is only tried after the last one is seen to have done nothing, or to have started a new line, which is taken back:
     * nothing may be sent twice.
     */
    private enum class By { ACTION, CTRL, ENTER }
    /** What has worked before, by field. Not for web pages, which all look like the same field. */
    private val sends = HashMap<String, By>()
    private var delivery: Runnable? = null
    private fun stopSending() { delivery?.let(handler::removeCallbacks); delivery = null }

    fun send() = handler.post {
        val f = field ?: return@post; if (delivery != null || finish()) return@post
        if (f.acts || !f.lines || f.password) { enter(f); return@post }
        learnAddress(true); stopUndo(); if (selection > 0 && cursor >= 0) { ic?.setSelection(cursor, cursor); selection = 0 }
        deliver(f, if (f.web || gecko(f)) listOf(By.CTRL, By.ENTER) else sends[place(f)]?.let { listOf(it) } ?: listOf(By.ACTION, By.CTRL), look())
    }
    private fun deliver(f: Field, ways: List<By>, seen: String?) {
        val w = ways.firstOrNull(); val rest = ways.drop(1); val web = f.web || gecko(f)
        when (w) {
            null -> { out.unsent(); return }
            // The app may have named an action and still want new lines from Enter.
            By.ACTION -> ic?.performEditorAction((f.info.imeOptions and EditorInfo.IME_MASK_ACTION).takeIf { it == EditorInfo.IME_ACTION_GO || it == EditorInfo.IME_ACTION_SEARCH } ?: EditorInfo.IME_ACTION_SEND)
            By.CTRL -> key(KeyEvent.KEYCODE_ENTER, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
            By.ENTER -> key(KeyEvent.KEYCODE_ENTER)
        }
        // With no text there may still be a picture to send, but nothing to tell by whether it went.
        if (seen == null || seen.length == 1) { cursor = -1; return }
        // A page may send the text off first and empty the field when that is done, so there silence is no reason to try again.
        watch(seen, if (web || rest.isEmpty()) 1500 else 800) { now -> when {
            now == null -> if (web) out.unsent() else deliver(f, rest, seen)
            now.length == 1 -> { if (!web) place(f)?.let { sends[it] = w }; cursor = -1; selection = 0; autoSpace = false; lastSpace = 0; fix = null; dropEdits(); if (engine.lang >= 0) { engine.other(); wordContext(); publish(); caps() } }
            broke(seen, now) -> { key(KeyEvent.KEYCODE_DEL); cursor = -1; watch(now, 500) { if (it == seen) deliver(f, rest, seen) else out.unsent() } }
            else -> cursor = -1
        } }
    }
    /** Hands over the text around the cursor once it is no longer [seen], or null after [ms]. */
    private fun watch(seen: String, ms: Long, then: (String?) -> Unit) {
        val until = SystemClock.uptimeMillis() + ms
        delivery = object : Runnable { override fun run() {
            delivery = null; if (engine.lang >= 0 && engine.composing) return; val now = look() ?: return
            if (now == seen && SystemClock.uptimeMillis() < until) { delivery = this; handler.postDelayed(this, 20) } else then(now.takeIf { it != seen })
        } }.also { it.run() }
    }
    /** Whether all that happened to the text is a new line at the cursor. */
    private fun broke(was: String, now: String): Boolean { val (a, b) = was.split('\u0000', limit = 2); val (c, d) = now.split('\u0000', limit = 2); return b.trim('\n') == d.trim('\n') && (1..2).any { c == (a + "\n".repeat(it)).takeLast(LOOK) } }

    // The touchpad: the cursor goes on for as long as the finger says so. What is still to go is one sum instead of a queue, so a slow app is not left with steps to do after the finger has stopped.
    private val way = IntArray(2); private var walking = false; private var more = false // guarded by way
    private var roaming = false; /** When the last key was sent, 0 once the app has told where the cursor is now. */ private var askedAt = 0L
    /** [dx] characters and [dy] lines further, and [on] when that is not all yet. Nothing more to go and not on: stop at once. */
    fun roam(dx: Int, dy: Int, on: Boolean) { val go = synchronized(way) { if (dx == 0 && dy == 0 && !on) way.fill(0); way[0] = (way[0] + dx).coerceIn(-12, 12); way[1] = (way[1] + dy).coerceIn(-3, 3); more = on; !walking.also { walking = true } }; if (go) handler.post(walk) }
    // An app that has asked for it gets the movement of the finger itself instead of steps. What it has not been told yet is one sum as well.
    private val drift = FloatArray(2); private var down = false; private var drifting = false // guarded by drift
    /** The finger went [dx], [dy] dp further, and [on] until it is lifted. */
    fun drift(dx: Float, dy: Float, on: Boolean) { val go = synchronized(drift) { drift[0] += dx; drift[1] += dy; down = on; !drifting.also { drifting = true } }; if (go) handler.post(sail) }
    private val sail = Runnable {
        val x: Float; val y: Float; val on: Boolean; synchronized(drift) { x = drift[0]; y = drift[1]; on = down; drift.fill(0f); drifting = false }
        val f = field; val c = f?.ic; if (c == null || !f.drifts || tr != null && !sailing) return@Runnable
        if (!sailing) { /* A flick may be over before this gets to run, and counts all the same. */ if (!on && x == 0f && y == 0f) return@Runnable; sailing = true; roaming = true; settle(); fix = null; autoSpace = false; if (engine.lang >= 0) { engine.other(); publish() } }
        c.performPrivateCommand(Field.DRIFT, Bundle().apply { putFloat("x", x); putFloat("y", y); putBoolean("down", on) })
        if (!on) { sailing = false; roaming = false; selection = 0; cursor = -1; wordContext(); publish(); caps() }
    }
    private var sailing = false
    /** Where to go once all steps are done, and how far the last ones led along the line, to the left if below 0. */
    private var goal: Leap? = null /* guarded by way */; private var stepped = 0; private var steppedAt = 0L; private var unsure: Leap? = null
    fun leap(to: Leap) { val go = synchronized(way) { goal = to; more = false; !walking.also { walking = true } }; if (go) handler.post(walk) }
    /** The steps that the two taps were may have led to another line, so they are taken back before the key for either end of this one. */
    private fun leaping(to: Leap) {
        val f = field ?: return; val back = to == Leap.LINE_START || to == Leap.START; val whole = (to == Leap.START || to == Leap.END) && !f.raw
        if (!whole) repeat(abs(stepped)) { key(if (stepped > 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
        key(if (back) KeyEvent.KEYCODE_MOVE_HOME else KeyEvent.KEYCODE_MOVE_END, if (whole) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0)
        if (whole && !f.web) unsure = to; stepped = 0; rising = to == Leap.START; selection = 0; cursor = -1; askedAt = SystemClock.uptimeMillis()
    }
    /** Not every text field knows Ctrl with Home and End. Where they did nothing the cursor is put there. */
    private fun missed(to: Leap) {
        val c = ic ?: return; if ((if (to == Leap.START) c.getTextBeforeCursor(1, 0) else c.getTextAfterCursor(1, 0)).isNullOrEmpty()) return
        val at = if (to == Leap.START) 0 else c.getExtractedText(ExtractedTextRequest(), 0)?.takeIf { it.text != null }?.let { it.startOffset + it.text.length } ?: return
        c.setSelection(at, at); cursor = -1; askedAt = SystemClock.uptimeMillis()
    }
    /** Whether the cursor was last sent towards the beginning. */ private var rising = false
    /**
     * A page that scrolls as a whole stops as soon as it believes the cursor to be in sight, and may leave half of the first line behind its upper edge. At the very beginning one more arrow
     * up is of no use to a text field, and goes to the page, which then scrolls all the way. If there is another field above it would go there instead: a text field tells when there is.
     */
    private val reveal = Runnable {
        val f = field ?: return@Runnable; if (roaming || tr != null || selection > 0 || shown.isNotEmpty() || engine.composing || f.raw || f.web || !f.lines || f.info.imeOptions and EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS != 0 || gecko(f)) return@Runnable
        val c = ic ?: return@Runnable; if (c.getTextBeforeCursor(1, 0)?.length == 0 && !c.getTextAfterCursor(1, 0).isNullOrEmpty()) key(KeyEvent.KEYCODE_DPAD_UP)
    }
    /**
     * One line up or down. Not every editor that draws its own text listens to the arrow keys for that, or listens everywhere, so whether the cursor has moved is looked at, and if it has not, the
     * next way is tried: [ENDS] is for fields of a single line, [ASIDE] goes one to the left first because some do nothing at the end of a line, [PLACE] counts characters between line breaks and
     * puts the cursor there, and [STEPS] goes there with the keys left and right. The last two do not know where a long line wraps.
     */
    private enum class How { ENDS, ARROW, ASIDE, PLACE, STEPS }
    private class Climb(val up: Boolean, val how: How, /** The text around the cursor before, see [look]. */ val seen: String, val at: Long)
    private var climb: Climb? = null; /** Where in its line the cursor was before it came to [columnAt] through shorter ones. */ private var column = 0; private var columnAt = -1
    private fun breaks(c: Char) = c == '\n' || c == '\u2028' || c == '\u2029'
    private fun climb(f: Field, up: Boolean, next: How? = null) {
        val seen = look(); val arrow = if (up) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN; askedAt = SystemClock.uptimeMillis(); if (seen == null) { key(arrow); cursor = -1; return }
        val (b, a) = seen.split('\u0000', limit = 2); val aside = b.isNotEmpty() && !breaks(b.last()) && (a.isEmpty() || breaks(a[0]))
        var how = next ?: if (!f.lines && !f.tall && !seen.any(::breaks)) How.ENDS else if (f.deaf >= 2) How.PLACE else if (f.shy) How.ASIDE else How.ARROW; if (how == How.ASIDE && !aside) how = if (next == null) How.ARROW else How.PLACE
        when (how) {
            How.ENDS -> key(if (up) KeyEvent.KEYCODE_MOVE_HOME else KeyEvent.KEYCODE_MOVE_END)
            How.ARROW -> key(arrow)
            How.ASIDE -> { key(KeyEvent.KEYCODE_DPAD_LEFT); key(arrow) }
            How.PLACE, How.STEPS -> { val p = beyond(up); if (p == 0) { askedAt = 0L; climb = null; return }; val at = place(); if (at >= 0) columnAt = at + p
                if (how == How.PLACE && at >= 0) { ic?.setSelection(at + p, at + p) } else { how = How.STEPS; val c = ic ?: return; repeat(minOf(400, clusters((if (up) c.getTextBeforeCursor(-p, 0) else c.getTextAfterCursor(p, 0)).toString()))) { key(if (up) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) } } }
        }
        cursor = -1; climb = Climb(up, how, seen, askedAt)
    }
    /** Looks what has become of it. True when that is done and the next step can follow. */
    private fun climbed(f: Field, c: Climb): Boolean {
        val left = c.at + SLOW - SystemClock.uptimeMillis(); val told = askedAt == 0L; val now = look(); if (!told && left > 0 && now == c.seen) { handler.postDelayed(walk, minOf(left, 50L)); return false }
        val half = c.how == How.ASIDE && now != null && onlyLeft(c.seen, now); if (half && left > 0) { handler.postDelayed(walk, left); return false }
        climb = null; askedAt = 0L
        if (now == null || (told || now != c.seen) && !half) {
            when (c.how) { How.ENDS -> if (now != null && (if (c.up) now[0] != '\u0000' else now.last() != '\u0000')) { f.tall = true; climb(f, c.up, How.ARROW); handler.post(walk); return false }; How.ARROW -> f.deaf = Int.MIN_VALUE; How.ASIDE -> { f.deaf = Int.MIN_VALUE; f.shy = true }; else -> {} }
            return true
        }
        val next = when (c.how) { How.ENDS -> { f.tall = true; How.ARROW }; How.ARROW -> How.ASIDE; How.ASIDE -> How.PLACE; How.PLACE -> { columnAt = place(); How.STEPS }; How.STEPS -> return true }
        if (c.how == How.ARROW) f.deaf++; climb(f, c.up, next); handler.post(walk); return false
    }
    private fun onlyLeft(was: String, now: String): Boolean { val (a, b) = was.split('\u0000', limit = 2); val (c, d) = now.split('\u0000', limit = 2); val i = BreakIterator.getCharacterInstance().run { setText(a); preceding(a.length) }.coerceAtLeast(0); return c.endsWith(a.substring(0, i)) && d == (a.substring(i) + b).take(LOOK) }
    private fun place() = ic?.getExtractedText(ExtractedTextRequest(), 0)?.takeIf { it.selectionStart >= 0 }?.let { it.startOffset + it.selectionStart } ?: cursor
    /** How far it is to the same place in the line above or below, counted between line breaks. */
    private fun beyond(up: Boolean): Int {
        val b = ic?.getTextBeforeCursor(REACH, 0)?.toString() ?: ""; val a = ic?.getTextAfterCursor(REACH, 0)?.toString() ?: ""; val from = b.indexOfLast(::breaks) + 1; val at = place(); if (at < 0 || at != columnAt) column = b.length - from
        val line: String; val start: Int
        if (up) { if (from == 0) return -b.length; val s = b.substring(0, from - 1).indexOfLast(::breaks) + 1; line = b.substring(s, from - 1); start = s - b.length }
        else { val n = a.indexOfFirst(::breaks); if (n < 0) return a.length; val e = a.substring(n + 1).indexOfFirst(::breaks); line = a.substring(n + 1, if (e < 0) a.length else n + 1 + e); start = n + 1 }
        if (column >= line.length) return start + line.length; val i = BreakIterator.getCharacterInstance(); i.setText(line); return start + if (i.isBoundary(column)) column else i.preceding(column)
    }
    private val walk: Runnable = object : Runnable {
        override fun run() {
            val f = field; if (f == null || f.ic == null || tr != null) {
                val x: Int; val y: Int; val to: Leap?; synchronized(way) { x = way[0]; y = if (more) 0 else way[1]; to = goal; way.fill(0); goal = null; walking = false }; roaming = false; askedAt = 0L; unsure = null; climb = null; stepped = 0
                // There is one line only, so up and down are its ends. A finger that slides along it does not mean them.
                val t = if (f == null) null else source(); if (t != null && (to != null || x != 0 || y != 0)) { move(t) { if (to == Leap.START || to == Leap.LINE_START || to == null && y < 0) place(0) else if (to != null || y > 0) place(text.length) else step(x) }; out.roamed() }
                return
            }
            climb?.let { if (!climbed(f, it)) return }
            // An app gives an arrow key it has no use for to whatever is next to the text field, which then has the focus. So at either end of the text nothing may be sent, and that takes knowing
            // where the last key led. Web pages and terminals keep their keys, and do not always tell what is around the cursor.
            val free = f.raw || f.web; val wait = if (askedAt == 0L) 0L else askedAt + PATIENCE - SystemClock.uptimeMillis(); val x: Int; val y: Int; var to: Leap? = null; val slides: Boolean
            if (wait <= 0) unsure?.let { unsure = null; missed(it); handler.post(this); return }
            synchronized(way) {
                val none = way[0] == 0 && way[1] == 0; if (wait > 0 && (none || !free)) { if (none && more && goal == null) walking = false else handler.postDelayed(this, wait); return }
                if (none) { to = goal; goal = null; if (to == null) { walking = false; if (more) return } }
                slides = more; y = way[1].coerceIn(-1, 1); x = if (y != 0) 0 else way[0]; way[1] -= y; if (y == 0) way[0] = 0
            }
            if (x == 0 && y == 0 && to == null) { if (roaming) { roaming = false; askedAt = 0L; wordContext(); publish(); caps(); if (rising) handler.postDelayed(reveal, SCROLL) }; return }
            handler.removeCallbacks(reveal)
            if (!roaming || shown.isNotEmpty() || engine.composing) { roaming = true; settle(); fix = null; autoSpace = false; if (engine.lang >= 0) { engine.other(); publish() } }
            to?.let { leaping(it); handler.post(this); return }
            val back = x + y < 0; val n = abs(x + y); val lines = free || f.lines
            val room = if (free || selection > 0) n else (if (back) ic?.getTextBeforeCursor(n + 24, 0) else ic?.getTextAfterCursor(n + 24, 0))?.let { minOf(n, clusters(it.toString())) } ?: n
            val now = SystemClock.uptimeMillis(); if (now - steppedAt > 500 || slides || y != 0 || selection > 0) stepped = 0; steppedAt = now; if (!slides && y == 0 && selection == 0) stepped += if (back) -room else room; rising = back
            if (room > 0 && y != 0 && !free && selection == 0 && !gecko(f)) { climb(f, back); out.roamed() }
            else if (room > 0) { val code = if (y == 0) (if (back) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) else if (lines) (if (back) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN) else if (back) KeyEvent.KEYCODE_MOVE_HOME else KeyEvent.KEYCODE_MOVE_END
                // With a selection the first key only goes to its end, and what comes after that is not known yet.
                repeat(if (selection > 0 && !free) 1 else room) { key(code) }; selection = 0; cursor = -1; askedAt = SystemClock.uptimeMillis(); out.roamed() }
            // Some editors are a field for every paragraph. A single step goes on to the next one, as with an arrow key, but a finger that slides stays.
            else if (y != 0 && !slides && f.lines && f.info.imeOptions and (if (back) EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS else EditorInfo.IME_FLAG_NAVIGATE_NEXT) != 0) { key(if (back) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN); askedAt = SystemClock.uptimeMillis(); rising = false; out.roamed() }
            handler.post(this)
        }
    }
    private fun clusters(s: String): Int { val b = BreakIterator.getCharacterInstance(); b.setText(s); var n = 0; while (b.next() != BreakIterator.DONE) n++; return n }
    /** Selects the sentence the cursor is in. */
    fun sentence(done: (Boolean) -> Unit) = handler.post {
        val c = ic; if (c == null || tr != null) { done(false); return@post }; settle(); if (engine.lang >= 0) publish()
        val b = c.getTextBeforeCursor(REACH, 0)?.toString() ?: ""; val s = c.getSelectedText(0)?.toString() ?: ""; val a = c.getTextAfterCursor(REACH, 0)?.toString() ?: ""
        val r = sentenceAt(b + s + a, b.length); val at = c.getExtractedText(ExtractedTextRequest(), 0)?.takeIf { it.selectionStart >= 0 }?.let { it.startOffset + minOf(it.selectionStart, it.selectionEnd) } ?: if (cursor >= 0) cursor - selection else -1
        if (r == null || at < 0) { done(false); return@post }
        val from = at - b.length + r.first; val to = at - b.length + r.last + 1; done(c.setSelection(from, to)); cursor = -1; selection = to - from
    }

    fun selectionChanged(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) = handler.post {
        if (field == null || dragFrom >= 0) return@post
        span = minOf(ns, ne) to maxOf(ns, ne); regard()
        if (roaming) { cursor = ne; selection = abs(ne - ns); if (sailing) out.roamed(); if (askedAt != 0L) { askedAt = 0L; handler.removeCallbacks(walk); walk.run() }; return@post }
        val was = cursor; val ours = ns == ne && (ne == was || shown.isNotEmpty() && ce >= 0 && ne == ce)
        // Reports about our own earlier edits arrive late; they lie between the old position and ours.
        val late = was >= 0 && ns == ne && os == oe && (ne - oe).toLong() * (was - ne) > 0
        if (ours || late) { if (was < 0) cursor = ne; return@post }
        cursor = ne; selection = abs(ne - ns); if (was < 0 && shown.isEmpty()) { tail = null; return@post }
        out.cursorMoved(); log?.add("moved"); fix = null; autoSpace = false
        if (tr == null) { if (shown.isNotEmpty() || engine.composing) { if (shown.isNotEmpty()) leave() else ic?.finishComposingText(); shown = ""; start = -1; hl = -1 }; engine.reset(); wordContext(); publish(); caps() }
    }

    // ---------------------------------------------------------------- what is selected

    private var span = 0 to 0; private var regarded = false; /** What [cased] and [turned] began with, and what they made of it. */ private var origin = ""; private var made = ""
    private fun regard() { if (!regarded && span.first == span.second) return; handler.removeCallbacks(regards); handler.postDelayed(regards, 100) }
    /** A handle being dragged reports every step, and what we change ourselves comes in several: only what stays is looked at. */
    private val regards = Runnable {
        val (a, b) = span; val s = if (a < 0 || a == b || b - a > MOST || tr != null || dragFrom >= 0 || shown.isNotEmpty() || !tracks()) null else ic?.getSelectedText(0)?.toString()?.takeIf { it.isNotBlank() }
        if (s != null || regarded) out.chosen(s?.let { Chosen(it, a, b) }); regarded = s != null
    }
    /** Puts [by] in the place of [c], with the part of it selected that lies [inside] both ends. False if something else is selected by now. */
    private fun replace(c: Chosen, by: String, inside: Int = 0): Boolean {
        val e = ic ?: return false; if (tr != null || span != c.from to c.to || e.getSelectedText(0)?.toString() != c.text) return false; val end = c.from + by.length
        settle(); tail = null; e.beginBatchEdit(); e.commitText(by, 1); e.setSelection(c.from + inside, end - inside); e.endBatchEdit(); note(c.text, by, end); span = c.from + inside to end - inside; cursor = end - inside; selection = by.length - inside * 2; engine.other(); regarded = true; regard(); if (by.length > inside * 2) out.chosen(Chosen(by.substring(inside, by.length - inside), span.first, span.second)); return true
    }
    /** Puts [text] in the place of what is selected, and says whether that worked. */
    fun replace(c: Chosen, text: String, done: (Boolean) -> Unit) = handler.post { val ok = field != null && replace(c, text); if (ok) out.undoable(); done(ok) }
    /** Between capitals and small letters, and in the end back to how it was. */
    fun cased(c: Chosen) = handler.post { if (c.text != made) origin = c.text; val s = Chosen.cased(origin, c.text); if (replace(c, s)) { made = s; out.undoable() } }
    /** Between traditional and simplified characters. The way back leads to what was there, whatever the tables say. */
    fun turned(c: Chosen) = handler.post { val back = c.text == made; val s = if (back) origin else c.turned?.text ?: return@post; if (replace(c, s)) { origin = c.text; made = s; out.undoable() } }
    /** A mark of Markdown: around what is selected, or in front of its lines, or where the cursor is. */
    fun mark(m: String) = handler.post {
        if (field == null) return@post; val e = ic; val line = m.endsWith(" ") || m == "#"; val sel = if (tr != null) "" else e?.getSelectedText(0)?.toString() ?: ""
        if (sel.isNotEmpty() && tracks()) { settle(); val c = Chosen(sel, cursor - selection, cursor)
            if (span != c.from to c.to) span = c.from to c.to
            if (line) { val p = m.trim() + " "; val l = sel.split('\n'); if (replace(c, l.joinToString("\n") { if (it.isBlank()) it else if (m == "#" && it.startsWith("#")) "#$it" else p + it })) out.undoable() }
            else if (m == Apps.LINK) { val url = URL.matches(sel.trim()); if (replace(c, if (url) "[](" + sel.trim() + ")" else "[$sel]()")) { val at = if (url) c.from + 1 else c.from + sel.length + 3; ic?.setSelection(at, at); cursor = at; selection = 0; span = at to at; out.chosen(null); regarded = false; out.undoable() } }
            else wrap(c, m + m)
            return@post }
        if (shown.isNotEmpty() || engine.composing) settle(); val b = before(8); val here = b.substringAfterLast('\n')
        when {
            m == "#" -> if (tr == null && here.isNotEmpty() && here.trimEnd(' ').let { h -> h.isNotEmpty() && h.length < 6 && h.all { it == '#' } } && here.endsWith(" ")) { e?.deleteSurroundingText(1, 0); if (cursor > 0) cursor--; other("# ") } else other(if (here.isEmpty()) "# " else "#")
            line -> other(m)
            // Right before the second half: over it.
            m != Apps.LINK && tr == null && e?.getTextAfterCursor(m.length, 0)?.toString() == m -> { val at = cursor + m.length; if (cursor >= 0 && tracks()) { e.setSelection(at, at); cursor = at } else other(m) }
            else -> { val s = if (m == Apps.LINK) m else m + m; other(s); val back = if (m == Apps.LINK) 3 else m.length; if (tr == null) { if (cursor >= 0 && tracks()) { val at = cursor - back; ic?.setSelection(at, at); cursor = at } else repeat(back) { key(KeyEvent.KEYCODE_DPAD_LEFT) } } }
        }
    }
    /** Puts the two halves of [pair] around it, or takes them away if they are there. */
    fun wrap(c: Chosen, pair: String) = handler.post {
        val e = ic ?: return@post; val h = pair.length / 2; val a = pair.take(h); val b = pair.drop(h)
        if (c.text.length > h * 2 && c.text.startsWith(a) && c.text.endsWith(b)) { if (replace(c, c.text.drop(h).dropLast(h))) out.undoable(); return@post }
        if (span == c.from to c.to && e.getSelectedText(0)?.toString() == c.text && e.getTextBeforeCursor(h, 0)?.toString() == a && e.getTextAfterCursor(h, 0)?.toString() == b) { val all = Chosen(a + c.text + b, c.from - h, c.to + h); e.setSelection(all.from, all.to); span = all.from to all.to; if (replace(all, c.text)) out.undoable(); return@post }
        if (replace(c, a + c.text + b, h)) out.undoable()
    }

    // ---------------------------------------------------------------- gliding

    /** Partial strokes are dropped while one is still being decoded; the final one never is. */
    fun glide(path: FloatArray, n: Int, done: Boolean, caps: Boolean, /** When each point was reached, in ms from the first. */ times: IntArray? = null, /** How the user slides. */ lean: FloatArray? = null) {
        if (!done && !gliding.compareAndSet(false, true)) return
        handler.post {
            if (!done) gliding.set(false)
            val f = field ?: return@post; if (!f.compose && tr == null) return@post; byHand()
            if (!stroke) { stroke = true; lift = false; fix = null; if (hl >= 0) takeHighlighted()
                if (engine.lang == Lang.EN) batch { val next = !address && (engine.composing || !autoSpace && before(1).let { it.isNotEmpty() && (it[0].isLetterOrDigit() || it[0] in ",.!?;:)") }); if (engine.composing) finishWord(); if (next) commit(" "); autoSpace = false
                    lift = next && tr == null && f.words && Prefs.autocap } }
            val t0 = System.nanoTime(); val up = caps || lift; lean?.let(engine::habit); val ok = engine.glide(path, times, n, up); if (done) log?.glide(path, n, times, up, ok, (System.nanoTime() - t0) / 1000); if (done) { engine.endStroke(); stroke = false }
            if (ok || done) flush()
        }
    }

    // ---------------------------------------------------------------- translation and clips

    fun translate(on: Boolean) = handler.post {
        if (on == (tr != null)) return@post; byHand(); settle()
        if (on) tr = Outgoing(ctx, handler, { engine.lang }, object : Outgoing.Sink {
            override fun live(s: String) { if (s != liveShown) compose0(s) }
            override fun final(s: String) { dropEdits(); ic?.commitText(s, 1); if (cursor >= 0) cursor = (if (liveShown.isNotEmpty() && liveStart >= 0) liveStart else cursor) + s.length; liveShown = ""; liveStart = -1 }
            override fun state(text: String, at: Int, st: Outgoing.State, msg: String, from: String) = out.outgoing(text, at, st, msg, from)
        }) else { tr?.close(); tr = null; if (liveShown.isNotEmpty()) ic?.finishComposingText(); liveShown = ""; liveStart = -1 }
        lost = ""; tail = null; engine.reset(); publish(); caps(); regard()
    }
    private var liveShown = ""; private var liveStart = -1
    private fun compose0(s: String) { if (liveShown.isEmpty()) liveStart = cursor; ic?.setComposingText(s, 1); if (liveStart >= 0) cursor = liveStart + s.length; liveShown = s }
    fun retranslate() = handler.post { tr?.redo() }

    private fun put(s: String) { val t = tr; if (t != null) t.commit(s, true) else commit(s) }
    /** Codes are typed one character after another, see [CodeTyper]. */
    private var typer: CodeTyper? = null; private var typing = false; /** What it types is no secret. */ private var open = false
    /** Somebody else is at the keys. */
    private fun byHand() { if (!typing) typer?.hurry() }
    /** Nothing in this field is written down any more. */
    private fun hush() { hushed = true; log?.flush(); log = null }
    /**
     * Types a code into the field, or into the boxes there are for it. [asked]: the user wants it here, and where a code belongs it takes the
     * place of whatever is there. Otherwise [f] has to be empty, and [done] hears whether the code is there now. Not every app takes what it
     * did not get from its own keys.
     */
    fun fill(f: Field, code: String, asked: Boolean, done: (Boolean) -> Unit = {}) = handler.post {
        val at = field ?: return@post; val c = at.ic ?: return@post
        if (asked) { if (tr != null) { pasted(code, true); return@post }; settle() } else if (at !== f || tr != null || shown.isNotEmpty() || !c.getSelectedText(0).isNullOrEmpty()) return@post
        val a = c.getTextBeforeCursor(LONG, 0); val b = c.getTextAfterCursor(LONG, 0)
        if (!asked && (a == null || b == null || a.isNotEmpty() || b.isNotEmpty())) return@post
        byHand(); hush()
        if (asked && (at.code || at.digits) && !(a.isNullOrEmpty() && b.isNullOrEmpty())) { c.deleteSurroundingText(a?.length ?: 0, b?.length ?: 0); dropEdits(); cursor = -1 }
        open = false; typer(code, at, asked, false) { there, _ -> done(there) }
    }
    private fun typer(s: String, at: Field, asked: Boolean, clip: Boolean, done: (there: Boolean, boxes: Boolean) -> Unit) {
        history.open()
        typer = CodeTyper(s, at, asked, clip, handler, object : CodeTyper.Editor {
            override fun text(): String? { val e = ic ?: return null; return (e.getTextBeforeCursor(LONG, 0) ?: return null).toString() + (e.getTextAfterCursor(LONG, 0) ?: "") }
            override fun type(s: String) { val l = log; log = null; typing = true; try { commit(s) } finally { typing = false; log = l }; engine.other() }
            override fun select(n: Int) { ic?.setSelection(0, n); selection = n; cursor = n }
            override val busy get() = tr != null || shown.isNotEmpty() || engine.composing
            override fun done(there: Boolean, boxes: Boolean) { typer = null; history.close(); if (field != null) { publish(); caps() }; done(there, boxes) }
        }).also { it.start() }
    }
    fun paste(text: String, secret: Boolean = false) = handler.post { val f = field ?: return@post; byHand(); if (!boxed(f, text, secret)) pasted(text, secret) }
    /** A number for an empty field that may be the first of several boxes is typed like a code. */
    private fun boxed(f: Field, text: String, secret: Boolean): Boolean {
        if (local || tr != null || !f.box || !CodeTyper.copied(text)) return false; settle(); val c = f.ic ?: return false
        if (c.getTextBeforeCursor(1, 0)?.length != 0 || c.getTextAfterCursor(1, 0)?.length != 0 || !c.getSelectedText(0).isNullOrEmpty()) return false
        mine = false; if (secret) hush() else log?.add("paste") { put("n", text.length) }; open = !secret
        // What went to other boxes cannot be taken back from the last one.
        typer(text, f, false, true) { _, boxes -> if (boxes) dropEdits() else if (!secret && tracks()) out.undoable() }; return true
    }
    private fun pasted(text: String, secret: Boolean) { settle(); if (tr != null) lost = ""; val l = log; log = null; put(text); mine = false; if (secret) { hushed = true; l?.flush() } else { log = l; l?.add("paste") { put("n", text.length) } }; engine.other(); publish(); caps(); if (!secret && tracks()) out.undoable() }
    private val geckos = ConcurrentHashMap<String, Boolean>()
    /** Whether a field belongs to Firefox or another browser with its engine, which brings services of its own along. */
    fun gecko(f: Field?): Boolean { val p = f?.info?.packageName ?: return false; return geckos.getOrPut(p) { runCatching { ctx.packageManager.getPackageInfo(p, PackageManager.GET_SERVICES).services?.any { it.name.startsWith("org.mozilla.gecko.") } == true }.getOrDefault(false) } }
    /** Firefox answers an input method's paste by typing the plain text. For Ctrl+V it really pastes, as its own menu does. */
    private fun systemPaste(): Boolean = if (gecko(field)) { key(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON); true } else ic?.performContextMenuAction(android.R.id.paste) == true
    /** The app's own paste of what is on the system clipboard, which says [text]. */
    fun pasteSystem(text: String) = handler.post { pasteHere(text) }
    /** What is on the clipboard of the system, if it is text and no secret, which would have no business with a translator or in the list of changes. */
    private fun clipped() = runCatching { ctx.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount == 1 && it.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") != true }?.getItemAt(0)?.text?.toString() }.getOrNull()?.takeIf { it.isNotEmpty() }
    private fun pasteHere(text: String) { byHand(); if (field?.let { boxed(it, text, false) } == true) return; settle(); val l = log; log = null; val gone = selected(); if (tr != null || !systemPaste()) put(text) else note(gone, text, if (cursor >= 0) cursor - selection + text.length else -1); tail = null; cursor = -1; selection = 0; log = l; l?.add("paste") { put("n", text.length) }; engine.other(); publish(); if (tracks()) out.undoable() }
    fun pasteImage(uri: android.net.Uri, mime: String, done: (Boolean) -> Unit) = handler.post {
        settle(); val f = field; val ok = f != null && (f.info.contentMimeTypes?.any { ClipDescription.compareMimeTypes(mime, it) } == true) && f.ic?.commitContent(InputContentInfo(uri, ClipDescription("image", arrayOf(mime)), null), InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null) == true
        done(ok || f != null && f.ic?.performContextMenuAction(android.R.id.paste) == true && f.info.contentMimeTypes?.isNotEmpty() == true); publish()
    }
    /** Everything learned so far is in its files when [done] runs. */
    fun saved(done: () -> Unit) = handler.post { Habits.save(); engine.save(); done() }
    /** Lets [f] exchange the files that the engine works with. */
    fun instead(f: () -> Unit, done: () -> Unit) = handler.post { val l = engine.lang; if (l >= 0) settle(); engine.close(); try { f() } finally { Habits.drop(); engine.open(); if (l >= 0) { use(l); engine.configure(mayLearn()); engine.reset(); publish() }; done() } }
    fun booksChanged() = handler.post { engine.booksChanged() }
    fun clearLearned(done: () -> Unit) = handler.post { engine.use(maxOf(0, engine.lang)); engine.clearLearned(); Habits.drop(); done() }
    fun textNearCursor(n: Int, done: (String) -> Unit) = handler.post { done(ic?.getSelectedText(0)?.toString()?.takeIf { it.isNotEmpty() } ?: "") }

    companion object {
        /** More than any code is long. */
        private const val LONG = 64
        /** How much has to go at once to be offered back, and how much may be selected to be offered anything for it. */
        private const val MOST = 20_000
        /** How long an app may take to tell where the cursor went, in ms, before the next key is sent anyway; and how far a sentence reaches. */
        private const val PATIENCE = 90L; /** The same until a key counts as one that does nothing. */ private const val SLOW = 200L; /** Until a page has come to rest: Android scrolls for 250 ms. */ private const val SCROLL = 450L; private const val REACH = 2000
        /** The sentence at [pos] without the space around it. Behind the last one on a line it is still that one. Null on an empty line. */
        internal fun sentenceAt(text: String, pos: Int): IntRange? {
            val from = text.lastIndexOf('\n', pos - 1) + 1; val to = text.indexOf('\n', pos).let { if (it < 0) text.length else it }; val line = text.substring(from, to); val end = line.trimEnd().length; if (end == 0) return null
            val p = minOf(pos - from, end - 1); val b = BreakIterator.getSentenceInstance(); b.setText(line); val s = if (b.isBoundary(p)) p else b.preceding(p); val e = b.following(p).let { if (it == BreakIterator.DONE) line.length else it }
            var l = maxOf(0, s); var r = e; while (l < r && line[l].isWhitespace()) l++; while (r > l && line[r - 1].isWhitespace()) r--; return if (l == r) null else from + l until from + r
        }
        private val MIXED = Regex("[A-Za-z][A-Za-z']{2,}"); private val NARROW = mapOf('。' to ".", '：' to ":")
        private fun han(cp: Int) = Character.isIdeographic(cp)
        private fun latin(c: Char) = c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z' || c in '\u00C0'..'\u024F' && c != '×' && c != '÷' || c in '\u0370'..'\u04FF'
        private fun ideograph(s: String) = s.isNotEmpty() && han(s.codePointBefore(s.length))
        /** Ends in a word or a number, 50% and C++ included. */
        private fun word(s: String) = s.isNotEmpty() && (latin(s.last()) || s.length > 1 && (s.last() in "%℃" && s[s.length - 2].isDigit() || s.last() == '#' && s[s.length - 2].let { it.isLetter() && latin(it) } || s.endsWith("++")))
        const val PAGE = 48; private const val LOOK = 500; private val URL = Regex("""(?i)([a-z][a-z0-9+.-]*://|www\.)\S+"""); private val WORD = Regex("[A-Za-z][A-Za-z']*$"); private val END = Regex("[.!?。！？\\n]\\s*$"); private val DOUBLE = Regex("[\\p{L}\\p{N})] $") }
}
