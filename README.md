<div align="center">

<img src="docs/images/ayano-gold.png" width="144" alt="看板娘文乃">

# Typemore · 文乃输入法

**文，乃输入法。もっと、綴る。**

中文、英文、日文都好打的 Android 输入法，为折叠屏和单手而做

[![Release](https://img.shields.io/github/v/release/KiriKira/typemore?label=release&color=574E68)](https://github.com/KiriKira/typemore/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/KiriKira/typemore/total?color=574E68)](https://github.com/KiriKira/typemore/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-574E68)
[![License](https://img.shields.io/badge/license-GPL--3.0--or--later-574E68)](LICENSE)

**简体中文** · [English](README.en.md)

<img src="docs/images/split.png" width="800" alt="折叠屏展开后的分体键盘，文乃站在空格键上">

<img src="docs/video/promo.webp" width="800" alt="typemore 宣传片：打字、滑动、展开分体、拇指弧度、触摸板、数字键、剪贴板、翻译、AI 调优和配色">

</div>

## 特点

- **中日英原生支持**：全拼、双拼、九宫格，拼音里可以直接夹英文，也能直接打出日文，如 qianye/chiba 可以打出千葉。繁体中文用的是原生的台湾词库，不是从简体转换的，在设置里启用，可以打拼音，也可以打注音。
- **为折叠屏而做**：展开后左右分体，候选词就在两只手上方；折起来和展开各记各的布局。基于 Fold8 特别优化。
- **单手也顺手**：单手模式+滑动输入支持。
- **键盘随你捏**：直接在键盘上拖，改大小、间距和字号，或者多放几个键，顶栏放哪些按钮也由你选。配色选一个颜色就能自动搭好。
- **终端和笔记有专用按键**：Termux 里有 Esc、Ctrl 和方向键，Obsidian 里有 Markdown 按键，每个应用还能记住自己的语言。
- **越用越顺手**：点在两个键的交界处时，按你平时的落点判定。落点、常点错的键和学过的词都能查看，也都只存在手机上。
- **AI 帮你调**：让大模型根据学过的词和误触统计提建议，清理错词、补充领域词、调整设置，每条都由你勾选，随时能撤销。电脑上的 Claude Code 也能通过 [MCP](docs/ai-tuning.md) 来调。
- **剪贴板更聪明**：刚复制的内容在候选栏里等你粘贴，链接里的跟踪参数自动去掉。
- **离线搜表情**：点表情面板上方的搜索栏，用简体中文、繁体中文、日文或英文都能搜。可以连续点选，长按还能选肤色。
- **边打边翻译**：键盘里打原文，输入框里出译文。选中一段文字，也能直接译好替换。填上自己的 API 就能用。
- **词库全内置**：打字不需要联网，搜狗、Rime、Gboard 等的词库也能导进来，还可以自己写[打中文出日文的词库](docs/japanese-names.md)，换手机时可以连同设置一起带走。

| 整句夹英文 | 拼音打日文 | 单手 |
|:---:|:---:|:---:|
| <img src="docs/images/mixed.png" width="260" alt="输入 fayigepdfgeiwo，得到“发一个PDF给我”"> | <img src="docs/images/japanese.png" width="260" alt="输入 tangjihede，得到“ドンキ”"> | <img src="docs/images/one-handed.png" width="260" alt="靠右的单手键盘，银发文乃配色"> |
| `fayigepdfgeiwo` | `tangjihede` | 甩一下就换边 |

| 自定义布局 | 自定义双手布局 |
|:---:|:---:|
| <img src="docs/images/customize-folded.png" width="260" alt="调整折叠时的键盘，字母键下面加了一排撤销、光标、复制、粘贴和发送"> | <img src="docs/images/customize-two-hands.png" width="520" alt="调整展开后的双手键盘，中间加了九个功能键"> |
| 折起来，下面加一排功能键 | 展开来，功能键放在两手中间 |

## 安装

1. 到 [Releases](https://github.com/KiriKira/typemore/releases/latest) 下载 APK（约 80 MB）。需要 Android 10 以上、64 位 ARM。
2. 打开应用，按提示启用并切换输入法。

## 隐私

学习记录、剪贴板、调试记录（默认关闭）和崩溃报告都只存在本机。应用只在这几种时候联网：

- 你用了翻译，或在翻译设置里获取模型列表：只连你自己填的接口。
- 你用了 AI 调优：把你同意的那些学过的词、误触统计和部分设置发给你自己填的接口。发送前可以逐个去掉，不发送你写过的句子。
- 你复制了短链接：访问短链接自己的网站，把它展开。可以在设置里关掉。
- 你在“关于”里点了检查新版本：访问 GitHub。

另外，“用电脑上的 AI 调优”打开时，同一网络里拿到令牌的一台设备可以看到上面这些信息。离开那一页就关闭。

崩溃后会给你看一份报告，由你决定复制、用浏览器发到 GitHub，还是不管它。里面是出错的位置、版本和手机型号，没有你输入的内容。

验证码功能要你在系统设置里授权才会工作，只看你选中的应用的通知，短信和邮件应用默认选中。验证码只在内存里留 5 分钟，不保存也不上传。

## 看板娘

<img src="docs/images/ayano-gold.png" width="88" alt="金发文乃"> <img src="docs/images/ayano-silver.png" width="88" alt="银发文乃">

文乃（Ayano）有金发和银发两位，在设置里换人，桌面图标也会跟着换。她们还藏在分体键盘的空格键里，找找看。

## 开发

- **引擎**：[Ayano](https://github.com/KiriKira/ayano)，由 Rime 和 Fcitx5 启发，用 Rust 构建，可以移植到别的平台。拼音切分、整句、日文变换、英文更正和滑动输入都由它负责。
- **界面**：Kotlin 自绘，为了节约内存没有用第三方界面库。

构建、测试、发布和代码结构见[开发文档](docs/development.md)，词典的来历见 Ayano 的 [data/README.md](https://github.com/KiriKira/ayano/blob/main/data/README.md)。

遇到问题或有想法，欢迎提 [Issue](https://github.com/KiriKira/typemore/issues)。

## 致谢

词库和词典来自[雾凇拼音](https://github.com/iDvel/rime-ice)、[萌娘百科](https://zh.moegirl.org.cn/)、[Mozc](https://github.com/google/mozc)、[Wikidata](https://www.wikidata.org/) 等项目，完整名单见 [NOTICE](app/src/main/res/raw-zh/notice.txt)。

## 许可证

代码以 [GPL-3.0-or-later](LICENSE) 发布。词典按各自的许可证分发，其中二次元词库 `moe.bin` 来自萌娘百科（CC BY-NC-SA），**仅限非商业使用**，去掉它应用照常运行。
