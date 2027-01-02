package dev.typemore.ime.ime

import android.text.InputType
import android.text.Selection
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import dev.typemore.ime.Lang
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.ui.EmojiPanel
import dev.typemore.ime.ui.EmojiSearch

/** A separate composing editor. Neither its text nor its key events go through the app's InputConnection. */
internal class EmojiQuery(
    val view: EmojiSearch, private val picker: EmojiPanel, parent: Controller, host: Controller.Out,
    private val results: (Snap, String, Int, List<String>) -> Unit
) : BaseInputConnection(view, true), Controller.Out by host {
    val input = Controller(view.context, this, parent)
    private val text = SpannableStringBuilder()
    private val field = Field(this, EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_SEARCH
        initialSelStart = 0; initialSelEnd = 0
    })
    fun reset(lang: Int, posture: Posture) {
        input.handler.post { text.clear(); text.clearSpans(); Selection.setSelection(text, 0) }
        input.begin(field, lang, posture)
    }
    override fun getEditable() = text

    // BaseInputConnection otherwise forwards hardware-style commands to the focused window.
    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val i = Selection.getSelectionEnd(text)
        val to = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> TextUtils.getOffsetBefore(text, i)
            KeyEvent.KEYCODE_DPAD_RIGHT -> TextUtils.getOffsetAfter(text, i)
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_DPAD_UP -> 0
            KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_DPAD_DOWN -> text.length
            else -> return true
        }
        Selection.setSelection(text, to)
        return true
    }

    // Read after the whole key operation (including cursor movement), once for a burst of keystrokes.
    private lateinit var pending: Snap
    override fun publish(s: Snap) {
        pending = s
        input.handler.removeCallbacks(refresh); input.handler.post(refresh)
    }
    private val refresh = Runnable {
        val s = pending; val query = text.toString(); val at = Selection.getSelectionEnd(text)
        val rows = if (query.isBlank()) Prefs.emojiRecent.lines().filter { it.isNotEmpty() }
            else picker.index.find(query, preview(s, query))
        results(s, query, at, rows)
    }
    private fun preview(s: Snap, query: String): String {
        if (!s.composing || s.lang == Lang.EN || s.hl >= 0 || s.cands.isEmpty()) return ""
        var start = getComposingSpanStart(text); if (start < 0) return ""
        // A partially converted Chinese phrase starts with pieces already chosen by the user.
        for (i in 0 until s.chosen) start += s.line[i].length
        return query.replaceRange(start, getComposingSpanEnd(text), s.cands[0])
    }
}
