package dev.hayate.ime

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
