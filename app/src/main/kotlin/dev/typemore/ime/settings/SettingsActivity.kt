package dev.typemore.ime.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import dev.typemore.ime.Lang
import dev.typemore.ime.Mode
import dev.typemore.ime.Posture
import dev.typemore.ime.Prefs
import dev.typemore.ime.R
import dev.typemore.ime.settings.Page.Companion.watch
import dev.typemore.ime.clip.ClipStore
import dev.typemore.ime.ime.TypemoreService
import dev.typemore.ime.layout.Layout
import dev.typemore.ime.layout.Layouts
import dev.typemore.ime.llm.Llm
import dev.typemore.ime.llm.Profile
import dev.typemore.ime.llm.Profiles
import dev.typemore.ime.llm.Providers
import dev.typemore.ime.llm.Prompt
import dev.typemore.ime.ui.Theme
import org.json.JSONObject

class SettingsActivity : Activity() {
    private val name get() = getString(R.string.app_name)
    private val stack = ArrayList<String>(); private lateinit var theme: Theme; private var editing: Profile? = null; private var exporting: Layout? = null
    override fun onCreate(b: Bundle?) { super.onCreate(b); Prefs.init(this); theme = Theme(this); Page.bars(this, theme); val s = b?.getStringArrayList("stack")?.filter { it != "profile" }; if (s.isNullOrEmpty()) { stack += "home"; intent.getStringExtra("section")?.let { stack += it } } else stack += s; show() }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); stack.clear(); stack += "home"; i.getStringExtra("section")?.let { stack += it }; show() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putStringArrayList("stack", stack) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has && stack.last() == "home") show() }
    override fun onResume() { super.onResume(); if (stack.last() == "layouts") show() }
    @Suppress("OVERRIDE_DEPRECATION") override fun onBackPressed() { if (stack.size > 1) { stack.removeAt(stack.size - 1); show() } else @Suppress("DEPRECATION") super.onBackPressed() }
    private fun go(s: String) { stack += s; show() }
    @Suppress("DEPRECATION") private fun back() = onBackPressed()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private var scroll = HashMap<String, Int>(); private var shown = ""; private var page: Page? = null

    private fun show() {
        (page?.list?.parent as? android.view.View)?.let { scroll[shown] = it.scrollY }; val n = stack.last(); if (n != "profile") editing = null
        val p = Page(this, theme, titles[n] ?: name, if (stack.size > 1) ({ back() }) else null)
        when (n) { "home" -> home(p); "input" -> input(p); "feel" -> feel(p); "hands" -> hands(p); "clip" -> clip(p); "translate" -> translate(p); "profile" -> profile(p); "layouts" -> layouts(p); "about" -> about(p); "licenses" -> licenses(p); else -> home(p) }
        setContentView(p.root); page = p; shown = n; val y = scroll[n] ?: 0; if (y > 0) (p.list.parent as android.view.View).let { it.post { it.scrollY = y } }; @Suppress("DEPRECATION") p.root.requestApplyInsets()
    }

    private fun home(p: Page) {
        val m = getSystemService(InputMethodManager::class.java); val on = m.enabledInputMethodList.any { it.packageName == packageName }; val picked = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true
        if (!on) { p.note("第一步：在系统里启用“$name”。系统会提示“可能收集输入内容”，这是对所有第三方输入法的统一提示。本应用只有翻译功能会联网，而且只连你自己填的接口。"); p.button("启用$name") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) } }
        else if (!picked) { p.note("最后一步：切换到“$name”。"); p.button("切换输入法") { m.showInputMethodPicker() } }
        else { p.section("试一试"); p.field("在这里打字", "中文 / English / 日本語", "", lines = 2) }
        p.section("设置"); p.row("语言与输入", "输入方案、模糊音、联想、纠错") { go("input") }; p.row("外观与手感", "主题、滑行输入、震动、高度") { go("feel") }; p.row("折叠屏与单手", "分体、单手、甩动换边、走路防抖") { go("hands") }; p.row("剪贴板", "图片、富文本、保留时间") { go("clip") }; p.row("翻译", "服务商、优先级、目标语言、语气") { go("translate") }
        p.section("高级"); p.row("自定义布局", "可视化编辑、导入导出") { go("layouts") }; p.row("关于与许可") { go("about") }
    }

    private fun input(p: Page) {
        p.section("语言"); p.multi("启用的语言", "语言键按这个顺序切换", Lang.names.toList(), Prefs.langs, true) { Prefs.langs = it; show() }
        p.section("中文"); p.choice("输入方案", null, SCHEMES, Prefs.scheme) { Prefs.scheme = it; show() }; p.multi("模糊音", null, FUZZY, Prefs.fuzzy, false) { Prefs.fuzzy = it; show() }
        p.toggle("自动纠正误触", "例如把 nihap 识别成 nihao", Prefs.typos) { Prefs.typos = it }; p.toggle("混输英文", "不切换键盘也能打英文单词", Prefs.mixEnglish) { Prefs.mixEnglish = it }
        p.section("日本語"); p.choice("输入方式", null, listOf("五十音滑键", "罗马字"), if (Prefs.jaRomaji) 1 else 0) { Prefs.jaRomaji = it == 1; show() }
        p.section("English"); p.toggle("空格自动更正", "退格一次可撤回更正", Prefs.autocorrect) { Prefs.autocorrect = it }; p.toggle("句首自动大写", null, Prefs.autocap) { Prefs.autocap = it }
        p.section("通用"); p.toggle("联想下一个词", null, Prefs.predict) { Prefs.predict = it }; p.toggle("候选里显示表情", null, Prefs.emojiCands) { Prefs.emojiCands = it }; p.toggle("双击空格输入句号", null, Prefs.doubleSpace) { Prefs.doubleSpace = it }; p.toggle("在输入框里显示拼写", "关闭后只在候选栏显示", Prefs.inlinePreedit) { Prefs.inlinePreedit = it }
        p.section("记忆"); p.toggle("学习我的用词", "只存在本机。密码框和无痕模式下不会学习", Prefs.learn) { Prefs.learn = it }
        p.row("清除学习记录", "忘记学到的词和触摸习惯") { p.confirm("清除学习记录？", "学到的新词、词频和触摸习惯都会删除，不能恢复。", "清除") { TypemoreService.clearLearned(this) { runOnUiThread { toast("已清除") } } } }
    }

    private fun feel(p: Page) {
        p.section("外观"); p.choice("主题", null, listOf("跟随系统", "浅色", "深色", "纯黑"), Prefs.theme) { Prefs.theme = it; theme = Theme(this); Page.bars(this, theme); show() }; if (android.os.Build.VERSION.SDK_INT >= 31) p.toggle("使用壁纸配色", null, Prefs.dynamicColor) { Prefs.dynamicColor = it; theme = Theme(this); Page.bars(this, theme); show() }
        p.toggle("按键边框", null, Prefs.keyBorders) { Prefs.keyBorders = it }; p.toggle("显示按键角标", "长按能输入的字符", Prefs.hints) { Prefs.hints = it }; p.toggle("数字行", null, Prefs.numberRow) { Prefs.numberRow = it }
        p.section("键盘高度"); for (x in Posture.entries) if (!x.inner || hasInner()) p.slider(x.title, 70, 150, 5, Prefs.height(x), { "$it%" }) { Prefs.setHeight(x, it) }
        p.section("手感"); p.toggle("滑行输入", "手指不抬起，划过字母输入（中文、英文）", Prefs.glide) { Prefs.glide = it }; p.toggle("显示滑行轨迹", null, Prefs.trail) { Prefs.trail = it }; p.toggle("按键气泡", null, Prefs.preview) { Prefs.preview = it }
        p.choice("震动", null, listOf("关闭", "轻", "强"), Prefs.haptic) { Prefs.haptic = it; show() }; p.toggle("按键声音", null, Prefs.sound) { Prefs.sound = it }; p.slider("长按时间", 150, 600, 25, Prefs.longPressMs, { "$it 毫秒" }) { Prefs.longPressMs = it }
    }
    private fun hasInner() = Prefs.foldable || resources.configuration.smallestScreenWidthDp >= 560

    private fun hands(p: Page) {
        p.section("每种屏幕的默认形态"); for (x in Posture.entries) if (!x.inner || hasInner()) p.choice(x.title, null, Mode.names.toList(), Prefs.mode(x)) { Prefs.setMode(x, it); show() }
        p.section("分体键盘"); p.toggle("左右两边都有中间的键", "G、V 等键在两半各有一个", Prefs.dupKeys) { Prefs.dupKeys = it }; p.toggle("空格也分成两个", "关闭时空格横跨中缝", Prefs.splitSpace) { Prefs.splitSpace = it }; p.slider("中缝宽度", 8, 50, 2, Prefs.splitGap, { "$it%" }) { Prefs.splitGap = it }
        p.section("单手键盘"); p.slider("键盘宽度", 65, 95, 1, Prefs.oneHandWidth(Posture.OUTER_PORT), { "$it%" }) { for (x in Posture.entries) Prefs.setOneHandWidth(x, it) }
        p.toggle("甩动换边", "往右一甩，键盘就被甩到右边；往左同理。只认快甩急停，与手机角度无关，躺着也能用。打字过程中不会移动", Prefs.flickHand) { Prefs.flickHand = it }; p.slider("甩动力度", 0, 2, 1, Prefs.flickForce, { listOf("轻", "中", "重")[it.coerceIn(0, 2)] }) { Prefs.flickForce = it }
        p.section("走路打字"); p.toggle("走路防抖", "检测到走动时放宽触摸判定，减少误触。传感器只在键盘显示时工作", Prefs.walkAssist) { Prefs.walkAssist = it }
    }

    private fun clip(p: Page) {
        p.section("历史"); p.toggle("保存剪贴板历史", "只存在本机，重启后仍在", Prefs.clip) { Prefs.clip = it }; p.toggle("保存图片", null, Prefs.clipImages) { Prefs.clipImages = it }; p.toggle("复制后显示快捷粘贴", null, Prefs.clipSuggest) { Prefs.clipSuggest = it }
        val days = listOf(0, 1, 7, 30, 90, 365); p.choice("保留时间", "固定的条目永久保留", days.map { if (it == 0) "永久" else "$it 天" }, days.indexOf(Prefs.clipDays).coerceAtLeast(0)) { Prefs.clipDays = days[it]; show() }
        p.toggle("也保存敏感内容", "密码管理器等标记为敏感的内容，默认跳过", Prefs.clipSensitive) { Prefs.clipSensitive = it }
        p.row("清空未固定的内容") { p.confirm("清空剪贴板历史？", "固定的条目会保留，其他条目不能恢复。", "清空") { ClipStore.get(this).clearUnpinned(); toast("已清空") } }
        p.note("Android 只允许当前输入法读取剪贴板，所以要把“$name”设为正在使用的输入法，历史才会记录。")
    }

    private fun translate(p: Page) {
        p.section("服务商"); val all = Profiles.all()
        for ((i, x) in all.withIndex()) { val bad = Llm.trouble(x)
            p.entry(if (all.size > 1) i + 1 else 0, x.name, if (!x.ready) (if (x.model.isBlank()) "还没选模型" else "还没填密钥") else bad ?: x.model, bad != null || !x.ready, x.on, x.ready, if (i == 0) null else ({ Profiles.store(all.toMutableList().also { it.removeAt(i); it.add(i - 1, x) }); show() }), { on -> x.on = on; Profiles.store(all) }) { editing = x.copy(); go("profile") } }
        p.row("添加服务商", "DeepSeek、通义千问、GLM、Kimi、豆包、Claude、OpenAI、Gemini 等") { AlertDialog.Builder(this).setTitle("选择服务商").setItems(Providers.all.map { it.name }.toTypedArray()) { _, i -> val s = Providers.all[i]; editing = Profile(System.currentTimeMillis(), s.name.substringBefore("（"), s.anthropic, s.url, s.model, "", ""); go("profile") }.show() }
        p.note(if (all.isEmpty()) "翻译需要你自己的大模型密钥。可以添加几家，排好先后。" else "从上往下，用第一家启用的。它的模型下架、额度用完或连不上时，自动换下一家并提醒你。没启用的不会收到任何内容。")
        p.section("我说的话"); p.row("翻译成", "也可以在翻译条上随时切换", Prefs.trTarget) { pick("翻译成", Prefs.trTarget) { Prefs.trTarget = it; show() } }; p.slider("停顿多久开始翻译", 150, 1500, 50, Prefs.trDelay, { "$it 毫秒" }) { Prefs.trDelay = it }
        p.section("对方说的话"); p.row("翻译成", null, Prefs.trMine) { pick("翻译成", Prefs.trMine) { Prefs.trMine = it; show() } }; p.toggle("复制后自动翻译", "键盘打开时复制文字，直接显示译文", Prefs.trAutoClip) { Prefs.trAutoClip = it }; p.toggle("回复时参考对方的话", "译文的语气和用词会更贴合上下文", Prefs.trContext) { Prefs.trContext = it }
        p.section("语气与要求"); val e = p.field("附加要求", "例如：对方是朋友，用随意的口语", Prefs.trStyle, lines = 3); e.setOnFocusChangeListener { _, f -> if (!f) Prefs.trStyle = e.text.toString().trim() }; p.button("保存要求", false) { Prefs.trStyle = e.text.toString().trim(); toast("已保存") }
        p.note("在别的应用里选中文字，菜单里也有“${getString(R.string.translate_action)}”。")
    }
    private fun pick(title: String, now: String, set: (String) -> Unit) { val l = TypemoreService.TARGETS; AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(l.toTypedArray(), l.indexOf(now)) { d, i -> d.dismiss(); set(l[i]) }.setNeutralButton("其他语言…") { _, _ -> val e = EditText(this).apply { setText(now) }; AlertDialog.Builder(this).setTitle("输入语言名称").setView(e).setPositiveButton("确定") { _, _ -> e.text.toString().trim().take(40).takeIf { it.isNotEmpty() }?.let(set) }.show() }.show() }

    private fun profile(p: Page) {
        val x = editing ?: run { back(); return }
        val known = Providers.of(x.url); lateinit var url: EditText; lateinit var name: EditText
        fun address() { url = p.field("地址", "https://…", x.url, uri = true) }
        p.section(if (known != null) x.name else if (x.anthropic) "Anthropic 兼容接口" else "OpenAI 兼容接口"); if (known == null) address()
        val key = p.field("API 密钥", if (known != null) "粘贴密钥" else "本地模型可留空", x.key, secret = true)
        if (known != null) p.row("去获取密钥", Uri.parse(known.console).host) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(known.console))) } catch (_: android.content.ActivityNotFoundException) { toast("没有可以打开网页的应用") } }
        val model = p.field("模型", "模型名称", x.model); var ids = emptyList<String>(); var asked = ""; var choose: () -> Unit = {}
        val status = p.row("更换模型", "填好密钥后自动获取列表") { choose() }.findViewWithTag<android.widget.TextView>("sub")
        p.section("更多"); name = p.field("名称", "", x.name); if (known != null) address(); val extra = p.field("附加请求参数（可选）", "JSON，例如 {\"temperature\": 0.3}", x.extra)
        // The key goes only to the address shown, and never to one that is still being typed.
        fun refresh(open: Boolean = false) {
            val u = url.text.toString().trim(); val k = key.text.toString().trim(); val host = Uri.parse(u).host; if (host.isNullOrEmpty() || known != null && k.length < 8) { if (open) toast(if (host.isNullOrEmpty()) "先填好地址" else "先填好密钥"); return }
            val q = "$u|$k"; if (!open && q == asked) return; asked = q; status.text = "正在获取模型列表…"
            Llm.models(Profile(0, "", x.anthropic, u, "", k, "")) { l, e -> runOnUiThread { if (isDestroyed || asked != q || page !== p) return@runOnUiThread
                val now = model.text.toString().trim()
                if (l == null) { status.text = if (now.isEmpty() || e?.contains("密钥") == true) e ?: "获取失败" else "没拿到列表，先用上面这个也行（${e ?: "获取失败"}）"; return@runOnUiThread }
                ids = l
                status.text = when { now.isEmpty() -> "共 ${l.size} 个，点这里选一个"; now !in l -> "列表里没有 $now，可能已下架，点这里更换"; else -> "共 ${l.size} 个，点这里更换" }
                if (open) choose() } }
        }
        choose = { if (ids.isEmpty()) refresh(true) else p.search("选择模型", ids) { model.setText(it); status.text = "共 ${ids.size} 个，点这里更换" } }
        val later = Runnable { if (page === p) refresh() }; key.watch { key.removeCallbacks(later); key.postDelayed(later, 600) }; url.setOnFocusChangeListener { _, f -> if (!f && page === p) refresh() }
        // A new local entry still shows the example address, which is not theirs to contact.
        if (x.key.isNotEmpty() || x.model.isNotEmpty()) key.post(later)
        fun read(): Profile? { x.name = name.text.toString().trim().ifEmpty { "接口" }; x.url = url.text.toString().trim(); x.key = key.text.toString().trim(); x.model = model.text.toString().trim(); x.extra = extra.text.toString().trim()
            val u = Uri.parse(x.url); if (u.scheme !in listOf("http", "https") || u.host.isNullOrEmpty()) { toast("地址要以 http:// 或 https:// 开头"); return null }; if (x.extra.isNotEmpty() && runCatching { JSONObject(x.extra) }.isFailure) { toast("附加参数不是有效的 JSON"); return null }; return x }
        p.row("测试", "发送一句话，看能不能翻译") { val r = read() ?: return@row; if (!r.ready) { toast("先填好地址和模型"); return@row }; val t0 = System.currentTimeMillis(); var first = 0L; val d = AlertDialog.Builder(this).setTitle("测试").setMessage("正在请求…").setPositiveButton("好", null).show()
            val call = Llm.start(r.copy(), Prompt.system("日本語", null, null, false), Prompt.user("今天天气真好，要不要一起去秋叶原？"), object : Llm.Listener { override fun onText(soFar: String) { if (first == 0L) first = System.currentTimeMillis() - t0; runOnUiThread { d.setMessage(soFar) } }; override fun onDone(text: String) { val all = System.currentTimeMillis() - t0; runOnUiThread { d.setMessage("$text\n\n首字 ${if (first == 0L) all else first} 毫秒，完成 $all 毫秒") } }; override fun onError(message: String) { runOnUiThread { d.setMessage(message) } } }); d.setOnDismissListener { call.cancel() } }
        if (x.url.startsWith("http://")) p.note("注意：http:// 不加密，只建议用在自己的局域网里。")
        if (x.anthropic) p.note("默认用 claude-opus-5-6，翻译质量好；边输边译更看重速度，可以换成 claude-haiku-5-5。Opus 5.6 要求账号允许 30 天数据保留。")
        p.note("密钥用系统密钥库加密后保存在本机，不会备份，也只发给上面这个地址。")
        p.button("保存") { val r = read() ?: return@button; val a = Profiles.all(); val i = a.indexOfFirst { it.id == r.id }; val n = if (i < 0) a + r else a.toMutableList().also { it[i] = r }; val ok = Profiles.store(n); toast(if (ok) "已保存" else "系统密钥库不可用，密钥没有写入存储，重启后要重新填写"); back() }
        if (Profiles.all().any { it.id == x.id }) p.button("删除", false) { p.confirm("删除「${x.name}」？", "保存的密钥也会一起删除。", "删除") { Profiles.store(Profiles.all().filter { it.id != x.id }); back() } }
    }

    private fun layouts(p: Page) {
        for (l in 0..2) { p.section(Lang.names[l]); for (inner in if (hasInner()) listOf(false, true) else listOf(false)) { val opts = listOf<Layout?>(null) + Layouts.builtin + Layouts.custom(this); val now = opts.indexOfFirst { it?.id == Prefs.layoutId(l, inner) }.coerceAtLeast(0); p.choice(if (inner) "内屏" else "外屏 / 手机", null, opts.map { it?.name ?: "默认" }, now) { Prefs.setLayoutId(l, inner, opts[it]?.id); show() } } }
        p.section("我的布局"); val mine = Layouts.custom(this); for (x in mine) p.row(x.name, "${x.rows.size} 行 · ${x.rows.sumOf { it.keys.size }} 个键") { AlertDialog.Builder(this).setTitle(x.name).setItems(arrayOf("编辑", "导出", "删除")) { _, i -> when (i) { 0 -> edit(x.id); 1 -> { exporting = x; @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "${x.name}.json"), 2) }; else -> p.confirm("删除「${x.name}」？", "正在使用它的语言会恢复成默认布局。", "删除") { Layouts.delete(this, x.id); show() } } }.show() }
        p.row("新建布局", "从内置布局复制一份再改") { val b = Layouts.builtin; AlertDialog.Builder(this).setTitle("以哪个布局为基础").setItems(b.map { it.name }.toTypedArray()) { _, i -> val n = Layout("c" + System.currentTimeMillis(), "我的" + b[i].name, b[i].kind, b[i].rows, b[i].units, true); Layouts.save(this, n); edit(n.id) }.show() }
        p.row("从文件导入") { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) }
        p.note("内屏和外屏可以用不同的布局。左右分体时，标了“两边都有”的键会在两半各出现一次。")
    }
    private fun edit(id: String) = startActivity(Intent(this, LayoutEditorActivity::class.java).putExtra("id", id))
    @Suppress("OVERRIDE_DEPRECATION") override fun onActivityResult(req: Int, res: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(req, res, d); val u = d?.data ?: return; if (res != RESULT_OK) return
        try { if (req == 1) { val t = contentResolver.openInputStream(u)!!.use { val b = it.readNBytesCompat(1 shl 20); String(b) }; val l = Layouts.import(this, t); toast("已导入「${l.name}」"); show() } else if (req == 2) { val x = exporting ?: return; contentResolver.openOutputStream(u, "wt")!!.use { it.write(x.toJson().toString(2).toByteArray()) }; toast("已导出") } } catch (e: Exception) { toast("失败：${e.message ?: "文件无法读取"}") } }
    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (o.size() <= max) { val n = read(b); if (n < 0) return o.toByteArray(); o.write(b, 0, n) }; throw java.io.IOException("文件太大") }

    private fun about(p: Page) { p.section(if (name == "Typemore") name else "$name · Typemore"); val v = packageManager.getPackageInfo(packageName, 0).versionName; p.row("版本", null, v) {}; p.row("源代码", "github.com/KiriKira/typemore") { try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/KiriKira/typemore"))) } catch (_: android.content.ActivityNotFoundException) { toast("没有可以打开网页的应用") } }
        p.section("词库与数据"); p.note(assets.open("NOTICE.txt").bufferedReader().use { it.readText() }); p.row("许可证全文", "GPL-3.0 与各数据、组件的许可证") { go("licenses") } }
    private fun licenses(p: Page) { for (s in assets.open("LICENSES.txt").bufferedReader().use { it.readText() }.split("=".repeat(60) + "\n").filter { it.isNotBlank() }) p.note(s.trim()) }

    companion object {
        private val titles = mapOf("input" to "语言与输入", "feel" to "外观与手感", "hands" to "折叠屏与单手", "clip" to "剪贴板", "translate" to "翻译", "profile" to "翻译服务商", "layouts" to "自定义布局", "about" to "关于与许可", "licenses" to "许可证全文")
        private val SCHEMES = listOf("全拼", "小鹤双拼", "自然码双拼", "微软双拼", "搜狗双拼", "九宫格"); private val FUZZY = listOf("zh = z", "ch = c", "sh = s", "n = l", "f = h", "r = l", "ang = an", "eng = en", "ing = in")
    }
}
