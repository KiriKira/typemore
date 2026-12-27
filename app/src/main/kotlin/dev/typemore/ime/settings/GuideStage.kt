package dev.typemore.ime.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.FrameLayout
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.layout.Bend
import dev.typemore.ime.layout.Cell
import dev.typemore.ime.str
import dev.typemore.ime.ui.Girls
import dev.typemore.ime.ui.Icons
import dev.typemore.ime.ui.Mascot
import dev.typemore.ime.ui.PadGuest
import dev.typemore.ime.ui.PadMascot
import dev.typemore.ime.ui.Spring
import dev.typemore.ime.ui.Stage
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.Ticker
import dev.typemore.ime.ui.baseline
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.ellipsize
import dev.typemore.ime.ui.fit
import dev.typemore.ime.ui.medium
import dev.typemore.ime.ui.textPaint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The picture above each step of the wizard: a phone with the real keyboard on it that shows what the step is about, over and over, and 文乃 beside it, who
 * watches. The phone stays while the steps change, only what happens on it is another scene. A scene is drawn from the time since it began and nothing
 * else, so that it can start anywhere; the few things that take their own time are told by [at].
 */
@SuppressLint("ViewConstructor")
class GuideStage(ctx: Context, private val theme: Theme, private val on: Posture) : FrameLayout(ctx), Ticker.Anim {
    /** [length] in seconds, and a moment that says it all where animations are switched off. */
    enum class Scene(val length: Float, val still: Float) { WORDS(3.6f, 1.9f), FORM(7.4f, 1.6f), CODE(5.6f, 3.4f), SHOT(6.2f, 2.6f), TRANSLATE(6f, 3.6f), UNFOLD(4.4f, 1.15f), FOLD(4.4f, 1.6f), PAD(8.6f, 2.8f), BETWEEN(8f, 5f), TWIN(6f, 1.4f), ENABLE(4f, 2.2f), PICK(4f, 2.2f), DONE(8f, 4f) }
    var scene = Scene.WORDS; private set
    /** Since the scene began, and how often it was over. */
    var t = 0f; private set
    private var before = 0f; private var round = 0
    private val still = !ValueAnimator.areAnimatorsEnabled()

    private val board = GuideBoard(ctx, theme, on); private val w = board.w; private val h get() = board.h
    /** The other screen of the phone, for folding it. */
    private val other by lazy { val p = if (on.inner) Posture.OUTER_PORT else Posture.INNER_PORT; GuideBoard(context, theme, p).also { it.set(Prefs.languages[0], Prefs.mode(p), Bend.NONE, false) } }
    private var mode = Prefs.mode(on); private var bend = Bend.NONE

    private val girl = Mascot(ctx, theme); private var friend: Mascot? = null
    /** She lives on the touchpad and is only there with it. */
    private var swimmer: PadMascot? = null

    init { setWillNotDraw(false); clipChildren = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS; addView(girl); board.set(Prefs.languages[0], mode, bend, false) }

    // ------------------------------------------------------------------------------------------ what it is told

    fun play(s: Scene) {
        if (s == scene && t > 0f) return; scene = s; t = if (still) s.still else 0f; before = t; round = 0; tilt.snap(0f)
        board.set(Prefs.languages[0], mode, bend, !still)
        swimmer?.let { removeView(it) }; swimmer = null; if (s == Scene.PAD) { swimmer = PadMascot(context, theme).also { it.alpha = 0f; addView(it) }; pool = RectF() }
        girl.animate().alpha(if (s == Scene.PAD || s == Scene.UNFOLD || s == Scene.FOLD) 0f else 1f).setDuration(220).start()
        friend?.let { removeView(it) }; friend = null; if (s == Scene.DONE) friend = Mascot(context, theme, Girls.entries.first { it != Girls.now }).also { addView(it) }
        aim(); stand(); invalidate()
    }
    /** The form that was chosen for the keyboard on this screen. */
    fun form(mode: Int, bend: Bend) { this.mode = mode; this.bend = bend; board.set(board.lang, mode, bend, !still); if (!still) { t = 0f; before = 0f; round = 0; tilt.snap(0f) }; invalidate() }
    /** The languages, or the input scheme, are others now. */
    fun again() { round = 0; t = if (still) scene.still else 0f; before = t; board.set(Prefs.languages[0], mode, bend, !still); invalidate() }
    /** Something was switched on. */
    fun cheer() { girl.jump() }
    /** How far the phone is really open, 0 to 1; until it moves, it folds by itself. */
    fun hinge(v: Float) { if (first < 0f) first = v; if (live || abs(v - first) > .06f) { if (!live) { live = true; hand.snap(first) }; hand.to(v) } }
    private var first = -1f; private var live = false; private val hand = Spring(260f, 1f) { invalidate() }

    // ------------------------------------------------------------------------------------------ time

    private var running = false
    override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); running = visible; if (visible && !still) Ticker.start(this) else Ticker.stop(this) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); Ticker.stop(this); Ticker.stop(size) }
    override fun tick(dt: Float): Boolean { if (!running) return false; board.step(dt); before = t; t += dt; if (t >= scene.length) { t -= scene.length; before = -1f; round++; begin() }; moments(); invalidate(); return true }
    private fun at(s: Float) = before < s && t >= s
    /** The next round of a scene may be about something else. */
    private fun begin() { if (scene == Scene.WORDS) board.set(language(), mode, bend, true) }
    private fun language() = Prefs.languages.let { it[round % it.size] }
    /** What does not follow from the time alone: throwing the phone, and the two figures, who have a life of their own. */
    private fun moments() {
        when (scene) {
            Scene.FORM -> if (mode == Mode.LEFT || mode == Mode.RIGHT) { val away = if (mode == Mode.LEFT) Mode.RIGHT else Mode.LEFT; if (at(3.7f)) flick(away); if (at(5.6f)) flick(mode) }
            Scene.PAD -> swimmer?.let { s -> if (at(1.9f)) s.swim(1f, 0f, .8f); if (at(3.4f)) s.swim(0f, 1f, .6f); if (at(4.4f)) s.rest(); if (at(5.7f)) s.sentence() }
            Scene.DONE -> { if (at(1.2f) || at(5.2f)) girl.jump(); if (at(1.5f) || at(5.5f)) friend?.jump() }
            else -> {}
        }
    }
    private val tilt = Spring(230f, .42f, .05f) { invalidate() }
    private fun flick(to: Int) { tilt.v = if (to == Mode.RIGHT) 260f else -260f; tilt.to(0f); board.set(board.lang, to, bend, true) }

    /** From 0 to 1 while the time goes from [a] to [b]. */
    private fun p(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    private fun soft(x: Float) = x * x * (3 - 2 * x)
    private fun out(x: Float) = 1 - (1 - x) * (1 - x) * (1 - x)
    /** Goes a little too far and comes back. */
    private fun over(x: Float): Float { val y = x - 1; return 1 + 2.4f * y * y * y + 1.4f * y * y }
    /** There between [a] and [b], with a short way in and out. */
    private fun during(a: Float, b: Float, edge: Float = .22f) = minOf(p(a, a + edge), 1 - p(b - edge, b))

    // ------------------------------------------------------------------------------------------ where the phone is

    /** Its scale, its middle, its lower edge and the height of its screen. */
    private var place = FloatArray(4); private var from = FloatArray(4); private var to = FloatArray(4)
    /** The phone moves to where there is room for it when the text below needs more or less. */
    private val size = Spring(240f, .9f, .001f) { v -> for (i in 0..3) place[i] = from[i] + (to[i] - from[i]) * v; stand(); invalidate() }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); aim() }
    private fun aim() {
        if (width == 0 || height == 0) return; val folding = scene == Scene.UNFOLD || scene == Scene.FOLD; val floor = height - dp(14f); val beside = dp(if (folding || scene == Scene.PAD) 20f else 62f)
        val wide = if (folding) 780f else w; // The half that comes closer while folding is taller than the rest.
        val s = minOf((width - beside * 2) / dp(wide + EDGE * 2), (floor - dp(12f)) / dp((GuideBoard.LOW + EDGE * 2) * if (folding) 1.18f else 1f), 1.05f).coerceAtLeast(.1f); val room = (floor - dp(12f)) / dp(s); val high = ((if (folding) room / 1.18f else room) - EDGE * 2).coerceIn(GuideBoard.LOW, GuideBoard.HIGH)
        val new = floatArrayOf(s, width / 2f, floor - dp(room - EDGE * 2 - high).coerceAtLeast(0f) * s / 2, high); if (new.contentEquals(to)) return
        val fresh = place[0] == 0f || still; from = place.copyOf(); to = new; if (fresh) size.snap(1f) else { size.snap(0f); size.to(1f) }
    }
    private fun stand() { val s = place[0]; if (s == 0f) return; if (body.isEmpty || board.h != place[3]) { board.h = place[3]; body.rewind(); body.addRoundRect(0f, 0f, dp(w), dp(h), dp(ROUND), dp(ROUND), Path.Direction.CW) }; val half = dp(w / 2 + EDGE) * s; val tall = minOf(dp(84f), height * .3f)
        girl.stand((place[1] + half + dp(36f)).coerceAtMost(width - dp(30f)), place[2] - dp(SEAT), tall); friend?.stand((place[1] - half - dp(36f)).coerceAtLeast(dp(30f)), place[2] - dp(SEAT), tall); pad() }
    /** From the phone's screen, in dp, to this view. */
    private fun vx(x: Float) = place[1] + dp(x - w / 2) * place[0]
    private fun vy(y: Float) = place[2] + dp(y - h - EDGE) * place[0]

    // ------------------------------------------------------------------------------------------ drawing

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = textPaint(dp(20f), align = Paint.Align.LEFT); private val mid = textPaint(dp(20f)); private val long = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val body = Path()
    private val shell = if (theme.dark) 0xFF4A4C55.toInt() else 0xFF2B2D36.toInt()
    /** What an app looks like from afar. */ private val page = Theme.mix(theme.card, theme.bg, .12f); private val faint = Theme.mix(page, theme.text, .09f)
    private fun dim(c: Int, a: Float) = Color.argb((Color.alpha(c) * a.coerceIn(0f, 1f)).toInt(), Color.red(c), Color.green(c), Color.blue(c))
    private fun box(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, color: Int, a: Float = 1f) { fill.color = dim(color, a); c.drawRoundRect(dp(l), dp(t), dp(r), dp(b), dp(round), dp(round), fill) }
    private fun icon(c: Canvas, id: Int, color: Int, x: Float, y: Float, s: Float) = Icons.draw(c, context, id, color, dp(x), dp(y), dp(s))
    private fun words(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = theme.text, a: Float = 1f) { text.textSize = dp(size); text.color = dim(color, a); c.drawText(s, dp(x), text.baseline(dp(y)), text) }
    private fun centred(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = theme.text, a: Float = 1f, most: Float = 1000f) { mid.textSize = dp(size); mid.color = dim(color, a); c.drawText(mid.fit(s, dp(most)), dp(x), mid.baseline(dp(y)), mid) }
    private fun wide(s: String, size: Float): Float { text.textSize = dp(size); return text.measureText(s) / dp(1f) }

    override fun onDraw(c: Canvas) {
        val s = place[0]; if (s == 0f) return; seat(c, girl); friend?.let { seat(c, it) }
        if (scene == Scene.UNFOLD || scene == Scene.FOLD) { fold(c, s); return }
        c.save(); c.translate(place[1], place[2]); c.scale(s, s); if (tilt.x != 0f) c.rotate(tilt.x, 0f, dp(60f)); c.translate(-dp(w / 2), -dp(h + EDGE)); shell(c)
        c.save(); c.clipPath(body); c.drawColor(page); point.a = 0f; second.a = 0f
        when (scene) { Scene.WORDS -> words(c); Scene.FORM -> form(c); Scene.CODE -> code(c); Scene.SHOT -> shot(c); Scene.TRANSLATE -> translate(c); Scene.PAD -> cursor(c); Scene.BETWEEN -> between(c); Scene.TWIN -> twin(c); Scene.ENABLE -> enable(c, false); Scene.PICK -> enable(c, true); else -> done(c) }
        c.restore(); c.restore()
    }
    /** A key for her to sit on. */
    private fun seat(c: Canvas, m: Mascot) { if (m.alpha <= 0f) return; val x = m.centre; val y = m.standsOn; val r = dp(5f); fill.color = dim(Theme.mix(theme.key, theme.text, .16f), m.alpha); c.drawRoundRect(x - dp(25f), y, x + dp(25f), y + dp(SEAT), r, r, fill); fill.color = dim(theme.key, m.alpha); c.drawRoundRect(x - dp(25f), y, x + dp(25f), y + dp(SEAT - 2f), r, r, fill) }
    private fun shell(c: Canvas) { val e = dp(EDGE); fill.color = shell; c.drawRoundRect(-e, -e, dp(w) + e, dp(h) + e, dp(ROUND) + e, dp(ROUND) + e, fill) }

    /** Fingers come last, above the figure on the touchpad too. */
    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c); val s = place[0]; if (s == 0f || point.a <= 0f && second.a <= 0f) return
        c.save(); c.translate(place[1], place[2]); c.scale(s, s); if (tilt.x != 0f) c.rotate(tilt.x, 0f, dp(60f)); c.translate(-dp(w / 2), -dp(h + EDGE)); finger(c, point); finger(c, second); c.restore()
        if (point.a > .5f && abs(t - looked) > .08f) { looked = t; girl.look(vx(point.x), vy(point.y), point.down > .5f); friend?.look(vx(point.x), vy(point.y), point.down > .5f) }
    }
    private var looked = 0f
    /** In dp on the screen; [a] how visible, [down] how far down. */
    private class Finger { var x = 0f; var y = 0f; var a = 0f; var down = 0f }
    private val point = Finger(); private val second = Finger()
    private fun finger(c: Canvas, f: Finger) { if (f.a <= 0f) return; val r = dp(23f - 4f * f.down); val x = dp(f.x); val y = dp(f.y); fill.color = dim(theme.link, f.a * (.2f + .22f * f.down)); c.drawCircle(x, y, r, fill); ring.strokeWidth = dp(2.4f); ring.color = dim(theme.link, f.a * .85f); c.drawCircle(x, y, r, ring) }
    private fun Finger.go(x0: Float, y0: Float, x1: Float, y1: Float, p: Float) { val q = soft(p); x = x0 + (x1 - x0) * q; y = y0 + (y1 - y0) * q }
    /** A tap at [s]: down shortly before, up shortly after. */
    private fun tap(s: Float) = minOf(p(s - .09f, s), 1 - p(s + .07f, s + .2f))

    // ------------------------------------------------------------------------------------------ parts of the screen

    private val strip get() = board.top - Stage.STRIP
    private fun keyboard(c: Canvas, a: Float = 1f) { val y = strip; fill.color = theme.bg; c.drawRect(0f, dp(y), dp(w), dp(h), fill); board.draw(c, a) }
    /** The candidate strip, over both halves if there are two. [hit]: how much the first is being tapped. */
    private fun candidates(c: Canvas, l: List<String>, a: Float, hit: Float = 0f) {
        if (l.isEmpty() || a <= 0f) return; val y = strip + Stage.STRIP / 2; val areas = board.halves; var i = 0
        for ((k, f) in areas.withIndex()) { var x = f.first + 4f; val last = if (k == areas.size - 1) l.size else (l.size + 1) / 2
            while (i < last) { val m = wide(l[i], 20f) + 28f; if (x + m > f.second) { if (k < areas.size - 1) i = last; break }; if (i == 0) box(c, x, y - 18f, x + m, y + 18f, 10f, Theme.mix(theme.chip, theme.text, .16f * hit), a); words(c, l[i], x + 14f, y, 20f, theme.text, a); x += m; i++ } }
    }
    private fun tools(c: Canvas, a: Float) {
        if (a <= 0f) return; val y = strip + Stage.STRIP / 2; val all = StripView.Tool.entries; val areas = board.halves; var i = 0
        for ((k, f) in areas.withIndex()) { val n = if (areas.size == 1) all.size else if (k == 0) 3 else 4; val step = (f.second - f.first) / n; for (j in 0 until n) icon(c, all[i++].icon, dim(theme.textDim, a), f.first + step * (j + .5f), y, 21f) }
    }
    /** A few messages, as far down as [low]. */
    private fun chat(c: Canvas, low: Float, a: Float = 1f, w: Float = this.w) { val u = w * .5f; var y = low - 70f; var i = 0
        while (y > 20f) { val m = LINES[i++ % LINES.size]; val n = u * abs(m); if (m < 0) box(c, 18f, y, 18f + n, y + 44f, 16f, faint, a) else box(c, w - 18f - n, y, w - 18f, y + 44f, 16f, theme.chip, a * .75f); y -= 58f } }
    /** The field being typed in. The last [open] characters are not settled yet. */
    private fun field(c: Canvas, s: String, open: Int = 0, a: Float = 1f, hint: String = "", low: Float = strip) {
        val t0 = low - 66f; val b = low - 14f; box(c, 14f, t0, w - 14f, b, 26f, theme.bg); val y = (t0 + b) / 2; if (s.isEmpty() && hint.isNotEmpty()) words(c, hint, 36f, y, 19f, theme.textDim, .8f)
        text.textSize = dp(21f); val most = dp(w - 76f); val m = text.measureText(s); val shift = minOf(0f, most - m); c.save(); c.clipRect(dp(32f), dp(t0), dp(w - 32f), dp(b)); text.color = dim(theme.text, a); val x = dp(36f) + shift; c.drawText(s, x, text.baseline(dp(y)), text)
        if (open > 0) { val l = x + text.measureText(s, 0, s.length - open); fill.color = dim(theme.link, a); c.drawRect(l, dp(y + 14f), x + m, dp(y + 15.6f), fill) }
        if ((t * 1.9f).toInt() % 2 == 0 || open > 0) { fill.color = dim(theme.link, a); c.drawRect(x + m + dp(1f), dp(y - 13f), x + m + dp(3f), dp(y + 13f), fill) }; c.restore()
    }
    private fun leftOf(s: String): Float = 36f + minOf(wide(s, 21f), w - 76f)

    // ------------------------------------------------------------------------------------------ typing

    /** Something typed: the keys, what stands in the field after each of them, the candidates after the first and after the last, and what comes of it. */
    private class Take(val keys: List<String>, val shown: List<String>, val early: List<String>, val words: List<String>, val said: String)
    private fun take(l: Int): Take = when {
        l == Lang.EN -> Take(letters("hello"), growing("hello"), listOf("he", "her", "have"), listOf("hello", "hell", "help"), "hello ")
        l == Lang.JA -> if (Prefs.jaRomaji) Take(letters("neko"), listOf("n", "ね", "ねk", "ねこ"), listOf("ね", "値", "根"), listOf("猫", "ねこ", "ネコ"), "猫") else Take(listOf("な", "か"), listOf("ね", "ねこ"), listOf("ね", "値", "根"), listOf("猫", "ねこ", "ネコ"), "猫")
        l == Lang.HANT && Prefs.zhuyin -> Take(letters("ㄊㄞˊㄨㄢ"), growing("ㄊㄞˊㄨㄢ"), listOf("台", "他", "太"), listOf("臺灣", "台灣", "臺"), "臺灣")
        l == Lang.HANT -> Take(letters(listOf("taiwan", "tdwj", "tlwj", "tlwj", "tlwj", "taiwan")[Prefs.scheme(on)]), if (Prefs.scheme(on) in 1..4) listOf("t", "tai", "tai w", "tai wan") else listOf("t", "ta", "tai", "tai w", "tai wa", "tai wan"), listOf("他", "太", "她"), listOf("臺灣", "台灣", "太晚"), "臺灣")
        else -> Take(letters(listOf("nihao", "nihc", "nihk", "nihk", "nihk", "nihao")[Prefs.scheme(on)]), if (Prefs.scheme(on) in 1..4) listOf("n", "ni", "ni h", "ni hao") else listOf("n", "ni", "ni h", "ni ha", "ni hao"), listOf("你", "呢", "那", "年"), listOf("你好", "你", "尼", "泥"), "你好")
    }
    private fun letters(s: String) = s.map { it.toString() }
    private fun growing(s: String) = s.indices.map { s.substring(0, it + 1) }

    /** The fingers that type: one, or with a split keyboard a thumb for each half, each on its way from key to key. */
    private fun type(c: Canvas, k: List<String>, a: Float, step: Float, gone: Float) {
        val two = board.split; if (board.moving) return
        for (half in 0..(if (two) 1 else 0)) {
            var last: Cell? = null; var next: Cell? = null; var lastAt = 0f; var nextAt = 0f; var side = 0
            for ((i, s) in k.withIndex()) { val cell = board.key(s) ?: continue; if (two && cell.half != half) continue; val u = a + i * step; if (u <= t) { last = cell; lastAt = u } else if (next == null) { next = cell; nextAt = u }; side++; if (u <= t + .05f) board.press(c, cell, tap(u)) }
            if (side == 0) continue; val f = if (half == 0) point else second; val x = last ?: next!!; val y = next ?: last!!; val q = if (last == null) 0f else if (next == null) 1f else ((t - lastAt - .05f) / (nextAt - lastAt - .1f)).coerceIn(0f, 1f)
            f.go(board.x(x), board.y(x), board.x(y), board.y(y), q); f.a = during(a - .35f, gone); f.down = maxOf(if (last != null) tap(lastAt) else 0f, if (next != null) tap(nextAt) else 0f)
        }
    }
    /** Types [k] from [a] on, takes the first candidate and leaves the result in the field. */
    private fun typed(c: Canvas, k: Take, a: Float, step: Float = .19f, until: Float = scene.length, before: String = "") {
        val n = if (t < a) 0 else minOf(k.keys.size, ((t - a) / step).toInt() + 1); val end = a + (k.keys.size - 1) * step; val pick = end + .62f; val chosen = t >= pick; val out = 1 - p(until - .25f, until)
        field(c, before + if (chosen) k.said else if (n == 0) "" else k.shown[minOf(n, k.shown.size) - 1], if (chosen || n == 0) 0 else k.shown[minOf(n, k.shown.size) - 1].length, out); keyboard(c)
        val open = n > 0 && !chosen; if (open) candidates(c, if (n == k.keys.size) k.words else k.early, 1f, tap(pick)) else tools(c, if (n == 0) 1 - p(a - .1f, a) else p(pick, pick + .25f))
        type(c, k.keys, a, step, end + .3f); if (t > end + .12f && t < pick + .4f) { val x = board.halves[0].first + 18f + wide(k.words[0], 20f) / 2; val y = strip + Stage.STRIP / 2; val s = board.key(k.keys.last()); val f = if (board.split && s?.half == 1) second else point; if (s != null) f.go(board.x(s), board.y(s), x, y, out(p(end + .14f, pick - .08f))) else { f.x = x; f.y = y }; f.a = 1 - p(pick + .15f, pick + .38f); f.down = tap(pick); if (f === second) point.a = 0f }
    }

    private fun words(c: Canvas) { chat(c, strip - 66f); typed(c, take(board.lang), .55f) 
        // The language key leads to the next one.
        if (Prefs.languages.size > 1) board.key("#-8")?.let { k -> val u = scene.length - .28f; board.press(c, k, tap(u)); if (t > u - .5f) { point.go(board.x(k) + 60f, board.y(k) - 70f, board.x(k), board.y(k), out(p(u - .45f, u - .1f))); point.a = p(u - .45f, u - .25f); point.down = tap(u) } } }

    private fun form(c: Canvas) { chat(c, strip - 66f); typed(c, take(board.lang), .8f) }

    // ------------------------------------------------------------------------------------------ codes

    private fun code(c: Canvas) {
        val said = str(S.guide_code_from); val lead = str(S.guide_code_text); val low = strip; val l = p(2.1f, 2.7f)
        // The app that waits for a code.
        box(c, w / 2 - 34f, low - 206f, w / 2 + 34f, low - 138f, 20f, faint); icon(c, R.drawable.ic_key, theme.link, w / 2, low - 172f, 34f); box(c, w / 2 - 70f, low - 116f, w / 2 + 70f, low - 102f, 7f, faint); val landed = (0 until 6).count { t >= 2.55f + it * .07f }
        val a = 1 - p(scene.length - .25f, scene.length); field(c, CODE.take(landed), 0, a, if (t < 2.2f) str(S.page_codes) else ""); keyboard(c); tools(c, 1f)
        if (landed == 6) { val q = over(p(3.05f, 3.4f)); fill.color = dim(theme.accent, a); c.drawCircle(dp(w - 42f), dp(low - 40f), dp(15f) * q, fill); if (q > .3f) icon(c, R.drawable.ic_check, dim(theme.onAccent, a), w - 42f, low - 40f, 19f * q) }
        // The message, and its digits on their way down.
        val y = -96f + 110f * (over(p(.5f, .95f)) - soft(p(3.5f, 3.85f)) * 1.05f); val x = w / 2 - 180f; val m = x + 66f; box(c, x + 1f, y + 3f, x + 361f, y + 81f, 24f, 0xFF000000.toInt(), .12f); box(c, x, y, x + 360f, y + 78f, 24f, theme.bubble); fill.color = theme.chip; c.drawCircle(dp(x + 35f), dp(y + 39f), dp(19f), fill); icon(c, R.drawable.ic_text_fields, theme.link, x + 35f, y + 39f, 21f)
        words(c, said, m, y + 25f, 15f, theme.onBubble, .7f); words(c, lead, m, y + 52f, 18f, theme.onBubble); var from = m + wide(lead, 18f) + 4f; var goal = 36f
        for ((i, d) in CODE.withIndex()) { val s = d.toString(); val q = soft(p(1.95f + i * .07f, 2.55f + i * .07f)); val glow = p(1.3f, 1.6f); words(c, s, from, y + 52f, 18f, if (glow > 0f) theme.link else theme.onBubble, if (q > 0f) .35f else 1f)
            if (q > 0f && q < 1f) { val yy = y + 52f + (low - 40f - y - 52f) * q; words(c, s, from + (goal - from) * q + sin(q * PI.toFloat()) * 34f, yy, 18f + 3f * q + 9f * sin(q * PI.toFloat()), theme.link) }; from += wide(s, 18f); goal += wide(s, 21f) }
    }

    // ------------------------------------------------------------------------------------------ screenshots

    /** A picture of a view from a hill, to be put anywhere. */
    private fun view(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, a: Float = 1f) {
        val q = RectF(dp(l), dp(t), dp(r), dp(b)); val clip = Path().apply { addRoundRect(q, dp(round), dp(round), Path.Direction.CW) }; val pw = q.width(); val ph = q.height(); c.save(); c.clipPath(clip); fill.color = dim(0xFFBCD9EE.toInt(), a); c.drawRect(q, fill); fill.color = dim(0xFFF6D673.toInt(), a); c.drawCircle(q.left + pw * .72f, q.top + ph * .27f, minOf(pw, ph) * .14f, fill)
        fill.color = dim(0xFF6E9F76.toInt(), a); c.drawOval(q.left - pw * .3f, q.top + ph * .58f, q.left + pw * .8f, q.top + ph * 1.6f, fill); fill.color = dim(0xFF4C7A5A.toInt(), a); c.drawOval(q.left + pw * .25f, q.top + ph * .7f, q.left + pw * 1.4f, q.top + ph * 1.7f, fill); c.restore()
    }
    private fun shot(c: Canvas) {
        val low = strip; val away = soft(p(1.15f, 1.75f)); val back = scene.length - .3f; val y = low + Stage.STRIP / 2; val name = str(S.guide_shot); val pw = wide(name, 15.5f) + 56f; val area = board.halves[0]; val pl = (area.first + area.second - pw) / 2; val hit = 3.1f
        if (away < 1f) view(c, 0f, 0f, w, low, 0f) ; if (away > 0f) { fill.color = dim(page, away); c.drawRect(0f, 0f, dp(w), dp(low), fill); val up = soft(p(hit + .15f, hit + .7f)); c.save(); c.clipRect(0f, 0f, dp(w), dp(low - 66f)); c.translate(0f, -dp(150f) * up); chat(c, low - 66f, away); c.restore(); field(c, "", 0, away, low = low + (1 - away) * 80f) }
        keyboard(c); val pill = p(1.6f, 1.85f) * (1 - p(hit + .05f, hit + .2f)); tools(c, 1 - minOf(p(1.45f, 1.6f), 1 - p(hit + .1f, hit + .35f)))
        if (pill > 0f) { box(c, pl, y - 17f, pl + pw, y + 17f, 17f, Theme.mix(theme.chip, theme.text, .16f * tap(hit)), pill); words(c, name, pl + 40f, y, 15.5f, theme.text, pill) }
        // Out of the app into the strip, and from there into the conversation.
        val send = soft(p(hit + .08f, hit + .62f)); val fw = minOf(230f, w * .5f); val fh = 132f; val sl = w - 18f - fw; val st = low - 66f - fh - 10f
        if (t > .75f && t < back + .3f) { val s = away; fun mix(a: Float, b: Float, d: Float): Float { val x = a + (b - a) * s; return x + (d - x) * send }; view(c, mix(0f, pl + 3f, sl), mix(0f, y - 14f, st), mix(w, pl + 31f, sl + fw), mix(low, y + 14f, st + fh), mix(0f, 14f, 18f), 1 - p(back, back + .28f)) }
        val flash = during(.7f, 1.05f, .12f); if (flash > 0f) { fill.color = dim(-1, flash * .9f); c.drawRect(0f, 0f, dp(w), dp(h), fill) }
        point.go(pl + pw / 2 + 60f, y + 130f, pl + pw / 2, y, out(p(hit - .6f, hit - .12f))); point.a = during(hit - .6f, hit + .4f, .2f); point.down = tap(hit)
    }

    // ------------------------------------------------------------------------------------------ translating

    private fun translate(c: Canvas) {
        val from = str(S.guide_tr_from); val into = str(S.guide_tr_into); val name = str(S.guide_tr_lang); val low = strip - 50f; val end = 1 - p(scene.length - .25f, scene.length); val n = (from.length * p(.6f, 3f)).toInt(); val m = (into.length * soft(p(1.3f, 3.7f))).toInt()
        chat(c, low - 66f); field(c, into.take(m), 0, end, low = low); keyboard(c); fill.color = theme.bg; c.drawRect(0f, dp(low), dp(w), dp(strip + 1f), fill); val chip = wide(name, 14.5f) + 26f; val r = w - 8f; val y = low + 25f
        box(c, 6f, low + 5f, r - chip - 6f, low + 46f, 12f, theme.card); icon(c, R.drawable.ic_translate, theme.link, 24f, y, 19f); val most = r - chip - 6f - 56f; val s = from.take(n); val sw = wide(s, 17f); c.save(); c.clipRect(dp(42f), 0f, dp(42f + most), dp(h)); val x = 42f + minOf(0f, most - sw - 3f); words(c, s, x, y, 17f, theme.text, end); fill.color = theme.accent; c.drawRect(dp(x + sw + 1f), dp(y - 11f), dp(x + sw + 3f), dp(y + 11f), fill); c.restore()
        box(c, r - chip, low + 8f, r, low + 43f, 16f, theme.chip); centred(c, name, r - chip / 2, y, 14.5f); tools(c, 1f); type(c, KEYS, .6f, .2f, 3.2f)
    }

    // ------------------------------------------------------------------------------------------ folding

    private val turn = Matrix(); private val shape = FloatArray(9)
    /** One of the two screens at rest, its upper left corner at 0, 0. */
    private fun rest(c: Canvas, b: GuideBoard) { c.drawColor(page); val top = b.top - Stage.STRIP; chat(c, top, 1f, b.w); fill.color = theme.bg; c.drawRect(0f, dp(top), dp(b.w), dp(b.h), fill); b.draw(c) }
    /** The phone opens like a book: the cover with the outer screen swings over to the left, and behind it is the inner one. */
    private fun fold(c: Canvas, s: Float) {
        val open = if (live) hand.x else if (scene == Scene.UNFOLD) soft(p(.6f, 1.9f)) - soft(p(3.7f, 4.4f)) else 1 - soft(p(.6f, 1.9f)) + soft(p(3.7f, 4.4f))
        val inner = if (on.inner) board else other; val outer = if (on.inner) other else board; other.h = h; val half = inner.w / 2; val e = dp(EDGE); val th = dp(h)
        c.save(); c.translate(place[1] - dp(half / 2) * (1 - open) * s, place[2]); c.scale(s, s); c.translate(0f, -th - e)
        // Right half, always in its place.
        half(c, 0f, dp(half)) { c.translate(-dp(half), 0f); rest(c, inner); if (open < 1f) { fill.color = dim(0xFF000000.toInt(), .4f * (1 - open)); c.drawRect(dp(half), 0f, dp(half * 2), th, fill) } }
        // The left half turns around the hinge, its free edge towards the one who looks.
        val deg = 180f * (1 - open); val ang = deg * PI.toFloat() / 180; shape.fill(0f); shape[0] = cos(ang); shape[4] = 1f; shape[6] = sin(ang) / dp(EYE); shape[8] = 1f; if (deg > 90f) { /* The back of the hinge. */ fill.color = shell; c.drawRoundRect(e * cos(ang), -e, e, th + e, e / 2, e / 2, fill) }; turn.setValues(shape); turn.preTranslate(0f, -th / 2); turn.postTranslate(0f, th / 2); c.concat(turn)
        if (deg < 90f) half(c, -dp(half), 0f) { c.translate(-dp(half), 0f); rest(c, inner) } else { c.scale(-1f, 1f); half(c, 0f, dp(half)) { c.scale(half / outer.w, 1f); rest(c, outer) } }
        val dark = sin(ang); if (dark > .01f) { fill.color = dim(0xFF000000.toInt(), dark * .28f); val left = deg < 90f; c.drawPath(Path().apply { addRoundRect(if (left) -dp(half) - e else 0f, -e, if (left) 0f else dp(half) + e, th + e, radii(left, dp(ROUND) + e), Path.Direction.CW) }, fill) }
        c.restore()
    }
    private fun radii(left: Boolean, v: Float) = if (left) floatArrayOf(v, v, 0f, 0f, 0f, 0f, v, v) else floatArrayOf(0f, 0f, v, v, v, v, 0f, 0f)
    /** One half of the body from [l] to [r] with what [draw] puts on it, straight at the hinge, which is at 0, and round on the other side. */
    private inline fun half(c: Canvas, l: Float, r: Float, draw: () -> Unit) {
        val e = dp(EDGE); val q = dp(ROUND); val th = dp(h); val left = l < 0
        fill.color = shell; c.drawPath(Path().apply { addRoundRect(if (left) l - e else l, -e, if (left) r else r + e, th + e, radii(left, q + e), Path.Direction.CW) }, fill)
        c.save(); c.clipPath(Path().apply { addRoundRect(l, 0f, r, th, radii(left, q), Path.Direction.CW) }); draw(); c.restore()
    }

    // ------------------------------------------------------------------------------------------ touchpad

    /** The pad between the halves, in dp on the screen, and its text laid out. */
    private var pool = RectF(); private var story: StaticLayout? = null; private var swims = RectF()
    private fun pad() { val s = swimmer ?: return; if (pool.isEmpty) return; val r = RectF(vx(pool.left), vy(pool.top), vx(pool.right), vy(pool.bottom)); if (r == swims && s.width > 0) return; swims = r; s.layoutParams = LayoutParams(r.width().toInt(), r.height().toInt()); s.x = r.left; s.y = r.top; s.stand(r.width() / 2, r.height() - dp(8f) * place[0], minOf(dp(84f) * place[0], r.height() * .62f)) }
    private fun cursor(c: Canvas) {
        val g = board.gap(); val low = strip; val size = if (g.isEmpty) RectF(w / 2 - 90f, board.top, w / 2 + 90f, h - 80f) else RectF(g.left + 6f, low + 6f, g.right - 6f, g.bottom - 6f); if (size != pool && !board.moving) { pool = size; post { pad() } }
        val l = story ?: StaticLayout.Builder.obtain(str(S.guide_story), 0, str(S.guide_story).length, long.apply { textSize = dp(25f) }, dp(w - 80f).toInt()).setLineSpacing(0f, 1.35f).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build().also { story = it }
        // Along the first line, down, and then the sentence it is in.
        val line = if (l.lineCount < 2 || t < 3.9f) 0 else 1; val x0 = l.getPrimaryHorizontal(minOf(3, l.getLineEnd(0))); val x1 = minOf(l.getLineRight(0) * .62f, l.getLineRight(minOf(1, l.lineCount - 1)) * .8f); val i = l.getOffsetForHorizontal(line, x0 + (x1 - x0) * soft(p(1.9f, 3.3f))); val all = l.text; val sel = p(5.7f, 5.9f) * (1 - p(8.1f, 8.4f))
        c.save(); c.translate(dp(40f), dp(maxOf(24f, (low - l.height / dp(1f)) * .42f)))
        if (sel > 0f) { var a = i; while (a > 0 && all[a - 1] !in ENDS) a--; var b = i; while (b < all.length && all[b] !in ENDS) b++; b = minOf(b + 1, all.length); while (a < b && all[a] == ' ') a++; val q = Path(); l.getSelectionPath(a, b, q); fill.color = dim(theme.accent, sel * .3f); c.drawPath(q, fill) }
        long.color = theme.text; l.draw(c); if (sel == 0f) { val x = l.getPrimaryHorizontal(i); fill.color = theme.link; c.drawRect(x - dp(1.2f), l.getLineTop(line) + dp(2f), x + dp(1.2f), l.getLineTop(line) + dp(31f), fill) }; c.restore()
        keyboard(c); tools(c, 1f); val cx = pool.centerX(); val cy = pool.centerY() + 6f; val open = over(p(1f, 1.35f)) * (1 - soft(p(8.2f, 8.5f))); swimmer?.alpha = p(1.2f, 1.45f) * (1 - p(8.1f, 8.25f))
        if (open > 0f) { val hw = pool.width() / 2 * open; val hh = pool.height() / 2 * open; val y = cy + (pool.centerY() - cy) * open; box(c, cx - hw, y - hh, cx + hw, y + hh, 20f, theme.card); if (open > .9f) { fill.color = dim(theme.textDim, .22f); var y1 = pool.top + 22f; while (y1 < pool.bottom - 12f) { var x2 = pool.left + 20f; while (x2 < pool.right - 12f) { c.drawCircle(dp(x2), dp(y1), dp(1.3f), fill); x2 += 22f }; y1 += 22f } } }
        // Two taps, a pull to the right and down, two taps.
        val f = point; f.a = maxOf(during(.35f, 1.2f, .15f), during(1.6f, 4.6f, .15f), during(5.1f, 6.1f, .15f)); f.x = cx; f.y = cy - 12f
        if (t in 1.6f..4.6f) { val r = soft(p(1.85f, 2.2f)); val d = soft(p(3.35f, 3.7f)); f.x = cx + 62f * r * (1 - d); f.y = cy - 12f + 44f * d; f.down = during(1.75f, 4.45f, .1f) } else f.down = maxOf(tap(.7f), tap(.95f), tap(5.45f), tap(5.7f))
    }

    // ------------------------------------------------------------------------------------------ clipboard in the middle

    private fun paragraph(c: Canvas, s: String, x: Float, y: Float, most: Float, size: Float, a: Float) { var yy = y; for (l in s.split('\n')) { text.textSize = dp(size); words(c, text.ellipsize(l, dp(most)), x, yy, size, theme.text, a); yy += size * 1.55f } }
    private fun between(c: Canvas) {
        val note = str(S.guide_note); val l = board.halves[0].first; val r = board.halves.last().second; val back = scene.length - .35f; val go = soft(p(2.75f, 3.35f)) * (1 - p(back, back + .3f)); val panel = 1 - minOf(p(2.7f, 3f), 1 - p(back, back + .3f)); val out = 1 - p(back - .2f, back)
        val k = Take(letters("shidianjian"), listOf("s", "sh", "shi", "shi d", "shi di", "shi dia", "shi dian", "shi dian j", "shi dian ji", "shi dian jia", "shi dian jian"), listOf("是", "时", "事"), listOf("十点见", "十点", "试点"), "十点见"); val zh = Prefs.languages[0] == Lang.ZH && Prefs.scheme(on) == 0
        chat(c, strip - 66f); val gap = board.gap(); if (zh && t > 3.4f && t < back) typed(c, k, 3.8f, .13f, back) else { field(c, ""); keyboard(c); tools(c, 1f); if (!zh) type(c, KEYS, 3.8f, .2f, 6.2f) }
        // The panel in place of the keys.
        val top = board.top; if (panel > 0f) { fill.color = dim(theme.bg, panel); c.drawRect(0f, dp(top), dp(w), dp(h), fill) }
        val cw = 210f; val hold = p(1f, 1.5f); for (i in 1..2) { val x = l + (cw + 10f) * i; box(c, x, top + 6f, x + cw, top + 104f, 16f, theme.card, panel); if (i == 2) view(c, x, top + 6f, x + cw, top + 104f, 16f, panel) else { for (j in 0..2) box(c, x + 16f, top + 24f + j * 24f, x + cw - 16f - j * 34f, top + 34f + j * 24f, 5f, theme.textDim, panel * .35f) } }
        // What holding it offers; the one that matters here is on the right half.
        val menu = over(p(1.5f, 1.8f)); val icons = ICONS; val hit = 2.55f; val by = h - 56f + 60f * (1 - menu); var bx = 0f; if (t > 1.5f && panel > 0f) for ((i, id) in icons.withIndex()) { val right = i >= 4; val bw = 66f; val x = if (right) r - (icons.size - i) * (bw + 6f) + 6f else l + i * (bw + 6f); val mine = id == R.drawable.ic_show_between; if (mine) bx = x + bw / 2; box(c, x, by - 20f, x + bw, by + 20f, 14f, if (mine) Theme.mix(theme.chip, theme.text, .16f * tap(hit)) else theme.card, panel); icon(c, id, dim(if (id == R.drawable.ic_delete) theme.danger else theme.text, panel), x + bw / 2, by, 21f) }
        // The card itself, from the panel into the gap.
        val e = if (gap.isEmpty) RectF(w / 2 - 100f, top, w / 2 + 100f, h - 80f) else RectF(gap.left + 6f, strip + 5f, gap.right - 6f, gap.bottom - 6f); val s = 1 - .04f * hold * (1 - go); val cx = l + cw / 2; val cy = top + 55f; fun m(a: Float, b: Float) = a + (b - a) * go
        val cl = m(cx - cw / 2 * s, e.left); val ct = m(cy - 49f * s, e.top); val cr = m(cx + cw / 2 * s, e.right); val cb = m(cy + 49f * s, e.bottom); val a = if (t > back) 1 - p(back, back + .3f) + p(back + .1f, back + .35f) else 1f; if (go > 0f) box(c, cl, ct + 2f, cr, cb + 3f, 18f, 0xFF000000.toInt(), .1f * go); box(c, cl, ct, cr, cb, 16f, Theme.mix(Theme.mix(theme.card, theme.chip, hold), theme.card, go), a)
        c.save(); c.clipRect(dp(cl), dp(ct), dp(cr), dp(cb)); paragraph(c, note, cl + 16f, ct + 24f + 14f * go, cr - cl - 30f, 15.5f + 1f * go, a * out.coerceAtLeast(1 - go)); c.restore(); if (go > .9f) icon(c, R.drawable.ic_close, theme.textDim, cr - 17f, ct + 17f, 16f)
        if (t < 3.2f) { val f = point; f.go(cx + 20f, cy + 14f, bx, by, soft(p(1.95f, 2.45f))); f.a = during(.6f, 3f, .2f); f.down = maxOf(during(.9f, 1.75f, .1f), tap(hit)); second.a = 0f }
    }
    private val ICONS = intArrayOf(R.drawable.ic_keep, R.drawable.ic_translate, R.drawable.ic_edit, R.drawable.ic_picture_in_picture_alt, R.drawable.ic_show_between, R.drawable.ic_delete, R.drawable.ic_close)

    // ------------------------------------------------------------------------------------------ both thumbs

    private fun twin(c: Canvas) {
        val s = str(S.guide_clip); val y = strip + Stage.STRIP / 2; val pw = wide(s, 15.5f) + 56f; val right = t < 3f; val hit = if (right) 1.9f else 4.7f; val from = if (right) .45f else 3.25f; val areas = board.halves
        val done = t >= hit; field(c, if (done) s else "", 0, 1 - if (right) p(2.75f, 3f) else p(5.75f, 6f)); chat(c, strip - 66f); keyboard(c); val gone = p(hit + .05f, hit + .2f); tools(c, maxOf(1 - p(from - .15f, from), p(hit + .15f, hit + .4f)))
        for ((i, f) in areas.withIndex()) { val a = p(from + i * .16f, from + i * .16f + .2f) * (1 - gone); if (a <= 0f) continue; val x = (f.first + f.second) / 2; val q = .8f + .2f * over(p(from + i * .16f, from + i * .16f + .35f)); val me = (i == 1) == right || areas.size == 1
            c.save(); c.scale(q, q, dp(x), dp(y)); box(c, x - pw / 2, y - 17f, x + pw / 2, y + 17f, 17f, Theme.mix(theme.chip, theme.text, if (me) .16f * tap(hit) else 0f), a); icon(c, R.drawable.ic_content_paste, dim(theme.link, a), x - pw / 2 + 20f, y, 19f); words(c, s, x - pw / 2 + 40f, y, 15.5f, theme.text, a); c.restore() }
        // Each thumb takes the one on its side.
        val a = areas[if (right) areas.size - 1 else 0]; val f = if (right) second else point; val x = (a.first + a.second) / 2; f.go(x + if (right) 50f else -50f, y + 150f, x, y, out(p(hit - .55f, hit - .1f))); f.a = during(hit - .55f, hit + .45f, .2f); f.down = tap(hit)
    }

    // ------------------------------------------------------------------------------------------ in the system's settings

    private fun enable(c: Canvas, pick: Boolean) {
        val name = context.getString(S.app_name); val hit = 1.5f; val on = p(hit, hit + .22f) * (1 - p(3.75f, 3.95f)); val top = if (pick) h - 330f * out(p(.1f, .5f)) else 130f; val l = maxOf(20f, w / 2 - 230f); val r = w - l
        if (pick) { chat(c, h - 40f); fill.color = dim(0xFF000000.toInt(), .3f * p(.1f, .5f)); c.drawRect(0f, 0f, dp(w), dp(h), fill); box(c, l - 12f, top - 24f, r + 12f, h + 40f, 30f, page) } else box(c, l, 62f, l + 170f, 84f, 11f, faint)
        val rows = if (pick) 3 else 4; val mine = 1; for (i in 0 until rows) { val y = top + 48f + i * 84f; if (i == mine) { box(c, l - 6f, y - 38f, r + 6f, y + 38f, 20f, theme.chip, .35f + .35f * on); val d = context.getDrawable(Girls.now.icon)!!; d.setBounds(dp(l + 8f).toInt(), dp(y - 24f).toInt(), dp(l + 56f).toInt(), dp(y + 24f).toInt()); d.draw(c); words(c, name, l + 72f, y, 20f) } else { box(c, l + 8f, y - 24f, l + 56f, y + 24f, 24f, faint); box(c, l + 72f, y - 7f, l + 72f + 120f - i * 14f, y + 7f, 7f, faint) }
            val x = r - 36f; val v = if (i == mine) on else if (pick && i == 0) 1 - on else if (!pick && i == 0) 1f else 0f
            if (pick) { ring.strokeWidth = dp(2.4f); ring.color = Theme.mix(theme.textDim, theme.link, v); c.drawCircle(dp(x), dp(y), dp(11f), ring); fill.color = theme.link; c.drawCircle(dp(x), dp(y), dp(6f) * v, fill) } else { box(c, x - 26f, y - 15f, x + 26f, y + 15f, 15f, Theme.mix(faint, theme.accent, v)); fill.color = Theme.mix(theme.textDim, theme.onAccent, v); c.drawCircle(dp(x - 11f + 22f * v), dp(y), dp(10f), fill) } }
        val y = top + 48f + mine * 84f; point.go(r - 90f, y + 150f, r - 36f, y, out(p(hit - .7f, hit - .12f))); point.a = during(hit - .7f, hit + .6f, .2f); point.down = tap(hit)
    }

    private fun done(c: Canvas) { val s = str(S.guide_tagline); val n = (s.length * p(.5f, 1.9f)).toInt(); chat(c, strip - 66f); field(c, s.take(n), 0, 1 - p(7.6f, 7.9f)); keyboard(c); tools(c, 1f) }

    private companion object { /** Around the screen, and the corners of it. */ const val EDGE = 9f; const val ROUND = 40f; /** How far the eye is from the phone when it folds. */ const val EYE = 2400f; /** The key next to the phone, not to its scale. */ const val SEAT = 17f; /** Messages from below upwards, as parts of half the width; below zero those of the other one. */ val LINES = floatArrayOf(-.62f, .5f, -.8f, -.46f, .7f); const val CODE = "483920"; const val ENDS = "。！？.!?"; /** Typed where it does not matter what. */ val KEYS = "zhoumoyiqiqu".map { it.toString() } }
}
