package dev.typemore.ime

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

const val OUTER = "w411dp-h891dp-port-420dpi"; const val INNER = "w840dp-h880dp-land-360dpi"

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
    @Test fun nineKeys() { val h = Harness { scheme = 5 }; h.type("7426"); h.shot("outer_t9"); h.close() }
    @Test fun symbolsDark() { val h = Harness { theme = 3 }; h.tap(h.code(dev.typemore.ime.layout.K.SYM)); h.settle(); h.shot("outer_sym_black"); h.close() }
    @Test @Config(sdk = [34], qualifiers = INNER) fun glideTrail() { val h = Harness { lang = Lang.EN; setMode(Posture.INNER_LAND, Mode.FULL) }; h.glide("hello"); h.shot("inner_en"); h.close() }
}
