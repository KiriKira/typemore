#!/usr/bin/env python3
"""Held-out lines -> `clause \t pinyin` test sets, one per corpus. usage: make_eval.py HELD OUT_DIR"""
import sys, re, random
from pypinyin import lazy_pinyin, Style
import opencc
random.seed(7); t2s = opencc.OpenCC('t2s')
names = ['chat', 'subs', 'zhihu', 'zhihu', 'wiki', 'acg']; pools = {}
for l in open(sys.argv[1], encoding='utf-8'):
    i, _, t = l.rstrip('\n').partition('\t')
    if not i.isdigit(): continue
    for run in re.findall(r'[\u4e00-\u9fff]{3,18}', t2s.convert(t)): pools.setdefault(names[int(i)], set()).add(run)
for k, v in pools.items():
    v = sorted(v); random.shuffle(v); n = 0
    with open(f'{sys.argv[2]}/{k}.tsv', 'w', encoding='utf-8') as o:
        for s in v:
            py = [p.replace('ü', 'v') for p in lazy_pinyin(s, style=Style.NORMAL, v_to_u=False)]
            if len(py) == len(s) and all(re.fullmatch('[a-z]+', p) for p in py): o.write(f"{s}\t{' '.join(py)}\n"); n += 1
            if n >= 1500: break
    print(k, n)
