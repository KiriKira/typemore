package dev.typemore.ime.settings

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.PersistableBundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.count
import dev.typemore.ime.ime.Habits
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.llm.Providers
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.str
import dev.typemore.ime.tune.Done
import dev.typemore.ime.tune.Knobs
import dev.typemore.ime.tune.Mcp
import dev.typemore.ime.tune.Plan
import dev.typemore.ime.tune.Plans
import dev.typemore.ime.tune.Share
import dev.typemore.ime.tune.Tuner
import dev.typemore.ime.ui.Girls
import dev.typemore.ime.ui.Pairs
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium
import java.util.concurrent.Executors

/** Conversational AI tuning with Ayano, plus LAN MCP and proposal review/history pages. */
class TunePages(private val act: SettingsScreen) {
    init { Plans.init(act) }
    private var draft = ""
    private var fieldOpen = false
    private val pickedDomains = LinkedHashSet<String>()
    private var fieldNote = ""
    private var words: List<Share.Word>? = null
    private var on: Page? = null
    private var asked = 0
    private val work = Executors.newSingleThreadExecutor { Thread(it, "typemore-share").apply { isDaemon = true } }
    private val plans: () -> Unit = { again(); read(::again) }
    private val calls: () -> Unit = { again() }
    private val run: () -> Unit = { live() }
    private var shownSig: Any? = null; private var shownLast: Long? = null
    private var liveMsgId = -1L
    private var liveText: TextView? = null
    private var liveSteps: TextView? = null
    private var composerInput: EditText? = null
    /** The answers so far to the questions of the message [answering]: what was typed and what was picked. The page is built anew more often than one thinks. */
    private var answering = -1L; private val typed = HashMap<Int, String>(); private val picked = HashMap<Int, LinkedHashSet<String>>()
    /** Whoever has scrolled up to read is not taken back down by what goes on below. */ private var stay = false

    /** While the settings are in front. */
    fun watch(yes: Boolean) {
        if (yes) { Plans.watchers += plans; Tuner.watchers += run; Mcp.watcher = calls; if (words != null) read(::again) }
        else { Plans.watchers -= plans; Tuner.watchers -= run; Mcp.watcher = null }
    }

    private fun again() { on?.let { if (act.showing(it)) { stay = !it.low; act.show(false) } } }
    private fun read(then: () -> Unit) {
        val n = ++asked
        work.execute {
            val l = Share.read(act.applicationContext)
            act.runOnUiThread { if (n == asked && !act.isDestroyed) { words = l; then() } }
        }
    }
    private fun seen() = (words ?: emptyList()).filter { it.on }
    private fun ago(t: Long): String {
        val s = (System.currentTimeMillis() - t) / 1000
        return when {
            s < 60 -> str(S.ago_now)
            s < 3600 -> str(S.ago_min, s / 60)
            s < 86400 -> str(S.ago_h, s / 3600)
            else -> count(R.plurals.ago_days, (s / 86400).toInt())
        }
    }

    private fun avatarFor(mood: Tuner.Mood): Int {
        val g = Girls.now
        return when (mood) {
            Tuner.Mood.HI -> g.hi
            Tuner.Mood.THINK -> g.think
            Tuner.Mood.ASK -> g.ask
            Tuner.Mood.DONE -> g.done
        }
    }

    private fun sig(): Any {
        val last = Tuner.chat.lastOrNull()
        return listOf(Tuner.state, Tuner.chat.size, last?.id, last?.mood, last?.answered, last?.planId, last?.questions?.size)
    }

    // ------------------------------------------------------------------------------------------ chat main page

    fun main(p: Page) {
        on = p
        shownSig = sig(); shownLast = Tuner.chat.lastOrNull()?.id
        liveMsgId = -1L; liveText = null; liveSteps = null; composerInput = null
        if (words == null) read(::again)

        val ready = Profiles.all().filter { it.ready }
        val chosen = ready.takeIf { it.isNotEmpty() }?.let(::model)

        // Header quick action: New chat when there is an active or past chat transcript
        if (Tuner.chat.isNotEmpty()) {
            p.bar.addView(pillButton(p.theme, str(S.tune_chat_new), false) {
                Tuner.reset(); fieldOpen = false; pickedDomains.clear(); fieldNote = ""; draft = ""; act.show(false)
            })
        }
        p.bar.addView(pillButton(p.theme, "MCP", Mcp.on) { act.go("mcp") }.apply { contentDescription = str(S.page_mcp) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })

        // Compact top strip under title bar: model, thinking level, words filter, history
        p.root.addView(topStrip(p, ready, chosen), 1, LinearLayout.LayoutParams(-1, -2))

        // Pending plans from MCP (or other waiting plans not currently displayed inline in chat)
        val chatPlanIds = Tuner.chat.mapNotNull { it.planId }.toSet()
        val extraWaiting = Plans.waiting.filter { it.id !in chatPlanIds }
        for (x in extraWaiting) {
            p.loose(planBanner(p.theme, x))
        }

        // 1. What she can do, and that it is early for some of it
        val h = Habits.over(7)
        val fresh = words != null && h.keys < 200 && seen().size < 20
        ayanoBubble(p, Tuner.Mood.HI, str(S.tune_chat_intro) + if (fresh) "\n\n" + str(S.tune_chat_tip_new) else "")

        if (chosen == null) {
            // No provider configured yet
            ayanoBubble(p, Tuner.Mood.ASK, str(S.tune_chat_no_provider)) { box ->
                box.addView(actionButton(p.theme, str(S.page_translate), true) { act.go("translate") }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(10) })
            }
        } else {
            // 2. Ayano's mode-selection bubble (🤨？) with selectable option boxes
            ayanoBubble(p, Tuner.Mood.ASK, str(S.tune_chat_ask_mode)) { box ->
                val enabled = !Tuner.active
                // Standard check-up
                box.addView(modeCard(p.theme, str(S.tune_mode_checkup), str(S.tune_mode_checkup_sub), false, enabled) {
                    launchGoal(chosen, Tuner.Goal.CHECKUP, "", str(S.tune_mode_checkup))
                }, cardLp())
                // Let Ayano ask
                box.addView(modeCard(p.theme, str(S.tune_mode_talk), str(S.tune_mode_talk_sub), false, enabled) {
                    launchGoal(chosen, Tuner.Goal.TALK, "", str(S.tune_mode_talk))
                }, cardLp())
                // Boost domain words / expand vocabulary (expandable checkbox selector right inside the bubble!)
                box.addView(modeCard(p.theme, str(S.tune_mode_field), str(S.tune_mode_field_sub), fieldOpen, enabled) {
                    fieldOpen = !fieldOpen; act.show(false)
                }, cardLp())
                if (fieldOpen) {
                    box.addView(domainPicker(p.theme, chosen, enabled), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                }
                // Custom request
                box.addView(modeCard(p.theme, str(S.tune_mode_custom), str(S.tune_mode_custom_sub), false, enabled) {
                    composerInput?.let { it.requestFocus(); act.getSystemService(InputMethodManager::class.java).showSoftInput(it, 0) }
                }, cardLp())
                box.addView(TextView(act).apply { text = str(S.tune_chat_sent, chosen.name); setTextColor(p.theme.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); setLineSpacing(0f, 1.2f); setPadding(dp(2), dp(10), dp(2), 0) })
            }

            // 3. Live chat transcript bubbles (User + Ayano)
            val msgs = Tuner.chat.toList()
            for ((idx, m) in msgs.withIndex()) {
                val isLast = idx == msgs.lastIndex
                if (m.fromUser) {
                    userBubble(p, m.text)
                } else {
                    renderBotMsg(p, m, chosen, isLast)
                }
            }

            // 4. Pinned bottom chat composer bar
            p.root.addView(composer(p.theme, chosen), LinearLayout.LayoutParams(-1, -2))
        }

        if (!stay && (Tuner.chat.isNotEmpty() || fieldOpen)) p.scrollToBottom(); stay = false
    }

    private fun cardLp() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }

    private fun topStrip(p: Page, ready: List<Profile>, chosen: Profile?): View {
        val t = p.theme
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(2), dp(16), dp(8)) }
        fun addPill(label: String, accent: Boolean = false, click: () -> Unit) {
            row.addView(pillButton(t, label, accent, click), LinearLayout.LayoutParams(-2, dp(32)).apply { marginEnd = dp(8) })
        }
        if (chosen != null) {
            addPill("${chosen.name} · ${chosen.model} ▾") {
                AlertDialog.Builder(act).setTitle(str(S.tune_model))
                    .setSingleChoiceItems(ready.map { "${it.name} · ${it.model}" }.toTypedArray(), ready.indexOf(chosen)) { d, i ->
                        d.dismiss(); Prefs.tuneModel = ready[i].id; act.show(false)
                    }.show()
            }
            if (Providers.depth(chosen, 1) != null) {
                val levels = listOf(str(S.tune_low), str(S.tune_mid), str(S.tune_high))
                addPill("${str(S.tune_level)}·${levels.getOrElse(Prefs.tuneLevel) { levels[1] }} ▾") {
                    AlertDialog.Builder(act).setTitle(str(S.tune_level))
                        .setSingleChoiceItems(levels.toTypedArray(), Prefs.tuneLevel.coerceIn(0, 2)) { d, i ->
                            d.dismiss(); Prefs.tuneLevel = i; act.show(false)
                        }.show()
                }
            }
        }
        val wordsLabel = words?.let { "${str(S.tune_words)} · ${count(R.plurals.n_words, seen().size)}" } ?: str(S.tune_words)
        addPill(wordsLabel) { act.go("share") }
        val logCount = Plans.log.size + if (Prefs.pairs.isNotEmpty()) 1 else 0
        if (logCount > 0) {
            addPill("${str(S.tune_chat_history)} (${Plans.log.size})") { act.go("tune_log") }
        }
        return HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun domainPicker(t: Theme, chosen: Profile, enabled: Boolean): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(t.bg); cornerRadius = dp(12f); setStroke(maxOf(1, dp(1f).toInt()), t.divider) }
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val domains = str(S.tune_domains).split('|').map { it.trim() }.filter { it.isNotEmpty() }
        val flow = Flow(act)
        for (d in domains) {
            val c = Chip(act, t, d, null, d in pickedDomains, strike = false)
            c.minimumHeight = dp(36)
            if (enabled) {
                c.isClickable = true
                c.setOnClickListener {
                    c.isActivated = !c.isActivated; c.ink()
                    if (c.isActivated) pickedDomains += d else pickedDomains -= d
                }
            }
            flow.addView(c)
        }
        box.addView(flow, LinearLayout.LayoutParams(-1, -2))
        val note = EditText(act).apply {
            setText(fieldNote); hint = str(S.tune_field_hint)
            setTextColor(t.text); setHintTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = GradientDrawable().apply { setColor(t.card); cornerRadius = dp(10f); setStroke(maxOf(1, dp(1f).toInt()), t.divider) }
            setPadding(dp(10), dp(8), dp(10), dp(8)); isEnabled = enabled
            watch { fieldNote = it }
        }
        box.addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(actionButton(t, str(S.tune_start), true) {
            if (!enabled) return@actionButton
            val parts = ArrayList<String>()
            parts.addAll(pickedDomains)
            if (fieldNote.isNotBlank()) parts += fieldNote.trim()
            if (parts.isEmpty()) { act.toast(str(S.tune_field_hint)); return@actionButton }
            val joined = parts.joinToString("、")
            fieldOpen = false
            launchGoal(chosen, Tuner.Goal.FIELD, str(S.tune_field_prompt, joined), "${str(S.tune_mode_field)}：$joined")
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
        return box
    }

    private fun ayanoBubble(p: Page, mood: Tuner.Mood, text: String, extra: ((LinearLayout) -> Unit)? = null): TextView {
        val t = p.theme
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; setPadding(0, dp(6), dp(20), dp(6)) }
        row.addView(avatarView(t, mood), LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10); topMargin = dp(2) })
        val bubble = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(t.card); cornerRadius = dp(16f) }
            setPadding(dp(14), dp(10), dp(14), dp(12))
        }
        val tv = TextView(act).apply {
            this.text = text; setTextColor(t.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setLineSpacing(0f, 1.25f); setTextIsSelectable(true)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        bubble.addView(tv, LinearLayout.LayoutParams(-1, -2))
        extra?.invoke(bubble)
        row.addView(bubble, LinearLayout.LayoutParams(0, -2, 1f))
        p.loose(row)
        return tv
    }

    private fun userBubble(p: Page, text: String) {
        val t = p.theme
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(dp(48), dp(6), 0, dp(6)) }
        val tv = TextView(act).apply {
            this.text = text; setTextColor(t.onAccent); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setLineSpacing(0f, 1.25f)
            background = GradientDrawable().apply { setColor(t.accent); cornerRadius = dp(16f) }
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        row.addView(tv, LinearLayout.LayoutParams(-2, -2))
        p.loose(row)
    }

    private fun renderBotMsg(p: Page, m: Tuner.Msg, chosen: Profile, isLast: Boolean) {
        val t = p.theme
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; setPadding(0, dp(6), dp(12), dp(6)) }
        row.addView(avatarView(t, m.mood), LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10); topMargin = dp(2) })
        val bubble = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(t.card); cornerRadius = dp(16f) }
            setPadding(dp(14), dp(10), dp(14), dp(12))
        }

        // Step progress lines (tool calls)
        val stepsTv = TextView(act).apply {
            setTextColor(t.link); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setLineSpacing(0f, 1.2f)
            setPadding(0, 0, 0, dp(6))
            text = m.steps.joinToString("\n") { "✓ $it" }
            visibility = if (m.steps.isEmpty()) View.GONE else View.VISIBLE
        }
        bubble.addView(stepsTv, LinearLayout.LayoutParams(-1, -2))

        // Main text
        val textTv = TextView(act).apply {
            setTextColor(if (m.error) t.danger else t.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setLineSpacing(0f, 1.25f); setTextIsSelectable(true)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            text = m.text.ifBlank { if (isLast && Tuner.state == Tuner.State.RUNNING) str(S.tune_think) else "" }
            visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
        bubble.addView(textTv, LinearLayout.LayoutParams(-1, -2))

        if (isLast && Tuner.active && m.mood == Tuner.Mood.THINK) {
            liveMsgId = m.id; liveText = textTv; liveSteps = stepsTv
        }

        // Inline interactive questions card (ASK 🤨？)
        if (m.questions.isNotEmpty() && (m.answered || Tuner.state != Tuner.State.ASKING)) {
            for (q in m.questions) bubble.addView(TextView(act).apply { text = q.text; setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setPadding(0, dp(6), 0, 0) })
        } else if (m.questions.isNotEmpty()) {
            if (answering != m.id) { answering = m.id; typed.clear(); picked.clear() }
            val answers = ArrayList<() -> String>()
            for ((n, q) in m.questions.withIndex()) {
                bubble.addView(TextView(act).apply {
                    text = q.text; typeface = medium; setTextColor(t.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, dp(10), 0, dp(4))
                })
                if (q.multi && q.options.isNotEmpty()) {
                    bubble.addView(TextView(act).apply {
                        text = str(S.tune_chat_multi_hint); setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, 0, 0, dp(4))
                    })
                }
                val selected = picked.getOrPut(n) { LinkedHashSet() }
                lateinit var edit: EditText
                if (q.options.isNotEmpty()) {
                    lateinit var f: Flow
                    f = Flow(act)
                    for ((i, opt) in q.options.withIndex()) {
                        val c = Chip(act, t, opt, null, opt in selected, strike = false)
                        c.minimumHeight = dp(38); c.isClickable = true
                        c.setOnClickListener {
                            if (q.multi) {
                                c.isActivated = !c.isActivated; c.ink()
                                if (c.isActivated) selected += opt else selected -= opt
                            } else {
                                c.isActivated = !c.isActivated; c.ink()
                                for (k in 0 until f.childCount) if (k != i) (f.getChildAt(k) as Chip).run { isActivated = false; ink() }
                                selected.clear(); if (c.isActivated) selected += opt
                                edit.setText(if (c.isActivated) opt else "")
                            }
                        }
                        f.addView(c)
                    }
                    bubble.addView(f, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                }
                edit = EditText(act).apply {
                    setText(typed[n].orEmpty()); watch { typed[n] = it }
                    hint = str(S.tune_answer); setTextColor(t.text); setHintTextColor(t.textDim)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); minLines = 1
                    background = GradientDrawable().apply { setColor(t.bg); cornerRadius = dp(10f); setStroke(maxOf(1, dp(1f).toInt()), t.divider) }
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
                bubble.addView(edit, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                answers += {
                    val typed = edit.text.toString().trim()
                    if (q.multi) (selected.toList() + listOfNotNull(typed.takeIf { it.isNotEmpty() && it !in selected })).joinToString("、")
                    else typed.ifEmpty { selected.firstOrNull() ?: "" }
                }
            }
            bubble.addView(actionButton(t, str(S.tune_submit), true) { Tuner.answer(answers.map { it() }) }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(10) })
            bubble.addView(actionButton(t, str(S.tune_now), false) { Tuner.answer(null) }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(6) })
        }

        // Inline proposal card (😃！)
        m.planId?.takeIf { x -> Tuner.chat.last { it.planId == x }.id == m.id }?.let { pid ->
            val waiting = Plans.find(pid)
            val past = Plans.past(pid)
            when {
                waiting != null -> bubble.addView(inlinePlanCard(t, waiting.title, waiting.groups.filter { it.on }.joinToString("\n") { "· " + title(it) }.ifEmpty { str(S.tune_none_on) }, str(if (Plans.busy) S.tune_running else S.tune_apply), true, { act.go("plan:$pid") }) { carry(waiting) {} }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
                past != null -> bubble.addView(inlinePlanCard(t, past.plan.title, str(if (past.undone) S.tune_undone else S.tune_chat_plan_applied), str(S.tune_look), false) { act.go("done:$pid") }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
                else -> bubble.addView(TextView(act).apply { text = str(S.tune_chat_plan_rejected); setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setPadding(0, dp(8), 0, 0) })
            }
        }

        if (isLast && Tuner.state == Tuner.State.FAILED) {
            bubble.addView(actionButton(t, str(S.tune_again), m.planId == null) {
                Tuner.retry(act, chosen, seen())
            }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(10) })
        }

        if (m.note.isNotEmpty()) bubble.addView(TextView(act).apply { text = m.note; setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setLineSpacing(0f, 1.2f); setPadding(0, dp(8), 0, 0) })

        row.addView(bubble, LinearLayout.LayoutParams(0, -2, 1f))
        p.loose(row)
    }

    private fun composer(t: Theme, chosen: Profile): View {
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.card); setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        if (Tuner.active) {
            val status = TextView(act).apply {
                text = str(if (Tuner.state == Tuner.State.ASKING) S.tune_asking else S.tune_think)
                setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            bar.addView(status, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
            bar.addView(pillButton(t, str(S.tune_stop), false) { Tuner.stop(); act.show(false) }, LinearLayout.LayoutParams(-2, dp(38)))
            return bar
        }
        val input = EditText(act).apply {
            setText(draft); setSelection(draft.length)
            hint = str(if (Tuner.canFollowUp) S.tune_chat_followup_hint else S.tune_chat_input_hint)
            setTextColor(t.text); setHintTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            maxLines = 4; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            background = GradientDrawable().apply { setColor(t.bg); cornerRadius = dp(18f); setStroke(maxOf(1, dp(1f).toInt()), t.divider) }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            watch { draft = it }
        }
        composerInput = input
        bar.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        bar.addView(pillButton(t, str(S.tune_chat_send), true) {
            val text = draft.trim()
            if (text.isEmpty()) { act.toast(str(S.tune_more_hint)); return@pillButton }
            draft = ""; input.setText("")
            sendChat(chosen, text)
        }, LinearLayout.LayoutParams(-2, dp(40)))
        return bar
    }

    private fun launchGoal(p: Profile, g: Tuner.Goal, more: String, userText: String) {
        val w = words
        if (w == null) { read { launchGoal(p, g, more, userText) }; return }
        Tuner.start(act, p, g, more, seen(), userText)
    }

    private fun sendChat(p: Profile, text: String) {
        val w = words
        if (w == null) { read { sendChat(p, text) }; return }
        Tuner.followUp(act, p, text, seen())
    }

    private fun avatarView(t: Theme, mood: Tuner.Mood): ImageView = ImageView(act).apply {
        setImageResource(avatarFor(mood))
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { setColor(t.chip); shape = GradientDrawable.OVAL }
        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setOval(0, 0, v.width, v.height) }
        clipToOutline = true
    }

    private fun modeCard(t: Theme, title: String, sub: String, active: Boolean, enabled: Boolean, click: () -> Unit): View {
        val v = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val fill = GradientDrawable().apply {
                setColor(if (active) t.chip else t.bg); cornerRadius = dp(12f)
                setStroke(maxOf(1, dp(if (active) 1.5f else 1f).toInt()), if (active) t.link else t.divider)
            }
            background = RippleDrawable(ColorStateList.valueOf(t.press), fill, null)
            setPadding(dp(12), dp(9), dp(12), dp(9)); isEnabled = enabled; alpha = if (enabled) 1f else 0.55f
            addView(TextView(act).apply { text = title; typeface = medium; setTextColor(if (active) t.link else t.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f) })
            addView(TextView(act).apply { text = sub; setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); setPadding(0, dp(2), 0, 0) })
            if (enabled) setOnClickListener { click() }
        }
        return v
    }

    private fun inlinePlanCard(t: Theme, title: String, sub: String, btn: String, primary: Boolean, /** To see all of it, where the button does something else. */ look: (() -> Unit)? = null, click: () -> Unit): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(t.bg); cornerRadius = dp(12f); setStroke(maxOf(1, dp(1.2f).toInt()), if (primary) t.accent else t.divider) }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(TextView(act).apply { text = title; typeface = medium; setTextColor(t.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f) })
            addView(TextView(act).apply { text = sub; setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setLineSpacing(0f, 1.2f); setPadding(0, dp(3), 0, dp(8)) })
            addView(actionButton(t, btn, primary, click), LinearLayout.LayoutParams(-1, dp(40)))
            if (look != null) addView(actionButton(t, str(S.tune_look), false, look), LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(6) })
        }
        return box
    }

    private fun planBanner(t: Theme, x: Plan): View = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        val fill = GradientDrawable().apply { setColor(t.chip); cornerRadius = dp(14f) }
        background = RippleDrawable(ColorStateList.valueOf(t.press), fill, null)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(act).apply { text = "${str(S.tune_waiting)} · ${x.title}"; typeface = medium; setTextColor(t.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) })
            addView(TextView(act).apply { text = "${str(S.tune_from, x.from, ago(x.at))} · ${str(S.tune_items, x.groups.size)}"; setTextColor(t.textDim); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(act).apply { text = str(S.tune_look); typeface = medium; setTextColor(t.link); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f) })
        setOnClickListener { act.go("plan:${x.id}") }
    }

    private fun pillButton(t: Theme, label: String, accent: Boolean, click: () -> Unit) = TextView(act).apply {
        text = label; gravity = Gravity.CENTER; typeface = medium; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(if (accent) t.onAccent else t.text)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        background = RippleDrawable(ColorStateList.valueOf(t.press), GradientDrawable().apply {
            cornerRadius = dp(16f); setColor(if (accent) t.accent else t.card)
            if (!accent) setStroke(maxOf(1, dp(1f).toInt()), t.divider)
        }, null)
        setOnClickListener { click() }
    }

    private fun actionButton(t: Theme, label: String, primary: Boolean, click: () -> Unit) = TextView(act).apply {
        text = label; gravity = Gravity.CENTER; typeface = medium; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        setTextColor(if (primary) t.onAccent else t.text)
        background = RippleDrawable(ColorStateList.valueOf(t.press), GradientDrawable().apply { cornerRadius = dp(20f); setColor(if (primary) t.accent else t.chip) }, null)
        setOnClickListener { click() }
    }

    private fun model(l: List<Profile>) = l.firstOrNull { it.id == Prefs.tuneModel } ?: l.firstOrNull { it.on } ?: l[0]
    private fun shares(p: Page) = p.row(str(S.tune_words), null, words?.let { count(R.plurals.n_words, seen().size) } ?: "…") { act.go("share") }
    private fun offered(p: Page, x: Plan) = p.row(x.title, str(S.tune_from, x.from, ago(x.at)), str(S.tune_items, x.groups.size)) { act.go("plan:${x.id}") }

    /** Text that streams in goes into the active bubble in place; structural changes rebuild the chat. */
    private fun live() {
        val p = on ?: return
        if (!act.showing(p)) return
        if (!(act.at("tune") || act.at("run"))) return
        val last = Tuner.chat.lastOrNull()
        if (shownSig == sig() && last != null && last.id == liveMsgId && Tuner.state == Tuner.State.RUNNING) {
            liveSteps?.let { tv -> tv.text = last.steps.joinToString("\n") { "✓ $it" }; tv.visibility = if (last.steps.isEmpty()) View.GONE else View.VISIBLE }
            val low = p.low; liveText?.let { tv -> tv.text = last.text.ifBlank { str(S.tune_think) }; tv.visibility = View.VISIBLE }
            if (low) p.scrollToBottom()
        } else {
            stay = !p.low && last?.id == shownLast; act.show(false)
        }
    }

    // ------------------------------------------------------------------------------------------ history, share, plan, done, mcp

    fun history(p: Page) {
        on = p
        val waiting = Plans.waiting
        if (waiting.isNotEmpty()) { p.section(str(S.tune_waiting)); for (x in waiting) offered(p, x) }
        val log = Plans.log
        if (log.isNotEmpty()) {
            p.section(str(S.tune_past))
            for (d in log) p.row(d.plan.title, str(S.tune_from, d.plan.from, ago(d.plan.at)), if (d.undone) str(S.tune_undone) else str(S.tune_items, d.plan.groups.size)) { act.go("done:${d.plan.id}") }
        }
        if (Prefs.pairs.isNotEmpty()) {
            p.section(str(S.tune_pairs))
            for ((k, v) in Pairs.read()) p.row(Knobs.title("pair:$k"), null, Knobs.say("pair:$k", "$v"), f = null)
            p.row(str(S.tune_pairs_clear)) { Prefs.pairs = ""; act.show(false) }
        }
        if (waiting.isEmpty() && log.isEmpty() && Prefs.pairs.isEmpty()) p.note(str(S.tune_nothing))
    }

    /** Every word is a chip; a tap takes it out. */
    fun share(p: Page) {
        on = p; val l = words; if (l == null) { read(::again); p.note("…"); return }
        val most = listOf(100, 300, 500, 1000)
        p.choice(str(S.tune_most), null, most.map { count(R.plurals.n_words, it) }, most.indexOf(Prefs.tuneMost).coerceAtLeast(0)) { Prefs.tuneMost = most[it]; read(::again) }
        if (l.isEmpty()) { p.note(str(S.tune_none)); return }
        p.note(str(S.tune_share_note)); p.note(str(S.tune_also))
        val (doubt, rest) = l.partition { it.doubt }
        fun some(v: List<Share.Word>) = chips(p, v.map { it.text to null }, { v[it].on }) { i, on -> Plans.choose(v[i].id, on) }
        if (doubt.isNotEmpty()) { p.section(str(S.tune_doubt)); some(doubt) }
        p.section(str(S.tune_words)); some(rest)
    }

    /** [set] is null where nothing can be chosen. */
    private fun chips(p: Page, l: List<Pair<String, String?>>, on: (Int) -> Boolean, /** One of them, not some taken out. */ one: Boolean = false, set: ((Int, Boolean) -> Unit)?): Flow {
        val f = Flow(act); val t = p.theme
        for ((i, w) in l.withIndex()) {
            val v = Chip(act, t, w.first, w.second, on(i), !one)
            if (set != null) { v.minimumHeight = dp(40); v.isClickable = true; v.setOnClickListener { v.isActivated = !v.isActivated; v.ink(); set(i, v.isActivated) } }
            f.addView(v)
        }
        p.loose(f); return f
    }

    fun plan(p: Page, id: String) {
        on = p; val x = Plans.find(id)
        if (x == null) { if (Plans.past(id) != null) done(p, id) else p.note(str(S.tune_nothing)); return }
        p.note(str(S.tune_from, x.from, ago(x.at))); items(p, x, true)
        if (Plans.busy) { p.note(str(S.tune_running)); return }
        p.button(str(S.tune_apply)) { carry(x) { if (!act.isDestroyed && act.at("plan:$id")) act.turn("done:$id") } }
        p.button(str(S.tune_reject), false) { Plans.refuse(x); if (act.at("plan:$id")) act.back() }
    }

    private fun carry(x: Plan, then: () -> Unit) { if (x.chosen.isEmpty()) act.toast(str(S.tune_none_on)) else Plans.apply(act, x) { ok -> act.toast(str(if (ok) S.tune_applied else S.tune_partly)); then() } }

    /** A line for each group, with one switch for all of it; what is in it is a tap away. */
    private fun items(p: Page, x: Plan, choose: Boolean) {
        for (g in x.groups) { val open = { act.go("part:${x.id}:${g.key}") }
            if (choose) p.both(title(g), some(g), g.on, set = { g.on = it; Plans.touched() }, f = open) else p.row(title(g), some(g), f = open) }
    }
    private fun title(g: Plan.Group): String { val n = count(R.plurals.n_words, g.items.size); return when (g.part) {
        Plan.Part.SLIPS -> str(S.tune_part_slips); Plan.Part.SOUNDS_ON -> str(S.tune_part_sounds_on); Plan.Part.SOUNDS_OFF -> str(S.tune_part_sounds_off)
        Plan.Part.FIELD -> str(S.tune_part_field, g.name, n); Plan.Part.BOOST -> str(S.tune_boost, n); Plan.Part.ADD -> str(S.tune_add, n); Plan.Part.FORGET -> str(S.tune_forget, n); Plan.Part.NEVER -> str(S.tune_never, n)
        Plan.Part.OTHER -> g.items[0].let { str(S.tune_change, Knobs.title(it.name), Knobs.say(it.name, it.value)) } } }
    /** The first few of it. */
    private fun some(g: Plan.Group): String? { if (g.part == Plan.Part.OTHER) return g.items[0].why.ifEmpty { null }; val few = if (g.part == Plan.Part.SLIPS) 2 else 5
        return g.items.take(few).joinToString(" · ") { if (g.part == Plan.Part.SLIPS) Knobs.title(it.name) else if (it.what == Plan.What.SET) Knobs.title(it.name).substringAfter(' ') else it.name } + if (g.items.size > few) " …" else "" }

    private fun group(at: String): Triple<Plan, Plan.Group, Boolean>? { val id = at.substringBefore(':'); val open = Plans.find(id); val x = open ?: Plans.past(id)?.plan ?: return null; return x.groups.firstOrNull { it.key == at.substringAfter(':') }?.let { Triple(x, it, open != null) } }
    fun partTitle(at: String): String = group(at)?.let { title(it.second) } ?: str(S.page_plan)
    /** Everything in one group, for whoever wants to leave some of it out. */
    fun part(p: Page, at: String) {
        on = p; val (_, g, choose) = group(at) ?: return p.note(str(S.tune_nothing))
        for (i in g.of(Plan.What.SET)) { val to = Knobs.say(i.name, i.value)
            if (choose) p.toggle(if (g.part == Plan.Part.SLIPS) Knobs.title(i.name) else str(S.tune_change, Knobs.title(i.name), to), i.why, i.on) { i.on = it; Plans.touched() } else p.row(Knobs.title(i.name), i.why, to, f = null) }
        for ((w, title) in listOf(Plan.What.BOOST to S.tune_boost, Plan.What.ADD to S.tune_add, Plan.What.FORGET to S.tune_forget, Plan.What.NEVER to S.tune_never)) {
            val l = g.of(w); if (l.isEmpty()) continue; if (g.part == Plan.Part.FIELD) p.section(str(title, count(R.plurals.n_words, l.size)))
            for ((why, v) in l.groupBy { it.why }) { if (why.isNotEmpty()) p.note(why)
                chips(p, v.map { it.name to it.value.takeIf { _ -> w == Plan.What.ADD || w == Plan.What.BOOST } }, { v[it].on }, set = if (choose) ({ i, y -> v[i].on = y; Plans.touched() }) else null) }
        }
    }

    fun done(p: Page, id: String) {
        on = p; val d = Plans.past(id) ?: return p.note(str(S.tune_nothing))
        p.note(str(S.tune_from, d.plan.from, ago(d.plan.at)) + if (d.undone) " · " + str(S.tune_undone) else "")
        if (!d.undone) compare(p, d)
        items(p, d.plan, false)
        if (!d.undone) if (Plans.busy) p.note(str(S.tune_running)) else p.button(str(S.tune_undo), false) {
            p.confirm(str(S.tune_undo_ask), str(S.tune_undo_msg), str(S.tune_undo)) { Plans.undo(act, d) { ok -> if (!ok) act.toast(str(S.tune_partly)) } }
        }
    }

    private fun compare(p: Page, d: Done) {
        val now = Plans.after(d); val (keys, back, picks, first) = d.week
        fun part(a: Int, b: Int) = "%.1f%%".format(100f * a / b)
        val some = now != null && (now.keys >= Habits.FEW && keys >= Habits.FEW || now.picks >= Habits.FEW && picks >= Habits.FEW)
        p.section(str(S.tune_compare))
        if (!some) { p.note(str(S.tune_compare_wait)); return }
        if (now!!.keys >= Habits.FEW && keys >= Habits.FEW) p.row(str(S.habit_back), str(S.habit_before, part(back, keys)), part(now.back, now.keys), f = null)
        if (now.picks >= Habits.FEW && picks >= Habits.FEW) p.row(str(S.habit_first), str(S.habit_before, part(first, picks)), part(now.first, now.picks), f = null)
    }

    fun mcp(p: Page) {
        on = p; if (words == null) read(::again); if (Mcp.on) p.root.keepScreenOn = true
        p.toggle(str(S.mcp_on), str(S.mcp_sub), Mcp.on) { if (it) Mcp.start(act, { words ?: emptyList() }) else Mcp.stop(); act.show(false) }
        if (Mcp.trouble.isNotEmpty() && !Mcp.on) p.note(Mcp.trouble); p.note(str(S.mcp_note))
        if (Mcp.on) {
            p.section(str(S.mcp_command)); p.line(Mcp.command); p.row(str(S.mcp_copy)) { copy(Mcp.command) }
            p.section(str(S.mcp_other)); p.row(str(S.mcp_url), Mcp.url) { copy(Mcp.url) }; p.row(str(S.mcp_token), Mcp.token) { copy(Mcp.token) }
            p.note(str(S.mcp_token_sub)); p.section(str(S.mcp_who)); p.row(Mcp.client ?: str(S.mcp_nobody), f = null)
        }
        p.section(str(S.tune_sent)); shares(p); p.note(str(S.tune_also))
        val l = Plans.waiting; if (l.isNotEmpty()) { p.section(str(S.tune_waiting)); for (x in l) offered(p, x) }
    }

    /** Marked as secret, so that it stays in no history for long. */
    private fun copy(s: String) {
        act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", s).apply {
            description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        })
        act.toast(str(S.copied))
    }
}

/** A word that is on or off, with how it is typed below. */
private class Chip(ctx: Context, private val theme: Theme, word: String, sub: String?, on: Boolean, private val strike: Boolean) : TextView(ctx) {
    init {
        text = if (sub == null) word else android.text.SpannableString("$word\n$sub").apply { setSpan(android.text.style.RelativeSizeSpan(.75f), word.length, length, 0) }
        gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f); setPadding(dp(12), dp(6), dp(12), dp(6)); isActivated = on; ink()
    }
    fun ink() {
        val on = isActivated
        setTextColor(if (on || !strike) theme.text else theme.textDim)
        paintFlags = if (on || !strike) paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv() else paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        background = GradientDrawable().apply { cornerRadius = dp(12f); if (on) setColor(theme.chip) else { setColor(0); setStroke(maxOf(1, dp(1f).toInt()), theme.divider) } }
    }
    override fun onInitializeAccessibilityNodeInfo(i: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(i)
        if (isClickable) { i.isCheckable = true; i.isChecked = isActivated; i.className = "android.widget.CheckBox" }
    }
}

/** Puts one after the other, in as many lines as it takes. */
private class Flow(ctx: Context) : ViewGroup(ctx) {
    private val gap = dp(6)
    private fun lay(w: Int, set: Boolean): Int {
        var x = 0; var y = 0; var tall = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (x > 0 && x + c.measuredWidth > w) { x = 0; y += tall + gap; tall = 0 }
            if (set) c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + gap; tall = maxOf(tall, c.measuredHeight)
        }
        return y + tall
    }
    override fun onMeasure(w: Int, h: Int) {
        val x = MeasureSpec.getSize(w); val s = MeasureSpec.makeMeasureSpec(x, MeasureSpec.AT_MOST)
        for (i in 0 until childCount) getChildAt(i).measure(s, MeasureSpec.UNSPECIFIED)
        setMeasuredDimension(x, lay(x, false))
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { lay(r - l, true) }
}
