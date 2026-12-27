package dev.typemore.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.typemore.ime.settings.SettingsScreen
import dev.typemore.ime.settings.Updates
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/** Looking for a new version from the page 关于, with a stand-in for GitHub. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class UpdatesTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val api = Updates.api; private val site = Updates.site
    @Before fun fresh() { Prefs.init(app); Prefs.sp.edit().clear().commit(); Updates.api = "http://api.test"; Updates.site = "http://site.test"; ShadowAlertDialog.reset(); installed("0.2.2") }
    @After fun back() { Updates.api = api; Updates.site = site }
    private fun installed(v: String) { shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).versionName = v }
    private fun release(v: String, notes: String = "", vararg files: String) = JSONObject().put("tag_name", v).put("body", notes).put("assets", JSONArray(files.map { JSONObject().put("browser_download_url", it) })).toString()
    private fun texts(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun open() = Robolectric.buildActivity(SettingsScreen::class.java, Intent().putExtra("section", "about")).setup()
    /** What stands behind 检查新版本. */
    private fun said(a: Activity) = texts(a.window.decorView).map { it.text.toString() }.let { it[it.indexOf("检查新版本") + 1] }
    private fun tap(a: Activity) { var v: View = texts(a.window.decorView).first { it.text.toString() == "检查新版本" }; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick() }
    private fun wait(a: Activity) { val until = System.nanoTime() + 20_000_000_000L; do { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() } while (said(a) == "正在检查…" && System.nanoTime() < until) }
    private fun shot(v: View, name: String) { val dir = System.getProperty("typemore.shots").orEmpty(); if (dir.isEmpty()) return; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    @Test fun versionsInOrder() {
        for ((a, b) in listOf("0.2.3" to "0.2.2", "0.2.10" to "0.2.9", "0.3.0" to "0.2.10", "1.0.0" to "0.9.9", "0.0.3.1" to "0.0.3", "1.0.0" to "1.0.0-beta.1", "v0.2.3" to "0.2.2", "0.0.1" to "0.0.0-dev")) { assertTrue("$a > $b", Updates.newer(a, b)); assertFalse("$b > $a", Updates.newer(b, a)) }
        for (s in listOf("0.2.2", "1.0.0-beta.1")) assertFalse(s, Updates.newer(s, s)); assertFalse(Updates.newer("nightly", "0.2.2"))
    }
    /** Everything written for a release so far can be read without its Markdown. */
    @Test fun notesWithoutMarkdown() {
        val all = File("../docs/releases").listFiles { f -> f.extension == "md" }!!; assertTrue(all.size > 10)
        for (f in all) { val s = Updates.notes(f.readText().substringAfter('\n')).toString(); assertTrue(f.name, s.isNotBlank()); assertFalse("${f.name}: $s", "**" in s || "`" in s || "](" in s || "代码 GPL" in s || "\n\n\n" in s || s != s.trim()) }
        val s = Updates.notes("\n**九宫格**\n\n- 看 [这里](https://a.b/c)\n\nSHA-256 `00`\n") as android.text.Spanned; assertEquals("九宫格\n• 看 这里", s.toString()); val b = s.getSpans(0, s.length, android.text.style.StyleSpan::class.java).single(); assertEquals(0 to 3, s.getSpanStart(b) to s.getSpanEnd(b))
    }

    @Test fun newVersion() {
        val apk = "${Updates.HOME}/releases/download/v0.2.3/typemore-0.2.3-arm64.apk"; val body = File("../docs/releases/next.md").readText().substringAfter('\n').replace("{version}", "0.2.3")
        FakeWeb { release("v0.2.3", body, "https://elsewhere.test/a.apk", apk) }.use { web ->
            val a = open().get(); assertEquals("asks nobody by itself", 0, web.asked.size); assertEquals("", said(a)); tap(a); tap(a); assertEquals("正在检查…", said(a)); wait(a); assertEquals("有新版本 0.2.3", said(a)); assertEquals(listOf("http://api.test/releases/latest"), web.asked.toList())
            assertTrue(web.headers.toString(), web.headers.any { it.equals("User-Agent: typemore", true) }); shot(a.window.decorView, "update_page")
            val d = ShadowAlertDialog.getLatestAlertDialog() as AlertDialog; assertEquals("有新版本 0.2.3", shadowOf(d).title); assertTrue(d.findViewById<TextView>(android.R.id.message).text.isNotEmpty()); shot(d.window!!.decorView, "update_dialog")
            d.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle(); assertEquals(apk, shadowOf(a).nextStartedActivity.dataString)
        }
    }
    @Test fun nothingNew() { FakeWeb { release("v0.2.2") }.use { val a = open().get(); tap(a); wait(a); assertEquals("已是最新版本", said(a)); assertNull(ShadowAlertDialog.getLatestAlertDialog()); shot(a.window.decorView, "update_none") } }
    /** When the API has had enough of this address, the site still tells. */
    @Test fun siteInsteadOfApi() {
        FakeWeb { if ("api.test" in it) null else "${Updates.HOME}/releases/tag/v0.3.0" }.use { val a = open().get(); tap(a); wait(a); assertEquals("有新版本 0.3.0", said(a))
            (ShadowAlertDialog.getLatestAlertDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle(); assertEquals("${Updates.HOME}/releases/tag/v0.3.0", shadowOf(a).nextStartedActivity.dataString) }
    }
    @Test fun outOfReach() { FakeWeb { null }.use { val a = open().get(); tap(a); wait(a); assertEquals("连不上 GitHub", said(a)); assertNull(ShadowAlertDialog.getLatestAlertDialog()) } }
    /** Folding builds the page again, and the answer still arrives on it. */
    @Test fun foldedMeanwhile() {
        FakeWeb(300) { release("v0.2.2") }.use { val c = open(); val a = c.get(); tap(a); RuntimeEnvironment.setQualifiers(INNER); c.configurationChange(); assertTrue(c.get() === a); assertEquals("正在检查…", said(a)); wait(a); assertEquals("已是最新版本", said(a)); shot(a.window.decorView, "update_inner") }
    }
}
