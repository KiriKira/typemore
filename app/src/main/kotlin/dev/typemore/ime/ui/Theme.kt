package dev.typemore.ime.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import dev.typemore.ime.Prefs

/** The colours everything is drawn with: those of [look], or without one the app's own, or with [wall] the wallpaper's. [night] picks the half, and [black] saves an OLED screen's power. */
class Theme(ctx: Context, look: Look? = Looks.now, night: Boolean = night(ctx), black: Boolean = Prefs.theme == 3, wall: Boolean = Prefs.dynamicColor) {
    /** What it looks like, whatever time of day it is for. */ val dark: Boolean
    val bg: Int; val key: Int; val keyFn: Int; val accent: Int; val onAccent: Int
    /** On the background. */ val text: Int; val textDim: Int
    /** On letter keys. */ val onKey: Int; val keyDim: Int
    val space: Int; val onSpace: Int; /** What pops up over a pressed key. */ val bubble: Int; val onBubble: Int
    /** On function keys. */ val onFn: Int; val fnDim: Int
    /** The accent, for text and icons: can be read everywhere. */ val link: Int
    val press: Int; val chip: Int; /** Carries [text]. */ val card: Int; val divider: Int; val trail: Int; val danger: Int
    /** Of the keys' corners, in dp. */ val radius = look?.radius ?: 8f

    init {
        if (look != null) {
            var p = look.half(night); dark = Tone.dark(p[0]); fun at(k: Part) = p[k.ordinal]
            if (black && night && dark) { p = p.copyOf(); p[Part.BG.ordinal] = Color.BLACK; p[Part.KEY.ordinal] = mix(Color.BLACK, at(Part.KEY), .55f); p[Part.FN.ordinal] = mix(Color.BLACK, at(Part.FN), .7f); p[Part.SPACE.ordinal] = mix(Color.BLACK, at(Part.SPACE), .55f); Look.settle(p, emptySet()) }
            bg = at(Part.BG); key = at(Part.KEY); keyFn = at(Part.FN); space = at(Part.SPACE); bubble = at(Part.POP); chip = at(Part.CHIP); trail = at(Part.TRAIL); accent = at(Part.ACCENT); onAccent = at(Part.ENTER); text = at(Part.INK); onFn = at(Part.FNTEXT)
            // Without borders there is nothing between letters and background.
            if (Prefs.keyBorders) { onKey = at(Part.TEXT); keyDim = at(Part.HINT) } else { onKey = Tone.readable(at(Part.TEXT), 4.5f, bg); keyDim = Tone.readable(at(Part.HINT), 3f, bg) }
            fnDim = Tone.readable(mix(onFn, keyFn, .3f), 3.5f, keyFn); textDim = Tone.readable(mix(text, bg, .32f), 4.5f, bg)
            onBubble = Tone.readable(at(Part.TEXT), 4.5f, bubble); onSpace = Tone.readable(at(Part.HINT), 3f, space)
            val b = Tone.of(bg); card = if (Tone.contrast(text, key) >= 5f && Tone.contrast(bg, key) > 1.03f) key else Tone(if (dark) b.l + .08f else if (b.l < .96f) b.l + .04f else b.l - .04f, b.c, b.h).argb()
            link = Tone.readable(accent, 3.2f, bg, key, card, chip)
        } else {
            dark = night; val low = black && night; val sys = Build.VERSION.SDK_INT >= 31 && wall; fun c(id: Int) = ctx.getColor(id)
            if (sys) {
                if (dark) {
                    bg = if (low) Color.BLACK else c(android.R.color.system_neutral1_900); key = if (low) mix(Color.BLACK, c(android.R.color.system_neutral1_800), .8f) else mix(c(android.R.color.system_neutral1_900), c(android.R.color.system_neutral1_700), .55f)
                    keyFn = if (low) mix(Color.BLACK, c(android.R.color.system_accent2_700), .6f) else c(android.R.color.system_accent2_700); accent = c(android.R.color.system_accent1_200); onAccent = c(android.R.color.system_accent1_800)
                    text = c(android.R.color.system_neutral1_100); textDim = c(android.R.color.system_neutral2_300); bubble = c(android.R.color.system_neutral2_700); chip = c(android.R.color.system_accent2_700)
                } else {
                    bg = mix(c(android.R.color.system_neutral1_50), c(android.R.color.system_accent1_100), .35f); key = c(android.R.color.system_neutral1_10)
                    keyFn = c(android.R.color.system_accent2_200); accent = c(android.R.color.system_accent1_600); onAccent = Color.WHITE
                    text = c(android.R.color.system_neutral1_900); textDim = c(android.R.color.system_neutral2_600); bubble = c(android.R.color.system_neutral1_10); chip = mix(bg, c(android.R.color.system_accent1_300), .42f)
                }
            } else if (dark) {
                bg = if (low) Color.BLACK else 0xFF1B1C20.toInt(); key = if (low) 0xFF1C1D21.toInt() else 0xFF33353B.toInt(); keyFn = if (low) 0xFF2A2F3A.toInt() else 0xFF434A5C.toInt(); accent = 0xFFADC6FF.toInt(); onAccent = 0xFF102F60.toInt()
                text = 0xFFE4E2E6.toInt(); textDim = 0xFFA9ABB4.toInt(); bubble = 0xFF44474F.toInt(); chip = 0xFF3B4358.toInt()
            } else {
                bg = 0xFFE9EBF3.toInt(); key = Color.WHITE; keyFn = 0xFFCBD3E8.toInt(); accent = 0xFF3F5F92.toInt(); onAccent = Color.WHITE
                text = 0xFF1B1B1F.toInt(); textDim = 0xFF5D5F67.toInt(); bubble = Color.WHITE; chip = 0xFFC9D6F5.toInt()
            }
            onKey = text; onFn = text; keyDim = textDim; fnDim = textDim; card = key; link = accent; space = key; onSpace = textDim; onBubble = text; trail = accent
        }
        press = text and 0xFFFFFF or (if (dark) 0x2E000000 else 0x1F000000)
        divider = text and 0xFFFFFF or 0x1A000000; danger = (if (dark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()).let { if (look == null) it else Tone.readable(it, 4f, bg, card) }
    }
    /** The line around whoever stands on it, so that dark hats can be seen in the dark; 0 for none. */
    val rim get() = if (dark) 0xFF7779A8.toInt() else 0
    /** As the start of someone's own colours. */
    fun parts() = mapOf(Part.BG to bg, Part.KEY to key, Part.FN to keyFn, Part.ACCENT to accent, Part.CHIP to chip, Part.POP to bubble, Part.INK to text, Part.TEXT to onKey, Part.HINT to keyDim, Part.FNTEXT to onFn, Part.ENTER to onAccent)

    companion object {
        /** Whether it is the dark half's turn. */
        fun night(ctx: Context) = when (Prefs.theme) { 1 -> false; 2, 3 -> true; else -> ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
        fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
    }
}
