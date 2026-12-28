package dev.typemore.ime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Holding a candidate takes it apart, so that what is right of it can stay. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class DivideTest {
    private lateinit var h: Harness
    private fun open(p: Prefs.() -> Unit = {}): Harness { h = Harness { lang = Lang.ZH; p() }; return h }
    @After fun close() { if (::h.isInitialized) h.close() }

    @Test fun keepsTheFirstHalf() { open().run {
        type("woyongpythonxiedaima"); val all = cands(); assertEquals("我用Python写代码", all[0]); shot("divide-0"); stripHold(stripAt(all[0])); assertTrue(stage.strip.dividing); shot("divide-1")
        stripTap(stripAt("Python")); assertFalse(stage.strip.dividing); assertTrue(Prefs.divideKnown); assertEquals("我用Pythonxie'dai'ma", text); assertEquals("写代码", cands()[0]); shot("divide-2")
        type(" "); assertEquals("我用 Python 写代码", text); type("jintianwanshang"); stripHold(stripAt("今天晚上")); shot("divide-3"); stripTap(stripAt("上")); assertEquals("the last piece is all of it", "我用 Python 写代码今天晚上", text) } }
    @Test fun canBeLeft() { open().run {
        type("jintianwanshang"); val all = cands(); val x = stripAt(all[0]); stripHold(x); stripTap(stage.strip.width - 20f); assertFalse(stage.strip.dividing); assertEquals(all, cands()); assertEquals(all[0], stripText(x)); assertEquals("jin'tian'wan'shang", text)
        // The next key ends it as well, and a candidate that is one character has nothing to divide.
        stripHold(x); type("c"); assertFalse(stage.strip.dividing); type(" "); type("wo"); stripHold(stripAt("我")); assertFalse(stage.strip.dividing); assertTrue(stage.strip.prompting) } }
    @Test fun canStillBeForgotten() { open().run {
        type("shishi"); val t = cands()[1]; assertEquals(2, t.length); stripHold(stripAt(t)); stripTap(30f); assertFalse(stage.strip.dividing); assertTrue(stage.strip.prompting); shot("divide-forget"); stripTap(stage.strip.width - 170f); assertFalse(cands().toString(), t in cands()) } }
    /** The entries of a password manager wait for an empty strip, also when a candidate is taken apart. */
    @Test fun beforeTheEntriesOfAPasswordManager() { open().run {
        stage.strip.filled = true; assertTrue(stage.strip.filling); type("jintianwanshang"); assertFalse(stage.strip.filling); stripHold(stripAt("今天晚上")); assertTrue(stage.strip.dividing); assertFalse(stage.strip.filling)
        assertTrue(stage.strip.showingCands); stripTap(stripAt("天")); assertTrue(text, text.startsWith("今天wan")) } }
    /** The syllables above the keyboard step back while one is taken apart, and what was kept can be pointed at. */
    @Test fun besideTheSyllables() { open { pinyinLine = true }.run {
        fun line() = stage.spelling.visibility == android.view.View.VISIBLE
        type("jintianwanshangchifan"); assertTrue(line()); shot("divide-line-0"); val x = stripAt("今天晚上吃饭"); stripHold(x); assertTrue(stage.strip.dividing); assertFalse(line()); shot("divide-line-1"); stripTap(stage.strip.width - 20f); assertFalse(stage.strip.dividing); assertTrue(line()); shot("divide-line-2")
        stripHold(x); stripTap(stripAt("上")); assertTrue(text, text.startsWith("今天晚上chi")); shot("divide-line-3")
        service.onPoint(1); settle(); assertTrue(text, text.startsWith("jin'tian'wan")); type("nian"); assertEquals("今年晚上吃饭", cands()[0]); shot("divide-line-4") } }
    @Test fun inTraditional() { open { langs = 9; lang = Lang.HANT }.run {
        type("womenmingtianyiqiquchifan"); val t = cands()[0]; assertEquals("我們明天一起去吃飯", t); stripHold(stripAt(t)); assertTrue(stage.strip.dividing); stripTap(stripAt("們")); assertTrue(text, text.startsWith("我們ming")) } }
    /** One-handed, the buttons are beside the keys and the strip has none on its left, but the bin is still there. The keys of an app wait as well. */
    @Test fun besideTheRail() { open { setMode(Posture.OUTER_PORT, Mode.RIGHT) }.run {
        assertTrue(stage.strip.railed); type("jintianwanshang"); val t = cands()[0]; stripHold(stripAt(t)); assertTrue(stage.strip.dividing); shot("divide-rail"); stripTap(stripAt("天")); assertTrue(text, text.startsWith("今天wan"))
        stage.strip.keyed = true; type("shishi"); stripHold(stripAt(cands()[0])); assertTrue(stage.strip.dividing); assertFalse(stage.strip.keying); assertTrue(stage.strip.showingCands); stripTap(30f); assertFalse(stage.strip.dividing); assertTrue("the bin asks first", stage.strip.prompting) } }
    @Test fun onASplitKeyboard() { open { setMode(Posture.OUTER_PORT, Mode.SPLIT) }.run {
        type("jintianwanshangwomenyiqiquchifan"); val t = cands()[0]; stripHold(stripAt(t)); assertTrue(stage.strip.dividing); shot("divide-split"); stripTap(stripAt("天")); assertTrue(text, text.startsWith("今天wan")) } }
}
