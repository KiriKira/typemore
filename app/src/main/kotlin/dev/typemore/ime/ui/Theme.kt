package dev.typemore.ime.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import dev.typemore.ime.Prefs

class Theme(ctx: Context) {
    val dark: Boolean
    val bg: Int; val key: Int; val keyFn: Int; val accent: Int; val onAccent: Int; val text: Int; val textDim: Int
    val bubble: Int; val press: Int; val chip: Int; val card: Int; val divider: Int; val trail: Int; val danger: Int

    init {
        val night = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = when (Prefs.theme) { 1 -> false; 2, 3 -> true; else -> night }
        val black = Prefs.theme == 3
        fun sys(id: Int, fb: Int) = if (Build.VERSION.SDK_INT >= 31 && Prefs.dynamicColor) ctx.getColor(id) else fb
        if (Build.VERSION.SDK_INT >= 31 && Prefs.dynamicColor) {
            if (dark) {
                bg = if (black) Color.BLACK else sys(android.R.color.system_neutral1_900, 0); key = if (black) mix(Color.BLACK, sys(android.R.color.system_neutral1_800, 0), .8f) else mix(sys(android.R.color.system_neutral1_900, 0), sys(android.R.color.system_neutral1_700, 0), .55f)
                keyFn = if (black) mix(Color.BLACK, sys(android.R.color.system_accent2_700, 0), .6f) else sys(android.R.color.system_accent2_700, 0); accent = sys(android.R.color.system_accent1_200, 0); onAccent = sys(android.R.color.system_accent1_800, 0)
                text = sys(android.R.color.system_neutral1_100, 0); textDim = sys(android.R.color.system_neutral2_300, 0); bubble = sys(android.R.color.system_neutral2_700, 0); chip = sys(android.R.color.system_accent2_700, 0)
            } else {
                bg = mix(sys(android.R.color.system_neutral1_50, 0), sys(android.R.color.system_accent1_100, 0), .35f); key = sys(android.R.color.system_neutral1_10, 0)
                keyFn = sys(android.R.color.system_accent2_200, 0); accent = sys(android.R.color.system_accent1_600, 0); onAccent = Color.WHITE
                text = sys(android.R.color.system_neutral1_900, 0); textDim = sys(android.R.color.system_neutral2_600, 0); bubble = sys(android.R.color.system_neutral1_10, 0); chip = mix(bg, sys(android.R.color.system_accent1_300, 0), .42f)
            }
        } else if (dark) {
            bg = if (black) Color.BLACK else 0xFF1B1C20.toInt(); key = if (black) 0xFF1C1D21.toInt() else 0xFF33353B.toInt(); keyFn = if (black) 0xFF2A2F3A.toInt() else 0xFF434A5C.toInt(); accent = 0xFFADC6FF.toInt(); onAccent = 0xFF102F60.toInt()
            text = 0xFFE4E2E6.toInt(); textDim = 0xFFA9ABB4.toInt(); bubble = 0xFF44474F.toInt(); chip = 0xFF3B4358.toInt()
        } else {
            bg = 0xFFE9EBF3.toInt(); key = Color.WHITE; keyFn = 0xFFCBD3E8.toInt(); accent = 0xFF3F5F92.toInt(); onAccent = Color.WHITE
            text = 0xFF1B1B1F.toInt(); textDim = 0xFF5D5F67.toInt(); bubble = Color.WHITE; chip = 0xFFC9D6F5.toInt()
        }
        press = text and 0xFFFFFF or (if (dark) 0x2E000000 else 0x1F000000)
        card = key; divider = text and 0xFFFFFF or 0x1A000000; trail = accent; danger = if (dark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
    }

    companion object {
        fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
    }
}
