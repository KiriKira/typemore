package dev.hayate.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import dev.hayate.ime.engine.Engine
import dev.hayate.ime.ime.HayateService
import dev.hayate.ime.layout.Cell
import dev.hayate.ime.ui.KeyboardView
import dev.hayate.ime.ui.Stage
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/** The whole input method — service, views, real engine and dictionaries — against a real EditText. */
class Harness(type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, action: Int = EditorInfo.IME_ACTION_NONE, prefs: Prefs.() -> Unit = {}) {
    val app = RuntimeEnvironment.getApplication()
    val edit: EditText; val service: HayateService; val stage: Stage; val info = EditorInfo()
    val keys: KeyboardView get() = stage.keyboard
    val text get() = edit.text.toString()
    private val ic: android.view.inputmethod.InputConnection

    init {
        Engine.testDicts = System.getProperty("hayate.dict"); Prefs.init(app); Prefs.sp.edit().clear().commit(); Prefs.prefs()
        edit = EditText(app).apply { inputType = type; imeOptions = action }; ic = edit.onCreateInputConnection(info)!!
        service = Robolectric.buildService(HayateService::class.java).create().get(); stage = service.onCreateInputView() as Stage
        val m = app.resources.displayMetrics; relayout(m.widthPixels, m.heightPixels); start()
    }
    fun relayout(w: Int, h: Int) { stage.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST)); stage.layout(0, 0, stage.measuredWidth, stage.measuredHeight) }
    fun start() { info.initialSelStart = edit.selectionStart; info.initialSelEnd = edit.selectionEnd; val f = android.inputmethodservice.InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }; f.set(service, ic); service.onStartInputView(info, false); settle() }
    /** Let the engine thread and the UI finish; [ms] of animation time pass. */
    fun settle(ms: Long = 0) {
        val ctl = HayateService::class.java.getDeclaredField("ctl").apply { isAccessible = true }.get(service) as dev.hayate.ime.ime.Controller
        repeat(3) { val l = java.util.concurrent.CountDownLatch(1); ctl.handler.post { l.countDown() }; check(l.await(20, java.util.concurrent.TimeUnit.SECONDS)) { "engine thread stuck" }; shadowOf(Looper.getMainLooper()).idle() }
        if (ms > 0) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); if (stage.isLayoutRequested) relayout(stage.width, app.resources.displayMetrics.heightPixels)
    }
    fun cell(label: String): Cell = keys.geometry!!.cells.firstOrNull { it.key.text == label || it.key.label == label } ?: error("no key $label in ${keys.geometry!!.cells.map { it.key.text + it.key.label }}")
    fun code(c: Int): Cell = keys.geometry!!.cells.first { it.key.code == c }
    fun touch(action: Int, x: Float, y: Float) { val t = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, action, x, y, 0); keys.dispatchTouchEvent(e); e.recycle() }
    fun tap(c: Cell, dx: Float = 0f, dy: Float = 0f) { touch(MotionEvent.ACTION_DOWN, c.cx + dx * c.w, c.cy + dy * c.h); touch(MotionEvent.ACTION_UP, c.cx + dx * c.w, c.cy + dy * c.h) }
    fun type(s: String) { for (ch in s) { if (ch == ' ') tap(code(dev.hayate.ime.layout.K.SPACE)) else tap(cell(ch.toString())); settle(1) } }
    fun swipe(points: List<Pair<Float, Float>>) { touch(MotionEvent.ACTION_DOWN, points[0].first, points[0].second); for (i in 1 until points.size) for (k in 1..6) { val a = points[i - 1]; val b = points[i]; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(8)); touch(MotionEvent.ACTION_MOVE, a.first + (b.first - a.first) * k / 6, a.second + (b.second - a.second) * k / 6) }; val e = points.last(); touch(MotionEvent.ACTION_UP, e.first, e.second); settle() }
    fun glide(w: String) = swipe(w.map { c -> cell(c.toString()).let { it.cx to it.cy } })
    fun flick(c: Cell, dx: Float, dy: Float) { swipe(listOf(c.cx to c.cy, c.cx + dx * c.w to c.cy + dy * c.h)) }
    fun stripTap(x: Float) { val s = stage.strip; for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { val t = SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, a, x, s.height / 2f, 0); s.dispatchTouchEvent(e); e.recycle() }; settle(5) }
    fun shot(name: String) {
        val dir = System.getProperty("hayate.shots").orEmpty(); if (dir.isEmpty()) return
        settle(600); val b = Bitmap.createBitmap(stage.width, stage.height, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(if (stage.theme.dark) 0xFF101114.toInt() else 0xFFF8F9FD.toInt())
        val p = android.graphics.Paint().apply { color = if (stage.theme.dark) -1 else 0xFF222222.toInt(); textSize = 40f; isAntiAlias = true }; c.drawText(text.ifEmpty { "（空）" }.replace("\n", "⏎"), 30f, 60f, p); stage.draw(c); File(dir).mkdirs(); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    fun close() { service.onFinishInputView(true); settle(); service.onDestroy() }
}
