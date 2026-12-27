package dev.typemore.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Looper
import android.os.PersistableBundle
import dev.typemore.ime.clip.Clip
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Link
import dev.typemore.ime.clip.LinkRule
import dev.typemore.ime.clip.LinkRules
import dev.typemore.ime.clip.Links
import dev.typemore.ime.clip.Rules
import dev.typemore.ime.ui.StripView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Stands in for the whole web while it is open: [go] says where an address leads, or gives a page. */
class FakeWeb(private val delayMs: Long = 0, private val go: (String) -> String?) : AutoCloseable {
    private val ss = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); val asked = CopyOnWriteArrayList<String>(); val headers = CopyOnWriteArrayList<String>()
    init {
        System.setProperty("http.proxyHost", "127.0.0.1"); System.setProperty("http.proxyPort", "${ss.localPort}")
        thread(isDaemon = true) { while (!ss.isClosed) { val s = try { ss.accept() } catch (_: Exception) { break }; thread(isDaemon = true) { runCatching { s.use { val r = it.getInputStream().bufferedReader(); val u = r.readLine().split(' ')[1]; while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; headers += l }; asked += u; Thread.sleep(delayMs); val to = go(u)
            it.getOutputStream().write((if (to == null) "HTTP/1.1 404 X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" else if (to[0] in "<{") "HTTP/1.1 200 OK\r\nContent-Length: ${to.toByteArray().size}\r\nConnection: close\r\n\r\n$to" else "HTTP/1.1 302 Found\r\nLocation: $to\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray()) } } } } }
    }
    override fun close() { System.clearProperty("http.proxyHost"); System.clearProperty("http.proxyPort"); ss.close() }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = OUTER)
class LinksTest {
    private val app get() = RuntimeEnvironment.getApplication(); private val cm get() = app.getSystemService(ClipboardManager::class.java)
    @Before fun fresh() { Prefs.init(app); Prefs.sp.edit().clear().commit(); ClipStore::class.java.getDeclaredField("it").apply { isAccessible = true }.set(null, null); (Links::class.java.getDeclaredField("known").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear() }
    private fun clean(s: String) = Links.clean(s).text

    @Test fun builtIn() {
        for ((a, b) in listOf(
            "https://x.com/jack/status/20?s=46&t=AbC_d-1" to "https://fixupx.com/jack/status/20", "https://twitter.com/jack/status/20/photo/1?ref_src=twsrc" to "https://fixupx.com/jack/status/20/photo/1", "https://mobile.twitter.com/i/status/20" to "https://fixupx.com/i/status/20",
            "https://x.com/jack?s=21&t=x" to "https://x.com/jack", "https://x.com/search?q=a&s=1" to "https://x.com/search?q=a", "https://netflix.com/title/1?s=a" to "https://netflix.com/title/1", "https://notx.com/jack/status/20?s=46" to "https://notx.com/jack/status/20?s=46",
            "https://www.xiaohongshu.com/discovery/item/6b25ce3e000000000d02d085?app_platform=android&ignoreEngage=true&xsec_source=app_share&xsec_token=CBF-Dz_diU%3D&share_id=1" to "https://www.xiaohongshu.com/discovery/item/6b25ce3e000000000d02d085?xsec_token=CBF-Dz_diU%3D",
            "https://www.xiaohongshu.com/search_result?keyword=a" to "https://www.xiaohongshu.com/search_result?keyword=a",
            "https://example.com/a?utm_source=x&id=1#top" to "https://example.com/a?utm_source=x&id=1#top", "https://www.reddit.com/r/a/comments/1/b/?utm_source=x&Context=3#top" to "https://www.reddit.com/r/a/comments/1/b/?Context=3#top", "https://github.com/a/b?ref=main" to "https://github.com/a/b?ref=main",
            "https://www.bilibili.com/video/BV1xx411c7mD/?share_source=copy_web&vd_source=1&p=1&t=30" to "https://www.bilibili.com/video/BV1xx411c7mD/?t=30", "https://www.bilibili.com/video/BV1xx411c7mD?p=12&spm_id_from=3" to "https://www.bilibili.com/video/BV1xx411c7mD?p=12", "https://search.bilibili.com/all?keyword=a&from_source=b" to "https://search.bilibili.com/all?keyword=a&from_source=b",
            "https://youtu.be/dQw4w9WgXcQ?si=abc&t=43" to "https://youtu.be/dQw4w9WgXcQ?t=43", "https://www.youtube.com/watch?v=dQw4w9WgXcQ&feature=shared" to "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://music.apple.com/jp/album/a/1?i=2&ls=1" to "https://music.apple.com/jp/album/a/1?i=2",
            "https://www.amazon.co.jp/%E6%9C%AC/dp/B0ABC/ref=sr_1_1?keywords=a&th=1" to "https://www.amazon.co.jp/%E6%9C%AC/dp/B0ABC", "https://www.amazon.co.jp/s?k=a" to "https://www.amazon.co.jp/s?k=a", "https://amazon.com/dp/B0?th=1" to "https://amazon.com/dp/B0", "https://amazon.example.com/dp/B0?th=1" to "https://amazon.example.com/dp/B0?th=1", "https://notamazon.com/dp/B0?th=1" to "https://notamazon.com/dp/B0?th=1", "https://stackoverflow.com/a/123/456?x=1" to "https://stackoverflow.com/a/123?x=1", "https://stackoverflow.com/questions/123/456" to "https://stackoverflow.com/questions/123/456",
            "https://mp.weixin.qq.com/s?__biz=M==&mid=1&idx=2&sn=3&chksm=4&scene=5" to "https://mp.weixin.qq.com/s?__biz=M==&mid=1&idx=2&sn=3", "https://item.taobao.com/item.htm?spm=a.b&id=5&ut_sk=1" to "https://item.taobao.com/item.htm?id=5",
            "https://link.zhihu.com/?target=https%3A//x.com/jack/status/20%3Fs%3D46" to "https://fixupx.com/jack/status/20", "https://www.google.com/url?sa=t&url=https%3A%2F%2Fexample.com%2F%3Futm_source%3Da%26b%3D%25E4&usg=1" to "https://example.com/?utm_source=a&b=%E4", "https://link.zhihu.com/?target=javascript:alert(1)" to "https://link.zhihu.com/?target=javascript:alert(1)",
            "https://user:p%40ss@youtu.be:8080/a?si=1" to "https://user:p%40ss@youtu.be:8080/a", "HTTPS://X.com/jack/status/20" to "HTTPS://fixupx.com/jack/status/20",
        )) { assertEquals(b, clean(a)); assertEquals("once more changes nothing", b, clean(b)) }
        for (r in LinkRules.all) { assertEquals(r.name, null, r.trouble()); assertTrue(r.group in LinkRules.groups) }; assertEquals("one rule, one switch", LinkRules.all.size, LinkRules.all.map { it.id }.distinct().size)
        // They are nothing special: as rules made by hand they do the same.
        val some = listOf("https://x.com/a/status/1?s=1", "https://www.xiaohongshu.com/explore/1?a=b&xsec_token=c%3D", "https://link.zhihu.com/?target=https%3A//amazon.co.jp/dp/B0?th=1"); val was = some.map(::clean); val own = LinkRule.read(org.json.JSONArray(LinkRules.all.map { it.toJson() }).toString()) { "" }; assertEquals(LinkRules.all.size, own.size); for (r in LinkRules.all) Links.turn(r.id, false); assertEquals(some, some.map(::clean)); Links.store(own); assertEquals(was, some.map(::clean)); assertEquals(1, Links.clean("https://xhslink.com/a").short.size)
    }
    /** Where a link begins and ends in what people copy. */
    @Test fun inTexts() {
        val big = "文字没有链接的一段。".repeat(20_000) + ("https://example.com/?a=1 ".repeat(9) + "https://youtu.be/a?si=1&t=2 ").repeat(400); repeat(3) { clean(big) }; val t0 = System.nanoTime(); clean(big); println("links in ${big.length} characters: ${(System.nanoTime() - t0) / 1_000_000} ms")
        // One for every site, too.
        Links.store(listOf(LinkRule("", "t", emptyList(), drop = listOf("utm_*", "fbclid"))))
        val a = "https://x.com/a/status/1?s=46"; val b = "https://fixupx.com/a/status/1"
        for (t in listOf("看这个 %s，太好笑了", "%s复制打开", "(%s)", "[帖子](%s)。", "“%s”", "%s.", "%s\n%s", "<%s>", "a=\"%s\"", "**%s**", "😆%s😆", "%s", "ftp://a.b/?utm_x=1 %s")) assertEquals(t.replace("%s", b), clean(t.replace("%s", a)))
        assertEquals("https://en.wikipedia.org/wiki/A_(b)", clean("https://en.wikipedia.org/wiki/A_(b)?utm_source=1")); for (t in listOf("", "://", "http://", "https://", "x://y", "https:// a", "https://?utm_x=1", "http://%%%?fbclid=%zz", "https://a.b/?&&=&", "没有链接")) assertEquals(if ("fbclid" in t) "http://%%%" else t, clean(t))
        assertEquals("""<p><a href="$b">$b</a> &amp; <a href="https://a.b/?x=1&amp;y=2">z</a>&nbsp;https://a.b/?x=1&amp;y=2</p>""", Links.clean("""<p><a href="$a&amp;t=2">$a&amp;t=2</a> &amp; <a href="https://a.b/?x=1&amp;utm_id=3&amp;y=2">z</a>&nbsp;https://a.b/?x=1&amp;utm_id=3&amp;y=2</p>""", true).text)
        // Whatever comes, nothing breaks and what is no link stays.
        val r = java.util.Random(7); val bits = listOf("https://", "http://", "x.com", "/", "?", "&", "=", "#", "%", "%2", "utm_a", "status", "@", ":", "中", "(", ")", "]", " ", "*", "b23.tv", "\\", "$1", "\uD83D"); repeat(20_000) { val t = (0 until r.nextInt(14)).joinToString("") { bits[r.nextInt(bits.size)] }; val c = clean(t); Links.clean(t, true); if ("://" !in t) assertEquals(t, c) }
    }
    /** Looking a rule up by domain finds the same ones as trying them all. */
    @Test fun lookup() {
        val all = Rules(LinkRules.all + LinkRule("", "every", emptyList(), drop = listOf("zz")) + LinkRule("", "tld", listOf("shop.*", "co.jp"), keep = emptyList())); val names = LinkRules.all.flatMap { it.hosts ?: emptySet() }.map { it.replace(".*", ".co.jp") } + listOf("shop.de", "amazon.com", "localhost", "a..b", ".", "example.com", "com", "google.evil.com")
        for (n in names) for (h in listOf(n, "www.$n", "a.b.$n", "not$n", "$n.example.com", n.uppercase())) for (p in listOf("/", "/dp/1", "/a/status/1", "/search?q=1", "/video/1", "/link2?url=1", "/url?q=1", "/s/1")) { val l = Link.parse("https://$h$p") ?: continue; val hit = { r: LinkRule -> r.name == "every" || r.asks(l) || r.turn(l) != null || r.where.isNotEmpty() && r.fits(l) }; assertEquals("$h$p", all.list.filter(hit).map { it.name }, all.of(l).filter(hit).map { it.name }) }
    }
    @Test fun switches() {
        Links.turn("fixupx", false); assertEquals("https://x.com/a/status/1", clean("https://x.com/a/status/1?s=46")); assertTrue(!Links.on("fixupx")); Links.turn("x", false); assertEquals("https://x.com/a/status/1?s=46", clean("https://x.com/a/status/1?s=46")); Links.turn("fixupx", true); assertEquals("https://fixupx.com/a/status/1", clean("https://x.com/a/status/1?s=46"))
        assertEquals(1, Links.clean("https://xhslink.com/a").short.size); Links.turn("xhs", false); assertEquals(0, Links.clean("https://xhslink.com/a").short.size); Links.turn("xhs", true); Prefs.linksExpand = false; assertEquals("the network is not wanted", 0, Links.clean("https://xhslink.com/a").short.size); assertEquals("https://www.xiaohongshu.com/explore/1", clean("https://www.xiaohongshu.com/explore/1?a=b"))
    }
    @Test fun ownRules() {
        fun use(vararg r: LinkRule) = Links.store(r.toList())
        val any = emptyList<String>()
        use(LinkRule("", "a", listOf("x.com/*/status"), keep = any, host = "fxtwitter.com")); assertEquals("before the one built in", "https://fxtwitter.com/a/status/1", clean("https://x.com/a/status/1?s=4")); assertEquals("a", Links.own.single().name)
        use(LinkRule("", "b", listOf("example.com", "!example.com/keep", "!a.example.com"), drop = listOf("x*", "y=1"))); assertEquals("https://www.example.com/?y=2", clean("https://www.example.com/?xa=1&y=1&y=2&X=3")); assertEquals("https://example.com/keep/a?x=1", clean("https://example.com/keep/a?x=1")); assertEquals("https://a.example.com/?x=1", clean("https://a.example.com/?x=1"))
        use(LinkRule("", "c", any, swap = listOf("//old\\.example/(\\w+)" to "//new.example/$1", "\\?.*" to ""))); assertEquals("https://new.example/abc https://other.example/?a", clean("https://old.example/abc?q https://other.example/?a"))
        for (bad in listOf(LinkRule("", "", any), LinkRule("", "", any, short = listOf("a b")), LinkRule("", "", any, jump = listOf("a.b/c")), LinkRule("", "", any, keep = any), LinkRule("", "", listOf("example"), keep = any), LinkRule("", "", listOf("a.b"), host = "a b"), LinkRule("", "", any, swap = listOf("(" to "")), LinkRule("", "", any, swap = listOf("a" to "$1")), LinkRule("", "", listOf("!a.b"), host = "c.d"))) assertNotNull(bad.trouble())
        Prefs.linksOwn = "nonsense"; assertEquals(0, Links.own.size); assertEquals("https://fixupx.com/a/status/1", clean("https://x.com/a/status/1"))
    }
    /** What Tarnhelm shares, and what is exported here. */
    @Test fun imports() {
        fun code(j: String) = java.net.URLEncoder.encode(Base64.getEncoder().encodeToString(j.toByteArray()), "UTF-8")
        val t = "tarnhelm://rule?regex=" + code("""{"a":"推特","b":["https?://(twitter|x).com","\\?.*"],"c":["https://fxtwitter.com",""],"d":"someone"}""") + "\ntarnhelm://rule?parameter=" + code("""{"a":"只留 v","e":"www.example.com","f":0,"g":["v"],"d":"x"}""") + " tarnhelm://rule?parameter=" + code("""{"a":"去掉 w","e":"b.example","f":1,"g":["w"],"d":"x"}""") + "\ntarnhelm://rule?redirect=" + code("""{"a":"短链","e":"s.example","h":"","d":"x"}""") + "\n" + code("""{"a":"坏的","b":["("],"c":[""],"d":""}""")
        val l = LinkRule.read(t) { "" }; assertEquals(listOf("推特", "只留 v", "去掉 w", "短链"), l.map { it.name }); Links.store(l)
        assertEquals("https://fxtwitter.com/a/status/1 https://www.example.com/?v=1 https://b.example/?v=1", clean("https://x.com/a/status/1?s=1 https://www.example.com/?v=1&w=2 https://b.example/?v=1&w=2")); assertEquals(listOf("https://s.example/a"), Links.clean("https://s.example/a").short)
        val again = LinkRule.read(Prefs.linksOwn) { "" }; assertEquals(l.map { it.toJson().toString() }, again.map { it.toJson().toString() }); for (s in listOf("", "[]", "{}", "[1]", "[{\"name\":\"a\"}]", "hello", "eyJ", "{\"swap\":[[]]}")) assertEquals(s, 0, LinkRule.read(s) { "" }.size)
    }

    // ---------------------------------------------------------------- the web

    private val token = "CBFcCaie07jdedWfXHGaiy8-DzCGXwRnVuzKRUB2L_diU%3D"; private val note = "https://www.xiaohongshu.com/discovery/item/6b25ce3e000000000d02d085?xsec_token=$token"
    private fun xhs(u: String) = when (u) { "http://xhslink.com/o/52juVN711J" -> "/o/2"; "http://xhslink.com/o/2" -> "http://www.xiaohongshu.com/discovery/item/6b25ce3e000000000d02d085?app_platform=android&xsec_token=$token&shareRedId=OD".replace("http:", "https:"); "http://m.tb.cn/h.1" -> "<html><script>var url = 'https://item.taobao.com/item.htm?id=5&sp=1';</script>"; "http://b23.tv/loop" -> "http://b23.tv/loop2"; "http://b23.tv/loop2" -> "http://b23.tv/loop"; else -> null }
    @Test fun shortLinks() { FakeWeb(go = ::xhs).use { w ->
        val t = "看看 http://xhslink.com/o/52juVN711J，复制本条信息 http://m.tb.cn/h.1 http://b23.tv/gone http://b23.tv/loop"; val before = Links.clean(t); assertEquals("nothing is asked here", 0, w.asked.size); assertEquals(t, before.text); assertEquals(4, before.short.size)
        Links.settle(listOf(t to false)); assertEquals("看看 $note，复制本条信息 https://item.taobao.com/item.htm?id=5 http://b23.tv/gone", clean(t).substringBefore(" http://b23.tv/loop")); assertTrue("only the short links' own sites: ${w.asked}", w.asked.all { "xhslink.com" in it || "m.tb.cn" in it || "b23.tv" in it }); assertTrue("" + w.headers, w.headers.none { it.startsWith("Cookie", true) || "Dalvik" in it || "Android" in it })
    } }

    private fun list(s: ClipStore): List<Clip> { var r: List<Clip>? = null; s.list("") { r = it }; until("the list") { r != null }; return r!! }
    private fun until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { check(System.nanoTime() < end) { "timed out: $what" }; Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() } }
    private fun system() = cm.primaryClip!!.getItemAt(0).text.toString(); private fun copy(t: String) = cm.setPrimaryClip(ClipData.newPlainText("a", t))
    private fun Harness.sync() { list(ClipStore.get(app)); settle(20) }
    private fun Harness.offer() = (StripView::class.java.getDeclaredField("prompt").apply { isAccessible = true }.get(stage.strip) as? StripView.Offer)?.text

    @Test fun copied() {
        val h = Harness(); val s = ClipStore.get(app); val raw = "看 https://x.com/jack/status/20?s=46"; val new = "看 https://fixupx.com/jack/status/20"; copy(raw); h.sync(); assertEquals(new, system()); assertEquals(new, h.offer()); assertEquals(new, list(s).single().text); assertNotNull(list(s).single().raw)
        h.service.onTool(StripView.Tool.CLIP); h.sync(); val panel = h.stage.panel!!; val f = panel.javaClass.getDeclaredField("chosen").apply { isAccessible = true }; f.set(panel, list(s).single()); h.shot("clip_cleaned"); h.service.original(list(s).single()); h.sync(); h.settle(); assertEquals(raw, h.text)
        // The same thing cleaned already, and something without links.
        copy(new); h.sync(); assertEquals(1, list(s).size); assertNotNull("still known", list(s).single().raw); val plain = ClipData.newPlainText("a", "没有链接"); cm.setPrimaryClip(plain); h.sync(); assertEquals("a", cm.primaryClipDescription!!.label); assertEquals(null, list(s)[0].raw)
        cm.setPrimaryClip(ClipData.newHtmlText("a", "帖子", "<a href=\"https://x.com/a/status/1?s=1\">帖子</a>")); h.sync(); assertEquals("<a href=\"https://fixupx.com/a/status/1\">帖子</a>", cm.primaryClip!!.getItemAt(0).htmlText)
        val secret = ClipData.newPlainText("p", raw); secret.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }; cm.setPrimaryClip(secret); h.sync(); assertEquals("a secret is left alone", raw, system())
        Prefs.links = false; copy(raw); h.sync(); assertEquals(raw, system()); h.close()
    }
    /** The history turned off says nothing about links. */
    @Test fun withoutHistory() { val h = Harness { clip = false }; copy("https://x.com/a/status/1?s=1"); h.sync(); assertEquals("https://fixupx.com/a/status/1", system()); assertEquals(0, list(ClipStore.get(app)).size); FakeWeb(go = ::xhs).use { copy("http://xhslink.com/o/52juVN711J"); until("the answer") { system() == note } }; assertEquals(0, list(ClipStore.get(app)).size); h.close() }
    /** The keyboard has the short link at once, and the long one as soon as it is there. */
    @Test fun followed() { FakeWeb(300, ::xhs).use { w ->
        val h = Harness(); val s = ClipStore.get(app); val raw = "http://xhslink.com/o/52juVN711J"; copy(raw); h.sync(); assertEquals(raw, h.offer()); assertEquals(raw, system()); val id = list(s).single().id; s.pin(id, true)
        until("the answer") { system() == note }; h.sync(); assertEquals("an offer is short", note.take(120), h.offer()); val c = list(s).single(); assertEquals(id, c.id); assertEquals(note, c.text); assertTrue(c.pinned); h.stripTap(h.stage.strip.width / 2f); h.sync(); h.sync(); assertEquals(note, h.text)
        // Known by now.
        val n = w.asked.size; copy(raw); h.sync(); assertEquals(note, system()); assertEquals(n, w.asked.size); assertEquals(1, list(s).size)
        // After a restart it is not, and the older entry goes into the new one.
        (Links::class.java.getDeclaredField("known").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear(); copy(raw); h.sync(); assertEquals(2, list(s).size); until("one again") { list(s).size == 1 }; assertEquals(note, list(s).single().text); assertTrue(list(s).single().pinned)
        // Something else was copied before the answer came.
        (Links::class.java.getDeclaredField("known").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear(); val m = w.asked.size; copy(raw); h.sync(); copy("别的"); h.sync(); until("the answer") { w.asked.size >= m + 2 && list(s).none { it.text == raw } }; assertEquals("别的", system()); assertEquals("别的", h.offer()); h.close()
    } }
    /** A web page pastes what the system's clipboard says, so that has to be the cleaned text too, also when it was only known later. */
    @Test fun pastedByWebPages() { FakeWeb(100, ::xhs).use {
        val h = Harness(); fun web() = android.widget.EditText(app).apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        fun dated(t: String) = ClipData.newPlainText("a", t).also { c -> android.content.ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(c.description, ClipStore.now()) }
        h.focus(web()); cm.setPrimaryClip(dated("一\nhttps://x.com/a/status/1?s=1")); h.sync(); h.service.paste(list(ClipStore.get(app))[0], false); h.sync(); h.sync(); assertEquals("一\nhttps://fixupx.com/a/status/1", h.text)
        h.focus(web()); cm.setPrimaryClip(dated("二\nhttp://xhslink.com/o/52juVN711J")); h.sync(); until("the answer") { list(ClipStore.get(app))[0].text.endsWith(note) }; h.service.paste(list(ClipStore.get(app))[0], false); h.sync(); h.sync(); assertEquals("二\n$note", h.text); h.close()
    } }
    /** What was saved before there was a column for the original. */
    @Test fun olderHistory() { val f = app.getDatabasePath("clips.db"); f.parentFile!!.mkdirs(); android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(f, null).use { d -> d.execSQL("CREATE TABLE clip(id INTEGER PRIMARY KEY, text TEXT NOT NULL, html TEXT, file TEXT, mime TEXT, time INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, w INTEGER NOT NULL DEFAULT 0, h INTEGER NOT NULL DEFAULT 0, hash TEXT NOT NULL UNIQUE)"); d.execSQL("INSERT INTO clip(text,time,hash) VALUES('以前的',5,'x')"); d.version = 1 }
        val c = list(ClipStore.get(app)).single(); assertEquals("以前的", c.text); assertEquals(null, c.raw) }
}
