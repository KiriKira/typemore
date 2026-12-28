package dev.typemore.ime.tune

import android.content.Context
import dev.typemore.ime.Prefs
import dev.typemore.ime.engine.Books
import dev.typemore.ime.engine.Native
import dev.typemore.ime.ime.TypemoreService

/**
 * Which of the learned words a language model may see: never numbers and addresses on the net, nor what was typed only once; names of people and places only if
 * the user says so; and nothing the user took out. The same goes for a program on the network.
 */
object Share {
    class Word(val kind: String, val key: String, val text: String, val times: Float, /** Looks like the name of a person or a place. */ val doubt: Boolean) { val id get() = "$kind\t$text"; val on get() = Plans.choice(id) ?: !doubt }
    const val ONCE = 1.5f
    private val NET = Regex("(?i)\\d{4,}|@|://|www\\.|[a-z0-9-]\\.(com|net|org|cn|io|jp|tw|hk|dev|app|me|co|gov|edu)\\b|^[+\\d][\\d\\s().-]{4,}$")
    private const val SURNAMES = "王李张刘陈杨黄赵吴周徐孙马朱胡郭何高林罗郑梁谢宋唐许韩冯邓曹彭曾肖田董袁潘于蒋蔡余杜叶程苏魏吕丁任沈姚卢姜崔钟谭陆汪范金石廖贾夏韦付方白邹孟熊秦邱江尹薛闫段雷侯龙史陶黎贺顾毛郝龚邵万钱严覃武戴莫孔向汤張劉陳楊黃趙吳孫馬羅鄭謝許韓馮鄧蕭葉蘇魏呂盧鍾譚陸賈韋鄒龍賀顧龔萬錢嚴湯阿小老"
    private val DOUBLE = listOf("欧阳", "司马", "上官", "诸葛", "东方", "皇甫", "尉迟", "公孙", "慕容", "司徒", "歐陽", "司馬", "諸葛", "東方", "尉遲", "公孫")
    private val PLACE = Regex("..+(省|市|区|县|镇|乡|村|路|街|道|巷|弄|号|楼|栋|幢|室|单元|小区|花园|公寓|大厦|苑|广场|學校|学校|大学|大學|中学|中學|小学|小學|公司|區|縣|鎮|鄉|號|樓|棟|單元|小區|花園|大廈|廣場|都|府|県|町|丁目|番地|駅)$")
    /** Only for words the app does not come with. */
    internal fun doubtful(kind: String, w: String): Boolean = when (kind) {
        "abc" -> w.any { it.isUpperCase() } && !w.all { it.isUpperCase() || it.isDigit() }
        "ja" -> PLACE.matches(w) || w.length in 2..5 && w.all { it in '\u4e00'..'\u9fff' || it == '々' }
        else -> PLACE.matches(w) || w.length in 2..3 && w[0] in SURNAMES || w.length in 3..4 && DOUBLE.any(w::startsWith) }
    internal fun net(w: String) = NET.containsMatchIn(w)

    /** All that may be looked at, the most used first, as last saved; not on the main thread. */
    fun read(c: Context): List<Word> { val wait = java.util.concurrent.CountDownLatch(1); TypemoreService.saved { wait.countDown() }; wait.await(10, java.util.concurrent.TimeUnit.SECONDS)
        val l = Native.learned(c.filesDir.path, "", Int.MAX_VALUE).lines().map { it.split('\t') }.filter { it.size == 4 && !it[0].startsWith("!") && (it[3].toFloatOrNull() ?: 0f) >= ONCE && !net(it[2]) }.take(Prefs.tuneMost)
        val own = Native.shipped(Books.dicts(c), l.joinToString("\n") { it.joinToString("\t") }); return l.mapIndexed { i, w -> Word(w[0], w[1], w[2], w[3].toFloat(), own.getOrNull(i) != '1' && doubtful(w[0], w[2])) } }
}
