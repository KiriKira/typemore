#!/usr/bin/env python3
"""Evaluation sentences from the lines that `count-zh` left out (COUNTS/NAME.held), by kind of text: clauses of 4 to 14 characters.
For trying out weights; the result is measured on sentences from elsewhere (review_eval.py, weibo_eval.py).

  held_eval.py COUNTS OUT_DIR"""
import random, re, sys
from pypinyin import lazy_pinyin
import opencc

src, dst = sys.argv[1:3]
t2s = opencc.OpenCC("t2s"); random.seed(3)
kinds = (("chat", ["lccc", "douban"], 2000), ("subs", ["subs"], 1000), ("qa", ["zhihu0", "zhihu3", "webtext", "baike"], 1500),
         ("web", ["c4_0", "c4_5"], 1000), ("wiki", ["wiki", "moe"], 500))
for kind, names, most in kinds:
    seen = set()
    for name in names:
        with open(f"{src}/{name}.held", encoding="utf-8") as f: held = sorted(f.read().split("\n"))
        random.shuffle(held)
        for line in held[:12000]: seen.update(re.findall(r"(?<![\u4e00-\u9fffA-Za-z0-9])[\u4e00-\u9fff]{4,14}(?![\u4e00-\u9fffA-Za-z0-9])", t2s.convert(line)))
    clauses = sorted(seen); random.shuffle(clauses); o = []
    for s in clauses:
        py = [p.replace("ü", "v") for p in lazy_pinyin(s, v_to_u=False)]
        if len(py) != len(s) or not all(re.fullmatch("[a-z]+", p) for p in py): continue
        o.append(f"{s}\t{' '.join(py)}\n")
        if len(o) == most: break
    with open(f"{dst}/{kind}.tsv", "w", encoding="utf-8") as f: f.writelines(o)
    print(kind, len(o))
