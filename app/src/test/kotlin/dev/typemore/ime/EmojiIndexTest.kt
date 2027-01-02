package dev.typemore.ime

import dev.typemore.ime.ui.EmojiIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class EmojiIndexTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun index(vararg rows: String) = EmojiIndex(app, rows.asList())

    @Test fun exactNameBeforeKeywordsAndEveryTermMustMatch() {
        val i = index("😺", "🐱", "🐈", "🐕")
        assertEquals(listOf("🐈", "😺", "🐱"), i.find("  CAT "))
        assertEquals(listOf("🐱", "😺"), i.find("Cat  FACE"))
        assertEquals(listOf("🐱"), i.find("faC kitT"))
        assertTrue(i.find("cat puppy").isEmpty())
        assertTrue(i.find("  ").isEmpty())
    }

    @Test fun mixedLanguagesAndSubstrings() {
        val i = index("🤖", "🚀", "🧋", "🇨🇳")
        for (q in listOf("机器人", "機器人", "ロボット", "ぼっ", "器人 monST")) assertEquals(q, listOf("🤖"), i.find(q))
        assertEquals(listOf("🧋"), i.find("珠奶 bob"))
        assertEquals(listOf("🇨🇳"), i.find("flag 中國"))
        assertTrue(i.find("ロボット犬").isEmpty())
        assertTrue(i.find("obo").isEmpty())
    }

    @Test fun wholeKeywordsBeforePartsOfOthers() {
        // The first of each in picker order has the word only inside another: 开心 and 花痴.
        assertEquals(listOf("❤️", "😄"), index("😄", "❤️").find("心"))
        assertEquals(listOf("🌸", "😍"), index("😍", "🌸").find("花"))
        assertEquals(listOf("🌸", "😍"), index("😍", "🌸").find("hua", "花"))
    }

    @Test fun wordsOfOurOwn() {
        for ((q, e) in listOf("点赞" to "👍", "點讚" to "👍", "狗头" to "🐶", "吃瓜" to "🍉", "爱心" to "❤️")) assertEquals(q, e, index("👍", "❤️", "🐶", "🍉").find(q).single())
    }

    @Test fun oneEnglishEditBelowLiteralMatches() {
        val i = index("🥵", "❤️", "🐈")
        // The first face in picker order has 'heat' but not 'heart'.
        assertEquals(listOf("❤️", "🥵"), i.find("heart"))
        for (q in listOf("hart", "hearrt", "heort", "haert")) assertEquals(q, listOf("❤️"), i.find(q))
        for (q in listOf("hxxrt", "cta", "caat")) assertTrue(q, i.find(q).isEmpty())
    }

    @Test fun previewIsAnAlternativeWholeQuery() {
        val i = index("🍎", "🍏", "🐕")
        assertEquals(listOf("🍏"), i.find("red dog", "青蘋果"))
        assertEquals(listOf("🍎", "🍏"), i.find("red apple", "青蘋果"))
        assertEquals(listOf("🍎", "🍏"), i.find("apple", "苹果"))
    }

    @Test fun onlySupportedRowsWithTheirOriginalVariants() {
        val row = app.assets.open("emoji.txt").bufferedReader().useLines { lines -> lines.first { it.startsWith("👨‍🚒\t") } }
        val i = index(row, "(^^)")
        assertEquals(listOf(row), i.find("fire", "消防員"))
        assertTrue(i.find("face").isEmpty())
    }
}
