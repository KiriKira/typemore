package dev.typemore.ime

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

const val OUTER = "zh-rCN-w411dp-h891dp-port-420dpi"; const val INNER = "zh-rCN-w840dp-h880dp-land-360dpi"

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class ShotTest {
    @Test fun outer() { val h = Harness(); h.shot("outer_idle"); h.type("jintian"); h.shot("outer_zh"); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun inner() { val h = Harness(); h.type("qiuyeyuan"); h.shot("inner_split"); h.close() }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class PanelTest {
    @Test fun emoji() { val h = Harness(); h.service.onTool(dev.typemore.ime.ui.StripView.Tool.EMOJI); h.settle(500); h.shot("panel_emoji"); h.close() }
    @Test fun candidates() { val h = Harness(); h.type("shishi"); h.service.onExpand(); h.settle(500); h.shot("panel_cands"); h.service.onExpand(); h.settle(500); org.junit.Assert.assertNull(h.stage.panel); h.close() }
    @Test fun modes() { val h = Harness { theme = 2 }; h.service.onTool(dev.typemore.ime.ui.StripView.Tool.MODES); h.settle(500); h.shot("panel_modes_dark"); h.close() }
    /** Both hands, one hand, the whole width: the hand above the keys leads through all that the screen has room for. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun handGoesRound() { val h = Harness(); val at = Posture.of(h.app.resources.configuration); val seen = List(4) { Prefs.mode(at).also { h.service.onTool(dev.typemore.ime.ui.StripView.Tool.HAND); h.settle(400) } }; org.junit.Assert.assertEquals(listOf(Mode.SPLIT, Prefs.lastHand, Mode.FULL, Mode.SPLIT), seen); h.close() }
    @Test fun handGoesRoundOutside() { val h = Harness { setMode(Posture.OUTER_PORT, Mode.LEFT) }; val seen = List(4) { Prefs.mode(Posture.OUTER_PORT).also { h.service.onTool(dev.typemore.ime.ui.StripView.Tool.HAND); h.settle(400) } }; org.junit.Assert.assertEquals(listOf(Mode.LEFT, Mode.FULL, Mode.LEFT, Mode.FULL), seen); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun onlyCandidatesSplit() { val h = Harness { splitBar = false }; h.shot("bar_whole"); val g = h.keys.geometry!!; val l = g.cells.filter { it.half == 0 && it.key.letter != 0 }.maxOf { it.r }; val r = g.cells.filter { it.half == 1 && it.key.letter != 0 }.minOf { it.l }
        val tool = dev.typemore.ime.ui.StripView::class.java.getDeclaredMethod("toolX", Int::class.javaPrimitiveType).apply { isAccessible = true }; val xs = List(6) { tool.invoke(h.stage.strip, it) as Float }; val d = xs.zipWithNext { a, b -> b - a }; org.junit.Assert.assertEquals("evenly spread", d.min(), d.max(), 1f); org.junit.Assert.assertTrue(xs.any { it in l..r })
        h.stripTap(xs[0]); h.settle(400); org.junit.Assert.assertTrue(h.stage.panel is dev.typemore.ime.ui.EmojiPanel); h.service.closePanel(); h.settle(400)
        h.type("shishi"); h.shot("bar_whole_cands"); org.junit.Assert.assertEquals("", h.stripText((l + r) / 2)); org.junit.Assert.assertTrue(h.stripText(r + dev.typemore.ime.ui.dp(40f)).isNotEmpty())
        Prefs.splitBar = true; h.tap(h.code(dev.typemore.ime.layout.K.DEL)); repeat(8) { h.tap(h.code(dev.typemore.ime.layout.K.DEL)) }; h.settle(400); h.shot("bar_apart"); org.junit.Assert.assertTrue(List(6) { tool.invoke(h.stage.strip, it) as Float }.none { it in l..r }); h.close() }
    /** As Gboard has it: what is beside the space bar looks like a function key, except for the language key. */
    @Test fun colours() { val h = Harness(); fun on() = h.keys.geometry!!.cells.filter { h.keys.toned(it.key) }.map { it.key.label.ifEmpty { it.key.code.toString() } }.toSet()
        org.junit.Assert.assertEquals(setOf("-1", "-2", "-3", "?123", "，", "。"), on()); h.tap(h.code(dev.typemore.ime.layout.K.SYM)); h.settle(300); org.junit.Assert.assertEquals(setOf("=\\<", "-2", "-3", "拼音", "，", "."), on()); h.close()
        val t = Harness { scheme = 5; keyBorders = false }; org.junit.Assert.assertFalse(t.keys.toned(t.code(dev.typemore.ime.layout.K.LANG).key)); t.close() }
    @Test fun nineKeys() { val h = Harness { scheme = 5 }; h.type("7426"); h.shot("outer_t9"); h.close() }
    @Test fun symbolsDark() { val h = Harness { theme = 3 }; h.tap(h.code(dev.typemore.ime.layout.K.SYM)); h.settle(); h.shot("outer_sym_black"); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun glideTrail() { val h = Harness { lang = Lang.EN; setMode(Posture.INNER_LAND, Mode.FULL) }; h.glide("hello"); h.shot("inner_en"); h.close() }
}
