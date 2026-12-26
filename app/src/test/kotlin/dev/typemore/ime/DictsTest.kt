package dev.typemore.ime

import dev.typemore.ime.engine.Dicts
import dev.typemore.ime.ui.StripView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** First start after installing: the dictionaries still have to be unpacked. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class DictsTest {
    @get:Rule val tmp = TemporaryFolder(); private val usual = Dicts.testDir; private val app get() = RuntimeEnvironment.getApplication()
    @After fun restore() { Dicts.testDir = usual }
    private fun prompt(h: Harness) = StripView::class.java.getDeclaredField("prompt").apply { isAccessible = true }.get(h.stage.strip) as StripView.Prompt?
    private fun sum(f: File) = MessageDigest.getInstance("SHA-256").let { m -> f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; m.update(b, 0, n) } }; m.digest().joinToString("") { "%02x".format(it) }.take(12) }

    @Test fun unpacksExactly() {
        val dir = tmp.newFolder(); Dicts.testDir = dir; val t = System.nanoTime()
        for (n in listOf("zh", "moe", "jp", "en", "ja")) { val f = Dicts.await(app, n)!!; assertEquals(f.name, "$n-${sum(f)}.bin") }
        println("unpacked in ${(System.nanoTime() - t) / 1000000} ms with hashing"); assertEquals(5, dir.list()!!.size)
        assertNull("nobody asked for it", Dicts.find(app, "hant")); val f = Dicts.await(app, "hant")!!; assertEquals(f.name, "hant-${sum(f)}.bin"); assertEquals(6, dir.list()!!.size)
    }
    @Test fun keysWaitForTheDictionary() {
        val h = Harness { lang = Lang.EN; jaRomaji = false }; Dicts.testDir = tmp.newFolder()
        TypingAccess.language(h, Lang.JA); val waiting = System.nanoTime(); while (prompt(h) == null && System.nanoTime() - waiting < 5e9) { Thread.sleep(2); shadowOf(android.os.Looper.getMainLooper()).idle() }
        assertTrue(prompt(h)?.text.orEmpty(), "准备词库" in prompt(h)!!.text); assertNull(Dicts.find(app, "ja")); for (k in listOf("あ", "か")) h.tap(h.cell(k)); h.settle()
        assertEquals("あか", h.text); assertNull(prompt(h)); assertTrue(h.stage.strip.showingCands); h.close()
    }
    @Test fun fullDisk() {
        val h = Harness { lang = Lang.EN; jaRomaji = false }; val blocked = tmp.newFile(); Dicts.testDir = File(blocked, "dict")
        TypingAccess.language(h, Lang.JA); h.settle(); assertTrue(prompt(h)?.text.orEmpty(), "存储空间不足" in prompt(h)!!.text); h.shot("dict_full")
        h.tap(h.cell("あ")); h.settle(); assertEquals("あ", h.text) // still a keyboard, only without conversion
        TypingAccess.language(h, Lang.EN); h.settle(); TypingAccess.language(h, Lang.JA); h.settle(); blocked.delete(); prompt(h)!!.actions.single().second(); h.settle(); assertNull(prompt(h))
        h.tap(h.cell("か")); h.settle(); assertTrue(h.stage.strip.showingCands); h.close()
    }
}
private object TypingAccess { fun language(h: Harness, l: Int) { h.service.javaClass.getDeclaredMethod("setLang", Int::class.java).apply { isAccessible = true }.invoke(h.service, l) } }
