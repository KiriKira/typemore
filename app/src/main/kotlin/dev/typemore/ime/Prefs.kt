package dev.typemore.ime

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import kotlin.reflect.KProperty
import dev.typemore.ime.R.string as S

/** Which screen the keyboard is on. Every screen remembers its own mode, height, layout and input scheme. */
enum class Posture(val id: String, val inner: Boolean, val land: Boolean, private val label: Int) {
    OUTER_PORT("op", false, false, S.posture_op), OUTER_LAND("ol", false, true, S.posture_ol),
    INNER_PORT("ip", true, false, S.posture_ip), INNER_LAND("il", true, true, S.posture_il);

    val title get() = str(label)

    companion object {
        fun of(c: Configuration): Posture {
            val inner = c.smallestScreenWidthDp >= 560; val land = c.screenWidthDp > c.screenHeightDp
            return if (inner) (if (land) INNER_LAND else INNER_PORT) else if (land) OUTER_LAND else OUTER_PORT
        }
    }
}

object Mode { const val FULL = 0; const val SPLIT = 1; const val LEFT = 2; const val RIGHT = 3; const val FLOAT = 4
    private val labels = intArrayOf(S.mode_full, S.mode_split, S.mode_left, S.mode_right, S.mode_float); val names get() = labels.map { str(it) } }

/** How pinyin is typed, in the order the engine counts them. */
object Schemes { private val labels = intArrayOf(S.scheme_full, S.scheme_flypy, S.scheme_natural, S.scheme_ms, S.scheme_sogou, S.scheme_t9); val names get() = labels.map { str(it) } }

object Lang { const val ZH = 0; const val EN = 1; const val JA = 2; const val HANT = 3; val names = arrayOf("中文", "English", "日本語", "繁體中文"); val short = arrayOf("中", "En", "あ", "繁")
    fun han(l: Int) = l == ZH || l == HANT
    /** The language whose keyboard and settings [l] uses: both kinds of Chinese are typed the same way, only the words differ. */
    fun base(l: Int) = if (l == HANT) ZH else l }

/** The kinds of keyboard that letters are typed on. Each has a layout of its own, and sizes too if that is wanted. */
enum class Form(val id: String, val lang: Int) { PINYIN("zh", Lang.ZH), NINE("t9", Lang.ZH), ZHUYIN("zhuyin", Lang.HANT), ENGLISH("en", Lang.EN), ROMAJI("ja", Lang.JA), KANA("kana", Lang.JA);
    companion object { fun of(l: Int, p: Posture) = when { l == Lang.EN -> ENGLISH; l == Lang.JA -> if (Prefs.jaRomaji) ROMAJI else KANA; Prefs.zhuyin(l) -> ZHUYIN; Prefs.scheme(p) == 5 -> NINE; else -> PINYIN } } }

object Prefs {
    lateinit var sp: SharedPreferences; private set
    var foldable = false; private set
    /** Which settings there are, and whether each is on or off (b), a whole number (i), a time (l) or text (s). */ val kinds = HashMap<String, Char>()

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("typemore", Context.MODE_PRIVATE)
        upgrade()
        foldable = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        if (guide == 0) start(ctx)
    }
    /** Whether the guide through the first settings is still to come: only for those who are new here, not after an update. */ var guide by I("guide", 0); const val GUIDE_DUE = 1; const val GUIDE_DONE = 2
    /** The version whose news were last seen, or that this began with; empty for whoever comes from a version that did not keep it. See settings/News. */ var news by S("news", "")
    fun version(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    private fun fresh(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } }.getOrDefault(false)
    /** The first time this version or a later one runs. To someone new nothing is news. */
    internal fun start(ctx: Context) { val new = fresh(ctx); first(new); if (new) news = version(ctx) }
    /** Up to version 0.2.2 a folded phone started with one hand on the right. Whoever has been typing that way since keeps it. */
    internal fun first(new: Boolean) { guide = if (new) GUIDE_DUE else GUIDE_DONE; val k = "mode_${Posture.OUTER_PORT.id}"; if (!new && foldable && k !in sp) sp.edit().putInt(k, Mode.RIGHT).apply() }
    internal fun upgrade() { twins(); homes() }
    /** Up to version 0.1.9 the language to translate into was set once and for all, now it goes with the default language. */
    private fun homes() { val l = sp.getString("tr_mine", null) ?: return; trHome(languages[0], l); sp.edit().remove("tr_mine").apply() }
    /** Up to version 0.1.9 there was one switch for what was copied and one for passwords. Whoever had either on keeps it on. */
    private fun twins() { val old = listOf("twin_clip", "twin_fills"); if (old.none { it in sp }) return; val on = old.any { sp.getBoolean(it, false) }; sp.edit().apply { old.forEach { remove(it) }; putBoolean("twin", on) }.apply() }

    class B(private val k: String, private val d: Boolean) { init { kinds[k] = 'b' }; operator fun getValue(o: Any?, p: KProperty<*>) = sp.getBoolean(k, d); operator fun setValue(o: Any?, p: KProperty<*>, v: Boolean) = sp.edit().putBoolean(k, v).apply() }
    class I(private val k: String, private val d: Int) { init { kinds[k] = 'i' }; operator fun getValue(o: Any?, p: KProperty<*>) = sp.getInt(k, d); operator fun setValue(o: Any?, p: KProperty<*>, v: Int) = sp.edit().putInt(k, v).apply() }
    class L(private val k: String) { init { kinds[k] = 'l' }; operator fun getValue(o: Any?, p: KProperty<*>) = sp.getLong(k, 0); operator fun setValue(o: Any?, p: KProperty<*>, v: Long) = sp.edit().putLong(k, v).apply() }
    class S(private val k: String, private val d: String) { init { kinds[k] = 's' }; operator fun getValue(o: Any?, p: KProperty<*>) = sp.getString(k, d)!!; operator fun setValue(o: Any?, p: KProperty<*>, v: String) = sp.edit().putString(k, v).apply() }

    // languages
    /** Japanese names and words while typing Chinese: 0 never, 1 in front when typed on their own, 2 in sentences too. */ var japanese by I("zh_japanese", 1)
    var langs by I("langs", 7); /** The one in use. */ var lang by I("lang", 0); /** The same where the address of a page is typed. */ var uriLang by I("uri_lang", Lang.EN); private var langOrder by S("lang_order", "")
    /** All of them, in the order chosen; what a later version adds comes last. */
    var order: List<Int> get() = langOrder.mapNotNull { it.digitToIntOrNull() }.filter { it in Lang.names.indices }.let { (it + Lang.names.indices).distinct() }; set(v) { langOrder = v.joinToString("") }
    fun enabled(l: Int) = langs shr l and 1 == 1
    /**
     * Whoever switches on traditional Chinese wants to write it, so whichever of the two comes on last, it stands in front of the simplified one:
     * behind it, the keyboard would go on in simplified characters and start with them every time. Dragging still puts them the other way round.
     */
    fun enable(l: Int, on: Boolean) {
        val was = order; val v = was.toMutableList(); val both = on && Lang.han(l) && enabled(if (l == Lang.ZH) Lang.HANT else Lang.ZH)
        if (both && v.indexOf(Lang.HANT) > v.indexOf(Lang.ZH)) { v -= l; v.add(if (l == Lang.HANT) v.indexOf(Lang.ZH) else v.indexOf(Lang.HANT) + 1, l) }
        sp.edit().apply { if (v != was) putString("lang_order", v.joinToString("")); putInt("langs", if (on) langs or (1 shl l) else langs and (1 shl l).inv()) }.apply()
    }
    /** Writes the other kind of Chinese, [to], in the place of the one that is switched on, if only that one is. */
    fun swapHan(to: Int) { val was = if (to == Lang.ZH) Lang.HANT else Lang.ZH; if (enabled(to) || !enabled(was)) return; sp.edit().putString("lang_order", order.map { if (it == to) was else if (it == was) to else it }.joinToString("")).putInt("langs", langs or (1 shl to) and (1 shl was).inv()).apply() }
    /** What the language key goes through. The keyboard starts with the first one. */
    val languages get() = order.filter(::enabled).ifEmpty { listOf(Lang.ZH) }
    /** For the screens that none was chosen for: up to version 0.2.0 there was one for all of them. */ var scheme by I("scheme", 0)
    var fuzzy by I("fuzzy", 0); var typos by B("typos", true)
    /** Whether traditional Chinese is typed in zhuyin, whatever the scheme. */ var zhuyin by B("zhuyin", false); fun zhuyin(l: Int) = l == Lang.HANT && zhuyin
    fun scheme(p: Posture) = sp.getInt("scheme_${p.id}", scheme); fun setScheme(p: Posture, v: Int) = sp.edit().putInt("scheme_${p.id}", v).apply()
    /** What the engine takes the keys for: [scheme], or zhuyin. */ fun scheme(l: Int, p: Posture) = if (zhuyin(l)) 6 else scheme(p)
    var mixEnglish by B("mix_en", true); var pangu by B("pangu", true); var emojiCands by B("emoji_cands", true); /** Domains for mail addresses and parts of those of pages among the candidates, and the domains and sites that were used. See ime/Mails and ime/Sites. */ var mails by B("mails", true); var mailDomains by S("mail_domains", ""); var sites by S("sites", ""); var predict by B("predict", true)
    var learn by B("learn", true); var autocorrect by B("autocorrect", true); var autocap by B("autocap", true); var doubleSpace by B("double_space", true)
    var jaRomaji by B("ja_romaji", true); var inlinePreedit by B("inline_preedit", true)
    /** The pinyin above the keyboard, see ui/Spelling. */ var pinyinLine by B("pinyin_line", false)
    // feel
    var glide by B("glide", true); var trail by B("trail", true); var preview by B("preview", true); var hints by B("hints", true); var numberRow by B("number_row", false)
    var haptic by I("haptic", 1); var sound by B("sound", false); var longPressMs by I("long_press", 300)
    var theme by I("theme", 0); var dynamicColor by B("dynamic", true); var keyBorders by B("borders", true)
    /** Which of ui/Looks, or empty; and the ones made here. */ var look by S("look", ""); var looks by S("looks", "[]")
    /** One-handed, the buttons are beside the keys instead of above them. */ var rail by B("rail", true)
    /** Which of ui/Girls. */ var girl by I("girl", 0)
    // hands
    var dupKeys by B("dup_keys", true); var splitSpace by B("split_space", false)
    /** Experimental: tapping twice between the halves opens a touchpad for the cursor. See ui/Pad. */ var pad by B("pad", false)
    /** Whether a sentence was ever selected with it: until then it says how. */ var padKnown by B("pad_known", false)
    /** Above a split keyboard: whether more than the candidates keeps to the two halves, and then what is there for either thumb. */
    var splitBar by B("split_bar", true); var twin by B("twin", false)
    /** The half that has the entries of a password manager while the other one can call them over. */
    var fillsRight by B("fills_right", false)
    var flickHand by B("flick_hand", true); /** 0 to 100: how hard a flick has to be. */ var flickLevel by I("flick_level", 17); var walkAssist by B("walk_assist", true)
    /** The buttons above the keys, by the names of ui/StripView.Tool; empty for those it comes with. */ var tools by S("tools", "")
    /** What was last put around selected text: Chinese or Japanese, and any other. */ var wrapWide by S("wrap_wide", "（）"); var wrapPlain by S("wrap_plain", "()")
    // clipboard
    var clip by B("clip", true); var clipImages by B("clip_images", true); var clipSensitive by B("clip_sensitive", true); var clipDays by I("clip_days", 0); var clipSuggest by B("clip_suggest", true)
    /** What a password manager has for the field, in the candidate strip. */
    var fills by B("fills", true)
    /** Codes out of text messages and mail, there too. Does nothing until the system allows it, see code/Codes. */
    var codes by B("codes", true)
    /** See ime/Habits. */ var days by S("touch_days", ""); var sounds by S("touch_sounds", "")
    /** The borders between keys go by where they are really hit. See ui/TouchModel. */ var adapt by B("adapt", true)
    /** See ui/Pairs. */ var pairs by S("pairs", "")
    /** How many of the learned words may be shown to a language model at most, which model that is and how long it thinks (0 to 2). See tune/. */ var tuneMost by I("tune_most", 300); var tuneModel by L("tune_model"); var tuneLevel by I("tune_level", 1)
    /** She turns up in more places than the space bar. */ var moe by B("moe", false)
    /** What is different in some apps, see [dev.typemore.ime.ime.Apps], and the languages they were left in. */ var apps by S("apps", ""); var appsLeft by S("apps_left", "")
    /** Apps they are read from besides those for text messages and mail, and which of these they are not; names of packages with spaces between. */ var codesAlso by S("codes_also", ""); var codesNot by S("codes_not", "")
    /** Minutes that passwords and pictures stay. */
    var clipBrief by I("clip_brief", 10); var clipShots by B("clip_shots", true); var shotsHint by B("shots_hint", true)
    /** When the last clip that was looked at was copied, and which picture was looked at last. */
    var clipSeen by L("clip_seen"); var shotSec by L("shot_sec"); var shotId by L("shot_id")
    /** Whether links are cleaned, and whether short ones are followed for it; ids of the rules built in that are not wanted, and the ones made here. See clip/Links. */
    var links by B("links", true); var linksExpand by B("links_expand", true); var linksOff by S("links_off", ""); var linksOwn by S("links_own", "[]")
    /** Whether what is typed is written down for finding mistakes later. See ime/Diary. */
    var debug by B("debug", false)
    // translation
    /** What was last picked to translate the default language into, and what for everything else as long as [own] is the default; empty if nothing was. See llm/Into. */ var trTarget by S("tr_target", "")
    fun trHome(own: Int) = sp.getString("tr_home_$own", "")!!; fun trHome(own: Int, l: String) = sp.edit().putString("tr_home_$own", l).apply()
    var trDelay by I("tr_delay", 450)
    var trAutoClip by B("tr_auto_clip", false); var trStyle by S("tr_style", "")
    var emojiRecent by S("emoji_recent", "")

    fun mode(p: Posture) = sp.getInt("mode_${p.id}", if (p.inner) Mode.SPLIT else Mode.FULL)
    fun setMode(p: Posture, m: Int) { val e = sp.edit().putInt("mode_${p.id}", m); if (m == Mode.LEFT || m == Mode.RIGHT) e.putInt("hand", m); e.apply() }
    val lastHand get() = sp.getInt("hand", Mode.RIGHT)
    /** Set by version 0.0.1; now only the starting point of an arrangement, see layout/Arrange. */
    fun height(p: Posture) = sp.getInt("height_${p.id}", 100)
    fun oneHandWidth(p: Posture) = sp.getInt("hand_w_${p.id}", 82)
    /** Null for the one that comes with the app. Up to version 0.2.4 a language had one layout, however it was typed; that still holds where no other was chosen. */
    fun layoutId(f: Form, inner: Boolean) = (sp.getString(layoutKey(f, inner), null) ?: sp.getString("layout_${Lang.base(f.lang)}_${if (inner) "i" else "o"}", null).takeIf { f != Form.ZHUYIN })?.ifEmpty { null }
    fun setLayoutId(f: Form, inner: Boolean, id: String?) = sp.edit().putString(layoutKey(f, inner), id ?: "").apply()
    private fun layoutKey(f: Form, inner: Boolean) = "layout_${f.id}_${if (inner) "i" else "o"}"
    /** Whether each [Form] is arranged on its own, see layout/Arrange. */ var perForm by B("per_form", false)
}

fun nextLang(l: Int): Int { val v = Prefs.languages; return v[(v.indexOf(l) + 1) % v.size] }
