package dev.typemore.ime.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import dev.typemore.ime.Prefs
import dev.typemore.ime.R.drawable as D
import dev.typemore.ime.R.string as S
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Retouch
import dev.typemore.ime.settings.PictureBoard.Tool
import dev.typemore.ime.str
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import dev.typemore.ime.ui.medium

/** Changes a picture of the clipboard: what is cut off, how it is turned, what is drawn on it and what is covered. What comes out is an entry of its own. */
class PictureEditActivity : Activity() {
    private lateinit var t: Theme; private lateinit var root: LinearLayout; private lateinit var undo: View; private lateinit var redo: View; private lateinit var save: View; private lateinit var guard: BackGuard
    private var clip: Clip? = null; private var work: Retouch? = null; private var board: PictureBoard? = null; private var busy = false; private var gone = false
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Prefs.init(this); t = Theme(this); Page.bars(this, t); guard = BackGuard(this, ::leave); root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(t.bg) }; Page.inset(root); setContentView(root)
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(10), 0) }; bar.addView(icon(D.ic_close, S.cancel) { leave() }); bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        undo = icon(D.ic_undo, S.key_undo) { work?.undo(); board?.place(); tell() }; redo = icon(D.ic_redo, S.key_redo) { work?.redo(); board?.place(); tell() }; bar.addView(undo); bar.addView(redo)
        save = label(str(S.save), 15f, t.onAccent).apply { typeface = medium; gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0); background = GradientDrawable().apply { cornerRadius = dp(18f); setColor(t.accent) }; setOnClickListener { save() } }; bar.addView(save, LinearLayout.LayoutParams(-2, dp(36)).apply { marginStart = dp(8) }); root.addView(bar, LinearLayout.LayoutParams(-1, dp(54))); tell()
        // Made again because of something like the system turning dark: what was done so far goes on.
        @Suppress("DEPRECATION") (lastNonConfigurationInstance as? Pair<*, *>)?.let { start(it.first as Clip, it.second as Retouch); return }
        val store = ClipStore.get(this); store.full(intent.getLongExtra(ID, 0), { it }) { c -> if (!c.image) finish() else store.open(c) { r -> if (gone) return@open; if (r == null) { Toast.makeText(this, str(S.pic_broken), Toast.LENGTH_SHORT).show(); finish() } else start(c, r) } }
    }
    @Deprecated("Deprecated in Java") override fun onRetainNonConfigurationInstance(): Any? = work?.let { clip!! to it }
    override fun onDestroy() { gone = true; super.onDestroy() }

    private fun label(s: String, size: Float, c: Int) = TextView(this).apply { text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(c) }
    private fun icon(id: Int, what: Int, f: () -> Unit) = ImageView(this).apply { setImageDrawable(getDrawable(id)!!.mutate().apply { setTint(t.text) }); contentDescription = str(what); setPadding(dp(12), dp(12), dp(12), dp(12)); background = RippleDrawable(ColorStateList.valueOf(t.press), null, null); setOnClickListener { f() }; layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)) }
    private fun chip(on: Boolean) = RippleDrawable(ColorStateList.valueOf(t.press), GradientDrawable().apply { cornerRadius = dp(14f); setColor(if (on) t.chip else 0) }, GradientDrawable().apply { cornerRadius = dp(14f); setColor(-1) })

    private fun start(c: Clip, r: Retouch) {
        clip = c; work = r; val b = PictureBoard(this, r, ::tell); board = b; root.addView(b, LinearLayout.LayoutParams(-1, 0, 1f)); val shelf = FrameLayout(this); root.addView(shelf, LinearLayout.LayoutParams(-1, dp(60)))
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), dp(6)) }; root.addView(tabs, LinearLayout.LayoutParams(-1, dp(62))); val all = ArrayList<Pair<Tool, View>>()
        fun choose(x: Tool) { b.tool = x; for ((k, v) in all) { v.isSelected = k == x; v.background = chip(k == x) }; shelf.removeAllViews(); shelf.addView(when (x) { Tool.CROP -> turns(b, r); Tool.PEN -> pens(b); Tool.VEIL -> veils(b) }, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER)) }
        for ((k, id, s) in listOf(Triple(Tool.CROP, D.ic_crop, S.pic_crop), Triple(Tool.PEN, D.ic_ink_marker, S.pic_pen), Triple(Tool.VEIL, D.ic_mosaic, S.pic_veil))) all += k to LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(ImageView(context).apply { setImageDrawable(getDrawable(id)!!.mutate().apply { setTint(t.text) }) }, LinearLayout.LayoutParams(dp(22), dp(22))); addView(label(str(s), 12f, t.text).apply { setPadding(0, dp(3), 0, 0); maxLines = 1 }, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener { choose(k) } }.also { tabs.addView(it, LinearLayout.LayoutParams(dp(96), -1).apply { marginStart = dp(4); marginEnd = dp(4) }) }
        choose(Tool.CROP); tell()
    }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0) }
    private fun turns(b: PictureBoard, r: Retouch) = row().apply { fun act(id: Int, s: Int, f: () -> Unit) = addView(icon(id, s) { f(); b.place(); tell() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10); marginEnd = dp(10) })
        act(D.ic_rotate_left, S.pic_left) { r.turn(-1) }; act(D.ic_rotate_right, S.pic_right) { r.turn(1) }; act(D.ic_flip, S.pic_mirror) { r.mirror(false) }; act(D.ic_flip_vertical, S.pic_over) { r.mirror(true) } }
    private fun pens(b: PictureBoard) = row().apply {
        val dots = ArrayList<View>(); fun mark() { for ((i, v) in dots.withIndex()) { val on = COLORS[i].first == b.color; v.isSelected = on; v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(COLORS[i].first); setStroke(dp(if (on) 3 else 1), if (on) t.link else t.textDim) } } }
        for ((c, s) in COLORS) addView(FrameLayout(context).apply { val v = View(context); dots += v; addView(v, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)); contentDescription = str(s); setOnClickListener { b.color = c; mark() } }, LinearLayout.LayoutParams(dp(36), dp(48))); mark()
        addView(slide(b, S.pic_size, 2f, 32f, b.pen) { b.pen = it })
    }
    private fun veils(b: PictureBoard) = row().apply {
        val size = slide(b, S.pic_size, 12f, 96f, b.brush) { b.brush = it }; val kinds = ArrayList<View>(); fun mark() { for ((i, v) in kinds.withIndex()) { val on = b.area == (i == 1); v.isSelected = on; v.background = chip(on) }; size.visibility = if (b.area) View.GONE else View.VISIBLE }
        for ((id, s, a) in listOf(Triple(D.ic_brush, S.pic_brush, false), Triple(D.ic_select, S.pic_area, true))) kinds += icon(id, s) { b.area = a; mark() }.also { addView(it, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(2) }) }; addView(size)
        // No weaker than what is still down to guessing.
        addView(slide(b, S.pic_grain, .8f, 2.4f, b.strength) { b.strength = it }); mark()
    }
    /** What it does, above it. While it moves, the picture shows what comes of it. */
    private fun slide(b: PictureBoard, what: Int, min: Float, max: Float, now: Float, set: (Float) -> Unit) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; addView(label(str(what), 11.5f, t.textDim).apply { setPadding(dp(14), 0, 0, 0); maxLines = 1 })
        addView(SeekBar(context).apply { this.max = 100; progress = ((now - min) / (max - min) * 100 + .5f).toInt(); contentDescription = str(what); progressTintList = ColorStateList.valueOf(t.accent); thumbTintList = ColorStateList.valueOf(t.accent); setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) { set(min + (max - min) * p / 100); if (b.trying) b.trying = true } }; override fun onStartTrackingTouch(s: SeekBar) { b.trying = true }; override fun onStopTrackingTouch(s: SeekBar) { b.trying = false } }) }, LinearLayout.LayoutParams(-1, -2)); layoutParams = LinearLayout.LayoutParams(dp(128), -2) }

    /** What can be done now. */
    private fun tell() { val r = work; fun can(v: View, on: Boolean) { v.isEnabled = on; v.alpha = if (on) 1f else .35f }; can(undo, r?.undoable == true); can(redo, r?.redoable == true); can(save, r?.changed == true && !busy); guard.on = r?.changed == true }
    private fun save() { val r = work ?: return; if (busy) return; busy = true; tell(); ClipStore.get(this).keep(clip!!, r) { ok -> busy = false; if (ok) finish() else if (!gone) { tell(); Toast.makeText(this, str(S.pic_unsaved), Toast.LENGTH_SHORT).show() } } }
    /** Nothing that was done gets lost by accident. */
    private fun leave() { if (work?.changed != true || busy) finish() else AlertDialog.Builder(this).setMessage(str(S.drop_ask)).setPositiveButton(str(S.drop)) { _, _ -> finish() }.setNegativeButton(str(S.editor_stay), null).show() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = leave()
    companion object { const val ID = "id"; private val COLORS = listOf(0xFFE53935.toInt() to S.pic_red, 0xFFFDD835.toInt() to S.pic_yellow, 0xFF43A047.toInt() to S.pic_green, 0xFF1E88E5.toInt() to S.pic_blue, 0xFF000000.toInt() to S.pic_black, 0xFFFFFFFF.toInt() to S.pic_white) }
}
