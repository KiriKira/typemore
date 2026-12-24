#!/usr/bin/env python3
"""Check data/curated/japan_ja_*.tsv.  usage: check_ja.py [FILE...]   (all files are read to find duplicates; only FILEs are reported)"""
import glob, os, re, sys
from collections import defaultdict
import opencc
here = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'curated')
files = sorted(glob.glob(here + '/japan_ja_*.tsv')); only = {os.path.abspath(f) for f in sys.argv[1:]}
t2s = opencc.OpenCC('t2s'); HAN = re.compile(r'[\u3400-\u9fff〇]'); JA = re.compile(r'^[\u3040-\u30ff\u3400-\u9fff々〆〇ヶA-Za-z0-9・ー\-.&+!！?？×☆★♪〜~ ＆／/’\'：:。、；;△∞Ψ=―﨑…]+$')
zh, forms, bad, n = defaultdict(list), defaultdict(list), 0, 0
def say(f, i, m):
    global bad
    if not only or os.path.abspath(f) in only: bad += 1; print(f'{os.path.basename(f)}:{i}: {m}')
rows = []
for f in files:
    for i, l in enumerate(open(f, encoding='utf-8'), 1):
        l = l.rstrip('\n')
        if not l or l.startswith('#'): continue
        p = l.split('\t')
        if len(p) not in (2, 3): say(f, i, f'{len(p)} columns'); continue
        n += 1; rows.append((f, i, [x.split('|') for x in p]))
for f, i, p in rows:
    for w in p[0]:
        if not JA.match(w): say(f, i, f'odd Japanese {w!r}')
        forms[w].append((f, i))
    for a in filter(None, p[1]):
        b = a.lstrip('~!-')
        if not b or b != b.strip(): say(f, i, 'empty Chinese'); continue
        if t2s.convert(b) != b: say(f, i, f'not simplified: {b} -> {t2s.convert(b)}')
        if re.search(r'[\u3040-\u30ff]', b): say(f, i, f'kana in Chinese: {b}')
        zh[b].append((f, i))
    latin = [a for a in (p[2] if len(p) > 2 else []) if a]
    if not latin and any(HAN.search(w) for w in p[0]): say(f, i, f'no reading for {p[0][0]}')
    for a in latin:
        if not re.fullmatch(r"[~!]?[a-z0-9']+", a): say(f, i, f'odd Latin {a!r}')
for w, v in zh.items():
    if len(v) > 1: say(*v[-1], f'Chinese {w} also in ' + ', '.join(f'{os.path.basename(a)}:{b}' for a, b in v[:-1]))
for w, v in forms.items():
    if len(v) > 1: say(*v[-1], f'Japanese {w} also in ' + ', '.join(f'{os.path.basename(a)}:{b}' for a, b in v[:-1]))
print(f'{n} entries, {bad} remarks')
