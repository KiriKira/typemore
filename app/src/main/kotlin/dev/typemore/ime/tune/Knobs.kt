package dev.typemore.ime.tune

import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.str
import dev.typemore.ime.ui.Pairs
import org.json.JSONObject
import java.util.Locale

/**
 * What a plan may set, each under a name of its own with a value in plain text. All of them are ordinary settings with their own switch elsewhere, except
 * for the costs of [Pairs]. [VERSION] counts up when a name or a value changes its meaning.
 */
object Knobs {
    const val VERSION = 1
    internal val FUZZY = listOf("zh=z", "ch=c", "sh=s", "n=l", "f=h", "r=l", "ang=an", "eng=en", "ing=in"); private val JAPANESE = listOf("never", "alone", "always"); private const val PAIR = "pair:"
    private val SWITCHES = listOf("typo_correction", "english_in_chinese", "touch_borders", "space_around_english", "word_prediction", "emoji_candidates", "english_autocorrect")
    /** Told to whoever makes a plan. */
    val GUIDE = "Settings and their values: " + FUZZY.joinToString(", ") { "fuzzy:$it" } + " (on|off; the two sounds count as the same in pinyin. It costs accuracy where it is not needed: only turn it on for sounds this person mixes up at least once in twenty times, see mixed_sounds, and turn it off when that hardly ever happens in 300 times); typo_correction (on|off; mistyped pinyin and neighbouring keys); english_in_chinese (on|off; English words among Chinese candidates); " +
        "japanese_in_chinese (never|alone|always; Japanese words while typing Chinese: not at all, only when typed on their own, in sentences too); touch_borders (on|off; the borders between keys move to where this person hits them); " +
        "space_around_english (on|off; automatic space between Chinese and English); word_prediction (on|off; next-word suggestions after committing); emoji_candidates (on|off; emoji among candidates); english_autocorrect (on|off; English typo auto-correction); " +
        "pair:XY (a number from -2 to 2; X is the letter key that was hit, Y the neighbouring one that was meant; below 0 makes Y likelier, 0 is neutral). A pair needs evidence: only set it for pairs in the mistyped list, about -0.3 for 3 times, -1 for 20 or more, and never beyond -1 without a very clear pattern."

    val names get() = FUZZY.map { "fuzzy:$it" } + SWITCHES + "japanese_in_chinese"
    /** The value of [name] now, null if there is no such thing. */
    fun get(name: String): String? = when {
        name.startsWith("fuzzy:") -> FUZZY.indexOf(name.substring(6)).takeIf { it >= 0 }?.let { onOff(Prefs.fuzzy shr it and 1 == 1) }
        name == "typo_correction" -> onOff(Prefs.typos); name == "english_in_chinese" -> onOff(Prefs.mixEnglish); name == "touch_borders" -> onOff(Prefs.adapt)
        name == "space_around_english" -> onOff(Prefs.pangu); name == "word_prediction" -> onOff(Prefs.predict); name == "emoji_candidates" -> onOff(Prefs.emojiCands); name == "english_autocorrect" -> onOff(Prefs.autocorrect)
        name == "japanese_in_chinese" -> JAPANESE.getOrElse(Prefs.japanese) { JAPANESE[1] }
        pair(name) != null -> number(Pairs.read()[pair(name)] ?: 0f)
        else -> null }
    /** [value] the way [get] would say it, null if [name] cannot have it. */
    fun fit(name: String, value: String): String? { val v = value.trim().lowercase(); return when {
        get(name) == null -> null
        name == "japanese_in_chinese" -> v.takeIf { it in JAPANESE }
        pair(name) != null -> v.toFloatOrNull()?.takeIf { it.isFinite() && it >= -Pairs.MOST && it <= Pairs.MOST }?.let(::number)
        else -> when (v) { "on", "true" -> "on"; "off", "false" -> "off"; else -> null } } }
    fun set(name: String, value: String) { val v = fit(name, value) ?: return; val on = v == "on"; when {
        name.startsWith("fuzzy:") -> { val b = 1 shl FUZZY.indexOf(name.substring(6)); Prefs.fuzzy = if (on) Prefs.fuzzy or b else Prefs.fuzzy and b.inv() }
        name == "typo_correction" -> Prefs.typos = on; name == "english_in_chinese" -> Prefs.mixEnglish = on; name == "touch_borders" -> Prefs.adapt = on
        name == "space_around_english" -> Prefs.pangu = on; name == "word_prediction" -> Prefs.predict = on; name == "emoji_candidates" -> Prefs.emojiCands = on; name == "english_autocorrect" -> Prefs.autocorrect = on
        name == "japanese_in_chinese" -> Prefs.japanese = JAPANESE.indexOf(v)
        else -> Prefs.pairs = Pairs.write(Pairs.read() + (pair(name)!! to v.toFloat())) } }
    private fun pair(name: String) = name.takeIf { it.startsWith(PAIR) && it.length == PAIR.length + 2 }?.substring(PAIR.length)?.takeIf { Pairs.beside(it[0], it[1]) }
    private fun onOff(b: Boolean) = if (b) "on" else "off"
    private fun number(f: Float) = "%.2f".format(Locale.ROOT, f).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }

    /** All of it as it is now. */
    fun now() = JSONObject().put("version", VERSION).put("settings", JSONObject().also { o -> for (n in names) o.put(n, get(n)); for ((k, v) in Pairs.read()) o.put(PAIR + k, number(v)) })
    /** For the user, in the words of the settings. */
    fun title(name: String): String = pair(name)?.let { str(S.tune_pair, it[0].toString(), it[1].toString()) } ?: when {
        name.startsWith("fuzzy:") -> str(S.tune_fuzzy, SettingsScreen.FUZZY[FUZZY.indexOf(name.substring(6))])
        name == "typo_correction" -> str(S.typos); name == "english_in_chinese" -> str(S.mix_english); name == "touch_borders" -> str(S.adapt)
        name == "space_around_english" -> str(S.pangu); name == "word_prediction" -> str(S.predict); name == "emoji_candidates" -> str(S.emoji_cands); name == "english_autocorrect" -> str(S.autocorrect)
        else -> str(S.japanese) }
    fun say(name: String, value: String): String = if (pair(name) != null) value.toFloat().let { if (it == 0f) str(S.tune_pair_none) else str(if (it < 0) S.tune_pair_more else S.tune_pair_less, number(kotlin.math.abs(it))) } else when (value) { "on" -> str(S.tune_on); "off", "never" -> str(S.off); "alone" -> str(S.japanese_alone); else -> str(S.japanese_always) }
}
