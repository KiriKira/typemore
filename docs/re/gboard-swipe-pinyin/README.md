# Gboard 滑动输入（拼音）逆向记录

给 Typemore 滑动输入实现做参考的静态逆向笔记：Gboard 18.8.4 的 Glide Typing 在拼音场景下怎么把
触摸轨迹变成候选分。

## 被测对象

| 项目 | 值 |
|---|---|
| APK | `com.google.android.inputmethod.latin` 18.8.4.1022711984-release-armeabi-v7a（versionCode 176125093） |
| APK SHA-256 | `319984edf803ad861917247e308b75b538658f14c8bab7922cc2a7098feecad7` |
| native 库 | `lib/armeabi-v7a/libintegrated_shared_object.so`（ELF32 ARM，24.6 MB） |
| 拼音数据包 | `zh_CN_2026081806.zip`（`gstatic.com/android/keyboard/hmmpack/`，71 个文件） |
| 工具 | androguard、jadx 1.5.1、Ghidra 12.1.4（headless，脚本见 `scripts/`） |

只做静态分析，没有运行 APK，也没有连设备。

## 结论摘要

- 滑动输入不再走 AOSP LatinIME 的 `GestureRecognizer`，而是 Google 内部的 **i18n_input engine**：
  Java 层 `PinyinGestureHandler` 采集触摸序列 → `HmmGestureDecoder.nativeDecode` → 原生
  `gesture::GestureDecoderManager` 按 setting scheme 建子解码器（`zh_pinyin`），叠加
  `TouchSpatialDecoder` / `BFSDictionaryStateDecoder` / `ViterbiDecoder` / `TokenDecoder` /
  `PinyinCorrectionModel` / `PinyinInitialPathArbiter`，结果再注入中文拼音 HMM 引擎。
- **空间分数 = 命名特征的线性模型**，不是高斯：
  `score = base/norm − bias − coef·value/norm`（Ghidra `0x00e3ad64`）。
- 多个空间模型按 **log-mean-exp** 融合（`0x00996eac`）：`log(mean(exp(score_i)))`。
- **距离核**（`0x00ccf60c`）：带矩形内缩的欧氏距离，`d = hypot(max(|t.x−k.x|−padX,0), max(|t.y−k.y|−padY,0))`，
  `pad = (键尺寸 − 上下文尺寸)/2`，封顶 `2.68435456e8`。
- **每位置分数**（`0x00ed108c`）：窗口 `[pos−R, pos+R]` 内到该键的**最小归一化距离** `d/scale`。
- HMM 束搜索单步：`score = max(配置常量, 空间分)`，空格加分，路径分逐位累加，每个状态只留最优。
- 手势模式另有 `w·(value/cap)` 归一化（`0x00994308`）。

完整推导、函数地址与伪代码见 [`Gboard_swipe_pinyin_RE.md`](Gboard_swipe_pinyin_RE.md)。

## 目录

- `Gboard_swipe_pinyin_RE.md` — 主报告（7 节，含 Java 层、原生层 RTTI、解码栈、打分公式）
- `scripts/` — Ghidra headless 脚本（反编译、RTTI→vtable 恢复、字符串交叉引用、常量 store 扫描）
- `evidence/` — 关键函数的反编译输出，文件名对应 `dec_*.txt`（报告里按名引用）

## 复现

```bash
export JAVA_HOME=/path/to/jdk-21
analyzeHeadless <proj_dir> <proj_name> -import <libintegrated_shared_object.so>      # 首次，分析较慢
analyzeHeadless <proj_dir> <proj_name> -process libintegrated_shared_object.so -noanalysis \
  -scriptPath scripts -postScript ForceDecomp.java ed0da5 ed137d                    # 后续按需
```

- 该库已 strip，vtable 靠 RTTI 字符串做指针字扫描恢复（`DumpVtable3.java`）。
- ARM 槽值末位为 1（Thumb），反汇编前 `& ~1`；未分析区域先强制 Thumb 反汇编再 `createFunction`
  （`ForceDecomp.java`），否则 Ghidra 只会报 `createFunction failed`。
- Ghidra 只给自己的 `println` 打 `INFO  <Script>.java> ` 前缀，伪代码是裸行——过滤日志时按
  `=== FUNC` / `=== target` 分块，不要按前缀筛。

## 范围与限制

- 全静态：无真机日志、无运行时验证；哪些设置开关实际生效、动态下发的数据是否加载均未验证。
- 仍缺：`this+0x1f4` 每位置分数表的写入者（距离 → 概率/对数分的映射）；
  `spatial_model_features` 权重文件的格式与数值（走 mmap，未随 `zh_CN` 包下发）；
  setting scheme 字段号与 proto 字段名的对应。
- 报告里的 offset/常量均为事实记录；未能命名处按 offset 描述，不臆造字段名。

## 声明

本文是互操作性研究的分析记录，不含 Google 的源代码、二进制或数据文件；伪代码为反编译产物，
仅供理解算法。使用前请自行评估所在司法辖区与许可条款的约束。
