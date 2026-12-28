package dev.typemore.ime.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.BitmapFactory
import android.os.Build
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str

/** Who is on the launcher icon and lives in the space bar. [entry] is the activity-alias in the manifest that carries her [icon]. */
enum class Girls(
    private val label: Int,
    private val looks: Int,
    val icon: Int,
    val sheet: Int,
    private val entry: String,
    val puppet: (IntArray) -> Puppet,
    val hi: Int,
    val think: Int,
    val ask: Int,
    val done: Int,
) {
    GOLD(S.girl_gold, S.girl_gold_note, R.mipmap.ic_launcher, R.drawable.ayano, "dev.typemore.ime.settings.SettingsActivity", ::Gold, R.drawable.ayano_gold_hi, R.drawable.ayano_gold_think, R.drawable.ayano_gold_ask, R.drawable.ayano_gold_done),
    SILVER(S.girl_silver, S.girl_silver_note, R.mipmap.ic_launcher_silver, R.drawable.ayano_silver, "dev.typemore.ime.settings.Silver", ::Silver, R.drawable.ayano_silver_hi, R.drawable.ayano_silver_think, R.drawable.ayano_silver_ask, R.drawable.ayano_silver_done);

    val title get() = str(label); val note get() = str(looks)

    /** Her sheet, pixel by pixel. */
    fun parts(res: Resources): IntArray? = BitmapFactory.decodeResource(res, sheet, BitmapFactory.Options().apply { inScaled = false })?.let { b -> val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); b.recycle(); p }

    companion object {
        val now get() = entries.getOrElse(Prefs.girl) { GOLD }

        /** Remembers [g], and has the launcher show her icon. */
        fun pick(ctx: Context, g: Girls) { Prefs.girl = g.ordinal; settle(ctx) }
        /** Turns on the one launcher entry that belongs to the choice. The new one comes first: without any, launchers take the icon off the home screen. */
        fun settle(ctx: Context) {
            val m = ctx.packageManager; val on = PackageManager.COMPONENT_ENABLED_STATE_ENABLED; val off = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            fun name(g: Girls) = ComponentName(ctx, g.entry)
            val odd = entries.sortedByDescending { it == now }.map { it to if (it == now) on else off }.filter { (g, s) -> val x = m.getComponentEnabledSetting(name(g)); x != s && !(x == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && (s == on) == (g == GOLD)) }
            if (odd.isEmpty()) return
            if (Build.VERSION.SDK_INT >= 33) m.setComponentEnabledSettings(odd.map { (g, s) -> PackageManager.ComponentEnabledSetting(name(g), s, PackageManager.DONT_KILL_APP) })
            else for ((g, s) in odd) m.setComponentEnabledSetting(name(g), s, PackageManager.DONT_KILL_APP)
        }
    }
}
