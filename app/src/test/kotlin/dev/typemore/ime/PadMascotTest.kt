package dev.typemore.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import dev.typemore.ime.ui.Girls
import dev.typemore.ime.ui.PadMascot
import dev.typemore.ime.ui.Puppet
import dev.typemore.ime.ui.Swimmer
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/** 文乃 on the touchpad: what the finger does there reaches her, and nothing of her reaches the finger. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = INNER)
class PadMascotTest : Frames() {
    private val Harness.her get() = stage.pad!!.guest as PadMascot
    private fun Harness.call() { repeat(2) { touch(MotionEvent.ACTION_DOWN, keys.width / 2f, keys.geometry!!.rowH * 1.4f); touch(MotionEvent.ACTION_UP, keys.width / 2f, keys.geometry!!.rowH * 1.4f); settle(60) }; run(700) }
    private fun Harness.finger(what: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val e = MotionEvent.obtain(t, t, what, x, y, 0); stage.pad!!.dispatchTouchEvent(e); e.recycle(); settle() }
    private fun Harness.poke(x: Float, y: Float) { val w = stage.pad!!.width; val h = stage.pad!!.height; finger(MotionEvent.ACTION_DOWN, w * x, h * y); settle(16); finger(MotionEvent.ACTION_UP, w * x, h * y) }
    private fun Harness.pull(dx: Float, dy: Float, ms: Long) { val x = stage.pad!!.width / 2f; val y = stage.pad!!.height / 2f; finger(MotionEvent.ACTION_DOWN, x, y); for (k in 1..4) finger(MotionEvent.ACTION_MOVE, x + dp(dx) * k / 4, y + dp(dy) * k / 4); run(ms) }
    private fun Harness.lift() { finger(MotionEvent.ACTION_UP, 0f, 0f); run(700) }
    private fun sheet(g: Girls) = g.parts(org.robolectric.RuntimeEnvironment.getApplication().resources)!!
    private val long = "春天的风从河面上吹过来，带着一点潮湿的泥土气味。".repeat(20)

    @Test fun doesWhatTheFingerDoes() {
        for (g in 0..1) { val h = open { pad = true; padKnown = true; girl = g }; val n = "guest_${Girls.entries[g].name.lowercase()}"; h.page(long, 200); h.call(); val m = h.her; assertEquals(Girls.entries[g], m.girl); assertTrue(m.fishing); assertTrue(!m.swimming); assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, m.importantForAccessibility); h.shot("${n}_stands", 0)
            for ((name, x, y) in listOf(Triple("left", .07f, .5f), Triple("right", .93f, .5f), Triple("up", .5f, .08f), Triple("down", .5f, .92f))) { h.poke(x, y); h.run(230); assertTrue(!m.swimming); h.shot("${n}_tap_$name", 0); h.run(500) }
            for ((name, x, y) in listOf(Triple("left", -1f, 0f), Triple("right", 1f, 0f), Triple("up", 0f, -1f), Triple("down", 0f, 1f), Triple("up_left", -.7f, -.7f), Triple("up_right", .7f, -.7f), Triple("down_left", -.7f, .7f), Triple("down_right", .7f, .7f))) {
                h.pull(x * 60, y * 60, 1100); assertTrue("while the finger is down", m.swimming); h.shot("${n}_swim_$name", 0); h.lift(); assertTrue("and no longer", !m.swimming) }
            repeat(2) { h.poke(.5f, .5f); h.settle(60) }; h.run(200); assertTrue("she selects nothing away", h.edit.selectionStart != h.edit.selectionEnd); h.shot("${n}_sentence", 0); h.close() } }

    /** Back where the finger began the cursor stands still, and she goes on floating until it is lifted. */
    @Test fun floats() { val h = open { pad = true; padKnown = true }; h.page(long, 200); h.call(); h.pull(-60f, 0f, 700); h.finger(MotionEvent.ACTION_MOVE, h.stage.pad!!.width / 2f, h.stage.pad!!.height / 2f); val at = h.at; h.run(600); assertEquals(at, h.at); assertTrue(h.her.swimming); h.shot("guest_floats", 0); h.finger(MotionEvent.ACTION_CANCEL, 0f, 0f); h.run(100); assertTrue(!h.her.swimming); h.close() }
    private val Harness.at get() = edit.selectionEnd

    @Test @Config(sdk = [34], qualifiers = OUTER) fun narrow() { val h = open { pad = true; setMode(Posture.OUTER_PORT, Mode.SPLIT) }; h.page(long, 200); h.call(); val m = h.her; assertTrue("no fish", !m.fishing); assertTrue("inside the pad", m.scale * Swimmer.REACH * 2 <= m.width + 1); h.shot("guest_narrow", 0); h.pull(-50f, 0f, 1000); h.shot("guest_narrow_swim", 0); h.lift(); h.close() }
    /** As big as the mascot who comes when she is called by the old code. */
    @Test fun asBigAsTheOther() { for (q in 0..1) { val h = open { pad = true; girl = q }; h.stage.summon(); h.run(100); val s = h.stage.mascot!!.tall; h.call(); assertEquals(s, h.her.scale * Puppet.TALL, .1f); h.close() } }
    @Test fun dark() { val h = open { pad = true; padKnown = true; theme = 2 }; h.page(long, 200); h.call(); h.pull(50f, -50f, 1000); h.shot("guest_dark", 0); h.lift(); h.close() }

    /** As few pictures as a sprite needs, and after a minute and a half nearly none; a tap wakes her. */
    @Test fun restsWhenIdle() {
        val h = open { pad = true; padKnown = true }; h.page(long, 200); h.call(); val m = h.her; val c = Canvas(Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888)); val fresh = m.javaClass.getDeclaredField("fresh").apply { isAccessible = true }
        fun pictures(): Int { var n = 0; repeat(188) { h.settle(16); if (!fresh.getBoolean(m)) { n++; m.draw(c) } }; return n }
        var n = pictures(); assertTrue("$n pictures in 3 s", n in 25..50); repeat(1000) { h.settle(100) }; n = pictures(); assertTrue("$n pictures in 3 s", n <= 4)
        h.poke(.93f, .5f); n = pictures(); assertTrue("$n pictures in 3 s", n in 25..50); h.stage.pad!!.visibility = View.INVISIBLE; h.settle(100); m.draw(c); n = pictures(); assertEquals("none behind a panel", 0, n); h.close() }

    /** Every direction and what lies between them: nothing of her is cut off, and she keeps to the room she says she needs. */
    @Test fun staysInHerPicture() {
        for (g in Girls.entries) { val s = Swimmer(sheet(g), g); s.fishing = false; var far = 0; var all = 0
            fun look(times: Int) = repeat(times) { s.advance(1 / 15f); s.compose(0); var n = 0; for (k in s.px.indices) if (s.px[k] != 0) { n++; far = maxOf(far, kotlin.math.abs(k % Swimmer.W - Swimmer.CX)); val y = k / Swimmer.W; assertTrue("$g is cut off", y > 0 && y < Swimmer.H - 1) }; all++; assertTrue("$g is all there: $n", n > 2500) }
            for (k in 0..23) { val a = k * Math.PI / 12; s.swim(cos(a).toFloat(), sin(a).toFloat(), .5f); look(12); s.rest(); look(9) }; for ((x, y) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) { s.point(x, y); look(8) }; s.cheer(); look(12); assertTrue("$g reaches $far", far <= Swimmer.REACH + 1); assertTrue(all > 400) } }

    /** A finger is never quite steady: between two of the eight directions she keeps to the one she has. */
    @Test fun doesNotTremble() {
        val s = Swimmer(sheet(Girls.GOLD), Girls.GOLD); fun way() = s.javaClass.getDeclaredField("eighth").apply { isAccessible = true }.getInt(s)
        fun go(deg: Double) { s.swim(cos(Math.toRadians(deg)).toFloat(), sin(Math.toRadians(deg)).toFloat(), .5f); s.advance(.016f) }
        go(0.0); assertEquals(0, way()); go(20.0); val was = way(); repeat(20) { go(if (it % 2 == 0) 21.0 else 24.0); assertEquals(was, way()) }; go(45.0); assertEquals(1, way()); go(24.0); assertEquals(1, way()); go(5.0); assertEquals(0, way()); go(-170.0); assertEquals(4, way() and 7); go(170.0); assertEquals("on over the seam", 4, way() and 7) }

    /** Film strips of both, larger than life, to look at. */
    @Test fun portraits() { val dir = System.getProperty("typemore.shots").orEmpty()
        for (g in Girls.entries) { val s = Swimmer(sheet(g), g); s.fishing = false; val poses = ArrayList<IntArray>(); fun snap(t: Float) { repeat((t * 60).toInt()) { s.advance(1 / 60f) }; s.compose(0); poses += s.px.copyOf() }
            snap(1f); for ((x, y) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) { snap(.6f); s.point(x, y); poses.removeAt(poses.size - 1); snap(.25f) }; for (k in intArrayOf(4, 5, 6, 7, 0, 1, 2, 3)) { val a = k * Math.PI / 4; s.swim(cos(a).toFloat(), sin(a).toFloat(), .5f); snap(.8f) }; s.rest(); snap(1.2f); s.cheer(); snap(.25f); assertEquals(15, poses.size)
            for (i in 1..12) for (j in 1 until i) assertTrue("$i and $j are different poses", poses[i].indices.count { poses[i][it] != poses[j][it] } > 100)
            if (dir.isNotEmpty()) { val z = 3; val w = 112; val x0 = Swimmer.CX - w / 2; val o = Bitmap.createBitmap(w * 5 * z, Swimmer.H * 3 * z, Bitmap.Config.ARGB_8888); val c = Canvas(o); c.drawColor(0xFFE8EBF8.toInt()); val q = Paint()
                for ((i, p) in poses.withIndex()) for (y in 0 until Swimmer.H) for (x in 0 until w) { val v = p[y * Swimmer.W + x0 + x]; if (v != 0) { q.color = v; val l = ((i % 5) * w + x) * z.toFloat(); val t = ((i / 5) * Swimmer.H + y) * z.toFloat(); c.drawRect(l, t, l + z, t + z, q) } }
                File(dir, "guest_poses_${g.name}.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } } } }

    @Test fun takesNoTouches() { val h = open { pad = true; padKnown = true }; h.page(long, 200); h.call(); val m = h.her; val e = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, m.width / 2f, m.height - dp(40f), 0); assertTrue(!m.dispatchTouchEvent(e)); e.recycle(); assertTrue("as tall as was asked for", m.scale * Puppet.TALL <= m.height * .6f); h.close() }
}
