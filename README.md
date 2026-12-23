# 疾风输入法

Android 输入法，中文、英文、日文。引擎是 Rust，界面是 Kotlin 自绘，没有用任何第三方界面库。

- **中文**：全拼、九宫格、小鹤/自然码/微软/搜狗双拼，模糊音，误触纠错，中英混输。词库是雾凇拼音、萌娘百科词条、日本地名店名人名。
- **日文**：罗马字全键盘和十二键（弹出式假名），整句变换。
- **英文**：自动更正、下一词预测。
- **滑动输入**：中文和英文。
- **折叠屏**：外屏和内屏各记各的布局和高度；内屏可以分体，左右两半都有 G、V 等重复键；也可以悬浮。
- **单手**：外屏靠左或靠右，往哪边甩一下手机，键盘就被甩到哪边（与手机角度无关，躺着也能用）；走路时放宽误触容错。
- **剪贴板**：文字、富文本、图片，存在本机，可以置顶。
- **翻译**：填自己的接口（Anthropic 或 OpenAI 兼容格式）。边输边译，也能翻译剪贴板和选中的文字。
- **布局编辑器**：设置 → 高级 → 自定义布局，可以导入导出。

## 构建

需要 JDK 17、Android SDK 36、NDK、Rust。

```bash
rustup target add aarch64-linux-android
```

三个词典不在仓库里。最省事的办法是从发布的 APK 里取出来：

```bash
unzip -j hayate-arm64.apk 'assets/dict/*' -d app/src/main/assets/dict
```

想从原始数据重新生成，看 [data/README.md](data/README.md)。然后：

```bash
scripts/build-native.sh arm64-v8a
```

```bash
gradle :app:assembleRelease -Pkeystore=你的.jks -PkeystorePass=密码
```

不给密钥库就用调试签名。密钥的别名要是 `hayate`。模拟器用 `-Pabis=x86_64`，原生库也要编对应的架构。

## 测试

```bash
cd engine && HAYATE_DICT=$PWD/../app/src/main/assets/dict cargo test --release -p hayate-core
```

```bash
cd engine && cargo build --release -p hayate-jni && cd .. && scripts/ut.sh 'dev.hayate.ime.*Test'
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

GPL-3.0-or-later（雾凇拼音是 GPL-3.0）。萌娘百科的数据仅限非商业使用，各数据来源见 [NOTICE](app/src/main/assets/NOTICE.txt)。
