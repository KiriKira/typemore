#!/usr/bin/env python3
"""Evaluation sentences from Weibo posts (weibo_senti_100k), which none of the corpora of `count-zh` contain: clauses of 4 to 14
characters, without what was reposted, names, emoticons and links. The first half is for trying out weights, the second for the result.

  curl -LO https://huggingface.co/datasets/dirtycomputer/weibo_senti_100k/resolve/main/weibo_senti_100k.csv
  weibo_eval.py weibo_senti_100k.csv DEV.tsv TEST.tsv"""
import csv, random, re, sys
from pypinyin import lazy_pinyin

src, dev, test = sys.argv[1:4]
random.seed(5); seen = set()
with open(src, encoding="utf-8") as f:
    for r in csv.reader(f):
        t = re.sub(r"//.*$|@\S+|\[[^\]]*\]|https?://\S+", " ", r[-1])
        seen.update(re.findall(r"(?<![\u4e00-\u9fffA-Za-z0-9])[\u4e00-\u9fff]{4,14}(?![\u4e00-\u9fffA-Za-z0-9])", t))
clauses = sorted(seen); random.shuffle(clauses); o = []
for s in clauses:
    py = [p.replace("ü", "v") for p in lazy_pinyin(s, v_to_u=False)]
    if len(py) != len(s) or not all(re.fullmatch("[a-z]+", p) for p in py): continue
    o.append(f"{s}\t{' '.join(py)}\n")
    if len(o) == 8000: break
with open(dev, "w", encoding="utf-8") as f: f.writelines(o[:4000])
with open(test, "w", encoding="utf-8") as f: f.writelines(o[4000:])
print(len(o) // 2, "sentences each")
