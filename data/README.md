# 词典怎么来的

词典压缩后放在 `app/src/main/assets/dict/`：每个切成 26 MB 一段再用 xz 压，手机上可以几段一起解。`index` 记着原始大小和校验值，内容没变的词典在应用更新后不会重新解压。

```bash
scripts/dict.sh unpack 目录   # 得到 zh.bin moe.bin jp.bin en.bin ja.bin hant.bin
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

语料只用来统计词频和相邻词频，原文不进词典。地址都在 `data/corpus_urls.txt`。

| 文件 | 来源 | 许可证 | 权重 |
|---|---|---|---|
| `lccc` | [LCCC](https://huggingface.co/datasets/silver/lccc) large，网上的对话 | MIT | 3 |
| `subs` | [OpenSubtitles 中英对照](https://huggingface.co/datasets/FradSer/OpenSubtitles-en-zh-cn-20m)的中文一侧 | MIT | 4 |
| `zhihu0` 到 `zhihu4` | [Zhihu-KOL](https://huggingface.co/datasets/wangrui6/Zhihu-KOL) 的五份 | 未注明 | 2 |
| `wiki` | 中文维基百科 20231101 第 4 份 | CC BY-SA 3.0 / GFDL | 1 |
| `moe` | 萌娘百科 2505 存档 | CC BY-NC-SA 3.0 | 1 |
| `baike` | [baikeqa_zh](https://huggingface.co/datasets/shaowenchen/baikeqa_zh)，百科问答 | 未注明 | 2 |
| `webtext` | [webtextqa_zh](https://huggingface.co/datasets/shaowenchen/webtextqa_zh)，社区问答 | 未注明 | 2 |
| `douban` | [ChineseDialogue](https://huggingface.co/datasets/TingchenFu/ChineseDialogue) 的豆瓣对话 | Apache-2.0 | 3 |
| `c4_0` 到 `c4_7` | [chinese-c4](https://huggingface.co/datasets/shjwudp/chinese-c4) 96 份里的前 8 份，网页 | CC BY 4.0 | 1 |

前五种（`zhihu` 只用前两份）给 `lm` 统计词频，`build-zh` 用它们定每个词单独出现的代价；全部给 `count-zh` 和 `lm-zh`，整句打分用的就是这一步的结果。

## 2. 中文

```bash
pip install OpenCC==1.4.2 pypinyin==0.56.0 pyarrow==27.0.0 zstandard==0.26.0
data/scripts/extract_corpus.py lccc    $W/raw/corpus/lccc_large.jsonl.gz $W/txt/lccc.txt
data/scripts/extract_corpus.py moe     $W/raw/corpus/moe.tar.gz          $W/txt/moe.txt
data/scripts/extract_corpus.py douban  $W/raw/corpus/douban.jsonl        $W/txt/douban.txt
for f in subs zhihu0 zhihu1 zhihu2 zhihu3 zhihu4 wiki baike webtext; do data/scripts/extract_corpus.py parquet $W/raw/corpus/$f.parquet $W/txt/$f.txt; done
for i in 0 1 2 3 4 5 6 7; do data/scripts/extract_corpus.py c4 $W/raw/corpus/c4_$i.jsonl.zst $W/txt/c4_$i.txt; done
data/scripts/make_t2s.py $W/t2s.tsv
data/scripts/prep_zh.py $W/raw data/curated $W/zh_lex.tsv
(cd $W/txt && $T lm $W/zh_lex.tsv $W/t2s.tsv $W/lm/zh lccc.txt:3 subs.txt:4 zhihu0.txt:2 zhihu1.txt:2 wiki.txt:1 moe.txt:1)
MIN_TENCENT=0 PRUNE=24 $T build-zh $W/zh_lex.tsv $W/lm/zh.uni.tsv $W/lm/zh.bi.bin $W/raw/rime-ice/opencc/emoji.txt $W/base.bin moe.bin
data/scripts/review_eval.py snownlp-0.12.3/snownlp/sentiment $W/eval/review.tsv     # 见第 6 节
data/scripts/weibo_eval.py $W/raw/corpus/weibo_senti_100k.csv $W/eval/weibo.dev.tsv $W/eval/weibo.tsv
(cd $W/txt && $T count-zh $W/base.bin $W/t2s.tsv $W/counts $W/eval/review.tsv,$W/eval/weibo.tsv,$W/eval/weibo.dev.tsv \
  lccc.txt subs.txt douban.txt zhihu{0,1,2,3,4}.txt:d wiki.txt:d moe.txt:d baike.txt:d webtext.txt:d c4_{0,1,2,3,4,5,6,7}.txt:d)
$T lm-zh $W/base.bin $W/counts zh.bin lccc:3 subs:4 zhihu0:2 zhihu1:2 zhihu2:2 zhihu3:2 zhihu4:2 wiki:1 moe:1 baike:2 webtext:2 douban:3 \
  c4_0:1 c4_1:1 c4_2:1 c4_3:1 c4_4:1 c4_5:1 c4_6:1 c4_7:1
```

`zh.bin` 和 `moe.bin` 必须分开：雾凇是 GPL-3.0，萌娘词条是 CC BY-NC-SA（非商用），两者不能合进同一个文件再分发。
只有萌娘才有的词放进 `moe.bin`，运行时叠在 `zh.bin` 上一起查；文件不在也能用。

`count-zh` 按 `base.bin` 里的词切分全部语料（十七亿个词，4 核约 3 分钟；文本 14 GB，统计结果 19 GB），数出每个词、每两个词和每三个词连着出现的次数。
带 `:d` 的语料里，十个字以上的同一行只算一次（网页和问答里转载很多）。评测句的前八个字出现过的行整行不算，免得评测时考的是背过的句子。
约三千分之一的行留出来不参与统计（`$W/counts/NAME.held`），`data/scripts/held_eval.py $W/counts 目录` 用它们按文体生成调权重用的评测句。

`lm-zh` 把 `base.bin` 里除语言模型之外的部分原样抄过来（4 核约 3 分钟，约 13 GB 内存），语言模型换成：

- 两个词的组合：只留有用的（`PAIRS`，默认 100：出现次数乘以它比退回到单个词时多出的对数概率，要超过这个数），其余的退回到单个词。
  退回时用的是单个词在没留下的组合里剩下的次数，不是它的总次数：总在固定搭配里出现的词，单独接在别的词后面时就不那么常见。
- 三个词的组合：同样只留有用的（`TRIPLES`，默认 200，比的是退回到两个词时），它们说明了的次数不再算给两个词的组合。
- 词类（`CLASSES`，默认 512）：按前后都是什么词把词分成类，作为前一个词和作为后一个词分开分。没见过的两个词的组合，按两个类连着出现比单独出现多多少调整。
- 数字后面接什么词：单独数，不算进别的统计（12 岁、3 个；句子几乎不会以“岁”开头）。字母和假名后面当作不知道前面是什么。
- 每个词后面句子结束的概率，整句候选排序时算进去。打字的人也可能只是停一下（`PAUSE`，一成），所以不会全信它：全信的话，一次只打一到三个字时首选会掉 1.2 个百分点。

`PAIRS` 和 `TRIPLES` 越大词典越小。默认值下语言模型约 60 MB，和以前 `PRUNE=24` 的二元组差不多大，压进应用后反而小 2.3 MB。

`lm` 会把约三千分之一的句子留出来不参与统计（`zh.held.txt`），`data/scripts/make_eval.py` 用它们生成评测集。

## 3. 繁体中文

全部来自原本就用繁体写的资料，不从简体转换：转换会把“软件”变成“軟件”而不是“軟體”，一对多的字也会错。

| 放到 | 来源 | 许可证 | 用途 |
|---|---|---|---|
| `$H/raw/libchewing-data/` | https://github.com/chewing/libchewing-data | LGPL-2.1-or-later | 词、注音读音 |
| `$H/raw/mcbopomofo/` | https://github.com/openvanilla/McBopomofo | MIT | 词、注音读音 |
| `$H/raw/cc-cedict.dict.dz` | Debian 的 `dict-cc-cedict` 包 | CC BY-SA 4.0 | 繁体一栏的词；大陆读音 |
| `$H/raw/naer.tsv` | https://github.com/chiakich/ChiaKey-Lexicon 的 `sources/naer-word-frequency/frequency.tsv`，原表出自台湾教育部国家教育研究院 | CC BY 4.0 | 词频 |
| `$H/raw/luna_pinyin.dict.yaml` | Debian 的 `rime-data-luna-pinyin` 包 | LGPL-3.0 | 多音字各读音的比例 |
| `$H/raw/emoji_word.txt` | Debian 的 `rime-data-emoji` 包里的 `opencc/emoji_word.txt` | LGPL-3.0 | 词语对应的表情 |
| `data/curated/hant.txt` | 手工整理（在本仓库里） | GPL-3.0-or-later | 招呼、日常、网络、科技、在日本生活、动画游戏 |

语料同样只用来统计：PTT 回文（[Gossiping-Chinese-Corpus](https://github.com/zake7749/Gossiping-Chinese-Corpus) 的 `reply.7z` 和问答）、[DRCD](https://github.com/DRCKnowledgeTeam/DRCD)、台湾法规（[mojLawSplitJSON](https://github.com/kong0107/mojLawSplitJSON)）、台湾新闻（[icorpus](https://github.com/Taiwanese-Corpus/icorpus_ka1_han3-ji7) 的 `語料/原始華語.txt`，每行一句，直接用）。`extract_corpus.py` 的 `ptt`、`gossip`、`drcd`、`law` 把前几种变成每行一句。

```bash
data/scripts/prep_hant.py $H/raw data/curated engine/crates/core/src/syllables.rs $H/hant.tsv $H/variants.tsv $H/fold.tsv
(cd $H/txt && $T lm $H/hant.tsv $H/variants.tsv $H/h ptt.txt:3 gossip.txt:3 drcd.txt:8 news.txt:12 law.txt:1)
PRUNE=12 $T build-hant $H/hant.tsv $H/h.uni.tsv $H/h.bi.bin $H/raw/emoji_word.txt $H/fold.tsv $H/hant.raw.bin
$T clean-hant $H/hant.raw.bin data/curated/hant_simplified.tsv hant.bin
```

没有用的：rime-essay 和 libzhuyin 的词频（是把大陆文字用 OpenCC 转成繁体统计的，“軟件”远多于“軟體”）、ChiaKey 的相邻词频（非商用）。

`variants.tsv` 把台湾不用的异体字（裏、爲）算到通用的写法上。`fold.tsv` 是每个繁体字对应的简体字，用来在 `jp.bin` 里找日文说法，也用来认出导入的词、学到的词和日文里的简体字，不拿来转换。

上面的资料里混有近 400 条简体写法（双、从、制造、特征），`clean-hant` 照 `data/curated/hant_simplified.tsv` 从词里拿出来：已有繁体写法的，次数并过去；没有的，改写成繁体。简体写法另外记在繁体词旁边，只排在所有候选的最后，解码器不拿它当词。台湾人两种都写的（手錶、手表）照常是词，标准写法在前，表里以 `~` 开头。通不通行看 `naer.tsv` 和 PTT 问答（`Gossiping-QA-Dataset-2_0.csv`）里的次数，到标准写法的一成才算；教育部《重編國語辭典修訂本》（[g0v 的副本](https://github.com/g0v/moedict-data)，CC BY-ND）只拿来核对，内容不进词库。发现新的就加进这张表，在旧的 `hant.bin` 上再跑一次也行，不必从头构建。

评测用了没有参与统计的 moztw/cc0-sentences 和 UD_Chinese-GSD：全拼首选整句全对，日常句 61%、g0v 句 67%、公文 56%、维基句 39%。`eval-zh hant.bin …` 用法和简体一样。

## 4. 英文和日文

```bash
data/scripts/extract_corpus.py subs $W/raw/corpus/subs_en.txt.gz $W/txt/subs_en.txt
$T build-en $W/raw/en/aosp.txt $W/txt/subs_en.txt en.bin $W/raw/rime-ice/en_dicts/en.dict.yaml $W/raw/rime-ice/en_dicts/en_ext.dict.yaml
$T build-ja $W/raw/mozc ja.bin
```

## 5. 打中文时出日文

```bash
data/scripts/check_ja.py                                   # 检查手工整理的表：格式、重复、繁简、缺读音
data/scripts/make_jp.py $W/raw data/curated $W/jp.tsv      # 手工表在前，其余来自 Wikidata 的日中对照和 mozc 的读音
$T build-jp $W/jp.tsv zh.bin jp.bin
engine/target/release/examples/misfire 词典目录 评测.tsv   # 开和关各打一遍：平时打中文有没有被抢
```

表里三栏：日文写法（最常用的在前）、中文说法、罗马字。
中文说法前面的记号：不加 = 日文排在这个词前面；`~` = 这个词平时另有意思，日文排在它后面；`-` = 一般的词，打拼音不出日文，只能打罗马字（打 keai 的人要的是可爱）。
罗马字前面的 `~` = 正好也是常见拼音，中文在前；`!` = 即使如此日文也在前。没有标的，生成时会对照 `zh.bin` 自动让开常用词。

## 6. 评测

评测句有两份：`make_eval.py` 从留出来的训练语料里取，`review_eval.py` 从 snownlp 自带的商品评论里取（句子不进仓库，用法写在脚本开头，同样的输入总是得到同样的 6000 句）。改权重或解码之前和之后各跑一遍，后者更能看出对没见过的文字是变好还是变坏。

`data/curated/mixed_eval.tsv` 是自己写的 50 句中英混排，只用来看整句夹英文；调它的代价时要同时看上面两份有没有变差。`PLAIN=1` 关掉整句夹英文，`USED=句子` 先让引擎学过这些句子。只为提速的改动，前后各跑一遍 `SUM=1`：它给每次按键之后的全部候选算一个校验和，两次应当相同。

整句和零碎地打要一起看：`eval-pieces zh.bin 评测.tsv 3` 每次只打一到三个字就上屏，常常正好停在词中间。只看整句会漏掉这里的退步。

`exact` 是首选整句全对的比例，`top3`、`top5` 是整句出现在前几个候选里的比例，`effort` 是选出整句的平均代价：选一次算 1，每个排在前面的候选算 0.1。

```bash
$T eval-zh zh.bin $W/eval/chat.tsv full        # full t9 flypy zrm mspy sogou abbr，繁体还有 zhuyin 和 tones（每个音节后面带声调）
$T eval-learn zh.bin $W/eval/review.tsv full 0  # 边打边学；最后一个数是每次打几个字，0 是整句
SLIP=wrong $T eval-zh zh.bin $W/eval/review.tsv full   # 每句随机错一个键；还有 swap drop extra
$T eval-tap zh.bin $W/eval/chat.tsv 0.3 0.38   # 落点散布 0.3 个键宽；加 WALK=1 用走路时的容错
$T eval-glide DICTDIR words.tsv normal         # 模拟的滑动轨迹，词表用 glide_eval.py 生成，见 docs/glide.md
$T eval-real DICTDIR real.held.tsv              # 真人的滑动轨迹，下载和整理见 docs/glide.md
cargo run --release -p typemore-core --example footprint -- DICTDIR $W/eval/chat.tsv
```

二元组按词表里的行号引用词。只想加几个词、不重新训练时，新词必须加在 `zh_lex.tsv` 末尾；插在中间会让后面的词全部错位，`build-zh` 会检查并拒绝。
