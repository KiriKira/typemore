# 引擎优化清单

对照 Rime（librime）和 Fcitx5（libime、fcitx5-chinese-addons）的整个版本历史，列出 Typemore 引擎还可以加的优化。原则：借鉴思路，不搬实现；每一项都要量过，首选准确率不能降，每键耗时不能明显变长。

状态：✅ 已实现，⬜ 还没做。

## 先做的

| 状态 | 优化 | 原来的表现 | 前人怎么做 |
|---|---|---|---|
| ✅ | 1. 真正的整句多候选 | 每个位置、每个末词只留一条最好的前文，差别在句子前半段的整句就丢了。`tadeshoujihuaile` 只有“他的手机坏了”，没有“她的手机坏了” | libime 一直有回溯式多候选，[1.1.16 又提速](https://groups.google.com/g/fcitx-dev/c/0s5WelfwsrM)；librime [1.17](https://newreleases.io/project/github/rime/librime/release/1.17.0) 起支持多个整句 |
| ✅ | 2. 补全词跟着学习记录排 | `zhiyuan` 选“志愿者”，连选两次仍排第五：补全只看词典词频，自造词也补不出来 | librime [1.11](https://newreleases.io/project/github/rime/librime/release/1.11.0) 给用户词典加了词语预测 |
| ✅ | 3. 选错后马上退格，撤销这次学习 | 误选一次“公鸡”，“我们要攻击他们”会变成“我们要公鸡他们”，退格只删字 | librime [先缓存新词，下一次输入开始才存](https://src.opensuse.org/pool/librime/src/branch/factory/librime.changes) |
| ✅ | 4. 整句里夹英文 | 只有整串都是英文时才出英文。`womenqukfc` 出“我们去开封菜” | libime [1.1.15](https://groups.google.com/g/fcitx-dev/c/n6E3W5zK4Mc) 的拼音词典可以收英文字母 |
| ✅ | 5. 学习记录留备份 | 用户文件坏掉一个比特，学过的词全部归零 | librime 0.9.2 起自动恢复损坏的用户词典 |
| ✅ | 6. 固定的评测集 | 评测工具有了，但没有不属于训练语料的评测句子 | librime 1.19 新增 `rime_bench` |
| ✅ | 7. 数字后面的标点用半角 | 打 3 再点句号得到“3。” | librime [1.13](https://newreleases.io/project/github/rime/librime/release/1.13.0) 加了数字分隔符转换 |
| ✅ | 14. 保存学习记录不占用打字线程 | 整个文件重写并同步到磁盘，和按键处理在同一线程；词表满时约 1.1 MB | librime 1.2.9 起用 LevelDB 逐条写入 |

对照 [librime-js-plugin 0.4.0](https://github.com/WhiredPlanck/librime-js-plugin/releases/tag/v0.4.0) 加的：

| 状态 | 优化 | 原来的表现 | 前人怎么做 |
|---|---|---|---|
| ✅ | 15. 记住选过的英文 | 打中文时选 `game`，选多少次都排第四 | 候选经过加工也不能丢掉“身份”，否则选了学不到 |
| ✅ | 16. 整句只对前半段时，先留下前半段 | 只能从头一个词一个词选过去。只看首选错的句子，全拼平均要选 2.11 次，留下前半段后是 1.83 次 | 示例 `partial_commit` 按音节边界切开 |
| ✅ | 17. 引擎出错不连累键盘 | 引擎内部一出错，整个键盘进程退出 | 脚本出错时退回原来的候选 |
| ✅ | 18. CI 检查准确率和速度 | 评测靠手动跑 | `run-benchmark.py --check` 对照基线 |

## 之后再做

| 状态 | 优化 | 现状和理由 | 参考 |
|---|---|---|---|
| ✅ | 8. 拼音打到一半可以回去改 | 组字时移动光标，会把拼音原样上屏。长句前面错一个字母，只能一路删回去。要动界面 | librime 1.2；fcitx5-chinese-addons 5.0.14 |
| ⬜ | 9. 学习强度不随使用时间变 | 用户词概率除以累计总量，新用户选一次就很强，老用户就弱：模拟的老用户选一次后 91/106 排到第一，两次 97/106 | libime 1.1.3、[1.1.18](https://groups.google.com/g/fcitx-dev/c/1FjQXNTzIgw) |
| ✅ | 10. 更强的语言模型 | 首选错的句子里一半只错一个字，原来只看前一个词。现在主解码里直接用值得留的三词组合、词类（没见过的两个词按它们的类估计）和句末概率，语料也多了几倍（见 `data/README.md`），不加训练好的模型。商品评论首选 69.4% → 75.5%，微博 65.1% → 69.8%，九宫格 +8.4 点，小鹤双拼 +5.9 点，一次只打一到三个字 +1.4 点，数字后面 +13 点；安装包反而小 2.3 MB，每键耗时的中位数多 3～11%，p95 多 8～21% | libime 用三元模型 |
| ⬜ | 11. 以词定字 | 打“橡木”只要“橡”，现在要翻单字 | fcitx5-chinese-addons 5.1.5 |
| ⬜ | 12. 更多双拼方案 | 现在是小鹤、自然码、微软、搜狗 | libime 1.1.15 加了 GB/T 34947-2017 |
| ⬜ | 13. 用拼音打符号 | `beita` 出不来 β，可以沿用词语对应表情的那张表 | fcitx5-chinese-addons 5.1.16 |

还没定要不要做：用笔画或拆字找生僻字、多台设备同步学习记录。

## 已经有的

误触纠错（全拼、双拼，还用上了手指落点）、[按字母解释轨迹的滑动输入](glide.md)、模糊音、接着光标前的文字联想、屏蔽词、隐私输入框不学习、打错一处后仍能接上后面的句子。

## 不必照搬的

- 缓存、并行编译这类提速：速度不是瓶颈。
- 云拼音：除了翻译不联网，加了会破坏这一点。
- Rime 的方案配置语言和插件：那是给多种输入方案用的平台。

## 来源

- librime-js-plugin：[设计说明](https://github.com/WhiredPlanck/librime-js-plugin/blob/v0.4.0/doc/design.zh-CN.md)、[性能基线](https://github.com/WhiredPlanck/librime-js-plugin/blob/v0.4.0/doc/benchmark.zh-CN.md)
- librime：[版本记录](https://src.opensuse.org/pool/librime/src/branch/factory/librime.changes)，1.11 到 1.19 的[发布说明](https://newreleases.io/project/github/rime/librime/release/1.19.0)
- libime：[版本记录](https://src.opensuse.org/pool/libime/src/branch/factory/libime.changes)、[原理一](https://www.csslayer.info/wordpress/fcitx-dev/libime-intro-1/)、[原理二](https://www.csslayer.info/wordpress/fcitx-dev/libime-intro-2/)
- fcitx5-chinese-addons：[版本记录](https://build.opensuse.org/projects/M17N/packages/fcitx5-chinese-addons/files/fcitx5-chinese-addons.changes?expand=0)
- Fcitx5：[发布说明](https://github.com/fcitx/fcitx5/releases)
