package dev.typemore.ime.settings

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import dev.typemore.ime.ui.Mascot
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium

/** What each release brought, for the window that opens with the settings after an update. How to write one: docs/development.md, "更新介绍". */
object News {
    /** One line of it, and the page of the settings it is about, by its name in SettingsScreen, if it has one. */
    class Item(@JvmField val title: Int, @JvmField val sub: Int, @JvmField val page: String? = null)
    class Release(@JvmField val version: String, @JvmField vararg val items: Item)

    /** The newest first. The release workflow looks for the version it is about to publish here. */
    val all = listOf(
        Release("0.4.1", Item(S.news_expand, S.news_expand_sub), Item(S.news_number, S.news_number_sub)),
        Release("0.4.0", Item(S.news_find, S.news_find_sub), Item(S.news_leave, S.news_leave_sub), Item(S.news_ayano, S.news_ayano_sub)),
        Release("0.3.5", Item(S.news_retouch, S.news_retouch_sub, "clip"), Item(S.news_mail, S.news_mail_sub, "input"), Item(S.news_site, S.news_site_sub, "input"), Item(S.news_digits, S.news_digits_sub), Item(S.news_back, S.news_back_sub, "clip"), Item(S.news_small, S.news_small_sub)),
        Release("0.3.4", Item(S.news_check, S.news_check_sub, "tune"), Item(S.news_split, S.news_split_sub), Item(S.news_names, S.news_names_sub, "words"), Item(S.news_boxes, S.news_boxes_sub, "codes")),
        Release("0.3.3", Item(S.news_sentence, S.news_sentence_sub), Item(S.news_once, S.news_once_sub, "learned"), Item(S.news_complete, S.news_complete_sub), Item(S.news_long, S.news_long_sub)),
        Release("0.3.2", Item(S.news_pace, S.news_pace_sub, "touch"), Item(S.news_keep, S.news_keep_sub), Item(S.news_english, S.news_english_sub), Item(S.news_crash, S.news_crash_sub, "debug")),
        Release("0.3.1", Item(S.news_whole, S.news_whole_sub, "feel"), Item(S.news_slide, S.news_slide_sub, "touch"), Item(S.news_drop, S.news_drop_sub, "clip"), Item(S.news_caret, S.news_caret_sub, "translate")),
        Release("0.3.0", Item(S.news_chat, S.news_chat_sub, "tune"), Item(S.news_first, S.news_first_sub, "tune")),
        Release("0.2.10", Item(S.news_rub, S.news_rub_sub), Item(S.news_line, S.news_line_sub, "input")),
        Release("0.2.9", Item(S.news_tune, S.news_tune_sub, "tune"), Item(S.news_undoable, S.news_undoable_sub, "tune"), Item(S.news_mcp, S.news_mcp_sub, "mcp")),
        Release("0.2.8", Item(S.news_adapt, S.news_adapt_sub, "touch"), Item(S.news_habits, S.news_habits_sub, "touch"), Item(S.news_learned, S.news_learned_sub, "learned")),
        Release("0.2.7", Item(S.news_moe, S.news_moe_sub, "girl"), Item(S.news_motion, S.news_motion_sub)),
        Release("0.2.6", Item(S.news_side, S.news_side_sub, "hands"), Item(S.news_apps, S.news_apps_sub, "apps"), Item(S.news_pads, S.news_pads_sub, "adjust"), Item(S.news_drag, S.news_drag_sub, "clip")),
        Release("0.2.5", Item(S.news_syllable, S.news_syllable_sub, "input"), Item(S.news_backup, S.news_backup_sub, "backup"), Item(S.news_forms, S.news_forms_sub, "layouts"), Item(S.news_key, S.news_key_sub, "adjust"), Item(S.news_hold, S.news_hold_sub)),
        Release("0.2.4", Item(S.news_tools, S.news_tools_sub), Item(S.news_chosen, S.news_chosen_sub, "translate"), Item(S.news_undo, S.news_undo_sub), Item(S.news_enter, S.news_enter_sub), Item(S.news_shift, S.news_shift_sub)),
    )

    /** A test build comes with everything the release after it will have. */
    fun plain(version: String) = version.substringBefore('-')
    /** What came after the version [seen], empty for an unknown one, up to [now]. Where [seen] was withdrawn for a lower number, what that one brought. */
    fun since(seen: String, now: String, from: List<Release> = all): List<Release> { val v = plain(now); return if (seen.isNotEmpty() && Updates.newer(seen, v)) from.filter { it.version == v } else from.filter { !Updates.newer(it.version, v) && Updates.newer(it.version, seen) } }
}

/** The window with [releases] in it. [open] leads to a page; [closed] is told once the user is done with it, however that came about. */
class NewsWindow(act: Activity, theme: Theme, title: String, releases: List<News.Release>, open: (String) -> Unit, closed: () -> Unit) {
    private val dialog = Dialog(act)
    init {
        val c = act.resources.configuration; val p = Page(act, theme, "", null); val list = p.list; (list.parent as ViewGroup).removeView(list); list.setPadding(0, 0, 0, dp(4))
        for (r in releases) { if (releases.size > 1) p.section(r.version)
            for (i in r.items) { val page = i.page; val v = p.row(str(i.title), str(i.sub), f = if (page == null) null else ({ dialog.dismiss(); closed(); open(page) }))
                if (page != null) (v as LinearLayout).addView(ImageView(act).apply { setImageDrawable(act.getDrawable(R.drawable.ic_chevron_right)!!.mutate().apply { setTint(theme.textDim) }) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(8) }) } }
        val all = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20)); background = GradientDrawable().apply { setColor(theme.bg); cornerRadius = dp(28f) }; clipToOutline = true }
        // A phone on its side has no room to spare for her.
        if (c.screenHeightDp >= 480) all.addView(Greeter(act, theme), LinearLayout.LayoutParams(-1, dp(112)))
        all.addView(p.label(title, 22f, theme.text).apply { typeface = medium; gravity = Gravity.CENTER; if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(if (releases.size > 1) 0 else 16) })
        // Shrinks when there is more than fits, so that the button stays in sight.
        all.addView(ScrollView(act).apply { addView(list) }, LinearLayout.LayoutParams(-1, -2, 1f))
        val foot = Page(act, theme, "", null); foot.button(str(S.got_it)) { dialog.dismiss(); closed() }; (foot.list.parent as ViewGroup).removeView(foot.list); foot.list.setPadding(0, 0, 0, 0); all.addView(foot.list, LinearLayout.LayoutParams(-1, -2))
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setTitle(title); dialog.setContentView(all); dialog.setOnCancelListener { closed() }
        dialog.window!!.apply { setBackgroundDrawable(InsetDrawable(ColorDrawable(0), 0, dp(16), 0, dp(16))); setLayout(dp(minOf(c.screenWidthDp - 40, 420)), ViewGroup.LayoutParams.WRAP_CONTENT); attributes = attributes.apply { this.title = title } }
        dialog.show()
    }
    /** Takes it away without the user having seen to it. */
    fun drop() = dialog.dismiss()

    /** The girl of the space bar, on it. */
    @android.annotation.SuppressLint("ViewConstructor") private class Greeter(act: Activity, theme: Theme) : FrameLayout(act) {
        private val guest = Mascot(act, theme)
        init { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS; addView(View(act).apply { background = GradientDrawable().apply { setColor(theme.key); cornerRadius = dp(8f) } }, LayoutParams(dp(180), dp(26), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)); addView(guest); setOnClickListener { guest.jump() } }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); guest.stand((r - l) / 2f, b - t - dp(26f), dp(76f)) }
    }
}
