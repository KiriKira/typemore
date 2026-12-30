package dev.typemore.ime.ime

import android.os.Handler
import android.os.SystemClock

/**
 * Types a code like a hand does, one character after another. Pages with a box for each character go on to the next box in a script that
 * runs when something was typed, and a box takes no more than its one character of all that comes at once.
 *
 * Each box is a field of its own, on a web page (the same field starts over, as far as Android tells) as well as in an app (one field ends,
 * another begins). So after the first character this waits a moment for the field to change. Once it did, every character waits for that;
 * if it did not, the field takes the whole code. What is left of a code never goes to a field that does not look like another box.
 *
 * All on the thread of the [Controller].
 */
internal class CodeTyper(private val code: String, first: Field, /** The user asked for it. What is in the next box may be replaced then. */ private val asked: Boolean, private val handler: Handler, private val editor: Editor) {
    interface Editor {
        /** What the field says, null when it does not tell. */ fun text(): String?
        fun type(c: Char)
        /** So that what is typed next takes the place of everything there. */ fun select(n: Int)
        /** Something else is being typed. */ val busy: Boolean
        /** [there]: the app has all of it, as far as can be seen. */ fun done(there: Boolean)
    }
    private val app = first.info.packageName; private val kind = first.info.inputType; private val hint = first.info.hintText?.trim()?.toString() ?: ""; private val raw = first.raw
    /** The next character to type, or the one that is on its way. */ private var i = 0
    private var sent = false; private var since = 0L
    /** What the field said before that. */ private var seen: String? = null
    /** How many of them this field has taken, and what it said before the first. */ private var held = 0; private var base = ""
    private var boxes = false
    /** The page takes each character away as soon as it is typed, or refuses them all: no telling which. */ private var blank = false
    /** What is there is selected. */ private var instead = false
    /** It looked like the same field once more, but may be the next box with the same character from an older code in it. */ private var twin = false
    /** There is no field at the moment. */ private var gone = false
    private var over = false
    private val step = Runnable { if (sent) look() else if (i > 0 && !boxes && held == 1) alone() else if (boxes && held > 0) waiting() else next() }

    fun start() { base = letters(editor.text()); next() }
    fun stop() = finish(false)
    private fun finish(there: Boolean) { if (over) return; over = true; handler.removeCallbacks(step); editor.done(there) }
    private fun again(ms: Long = GAP) { handler.removeCallbacks(step); handler.postDelayed(step, ms) }
    private val waited get() = SystemClock.uptimeMillis() - since

    private fun next() {
        if (i == code.length) return finish(boxes || !blank); if (gone) return waiting(); if (editor.busy) return stop()
        seen = if (instead) "" else editor.text(); instead = false; if (held == 0) twin = false; sent = true; since = SystemClock.uptimeMillis(); editor.type(code[i]); again()
    }
    private fun taken() { sent = false; i++; held++ }
    /** Has it arrived? */
    private fun look() {
        val was = seen; val t = editor.text()
        when {
            // Terminals and the like never tell. A field that did before has ended, and the next one is about to begin.
            was == null || raw || t != null && (t.length >= FULL || letters(t).length > letters(was).length) -> { taken(); if (i == code.length) finish(boxes || !blank) else if (held == 1 || boxes) again() else next() }
            waited < if (blank && !boxes) GAP * 2 else PATIENCE -> again()
            // The last box may have been emptied by the page, which has the code by then.
            t != null && letters(t).isEmpty() && (!boxes || i == code.length - 1) -> { blank = true; taken(); held = 0; next() }
            else -> replace()
        }
    }
    /** The first character is there. Does the field stay? If it says less than that, it has changed already and only Android does not know yet. */
    private fun alone() { val t = editor.text(); val same = seen == null || raw || t != null && (t.length >= FULL || letters(t).length > base.length); if (waited < if (same) FIRST else PATIENCE) again() else if (t == null && seen != null) stop() else next() }
    private fun waiting() { if (waited < PATIENCE) again() else replace() }
    private fun replace() { val t = editor.text(); if (!twin || !asked || t?.length != 1) return stop(); twin = false; sent = false; editor.select(1); instead = true; boxes = true; held = 0; base = ""; next() }

    /** Another field has begun, or the same one over again. True if it is one for this code. */
    fun begun(f: Field): Boolean {
        gone = false
        val all = i + (if (sent) 1 else 0) == code.length; if (!fits(f)) { finish(all); return false }
        val t = editor.text(); val s = letters(t); val mine = code.substring(i - held, i)
        // The same one, with what was typed there.
        if ((held > 0 || sent) && s.isNotEmpty() && (s.length == base.length + held || sent && s.length == base.length + held + 1 && s.endsWith(code[i], true)) && s.contains(mine, true)) { twin = true; return true }
        // Boxes change after every single character.
        if (all) { finish(true); return false }; if (held > 1) { stop(); return false }
        if (sent) { if (held == 0) i++ else if (s.equals(code.substring(i, i + 1), true)) { boxes = true; taken(); held = 1; base = ""; since = SystemClock.uptimeMillis(); again(); return true }; sent = false }
        if (s.isNotEmpty() || !t.isNullOrEmpty()) { if (!asked || t!!.length > 1) { stop(); return false }; editor.select(t.length); instead = true }
        boxes = true; held = 0; base = ""; since = SystemClock.uptimeMillis(); again(); return true
    }
    /** The field has ended. In an app the next box follows at once. */
    fun ended() { gone = true; if (i + (if (sent) 1 else 0) == code.length) finish(true) }

    /** The same app, the same kind of text, and nothing that says what else it is for. */
    private fun fits(f: Field): Boolean { val h = f.info.hintText?.trim()?.toString() ?: ""; return !f.raw && f.info.packageName == app && f.info.inputType == kind && (h.none(Char::isLetter) || h == hint || f.code) }
    private fun letters(s: String?) = s?.filter(Char::isLetterOrDigit) ?: ""

    companion object {
        /** Between two characters, in ms: scripts that go to the next box a little later, or that remember the code so far, get their turn. */ const val GAP = 30L
        /** How long the first box may take to give way to the second, before it counts as a field for the whole code. */ const val FIRST = 200L
        /** The same once it is known that there are boxes, or when a character is not there. */ const val PATIENCE = 600L
        /** As much of a field is looked at. More than any code is long. */ const val FULL = 64
    }
}
