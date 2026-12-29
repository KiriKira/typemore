package dev.typemore.ime

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.settings.News
import dev.typemore.ime.settings.News.Release
import dev.typemore.ime.settings.NewsWindow
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.settings.Updates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** What is new, shown once after an update. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class NewsTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val newest = News.all.first(); private val leads = newest.items.firstOrNull { it.page != null }
    @Before fun fresh() { Prefs.init(app); Prefs.sp.edit().clear().commit(); Prefs.guide = Prefs.GUIDE_DONE; ShadowDialog.reset(); installed(newest.version) }
    private fun installed(v: String) { shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).versionName = v }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun open(i: Intent = Intent()): ActivityController<SettingsScreen> = Robolectric.buildActivity(SettingsScreen::class.java, i).setup().also { idle() }
    private fun shown(): Dialog? = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun says(v: View) = texts(v).map { it.text.toString() }
    private fun row(v: View, s: String): View? { var x: View? = texts(v).first { it.text.toString() == s }; while (x != null && !x.hasOnClickListeners()) x = x.parent as? View; return x }
    private fun tap(v: View, s: String) { row(v, s)!!.performClick(); idle() }
    /** The settings as they are, dimmed, and the window over them. */
    private fun shot(c: ActivityController<*>, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1500)); val a = c.get().window.decorView; val d = shown()!!.window!!.decorView; val b = Bitmap.createBitmap(a.width, a.height, Bitmap.Config.ARGB_8888); val k = Canvas(b); a.draw(k); k.drawColor(0x99000000.toInt()); k.translate((a.width - d.width) / 2f, (a.height - d.height) / 2f); d.draw(k); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    @Test fun everyReleaseIsWellMade() {
        for ((a, b) in News.all.zipWithNext()) assertTrue("${a.version} before ${b.version}", Updates.newer(a.version, b.version))
        for (r in News.all) { assertTrue(r.version, Regex("\\d+\\.\\d+\\.\\d+").matches(r.version)); assertTrue(r.version, r.items.size in 1..6)
            for (i in r.items) i.page?.let { assertTrue("${r.version} $it", it in SettingsScreen.titles && it != "profile" && it != "rule") } }
    }
    @Test fun onlyWhatWasMissed() {
        val l = listOf("0.3.0", "0.2.10", "0.2.9", "0.2.5").map { Release(it) }; fun since(a: String, b: String) = News.since(a, b, l).map { it.version }
        assertEquals(listOf("0.2.10"), since("0.2.9", "0.2.10")); assertEquals(listOf("0.2.10", "0.2.9"), since("0.2.5", "0.2.12")); assertEquals(listOf("0.2.10", "0.2.9", "0.2.5"), since("", "0.2.10"))
        assertEquals(emptyList<String>(), since("0.2.10", "0.2.10")); assertEquals("a test build", listOf("0.3.0"), since("0.2.10", "0.3.0-dev.7")); assertEquals(emptyList<String>(), since("", "0.0.0-dev"))
        assertEquals("back to a lower number", listOf("0.2.10"), since("0.3.0", "0.2.10")); assertEquals("and up again", listOf("0.3.0"), since("0.2.10", "0.3.0")); assertEquals(emptyList<String>(), since("0.3.0", "0.0.0-dev"))
    }

    @Test fun onceAfterAnUpdate() {
        val c = open(); val d = shown()!!; val s = says(d.window!!.decorView); assertTrue("$s", "已更新到 ${newest.version}" in s); for (i in newest.items) assertTrue(app.getString(i.title) in s && app.getString(i.sub) in s); shot(c, "news")
        tap(d.window!!.decorView, "好"); assertNull(shown()); assertEquals(newest.version, Prefs.news); c.pause().stop().destroy(); open(); assertNull(shown())
    }
    @Test fun backClosesItForGood() { open(); shown()!!.cancel(); idle(); assertEquals(newest.version, Prefs.news); open(); assertNull(shown()) }
    /** Lines about a page lead there, and back leads home; the others do nothing. */
    @Test fun leadsToThePage() {
        for (r in News.all) for (i in r.items) { Prefs.news = ""; val c = open(); val v = shown()!!.window!!.decorView; val p = i.page
            if (p == null) assertNull(row(v, app.getString(i.title))) else { tap(v, app.getString(i.title)); assertNull(shown()); assertEquals(app.getString(SettingsScreen.titles.getValue(p)), says(c.get().window.decorView).first()); assertEquals(newest.version, Prefs.news); c.get().back(); idle(); assertFalse(c.get().isFinishing); assertEquals(app.getString(R.string.app_name), says(c.get().window.decorView).first()) }
            c.pause().stop().destroy() }
    }
    /** The keyboard opens a page of its own choice. The window comes there too, but not over a question. */
    @Test fun openedFromTheKeyboard() {
        open(Intent().putExtra("section", "translate").putExtra("only", true)); assertNull(shown()); open(Intent().putExtra("section", "clip").putExtra("ask", "shots")); assertNull(shown()); assertEquals("", Prefs.news)
        val c = open(Intent().putExtra("section", "clip")); shown()!!.cancel(); idle(); assertEquals("剪贴板", says(c.get().window.decorView).first())
    }
    /** What the system takes away was not read yet. */
    @Test fun comesBackUntilClosed() { val c = open(); c.pause().stop().destroy(); idle(); assertNull(shown()); assertEquals("", Prefs.news); open(); assertTrue(shown() != null) }
    @Test fun foldedMeanwhile() {
        val c = open(); val was = shown()!!; RuntimeEnvironment.setQualifiers(INNER); c.configurationChange(); idle(); val d = shown()!!; assertFalse(was.isShowing); assertTrue(d !== was); assertEquals("", Prefs.news); shot(c, "news_inner")
        leads?.let { tap(d.window!!.decorView, app.getString(it.title)); assertTrue(app.getString(SettingsScreen.titles.getValue(it.page!!)) in says(c.get().window.decorView)) }
    }
    /** Nothing is news to someone who has just installed it. */
    @Test fun notForSomeoneNew() {
        val i = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
        i.firstInstallTime = 5; i.lastUpdateTime = 5; Prefs.start(app); assertEquals(Prefs.GUIDE_DUE, Prefs.guide); assertEquals(newest.version, Prefs.news); Prefs.guide = Prefs.GUIDE_DONE; open(); assertNull(shown())
        Prefs.news = ""; i.lastUpdateTime = 9; Prefs.start(app); assertEquals("", Prefs.news); open(); assertTrue(shown() != null)
    }
    /** After several versions at once, each has its own part. */
    @Test fun severalVersions() {
        Prefs.news = newest.version; val c = open(); val l = listOf(Release("9.0.1", newest.items[0]), Release("9.0.0", *newest.items.drop(1).toTypedArray()))
        NewsWindow(c.get(), c.get().theme, "9.0.1", l, {}, {}); idle(); assertEquals(listOf("9.0.1", "9.0.1", app.getString(newest.items[0].title), app.getString(newest.items[0].sub), "9.0.0"), says(shown()!!.window!!.decorView).take(5)); shot(c, "news_several")
    }
    @Test fun againFromAbout() {
        Prefs.news = newest.version; val c = open(Intent().putExtra("section", "about")); assertNull(shown()); tap(c.get().window.decorView, "更新介绍"); assertTrue(app.getString(newest.items[0].title) in says(shown()!!.window!!.decorView))
        installed("0.0.0-dev"); ShadowDialog.reset(); assertFalse("更新介绍" in says(open(Intent().putExtra("section", "about")).get().window.decorView))
    }
    /** The button stays in reach on a phone on its side, and in every language. */
    @Test fun fits() {
        for ((q, n) in listOf("b+zh+Hant+TW-w411dp-h891dp-port-night-420dpi" to "hant", "en-rUS-w360dp-h640dp-port-420dpi" to "en", "ja-rJP-w411dp-h891dp-port-420dpi" to "ja", "zh-rCN-w891dp-h411dp-land-420dpi" to "land")) {
            RuntimeEnvironment.setQualifiers(q); Prefs.news = ""; val c = open(); val v = shown()!!.window!!.decorView; val b = row(v, app.getString(R.string.got_it))!!; val at = IntArray(2); b.getLocationInWindow(at); assertTrue(n, b.height > 0 && at[1] + b.height <= v.height && v.height <= app.resources.displayMetrics.heightPixels); shot(c, "news_$n"); shown()!!.cancel(); c.pause().stop().destroy() }
    }
}
