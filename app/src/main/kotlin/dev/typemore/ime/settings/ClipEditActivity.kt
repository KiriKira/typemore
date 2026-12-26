package dev.typemore.ime.settings

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.SpannableStringBuilder
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Rich
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.str
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium

/** Changes the text of an entry of the clipboard, on top of the app the keyboard was opened in. A keyboard cannot type into itself, so this is an ordinary text field above it. */
class ClipEditActivity : Activity() {
    private lateinit var edit: EditText; private var was: String? = null; /** Whether its formatting can be kept, which [plain] turns down. */ private var rich = false; private lateinit var plain: CheckBox; private var guard: BackGuard? = null
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Prefs.init(this); val t = Theme(this); val id = intent.getLongExtra(ID, 0); val store = ClipStore.get(this)
        fun label(s: String, size: Float, c: Int) = TextView(this).apply { text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(c) }
        val note = label(str(S.clip_edit_plain), 12.5f, t.textDim).apply { visibility = View.GONE; setPadding(dp(20), 0, dp(20), dp(4)) }
        plain = CheckBox(this).apply { text = str(S.clip_save_plain); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTextColor(t.text); buttonTintList = ColorStateList.valueOf(t.accent); isSaveEnabled = false; visibility = View.GONE; setPadding(dp(6), 0, dp(12), 0); setOnCheckedChangeListener { _, _ -> guard?.on = changed() } }
        // Its text can be too long for the state that the system keeps of an activity.
        edit = EditText(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f); setTextColor(t.text); background = null; gravity = Gravity.TOP; setPadding(dp(20), dp(4), dp(20), dp(8)); setLineSpacing(0f, 1.12f); isSaveEnabled = false; isEnabled = false; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; contentDescription = str(S.clip_edit_what) }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(6), dp(10), 0) }; bar.addView(label(str(S.edit), 17f, t.text).apply { typeface = medium }, LinearLayout.LayoutParams(0, -2, 1f))
        fun act(s: String, main: Boolean, f: () -> Unit) = label(s, 15f, if (main) t.onAccent else t.link).apply { typeface = medium; gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0); if (main) background = GradientDrawable().apply { cornerRadius = dp(18f); setColor(t.accent) }; setOnClickListener { f() } }.also { bar.addView(it, LinearLayout.LayoutParams(-2, dp(36)).apply { topMargin = dp(6); bottomMargin = dp(6); marginStart = dp(4) }) }
        act(str(S.cancel), false) { finish() }; val save = act(str(S.save), true) { if (changed()) { val s = SpannableStringBuilder(edit.text); val keep = rich && !plain.isChecked; store.edit(id, s.toString()) { if (keep) Rich.write(s) else null } }; finish() }
        edit.watch { val ok = it.isNotBlank(); save.isEnabled = ok; save.alpha = if (ok) 1f else .4f; guard?.on = changed() }
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = GradientDrawable().apply { cornerRadius = dp(22f); setColor(t.bg) }; isClickable = true; addView(bar); addView(note); addView(edit, LinearLayout.LayoutParams(-1, 0, 1f)); addView(plain, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(14); bottomMargin = dp(4) }) }
        val root = FrameLayout(this).apply { addView(object : FrameLayout(this@ClipEditActivity) { override fun onMeasure(ws: Int, hs: Int) = super.onMeasure(MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(ws), dp(600)), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(hs), dp(380)), MeasureSpec.EXACTLY)) }.apply { setPadding(dp(12), dp(12), dp(12), dp(12)); addView(card) }, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)); setOnClickListener { leave() } }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false); Page.inset(root); setContentView(root); guard = BackGuard(this, ::leave)
        store.full(id, { it to runCatching { Rich.open(it) }.getOrNull() }) { (c, s) -> if (isFinishing || c.secret || c.image) { finish(); return@full }; rich = s != null; edit.setText(s ?: c.text); was = edit.text.toString(); edit.isEnabled = true; edit.setSelection(edit.length()); edit.requestFocus(); note.visibility = if (c.html != null && !rich) View.VISIBLE else View.GONE; plain.visibility = if (rich) View.VISIBLE else View.GONE; guard?.on = false }
    }
    private fun changed() = was != null && (edit.text.toString() != was || rich && plain.isChecked)
    /** Beside the card, or back: nothing that was written gets lost by accident. */
    private fun leave() { if (!changed()) finish() else android.app.AlertDialog.Builder(this).setMessage(str(S.drop_ask)).setPositiveButton(str(S.drop)) { _, _ -> finish() }.setNegativeButton(str(S.editor_stay), null).show() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = leave()
    companion object { const val ID = "id" }
}
