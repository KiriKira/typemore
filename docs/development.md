# 开发

## 构建

需要 JDK 17、Android SDK 36、NDK、Rust。

```bash
rustup target add aarch64-linux-android
```

词典压缩后放在 `app/src/main/assets/dict/`，克隆下来就能编。

想从原始数据重新生成，看 [data/README.md](../data/README.md)。然后：

```bash
scripts/build-native.sh arm64-v8a
```

```bash
gradle :app:assembleRelease -Pkeystore=你的.jks -PkeystorePass=密码
```

不给密钥库就用调试签名。密钥的别名要是 `typemore`。模拟器用 `-Pabis=x86_64`，原生库也要编对应的架构。

## 发布

每次推送，GitHub Actions 都会编译并跑完所有测试，产物是调试签名的测试包。它的包名是 `dev.typemore.ime.dev`，在手机上叫“文乃 测试版”，和正式版并存，各有各的数据。每次的调试签名都不同，换一个测试包要先卸载上一个。

发新版：把发布说明写进 `docs/releases/next.md`（第一行是标题，版本号处写 `{version}`），然后在 Actions 页面运行“构建与发布”，选升哪一位：

- `patch`：修正，0.0.4 → 0.0.5
- `minor`：加功能，0.0.4 → 0.1.0
- `major`：大改，0.0.4 → 1.0.0

版本号按 semver 从最新的标签往后数，`versionCode` 由它换算（中间一位多算 2，因为撤回过 0.3.0 和 0.4.0，之后的 0.2.9 和 0.3.3 要能覆盖它们），都不用改源码。标签、发布页和安装包一起生成。同一个提交不会发两次，发布说明没有更新，或者没有写这一版的更新介绍，也不会发。

还在完善、不想让“检查新版本”提示所有人的版本，勾上 `prerelease`。版本号照常往后数，完善好了在发布页取消 “Set as a pre-release” 就是正式版。

要指定别的版本号，填在 `version` 里，或者推送那个标签（比如 `v1.0.0-beta.1`）。撤回过的版本号要先删掉发布页和标签才能再用。

自己编译时版本号是 `0.0.0-dev`，用 `-PappVersion=0.0.4` 指定。
正式签名要用仓库的 Actions 密钥 `SIGNING_KEY`，格式见 `scripts/signing-key.sh`。

### 更新介绍

更新后第一次打开设置，会弹窗介绍新功能，点一条就跳到对应的设置页。隔了几版才更新的，中间各版的介绍一起显示；新安装的不弹。之后在“关于与许可”的“更新介绍”里还能看。

每一版都要写，和发布说明一起：

1. 在 `settings/News.kt` 的 `all` 最前面加一行 `Release("0.2.5", …)`，版本号是即将发布的那一版，不带 `-beta` 之类的后缀。
2. 每条是 `Item(S.news_名字, S.news_名字_sub, "页面")`：标题说有什么，下面一句说怎么用或在哪里找到。最多 6 条，挑用户自己不容易发现的，按重要程度排。只有修正的版本写一条说修好了什么。
3. 第三个参数是要跳转的设置页，名字见 `SettingsScreen` 的 `titles`，比如 `"clip"`、`"hands"`、`"links"`。选开关所在的那一页；和设置无关的功能不写这个参数，那一条就不能点。
4. 文字放进四个 `app/src/main/res/values*/news.xml`，要求和界面文字一样。

`NewsTest` 检查版本顺序、条数和页面名，`WordsTest` 检查四种语言是否齐全。发布时先核对有没有这一版的介绍，没有就停下。

## 测试

```bash
scripts/dict.sh unpack /tmp/dict && cd engine && TYPEMORE_DICT=/tmp/dict cargo test --release -p typemore-core -p typemore-jni
```

```bash
cd engine && cargo build --release -p typemore-jni && cd .. && scripts/ut.sh 'dev.typemore.ime.*Test'
```

手机上认错的字，可以打开调试记录再导出来查，格式见 [debug-log.md](debug-log.md)。崩溃报告怎么读，见 [crash-reports.md](crash-reports.md)。

`tests/chaos.rs` 用随机操作压引擎，`ROUNDS=2000000` 可以跑久一点。

CI 还会检查引擎有没有变差、变慢（`data/scripts/check_quality.py`）：首选和前五的准确率、边打边学时的首选准确率、选一次就排第一的比例都不能低于 `data/quality.json` 里的底线，每次按键的耗时和上一版在同一台机器上轮流跑，中位数不能慢 20% 以上。准确率提高之后，用 `--write` 把底线提上去。

引擎出错时键盘不会退出：打到一半的字母原样上屏，引擎重新启动（`engine/crates/jni/src/host.rs`）。出错的位置记在“关于与许可”里，不记输入的内容。

第二条在电脑上跑真的输入法服务和真的引擎（Robolectric），往真的输入框里打字。加一个目录参数会把各种布局的截图存进去。

## 界面文字

设置页和键盘有简体、繁体（台湾用语）、英文、日文，跟随系统语言，其他语言显示英文。文字在 `app/src/main/res/values*/strings.xml`，代码里用 `str(S.名字)` 取。加一条要四个文件都加，漏了 `WordsTest` 会报错。繁体按台湾的说法写，不从简体转换。

开关和选项的名字说得清楚，就不加说明。只有这个输入法特有的功能，或者用户猜不到的后果（要权限、会联网、不能恢复），才写一句。

键盘上的文字多半是画出来的，`KeyboardWordsTest` 把每个面板画一遍，检查有没有漏翻或显示不全。地方小的用 `Paint.fit`，放不下时先缩小再截断。键帽上的字跟着输入的语言，不跟系统语言，例如九宫格的“分词”。

## 给其他 App 的约定

输入法看不见文字的样式，也没有办法知道 App 能不能撤销，所以撤销时会依次试菜单、Ctrl+Z 和自己的记录，直到看见文字有变化。如果只是去掉了加粗，文字没有变，就会多撤销一步。

App 可以在 `onCreateInputConnection` 里声明菜单撤销（`performContextMenuAction(android.R.id.undo)` 和 `redo`）管得了这个输入框里的一切：

```kotlin
info.extras = (info.extras ?: Bundle()).apply { putBoolean("dev.typemore.ime.UNDO", true) }
```

声明之后，撤销、重做和删除后出现的恢复按钮都只用菜单，每次正好一步。

触控板和空格键平时靠发方向键移动光标，只能一格一格走。App 声明 `dev.typemore.ime.DRIFT` 之后，手指滑动时不发方向键，改成每帧发一次 `performPrivateCommand("dev.typemore.ime.DRIFT", data)`，由 App 让光标跟着手指走：

| `data` 里的 | |
|---|---|
| `x`、`y`（float） | 光标比上一次多走多远，单位 dp，向右、向下为正。已经按手指快慢放大过，照着移就行 |
| `down`（boolean） | 手指还在上面。`false` 表示抬起，光标落到最近的字旁边 |

点按、双击和在输入框之间移动还是用方向键。现在用到这两条的有 [tsuzuru](https://github.com/KiriKira/tsuzuru)。

## 结构

| 目录 | 内容 |
|---|---|
| `engine/crates/core` | 引擎：拼音和注音切分、整句解码、日语变换、英语更正、滑动解码、用户学习 |
| `engine/crates/jni` | 给 Android 用的接口 |
| `engine/crates/tools` | 生成词典、评测 |
| `app/src/main/kotlin/…/ime` | 输入法服务。引擎和输入框操作都在一条单独的线程上 |
| `app/src/main/kotlin/…/ui` | 键盘、候选栏、面板、弹簧动画 |
| `app/src/main/kotlin/…/code` | 从选中的应用的通知里找验证码 |
| `app/src/main/kotlin/…/{clip,llm,sensor,settings}` | 剪贴板、翻译、甩动检测、设置（`Guide*` 是首次启动的设置向导，`News.kt` 是更新介绍） |
