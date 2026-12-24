package dev.typemore.ime.ime

import android.annotation.TargetApi
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Icon
import android.os.Bundle
import android.util.Size
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.inline.InlinePresentationSpec
import dev.typemore.ime.R
import dev.typemore.ime.ui.Stage
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp

/**
 * Asks password managers for entries to show above the keys, and tells them how these should look. Each of them draws its
 * own, so the keyboard never learns what they say or what they fill in.
 *
 * The style is the bundle that InlineSuggestionUi of androidx.autofill writes, version 1. Writing it here saves shipping
 * that library and androidx.core; the tests read it with the real one.
 */
@TargetApi(30)
object Fills {
    private const val V1 = "androidx.autofill.inline.ui.version:v1"
    /** As high as the strip, so that a tap just above or below the pill counts too. */
    fun size() = Size(WRAP_CONTENT, dp(Stage.STRIP))
    /** [room] is the widest an entry may be, if that is known yet. */
    fun request(c: Context, t: Theme, room: Int): InlineSuggestionsRequest {
        val h = dp(Stage.STRIP); val wide = minOf(dp(260), if (room > 0) room else c.resources.displayMetrics.widthPixels * 3 / 5)
        val spec = InlinePresentationSpec.Builder(Size(0, h), Size(wide, h)).setStyle(style(c, t)).build()
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(10).build()
    }
    fun style(c: Context, t: Theme): Bundle {
        fun kind(k: String, f: Bundle.() -> Unit) = Bundle().apply { putBoolean(k, true); f() }
        fun text(size: Float, color: Int) = kind("text_view_style") { putFloat("text_size", size); putInt("text_color", color); putIntArray("layout_margin", intArrayOf(dp(4), 0, dp(4), 0)) }
        // Icons keep their colours: they tell one password manager, or one site, from another.
        fun icon() = kind("image_view_style") { putInt("image_max_width", dp(20)); putInt("image_max_height", dp(20)) }
        fun chip(side: Int) = kind("view_style") { putParcelable("background", Icon.createWithResource(c, R.drawable.fill_chip).setTintList(ColorStateList.valueOf(t.chip))); putIntArray("padding", intArrayOf(dp(side), 0, dp(side), 0)) }
        val v1 = kind("style_v1") {
            putBundle("chip_style", chip(10)); putBundle("single_icon_chip_style", chip(8)); putBundle("title_style", text(14.5f, t.text)); putBundle("subtitle_style", text(12.5f, t.textDim))
            putBundle("start_icon_style", icon()); putBundle("end_icon_style", icon()); putBundle("single_icon_chip_icon_style", icon())
        }
        return Bundle().apply { putStringArrayList("androidx.autofill.inline.ui.version:key", arrayListOf(V1)); putBundle(V1, v1) }
    }
}
