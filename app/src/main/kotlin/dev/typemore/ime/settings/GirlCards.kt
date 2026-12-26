package dev.typemore.ime.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str
import dev.typemore.ime.ui.Girls
import dev.typemore.ime.ui.Mascot
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium

/** Everyone of [Girls] on a space bar of her own, with her icon and name. They look at the finger, and the one picked jumps. */
@SuppressLint("ViewConstructor")
class GirlCards(ctx: Context, private val theme: Theme, now: Girls, pick: (Girls) -> Unit) : LinearLayout(ctx) {
    var on = now; set(v) { field = v; for (c in cards) c.mark() }
    private val cards = Girls.entries.map { Card(it) }
    init { for ((i, c) in cards.withIndex()) { addView(c, LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(12) }); c.setOnClickListener { c.stage.guest.jump(); if (on != c.girl) pick(c.girl) } } }

    /** The place on her space bar. */
    inner class Stage(girl: Girls) : FrameLayout(context) {
        val guest = Mascot(context, theme, girl); private val bar = View(context).apply { background = GradientDrawable().apply { setColor(theme.key); cornerRadius = dp(8f) } }
        init { background = GradientDrawable().apply { setColor(theme.bg); cornerRadius = dp(12f) }; addView(bar, LayoutParams(-1, dp(30), Gravity.BOTTOM).apply { setMargins(dp(14), 0, dp(14), dp(12)) }); addView(guest) }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); guest.stand((r - l) / 2f, (b - t) - dp(42f), dp(112f)) }
    }
    inner class Card(val girl: Girls) : LinearLayout(context) {
        val stage = Stage(girl); private val back = GradientDrawable().apply { setColor(theme.card); cornerRadius = dp(18f) }
        private val name = TextView(context).apply { text = girl.title; typeface = medium; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        init {
            orientation = VERTICAL; background = RippleDrawable(ColorStateList.valueOf(theme.press), back, null); setPadding(dp(12), dp(12), dp(12), dp(14)); addView(stage, LayoutParams(-1, dp(196)))
            addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(14), 0, 0); addView(ImageView(context).apply { setImageResource(girl.icon) }, LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
                addView(LinearLayout(context).apply { orientation = VERTICAL; addView(name); addView(TextView(context).apply { text = girl.note; setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); setTextColor(theme.textDim) }) }, LayoutParams(0, -2, 1f)) }); mark()
        }
        fun mark() { val me = on == girl; back.setStroke(dp(2), if (me) theme.link else theme.card); name.setTextColor(if (me) theme.link else theme.text); isSelected = me; contentDescription = (girl.title + str(S.sep_part) + girl.note).let { if (me) str(S.current, it) else it } }
    }

    private val at = IntArray(2); private val me = IntArray(2)
    /** Watches without taking part. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) { getLocationInWindow(me); for (c in cards) { val g = c.stage.guest; g.getLocationInWindow(at); g.look(me[0] + e.x - at[0], me[1] + e.y - at[1], e.actionMasked == MotionEvent.ACTION_DOWN) } }
        return super.dispatchTouchEvent(e)
    }
}
