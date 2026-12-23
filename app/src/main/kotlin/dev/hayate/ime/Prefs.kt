package dev.hayate.ime

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import kotlin.reflect.KProperty

/** Which screen the keyboard is on. Every screen remembers its own mode, height and layout. */
enum class Posture(val id: String, val inner: Boolean, val land: Boolean, val title: String) {
    OUTER_PORT("op", false, false, "外屏 / 手机竖屏"), OUTER_LAND("ol", false, true, "外屏 / 手机横屏"),
    INNER_PORT("ip", true, false, "内屏竖屏"), INNER_LAND("il", true, true, "内屏横屏");

    companion object {
        fun of(c: Configuration): Posture {
            val inner = c.smallestScreenWidthDp >= 560; val land = c.screenWidthDp > c.screenHeightDp
            return if (inner) (if (land) INNER_LAND else INNER_PORT) else if (land) OUTER_LAND else OUTER_PORT
        }
    }
}

object Mode { const val FULL = 0; const val SPLIT = 1; const val LEFT = 2; const val RIGHT = 3; const val FLOAT = 4
    val names = arrayOf("标准", "左右分体", "单手 · 靠左", "单手 · 靠右", "悬浮") }

object Lang { const val ZH = 0; const val EN = 1; const val JA = 2; val names = arrayOf("中文", "English", "日本語"); val short = arrayOf("中", "En", "あ") }

object Prefs {
    lateinit var sp: SharedPreferences; private set
    var foldable = false; private set

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("hayate", Context.MODE_PRIVATE)
        foldable = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
    }

    class B(private val k: String, private val d: Boolean) { operator fun getValue(o: Any?, p: KProperty<*>) = sp.getBoolean(k, d); operator fun setValue(o: Any?, p: KProperty<*>, v: Boolean) = sp.edit().putBoolean(k, v).apply() }
    class I(private val k: String, private val d: Int) { operator fun getValue(o: Any?, p: KProperty<*>) = sp.getInt(k, d); operator fun setValue(o: Any?, p: KProperty<*>, v: Int) = sp.edit().putInt(k, v).apply() }
    class S(private val k: String, private val d: String) { operator fun getValue(o: Any?, p: KProperty<*>) = sp.getString(k, d)!!; operator fun setValue(o: Any?, p: KProperty<*>, v: String) = sp.edit().putString(k, v).apply() }

    // languages
    var langs by I("langs", 7); var lang by I("lang", 0)
    var scheme by I("scheme", 0); var fuzzy by I("fuzzy", 0); var typos by B("typos", true)
    var mixEnglish by B("mix_en", true); var emojiCands by B("emoji_cands", true); var predict by B("predict", true)
    var learn by B("learn", true); var autocorrect by B("autocorrect", true); var autocap by B("autocap", true); var doubleSpace by B("double_space", true)
    var jaRomaji by B("ja_romaji", false); var inlinePreedit by B("inline_preedit", true)
    // feel
    var glide by B("glide", true); var trail by B("trail", true); var preview by B("preview", true); var hints by B("hints", true); var numberRow by B("number_row", false)
    var haptic by I("haptic", 1); var sound by B("sound", false); var longPressMs by I("long_press", 300)
    var theme by I("theme", 0); var dynamicColor by B("dynamic", true); var keyBorders by B("borders", true)
    // hands
    var dupKeys by B("dup_keys", true); var splitSpace by B("split_space", false); var splitGap by I("split_gap", 24)
    var tiltHand by B("tilt_hand", true); var tiltReverse by B("tilt_reverse", false); var tiltAngle by I("tilt_angle", 22); var walkAssist by B("walk_assist", true)
    // clipboard
    var clip by B("clip", true); var clipImages by B("clip_images", true); var clipSensitive by B("clip_sensitive", false); var clipDays by I("clip_days", 0); var clipSuggest by B("clip_suggest", true)
    // translation
    var trTarget by S("tr_target", "日本語"); var trMine by S("tr_mine", "简体中文"); var trProfile by I("tr_profile", 0); var trDelay by I("tr_delay", 450)
    var trAutoClip by B("tr_auto_clip", false); var trStyle by S("tr_style", ""); var trContext by B("tr_context", true)
    var emojiRecent by S("emoji_recent", "")

    fun mode(p: Posture) = sp.getInt("mode_${p.id}", if (p.inner) Mode.SPLIT else if (foldable && !p.land) Mode.RIGHT else Mode.FULL)
    fun setMode(p: Posture, m: Int) { val e = sp.edit().putInt("mode_${p.id}", m); if (m == Mode.LEFT || m == Mode.RIGHT) e.putInt("hand", m); e.apply() }
    val lastHand get() = sp.getInt("hand", Mode.RIGHT)
    /** Row height in percent of the default. */
    fun height(p: Posture) = sp.getInt("height_${p.id}", 100)
    fun setHeight(p: Posture, v: Int) = sp.edit().putInt("height_${p.id}", v).apply()
    fun oneHandWidth(p: Posture) = sp.getInt("hand_w_${p.id}", 82)
    fun setOneHandWidth(p: Posture, v: Int) = sp.edit().putInt("hand_w_${p.id}", v).apply()
    fun layoutId(lang: Int, inner: Boolean) = sp.getString("layout_${lang}_${if (inner) "i" else "o"}", null)
    fun setLayoutId(lang: Int, inner: Boolean, id: String?) = sp.edit().apply { val k = "layout_${lang}_${if (inner) "i" else "o"}"; if (id == null) remove(k) else putString(k, id) }.apply()
}

fun nextLang(l: Int): Int { for (i in 1..3) { val n = (l + i) % 3; if (Prefs.langs shr n and 1 == 1) return n }; return l }
