# 词典怎么来的

词典压缩后放在 `app/src/main/assets/dict/`：每个切成 26 MB 一段再用 xz 压，手机上可以几段一起解。`index` 记着原始大小和校验值，内容没变的词典在应用更新后不会重新解压。

```bash
scripts/dict.sh unpack 目录   # 得到 zh.bin moe.bin jp.bin en.bin ja.bin
scripts/dict.sh pack 目录     # 重新生成之后压回应用里，没变的不会重压
```

下面是从原始数据重新生成它们的步骤。以下命令假定 `$W` 是工作目录，`T=engine/target/release/typemore-tools`（`cd engine && cargo build --release -p typemore-tools`）。

## 1. 原始数据

| 放到 | 来源 | 许可证 | 用途 |
|---|---|---|---|
| `$W/raw/rime-ice/` | https://github.com/iDvel/rime-ice （main 分支） | GPL-3.0 | 中文主词库、读音、表情对应、中英混输词 |
| `$W/raw/moe/moegirl.txt` | `fcitx5-pinyin-moegirl` 包里的 `moegirl.dict`，用 `libime_pinyindict -d` 转成文本 | CC BY-NC-SA 3.0 | 二次元词库 |
| `$W/raw/arch/x_zhwiki/` | Arch 的 `rime-pinyin-zhwiki` 包，只用其中的 `web-slang` | CC BY-SA 4.0 / GFDL | 网络用语 |
| `$W/raw/wd/*.tsv` | 在该目录里运行 `data/scripts/wikidata_places.sh`、`wikidata_kinds.sh` | CC0 | 日本地名、车站、市町村、店名、企业、人名、作品 |
| `data/curated/japan_life_zh.txt` | 手工整理（在本仓库里） | GPL-3.0-or-later | 在日本生活常用词 |
| `data/curated/japan_ja_*.tsv`、`japan_more.tsv` | 手工整理（在本仓库里） | GPL-3.0-or-later | 店名、地名、人名、作品名和日常用词的日文写法，以及打哪些中文说法和罗马字能找到它们 |
| `$W/raw/mozc/` | https://github.com/google/mozc 的 `src/data/dictionary_oss/` 等 | BSD-3-Clause 等 | 日语词典、连接代价 |
| `$W/raw/en/aosp.txt` | AOSP LatinIME 的 `en_US_wordlist.combined.gz` | Apache-2.0 | 英语词表 |

语料只用来统计词频和相邻词频，原文不进词典：LCCC（对话）、OpenSubtitles 2018（中、英）、Zhihu-KOL 前两份、中文维基百科 20231101 第 4 份、萌娘百科 2505 存档。
地址都在 `data/corpus_urls.txt`。

## 2. 中文

```bash
pip install OpenCC==1.4.2 pypinyin==0.56.0 pyarrow==27.0.0
data/scripts/extract_corpus.py lccc   $W/raw/corpus/lccc_large.jsonl.gz $W/txt/lccc.txt
data/scripts/extract_corpus.py subs   $W/raw/corpus/subs_zh.txt.gz      $W/txt/subs.txt
data/scripts/extract_corpus.py parquet $W/raw/corpus/zhihu0.parquet     $W/txt/zhihu0.txt
data/scripts/extract_corpus.py parquet $W/raw/corpus/zhihu1.parquet     $W/txt/zhihu1.txt
data/scripts/extract_corpus.py parquet $W/raw/corpus/wiki_zh3.parquet   $W/txt/wiki.txt
data/scripts/extract_corpus.py moe    $W/raw/corpus/moe.tar.gz          $W/txt/moe.txt
data/scripts/make_t2s.py $W/t2s.tsv
data/scripts/prep_zh.py $W/raw data/curated $W/zh_lex.tsv
(cd $W/txt && $T lm $W/zh_lex.tsv $W/t2s.tsv $W/lm/zh lccc.txt:3 subs.txt:4 zhihu0.txt:2 zhihu1.txt:2 wiki.txt:1 moe.txt:1)
MIN_TENCENT=0 PRUNE=24 $T build-zh $W/zh_lex.tsv $W/lm/zh.uni.tsv $W/lm/zh.bi.bin $W/raw/rime-ice/opencc/emoji.txt zh.bin moe.bin
```

`zh.bin` 和 `moe.bin` 必须分开：雾凇是 GPL-3.0，萌娘词条是 CC BY-NC-SA（非商用），两者不能合进同一个文件再分发。
只有萌娘才有的词放进 `moe.bin`，运行时叠在 `zh.bin` 上一起查；文件不在也能用。

`PRUNE` 越大词典越小：24 是 103 MB，80 是 52 MB，200 是 41 MB。打字时常驻的内存几乎不变，变的是整句的准确率。

`lm` 会把约三千分之一的句子留出来不参与统计（`zh.held.txt`），`data/scripts/make_eval.py` 用它们生成评测集。

## 3. 英文和日文

```bash
data/scripts/extract_corpus.py subs $W/raw/corpus/subs_en.txt.gz $W/txt/subs_en.txt
$T build-en $W/raw/en/aosp.txt $W/txt/subs_en.txt en.bin $W/raw/rime-ice/en_dicts/en.dict.yaml $W/raw/rime-ice/en_dicts/en_ext.dict.yaml
$T build-ja $W/raw/mozc ja.bin
```

## 4. 打中文时出日文

```bash
data/scripts/check_ja.py                                   # 检查手工整理的表：格式、重复、繁简、缺读音
data/scripts/make_jp.py $W/raw data/curated $W/jp.tsv      # 手工表在前，其余来自 Wikidata 的日中对照和 mozc 的读音
$T build-jp $W/jp.tsv zh.bin jp.bin
engine/target/release/examples/misfire 词典目录 评测.tsv   # 开和关各打一遍：平时打中文有没有被抢
```

表里三栏：日文写法（最常用的在前）、中文说法、罗马字。
中文说法前面的记号：不加 = 日文排在这个词前面；`~` = 这个词平时另有意思，日文排在它后面；`-` = 一般的词，打拼音不出日文，只能打罗马字（打 keai 的人要的是可爱）。
罗马字前面的 `~` = 正好也是常见拼音，中文在前；`!` = 即使如此日文也在前。没有标的，生成时会对照 `zh.bin` 自动让开常用词。

## 5. 评测

评测句有两份：`make_eval.py` 从留出来的训练语料里取，`review_eval.py` 从 snownlp 自带的商品评论里取（句子不进仓库，用法写在脚本开头，同样的输入总是得到同样的 6000 句）。改权重或解码之前和之后各跑一遍，后者更能看出对没见过的文字是变好还是变坏。

`data/curated/mixed_eval.tsv` 是自己写的 50 句中英混排，只用来看整句夹英文；调它的代价时要同时看上面两份有没有变差。`PLAIN=1` 关掉整句夹英文，`USED=句子` 先让引擎学过这些句子。只为提速的改动，前后各跑一遍 `SUM=1`：它给每次按键之后的全部候选算一个校验和，两次应当相同。

`exact` 是首选整句全对的比例，`top3`、`top5` 是整句出现在前几个候选里的比例，`effort` 是选出整句的平均代价：选一次算 1，每个排在前面的候选算 0.1。

```bash
$T eval-zh zh.bin $W/eval/chat.tsv full        # full t9 flypy zrm mspy sogou abbr
SLIP=wrong $T eval-zh zh.bin $W/eval/review.tsv full   # 每句随机错一个键；还有 swap drop extra
$T eval-tap zh.bin $W/eval/chat.tsv 0.3 0.38   # 落点散布 0.3 个键宽；加 WALK=1 用走路时的容错
$T eval-glide DICTDIR words.tsv normal         # 模拟的滑动轨迹，词表用 glide_eval.py 生成，见 docs/glide.md
cargo run --release -p typemore-core --example footprint -- DICTDIR $W/eval/chat.tsv
```

二元组按词表里的行号引用词。只想加几个词、不重新训练时，新词必须加在 `zh_lex.tsv` 末尾；插在中间会让后面的词全部错位，`build-zh` 会检查并拒绝。
