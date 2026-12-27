package dev.typemore.ime

import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import dev.typemore.ime.clip.Shots
import dev.typemore.ime.code.NotificationReader
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Arranges
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.settings.GuideActivity
import dev.typemore.ime.settings.GuideBoard
import dev.typemore.ime.settings.GuideStage
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.settings.Step
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration

/** The guide after the first start. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class GuideTest : Frames() {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var c: ActivityController<GuideActivity>; private val a get() = c.get()
    @Before fun clean() { Prefs.init(app); Prefs.sp.edit().clear().commit(); foldable(false) }
    /** [Prefs] lives on in the tests after this one. */
    @After fun flat() = foldable(false)
    private fun foldable(on: Boolean) = Prefs::class.java.getDeclaredField("foldable").apply { isAccessible = true }.setBoolean(Prefs, on)
    private fun open(fold: Boolean = false) { foldable(fold); ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16)); c = Robolectric.buildActivity(GuideActivity::class.java, Intent()).setup(); idle(1) }
    private fun idle(ms: Long) = repeat((ms / 16).toInt() + 1) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun texts() = all(a.window.decorView).filterIsInstance<TextView>()
    private fun says(s: String) = texts().any { s in it.text }
    private fun tap(s: String) { texts().filter { it.text.toString() == s }.firstNotNullOf { generateSequence(it as View) { v -> v.parent as? View }.firstOrNull(View::hasOnClickListeners) }.performClick(); idle(1) }
    private fun turn(q: String) { RuntimeEnvironment.setQualifiers(q); c.configurationChange(); idle(1) }
    private val ime = ComponentName(app.packageName, TypemoreService::class.java.name)
    /** What the system does when the keyboard is switched on in its settings, and when it is chosen. */
    private fun enable() { shadowOf(app.getSystemService(InputMethodManager::class.java)).setEnabledInputMethodInfoList(listOf(InputMethodInfo(ime.packageName, ime.className, "typemore", null))); a.onWindowFocusChanged(true); idle(1) }
    private fun pick() { Settings.Secure.putString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, ime.flattenToShortString()); a.onWindowFocusChanged(true); idle(1) }
    private val step get() = GuideActivity::class.java.getDeclaredField("step").apply { isAccessible = true }.get(a) as Step
    private val stage get() = all(a.window.decorView).first { it is GuideStage } as GuideStage
    private val dir = System.getProperty("typemore.shots").orEmpty()
    private fun picture(v: View) = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
    private fun save(b: Bitmap, name: String) { File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** On without switching anything on, except for the keyboard itself. */
    private fun on() { when (step) { Step.IME -> if (stage.scene == GuideStage.Scene.ENABLE) enable() else pick(); Step.READY -> tap(a.getString(R.string.guide_more)); else -> tap(a.getString(if (says(a.getString(R.string.guide_later))) R.string.guide_later else R.string.guide_next)) } }
    private fun next(until: Step) { var n = 0; while (step != until) { assertTrue("never came to $until", n++ < 20); on() } }
    /** All steps from here to the end; [then] is called at each. */
    private fun walk(then: (Step) -> Unit = {}): List<Step> { val all = ArrayList<Step>(); while (true) { val now = step; if (all.lastOrNull() != now) all += now; then(now); if (now == Step.END) return all; assertTrue(all.size < 20); if (step == now) on() } }
    private fun started() = shadowOf(a).nextStartedActivity
    private fun goBack() { @Suppress("DEPRECATION") a.onBackPressed(); idle(1) }

    // ---- who sees it, and in what order

    @Test fun onlyForThoseWhoAreNew() {
        fun home(section: String? = null) = Robolectric.buildActivity(SettingsScreen::class.java, Intent().apply { if (section != null) putExtra("section", section) }).create().get()
        fun guided(x: SettingsScreen) = shadowOf(x).nextStartedActivity?.component?.className == GuideActivity::class.java.name
        Prefs.guide = Prefs.GUIDE_DUE; home().let { assertTrue(it.isFinishing); assertTrue(guided(it)) }
        // The keyboard's own ways into the settings lead where they say.
        home("clip").let { assertFalse(it.isFinishing); assertFalse(guided(it)) }
        Prefs.guide = Prefs.GUIDE_DONE; home().let { assertFalse(it.isFinishing); assertFalse(guided(it)) }
    }
    @Test fun order() {
        val none = emptySet<Step>(); val end = listOf(Step.IME, Step.READY); val same = listOf(Step.CODES, Step.SHOTS, Step.TRANSLATE); val gap = listOf(Step.PAD, Step.BETWEEN, Step.TWIN); val ready = setOf(Step.LANGUAGES, Step.OUTER, Step.INNER, Step.IME, Step.READY)
        assertEquals(listOf(Step.LANGUAGES, Step.OUTER) + end, Step.left(none, false, false, true))
        assertEquals(listOf(Step.LANGUAGES, Step.OUTER, Step.FOLD, Step.INNER) + end, Step.left(none, false, true, true))
        assertEquals(listOf(Step.LANGUAGES, Step.INNER, Step.FOLD, Step.OUTER) + end, Step.left(none, true, true, true))
        // Unfolded before it was asked for: the large screen comes now, and folding again only for what is left of the small one.
        assertEquals(listOf(Step.INNER, Step.FOLD, Step.OUTER) + end, Step.left(setOf(Step.LANGUAGES), true, true, true)); assertEquals(listOf(Step.INNER) + end, Step.left(setOf(Step.LANGUAGES, Step.OUTER), true, true, true))
        // What is special comes after the keyboard is in use: first what this screen can show.
        assertEquals(gap + same + Step.END, Step.left(ready, true, true, true)); assertEquals(same + Step.UNFOLD + gap + Step.END, Step.left(ready, false, true, true))
        // Nothing lies in the middle of keys that are not split, or on a phone that does not fold.
        assertEquals(same + Step.END, Step.left(ready, true, true, false)); assertEquals(same + Step.END, Step.left(ready, false, true, false)); assertEquals(same + Step.END, Step.left(ready - Step.INNER, false, false, true))
        // Not now is not asked again.
        assertEquals(end, Step.left(setOf(Step.LANGUAGES, Step.OUTER, Step.FOLD), false, true, true)); assertEquals(same + Step.END, Step.left(ready - Step.INNER + Step.FOLD, false, true, true)); assertEquals(listOf(Step.END), Step.left(ready + same + Step.UNFOLD - Step.END, false, true, true).filter { it !in gap })
    }
    @Test fun aPhoneThatDoesNotFold() { open(); assertEquals(listOf(Step.LANGUAGES, Step.OUTER, Step.IME, Step.READY, Step.CODES, Step.SHOTS, Step.TRANSLATE, Step.END), walk { if (it == Step.READY) assertTrue(says("还可以设置验证码自动填入、截图和翻译。")) }) }
    /** From one screen to the other for the layout, and what needs the large one while it is still in front of the user. */
    @Test fun aPhoneThatFolds() { open(true); assertEquals(listOf(Step.LANGUAGES, Step.OUTER, Step.FOLD, Step.INNER, Step.IME, Step.READY, Step.PAD, Step.BETWEEN, Step.TWIN, Step.CODES, Step.SHOTS, Step.TRANSLATE, Step.END), walk { if (it == Step.FOLD) turn(INNER); if (it == Step.READY) assertTrue(says("触摸板")) }) }

    // ---- what is chosen

    @Test fun languages() {
        open(); assertFalse(visible("注音键盘")); tap("繁體中文"); assertTrue(Prefs.enabled(Lang.HANT)); assertTrue(visible("注音键盘")); tap("注音键盘"); assertTrue(Prefs.zhuyin); idle(3000); tap("English"); assertFalse(Prefs.enabled(Lang.EN)); tap("繁體中文"); assertFalse(visible("注音键盘")); idle(4000)
        // The last one stays.
        tap("日本語"); tap("简体中文"); assertEquals(1 shl Lang.ZH, Prefs.langs)
    }
    private fun visible(s: String) = texts().any { it.text.toString() == s && it.isShown }
    @Test fun oneHand() {
        open(); next(Step.OUTER); assertTrue(texts().first { it.text == "标准" }.isSelected); tap("单手 · 靠左"); assertEquals(Mode.LEFT, Prefs.mode(Posture.OUTER_PORT)); assertEquals(Mode.FULL, Prefs.mode(Posture.OUTER_LAND));
        idle(8000); tap("九宫格"); assertEquals(5, Prefs.scheme(Posture.OUTER_PORT)); assertEquals(5, Prefs.scheme(Posture.OUTER_LAND)); assertEquals(0, Prefs.scheme(Posture.INNER_PORT)); idle(3000)
        tap("双拼"); val d = ShadowAlertDialog.getLatestAlertDialog(); shadowOf(d).clickOnItem(1); idle(1); assertEquals(2, Prefs.scheme(Posture.OUTER_PORT)); assertTrue(texts().first { it.text == Schemes.names[2] }.isSelected); idle(3000)
        tap("标准"); assertEquals(Mode.FULL, Prefs.mode(Posture.OUTER_PORT));
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun splitKeys() {
        open(true); next(Step.INNER); val both = listOf(Posture.INNER_PORT, Posture.INNER_LAND); assertTrue(texts().first { it.text == "左右分体" }.isSelected)
        fun bent(p: Posture): Boolean { val s = if (p.land == Posture.of(a.resources.configuration).land) 840f to 880f else 880f to 840f; return Arranges.get(p, GuideBoard.screen(Layouts.main(a, Lang.ZH, p), Mode.SPLIT, s.first, s.second * .62f), 0f).let { !it.left.flat && !it.right.flat } }
        assertTrue(both.none(::bent)); tap("分体 · 拇指弧度"); for (p in both) { assertEquals(Mode.SPLIT, Prefs.mode(p)); assertTrue("$p", bent(p)) }; idle(3000)
        tap("左右分体"); assertTrue(both.none(::bent)); tap("分体 · 拇指弧度"); tap("下一步"); assertEquals(Step.FOLD, step); goBack(); assertEquals(Step.INNER, step); assertTrue(texts().first { it.text == "分体 · 拇指弧度" }.isSelected)
        tap("标准"); for (p in both) assertEquals(Mode.FULL, Prefs.mode(p)); next(Step.READY); assertFalse(says("触摸板")); tap("继续设置高级功能"); assertEquals(Step.CODES, step)
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun betweenTheHalves() {
        open(true); next(Step.PAD); assertFalse(Prefs.pad); idle(9000); tap("开启"); assertTrue(Prefs.pad); assertEquals(Step.BETWEEN, step); idle(9000); tap("下一步"); assertEquals(Step.TWIN, step); tap("以后再说"); assertFalse(Prefs.twin); assertEquals(Step.CODES, step)
        goBack(); assertEquals(Step.TWIN, step); tap("开启"); assertTrue(Prefs.twin); assertTrue(Prefs.splitBar); goBack(); assertTrue(says("已开启")); tap("下一步"); assertEquals(Step.CODES, step)
    }

    // ---- what the system has to allow

    @Test fun codes() {
        open(); next(Step.CODES); tap("开启"); assertTrue(Prefs.codes); assertEquals(Step.CODES, step); val d = ShadowAlertDialog.getLatestAlertDialog(); assertTrue(d.isShowing); d.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle(1); assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, started().action)
        c.pause(); shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(ComponentName(app, NotificationReader::class.java), true); c.resume(); idle(1); assertTrue(says("已开启")); tap("下一步"); assertEquals(Step.SHOTS, step)
    }
    @Test fun shots() {
        open(); next(Step.SHOTS); tap("开启"); assertEquals(Shots.ask.toList(), shadowOf(a).lastRequestedPermission.requestedPermissions.toList()); a.onRequestPermissionsResult(5, Shots.ask, intArrayOf(-1, -1)); idle(1); assertEquals(Step.SHOTS, step); assertFalse(says("已开启"))
        shadowOf(app).grantPermissions(*Shots.ask); a.onRequestPermissionsResult(5, Shots.ask, intArrayOf(0, 0)); idle(1); assertTrue(Prefs.clipShots); assertTrue(says("已开启"))
    }
    @Test fun translating() { open(); next(Step.TRANSLATE); tap("填写密钥"); assertEquals("translate", started().getStringExtra("section")); assertEquals(Step.TRANSLATE, step) }
    /** The page with the key was opened from here, so leaving it leads back here and not to the other settings. */
    @Test fun onePageOnly() { val s = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "translate").putExtra("only", true)).setup().get(); @Suppress("DEPRECATION") s.onBackPressed(); assertTrue(s.isFinishing) }

    // ---- folding

    @Test fun unfolding() {
        open(true); next(Step.FOLD); assertEquals(GuideStage.Scene.UNFOLD, stage.scene); assertTrue(says("展开手机")); idle(5000); a.bent(20f); a.bent(100f); idle(500); turn(INNER); assertEquals(Step.INNER, step); a.bent(180f); idle(500); tap("下一步"); assertEquals(Step.IME, step); goBack(); assertEquals("back does not fold the phone", Step.INNER, step)
    }
    @Test @Config(sdk = [34], qualifiers = INNER) fun folding() { open(true); next(Step.FOLD); assertEquals(GuideStage.Scene.FOLD, stage.scene); idle(5000); turn(OUTER); assertEquals(Step.OUTER, step); assertTrue(says("折叠时")); tap("下一步"); assertEquals(Step.IME, step) }
    @Test fun unfoldedEarly() { open(true); next(Step.OUTER); turn(INNER); assertEquals(Step.INNER, step); next(Step.FOLD); turn(OUTER); assertEquals(Step.OUTER, step); tap("下一步"); assertEquals(Step.IME, step) }
    /** What is the same on both screens stays where it is, and what is not waits until the phone is open again. */
    @Test @Config(sdk = [34], qualifiers = INNER) fun unfoldingForTheGap() {
        open(true); next(Step.FOLD); turn(OUTER); next(Step.READY); assertTrue(says("触摸板")); next(Step.SHOTS); turn(INNER); assertEquals(Step.SHOTS, step); turn(OUTER); assertEquals(Step.SHOTS, step); next(Step.UNFOLD); assertEquals(GuideStage.Scene.UNFOLD, stage.scene)
        turn(INNER); assertEquals(Step.PAD, step); tap("开启"); assertEquals(Step.BETWEEN, step); turn(OUTER); assertEquals(Step.UNFOLD, step); turn(INNER); assertEquals(Step.BETWEEN, step); goBack(); assertEquals(Step.PAD, step); turn(OUTER); tap("以后再说"); assertEquals("not wanted", Step.END, step)
    }
    /** Someone who left the phone folded is not asked to unfold it a second time. */
    @Test fun stayingFolded() { open(true); next(Step.FOLD); tap("以后再说"); assertEquals(Step.IME, step); assertFalse(Step.UNFOLD in walk()) }
    /** A phone that opens upwards is open and still has a small screen in use. */
    @Test fun noLargerScreen() { open(true); a.bent(178f); assertEquals(listOf(Step.LANGUAGES, Step.OUTER, Step.IME, Step.READY, Step.CODES, Step.SHOTS, Step.TRANSLATE, Step.END), walk { if (it == Step.OUTER) { assertTrue(says("键盘怎么摆？")); assertFalse(says("折叠时")); a.bent(90f); idle(2000); a.bent(178f); idle(2000) } }) }
    /** Half open at first, it is only known for what it is once it is flat. */
    @Test fun noLargerScreenLater() { open(true); a.bent(80f); next(Step.FOLD); a.bent(175f); idle(1000); assertEquals(Step.FOLD, step); idle(1000); assertEquals(Step.IME, step) }
    /** A phone that opens like a book is flat before its larger screen is on. */
    @Test fun aSlowScreen() { open(true); a.bent(0f); next(Step.FOLD); for (d in 10..180 step 10) { a.bent(d.toFloat()); idle(30) }; idle(700); turn(INNER); idle(2000); assertEquals(Step.INNER, step) }
    /** Only a large screen starts with the halves apart; whoever typed on a folded phone before goes on with one hand. */
    @Test fun whereTheKeysStart() {
        fun modes() = Posture.entries.map { Prefs.mode(it) }
        val plain = listOf(Mode.FULL, Mode.FULL, Mode.SPLIT, Mode.SPLIT); val before = listOf(Mode.RIGHT, Mode.FULL, Mode.SPLIT, Mode.SPLIT)
        for (fold in listOf(false, true)) for (new in listOf(false, true)) { clean(); foldable(fold); Prefs.first(new); assertEquals(if (new) Prefs.GUIDE_DUE else Prefs.GUIDE_DONE, Prefs.guide); assertEquals("foldable $fold, new $new", if (fold && !new) before else plain, modes()) }
        clean(); foldable(true); Prefs.setMode(Posture.OUTER_PORT, Mode.LEFT); Prefs.first(false); assertEquals("as chosen", Mode.LEFT, Prefs.mode(Posture.OUTER_PORT)); assertEquals(Mode.LEFT, Prefs.lastHand)
    }
    @Test fun survivesTheProcess() { open(true); next(Step.SHOTS); val b = Bundle(); c.pause().stop().saveInstanceState(b).destroy(); c = Robolectric.buildActivity(GuideActivity::class.java, Intent()).setup(b); idle(1); assertEquals(Step.SHOTS, step); goBack(); assertEquals(Step.CODES, step); goBack(); assertEquals(Step.READY, step) }

    // ---- the end

    @Test fun theKeyboardItself() {
        open(); Prefs.guide = Prefs.GUIDE_DUE; tap("跳过"); assertEquals(Step.IME, step); assertEquals(GuideStage.Scene.ENABLE, stage.scene); tap("启用文乃输入法"); assertEquals(Settings.ACTION_INPUT_METHOD_SETTINGS, started().action); enable(); assertEquals(GuideStage.Scene.PICK, stage.scene); assertTrue(says("切换到文乃输入法"))
        assertEquals(Prefs.GUIDE_DUE, Prefs.guide); pick(); assertEquals(Step.READY, step); assertEquals(Prefs.GUIDE_DONE, Prefs.guide); assertTrue(all(a.window.decorView).any { it is EditText }); idle(9000)
    }
    /** Whoever wants to type right away comes to the settings, and so does everyone else in the end. */
    @Test fun straightToTyping() { open(); next(Step.READY); tap("直接开始"); toSettings() }
    @Test fun allOfIt() { open(); next(Step.END); assertTrue(says("都设置好了")); tap("完成"); toSettings() }
    @Test fun enoughOfIt() { open(); next(Step.SHOTS); tap("跳过"); toSettings() }
    private fun toSettings() { assertTrue(a.isFinishing); assertEquals(SettingsScreen::class.java.name, started().component?.className) }
    @Test fun notNow() { open(); Prefs.guide = Prefs.GUIDE_DUE; tap("跳过"); tap("以后再说"); assertTrue(a.isFinishing); assertEquals(Prefs.GUIDE_DONE, Prefs.guide) }
    /** Someone who uses the keyboard already is not asked to switch it on. */
    @Test fun inUseAlready() { open(); enable(); pick(); tap("跳过"); assertEquals(Step.READY, step) }
    @Test fun backFromTheFirst() { open(); Prefs.guide = Prefs.GUIDE_DUE; tap("下一步"); goBack(); assertEquals(Step.LANGUAGES, step); goBack(); assertTrue(a.isFinishing); assertEquals(Prefs.GUIDE_DUE, Prefs.guide) }
    /** Every scene can be drawn at any time, also where animations are off. */
    @Test fun withoutAnimations() { Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f); android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java).invoke(null, 0f)
        try { open(true); walk { picture(a.window.decorView); assertEquals(stage.scene.still, stage.t); idle(500); assertEquals(stage.scene.still, stage.t) } } finally { android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java).invoke(null, 1f) } }

    /** Not tests: the whole screen at some moments of every step, side by side. */
    @Test fun pictures() = reel("outer", false)
    @Test @Config(sdk = [34], qualifiers = INNER) fun picturesUnfolded() = reel("inner", true)
    @Test fun picturesFolded() = reel("folded", true)
    @Test fun picturesDark() { RuntimeEnvironment.setQualifiers("+en-night"); reel("dark", true) }
    @Test fun picturesFlat() { RuntimeEnvironment.setQualifiers("+ja-w850dp-h390dp-land"); reel("flat", false) }
    @Test fun picturesHant() { RuntimeEnvironment.setQualifiers("+b+zh+Hant"); Prefs.enable(Lang.HANT, true); reel("hant", false) }
    @Test @Config(sdk = [34], qualifiers = INNER) fun picturesChosen() {
        if (dir.isEmpty()) return; open(true); tap(a.getString(R.string.guide_next)); idle(600); var n = 0
        for (s in listOf("分体 · 拇指弧度", "九宫格", "标准", "左右分体")) { tap(s); sheet("chosen_${n++}", listOf(.05f, .12f, .2f, .3f, .5f, .9f, 1.3f, 1.7f, 2.2f, 3f)) }
        turn(OUTER); tap("标准"); idle(300); tap("单手 · 靠左"); sheet("chosen_$n", listOf(.05f, .12f, .2f, .5f, 1f))
    }
    private fun reel(name: String, fold: Boolean) {
        if (dir.isEmpty()) return; open(fold); var n = 0
        while (true) {
            val l = stage.scene.length; val shots = ArrayList<Bitmap>(); idle(700); shots += picture(a.window.decorView); var at = .7f
            for (i in 1..8) { val u = l * i / 9f; if (u <= at) continue; idle(((u - at) * 1000).toLong()); at = u; shots += picture(a.window.decorView) }
            join(shots, "${name}_${n++}_${step.name.lowercase()}_${stage.scene.name.lowercase()}")
            if (step == Step.END) break; on()
        }
    }
    /** The screen [at] these seconds from now. */
    private fun sheet(name: String, at: List<Float>) { var t = 0f; join(at.map { idle(((it - t) * 1000).toLong()); t = it; picture(a.window.decorView) }, name) }
    private fun join(shots: List<Bitmap>, name: String) {
        val w = shots[0].width / 2; val h = shots[0].height / 2; val b = Bitmap.createBitmap(w * 5, h * ((shots.size + 4) / 5), Bitmap.Config.ARGB_8888); val cv = Canvas(b)
        for ((i, s) in shots.withIndex()) cv.drawBitmap(s, null, android.graphics.Rect(i % 5 * w, i / 5 * h, i % 5 * w + w, i / 5 * h + h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        save(b, "guide_$name")
    }
}
