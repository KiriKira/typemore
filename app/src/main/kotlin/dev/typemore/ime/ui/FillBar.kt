package dev.typemore.ime.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.TextView
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str

/**
 * What a password manager offers for the field, above the keys. The system draws each entry in a window of its own that
 * floats on top of ours, so they are not cut off where the row ends unless each of them is told to.
 *
 * On a split keyboard as many as fit stay above the left half and the others move above the right one: nothing is in
 * the middle, where neither thumb reaches. The system draws an entry only once, so there cannot be a copy for the other
 * thumb. Instead all of them can stay on one side, with a button on the other that calls them over.
 */
@SuppressLint("ViewConstructor")
class FillBar(ctx: Context, private val strip: StripView) : ViewGroup(ctx) {
    private val gap = dp(6); private val row = Row(); private var all = emptyList<View>(); private var left = emptyList<View>(); private var pins = emptyList<View>(); private var leads = emptyList<View>(); private var half = 0; private var twin = false
    private val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(row); setOnScrollChangeListener { _, _, _, _, _ -> trim() } }
    init { addView(scroll) }

    /** [pinned] ones stay at the end of the row while the others move. */
    fun set(views: List<View>, pinned: List<View>) { all = views; pins = pinned; deal(); scroll.scrollTo(0, 0) }
    /** A button of our own before the entries, for something that was just copied. */
    fun lead(icon: Int, desc: String, theme: Theme, shy: Boolean = false, f: () -> Unit) { leads = List(2) { ImageView(context).apply { setImageDrawable(if (shy) Shy.picture(context) else Icons.get(context, icon, theme.link).constantState!!.newDrawable().mutate().apply { setTint(theme.link) }); contentDescription = desc; val p = dp(8); setPadding(p, p, p, p)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(theme.chip) }; layoutParams = LayoutParams(dp(34), dp(34)); setOnClickListener { unlead(); f() } } }; deal() }
    fun unlead() { if (leads.isEmpty()) return; leads = emptyList(); deal() }
    val leading get() = leads.isNotEmpty()
    private val call = TextView(context).apply { text = str(S.fills_move); contentDescription = str(S.fills_move_all); typeface = medium; gravity = Gravity.CENTER_VERTICAL; compoundDrawablePadding = dp(6); setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(14.5f)); setPadding(dp(12), 0, dp(14), 0); layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)); setOnClickListener { Prefs.fillsRight = !Prefs.fillsRight; deal() } }
    /** For new settings and colours. */
    fun refresh() { val t = strip.theme; call.setTextColor(t.text); call.background = GradientDrawable().apply { cornerRadius = dp(17f); setColor(t.chip) }; call.setCompoundDrawables(Icons.get(context, R.drawable.ic_swap_horiz, t.link).constantState!!.newDrawable().mutate().apply { setTint(t.link); setBounds(0, 0, dp(18), dp(18)) }, null, null, null); deal() }
    init { refresh() }

    private fun half() = strip.room().let { (l, _, hl, hr) -> if (hr > hl) (hl - l).toInt() else 0 }
    private fun stale() = half() != half || twin != (half > 0 && Prefs.twin)
    /** Gives every entry its place. Those that keep theirs are left alone, because moving one makes the system draw it again. */
    private fun deal() {
        half = half(); twin = half > 0 && Prefs.twin; val h = dp(Stage.STRIP); val near = leads.take(1); val far = if (twin) leads.drop(1) else emptyList(); val v = near + all; v.forEach { size(it, h) }
        left = if (twin) far + (if (all.isEmpty()) emptyList() else listOf(call)) else v.take(if (half > 0) (v.size downTo 1).firstOrNull { long(v.take(it)) <= half } ?: 0 else 0)
        fill(this, listOf(scroll) + left + pins); fill(row, if (twin) v else v.drop(left.size)); requestLayout()
    }
    private fun fill(g: ViewGroup, want: List<View>) { for (i in g.childCount - 1 downTo 0) if (g.getChildAt(i) !in want) g.removeViewAt(i); for ((i, v) in want.withIndex()) if (v.parent !== g) { (v.parent as? ViewGroup)?.removeView(v); g.addView(v, minOf(i, g.childCount)) } }
    private fun long(v: List<View>) = v.sumOf { it.measuredWidth } + gap * maxOf(0, v.size - 1)
    private fun size(v: View, h: Int) { val p = v.layoutParams; v.measure(getChildMeasureSpec(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0, p.width), getChildMeasureSpec(MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST), 0, p.height)) }
    private fun line(v: List<View>, from: Int, h: Int) { var x = from; for (c in v) { val y = (h - c.measuredHeight) / 2; c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight); x += c.measuredWidth + gap } }

    override fun onMeasure(ws: Int, hs: Int) = setMeasuredDimension(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs))
    /** The strip below knows its room only once it has been laid out, so everything is measured here. */
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (stale()) post { if (stale()) deal() }
        val h = b - t; val (a, z, hl, hr) = strip.room().map { it.toInt() }; (left + pins).forEach { size(it, h) }; val back = twin && Prefs.fillsRight; val (l1, r1) = if (half == 0) a to z else if (back || !twin) hr to z else a to hl
        val (s0, s1) = if (twin && !back) hr to z else a to hl; line(left, s0 + maxOf(0, s1 - s0 - long(left)) / 2, h); val end = r1 - if (pins.isEmpty()) 0 else long(pins) + gap; line(pins, end + gap, h)
        val from = l1; row.room = maxOf(0, end - from); row.forceLayout(); scroll.measure(MeasureSpec.makeMeasureSpec(row.room, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); scroll.layout(from, 0, from + row.room, h); trim()
    }
    private fun trim() { for (v in row.kids()) v.clipBounds = if (row.width <= scroll.width) null else Rect(scroll.scrollX - v.left, 0, scroll.scrollX - v.left + scroll.width, v.height); for (v in left + pins) v.clipBounds = null }

    private inner class Row : ViewGroup(context) {
        var room = 0
        fun kids() = (0 until childCount).map { getChildAt(it) }
        override fun onMeasure(ws: Int, hs: Int) { val h = MeasureSpec.getSize(hs); val k = kids(); k.forEach { size(it, h) }; setMeasuredDimension(maxOf(room, long(k)), h) }
        override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { val k = kids(); line(k, maxOf(0, r - l - long(k)) / 2, b - t) }
    }
}
