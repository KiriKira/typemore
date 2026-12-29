#!/usr/bin/env python3
"""What to draw for `eval-glide`: sentences of an evaluation file (see review_eval.py), cut into the pieces people slide in one
stroke, and English words by how common they are. The same input always gives the same output.

  pip install jieba wordfreq
  glide_eval.py review.tsv OUT_DIR   ->   chars.tsv words.tsv phrases.tsv (text and pinyin, pieces separated by spaces and by |), en.tsv"""
import logging, random, sys
import jieba
from wordfreq import top_n_list, word_frequency

jieba.setLogLevel(logging.ERROR); random.seed(5); src, out = sys.argv[1:3]
words, phrases = open(f"{out}/words.tsv", "w", encoding="utf-8"), open(f"{out}/phrases.tsv", "w", encoding="utf-8")
chars = open(f"{out}/chars.tsv", "w", encoding="utf-8")
def write(f, parts, py):
    k, s = [], 0
    for p in parts: k.append(" ".join(py[s:s + len(p)])); s += len(p)
    # A single letter cannot be drawn.
    if all(len(x) > 1 for x in k): f.write(" ".join(parts) + "\t" + "|".join(k) + "\n")
for line in open(src, encoding="utf-8"):
    text, py = line.rstrip("\n").split("\t"); py = py.split(" "); cut = jieba.lcut(text); write(words, cut, py); write(chars, list(text), py)
    # Several words in one go, up to six characters.
    long = [cut[0]]
    for w in cut[1:]:
        if len(long[-1]) + len(w) <= 6 and random.random() < .7: long[-1] += w
        else: long.append(w)
    write(phrases, long, py)
en = [w for w in top_n_list("en", 20000) if len(w) > 1 and w.isascii() and w.isalpha()]
with open(f"{out}/en.tsv", "w", encoding="utf-8") as f:
    for w in random.choices(en, [word_frequency(w, "en") ** .5 for w in en], k=6000): f.write(w + "\n")
