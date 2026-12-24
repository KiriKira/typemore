#!/usr/bin/env python3
"""Evaluation sentences that none of the training corpora contain: short clauses of shop reviews from the sdist of
snownlp (MIT). The text itself stays out of this repository; the same input always gives the same sentences.

  pip download --no-binary :all: --no-deps snownlp==0.12.3 && tar xf snownlp-0.12.3.tar.gz
  review_eval.py snownlp-0.12.3/snownlp/sentiment OUT.tsv [HOW_MANY]"""
import random, re, sys
from pypinyin import lazy_pinyin

src, out = sys.argv[1:3]; most = int(sys.argv[3]) if len(sys.argv) > 3 else 6000
random.seed(11); seen = set()
for name in ("neg", "pos"):
    with open(f"{src}/{name}.txt", encoding="utf-8") as f:
        for line in f: seen.update(re.findall(r"(?<![\u4e00-\u9fffA-Za-z0-9])[\u4e00-\u9fff]{4,14}(?![\u4e00-\u9fffA-Za-z0-9])", line))
clauses = sorted(seen); random.shuffle(clauses); n = 0
with open(out, "w", encoding="utf-8") as o:
    for s in clauses:
        py = [p.replace("ü", "v") for p in lazy_pinyin(s, v_to_u=False)]
        if len(py) != len(s) or not all(re.fullmatch("[a-z]+", p) for p in py): continue
        o.write(f"{s}\t{' '.join(py)}\n"); n += 1
        if n >= most: break
print(n, "sentences")
