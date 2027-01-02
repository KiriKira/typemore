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
 * Something copied that looks like a code is typed like this too, see [copied], since nothing tells beforehand that a number is split over
 * several boxes. There a box may hold any number of characters: it is full when the page goes on, or when it refuses one, which then goes
 * to the next. A field that took [PROBE] of them is no box and gets all the rest at once, and so does one that stops taking them.
 *
 * All on the thread of the [Controller].
 */
internal class CodeTyper(private val code: String, first: Field, /** The user asked for it. What is in the next box may be replaced then. */ private val asked: Boolean, /** It is from the clipboard. Nothing of it may get lost in a field that is no box. */ private val clip: Boolean, private val handler: Handler, private val editor: Editor) {
    interface Editor {
        /** What the field says, null when it does not tell. */ fun text(): String?
        fun type(s: String)
        /** So that what is typed next takes the place of everything there. */ fun select(n: Int)
        /** Something else is being typed. */ val busy: Boolean
        /** [there]: the app has all of it, as far as can be seen. */ fun done(there: Boolean, boxes: Boolean)
    }
    private val app = first.info.packageName; private val kind = first.info.inputType; private val hint = first.info.hintText?.trim()?.toString() ?: ""; private val raw = first.raw
    /** The next character to type, or the one that is on its way. */ private var i = 0
    private var sent = false; private var since = 0L
    /** What the field said before that. */ private var seen: String? = null
    /** What this field has taken of it, and what it said before. */ private var own = ""; private var base = ""
    private val held get() = own.length
    private var boxes = false
    /** How many characters the first box took. */ private var size = 0
    /** The field is still there and did not take the character on its way. */ private var refused = false
    /** The page takes each character away as soon as it is typed, or refuses them all: no telling which. */ private var blank = false
    /** What is there is selected. */ private var instead = false
    /** It looked like the same field once more, but may be the next box with the same character from an older code in it. */ private var twin = false
    /** There is no field at the moment. */ private var gone = false
    private var over = false
    private val step = Runnable { if (sent) look() else if (i > 0 && !boxes && held == 1) alone() else if (boxes && held > 0 && !grouped) waiting() else next() }
    /** The boxes hold more than one character. */ private val grouped get() = clip && size > 1

    fun start() { base = letters(editor.text()); next() }
    fun stop() = finish(false)
    /** The user goes on with something else. What is left of a copy has to be there before that. */
    fun hurry() { if (over) return; if (!clip || boxes || gone) return stop(); if (sent && !refused) i++; rest() }
    private fun rest() { over = true; handler.removeCallbacks(step); if (i < code.length) editor.type(code.substring(i)); editor.done(true, false) }
    private fun finish(there: Boolean) { if (over) return; over = true; handler.removeCallbacks(step); editor.done(there, boxes) }
    private fun again(ms: Long = GAP) { handler.removeCallbacks(step); handler.postDelayed(step, ms) }
    private val waited get() = SystemClock.uptimeMillis() - since

    private fun next() {
        if (clip && boxes) while (i < code.length && !code[i].isLetterOrDigit()) i++ // The gaps between the boxes stand for these.
        if (i == code.length) return finish(boxes || !blank); if (gone) return waiting(); if (editor.busy) return stop(); if (clip && !boxes && held >= PROBE) return rest()
        seen = if (instead) "" else editor.text(); instead = false; if (held == 0) twin = false; sent = true; since = SystemClock.uptimeMillis(); refused = false; editor.type(code[i].toString()); if (clip) refuses(editor.text()); again()
    }
    private fun refuses(t: String?) { if (!t.isNullOrEmpty() && t == seen) refused = true }
    private fun taken() { sent = false; own += code[i]; i++ }
    /** Has it arrived? */
    private fun look() {
        val was = seen; val t = editor.text(); if (clip) refuses(t)
        when {
            // Terminals and the like never tell. A field that did before has ended, and the next one is about to begin.
            was == null || raw || t != null && (t.length >= FULL || letters(t).length > letters(was).length || clip && t != null && t.length > was.length) -> { taken(); if (i == code.length) finish(boxes || !blank) else if (if (boxes) !grouped else held == 1) again() else next() }
            waited < if (blank && !boxes) GAP * 2 else PATIENCE -> again()
            // The last box may have been emptied by the page, which has the code by then.
            t != null && letters(t).isEmpty() && (!boxes || i == code.length - 1) -> { blank = true; taken(); own = ""; next() }
            else -> replace()
        }
    }
    /** The first character is there. Does the field stay? If it says less than that, it has changed already and only Android does not know yet. */
    private fun alone() { val t = editor.text(); val same = seen == null || raw || t != null && (t.length >= FULL || letters(t).length > base.length); if (waited < if (same) FIRST else PATIENCE) again() else if (t == null && seen != null) stop() else next() }
    private fun waiting() { if (waited < PATIENCE) again() else replace() }
    private fun replace() { if (clip && !boxes && !gone) return rest(); val t = editor.text(); if (!twin || !asked || t?.length != 1) return stop(); twin = false; sent = false; editor.select(1); instead = true; boxes = true; own = ""; base = ""; next() }

    /** Another field has begun, or the same one over again. True if it is one for this code. */
    fun begun(f: Field): Boolean {
        gone = false
        val all = i + (if (sent && !refused) 1 else 0) == code.length; if (!fits(f)) { finish(all); return false }
        val t = editor.text(); val s = letters(t); val mine = letters(own)
        // The same one, with what was typed there.
        if ((held > 0 || sent) && s.isNotEmpty() && (s.length == base.length + mine.length || sent && s.length == base.length + mine.length + 1 && s.endsWith(code[i], true)) && s.contains(mine, true)) { twin = true; return true }
        // Boxes for a code change after every single character.
        if (all) { finish(true); return false }; if (held > 1 && !clip) { stop(); return false }
        if (size == 0) size = held + if (sent && (held == 0 || clip && !refused && s.isEmpty())) 1 else 0
        if (sent) { if (held == 0) i++ else if (s.equals(code.substring(i, i + 1), true)) { boxes = true; own = ""; taken(); base = ""; since = SystemClock.uptimeMillis(); again(); return true } else if (clip && !refused) i++ /* That one filled the last box. */; sent = false }
        if (s.isNotEmpty() || !t.isNullOrEmpty()) { if (!asked || t!!.length > 1) { stop(); return false }; editor.select(t.length); instead = true }
        boxes = true; own = ""; base = ""; since = SystemClock.uptimeMillis(); again(); return true
    }
    /** The field has ended. In an app the next box follows at once. */
    fun ended() { gone = true; if (i + (if (sent && !refused) 1 else 0) == code.length) finish(true) }

    /** The same app, the same kind of text, and nothing that says what else it is for. */
    private fun fits(f: Field): Boolean { val h = f.info.hintText?.trim()?.toString() ?: ""; return !f.raw && f.info.packageName == app && f.info.inputType == kind && (h.none(Char::isLetter) || h == hint || f.code) }
    private fun letters(s: String?) = s?.filter(Char::isLetterOrDigit) ?: ""

    companion object {
        /** Between two characters, in ms: scripts that go to the next box a little later, or that remember the code so far, get their turn. */ const val GAP = 30L
        /** How long the first box may take to give way to the second, before it counts as a field for the whole code. */ const val FIRST = 200L
        /** The same once it is known that there are boxes, or when a character is not there. */ const val PATIENCE = 600L
        /** As many characters are tried on a field that may be a box: bank cards, product keys and the like are split into shorter parts. */ private const val PROBE = 8
        /** As much of a field is looked at. More than any code is long. */ const val FULL = 64
        /** No number that is split over boxes is longer: a product key has 25 characters, a bank card up to 19. */ private const val MOST = 25
        /** Letters and digits, maybe in groups, like the number of a card, a key or a date. Words are not, unless they have a digit in them, and nothing that is longer. */
        fun copied(s: String): Boolean = s.length <= MOST * 2 && s.count(Char::isLetterOrDigit) in 4..MOST && s.any { it in '0'..'9' } && GROUPS.matches(s) && s.split(' ', '-').all { p -> p.any { it in '0'..'9' } || p.none { it in 'a'..'z' } }
        private val GROUPS = Regex("[A-Za-z0-9]+([ -][A-Za-z0-9]+)* ?")
    }
}
