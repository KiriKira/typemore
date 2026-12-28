package dev.typemore.ime.settings

import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.code.Codes
import dev.typemore.ime.str

/** Codes out of notifications: first the permission, then which apps they are read from. */
class CodePage(private val act: SettingsScreen) {
    private val apps = AppList(act)
    /** Which of them are for text messages and mail. */
    private var usual = emptySet<String>()

    fun main(p: Page) {
        val on = Prefs.codes && Codes.allowed(act)
        p.toggle(str(S.codes), str(if (Codes.byAccess) S.codes_sub_access else S.codes_sub_listen), on) { turn(it) }
        if (!on) return
        p.section(str(S.codes_apps)); val all = apps.all; if (all == null) p.note(str(S.codes_loading))
        // Whoever turns one on far below still finds it there. It is among the first the next time.
        else { val chosen = Codes.chosen(usual); for (a in all.sortedBy { it.id !in chosen }) p.toggle(a.name, null, a.id in chosen, p.picture(a.icon)) { Codes.choose(a.id, it, usual) } }
        var first = usual; apps.look(p, { first = Codes.usual(act); Codes.chosen(first) }) { (first != usual).also { usual = first } }
    }

    /** Only the user can allow it, on a page of the system. The switch shows what became of it once they are back. */
    fun turn(on: Boolean) { Codes.set(act, on); act.show(); if (on && !Codes.allowed(act)) act.askForCodes() }
}
