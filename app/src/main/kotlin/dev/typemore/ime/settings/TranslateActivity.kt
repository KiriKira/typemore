package dev.typemore.ime.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.string as S
import dev.typemore.ime.llm.Incoming
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.str
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium

/** "Translate" in the text selection menu of any app, and in the share sheet. */
class TranslateActivity : Activity(), Llm.Listener {
    private var call: Llm.Call? = null; private lateinit var out: TextView; private var result = ""
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Prefs.init(this); val t = Theme(this); val text = (intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString()?.trim().orEmpty().take(20_000); if (text.isEmpty()) { finish(); return }
        fun tv(s: String, size: Float, c: Int) = TextView(this).apply { this.text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(c) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(18), dp(20), dp(8)); setBackgroundColor(t.bg) }; val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(text, 13.5f, t.textDim).apply { maxLines = 5; ellipsize = android.text.TextUtils.TruncateAt.END }); out = tv(str(S.tr_busy), 18f, t.text).apply { setPadding(0, dp(12), 0, dp(12)); setTextIsSelectable(true); setLineSpacing(0f, 1.15f) }; col.addView(out)
        root.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f)); val bar = LinearLayout(this).apply { gravity = Gravity.END }; fun act(s: String, f: () -> Unit) = bar.addView(tv(s, 15f, t.link).apply { typeface = medium; gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); setOnClickListener { f() } }, LinearLayout.LayoutParams(-2, dp(48)))
        if (intent.action == Intent.ACTION_PROCESS_TEXT && !intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)) act(str(S.tr_replace)) { if (result.isNotEmpty()) { setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, result)); finish() } }
        act(str(S.key_copy)) { if (result.isNotEmpty()) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(str(S.tr_result), result)); finish() } }; act(str(S.close)) { finish() }; root.addView(bar)
        setContentView(root); fit(); window.setGravity(Gravity.CENTER); (root.layoutParams as ViewGroup.LayoutParams).height = -1; call = Incoming.start(text, this)
    }
    private fun fit() { val m = resources.displayMetrics; window.setLayout(minOf(m.widthPixels - dp(32), dp(480)), minOf((m.heightPixels * .6f).toInt(), dp(420))) }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); fit() }
    override fun onDestroy() { call?.cancel(); super.onDestroy() }
    override fun onSwitch(note: String) = Incoming.notice(this, note)
    override fun onText(soFar: String) = runOnUiThread { out.text = soFar }
    override fun onDone(text: String) = runOnUiThread { result = text; out.text = text }
    override fun onError(message: String) = runOnUiThread { out.text = message }
}
