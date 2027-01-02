package dev.typemore.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.ui.KeyboardView
import dev.typemore.ime.ui.Stage
import dev.typemore.ime.ui.StripView
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/** The whole input method — service, views, real engine and dictionaries — against a real EditText. */
class Harness(type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, action: Int = EditorInfo.IME_ACTION_NONE, prefs: Prefs.() -> Unit = {}) {
    val app = RuntimeEnvironment.getApplication()
    var edit: EditText; val service: TypemoreService; val stage: Stage; val info = EditorInfo()
    val keys: KeyboardView get() = stage.keyboard
    val text get() = edit.text.toString()
    var ic: android.view.inputmethod.InputConnection

    init {
        Prefs.init(app); Prefs.sp.edit().clear().commit(); Prefs.prefs()
        edit = EditText(app).apply { inputType = type; imeOptions = action }; ic = connect(edit)
        service = Robolectric.buildService(TypemoreService::class.java).create().get(); stage = service.onCreateInputView() as Stage; if (Prefs.lang != Prefs.languages[0]) service.language(Prefs.lang)
        // Attach to a real window: View.post, layout passes and animations then behave as they do on a device.
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get(); a.setContentView(android.widget.FrameLayout(a).apply { addView(stage, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM)) }); settle(); start()
    }
    /** How a finger went on, as an app is told that lets the cursor float. */
    val drifts = java.util.concurrent.CopyOnWriteArrayList<Triple<Float, Float, Boolean>>()
    /** Key events the keyboard sent. The field is in no window, so the delete key is handed to it here, on the UI thread as in an app. */
    val sent = java.util.concurrent.CopyOnWriteArrayList<Int>()
    /** What the app does when asked to undo, and how it was asked: by its menu, or by Ctrl+Z, true with Shift. */
    enum class Answers { ALL, KEYS, NOTHING }
    var answers = Answers.ALL; val menus = java.util.concurrent.CopyOnWriteArrayList<Int>(); val chords = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
    /** Every way an app was asked to send: by an action, by "ctrl" or by "enter"; and what it does then, with nothing at all as long as this is null. */
    val asked = java.util.concurrent.CopyOnWriteArrayList<String>(); var onSend: ((String) -> Unit)? = null
    private fun ask(how: String) { asked += how; android.os.Handler(Looper.getMainLooper()).post { onSend?.invoke(how) } }
    private fun connect(e: EditText) = object : android.view.inputmethod.InputConnectionWrapper(e.onCreateInputConnection(info) ?: android.view.inputmethod.BaseInputConnection(e, true).also { info.inputType = e.inputType }, true) {
        override fun performContextMenuAction(id: Int): Boolean { if (id != android.R.id.undo && id != android.R.id.redo) return super.performContextMenuAction(id); menus += id; return answers != Answers.ALL || super.performContextMenuAction(id) }
        override fun setSelection(start: Int, end: Int): Boolean { if (!puts) return true; val r = super.setSelection(start, end); if (moves) android.os.Handler(Looper.getMainLooper()).post { tell(e) }; return r }
        override fun performEditorAction(action: Int): Boolean { ask("action $action"); return true }
        override fun performPrivateCommand(action: String?, data: android.os.Bundle?): Boolean { if (action == dev.typemore.ime.ime.Field.DRIFT && data != null) drifts += Triple(data.getFloat("x"), data.getFloat("y"), data.getBoolean("down")); return true }
        override fun sendKeyEvent(event: KeyEvent): Boolean { if (event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN) ask(if (event.isCtrlPressed) "ctrl" else "enter")
            if (event.keyCode == KeyEvent.KEYCODE_Z && event.isCtrlPressed) { if (event.action == KeyEvent.ACTION_DOWN) { chords += event.isShiftPressed; if (answers != Answers.NOTHING) android.os.Handler(Looper.getMainLooper()).post { e.onKeyShortcut(event.keyCode, event) } }; return true }
            if (event.action == KeyEvent.ACTION_DOWN) sent += event.keyCode; if (event.keyCode == KeyEvent.KEYCODE_DEL || moves && event.keyCode in MOVES) android.os.Handler(Looper.getMainLooper()).post { if (event.keyCode in MOVES && deaf(event.keyCode)) return@post; if (!(page ?: e).dispatchKeyEvent(event) && event.action == KeyEvent.ACTION_DOWN) lost += event.keyCode; if (moves) tell(e) }; return true }
    }
    /** What the field scrolls in, which gets the keys that the field has no use for. */
    var page: android.view.View? = null
    /** Keys the app does nothing with, asked when one gets there and not when it is sent, and whether it lets the cursor be put somewhere. */
    var deaf: (Int) -> Boolean = { false }; var puts = true
    /** Whether the field also gets the arrow keys, and tells where they led as an app does; and those it had no use for, which would take the focus away from it. */
    var moves = false; val lost = ArrayList<Int>(); private var toldS = -1; private var toldE = -1
    /** Gives the field a width, and with it lines to go up and down in. */
    fun page(text: String, at: Int, width: Int = 600) { moves = true; edit.layoutParams = android.view.ViewGroup.LayoutParams(width, -2); edit.setText(text); edit.setSelection(at); edit.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY), 0); edit.layout(0, 0, width, edit.measuredHeight); start(); toldS = at; toldE = at }
    private fun tell(e: EditText) { val s = e.selectionStart; val n = e.selectionEnd; if (s == toldS && n == toldE) return; service.onUpdateSelection(toldS, toldE, s, n, -1, -1); toldS = s; toldE = n }
    fun start(again: Boolean = false) { info.initialSelStart = edit.selectionStart; info.initialSelEnd = edit.selectionEnd; val f = android.inputmethodservice.InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }; f.set(service, ic); service.onStartInputView(info, again); settle() }
    /** Moves on to another field. */
    fun focus(e: EditText) { service.onFinishInputView(false); settle(); edit = e; ic = connect(e); start() }
    /** The same as a web page does it, which is one field for Android whatever has the focus on it. What still goes to the old one is lost. */
    fun refocus(e: EditText) { (ic as android.view.inputmethod.InputConnectionWrapper).setTarget(object : android.view.inputmethod.BaseInputConnection(edit, true) { override fun getTextBeforeCursor(n: Int, f: Int) = null; override fun getTextAfterCursor(n: Int, f: Int) = null; override fun commitText(t: CharSequence?, n: Int) = false }); edit = e; ic = connect(e); start(true) }
    /** The candidate at [x], without choosing it. */
    fun stripText(x: Float): String {
        val s = stage.strip; val i = StripView::class.java.getDeclaredMethod("candAt", Float::class.javaPrimitiveType).apply { isAccessible = true }.invoke(s, x) as Int
        return if (i < 0) "" else (StripView::class.java.getDeclaredField("snap").apply { isAccessible = true }.get(s) as dev.typemore.ime.ime.Snap).cands[i]
    }
    val ctl get() = TypemoreService::class.java.getDeclaredField("ctl").apply { isAccessible = true }.get(service) as dev.typemore.ime.ime.Controller
    /** Let the engine thread and the UI finish; [ms] of animation time pass. */
    fun settle(ms: Long = 0) {
        repeat(3) { val l = java.util.concurrent.CountDownLatch(1); ctl.handler.post { l.countDown() }; check(l.await(20, java.util.concurrent.TimeUnit.SECONDS)) { "engine thread stuck" }; shadowOf(Looper.getMainLooper()).idle() }
        if (ms > 0) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }
    fun cell(label: String): Cell = keys.geometry!!.cells.firstOrNull { it.key.text == label || it.key.label == label } ?: error("no key $label in ${keys.geometry!!.cells.map { it.key.text + it.key.label }}")
    fun code(c: Int): Cell = keys.geometry!!.cells.first { it.key.code == c }
    fun touch(action: Int, x: Float, y: Float) { val t = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, action, x, y, 0); keys.dispatchTouchEvent(e); e.recycle() }
    /** A point of a key on the screen, [dx] widths and [dy] heights from its middle, also when it is slanted. */
    fun at(c: Cell, dx: Float = 0f, dy: Float = 0f): Pair<Float, Float> { val a = Math.toRadians(c.rot.toDouble()); val s = kotlin.math.sin(a).toFloat(); val k = kotlin.math.cos(a).toFloat(); return c.x + dx * c.dw * k - dy * c.dh * s to c.y + dx * c.dw * s + dy * c.dh * k }
    fun tap(c: Cell, dx: Float = 0f, dy: Float = 0f) { val (x, y) = at(c, dx, dy); touch(MotionEvent.ACTION_DOWN, x, y); touch(MotionEvent.ACTION_UP, x, y) }
    fun type(s: String) { for (ch in s) { if (ch == ' ') tap(code(dev.typemore.ime.layout.K.SPACE)) else tap(cell(ch.toString())); settle(1) } }
    fun cands() = (service.javaClass.getDeclaredField("latest").apply { isAccessible = true }.get(service) as dev.typemore.ime.ime.Snap).cands.toList()
    fun swipe(points: List<Pair<Float, Float>>) { touch(MotionEvent.ACTION_DOWN, points[0].first, points[0].second); for (i in 1 until points.size) for (k in 1..6) { val a = points[i - 1]; val b = points[i]; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(8)); touch(MotionEvent.ACTION_MOVE, a.first + (b.first - a.first) * k / 6, a.second + (b.second - a.second) * k / 6) }; val e = points.last(); touch(MotionEvent.ACTION_UP, e.first, e.second); settle() }
    fun glide(w: String) = swipe(w.map { c -> at(cell(c.toString())) })
    fun flick(c: Cell, dx: Float, dy: Float) { swipe(listOf(at(c), at(c, dx, dy))) }
    fun stripDrag(from: Float, to: Float) { val s = stage.strip; val t = SystemClock.uptimeMillis(); val xs = listOf(from, from + (to - from) / 3, to, to); for ((i, x) in xs.withIndex()) { val e = MotionEvent.obtain(t, t + i * 60L, if (i == 0) MotionEvent.ACTION_DOWN else if (i == 3) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE, x, s.height / 2f, 0); s.dispatchTouchEvent(e); e.recycle() }; settle(5) }
    fun stripTap(x: Float) { val s = stage.strip; for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, s.height / 2f, 0); s.dispatchTouchEvent(e); e.recycle() }; settle(5) }
    /** Where [t] is in the strip, which is the first place it has there. */
    fun stripAt(t: String): Float = (0 until stage.strip.width step 4).map { it.toFloat() }.filter { stripText(it) == t }.let { if (it.isEmpty()) error("no $t in the strip") else it[it.size / 2] }
    fun stripHold(x: Float) { val s = stage.strip; fun at(a: Int) { val t = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, s.height / 2f, 0); s.dispatchTouchEvent(e); e.recycle() }; at(MotionEvent.ACTION_DOWN); settle(500); at(MotionEvent.ACTION_UP); settle(5) }
    fun shot(name: String, wait: Long = 600) {
        val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return
        settle(wait); val b = Bitmap.createBitmap(stage.width, stage.height, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(if (stage.theme.dark) 0xFF101114.toInt() else 0xFFF8F9FD.toInt())
        val p = android.graphics.Paint().apply { color = if (stage.theme.dark) -1 else 0xFF222222.toInt(); textSize = 40f; isAntiAlias = true }; c.drawText(text.ifEmpty { "（空）" }.replace("\n", "⏎"), 30f, 60f, p); stage.draw(c); File(dir).mkdirs(); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    fun close() { service.onFinishInputView(true); settle(); service.onDestroy() }
    private companion object { val MOVES = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END) }
}
