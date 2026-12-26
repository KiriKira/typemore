package dev.typemore.ime

import android.graphics.RenderNode
import android.view.MotionEvent
import dev.typemore.ime.ui.StripView
import dev.typemore.ime.ui.Ticker
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a frame costs the UI thread while things move: time to advance the animations and record the drawing commands, and garbage made on the way. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class FrameTest {
    // The Android class path hides java.lang.management, so ask for the counter by name.
    private val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
    private val counter = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
    private val me: Any = Thread.currentThread().id
    private val clock = Class.forName("java.lang.management.ThreadMXBean").getMethod("getCurrentThreadCpuTime")
    /** CPU time of this thread, so that whatever else the machine is doing does not count. */
    private fun cpu() = clock.invoke(bean) as Long
    private fun allocated() = counter.invoke(bean, me) as Long
    /** What reading the counter allocates by itself. */
    private val own by lazy { var m = Long.MAX_VALUE; repeat(20000) { val a = allocated(); m = minOf(m, allocated() - a) }; m }
    private val active = Ticker::class.java.getDeclaredField("active").apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    private fun measure(name: String, h: Harness, kick: (Int) -> Unit) {
        val list = active.get(Ticker) as ArrayList<Ticker.Anim>; val node = RenderNode("frame").apply { setPosition(0, 0, h.stage.width, h.stage.height) }; own
        val time = ArrayList<Long>(); var tickBytes = 0L; var ticks = 0
        for (round in 0 until 60) {
            kick(round); var f = 0
            while (f++ < 40 && list.isNotEmpty()) {
                val t0 = cpu(); val b0 = allocated()
                var i = 0; while (i < list.size) { val a = list[i]; if (a.tick(1 / 120f)) i++ else if (i < list.size && list[i] === a) list.removeAt(i) }
                val b1 = allocated(); val c = node.beginRecording(); h.stage.draw(c); node.endRecording(); val t1 = cpu()
                if (round >= 40) { time += t1 - t0; tickBytes += b1 - b0 - own; ticks++ }
            }
            h.settle(700)
        }
        time.sort(); val p = { q: Double -> time[((time.size - 1) * q).toInt()] / 1000 }
        println("FRAME %-22s frames %4d  p50 %5d us  p99 %5d us  tick garbage %d B/frame".format(name, time.size, p(.5), p(.99), tickBytes / maxOf(1, ticks)))
        // A 120 Hz frame lasts 8333 us. The desktop is faster than a phone, so ask for a wide margin.
        assertTrue("$name is too slow: ${p(.99)} us", p(.99) < 4000)
    }

    /** The system throws recorded drawing away whenever the keyboard window is hidden; everything must be there again afterwards. */
    @Test fun survivesLosingItsDrawing() {
        val h = Harness(); h.type("shi"); h.service.onExpand(); h.settle(500); val root = RenderNode("frame").apply { setPosition(0, 0, h.stage.width, h.stage.height) }
        fun nodes(v: Any): List<RenderNode> { val c = generateSequence<Class<*>>(v.javaClass) { it.superclass }.takeWhile { it.name.startsWith("dev.typemore") }; return c.flatMap { k -> k.declaredFields.asSequence() }.flatMap { f -> f.isAccessible = true
            when (val x = f.get(v)) { is RenderNode -> listOf(x); is Array<*> -> x.filterIsInstance<RenderNode>().take(1); is android.util.SparseArray<*> -> (0 until x.size()).mapNotNull { x.valueAt(it) as? RenderNode }; is dev.typemore.ime.layout.Geometry -> x.cells.map { it.node }; else -> emptyList() } }.toList() }
        fun check(name: String, v: android.view.View) { val c = root.beginRecording(); v.draw(c); root.endRecording(); val all = nodes(v); assertTrue("$name caches drawing", all.isNotEmpty()); all.forEach { it.discardDisplayList() }
            val d = root.beginRecording(); v.draw(d); root.endRecording(); assertTrue("$name is blank after coming back", nodes(v).all { it.hasDisplayList() }) }
        check("keyboard", h.keys); check("strip", h.stage.strip); val list = generateSequence(listOf<android.view.View>(h.stage.panel!!)) { l -> l.flatMap { v -> (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).map(g::getChildAt) } ?: emptyList() }.ifEmpty { null } }.flatten().first { it is dev.typemore.ime.ui.RowList }
        check("candidate list", list); h.close()
    }
    @Test fun keyPress() { val h = Harness(); val c = h.cell("g"); measure("key press", h) { h.touch(MotionEvent.ACTION_DOWN, c.cx, c.cy); h.touch(MotionEvent.ACTION_UP, c.cx, c.cy) }; h.close() }
    /** Slanted keys have to be as quick as straight ones. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun keyPressBent() { val h = Harness(); fun press(name: String) { val (x, y) = h.at(h.cell("g")); measure("key press, $name", h) { h.touch(MotionEvent.ACTION_DOWN, x, y); h.touch(MotionEvent.ACTION_UP, x, y) } }
        press("straight"); val b = dev.typemore.ime.layout.Bend.NONE.more(90f); h.service.arranged(h.stage.arrange!!.bent(b, b, h.stage.screen)!!, true); h.settle(300); press("bent"); h.close() }
    @Test fun handSwitch() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.LEFT) }; measure("hand switch", h) { h.tap(h.code(dev.typemore.ime.layout.K.HAND)) }; h.close() }
    @Test fun candidates() { val h = Harness(); h.type("shi"); measure("expand candidates", h) { h.service.onExpand() }; h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun mascot() { val h = Harness(); h.type("wwssadadba "); h.settle(1500); val c = h.code(dev.typemore.ime.layout.K.SPACE); measure("mascot hop", h) { h.tap(c) }; h.close() }
    @Test fun emoji() { val h = Harness(); measure("emoji panel", h) { h.service.onTool(StripView.Tool.EMOJI) }; h.close() }
}
