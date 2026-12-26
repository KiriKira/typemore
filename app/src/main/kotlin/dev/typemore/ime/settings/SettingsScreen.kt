package dev.typemore.ime.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.clip.Shots
import dev.typemore.ime.engine.Books
import dev.typemore.ime.ime.Diary
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.llm.Langs
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.llm.Providers
import dev.typemore.ime.llm.Prompt
import dev.typemore.ime.sensor.HandDetector
import dev.typemore.ime.sensor.HandLogic
import dev.typemore.ime.ui.Girls
import dev.typemore.ime.ui.Icons
import dev.typemore.ime.ui.Theme
import dev.typemore.ime.ui.dp
import org.json.JSONObject

class SettingsScreen : Activity() {
    private val name get() = getString(R.string.app_name)
    private val stack = ArrayList<String>(); lateinit var theme: Theme; private set
     private var editing: Profile? = null; private var exporting: Layout? = null
    override fun onCreate(b: Bundle?) { super.onCreate(b); Prefs.init(this); runCatching { Girls.settle(this) }; dev.typemore.ime.engine.Dicts.prepare(this); theme = Theme(this); Page.bars(this, theme); size = resources.configuration.let { Triple(it.screenWidthDp, it.screenHeightDp, it.densityDpi) }; val s = b?.getStringArrayList("stack")?.filter { it != "profile" && it != "rule" }; if (s.isNullOrEmpty()) { stack += "home"; intent.getStringExtra("section")?.let { stack += it } } else stack += s; show(); if (b == null) asked(intent) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); stack.clear(); stack += "home"; i.getStringExtra("section")?.let { stack += it }; show(); asked(i) }
    /** Straight to a question the keyboard cannot ask itself. */
    private fun asked(i: Intent) { if (i.getStringExtra("ask") == "shots") shots(true) }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putStringArrayList("stack", stack) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) menu() }
    override fun onResume() { super.onResume(); front = true; Books.watcher = { books() }; books(); if (stack.last() == "layouts" || stack.last() == "clip") show(); ClipStore.get(this).watch(); listen() }
    override fun onPause() { super.onPause(); front = false; Books.watcher = null; listen() }
    /** The page with the flick setting shows how hard the phone was just flicked. */
    private var front = false; private var flicked: ((HandLogic.Side, Float) -> Unit)? = null; private var hands: HandDetector? = null
    private fun listen() { val on = front && Prefs.flickHand && stack.last() == "hands"; if (!on && hands == null) return
        @Suppress("DEPRECATION") val h = hands ?: HandDetector(this, { 0f }, { windowManager.defaultDisplay.rotation }, { s, l -> flicked?.invoke(s, l.force) }, {}).also { hands = it }; h.set(on, on) }
    @Suppress("OVERRIDE_DEPRECATION") override fun onBackPressed() { if (stack.size > base) { if (stack.removeAt(stack.size - 1).startsWith("look")) retheme(); show(false) } else @Suppress("DEPRECATION") super.onBackPressed() }
    private val guard = BackGuard(this) { back() }
    /** With [instead], in place of a page of the same kind: a copy does not lie on top of what it was copied from. */
    fun go(s: String, instead: Boolean = false) { if (titles[s]?.let { pages["home"]?.has(it) } == true) while (stack.size > 1) stack.removeAt(stack.size - 1)
        if (instead && ':' in s && stack.last().substringBefore(':') == s.substringBefore(':')) stack.removeAt(stack.size - 1); stack += s; show(false) }
    @Suppress("DEPRECATION") fun back() = onBackPressed()
    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** Unfolded, or a phone on its side: the first page stays on the left as a menu, and what it leads to opens on the right. */
    private val wide get() = resources.configuration.screenWidthDp >= 600
    /** The page being used. Beside the menu there is always one, also before any was chosen. */
    private val top get() = if (wide && stack.size == 1) FIRST else stack.last()
    /** Colours are picked beside a large picture of the keyboard, which needs all of the screen. */
    private val paned get() = wide && !top.startsWith("look:")
    /** How many pages there are when there is nothing to go back to. */
    private val base get() = if (paned) 2 else 1
    private val menuWidth get() = (resources.configuration.screenWidthDp * .38f).toInt().coerceIn(260, 360)
    /** Of the page, in dp. */
    val pageWidth get() = resources.configuration.screenWidthDp - if (paned) menuWidth else 0

    private val scroll = HashMap<String, Int>(); private var page: Page? = null
    /** Everything on the screen by name, and the view that holds the two of them. */
    private var pages = emptyMap<String, Page>(); private var frame: LinearLayout? = null

    private fun build(n: String): Page {
        val title = if (n.startsWith("look:")) dev.typemore.ime.ui.Looks.byId(n.substring(5))?.name ?: "配色" else titles[n] ?: name
        val p = Page(this, theme, title, if (n != "home" && stack.size > base) ({ back() }) else null)
        when (n) { "home" -> home(p); "input" -> input(p); "feel" -> feel(p); "girl" -> girl(p); "hands" -> hands(p); "adjust" -> adjust(p); "pad" -> pad(p); "clip" -> clip(p); "words" -> words(p); "translate" -> translate(p); "profile" -> profile(p); "layouts" -> layouts(p); "debug" -> debug(p); "about" -> about(p); "licenses" -> licenses(p); "looks" -> colours.list(p); "links" -> links.main(p); "rules" -> links.rules(p); "rule" -> links.edit(p); else -> if (n.startsWith("look:")) colours.edit(p, n.substring(5)) else home(p) }
        pages[n]?.let { p.resume(it) }; p.scroll = scroll[n] ?: 0; return p
    }
    /** With [menu] false, a menu that is there already stays as it is. */
    fun show(menu: Boolean = true) {
        for ((k, p) in pages) scroll[k] = p.scroll; val n = top; if (n != "profile") editing = null; guard.on = stack.size > base
        val p = build(n); page = p
        if (!paned) { pages = mapOf(n to p); frame = null; setContentView(p.root) }
        else {
            p.root.accessibilityPaneTitle = titles[n]; val f = if (menu) null else frame; val m = if (f == null) build("home") else pages.getValue("home"); m.mark(titles[stack.getOrNull(1) ?: FIRST]); pages = mapOf("home" to m, n to p)
            if (f != null) { f.removeViewAt(1); f.addView(p.root, LinearLayout.LayoutParams(0, -1, 1f)) }
            else frame = LinearLayout(this).apply { setBackgroundColor(theme.bg); addView(m.root, LinearLayout.LayoutParams(dp(menuWidth), -1)); addView(p.root, LinearLayout.LayoutParams(0, -1, 1f)); Page.inset(this, true); setContentView(this) }
        }
        listen(); window.decorView.requestApplyInsets()
    }
    /** Something the first page tells about may have changed. */
    private fun menu() { val f = frame; if (f == null) { if (top == "home") show(); return }
        scroll["home"] = pages.getValue("home").scroll; val m = build("home"); m.mark(titles[stack.getOrNull(1) ?: FIRST]); pages = pages + ("home" to m); f.removeViewAt(0); f.addView(m.root, 0, LinearLayout.LayoutParams(dp(menuWidth), -1)) }
    /** Folding and unfolding end up here, and so does every other change of size. */
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); val s = Triple(c.screenWidthDp, c.screenHeightDp, c.densityDpi); if (s == size) return; if (s.third != size.third) Icons.clear(); size = s; show() }
    private lateinit var size: Triple<Int, Int, Int>

    fun retheme() { theme = Theme(this); Page.bars(this, theme) }
    private val colours = LookPages(this); private val links = LinkPages(this)
    private fun home(p: Page) {
        val m = getSystemService(InputMethodManager::class.java); val on = m.enabledInputMethodList.any { it.packageName == packageName }; val picked = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true
        if (!on) { p.note("第一步：在系统里启用“$name”。系统会提示“可能收集输入内容”，这是对所有第三方输入法的统一提示。本应用只有两处会联网：翻译，只连接你配置的服务商；展开复制的短链接，只访问短链接自己的网站，可以在剪贴板设置里关闭。"); p.button("启用$name") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) } }
        else if (!picked) { p.note("最后一步：切换到“$name”。"); p.button("切换输入法") { m.showInputMethodPicker() } }
        else { p.section("试一试"); p.field("在这里打字", "中文 / English / 日本語", "", lines = 2) }
        p.section("设置"); p.row("语言与输入", "输入方案、模糊音、联想、纠错") { go("input") }; p.row("词库", "导入、导出，兼容搜狗、百度、Rime、Gboard 等格式") { go("words") }; p.row("外观与手感", "配色、深浅、滑行输入、震动、高度") { go("feel") }; p.row("折叠屏与单手", "分体、单手、甩动换边、走路防抖") { go("hands") }; p.row("剪贴板", "链接净化、截图、密码、保留时间") { go("clip") }; p.row("翻译", "服务商、优先级、目标语言、语气") { go("translate") }; p.row("看板娘", "桌面图标一起更换", Girls.now.title) { go("girl") }
        p.section("高级"); p.row("自定义布局", "可视化编辑、导入导出") { go("layouts") }; p.row("调试记录", "记下打字和滑动的过程，用来改进识别", if (Prefs.debug) "记录中" else null) { go("debug") }; p.row("关于与许可") { go("about") }
    }

    private fun input(p: Page) {
        p.section("语言"); p.multi("启用的语言", "按语言键依次切换", Lang.names.toList(), Prefs.langs, true) { Prefs.langs = it; show() }
        p.section("中文"); p.choice("输入方案", null, SCHEMES, Prefs.scheme) { Prefs.scheme = it; show() }; p.multi("模糊音", null, FUZZY, Prefs.fuzzy, false) { Prefs.fuzzy = it; show() }
        p.toggle("自动纠正误触", "例如把 nihap 识别成 nihao", Prefs.typos) { Prefs.typos = it }; p.toggle("混输英文", "无需切换键盘即可输入英文单词", Prefs.mixEnglish) { Prefs.mixEnglish = it }
        p.toggle("中英文之间自动加空格", "汉字与英文、数字之间自动插入空格", Prefs.pangu) { Prefs.pangu = it }
        p.choice("直接打出日文", "店名、地名、人名打中文说法或罗马字都行：tangjihede、donki → ドンキ，qianye、chiba → 千葉。一般的词打罗马字：kawaii → 可愛い", listOf("关闭", "单独打时日文在前", "整句里也优先用日文"), Prefs.japanese) { Prefs.japanese = it; show() }
        p.section("日本語"); p.choice("输入方式", null, listOf("罗马字（与拼音、英文同布局）", "五十音滑键"), if (Prefs.jaRomaji) 0 else 1) { Prefs.jaRomaji = it == 0; show() }
        p.section("English"); p.toggle("空格自动更正", "退格一次可撤回更正", Prefs.autocorrect) { Prefs.autocorrect = it }; p.toggle("句首自动大写", null, Prefs.autocap) { Prefs.autocap = it }
        p.section("通用"); p.toggle("联想下一个词", null, Prefs.predict) { Prefs.predict = it }; p.toggle("候选栏显示表情", null, Prefs.emojiCands) { Prefs.emojiCands = it }; p.toggle("双击空格输入句号", null, Prefs.doubleSpace) { Prefs.doubleSpace = it }; p.toggle("在输入框中显示拼写", "关闭后仅在候选栏显示", Prefs.inlinePreedit) { Prefs.inlinePreedit = it }
        if (Build.VERSION.SDK_INT >= 30) { p.section("自动填充"); p.toggle("显示密码管理器的条目", "在账号和密码框里，候选栏显示 Bitwarden 等密码管理器提供的条目，点一下即可填入", Prefs.fills) { Prefs.fills = it } }
        p.section("个性化"); p.toggle("学习用词习惯", "仅保存在本机，密码框和无痕模式下不学习", Prefs.learn) { Prefs.learn = it }
        p.row("清除学习记录", "包括词汇、词频和触摸习惯") { p.confirm("清除学习记录？", "将删除已学习的词汇、词频和触摸习惯，且无法恢复。", "清除") { TypemoreService.clearLearned(this) { runOnUiThread { toast("已清除") } } } }
    }

    private fun feel(p: Page) {
        p.section("外观"); p.choice("深浅", null, listOf("跟随系统", "浅色", "深色", "纯黑"), Prefs.theme) { Prefs.theme = it; retheme(); show() }; p.row("配色", "换一套，或者自己配", colours.name) { go("looks") }
        p.toggle("按键边框", null, Prefs.keyBorders) { Prefs.keyBorders = it }; p.toggle("显示按键角标", "长按按键可输入的字符", Prefs.hints) { Prefs.hints = it }; p.toggle("数字行", null, Prefs.numberRow) { Prefs.numberRow = it }
        p.section("大小与位置"); p.row("调整键盘", "直接在键盘上拖动：高度、留空、键距、字号，空白处还能多放几个键") { go("adjust") }
        p.section("手感"); p.toggle("滑行输入", "手指滑过字母即可输入，支持中文和英文", Prefs.glide) { Prefs.glide = it }; p.toggle("显示滑行轨迹", null, Prefs.trail) { Prefs.trail = it }; p.toggle("按键气泡", null, Prefs.preview) { Prefs.preview = it }
        p.choice("震动", null, listOf("关闭", "轻", "强"), Prefs.haptic) { Prefs.haptic = it; show() }; p.toggle("按键声音", null, Prefs.sound) { Prefs.sound = it }; p.slider("长按时间", 150, 600, 25, Prefs.longPressMs, { "$it 毫秒" }) { Prefs.longPressMs = it }
    }
    /** Both of them, alive. */
    private fun girl(p: Page) {
        lateinit var c: GirlCards; c = GirlCards(this, theme, Girls.now) { g -> try { Girls.pick(this, g); c.on = g; menu(); toast("已换成${g.title}") } catch (e: Exception) { toast("桌面图标更换失败：${e.message}") } }
        p.section("选一位"); p.list.addView(c, android.widget.LinearLayout.LayoutParams(-1, -2))
        p.note("桌面图标会一起更换，有些桌面要等几秒。如果主屏幕上的图标不见了，从应用列表里重新拖出来即可。系统的输入法列表和应用信息页不支持换图标，始终显示金发文乃。")
    }
    private fun hasInner() = Prefs.foldable || resources.configuration.smallestScreenWidthDp >= 560

    private fun hands(p: Page) {
        p.section("默认键盘形态"); for (x in Posture.entries) if (!x.inner || hasInner()) p.choice(x.title, null, Mode.names.toList(), Prefs.mode(x)) { Prefs.setMode(x, it); show() }
        p.section("分体键盘"); p.toggle("两侧重复中间按键", "G、V 等按键在左右两侧各显示一个", Prefs.dupKeys) { Prefs.dupKeys = it }; p.toggle("拆分空格键", "关闭时空格键横跨中缝", Prefs.splitSpace) { Prefs.splitSpace = it }
        p.choice("工具栏", "粘贴提示、密码条目，还有剪贴板和翻译底部的按钮都跟着它。候选词总是分在两侧", listOf("全部分在两侧", "只有候选词分在两侧"), if (Prefs.splitBar) 0 else 1) { Prefs.splitBar = it == 0; show() }
        if (Prefs.splitBar) { p.toggle("刚复制的内容两侧都显示", "左右各一份，哪只手都能点", Prefs.twinClip) { Prefs.twinClip = it }; p.toggle("密码条目两侧都能选", "系统只允许每个条目显示一份，所以另一侧会有“移到这边”按钮", Prefs.twinFills) { Prefs.twinFills = it } }
        p.row("调整键盘", "中缝、两侧留空、键距，都能直接拖") { go("adjust") }
        p.toggle("光标触摸板（实验性）", "双击左右两半之间的空白处，唤出一块移动光标的触摸板。点四边走一步，滑动后按住会一直走，滑得越远越快，双击中间选中这一句，贴着左右边缘快速双击到这一行的开头和结尾，双击左上角和右下角到全文的开头和结尾。点右上角的 × 或收起键盘就会消失", Prefs.pad) { Prefs.pad = it }; p.row("试用触摸板", "在几段名著里移动光标试试") { go("pad") }
        p.section("单手键盘"); p.row("调整键盘", "宽度、离屏幕边缘的距离，空出来的一侧还能放键") { go("adjust") }
        p.toggle("甩动换边", "向左或向右甩一下，键盘移到对应一侧。甩小臂、只转手腕、整个手平着甩都可以。与手机角度无关，躺着也能用", Prefs.flickHand) { Prefs.flickHand = it; listen() }
        val (bar, line) = p.gauge("甩动力度", "轻轻一甩", "用力甩", Prefs.flickLevel, "拿着手机甩一下试试，条上会标出刚才的力度。") { Prefs.flickLevel = it }
        flicked = { side, force -> val f = (force * 100).toInt().coerceIn(0, 100); bar.mark = f; line.text = "刚才${if (side == HandLogic.Side.LEFT) "向左" else "向右"}甩，" + if (f >= Prefs.flickLevel) "够力度，会换边。" else "力度不够。把滑块拖到标记左边就会换边。" }
        p.section("走路打字"); p.toggle("走路防抖", "检测到走动时放宽触摸判定，减少误触。仅在键盘显示时使用传感器", Prefs.walkAssist) { Prefs.walkAssist = it }
    }

    /** Text that is long enough to find one's way in with the touchpad, and what keeps it from opening there. */
    private fun pad(p: Page) {
        val here = Posture.of(resources.configuration); val split = Prefs.mode(here) == Mode.SPLIT
        if (!Prefs.pad) { p.note("触摸板还没有打开。"); p.button("打开触摸板") { Prefs.pad = true; show(false) } }
        if (!split) { p.note("触摸板在左右两半键盘之间，${here.title}现在用的是${Mode.names[Prefs.mode(here)]}。"); p.button("${here.title}改用${Mode.names[Mode.SPLIT]}") { Prefs.setMode(here, Mode.SPLIT); show(false) } }
        p.section("试一试"); p.note("在下面的文字里点一下，再双击键盘中间的空白处。可以随便改，不会保存。")
        lateinit var e: EditText; p.row("换几篇", "每次随机显示四篇") { val was = e.text.toString(); var t = samples(); while (t == was) t = samples(); e.setText(t) }
        e = p.field("名著片段", "", samples(), lines = 2)
    }
    /** Three of the Chinese pieces and one in another language. */
    private fun samples(): String { val (zh, other) = assets.open("sample.txt").bufferedReader().use { it.readText() }.trim().split("\n\n\n").partition { t -> t[0] in '\u4e00'..'\u9fff' && t.none { it in '\u3040'..'\u30ff' } }
        return (zh.shuffled().take(3) + other.random()).joinToString("\n\n\n") }

    private fun adjust(p: Page) {
        p.section("试一试"); val e = p.field("在这里打字", "点一下就会弹出键盘", "", lines = 2)
        p.button("开始调整") { val m = getSystemService(InputMethodManager::class.java); val on = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true
            if (!on) toast("请先切换到$name") else { TypemoreService.adjustNext = true; e.requestFocus(); m.hideSoftInputFromWindow(e.windowToken, 0); e.postDelayed({ m.showSoftInput(e, 0) }, 250) } }
        p.section("怎么调"); p.note("拖边框：改键的高度、底部和两侧留空、分体时的中缝、单手时的宽度。\n拖带圆点的键角：改键与键之间的距离。\n拖字母旁的圆点：改键上字符的大小，角标和图标跟着变。\n把任意键拖到空白处：多放一个。点空白处：放空格、退格、光标、复制粘贴等功能键。\n放好的键可以再拖动、拉大，拖回键盘上就去掉。\n\n每块屏幕、每种键盘形态各记各的；单手靠左和靠右是镜像的同一套。键盘上也能随时进入：工具栏 → 键盘模式 → 调整键盘。")
        p.section("恢复"); p.row("全部恢复默认", "所有屏幕和形态的大小、留空、字号和多放的键") { p.confirm("全部恢复默认？", "调整过的大小、留空、字号和多放的键都会清除，且无法恢复。", "恢复") { dev.typemore.ime.layout.Arranges.clear(); toast("已恢复") } }
    }

    private fun clip(p: Page) {
        p.section("历史"); p.toggle("保存剪贴板历史", "仅保存在本机，重启后保留", Prefs.clip) { Prefs.clip = it }; p.toggle("保存图片", null, Prefs.clipImages) { Prefs.clipImages = it }
        p.toggle("自动收录截图", "截图后可以直接粘贴。需要允许读取照片，只会读取新截的图", Prefs.clipShots && Shots.allowed(this)) { shots(it) }
        p.toggle("复制后提示粘贴", "键盘收起时复制的，几分钟内打开键盘也会提示", Prefs.clipSuggest) { Prefs.clipSuggest = it }
        p.toggle("收录密码", "密码管理器等应用标记为敏感的内容。显示为圆点，可以正常粘贴，不写入存储", Prefs.clipSensitive) { Prefs.clipSensitive = it }
        p.section("链接"); p.row("链接净化", "去掉跟踪参数，展开短链接，按规则改写", if (Prefs.links) "已开启" else "已关闭") { go("links") }
        p.section("保留时间")
        val days = listOf(0, 1, 7, 30, 90, 365); p.choice("文字", "固定的条目永久保留", days.map { if (it == 0) "永久" else "$it 天" }, days.indexOf(Prefs.clipDays).coerceAtLeast(0)) { Prefs.clipDays = days[it]; show() }
        val mins = listOf(5, 10, 30, 60, 1440); p.choice("密码和图片", "到时自动删除。要留下的图片可以先固定", mins.map { if (it < 60) "$it 分钟" else if (it < 1440) "${it / 60} 小时" else "${it / 1440} 天" }, mins.indexOf(Prefs.clipBrief).coerceAtLeast(0)) { Prefs.clipBrief = mins[it]; show() }
        p.row("清空未固定的内容") { p.confirm("清空剪贴板历史？", "固定的条目会保留，其他条目将被删除且无法恢复。", "清空") { ClipStore.get(this).clearUnpinned(); toast("已清空") } }
        p.note("Android 仅允许当前输入法读取剪贴板。将“$name”设为当前输入法后，才会记录历史。")
    }

    private fun shots(on: Boolean) {
        if (!on) { Prefs.clipShots = false; return }; if (Shots.allowed(this)) { granted(); return }; requestPermissions(Shots.ask, 5)
    }
    private fun granted() { Prefs.clip = true; Prefs.clipImages = true; Prefs.clipShots = true; Prefs.shotSec = ClipStore.now() / 1000; ClipStore.get(this).watch(); show(); toast("截图会自动放进剪贴板") }
    override fun onRequestPermissionsResult(req: Int, names: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(req, names, r); if (req != 5 || names.isEmpty()) return
        if (Shots.allowed(this)) { granted(); return }; show(); val part = Shots.partly(this); if (!part && shouldShowRequestPermissionRationale(Shots.permission)) { toast("没有权限，无法收录截图"); return }
        AlertDialog.Builder(this).setTitle("需要照片权限").setMessage(if (part) "只允许部分照片时，看不到新截的图。请在系统设置的“权限 → 照片和视频”里选择“始终允许全部”。" else "请在系统设置的“权限 → 照片和视频”里允许读取，然后回到这里打开开关。").setPositiveButton("去设置") { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }.setNegativeButton("取消", null).show() }

    private var saving: Pair<String, Int>? = null
    private fun words(p: Page) {
        val busy = Books.busy; val all = Books.list(this)
        p.section("导入"); p.row(busy ?: "从文件导入", if (busy != null) "离开这个页面也会继续" else "可以一次选多个文件，导入后马上就能用") { if (Books.busy == null) @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 3) }
        p.note("支持的格式：\n· 搜狗 .scel、QQ .qcel .qpyd、百度 .bdict .bcd，以及各家导出的文本\n· Rime 词典 .dict.yaml 和用户词典 .userdb.txt\n· Gboard 个人词典 .zip，苹果文本替换 .plist\n· Google 日文输入法、微软日文输入法、ATOK、SKK 词典\n· 微软拼音 .dat，自定义短语，一行一个词的纯文字\n没有标注拼音的词会自动注音。")
        if (all.isNotEmpty()) p.section("已导入"); for (b in all) p.row(b.title.ifEmpty { b.format }, "${b.format} · ${b.words} 个词") { if (Books.busy == null) AlertDialog.Builder(this).setTitle(b.title.ifEmpty { b.format }).setItems(arrayOf("导出", "删除")) { _, i -> if (i == 0) format(b.id, b.title) else p.confirm("删除「${b.title}」？", "其中你已经用过的词会留在个人词里。", "删除") { Books.delete(this, b) } }.show() }
        p.section("导出"); p.row("导出个人词", "你打过、被记住的词") { if (Books.busy == null) format("", "文乃个人词") }; if (all.isNotEmpty()) p.row("全部导出", "个人词和所有导入的词库合成一个文件") { if (Books.busy == null) format("*", "文乃词库") }
        p.note("换手机时选“文乃输入法”格式，会连同使用次数一起保留。其他格式供别的输入法导入。词库只保存在本机，不会上传。")
    }
    private fun format(from: String, title: String) { val f = Books.formats; val order = listOf(Books.OWN) + f.indices.filter { it != Books.OWN }
        AlertDialog.Builder(this).setTitle("导出为哪种格式").setItems(order.map { f[it].title + if (f[it].zh && f[it].ja) "" else if (f[it].zh) " · 仅中文" else " · 仅日文" }.toTypedArray()) { _, i -> val x = f[order[i]]; saving = from to order[i]
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(x.mime).putExtra(Intent.EXTRA_TITLE, "${title.replace(Regex("[/\\\\:*?\"<>|]"), " ")}.${x.ext}"), 4) }.show() }
    /** A job began or ended, maybe while this was in the background. */
    private fun books() { if (stack.last() == "words") show(); val (t, m) = Books.news ?: return; Books.read(); AlertDialog.Builder(this).setTitle(t).setMessage(m).setPositiveButton("好", null).show() }

    private fun translate(p: Page) {
        p.section("服务商"); val all = Profiles.all()
        for ((i, x) in all.withIndex()) { val bad = Llm.trouble(x)
            p.entry(if (all.size > 1) i + 1 else 0, x.name, if (!x.ready) (if (x.model.isBlank()) "未选择模型" else "未填写 API 密钥") else bad ?: x.model, bad != null || !x.ready, x.on, x.ready, if (i == 0) null else ({ Profiles.store(all.toMutableList().also { it.removeAt(i); it.add(i - 1, x) }); show() }), { on -> x.on = on; Profiles.store(all) }) { editing = x.copy(); go("profile") } }
        p.row("添加服务商", "DeepSeek、通义千问、GLM、Kimi、豆包、Claude、OpenAI、Gemini 等") { AlertDialog.Builder(this).setTitle("选择服务商").setItems(Providers.all.map { it.name }.toTypedArray()) { _, i -> val s = Providers.all[i]; editing = Profile(System.currentTimeMillis(), s.name.substringBefore("（"), s.anthropic, s.url, s.model, "", ""); go("profile") }.show() }
        p.note(if (all.isEmpty()) "翻译需要使用你自己的 API 密钥。可以添加多个服务商并调整优先级。" else "按顺序使用已启用的服务商。模型下架、额度用完或无法连接时，自动切换到下一个并提示。未启用的服务商不会收到任何内容。")
        p.section("输入实时翻译")
        p.row("目标语言", "键盘上方显示原文，输入框内为译文，随输入自动更新", Prefs.trTarget) { pick("目标语言", Prefs.trTarget) { Prefs.trTarget = it; show() } }
        p.slider("停止输入后开始翻译", 150, 1500, 50, Prefs.trDelay, { "$it 毫秒" }) { Prefs.trDelay = it }
        p.section("剪贴板翻译")
        p.row("目标语言", "在键盘的剪贴板中长按条目，选择“翻译”。已经是这种语言的，译成上面的目标语言", Prefs.trMine) { pick("目标语言", Prefs.trMine) { Prefs.trMine = it; show() } }
        p.toggle("复制后自动翻译", "键盘显示时，复制文字后直接显示译文", Prefs.trAutoClip) { Prefs.trAutoClip = it }
        p.section("翻译偏好"); val e = p.field("附加要求", "例如：使用口语，保留英文术语", Prefs.trStyle, lines = 3); e.watch { Prefs.trStyle = it.trim() }
        p.note("在其他应用中选中文字后，也可以从菜单中选择“${getString(R.string.translate_action)}”。")
    }
    private fun pick(title: String, now: String, set: (String) -> Unit) { val l = Langs.ALL; AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(l.toTypedArray(), l.indexOf(now)) { d, i -> d.dismiss(); set(l[i]) }.setNeutralButton("其他语言…") { _, _ -> val e = EditText(this).apply { setText(now) }; AlertDialog.Builder(this).setTitle("输入语言名称").setView(e).setPositiveButton("确定") { _, _ -> e.text.toString().trim().take(40).takeIf { it.isNotEmpty() }?.let(set) }.show() }.show() }

    private fun profile(p: Page) {
        val x = editing ?: run { back(); return }
        val known = Providers.of(x.url); lateinit var url: EditText; lateinit var name: EditText
        fun address() { url = p.field("地址", "https://…", x.url, uri = true) }
        p.section(if (known != null) x.name else if (x.anthropic) "Anthropic 兼容接口" else "OpenAI 兼容接口"); if (known == null) address()
        val key = p.field("API 密钥", if (known != null) "粘贴密钥" else "本地模型可留空", x.key, secret = true)
        if (known != null) p.row("获取 API 密钥", Uri.parse(known.console).host) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(known.console))) }
        val model = p.field("模型", "模型名称", x.model); var ids = emptyList<String>(); var asked = ""; var choose: () -> Unit = {}
        val status = p.row("选择模型", "填写密钥后自动获取可用模型") { choose() }.findViewWithTag<android.widget.TextView>("sub")
        p.section("高级"); name = p.field("名称", "", x.name); if (known != null) address(); val extra = p.field("附加请求参数（可选）", "JSON，例如 {\"temperature\": 0.3}", x.extra)
        // The key goes only to the address shown, and never to one that is still being typed.
        fun refresh(open: Boolean = false) {
            val u = url.text.toString().trim(); val k = key.text.toString().trim(); val host = Uri.parse(u).host; if (host.isNullOrEmpty() || known != null && k.length < 8) { if (open) toast(if (host.isNullOrEmpty()) "请先填写地址" else "请先填写 API 密钥"); return }
            val q = "$u|$k"; if (!open && q == asked) return; asked = q; status.text = "正在获取模型列表…"
            Llm.models(Profile(0, "", x.anthropic, u, "", k, "")) { l, e -> runOnUiThread { if (isDestroyed || asked != q || page !== p) return@runOnUiThread
                val now = model.text.toString().trim()
                if (l == null) { status.text = if (now.isEmpty() || e?.contains("密钥") == true) e ?: "获取失败" else "无法获取模型列表，仍可使用当前模型（${e ?: "获取失败"}）"; return@runOnUiThread }
                ids = l
                status.text = when { now.isEmpty() -> "共 ${l.size} 个可用模型，请选择"; now !in l -> "$now 不在可用模型中，可能已下架"; else -> "共 ${l.size} 个可用模型" }
                if (open) choose() } }
        }
        choose = { if (ids.isEmpty()) refresh(true) else p.search("选择模型", ids) { model.setText(it); status.text = "共 ${ids.size} 个可用模型" } }
        // Built again after folding, the address may be half typed.
        val later = Runnable { if (page === p && !(url.hasFocus() && url.text.toString() != x.url)) refresh() }; key.watch { key.removeCallbacks(later); key.postDelayed(later, 600) }; url.setOnFocusChangeListener { _, f -> if (!f && page === p) refresh() }
        // A new local entry still shows the example address, which is not theirs to contact.
        if (x.key.isNotEmpty() || x.model.isNotEmpty()) key.post(later)
        fun read(): Profile? { x.name = name.text.toString().trim().ifEmpty { "接口" }; x.url = url.text.toString().trim(); x.key = key.text.toString().trim(); x.model = model.text.toString().trim(); x.extra = extra.text.toString().trim()
            val u = Uri.parse(x.url); if (u.scheme !in listOf("http", "https") || u.host.isNullOrEmpty()) { toast("地址要以 http:// 或 https:// 开头"); return null }; if (x.extra.isNotEmpty() && runCatching { JSONObject(x.extra) }.isFailure) { toast("附加参数不是有效的 JSON"); return null }; return x }
        p.row("测试", "翻译一句示例，并显示耗时") { val r = read() ?: return@row; if (!r.ready) { toast("请先填写密钥、地址和模型"); return@row }; val t0 = System.currentTimeMillis(); var first = 0L; val d = AlertDialog.Builder(this).setTitle("测试").setMessage("正在请求…").setPositiveButton("好", null).show()
            val call = Llm.start(r.copy(), Prompt.system("日本語", null, false), Prompt.user("今天天气真好，要不要一起去秋叶原？"), object : Llm.Listener { override fun onText(soFar: String) { if (first == 0L) first = System.currentTimeMillis() - t0; runOnUiThread { d.setMessage(soFar) } }; override fun onDone(text: String) { val all = System.currentTimeMillis() - t0; runOnUiThread { d.setMessage("$text\n\n首字 ${if (first == 0L) all else first} 毫秒，完成 $all 毫秒") } }; override fun onError(message: String) { runOnUiThread { d.setMessage(message) } } }); d.setOnDismissListener { call.cancel() } }
        if (x.url.startsWith("http://")) p.note("http:// 连接未加密，建议仅在局域网内使用。")
        if (x.anthropic) p.note("默认模型 claude-opus-5-6 翻译质量更好，claude-haiku-5-5 响应更快，适合实时翻译。Opus 5.6 要求账号允许 30 天数据保留。")
        p.note("密钥经系统密钥库加密后保存在本机，不会备份，仅发送至上方填写的地址。")
        p.button("保存") { val r = read() ?: return@button; val a = Profiles.all(); val i = a.indexOfFirst { it.id == r.id }; val n = if (i < 0) a + r else a.toMutableList().also { it[i] = r }; val ok = Profiles.store(n); toast(if (ok) "已保存" else "系统密钥库不可用，密钥未保存，重启后需重新填写"); back() }
        if (Profiles.all().any { it.id == x.id }) p.button("删除", false) { p.confirm("删除「${x.name}」？", "已保存的密钥将一并删除。", "删除") { Profiles.store(Profiles.all().filter { it.id != x.id }); back() } }
    }

    private fun layouts(p: Page) {
        for (l in 0..2) { p.section(Lang.names[l]); for (inner in if (hasInner()) listOf(false, true) else listOf(false)) { val opts = listOf<Layout?>(null) + Layouts.builtin + Layouts.custom(this); val now = opts.indexOfFirst { it?.id == Prefs.layoutId(l, inner) }.coerceAtLeast(0); p.choice(if (inner) "内屏" else "外屏 / 手机", null, opts.map { it?.name ?: "默认" }, now) { Prefs.setLayoutId(l, inner, opts[it]?.id); show() } } }
        p.section("我的布局"); val mine = Layouts.custom(this); for (x in mine) p.row(x.name, "${x.rows.size} 行 · ${x.rows.sumOf { it.keys.size }} 个键") { AlertDialog.Builder(this).setTitle(x.name).setItems(arrayOf("编辑", "导出", "删除")) { _, i -> when (i) { 0 -> edit(x.id); 1 -> { exporting = x; @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "${x.name}.json"), 2) }; else -> p.confirm("删除「${x.name}」？", "使用该布局的语言将恢复为默认布局。", "删除") { Layouts.delete(this, x.id); show() } } }.show() }
        p.row("新建布局", "以内置布局为基础进行修改") { val b = Layouts.builtin; AlertDialog.Builder(this).setTitle("以哪个布局为基础").setItems(b.map { it.name }.toTypedArray()) { _, i -> val n = Layout("c" + System.currentTimeMillis(), "我的" + b[i].name, b[i].kind, b[i].rows, b[i].units, true); Layouts.save(this, n); edit(n.id) }.show() }
        p.row("从文件导入") { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) }
        p.note("内屏和外屏可以使用不同的布局。左右分体时，标记为“两侧重复”的按键会在左右各显示一次。")
    }
    private fun edit(id: String) = startActivity(Intent(this, LayoutEditorActivity::class.java).putExtra("id", id))
    /** Every way of opening another app ends up here; some devices lack the one asked for. */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION") override fun startActivityForResult(i: Intent, req: Int, o: Bundle?) { try { super.startActivityForResult(i, req, o) } catch (_: android.content.ActivityNotFoundException) { toast(if (i.action == Settings.ACTION_INPUT_METHOD_SETTINGS) "请在系统设置中启用“$name”" else "未找到可执行此操作的应用") } }
    @Suppress("OVERRIDE_DEPRECATION") override fun onActivityResult(req: Int, res: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(req, res, d); if (res != RESULT_OK) return
        if (req == 3) { val many = d?.clipData; val l = if (many != null) List(many.itemCount) { many.getItemAt(it).uri }.filterNotNull() else listOfNotNull(d?.data); if (l.isNotEmpty()) Books.import(this, l); return }
        val u = d?.data ?: return; if (req == 5 || req == 6) { colours.file(req, u); return }; if (req == 7) { Diary.export(this, u) { e -> runOnUiThread { toast(if (e == null) "已导出" else "失败：$e") } }; return }; if (req == 4) { val (from, f) = saving ?: return; Books.export(this, from, f, u); return }
        try { if (req == 1) { val t = contentResolver.openInputStream(u)!!.use { val b = it.readNBytesCompat(1 shl 20); String(b) }; val l = Layouts.import(this, t); toast("已导入「${l.name}」"); show() } else if (req == 2) { val x = exporting ?: return; contentResolver.openOutputStream(u, "wt")!!.use { it.write(x.toJson().toString(2).toByteArray()) }; toast("已导出") } } catch (e: Exception) { toast("失败：${e.message ?: "文件无法读取"}") } }
    fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (o.size() <= max) { val n = read(b); if (n < 0) return o.toByteArray(); o.write(b, 0, n) }; throw java.io.IOException("文件太大") }

    private fun debug(p: Page) {
        Diary.init(this); p.section("记录"); p.toggle("保存输入记录", "关闭后，已经记下的会留着，直到清空", Prefs.debug) { Prefs.debug = it; menu() }
        p.section("文件"); val size = p.row("导出", "正在读取…") { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "typemore-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.ROOT).format(java.util.Date())}.jsonl"), 7) }
        Diary.look { n, since -> runOnUiThread { size.isEnabled = n > 0; size.findViewWithTag<android.widget.TextView>("sub").text = if (n == 0L) "还没有记录" else "${android.text.format.Formatter.formatShortFileSize(this, n)}，从 ${java.text.SimpleDateFormat("M 月 d 日 HH:mm", java.util.Locale.ROOT).format(java.util.Date(since))} 起" } }
        p.row("清空") { p.confirm("清空调试记录？", "已经记下的内容将被删除，且无法恢复。", "清空") { Diary.clear { runOnUiThread { toast("已清空"); if (stack.last() == "debug") show() } } } }
        p.note("会记下：打的字母和触摸的位置，滑动的轨迹，前 10 个候选词，最后输入了什么，光标前的几个汉字和正在改的英文单词，以及是哪个应用。\n\n不会记下：密码框、数字框、终端、无痕模式，以及应用要求不学习的输入框。粘贴的内容只记字数；从剪贴板粘贴密码后，那个输入框不再记录。\n\n记录只存在本机，不会上传，最多约 8 MB，满了就丢掉最早的。")
        p.note("导出的文件里有你打过的字。只发给信得过的人，不要贴到公开的 Issue 里。")
    }

    private fun about(p: Page) { p.section(if (name == "Typemore") name else "$name · Typemore"); val v = packageManager.getPackageInfo(packageName, 0).versionName; p.row("版本", null, v) {}; p.row("源代码", "github.com/KiriKira/typemore") { try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/KiriKira/typemore"))) } catch (_: android.content.ActivityNotFoundException) { toast("未找到可打开网页的应用") } }
        p.section("词库与数据"); p.note(assets.open("NOTICE.txt").bufferedReader().use { it.readText() }); p.row("许可证全文", "GPL-3.0 与各数据、组件的许可证") { go("licenses") } }
    private fun licenses(p: Page) { for (s in assets.open("LICENSES.txt").bufferedReader().use { it.readText() }.split("=".repeat(60) + "\n").filter { it.isNotBlank() }) p.note(s.trim()) }

    companion object {
        private const val FIRST = "input"
        private val titles = mapOf("input" to "语言与输入", "feel" to "外观与手感", "girl" to "看板娘", "hands" to "折叠屏与单手", "adjust" to "调整键盘", "pad" to "试用触摸板", "clip" to "剪贴板", "words" to "词库", "translate" to "翻译", "profile" to "翻译服务商", "layouts" to "自定义布局", "debug" to "调试记录", "about" to "关于与许可", "licenses" to "许可证全文", "looks" to "配色", "links" to "链接净化", "rules" to "管理规则", "rule" to "链接规则")
        private val SCHEMES = listOf("全拼", "小鹤双拼", "自然码双拼", "微软双拼", "搜狗双拼", "九宫格"); private val FUZZY = listOf("zh = z", "ch = c", "sh = s", "n = l", "f = h", "r = l", "ang = an", "eng = en", "ing = in")
    }
}
