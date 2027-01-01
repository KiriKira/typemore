package dev.typemore.ime.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.R.string as S
import dev.typemore.ime.clip.Retouch
import dev.typemore.ime.str
import dev.typemore.ime.ui.dp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The picture that is being edited. One finger uses the [tool], two move the picture and make it larger. [changed] is told after every step. */
@SuppressLint("ViewConstructor")
class PictureBoard(ctx: Context, private val r: Retouch, private val changed: () -> Unit) : View(ctx) {
    enum class Tool { CROP, PEN, VEIL }
    var tool = Tool.CROP; set(v) { if (field != v) { val all = field == Tool.CROP || v == Tool.CROP; field = v; place(all) } }
    var color = 0xFFE53935.toInt(); /** In dp of the screen, so that it is finer on a picture made larger. */ var pen = 6f; var brush = 36f; var strength = 1.2f; /** Whether a rectangle is covered instead of what the finger goes over. */ var area = false
    /** Shows, while it is being changed, what a dot would look like. */
    var trying = false; set(v) { field = v; sample = null; invalidate() }

    private val view = Matrix(); private val back = Matrix(); private val pad = dp(20f); private var zoom = 1f; private var panX = 0f; private var panY = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val frame = RectF(); private val limit = RectF(); private val pt = FloatArray(2)
    init { contentDescription = str(S.clip_image); setLayerType(LAYER_TYPE_NONE, null) }

    /** What of the picture is to be seen: all of it while it is being cropped. */
    private val seen get() = if (tool == Tool.CROP) r.whole else r.now.crop
    /** The picture may have another shape now. With [anew] it is shown whole again. */
    fun place(anew: Boolean = true) {
        if (width == 0 || height == 0) return; if (anew) { zoom = 1f; panX = 0f; panY = 0f }; val s = seen; view.set(r.matrix(s)); val b = RectF(s); view.mapRect(b)
        val k = minOf((width - 2 * pad) / b.width(), (height - 2 * pad) / b.height(), dp(6f)) * zoom; val w = b.width() * k; val h = b.height() * k; panX = hold(panX, w, width); panY = hold(panY, h, height)
        view.postScale(k, k); view.postTranslate((width - w) / 2 + panX, (height - h) / 2 + panY); view.invert(back); limit.set(r.whole); view.mapRect(limit); invalidate()
    }
    /** So that the picture does not get lost: as far as its edge, and not at all where it fits. */
    private fun hold(pan: Float, size: Float, room: Int) = ((size + 2 * pad - room) / 2).coerceAtLeast(0f).let { pan.coerceIn(-it, it) }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { place(); systemGestureExclusionRects = listOf(Rect(0, 0, w, h)) }

    private var live: Retouch.Mark? = null; private var sample: Retouch.Mark? = null; /** What is about to be covered, on the screen. */ private var box: RectF? = null; /** What is about to be left of the picture. */ private var cut: Rect? = null
    private val scale get() = view.mapRadius(1f)
    override fun onDraw(c: Canvas) {
        c.drawColor(BACK); c.save(); c.concat(view); c.clipRect(seen); if (r.base.hasAlpha()) c.drawColor(-1); r.draw(c); live?.draw(c); c.restore()
        if (trying) { if (sample == null) { pt[0] = width / 2f; pt[1] = height / 2f; back.mapPoints(pt); sample = mark().apply { dot(path, pt[0], pt[1]) } }; c.save(); c.concat(view); sample!!.draw(c); c.restore(); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = -1; p.setShadowLayer(dp(2f), 0f, 0f, 0x99000000.toInt()); c.drawCircle(width / 2f, height / 2f, dp(if (tool == Tool.PEN) pen else brush) / 2 + dp(2f), p); p.clearShadowLayer() }
        box?.let { p.style = Paint.Style.FILL; p.color = 0x553F8CFF; c.drawRect(it, p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = -1; c.drawRect(it, p) }
        if (tool == Tool.CROP) { frame.set(cut ?: r.now.crop); view.mapRect(frame); p.style = Paint.Style.FILL; p.color = 0xA6000000.toInt(); val f = frame; val l = limit
            c.drawRect(l.left, l.top, l.right, f.top, p); c.drawRect(l.left, f.bottom, l.right, l.bottom, p); c.drawRect(l.left, f.top, f.left, f.bottom, p); c.drawRect(f.right, f.top, l.right, f.bottom, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); if (cut != null) { p.color = 0x80FFFFFF.toInt(); for (i in 1..2) { val x = f.left + f.width() * i / 3; val y = f.top + f.height() * i / 3; c.drawLine(x, f.top, x, f.bottom, p); c.drawLine(f.left, y, f.right, y, p) } }
            p.color = -1; c.drawRect(f, p); p.strokeWidth = dp(3.5f); val o = dp(1.5f); val n = minOf(dp(20f), f.width() / 3, f.height() / 3)
            for (x in 0..1) for (y in 0..1) { val a = if (x == 0) f.left - o else f.right + o; val b = if (y == 0) f.top - o else f.bottom + o; val dx = if (x == 0) n else -n; val dy = if (y == 0) n else -n; c.drawLine(a, b - Math.copySign(o, dy), a, b + dy, p); c.drawLine(a - Math.copySign(o, dx), b, a + dx, b, p) } }
    }

    private fun mark() = if (tool == Tool.PEN) r.pen(color, dp(pen) / scale) else r.brush(dp(brush) / scale, strength)
    /** A line has to go somewhere to be drawn. */
    private fun dot(q: Path, x: Float, y: Float) { q.moveTo(x, y); q.lineTo(x + .01f, y) }
    private var lastX = 0f; private var lastY = 0f; private var downX = 0f; private var downY = 0f; /** Which sides of the frame are held: 1 left, 2 top, 4 right, 8 bottom. */ private var grip = 0; private val from = RectF()
    private var apart = 0f; /** Nothing is drawn any more until all fingers are gone. */ private var pinched = false
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pinched = false; downX = e.x; downY = e.y; if (tool == Tool.CROP) grab(e.x, e.y) else if (tool == Tool.VEIL && area) box = RectF(e.x, e.y, e.x, e.y) else live = mark().apply { map(e.x, e.y); dot(path, pt[0], pt[1]); lastX = pt[0]; lastY = pt[1] } }
            MotionEvent.ACTION_POINTER_DOWN -> { drop(); pinched = true; span(e) }
            MotionEvent.ACTION_POINTER_UP -> span(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> if (pinched) pinch(e) else if (cut != null) pull(e.x - downX, e.y - downY) else if (box != null) box!!.set(minOf(downX, e.x), minOf(downY, e.y), maxOf(downX, e.x), maxOf(downY, e.y)) else live?.let { m -> for (i in 0 until e.historySize) line(m.path, e.getHistoricalX(i), e.getHistoricalY(i)); line(m.path, e.x, e.y) }
            MotionEvent.ACTION_UP -> { val b = box; val m = live; val t = cut; drop()
                if (t != null) { if (t != r.now.crop) { r.crop(t); changed() } } else if (m != null) { m.path.lineTo(lastX, lastY); r.add(m); changed() } else if (b != null && minOf(b.width(), b.height()) >= dp(6f)) { back.mapRect(b); if (b.intersect(RectF(r.now.crop))) { r.add(r.cover(b, strength)); changed() } } }
            MotionEvent.ACTION_CANCEL -> drop()
        }
        invalidate(); return true
    }
    private fun drop() { live = null; box = null; cut = null }
    private fun map(x: Float, y: Float) { pt[0] = x; pt[1] = y; back.mapPoints(pt) }
    /** Through the middles between the points that were touched, which makes a smooth line of them. */
    private fun line(q: Path, x: Float, y: Float) { map(x, y); q.quadTo(lastX, lastY, (lastX + pt[0]) / 2, (lastY + pt[1]) / 2); lastX = pt[0]; lastY = pt[1] }

    private fun grab(x: Float, y: Float) {
        from.set(r.now.crop); view.mapRect(from); val f = from; val near = dp(28f); grip = 0; if (x < f.left - near || x > f.right + near || y < f.top - near || y > f.bottom + near) return
        // Of two sides that are both near, the nearer one.
        val l = abs(x - f.left); val t = abs(y - f.top); val e = abs(x - f.right); val b = abs(y - f.bottom); if (minOf(l, e) < near) grip = grip or if (l <= e) 1 else 4; if (minOf(t, b) < near) grip = grip or if (t <= b) 2 else 8; if (grip == 0) grip = 15; cut = Rect(r.now.crop)
    }
    private fun pull(dx: Float, dy: Float) {
        val f = RectF(from); val l = limit; val sw = minOf(dp(36f), from.width()); val sh = minOf(dp(36f), from.height())
        if (grip == 15) f.offset(dx.coerceIn(l.left - f.left, maxOf(l.left - f.left, l.right - f.right)), dy.coerceIn(l.top - f.top, maxOf(l.top - f.top, l.bottom - f.bottom)))
        else { if (grip and 1 != 0) f.left = maxOf(l.left, minOf(f.left + dx, f.right - sw)); if (grip and 4 != 0) f.right = minOf(l.right, maxOf(f.right + dx, f.left + sw)); if (grip and 2 != 0) f.top = maxOf(l.top, minOf(f.top + dy, f.bottom - sh)); if (grip and 8 != 0) f.bottom = minOf(l.bottom, maxOf(f.bottom + dy, f.top + sh)) }
        back.mapRect(f); val w = r.whole; val a = f.left.roundToInt().coerceIn(0, w.right - 1); val b = f.top.roundToInt().coerceIn(0, w.bottom - 1); cut = Rect(a, b, f.right.roundToInt().coerceIn(a + 1, w.right), f.bottom.roundToInt().coerceIn(b + 1, w.bottom))
    }
    /** Where two fingers are, without the one that is leaving. */
    private fun span(e: MotionEvent, gone: Int = -1) { val i = (0 until e.pointerCount).filter { it != gone }; if (i.size < 2) { apart = 0f; return }; val (a, b) = i; apart = hypot(e.getX(a) - e.getX(b), e.getY(a) - e.getY(b)); lastX = (e.getX(a) + e.getX(b)) / 2; lastY = (e.getY(a) + e.getY(b)) / 2 }
    private fun pinch(e: MotionEvent) {
        if (e.pointerCount < 2 || apart <= 0f) return; val was = apart; val x = lastX; val y = lastY; span(e); val z = (zoom * apart / maxOf(1f, was)).coerceIn(1f, 16f); val k = z / zoom; zoom = z
        // What is between the fingers stays there.
        panX = lastX - width / 2f - (x - width / 2f - panX) * k; panY = lastY - height / 2f - (y - height / 2f - panY) * k; place(false)
    }
    private companion object { /** Behind light pictures and dark ones, whatever the keyboard looks like. */ const val BACK = 0xFF25262A.toInt() }
}
