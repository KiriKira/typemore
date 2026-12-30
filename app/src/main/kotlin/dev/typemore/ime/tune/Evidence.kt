package dev.typemore.ime.tune

import dev.typemore.ime.Lang
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.ime.Habits
import dev.typemore.ime.str
import dev.typemore.ime.ui.Pairs
import dev.typemore.ime.ui.TouchModel
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the counts kept on the phone say by themselves: which keys are missed, which sounds are mixed up and which are not. It takes no language model to
 * compare numbers, and what is found here has always happened often enough. See docs/ai-tuning.md for how the limits were measured.
 */
object Evidence {
    class Found(/** Of [Knobs]. */ val name: String, val value: String, val why: String)
    /** Learned words that may be seen, before anybody guesses from them what a person writes about. */ const val WORDS = 50
    /** Fewer times than this may be chance. */ private const val SLIPS = 3; private const val MOST = 12; private const val KEYS = 1500; private const val SYLLABLES = 500
    /** A pair of sounds is worth it from one in twenty on, and only costs accuracy when it is hardly ever needed. */
    private const val CHANCES = 40; private const val MIXED = 5; private const val SHARE = .05f; private const val UNUSED = 300; private const val HARDLY = 1f / 300

    fun found(): List<Found> {
        // Whoever has taken it back once knows better.
        val undone = Plans.log.filter { it.undone }.flatMap { d -> d.plan.of(Plan.What.SET).map { it.name to it.value } }.toSet()
        val out = ArrayList<Found>(); val set = Pairs.read()
        for ((k, n) in TouchModel.slips().entries.filter { it.value >= SLIPS && it.key / TouchModel.KEYS < 26 && it.key % TouchModel.KEYS < 26 }.sortedByDescending { it.value }.take(MOST)) {
            val p = TouchModel.name(k / TouchModel.KEYS) + TouchModel.name(k % TouchModel.KEYS); if (!Pairs.beside(p[0], p[1])) continue
            val to = -.3f - .7f * minOf(1f, (n - SLIPS) / 17f); if ((set[p] ?: 0f) > to + .15f) Knobs.fit("pair:$p", "$to")?.let { out += Found("pair:$p", it, str(S.tune_why_slip, n)) }
        }
        val s = Habits.sounds()
        if (Prefs.languages.any(Lang::han)) for ((i, f) in Knobs.FUZZY.withIndex()) { val on = Prefs.fuzzy shr i and 1 == 1; val seen = s.seen[i]; val mixed = s.mixed[i]
            val to = if (!on && seen >= CHANCES && mixed >= MIXED && mixed >= seen * SHARE) "on" else if (on && seen >= UNUSED && mixed <= seen * HARDLY) "off" else continue
            out += Found("fuzzy:$f", to, str(S.tune_why_sound, seen, mixed)) }
        return out.filter { (it.name to it.value) !in undone }
    }

    /** What it is still too early for, and about how many more characters that takes; null if there is enough of everything. [words]: how many learned ones may be seen. */
    fun early(words: Int): String? {
        val l = ArrayList<Pair<Int, Int>>(); val keys = Habits.over(Habits.DAYS).keys
        if (Prefs.languages.any { !Lang.han(it) } || Posture.entries.any { Prefs.scheme(it) != NINE }) if (keys < KEYS) l += S.tune_look_slips to (KEYS - keys) / 3
        val n = Habits.sounds().syllables; if (Prefs.languages.any(Lang::han) && n < SYLLABLES) l += S.tune_look_sounds to SYLLABLES - n
        if (words < WORDS) l += S.tune_look_fields to (WORDS - words) * 8
        return if (l.isEmpty()) null else str(S.tune_early, l.joinToString(str(S.tune_and)) { str(it.first) }, (l.maxOf { it.second } + 99) / 100 * 100)
    }
    private const val NINE = 5

    /** The counts of [Habits.sounds], for a model. */
    internal fun sounds(): JSONArray { val s = Habits.sounds(); return JSONArray(Knobs.FUZZY.indices.filter { s.seen[it] > 0 }.map { JSONObject().put("pair", Knobs.FUZZY[it]).put("typed", s.seen[it]).put("mixed_up", s.mixed[it]) }) }
    internal fun json() = JSONArray(found().map { JSONObject().put("name", it.name).put("value", it.value).put("why", it.why) })
}
