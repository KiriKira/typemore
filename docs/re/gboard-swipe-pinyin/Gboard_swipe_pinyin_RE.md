# Gboard 18.8.4 Android 滑动输入（重点：拼音）逆向记录

## 0. 目标与产物

| 项目 | 值 |
|---|---|
| APK | `gb.apk`，`com.google.android.inputmethod.latin` 18.8.4.1022711984-release-armeabi-v7a (versionCode 176125093) |
| APK SHA-256 | `319984edf803ad861917247e308b75b538658f14c8bab7922cc2a7098feecad7` |
| native 库 | `lib/armeabi-v7a/libintegrated_shared_object.so`（ELF32 ARM，24.6 MB，SHA-256 `a2902102…e304cc`） |
| 拼音数据包 | `zh_CN_2026081806.zip`（从 `https://www.gstatic.com/android/keyboard/hmmpack/2026081806/zh_CN_2026081806.zip` 取得，21.4 MB 解压，71 个文件） |
| 主要工具 | androguard（识别 dex 类），jadx 1.5.1（Java 反编译），Ghidra 12.1.4（ARM/Thumb 反编译），字符串/RTTI 分析 |

产物目录：`/opt/data/profiles/dev/workspace/gboard-re/`
- `jadx_out/`：关键 Java 类的反编译结果
- `ghidra_proj/`：Ghidra 项目（已分析）
- `ghidra_scripts/`：StrXref / DecompAny / DisasmAt 等查询脚本
- `dec_*.txt`：原生函数反编译输出
- `schemes_pretty.txt`：从 zh_CN 数据包解码出的设置方案（黑盒 protobuf 解码）
- `apk_x/`：解包出的 APK 目录（含 `lib/armeabi-v7a/libintegrated_shared_object.so`）

分析方法：静态分析（JADX + Ghidra），没有在真机/模拟器上运行 APK，也没有连接设备。

地址说明：Ghidra 12 载入该 ELF 后，地址 = 文件偏移/ELF VA + 0x10000（即 Ghidra 地址 0x9906f6 对应文件偏移 0x9806f6）。下文凡写“Ghidra 地址”的按 Ghidra 地址；未标注的 typeinfo/数据地址为文件偏移（ELF VA，因为本 ELF 的 .text/.data 文件偏移=虚拟地址）。

---

## 1. 结论速览

- Android 版 Gboard（该版本）的滑动输入（Glide Typing）已经不走 AOSP LatinIME 的老 `GestureRecognizer` / `incremental decoder`，而是走 Google 内部的 **i18n_input engine**：
  - Java 层：`PinyinGestureHandler` 采集触摸事件并构造触摸序列 protobuf → `hmm` 处理器调用 `HmmGestureDecoder.nativeDecode`；
  - 原生层：JNI 句柄实际指向 `i18n_input::engine::gesture::GestureDecoderManager`，它按照“设置方案（setting scheme）”建立多个子解码器；QWERTY 拼音场景的子解码器是 `zh_pinyin`（以及可选的 `en_wordlist`）；
  - 子解码器（`GestureDecoderImpl`）再使用 HMM 引擎组件做候选生成：`TouchSpatialDecoder`（触摸→按键空间打分/筛选）、`BFSDictionaryStateDecoder`（词典 BFS）、`ViterbiDecoder`（含 `NGramViterbiDecoderDelegate` / `LstmViterbiDecoderDelegate`）、`TokenDecoder`/`BFSTokenDecoder`、`PinyinCorrectionModel`、`PinyinInitialPathArbiter`，以及 lexicon/language-model wrapper 和分词器（`SpaceSegmenter` 等）；
  - 解码结果通过 `HmmEngineInterfaceImpl.nativeBulkInputWithNativePointer` 注入中文拼音 HMM 引擎（`zh-t-i0-pinyin-x-f0-delight`），再由标准 HMM candidate API 输出中文候选。
- 拼音特定的机制不是另起一套手势算法，而是在通用 HMM 解码栈上叠加：
  1. 拼音专用词典/词表/语言模型（`pinyin_system_dictionary`、`pinyin_token_v_3`、`pinyin_bigram`、`pinyin_lstm_tflite`、`pinyin_sentence_piece_model` 等）；
  2. 模糊音扩展词典（12 组，如 z/zh、c/ch、s/sh、an/ang、en/eng、in/ing、l/n、f/h、r/l、k/g、ian/iang、uan/uang）；
  3. 首字母/反向首字母扩展词典（处理“首字母缩写”输入）；
  4. `PinyinCorrectionModel` 纠错模型（字母表 a–z + h→f、l→n、n→l 混淆对 + 代价参数）；
  5. `PinyinInitialPathArbiter`（`BFSDictionaryStateDecoder` 内部的路径仲裁器，按状态的 terminator/0xFF 标记决定路径取舍）；
  6. 双拼方案（6 套 `token_id_table_shuangpin_*`）和 `gesture_data_scheme` 的数据绑定。

---

## 2. Java 层：从触摸到原生调用

### 2.1 触摸采集与 GestureData protobuf

- 类 `com.google.android.apps.inputmethod.libs.gestureui.AbstractGestureMotionEventHandler`
  - 在 `g(MotionEvent)` 中处理 `ACTION_DOWN/MOVE/UP/POINTER_DOWN`，使用 `MotionEvent` 的 historical 点，按 `w = (b()*10%)^2` 等阈值对点做抽稀；
  - 每个点构造 obfuscated 生成的 protobuf 消息 `zkb`：动作(0/1/2/4/5)、pointerId、x/y、相对起始时间等；
  - 结束时构造 `zka`（含重复的 `zkb` 触摸点、is_gesture 标志），并发出 `qfb` 事件：
    - `-10028`：手势进行/更新
    - `-10029`：手势结束（ACTION_UP）
    - 事件载荷是 `zka` protobuf；
  - `-10044` 是键盘布局消息，携带 `zdk`（键盘布局 protobuf）。
- `com.google.android.apps.inputmethod.libs.pinyin.PinyinGestureHandler` 继承上述类：
  - 用位掩码表 `m[26]`（字母键编号 29..54，即 a–z）判断哪些键属于拼音输入路径；
  - 配置超时 250 ms、阈值 1.5/0.5/1.5 等（`super(context, qmoVar, Duration.ofMillis(250L), 1.5f, 0.5f, 1.5f)`）。
- `Pinyin9KeyGestureHandler` 用于九键布局（单独路径）。

### 2.2 `hmm` 引擎接收手势并调用 nativeDecode

- `defpackage.hmm`（Hmm 引擎包装基类）的 `h(ojl)`：
  - 事件码 `-10044`：记下键盘布局 `zdk`，若 gesture decoder 已创建则调用 `g(decoder, layout)`；
  - 事件码 `-10028` 或 `-10029`：取 `qfb.e` 即 `zka`，调用
    `HmmGestureDecoder.nativeDecode(handle.nativePtr, ((zka) qfb.e).toByteArray())`；
  - 返回值（native 指针）传给 `hkq.c(long ptr, hlh mode)`，后者调用
    `HmmEngineInterfaceImpl.nativeBulkInputWithNativePointer(enginePtr, ptr, range)`。
- 创建/配置：
  - `hmn.a(scheme, qhz)` → `HmmGestureDecoder.nativeCreate(settingManagerNativePtr, dataManagerNativePtr, scheme, "")`；
    其中 `settingManagerNativePtr = hkpVar.l.a`（`SettingManagerImpl` 的 native 句柄），`dataManagerNativePtr = hkpVar.K().a`（`DataManagerImpl` 的 native 句柄）；
  - 键盘布局：`HmmGestureDecoder.nativeSetKeyboardLayout(handle, 26, layoutProtoBytes)`（26 = QWERTY 字母键盘类型）；
  - 其它 native 接口：`nativeReset`, `nativeReloadOnDataOrSettingChanged`, `nativeRelease`, `nativeGetFilteredResults(handle, String[])`。
  - `AbstractHmmPinyinDecodeProcessor.am(String[])` 正向调用 `nativeGetFilteredResults`。

### 2.3 拼音场景的方案名

- `HmmPinyinQwertyDecodeProcessor.g()` 返回 `new iyh(context, pah, qzo, new nyr("zh_pinyin_qwerty_with_english", "zh_pinyin_qwerty_without_english"))`；
- `iyh` 继承 `hmm`，创建 gestore decoder 时按开关选择其中一个方案字符串；
- `iyl`（`hmn` 的子类，`AbstractHmmGestureDecoderFactory`）：
  - `c()` 返回 `"gesture_data_scheme"`；
  - `e()` 返回方案组：`qwerty_without_english_setting_scheme`、`qwerty_with_english_setting_scheme`、`9key_without_english_setting_scheme`、`9key_with_english_setting_scheme`；
  - `d` 常量列出 6 套双拼 token id 表名（`zh_t_i0_shuangpin_abc_android_token_id_table` 等）。

### 2.4 结果回流到拼音 HMM 引擎

- 拼音 QWERTY 处理器 `HmmPinyinQwertyDecodeProcessor.s()` 返回 `HmmEngineInterfaceImpl`，其 engine id 是 `zh-t-i0-pinyin-x-f0-delight`；
- 手势解码结果通过 `nativeBulkInputWithNativePointer` 作为输入加入该引擎的 HMM 状态格，之后的候选生成与选词走标准拼音 HMM 流程。

---

## 3. 原生层结构与算法

### 3.1 RTTI 类清单（来自 `libintegrated_shared_object.so`，可读的 Itanium RTTI 名）

gesture 命名空间（`i18n_input::engine::gesture`）：
- `GestureDecoderManager`
- `GestureDecoderImpl`
- `GestureDecoderInterface`
- `SegmenterInterface`, `SpaceSegmenter`, `KoreanSegmenter`
- `TermExpander`, `TermExpanderInterface`
- `LanguageModelWrapper` / `LanguageModelWrapper::LanguageModelScorerImpl`
- `LexiconWrapper<i18n_input::engine::hmm::DictionaryInterface>`
- `LexiconWrapper<i18n_input::engine::hmm::TokenDictionaryInterface>`

hmm 命名空间（与手势解码共用的 HMM 层）：
- `TouchSpatialDecoder`
- `BFSDictionaryStateDecoder` 及其内部类：
  - `PathBasedStatePruner`, `PinyinInitialPathArbiter`, `NormalDecodingPathArbiter`, `LazyDecodingPathArbiter`
- `ViterbiDecoder`（`lib/viterbi/viterbi_decoder_impl.h`）
- `NGramViterbiDecoderDelegate`, `LstmViterbiDecoderDelegate`
- `BFSTokenDecoder`, `TokenDecoder`, `TokenDecoder::InputLatticeMatcherDelegate`
- `CorrectionModelInterface`, `LatinCorrectionModel`, `KoreanCorrectionModel`, **`PinyinCorrectionModel`**
- `StateArbiter`, `TokenArbiter`, `StateDecoder`, `StateDecoderBase`, `ConfidentStateDecoder`, `UnknownStateDecoder`, `AutoCompletionStateDecoder`
- 词典/模型存储：`TokenDictionary`, `ForwardTokenDictionary`, `StaticDictionary`, `MarisaTrie`, `DartsCloneTrie`, `MutableDictionary`, `UserDictionary`, `GenerationModel`, `TFLiteLstmLanguageModel`, `SentencePieceModel`, `BigramModelReader`, `LoudsNgramModelReader`, `ComposedNGramModelReader`, `TokenExpanderManager`, `WordIDTable` 等。

从这些类可以看出大体是：

```
GestureDecoderManager
  ├─ 读取 SettingScheme（Config.SubDecoderConfig 列表）
  ├─ 对每个子解码器创建 GestureDecoderImpl（zh_pinyin / en_wordlist ...）
  └─ Decode(gestureData)
        ├─ GestureDecoderImpl
        │    ├─ SpaceSegmenter/KoreanSegmenter（切分输入序列/词段）
        │    ├─ LexiconWrapper<DictionaryInterface/TokenDictionaryInterface>
        │    ├─ LanguageModelWrapper（LanguageModelScorerImpl）
        │    ├─ TermExpander
        │    └─ 底层 HMM 解码器
        │         ├─ TouchSpatialDecoder（触摸点→键盘按键的空间概率/候选筛选）
        │         ├─ BFSDictionaryStateDecoder（词典 BFS + 路径仲裁）
        │         │      ├─ PathBasedStatePruner
        │         │      └─ PinyinInitialPathArbiter / NormalDecodingPathArbiter
        │         ├─ ViterbiDecoder（NGram / LSTM delegate）
        │         └─ TokenDecoder / BFSTokenDecoder
        └─ 合并各子解码器结果 → 返回给 JNI → 注入 HmmEngineInterfaceImpl
```

### 3.2 JNI 包装层验证

JNI 注册表（`Java_com_google_android_apps_inputmethod_libs_hmmgesture_JniUtil_initJNI` 调用 `RegisterNatives`，7 个方法）：

| Java 方法 | native 函数（Ghidra 地址） |
|---|---|
| `nativeCreate(JJLjava/lang/String;Ljava/lang/String;)J` | `0x00990568` |
| `nativeRelease` | `0x00499e08` 附近（注册表项） |
| `nativeReset` | `0x00990602` |
| `nativeReloadOnDataOrSettingChanged` | `0x009905fa` |
| `nativeDecode(J[B)J` | `0x009906f6` |
| `nativeGetFilteredResults(J[Ljava/lang/String;)J` | `0x0099060a` |
| `nativeSetKeyboardLayout(JI[B)Z` | `0x009907cc` |

注：Ghidra 工程内地址 = ELF 文件偏移 + 0x10000（image base 偏移）。以上地址按 Ghidra 地址列出。

`nativeDecode` 的逻辑（反汇编/反编译）：
1. 用 JNIEnv 读 `byte[]` 的长度与元素；
2. 构造一个 std::string；
3. 调用 `0x0098c0a8`（parse 输入 protobuf）解析 `zka`；
4. 解析成功后，分配 12 字节结果对象，按句柄对象（`r8`）的第一张虚表调用 slot +0x14 的虚函数，传入解析后的数据与结果对象；
5. 释放 byte[]，销毁解析对象，返回结果对象指针（jlong）。
`nativeCreate` 返回的对象被验证为 `i18n_input::engine::gesture::GestureDecoderManager`：
- 其构造函数的 vtable 地址点指向 `0x164da3c` 类型名 `N10i18n_input6engine7gesture21GestureDecoderManagerE`；
- 构造函数先 `operator new(0x84)`，再初始化两张虚表、若干容器与字符串（含输入输出 scheme/数据路径）。

`nativeSetKeyboardLayout` 的布局对象是 `zdk` protobuf（字段含 26 键布局信息）；`HmmGestureDecoder.b(int, zdk)` 传 26；同一 QTE 路径下的 `hmm.h` 在 `-10044` 消息时调 `nativeSetKeyboardLayout`。

### 3.3 手势解码配置（真实数据，来自 zh_CN HMM pack）

数据包文件 `qwerty_with_english_setting_scheme`（黑盒 protobuf 解码）：
- 顶层字段 1 = `zh_pinyin_qwerty_with_english`
- 字段 15（设置主体）里有两个子解码器（列表元素）：
  1. 子解码器名称 `zh_pinyin`
     - 数值块：`2:100, 3:0, 4:1000, 5:100, 6:-10.0, 7:-9.0, 8:1.0, 12:100`
     - 空间子块：`{1:0.35, 10:{1:0.5, 2:0.42, 6:0, 7:0, 13:-8.0, 16:1}}`
     - 其它：`3:16, 4:4, 5:16`
     - 模型源（字段 6）：
       - 元素 1：`type 1, type2 1, zh_t_i0_pinyin_android_token_bigram_model`
       - 元素 2：`type 0, type2 0, zh_t_i0_pinyin_android_token_dictionary`
  2. 子解码器名称 `en_wordlist`
     - 数值块：`2:20, 3:0, 4:200, 5:7, 6:-9.0, 13:-60.0`
     - 空间子块同上（末字段 `16:0`）
     - 其它：`3:7, 5:0`
     - 模型源：`zh_t_i0_pinyin_android_system_english_dictionary`（`type 0, type2 2`）
`qwerty_without_english_setting_scheme` 只含 `zh_pinyin` 一个子解码器，数值一致。

数据包文件 `gesture_data_scheme`（黑盒解码）：
- 6 套双拼 `token_id_table_*`（每套 `...android_token_id_table` → 对应数据文件 `token_id_table_shuangpin_<schema>`）
- 字段 2：`libpinyin_data_bundle.so`（数据包名）

数据包文件 `pinyin_qwerty_setting_scheme`（拼音 HMM 引擎 `zh-t-i0-pinyin-x-f0-delight` 的引擎设置，手势结果进入的正是该引擎）：
- 字典/模型引用：
  - `zh_t_i0_pinyin_android_token_dictionary`（token 词典）
  - `zh_t_i0_pinyin_android_default_fuzzy_expansion_dictionary`（默认模糊音扩展）
  - `zh_t_i0_pinyin_android_system_dictionary`（系统词典，MarisaTrie）
  - `zh_t_i0_pinyin_android_bigram_model`
  - `zh_t_i0_pinyin_sentence_piece_model` + `zh_t_i0_pinyin_lstm_language_model`
  - system_english / system_digits / system_emoji 词典数据源
- 关键数值字段（可辨）：
  - `13:1024, 14:32, 15:128, 16:400, 17:1, 21:-2.3, 22:1, 27:30, 29:1, 30:1, 36:0.1, 37:-0.7, 38:1, 39:50, 40:2.5, 41:50, 42:16, 43:1, 71:{1:2,2:2}, 74:1, 79:1, 83:7, 84:15, 85:1`
  - 字段 53：解码器类型 `"BFSTokenDecoder"`（字符串）
  - 字段 51：纠错模型：
    - 名称 `PinyinCorrectionModel`
    - `2:1, 3:0`
    - 参数：`{1:-9.0, 2:"abcdefghijklmnopqrstuvwxyz", 6:[{1:"h",2:"f"}, {1:"l",2:"n"}, {1:"n",2:"l"}], 7:-8.5, 8:-2.0}`

### 3.4 拼音数据包中的字典/模型文件

`zh_CN_2026081806.zip` 共 71 个文件（大小见前文列举），与拼音相关的包括：

| 文件 | 大小 | 说明（格式头/名称） |
|---|---:|---|
| `pinyin_system_dictionary` | 4.89 MB | MarisaTrie（文件头 `MarisaTrie`） |
| `pinyin_token_v_2` / `_v_3` | 9.9 KB | `ForwardTokenDictionary`（字典格式头） |
| `pinyin_token_bigram` | 186 KB | Token bigram |
| `pinyin_bigram` | 5.3 MB | `BigramModel`（语言模型） |
| `pinyin_lstm_tflite` | 7.16 MB | TFLite 3 模型（`TFL3` 头，含 `serving_default`） |
| `pinyin_sentence_piece_model` | 720 KB | SentencePiece 模型 |
| `pinyin_fuzzy_expansion_*` 12 个 | 300–1200 B | 模糊音扩展表（an/ang 等） |
| `pinyin_initial_token_expansion` / `pinyin_reverse_initial_token_expansion(_v_3)` | 4.3 KB 等 | 首字母/反向首字母扩展 |
| `pinyin_reconversion_expansion(_v_3)` | 150 KB | 拼音重转换扩展（候选文字转换/混合输入） |
| `pinyin_postprocess_table` | 456 B | 后处理表 |
| `token_character` / `word_explanation` | 12 KB / 184 KB | token→字符/解释 |
| `tokens_shuangpin_*` / `token_id_table_shuangpin_*` | 5–10 KB | 双拼键位表（6 套） |
| `pinyin_system_digits_dictionary` / `pinyin_system_emoji_dictionary` / `pinyin_system_english_dictionary` | 40 KB / 26 KB / 294 KB | 数字、emoji、英文词典 |
| `gesture_data_scheme` | 542 B | 手势解码器数据绑定（见上） |

### 3.5 PinyinCorrectionModel

- 类 `i18n_input::engine::hmm::PinyinCorrectionModel` 实现 `CorrectionModelInterface`。
- RTTI 与 7 个虚方法；其中构造函数/析构函数外，方法操作模型状态与转移。
- 配置（见 3.3）给出：
  - 字母表 `a–z`；
  - 混淆对 `h↔f`、`l→n`、`n→l`（注意方向按配置原样）；
  - 代价/对数概率数值 `-9.0 / -8.5 / -2.0` 等。
- 与 Java 层文件列表里提到的 `PinyinCorrectionModel` 配置一致：它负责拼音拼写层面的容错/纠错（例如在 BFS 状态扩展时允许这些字母替换/修正）。

### 3.6 PinyinInitialPathArbiter

- 类 `i18n_input::engine::hmm::BFSDictionaryStateDecoder::PinyinInitialPathArbiter`（`BFSPathArbiterInterface` 实现）。
- 反编译显示：
  - 持有另一个 arbiter（`param_1[1]`），必要时委派；
  - 读取状态码高位（`param_2` 的 bits 16..23：`0x10000`/`0x20000`/`0x30000`/`0x40000`）；
  - 检查状态输入缓冲区最后一个字符是否为 `0xFF`（一段输入的 terminator）来决定路径标记/返回值；
  - 会根据 `0x30000` / `0x40000` 两类路径标记，只在 terminator 条件满足时保留/拒绝候选。
- 作用位置：`BFSDictionaryStateDecoder` 的路径选择（`PathBasedStatePruner` 旁），用于拼音音节的“初始路径”仲裁。
  （说明：这里的 0x10000/0x20000 等具体语义无法从静态数据完全命名，但其行为—按输入尾部 terminator 与高位类型调整状态优先级—是可确认的。）

### 3.7 TouchSpatialDecoder

- 类 `i18n_input::engine::hmm::TouchSpatialDecoder`（4 个虚方法：析构对 + `SetSettings` 类方法 + `Decode` 类方法）。
- 关键字符串：`Parse touch spatial decoder setting failed.`（`i18n/input/engine/hmm/internal/decoder/touch_spatial_decoder.cc`），`TouchSpatialDecoderSetting`。
- 反编译的结构：
  - `SetSettings`（`0x009eb160`）解析 settings（case 0x26/0x25 两类 protobuf 配置），把配置参数写到对象字段：
    - 两个 double 字段 = 常量 / `*(float *)(settings+0x34)` 与 常量 / `settings+0x38`；
    - 一个 int 字段 = `min(settings+0x24, settings+0x28)^2`；
    - 处理输入 unit 序列并缓存。
  - `Decode`（`0x009db470`）：
    - 遍历各输入 unit，对每个候选索引比较 `param_1+0x28`（与上面 squared 参数同源）与空间阈值 `dVar16 = (float)... * const`；
    - 保留满足阈值（或与 `0x38` 标志指定的条件）的候选，组成每帧的候选列表写入对象。
- 结论：`TouchSpatialDecoder` 是按输入帧/输入单元进行**空间候选筛选**的组件（用 x/y 尺度参数与距离阈值决定哪些按键/输入仍保留），而不是整段手势解码器本身。

### 3.8 配置数值（qwerty_with_english 的 `zh_pinyin` 子解码器）解释需谨慎

上表数值是黑盒 protobuf 字段，字段名未恢复，因此不能把 `100/1000/-10.0/0.35/0.5/0.42/-8.0` 的确切语义当结论；能确认的是：
- 它们是设置方案 `zh_pinyin` 子解码器的数值参数；
- 反编译 `TouchSpatialDecoder` 的 settings/Decode 逻辑与其中的浮点字段对应（比如 0.35、0.5、0.42、-8.0 等），证明这些确实是空间模型/惩罚/阈值相关的参数；
- 两个子解码器（`zh_pinyin` 与 `en_wordlist`）的数值明显不同，且只有 `zh_pinyin` 附带 `token_bigram` + `token_dictionary`；`en_wordlist` 用的是单词表 dictionary。

---

## 4. 与“老 Gboard”公开描述的对照

Google 2017 年博客（The Machine Intelligence Behind Gboard）描述：Gboard 用空间模型（早期高斯，后改为 LSTM/CTC）把触摸点映射到键；用 FST 词典转导器 + n-gram 语言模型做束搜索（beam search）并在同一次搜索里融合 glide typing 与点按。

本版本二进制中仍能看到这套思想的两个实现层：
- 旧层（`inputmethod/keyboard/decoder/*`）：
  - `keyboard.decoder.SpatialDistanceFeatureProducer` / `SpatialDistanceV3FeatureProducer` / `SpatialDistanceV4FeatureProducer`、`GestureFeatureProducer`、`TouchPoints*` 特征生产者；
  - `keyboard7decoder` 的 `SpatialModelFactory` / `TntSpatialModel`，以及 `GestureAdaptiveScaleParams` / `UpdateGestureScale` 等；
  - 主要服务于拉丁键盘的点按/滑动预测特征（字符串可见 `literal_candidate_distance_mean` 等特征名）。
- 新层（`i18n_input/engine/hmm` + `gesture`）：上面第 3 节；拼音使用这一层。

两者都在同一个 `libintegrated_shared_object.so` 里，但当前 Gboard 的中文拼音走的是 HMM 这一路（由 `HmmPinyinQwertyDecodeProcessor` → `iyh` → `HmmGestureDecoder` 的类引用与方案名直接证明）。

---

## 5. 待解/未验证

1. 精确空间打分公式：距离核与每位置分数已在第二轮补上（见 7.6，含伪代码与地址）；仍未解析的是“距离 → 概率/对数分”的映射函数（填 `this+0x1f4` 表的写入者）以及 `spatial_model_features` 权重文件的实际数值。
2. 方案字段的 proto 字段名：`qwerty_with_english_setting_scheme` 的字段号没有对应的 `.proto` 文本，只有二进制存放的设置；上面只对数值做了事实记录，没有把它们翻译成厂商字段名。
3. 词典/模型内部格式：已确认 `MarisaTrie`、`ForwardTokenDictionary`、`BigramModel`、TFLite `TFL3`、SentencePiece 等格式头；未逐个拆解其条目内容（如词典 weights、拼音音节表）。
4. 没有运行 APK／没有真机日志：所有结论来自静态反编译、RTTI、字符串和设置方案数据；未验证运行时哪些开关实际启用哪个设置方案、哪些动态特性下载实际加载了哪些模型。
5. 动态数据：`libpinyin_data_bundle.so` 在 `gesture_data_scheme` 中引用，但未在本 APK 的 `lib/` 中找到；应为运行期下发的数据组件，需要设备端抓取才能确认其内容。

---

## 6. 关键证据位置

- Java 反编译：
  - `jadx_out/sources/com/google/android/apps/inputmethod/libs/gestureui/AbstractGestureMotionEventHandler.java`
  - `jadx_out/sources/com/google/android/apps/inputmethod/libs/pinyin/PinyinGestureHandler.java`
  - `jadx_out/sources/com/google/android/apps/inputmethod/libs/pinyin/AbstractHmmPinyinDecodeProcessor.java`
  - `jadx_out/sources/com/google/android/apps/inputmethod/libs/pinyin/HmmPinyinQwertyDecodeProcessor.java`
  - `jadx_out/sources/com/google/android/apps/inputmethod/libs/hmmgesture/HmmGestureDecoder.java`
  - `jadx_out/sources/defpackage/hmm.java`（`h(ojl)` 中有 `nativeDecode` 调用）
  - `jadx_out/sources/defpackage/hmn.java`（`nativeCreate` 调用）
  - `jadx_out/sources/defpackage/iyl.java`（`gesture_data_scheme`、方案数组）
  - `jadx_out/sources/defpackage/iyh.java`（`nyr` 两种 QWERTY scheme 名）
- 原生：
  - 字符串/RTTI：`apk_x/` 下的 `lib/armeabi-v7a/libintegrated_shared_object.so`（用 `strings`/`c++filt` 提取）
  - 反编译输出：`dec_tsd.txt`、`dec_tsd_decode.txt`、`dec_pinyin_corr.txt`、`dec_pinyin_arb.txt`、`dec_gdi_*.txt`、`dec_decode.txt` 等
  - JNI 表：Ghidra 地址 `0x0165d998` 起（7 项）
  - `GestureDecoderManager` 类型信息：`0x164da3c` 处类型名 `N10i18n_input6engine7gesture21GestureDecoderManagerE`
  - `GestureDecoderImpl` 类型信息：`0x164db2c` 处类型名 `N10i18n_input6engine7gesture18GestureDecoderImplE`
  - `PinyinCorrectionModel`：类型名 `N10i18n_input6engine3hmm21PinyinCorrectionModelE`
  - `PinyinInitialPathArbiter`：类型名 `N10i18n_input6engine3hmm25BFSDictionaryStateDecoder24PinyinInitialPathArbiterE`
  - `TouchSpatialDecoder`：类型名 `N10i18n_input6engine3hmm19TouchSpatialDecoderE`
- 数据包：
  - `zh_CN_2026081806.zip` → 见文件列表
  - 黑盒解码后的可读内容：`schemes_pretty.txt`

---

## 7. 打分算法（二轮补做，重点）

以下为对 `keyboard::decoder` 与 `HmmEngine` 打分/束搜索关键函数的定向反编译结果。
地址为 Ghidra 地址（= 文件偏移 + 0x10000）。反编译为 C 伪代码，变量名按原样保留；
字段命名未恢复处只按 offset 描述，不臆造 proto 字段名。

### 7.1 空间分数（概率/对数概率）的产生

#### 7.1.1 线性特征打分（`SpatialModelFeatures` 的虚方法，Ghidra 0x00e3ad64）

调用路径：`0x00e3ad64(param_1=特征模型对象, param_2=当前状态/上下文, param_3, param_4=数值, param_5)`
先调用 `0x00e3abfe` 生成稀疏特征表（feature_id, weight 列表），再做线性打分：

```c
base = 0;
for ((feature_id, weight) in features) {
    // feature_value = 模型对象里的特征值数组 [+8 为起始]
    base += weight * feature_values[feature_id];
}
norm  = *(float *)(table + 0x24);        // 归一化常数（模型对象内）
coef  = *(float *)(table + 0x14);        // 系数（模型对象内）
bias  = *(float *)(param_2 + 0x38);      // 当前状态的 bias/阈值
v     = (float)param_4;
score = (base / norm) - bias - (coef * v) / norm;
```

对应反编译原文：
```c
fVar8 = DAT_00e3ae34;                     // = 0.0f (已核对数据常量)
... fVar8 += *pfVar1 * *(float *)(iVar6 + uVar4 * 4 + 8);
fVar9 = *(float *)(param_2 + 0x38);
fVar11 = *(float *)(pbVar3 + 0x14);
fVar10 = *(float *)(pbVar3 + 0x24);
return (fVar8 / fVar10 - fVar9) - (fVar11 * fVar7) / fVar10;
```
即：**稀疏特征加权和 → 除以归一化常数 → 减 bias → 再减一个线性项**。

#### 7.1.2 带截断/掩码的线性扣分（Ghidra 0x00eca208）

```c
score = *(float *)(this + 0x3c);          // 基准分
if (isnan(score) || score < 0 || symbol_masked(param2)) return 0;
x = score - *(float *)(this + 0x48) * (float)param2;
if (isnan(x) || x < 0) x = 0;
return x;
```
其中 `symbol_masked` 来自 `this+0x21c` 的 bitset。
这是“基准分 — 线性惩罚（按符号编号），下限 0/无效 0”的截断线性形式。

#### 7.1.3 多空间模型的对数域融合（Ghidra 0x00996eac）

当 `this+0xa0` 到 `this+0xa4` 之间有多个子模型（每个子模型有虚方法 `+8(param_2)` 给出分数）时：

```c
if (models.size() == 1)
    return models[0]->Score(param_2);
sum = 0.0f;
for (m : models) sum += expf(m->Score(param_2));
if (sum == 0.0f) return -INFINITY;        // 常量 0xFF800000
return logf(sum / (float)models.size());
```
即 `log(我 exp(每个模型的分数) / N)`，也就是 **log-mean-exp 集成**。
单模型时直接返回该模型分数。
（常量已核对：`0x00996f24` = 0.0f，`0x00996f28` = -INF；ENSEMBLE 为空时走下面的 fallback。）

#### 7.1.4 融合结果与 fallback（Ghidra 0x00997050）

```c
if (!models.empty()) {
    v = logmeanexp(models, k);
    if (msg != -INFINITY) return v;
}
// fallback：遍历当前状态列表，取状态各自的分数（虚方法 +0x14）
best = 0.0;    // DAT_009970d8 = 0.0f
for (state in states) {
    ok = state->vtable[+0x14](state, &f);
    if (ok && (double)f > best) best = (double)f;
}
v = (float)best;
if (!models.empty()) v += *(float *)(this + 0x78);  // 集成偏置/权重
return v;
```
即：模型集成优先（-inf 视为无效），无效时退回到状态自带分数，并在有集成时追加常量偏移。

#### 7.1.5 候选符号与空间分数的按位查表

`HmmEngine` 内部解码状态用到的两张表（Ghidra 0x00d9eaa8 / 0x009989ac）：

```c
// 0x00d9eaa8(ctx, pos, symbol)
base = ctx->+0xac;                 // 起始位置
if (pos < base) ...
idx  = pos - base;
entry = ctx->+0x80 + idx*0xc;      // 每个输入位置一条 0xc 字节记录
begin = *(int*)entry;   end = *(int*)(entry+4);
if (symbol < (end-begin)/4) return *(float*)(begin + symbol*4);
return 0.0f;

// 0x009989ac(ctx, symbol/char)
查找/懒初始化 ctx->+0x108 的映射表，返回该符号对应的候选短整数列表
```
即 **每个输入位置 -> 一组候选符号（空间分数数组）**；解码器按 (position, symbol) 查表评分。

### 7.2 HmmEngine 的束搜索状态打分

#### 7.2.1 单步状态扩展打分（Ghidra 0x00998cd8）

伪代码（`param_2`=当前状态，`param_3`=输入位置，`param_4`=候选符号，`param_6`=目标状态）：

```c
gesture_pos = (*(float *)(*(int *)(*(int *)(decoder+0x24) + 0x14) + pos*0x14 + 4) < 0.0);
if (state == target) {
    if (gesture_pos) return reject;
    if (state.symbol < 0 && sym == state.symbol2)
        score = cfg[+0x38];
    else
        score = spatial_score(decoder+0x24, pos, sym);
} else if (gesture_pos) {
    // 手势输入位置：按输入符号与状态符号是否相同给分
    c1 = lowercase(input_symbol[pos]);
    c2 = lowercase(state->+4-0x10);
    score = 0.0;                       // DAT_00998ea0 = 0.0f
    if (c1 != c2) score = cfg[+0x3c];
} else {
    score = cfg[+0x3c];
    t = spatial_score(decoder+0x24, pos, sym);
    if (score < t) score = t;          // max(配置常量, 空间分数)
}
if (input_symbol[pos] == 0x20 /* space */)
    score += cfg[+0x4c];
new = score + *(float *)(state + 0x24); // 状态累计分
if (new <= *(float *)(target + 0x30)) return reject; // 只保留更优路径
target.scored = new;
target.sym_pos  = pos;
target.sym      = sym;
return accept;
```

即在 HmmEngine 中，路径总分采用**累加式**：  
`new_score = prev_accumulated + (spatial_score 或配置常量 + 可选 space bonus)`。  
每个目标状态只保留当前最高分，低于则丢弃。

#### 7.2.2 束裁剪阈值（Ghidra 0x00998af8）

```c
// param_2 = 状态
if (state.short(0xc) < 0) return false;
s1 = state.float(0x24); s2 = state.float(0x28);
base = max(s1, s2) + state.float(0x18) + state.float(0x14);
threshold = decoder.float(0xc4) + decoder.float(0x70);
return threshold <= base;
```
即把状态的几个分项相加（最大值项 + 两项）后与 `decoder+0xc4`、`decoder+0x70` 组成的门限比较。
（0x24/0x28/0x18/0x14 的实际字段名未恢复，它们是状态里的累计分/辅助分槽位。）

#### 7.2.3 状态扩展与候选遍历（Ghidra 0x009983fc）

这段是束搜索主循环（按 `param_3` 分型）：

1. 先做初筛：`max(state.s9, state.s10) + state.s6 + state.s5 < config.c4 + config.c6c` → 直接 return（剪掉）；
2. 当 `param_3 == 2`：取 `fVar10 = FUN_00998c0c(...)`（即当前位置的 spatial score）；与配置 `*[+0x40]` 比较后写入新状态：  
   `newScore = fVar10 + max(state.s9, state.s10)`，并记录 `(short)param_2`（位置）；
3. 当 `param_3 == 0`：计算 `bVar20 = (config.c4 + config.c70 <= max(...) + ...)`；  
4. 随后遍历状态中的子项 `piVar18`（每项 0x20 字节）：
   - 若该输入位置标记为 **gesture 模式**（`<0`）：把当前位置输入字符与子项字符比较，相同/不同走不同分支，并调用 `0x0099764c` 进行下一步；
   - 否则（非 gesture 模式）：调用 `0x009989ac` 取当前位置的**候选符号列表**，对每个候选 `iVar7`：
       `fVar10 = 0x00d9eaa8(ctx, pos, iVar7)`（查空间分）；  
       低于阈值 `*[+0x40]`/条件不满足则丢弃；满足则 `0x00998cd8(...)` 扩展状态；
   - 特判：`iVar14 == 0x2d ('-') || iVar14 == 0x27 ('\'')` 时再加一个配置惩罚常量 (配置 `+0x34`) 后递归扩展（候选词/撇号分支）；
   - 必要时以 `param_3=1` 递归调用自己（`0x009983fc(...,1,&local_70,...)`）。

这一段把**空间分布候选 + 词典/状态转换 + 语言模型跳转**合成一条束搜索路径。

### 7.3 手势模式的分数归一化（DecoderSession，Ghidra 0x00994308）

在 `keyboard::decoder::DecoderSession` 的大函数里，检测到 **gesture 模式** (`*(char*)(this+0x24) == 1`) 时会先做一次分数归一化：

```c
w = cfg.float(0x38);  cap = cfg.float(0x34);
for (candidate in group) {
    add = w;
    if (candidate.value > cap)
        add = w * (candidate.value / cap);
    candidate.accum1 += add;   // +0xc
    candidate.accum2 += add;   // +0x14
}
```
即：**超过阈值 cap 的候选分数按 `w * value / cap` 缩放后再加到两个累计分槽位**，防止单个超长/大分路径把整段分数拉偏。
非 gesture 模式则走另一分支：把输入按 code point 分词，与候选做匹配/编辑并叠加惩罚分。

### 7.4 把“触摸点 → 候选键”接起来的关键线索

- `FeatureBasedSpatialModel`（RTTI `N8keyboard7decoder24FeatureBasedSpatialModelE`，vtable 24 项）内部有两个关键入口：
  - `0x00ec9974`：按 (输入位置, 候选符号) 查**每位置符号分数数组**，做符号编号重映射后返回 float；
  - `0x00eca208`：上述**截断线性扣分**；
  - `0x00c083c6` / `0x00c081bc`：前者取特征值，后者调用子模型（`this+0x26c`，虚方法 `+8`）对候选打分，并与 `0x00ec9974` 的基准分取 `max`（子模型返回 NaN/特殊值时回退基准分）；
  - vtable 里的 `0x00cfea8c` 为 `Reset`（清空 cache/特征/哈希表），`0x00d0ea8c` 是内部清理；
- `Traditional`/神经网络路径（`TntSpatialModel`）当前 **未在 zh_CN 手势数据包里看到 TNT 模型数据**，但 `SpatialModelFeatures` 提供了基于**命名特征**的线性模型实现（见 7.1.1）；
- 还有一个基于 `hypotf`/`logf` 的几何距离/对数打分器（Ghidra 0x00ce47f4，附近 `0x00ce4xxx` 代码），它以 `hypotf(dx, dy) < threshold * weight` 作门限、用 `logf` 做对数变换；与上面的 HMM 空间查表配合使用。具体在 touch→key 的哪一步调用其 `param_4`（状态/候选表）尚未完全命名。

### 7.5 本轮到公式级的确信点 vs 仍缺的部分

**已由反编译确认 :**
- 线性特征打分公式（7.1.1）、截断线性扣分（7.1.2）、log-mean-exp 模型集成（7.1.3/7.1.4）；
- 每位置候选符号分数表结构及查表函数（7.1.5）；
- HMM 束搜索单步扩展的累加评分、space 加分、状态最优值替换（7.2.1）；
- 束阈值比较式（7.2.2）与状态扩展主循环流程（7.2.3）；
- 手势模式下的 `w*value/cap` 分数归一化（7.3）。

**仍缺/不能当结论的部分 :**
- 空间距离核本身已不再是缺口：`0x00ccf60c`（带 padding 的欧氏距离 + 封顶）与 `0x00ed108c`（每个位置取窗口内最小归一化距离）已恢复，见 7.6。
- `this+0x1f4` 每位置分数表的填充者（距离→概率/对数分的映射）尚未定位；
- `SpatialModelFeatures` 具体使用哪些命名特征、zh_CN 对应权重，以及 `spatial_model_features` 权重文件的 mmap 格式与数值；
- 配置数值块中字段号与上述 offset 常量的对应关系未恢复，只能确定它们来自 `zh_pinyin` 子解码器设置；
- 未运行验证，以上是静态反编译结论。

---

### 7.6 空间分数：从触摸点到键的距离核（本轮补，函数级）

本节补上 7.5 里标为“仍缺”的那一环：`FeatureBasedSpatialModel` 的每位置每符号分数到底怎么从触摸点算出来。

#### 7.6.1 调用链（已用 vtable + 交叉引用确认）

- `SpatialDistanceV4FeatureProducer`：RTTI 名在文件 0x00344968，typeinfo 0x016975c4，vtable 0x016975a8（Thumb 槽值低位为 1）。槽 [3]=0x00cf0160（返回 1）、[4]=0x00ed0da4、[14]=0x00ed137c。
- `0x00ed0da4`（vtable 槽 [4]）→ 两次调用 `0x00ed108c`，把结果按两个特征名塞进特征表（名字片段由 0xbd/0xbe 起始构造）。
- `0x00ed108c` 是核心：输入“候选符号数组 + 窗口半径”，输出“每个符号一个 float 的几何分数”。
- `0x00ed108c` 内对每个触摸点调用 `0x00ccf60c`（单点→键的距离核），键几何由 `0x00ccf71c` 按符号查出。
- 交叉引用核对：`0x00ed108c` 的调用者只有 `0x00ed0da4`（2 处，0x00ed0ddc / 0x00ed0e02）；`0x00ccf60c` 的调用者只有 `0x00ed108c`（0x00ed11b6）。这是一条闭合链，不是猜测。

#### 7.6.2 距离核（`0x00ccf60c`，参数：touch, key, ctx, cap）

```c
float dist(touch, key, ctx, cap) {
    kx = *(float*)(key + 0x18);          // 键中心 x
    ky = *(float*)(key + 0x1c);          // 键中心 y
    tx = *(float*)(touch + 0x24);        // 触点 x
    ty = *(float*)(touch + 0x28);        // 触点 y

    dx = tx - kx;
    if (key.flags(+8) bit4 && *(float*)(ctx + 0x24) < *(float*)(key + 0x20)) {
        pad = (*(float*)(key + 0x20) - *(float*)(ctx + 0x24)) * 0.5f;   // (键宽 - 上下文宽)/2
        dx  = max(fabs(tx - kx) - pad, 0.0f);      // 反编译里是 max(±(dx)-pad) 再截 0
    }
    dy = ty - ky;
    if (key.flags bit5 && *(float*)(ctx + 0x28) < *(float*)(key + 0x24)) {
        pad = (*(float*)(key + 0x24) - *(float*)(ctx + 0x28)) * 0.5f;   // (键高 - 上下文高)/2
        dy  = max(fabs(ty - ky) - pad, 0.0f);
    }
    d = sqrtf(dx*dx + dy*dy);            // 反编译为 SQRT
    if (d > cap) d = cap;                // cap 由调用方传入
    return d;
}
```

要点：
- 就是**带矩形内缩惩罚的欧氏距离**（不是高斯、不是 log）：键允许外扩时先减去 `(键尺寸 - 上下文尺寸)/2` 的 padding，再取范数，最后封顶。
- 调用方传 `cap = 0x4D800000 = 2.68435456e8`，同时作为“无得分”初值。

#### 7.6.3 每位置分数（`0x00ed108c`）

```c
void per_symbol_scores(out, this, symbols, n_symbols, window_radius) {
    touches = this + 0x260;  touches_end = this + 0x264;   // 触点数组
    out.resize(n_symbols);
    for (i = 0; i < n_symbols; i++) {
        key = lookup_key_geometry(this, symbols[i]);       // 0x00ccf71c；失败则 out[i] = 常量(0x003449ac)
        best = 0x4D800000;                                  // 2.68435456e8
        lo = max(i - window_radius, 0);
        hi = min(i + window_radius + 1, n_touches);
        for (k = lo; k < hi; k++) {
            d = dist(touches[k], key, ctx, 0x4D800000);
            d = d / *(float*)(unit + 0x54);                 // 尺度归一化（scale 字段）
            if (d < best) best = d;
        }
        out[i] = best;
    }
}
```

即：**位置 i、符号 s 的空间分 = 在触点窗口 [i−R, i+R] 内，到键 s 的归一化最小距离**，R 由调用参数给出，尺度取输入单元对象 `+0x54` 的 float。

#### 7.6.4 与已有 7.1/7.2 的衔接

- 每位置符号分数组的读取：`0x00c083c6` = `*(*(*(this+500) + pos*4) + sym*4)`（表是“每位置一条 float 数组”）。
- 最终分数：`0x00c081bc` = `max(表查分(0x00ec9974), SpatialModelFeatures 线性分)`；线性分仍是 7.1.1 的 `score = base/norm − bias − coef·value/norm`。
- 截断线性扣分 `0x00eca208`：`score = max(0, base − weight·symbol_index)`。

#### 7.6.5 本节仍缺（下一步）

1. `this+0x1f4` 这张“每位置 float 数组”表由哪个函数填充（即“距离 → 概率/对数分”的映射：取负、指数或查表），本轮只在读端确认结构。
2. `SpatialModelFeatures` 实际使用的特征名集合与权重：名字由 `0x00eb9070` / `0x00eb90fc`（含 "spatial_model_score"、"spatial_score" 字符串引用）按“编辑类型（SAME/INSERTION/OMISSION/TRANSPOSITION/SUBSTITUTION/COMPLETION…，表在 0x168aa1c）+ 数值参数”拼接；权重来自 mmap 的 `spatial_model_features` 模型文件（字符串 `Failed to mmap spatial model features from `、`keyboard.spatial_model.AdapterSetting`），文件未随 zh_CN 包下发，需要设备侧或下载包才能取数值。
3. 尺度字段 `unit+0x54` 的语义（键宽 / 键距 / 自适应缩放），以及 `UpdateGestureScale`（`GestureAdaptiveScaleParams`）如何调整它。
