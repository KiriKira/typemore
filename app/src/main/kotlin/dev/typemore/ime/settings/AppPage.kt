package dev.typemore.ime.settings

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import dev.typemore.ime.Lang
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.ime.Apps
import dev.typemore.ime.str
import dev.typemore.ime.ui.dp
import java.text.Collator

/** The apps on the phone, for pages that list them. */
class AppList(private val act: SettingsScreen) {
    class App(val id: String, val name: String, val icon: Bitmap?)
    /** What was found the last time, sorted by name. */ var all: List<App>? = null; private set
    /** Names and pictures of a hundred apps take a while, so [more], those that are listed even if they cannot be started, is asked for in the background too. The page is built again only if there is something new: other apps, or [more] says so. */
    fun look(p: Page, more: () -> Set<String>, news: () -> Boolean = { false }) { val had = all?.associateBy { it.id } ?: emptyMap()
        kotlin.concurrent.thread(name = "apps") {
            val also = more(); val pm = act.packageManager; @Suppress("DEPRECATION") val ids = runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0) }.getOrDefault(emptyList()).mapTo(HashSet()) { it.activityInfo.packageName } + also - act.packageName
            val order = Collator.getInstance(); val new = ids.mapNotNull { id -> had[id] ?: runCatching { val i = pm.getApplicationInfo(id, 0); App(id, i.loadLabel(pm).toString(), runCatching { small(i.loadIcon(pm)) }.getOrNull()) }.getOrNull() }.sortedWith { a, b -> order.compare(a.name, b.name) }
            act.runOnUiThread { val turned = news(); if (new.map { it.id }.toSet() == had.keys && !turned && all != null) return@runOnUiThread; all = new; if (act.showing(p)) act.show(false) } } }
    /** As large as it is shown: a drawable would keep both layers of every icon in full size. */
    private fun small(d: android.graphics.drawable.Drawable): Bitmap { val n = dp(32); return Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, n, n); d.draw(Canvas(it)) } }
}

/** What is different in which app, see [Apps]. */
class AppPage(private val act: SettingsScreen) {
    private val apps = AppList(act)
    fun main(p: Page) {
        val all = apps.all; if (all == null) p.note(str(S.codes_loading)) else { val (with, without) = all.partition { Apps.of(it.id) != null }
            for (l in listOf(with, without)) if (l.isNotEmpty()) { p.section(str(if (l === with) S.apps_with else S.apps_others)); for (a in l) p.row(a.name, null, Apps.of(a.id)?.let { r -> str(r.kind.label) + if (r.lang == Apps.LAST) "" else " · " + Lang.names[r.lang] }, lead = p.picture(a.icon)) { act.go("app:" + a.id) } } }
        apps.look(p, { Apps.ruled().toSet() })
    }
    fun name(id: String) = apps.all?.firstOrNull { it.id == id }?.name ?: runCatching { act.packageManager.run { getApplicationInfo(id, 0).loadLabel(this).toString() } }.getOrDefault(id)
    fun edit(p: Page, id: String) {
        val r = Apps.of(id); val kinds = Apps.Kind.entries
        p.choice(str(S.app_kind), null, listOf(str(S.app_none)) + kinds.map { str(it.label) }, if (r == null) 0 else r.kind.ordinal + 1) { Apps.put(id, if (it == 0) null else Apps.Rule(kinds[it - 1], r?.lang ?: Apps.LAST)); act.show(false) }
        if (r != null) { val l = listOf(Apps.LAST) + Prefs.languages; p.choice(str(S.app_lang), null, l.map { if (it == Apps.LAST) str(S.app_last) else Lang.names[it] }, l.indexOf(r.lang).coerceAtLeast(0)) { Apps.put(id, r.copy(lang = l[it])); act.show(false) } }
    }
}
