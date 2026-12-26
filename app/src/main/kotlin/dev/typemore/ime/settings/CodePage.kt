package dev.typemore.ime.settings

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.code.Codes
import dev.typemore.ime.str
import dev.typemore.ime.ui.dp
import java.text.Collator

/** Codes out of notifications: first the permission, then which apps they are read from. */
class CodePage(private val act: SettingsScreen) {
    private class App(val id: String, val name: String, val icon: Bitmap?)
    /** What was found on the phone the last time, and which of it is for text messages and mail. */
    private var apps: List<App>? = null; private var usual = emptySet<String>()

    fun main(p: Page) {
        val on = Prefs.codes && Codes.allowed(act)
        p.toggle(str(S.codes), str(if (Codes.byAccess) S.codes_sub_access else S.codes_sub_listen), on) { turn(it) }
        if (!on) return
        p.section(str(S.codes_apps)); val all = apps; if (all == null) p.note(str(S.codes_loading))
        // Whoever turns one on far below still finds it there. It is among the first the next time.
        else { val chosen = Codes.chosen(usual); for (a in all.sortedBy { it.id !in chosen }) p.toggle(a.name, null, a.id in chosen, p.picture(a.icon)) { Codes.choose(a.id, it, usual) } }
        look(p)
    }

    /** Only the user can allow it, on a page of the system. The switch shows what became of it once they are back. */
    private fun turn(on: Boolean) { Codes.set(act, on); act.show(); if (!on || Codes.allowed(act)) return
        val grey = Build.VERSION.SDK_INT >= 33; val ask = str(if (Codes.byAccess) S.codes_ask_access else S.codes_ask_listen, act.getString(R.string.app_name)) + if (grey) "\n\n" + str(S.codes_grey) else ""
        AlertDialog.Builder(act).setTitle(str(S.page_codes)).setMessage(ask).setPositiveButton(str(S.open_settings)) { _, _ -> act.startActivity(Codes.ask(act)) }.setNegativeButton(str(S.cancel), null)
            .apply { if (grey) setNeutralButton(str(S.app_info)) { _, _ -> act.startActivity(act.appInfo()) } }.show() }

    /** Names and pictures of a hundred apps take a while. The page is built again only if there is something new. */
    private fun look(p: Page) { val had = apps?.associateBy { it.id } ?: emptyMap(); val was = usual
        kotlin.concurrent.thread(name = "apps") {
            val pm = act.packageManager; val first = Codes.usual(act); @Suppress("DEPRECATION") val ids = runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0) }.getOrDefault(emptyList()).mapTo(HashSet()) { it.activityInfo.packageName } + Codes.chosen(first) - act.packageName
            val order = Collator.getInstance(); val new = ids.mapNotNull { id -> had[id] ?: runCatching { val i = pm.getApplicationInfo(id, 0); App(id, i.loadLabel(pm).toString(), runCatching { small(i.loadIcon(pm)) }.getOrNull()) }.getOrNull() }.sortedWith { a, b -> order.compare(a.name, b.name) }
            act.runOnUiThread { if (new.map { it.id }.toSet() == had.keys && first == was && apps != null) return@runOnUiThread; apps = new; usual = first; if (act.showing(p)) act.show(false) } } }
    /** As large as it is shown: a drawable would keep both layers of every icon in full size. */
    private fun small(d: android.graphics.drawable.Drawable): Bitmap { val n = dp(32); return Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, n, n); d.draw(Canvas(it)) } }
}
