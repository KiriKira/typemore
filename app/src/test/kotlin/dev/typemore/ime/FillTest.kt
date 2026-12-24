package dev.typemore.ime

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.PersistableBundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import dev.typemore.ime.ime.Fills
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.ui.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Entries of a password manager above the keys. The system part of it — other processes drawing into ours — needs a real phone. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class FillTest {
    private val login = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; private val secret = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    /** An entry drawn the way the real library does it, with the style the keyboard asked for. */
    private fun entry(h: Harness, title: String?, sub: String?, icon: Int): View {
        val spec = h.service.onCreateInlineSuggestionsRequest(Bundle())!!.inlinePresentationSpecs[0]; assertEquals(listOf(UiVersions.INLINE_UI_VERSION_1), UiVersions.getVersions(spec.style)); val st = InlineSuggestionUi.fromBundle(spec.style.getBundle(UiVersions.INLINE_UI_VERSION_1)!!)!!; assertTrue(st.isValid)
        val c = h.stage.context; val v = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }; val a = ImageView(c).apply { setImageIcon(Icon.createWithResource(c, icon)) }; val t = TextView(c).apply { text = title; maxLines = 1 }; val s = TextView(c).apply { text = sub; maxLines = 1; if (sub == null) visibility = View.GONE }; val e = ImageView(c).apply { visibility = View.GONE }
        for (x in listOf(a, t, s, e)) v.addView(x, LinearLayout.LayoutParams(-2, -2)); if (title == null) { t.visibility = View.GONE; st.applyStyle(v, a) } else st.applyStyle(v, a, t, s, e)
        // The system hands over views of a fixed size.
        val sz = Fills.size(); v.measure(View.MeasureSpec.makeMeasureSpec(spec.maxSize.width, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(sz.height, View.MeasureSpec.EXACTLY)); assertEquals(spec.minSize.height, sz.height); v.layoutParams = ViewGroup.LayoutParams(v.measuredWidth, v.measuredHeight); return v
    }
    private fun entries(h: Harness, n: Int) = (0 until n).map { entry(h, listOf("kiri@example.com", "文乃", "work@example.org", "第二个账号", "backup")[it % 5], if (it % 2 == 0) "Bitwarden" else null, R.drawable.ic_key) }
    private fun fill(h: Harness, v: List<View>, pin: List<View> = emptyList()) { TypemoreService::class.java.getDeclaredMethod("fill", List::class.java, List::class.java).apply { isAccessible = true }.invoke(h.service, v, pin); h.settle(300) }
    private fun shown(h: Harness) = h.stage.fills?.visibility == View.VISIBLE
    /** Left and right of [v] on the strip. */
    private fun span(h: Harness, v: View): IntRange { var x = 0; var p = v; while (p !== h.stage.fills) { x += p.left - (p.parent as View).scrollX; p = p.parent as View }; return x..x + v.width }

    @Test fun shownUntilSomethingIsTyped() {
        val h = Harness(login); val v = entries(h, 2); fill(h, v); assertTrue(shown(h)); h.shot("fill_two"); val (l, r) = h.stage.strip.room().map { it.toInt() }; assertTrue(span(h, v[0]).first >= l && span(h, v[0]).last <= r); assertTrue(span(h, v[0]).last < span(h, v[1]).first)
        h.type("ki"); assertFalse(shown(h)); h.shot("fill_typing"); h.tap(h.code(dev.typemore.ime.layout.K.DEL)); h.tap(h.code(dev.typemore.ime.layout.K.DEL)); h.settle(300); assertTrue("back once the field is empty again", shown(h))
        // The buttons at both ends still belong to the strip.
        h.stripTap(h.stage.strip.width - dp(20f)); assertNull(h.stage.fills); fill(h, entries(h, 1)); h.stripTap(dp(24f)); assertFalse("tools", shown(h)); h.shot("fill_tools"); h.close()
    }
    @Test fun gone() {
        val h = Harness(login); fill(h, entries(h, 1)); h.focus(EditText(h.app).apply { inputType = secret }); assertNull("another field", h.stage.fills)
        fill(h, entries(h, 1)); h.shot("fill_password"); fill(h, emptyList()); assertNull(h.stage.fills); assertFalse(h.stage.strip.filling); h.close()
    }
    @Test fun manyScrollAndPinnedStays() {
        val h = Harness(login); val v = entries(h, 6); val pin = entry(h, null, null, R.drawable.ic_settings); fill(h, v, listOf(pin)); h.shot("fill_many"); val at = span(h, pin); assertTrue(at.last <= h.stage.strip.room()[1].toInt()); assertNotNull("cut off at the end of the row", v.last().clipBounds)
        val s = v[0].parent.parent as android.widget.HorizontalScrollView; s.scrollTo(100000, 0); h.settle(100); h.shot("fill_many_end"); assertEquals(at, span(h, pin)); assertTrue(span(h, v.last()).last <= at.first)
        val c = v[0].clipBounds; assertTrue("an entry that is out of sight shows nothing", c.left >= v[0].width); h.close()
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun aboveTheHalves() {
        val h = Harness(login); val at = Posture.of(h.app.resources.configuration); assertEquals(Mode.SPLIT, Prefs.mode(at)); val (l, _, hl, hr) = h.stage.strip.room().map { it.toInt() }; assertTrue(hr > hl)
        for (n in listOf(1, 3, 6)) { val v = entries(h, n); fill(h, v); h.shot("fill_split$n"); assertTrue(span(h, v[0]).let { it.first >= l && it.last <= hl }); for (x in v) assertTrue("$n ${span(h, x)} $hl $hr", span(h, x).last <= hl || span(h, x).first >= hr) }
        // Changing to one row halfway keeps them all.
        val v = entries(h, 3); fill(h, v); Prefs.setMode(at, Mode.FULL); TypemoreService::class.java.getDeclaredMethod("arrange", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(h.service, false); h.settle(300); h.shot("fill_joined"); assertTrue(h.stage.strip.room()[3] == 0f); assertTrue(span(h, v[1]).first < hr); for (i in 1 until v.size) assertTrue(span(h, v[i - 1]).last < span(h, v[i]).first); h.close()
    }
    @Test fun nextToACopiedPassword() {
        val h = Harness(secret); val cm = h.app.getSystemService(ClipboardManager::class.java); val until = { f: () -> Boolean -> var n = 0; while (!f() && n++ < 100) { Thread.sleep(20); h.settle(20) }; assertTrue(f()) }
        cm.setPrimaryClip(ClipData.newPlainText("", "hunter2").apply { description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) } }); until { h.stage.strip.offering }
        fill(h, entries(h, 2)); assertFalse(h.stage.strip.offering); assertTrue(h.stage.fills!!.leading); h.shot("fill_and_copied"); val b = ((h.stage.fills!!.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(0); assertEquals("粘贴密码", b.contentDescription); b.performClick(); until { h.text == "hunter2" }; assertFalse(h.stage.fills!!.leading); h.close()
    }
    @Test fun switchedOff() { val h = Harness(login) { fills = false }; assertNull(h.service.onCreateInlineSuggestionsRequest(Bundle())); h.close() }
    @Test fun slowOnesJoinLater() {
        val c = org.robolectric.RuntimeEnvironment.getApplication(); val v = List(4) { View(c) }; val seen = ArrayList<Pair<List<View>, List<View>>>(); val g = TypemoreService.Gather(listOf(false, true, false, false)); g.show = { a, b -> seen += a to b }
        g.late(); assertTrue("nothing to show yet", seen.isEmpty()); g.got(2, v[2]); assertEquals(listOf(v[2]) to emptyList<View>(), seen.last()); g.got(3, null); assertEquals(1, seen.size); g.got(0, v[0]); g.got(1, v[1]); assertEquals(listOf(v[0], v[2]) to listOf(v[1]), seen.last())
        val h = TypemoreService.Gather(listOf(false, false)); h.show = { a, b -> seen += a to b }; val n = seen.size; h.got(1, v[1]); assertEquals("together", n, seen.size); h.got(0, v[0]); assertEquals(listOf(v[0], v[1]) to emptyList<View>(), seen.last()); h.late(); assertEquals(n + 1, seen.size)
    }
    @Test fun answersOfTheSystem() {
        val h = Harness(login); val r = { n: Int -> val i = Class.forName("android.view.inputmethod.InlineSuggestion"); val info = Class.forName("android.view.inputmethod.InlineSuggestionInfo"); val spec = h.service.onCreateInlineSuggestionsRequest(Bundle())!!.inlinePresentationSpecs[0]
            val one = { val x = info.getMethod("newInlineSuggestionInfo", spec.javaClass, String::class.java, Array<String>::class.java, String::class.java, Boolean::class.javaPrimitiveType).invoke(null, spec, "android:autofill", null, "android:autofill:suggestion", false); i.getMethod("newInlineSuggestion", info).invoke(null, x) }
            InlineSuggestionsResponse::class.java.getConstructor(List::class.java).newInstance(List(n) { one() }) as InlineSuggestionsResponse }
        assertTrue(h.service.onInlineSuggestionsResponse(r(0))); fill(h, entries(h, 1)); assertTrue(h.service.onInlineSuggestionsResponse(r(2))); h.settle(600); assertNull("nothing could be drawn", h.stage.fills); h.close()
    }
    /** Above a split keyboard the entries can stay on one side while the other has a button that calls them over. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun forEitherThumb() {
        val h = Harness(login) { twinFills = true }; val (l, r, hl, hr) = h.stage.strip.room().map { it.toInt() }; val v = entries(h, 3); val pin = entry(h, null, null, R.drawable.ic_settings); fill(h, v, listOf(pin)); h.shot("fill_twin")
        fun call() = (0 until h.stage.fills!!.childCount).map { h.stage.fills!!.getChildAt(it) }.single { it.contentDescription == "把密码条目移到这边" }
        fun on(x: View, a: Int, b: Int) = span(h, x).let { it.first >= a && it.last <= b }
        assertTrue(on(v[0], l, hl) && on(pin, l, hl) && on(call(), hr, r)); call().performClick(); h.settle(300); h.shot("fill_twin_right"); assertTrue(on(v[0], hr, r) && on(pin, hr, r) && on(call(), l, hl)); assertTrue(Prefs.fillsRight)
        assertTrue("the same views as before", v.all { it.isAttachedToWindow }); call().performClick(); h.settle(300); assertTrue(on(v[0], l, hl))
        Prefs.twinFills = false; h.settle(300); assertTrue("spread again", on(v[0], l, hl) && v.any { on(it, hr, r) }); h.close()
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun oneRowWhileOnlyCandidatesAreSplit() {
        val h = Harness(login) { splitBar = false }; val (l, r, hl, hr) = h.stage.strip.room().map { it.toInt() }; assertEquals(0, hl); assertEquals(0, hr); val v = entries(h, 6); fill(h, v); h.shot("fill_whole"); assertTrue(v.zipWithNext().all { (a, b) -> span(h, b).first - span(h, a).last < dp(8) }); assertTrue(span(h, v[0]).first >= l && r > h.stage.width * 3 / 4); h.close()
    }
    /** The system keeps "vault is locked" as long as the app is open. Coming back from elsewhere has it ask once more. */
    @Test fun asksAgainAfterUnlocking() {
        val h = Harness(login); var n = 0; val e = object : EditText(h.app) { override fun onTextContextMenuItem(id: Int): Boolean { if (id == android.R.id.autofill) n++; return true } }.apply { inputType = login; id = 77 }
        val info = Class.forName("android.view.inputmethod.InlineSuggestionInfo"); val one = Class.forName("android.view.inputmethod.InlineSuggestion")
        fun answer(type: String) { val spec = h.service.onCreateInlineSuggestionsRequest(Bundle())!!.inlinePresentationSpecs[0]; val x = one.getMethod("newInlineSuggestion", info).invoke(null, info.getMethod("newInlineSuggestionInfo", spec.javaClass, String::class.java, Array<String>::class.java, String::class.java, Boolean::class.javaPrimitiveType).invoke(null, spec, "android:autofill", null, type, false))
            h.service.onInlineSuggestionsResponse(InlineSuggestionsResponse::class.java.getConstructor(List::class.java).newInstance(listOf(x)) as InlineSuggestionsResponse); h.settle(500) }
        fun start() { h.info.packageName = "app"; h.info.fieldId = 77; h.service.onStartInput(h.info, false); h.focus(e); h.settle(800); h.settle() }; val locked = "android:autofill:action"
        fun elsewhere() { h.service.onFinishInputView(false); h.service.onStartInput(android.view.inputmethod.EditorInfo().apply { packageName = "vault" }, false); h.settle(100) }
        start(); assertEquals("nothing was offered yet", 0, n); answer(locked); h.service.onFinishInputView(false); start(); assertEquals("only hidden", 0, n)
        elsewhere(); start(); assertEquals(1, n); answer(locked); h.service.onFinishInputView(false); start(); assertEquals("once", 1, n)
        elsewhere(); e.setText("kiri"); start(); assertEquals("something is there already", 1, n); e.setText("")
        elsewhere(); start(); assertEquals(2, n); answer("android:autofill:suggestion"); elsewhere(); start(); assertEquals("plain entries stay true", 2, n); h.close()
    }
}
