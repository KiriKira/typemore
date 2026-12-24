# Typemore · 文乃输入法

> 文，乃输入法。　もっと、綴る。

A fast Android keyboard for Chinese, English and Japanese, made for foldables and one-handed typing. Rust engine, hand-drawn Kotlin UI.

Android 输入法，中文、英文、日文。引擎是 Rust，界面是 Kotlin 自绘，没有用任何第三方界面库。

- **中文**：全拼、九宫格、小鹤/自然码/微软/搜狗双拼，模糊音，误触纠错（双拼也有，按错一下不会断掉整句），中英混输（整句里也可以夹英文，fayigepdfgeiwo → 发一个 PDF 给我），接着上一个词猜下一个（“行李”之后打 xiang 先出“箱”），选错后马上退格就不会学进去。词库是雾凇拼音、萌娘百科词条、日本地名店名人名，全部内置。
- **中文里直接打日文**：店名、地名、人名打中文说法或罗马字都行（tangjihede、donki → ドンキ，qianye、chiba → 千葉），一般的词打罗马字（kawaii → 可愛い）。可以关掉，也可以让整句里也优先用日文。
- **日文**：默认罗马字，和拼音、英文同一套键位；也可以换成五十音滑键（十二键）。整句变换。
- **英文**：自动更正、下一词预测。
- **滑动输入**：中文和英文。
- **折叠屏**：外屏和内屏各记各的布局和大小；内屏可以分体，左右两半都有 G、V 等重复键，候选词也只出现在两只手上方，工具栏和粘贴提示可以跟着分开，也可以整行显示；也可以悬浮。
- **单手**：靠左或靠右，往哪边甩一下手机，键盘就被甩到哪边（甩小臂、只转手腕、整个手平着甩都行，躺着也能用，力度可调）；走路时放宽误触容错。
- **调整键盘**：直接在键盘上拖。拖边框改键高、留空、中缝和宽度，拖键角改键距，拖字母边上的圆点改字号，把任意键拖到空白处就多一个，点空白处还能放光标、复制粘贴等功能键。
- **配色**：默认跟着壁纸走，另外内置 8 套；也能自己配：选一个颜色当键盘背景，其余的和深色（或浅色）的那一半都自动搭配；高级设置里可以给 13 个部位分别选色。存多少套都行，可以导出成文件发给别人。
- **盘古之白**：汉字和英文、数字之间自动加空格（可关）。
- **剪贴板**：文字、富文本、图片和截图，存在本机，可以固定。刚复制的内容直接出现在候选栏里等你粘贴；密码显示成圆点、不写入存储，密码和图片默认 10 分钟后清除。
- **链接净化**：复制时自动去掉链接里的跟踪参数，再放回剪贴板；短链接先展开再清理。所有改写都由同一种规则完成，内置三十多个网站的（包括 X 帖子换成 fixupx、小红书只留 xsec_token），都能单独关掉或修改，也能自己写，或者导入 Tarnhelm 的规则链接。原文随时能粘贴。
- **密码管理器**：在账号和密码框里，候选栏显示 Bitwarden 等密码管理器提供的条目，点一下填入（Android 11 以上）。
- **词库导入导出**：搜狗、QQ、百度、Rime、Gboard、微软拼音、Google 和微软日文输入法、ATOK、SKK、苹果文本替换、Fcitx 5、纯文字。
- **看板娘**：两位，在设置里切换，桌面图标一起换。她们藏在分体键盘的空格键里。
- **翻译**：预置 DeepSeek、通义千问、智谱 GLM、Kimi、豆包、硅基流动、Claude、OpenAI、Gemini、OpenRouter 和本地 Ollama，可以同时配几家、排好先后，前一家的模型下架、额度用完或连不上时自动换下一家；也能填任意 OpenAI 或 Anthropic 兼容接口。输入实时翻译：键盘里显示原文，输入框里是译文，随输入自动更新；也能翻译剪贴板和选中的文字。
- **布局编辑器**：设置 → 高级 → 自定义布局，可以导入导出。

## 安装

到 [Releases](https://github.com/KiriKira/typemore/releases) 下载 `typemore-*-arm64.apk`（约 70 MB，词库全内置，第一次打开时解压，另占约 150 MB），需要 Android 10 以上、64 位 ARM。装好后打开应用，按提示启用并切换输入法。

翻译要在“设置 → 翻译”里填自己的 API。除了你主动发起的翻译、在设置里填好密钥后获取模型列表，和展开你复制的短链接（只访问短链接自己的网站，可以关掉），应用不联网。照片权限只在你开启“自动收录截图”时才会申请，只读取之后新截的图。

## 构建

需要 JDK 17、Android SDK 36、NDK、Rust。

```bash
rustup target add aarch64-linux-android
```

词典压缩后放在 `app/src/main/assets/dict/`，克隆下来就能编。

想从原始数据重新生成，看 [data/README.md](data/README.md)。然后：

```bash
scripts/build-native.sh arm64-v8a
```

```bash
gradle :app:assembleRelease -Pkeystore=你的.jks -PkeystorePass=密码
```

不给密钥库就用调试签名。密钥的别名要是 `typemore`。模拟器用 `-Pabis=x86_64`，原生库也要编对应的架构。

## 发布

每次推送，GitHub Actions 都会编译并跑完所有测试，产物是调试签名的测试包。

发新版：把发布说明写进 `docs/releases/next.md`（第一行是标题，版本号处写 `{version}`），然后在 Actions 页面运行“构建与发布”，选升哪一位：

- `patch`：修正，0.0.4 → 0.0.5
- `minor`：加功能，0.0.4 → 0.1.0
- `major`：大改，0.0.4 → 1.0.0

版本号按 semver 从最新的标签往后数，`versionCode` 由它换算，都不用改源码。标签、发布页和安装包一起生成。同一个提交不会发两次，发布说明没有更新也不会发。要指定别的版本号（比如 `v1.0.0-beta.1`），推送那个标签即可。

自己编译时版本号是 `0.0.0-dev`，用 `-PappVersion=0.0.4` 指定。
正式签名要用仓库的 Actions 密钥 `SIGNING_KEY`，格式见 `scripts/signing-key.sh`。

## 测试

```bash
scripts/dict.sh unpack /tmp/dict && cd engine && TYPEMORE_DICT=/tmp/dict cargo test --release -p typemore-core
```

```bash
cd engine && cargo build --release -p typemore-jni && cd .. && scripts/ut.sh 'dev.typemore.ime.*Test'
```

`tests/chaos.rs` 用随机操作压引擎，`ROUNDS=2000000` 可以跑久一点。

第二条在电脑上跑真的输入法服务和真的引擎（Robolectric），往真的输入框里打字。加一个目录参数会把各种布局的截图存进去。

## 结构

| 目录 | 内容 |
|---|---|
| `engine/crates/core` | 引擎：拼音切分、整句解码、日语变换、英语更正、滑动解码、用户学习 |
| `engine/crates/jni` | 给 Android 用的接口 |
| `engine/crates/tools` | 生成词典、评测 |
| `app/src/main/kotlin/…/ime` | 输入法服务。引擎和输入框操作都在一条单独的线程上 |
| `app/src/main/kotlin/…/ui` | 键盘、候选栏、面板、弹簧动画 |
| `app/src/main/kotlin/…/{clip,llm,sensor,settings}` | 剪贴板、翻译、甩动检测、设置 |

## 许可证

代码是 GPL-3.0-or-later。

词典是独立的数据文件，按各自的许可证分发。其中二次元词库 `moe.bin` 来自萌娘百科（CC BY-NC-SA），**仅限非商业使用**；去掉它应用照常运行。来源见 [NOTICE](app/src/main/assets/NOTICE.txt)，许可证全文见 [LICENSES](app/src/main/assets/LICENSES.txt)。
