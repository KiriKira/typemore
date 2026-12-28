package dev.typemore.ime.ime

import dev.typemore.ime.Lang
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.layout.K
import dev.typemore.ime.layout.Key

/** What is different in some apps: keys that others have no use for, and the language to begin with. Everywhere else nothing changes. */
object Apps {
    /** Names are stored in the settings. */
    enum class Kind(val label: Int, val keys: List<Key>) {
        TERMINAL(S.app_terminal, listOf(Key(K.ESC, label = "Esc"), Key(K.TAB, label = "Tab"), Key(K.CTRL, label = "Ctrl"), Key(K.LEFT), Key(K.DOWN), Key(K.UP), Key(K.RIGHT)) + listOf("/", "-", "|", "~").map { Key(text = it) } + listOf(Key(K.HOME, label = "Home"), Key(K.END, label = "End"))),
        NOTES(S.app_notes, listOf("#", "**", "`", "- ", "> ", LINK).map { Key(text = it, label = when (it) { "**" -> "B"; LINK -> "[ ]( )"; else -> it.trim() }) }),
        PLAIN(S.app_plain, emptyList())
    }
    const val LINK = "[]()"
    /** Begins with the language it was left in. */ const val LAST = -1
    data class Rule(val kind: Kind, val lang: Int = LAST)

    private val TERMINALS = setOf("com.termux", "com.termux.nix", "org.connectbot", "com.sonelli.juicessh", "com.server.auditor.ssh.client", "com.android.virtualization.terminal", "com.google.android.virtualization.terminal", "tech.ula", "jackpal.androidterm", "com.offsec.nhterm")
    private val NOTEBOOKS = setOf("md.obsidian", "net.cozic.joplin", "net.gsantner.markor", "com.logseq.app", "notion.id", "org.b3log.siyuan", "io.github.quillpad", "org.eu.thedoc.zettelnotes", "com.automattic.simplenote")
    val known get() = TERMINALS + NOTEBOOKS
    private fun usual(app: String) = if (app in TERMINALS) Rule(Kind.TERMINAL) else if (app in NOTEBOOKS) Rule(Kind.NOTES) else null

    // One app per line: its name, the kind and the language. Only what the user changed is kept; without a kind it is one of ours that is to be like any other app.
    private var read: String? = null; private var own = emptyMap<String, Rule?>()
    private fun own(): Map<String, Rule?> { val s = Prefs.apps; if (s != read) { read = s; own = s.lines().mapNotNull { l -> val p = l.split(' '); if (p[0].isEmpty()) null else p[0] to Kind.entries.firstOrNull { it.name == p.getOrNull(1) }?.let { k -> Rule(k, p.getOrNull(2)?.toIntOrNull()?.takeIf { it in Lang.names.indices } ?: LAST) } }.toMap() }; return own }
    fun of(app: String?): Rule? = if (app == null) null else own().let { if (app in it) it[app] else usual(app) }
    fun put(app: String, r: Rule?) { val m = LinkedHashMap(own()); if (r == usual(app)) m -= app else m[app] = r; Prefs.apps = m.entries.joinToString("\n") { (a, x) -> if (x == null) a else "$a ${x.kind.name} ${x.lang}" } }
    /** Those that have a rule, installed or not. */
    fun ruled() = (known + own().keys).filter { of(it) != null }

    /** What to type there now; null means whatever is typed everywhere else. */
    fun start(app: String, r: Rule): Int? = (if (r.lang != LAST) r.lang else left()[app] ?: if (r.kind == Kind.TERMINAL) Lang.EN else null)?.takeIf(Prefs::enabled)
    private fun left() = Prefs.appsLeft.lines().mapNotNull { l -> l.split(' ').let { p -> p.getOrNull(1)?.toIntOrNull()?.let { p[0] to it } } }.toMap()
    fun leave(app: String, lang: Int) { val m = LinkedHashMap(left()); m -= app; m[app] = lang; Prefs.appsLeft = m.entries.toList().takeLast(50).joinToString("\n") { "${it.key} ${it.value}" } }
}
