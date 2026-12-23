#!/usr/bin/env python3
"""Merge every Chinese source into one TSV:  text \t pinyin(space separated, v=ü) \t weight \t source
usage: prep_zh.py RAW_DIR CURATED_DIR OUT_TSV"""
import sys, re, os, csv, glob
from collections import defaultdict
from multiprocessing import Pool
import opencc
from pypinyin import lazy_pinyin, Style
from pypinyin import load_phrases_dict

RAW, CUR, OUT = sys.argv[1:4]
t2s = opencc.OpenCC('t2s'); jp2t = opencc.OpenCC('jp2t')
HAN = re.compile(r'^[\u3400-\u4dbf\u4e00-\u9fff\U00020000-\U0003ffff〇]+$')
KANA = re.compile(r'[\u3040-\u30ff]')

chars = defaultdict(dict)                    # char -> {reading: weight}
def rime(name):
    body = False
    for line in open(f'{RAW}/rime-ice/cn_dicts/{name}.dict.yaml', encoding='utf-8'):
        line = line.rstrip('\n')
        if line == '...': body = True; continue
        if not body or not line or line.startswith('#'): continue
        yield line.split('\t')

for p in rime('8105'):
    if len(p) > 2: chars[p[0]][p[1]] = int(p[2])
BEST = {c: max(r, key=r.get) for c, r in chars.items()}

def norm_py(s): return s.replace('ü', 'v').replace('u:', 'v')
def annotate(w):
    """pypinyin phrase tables first; characters it cannot disambiguate fall back to rime-ice's dominant reading."""
    py = [norm_py(x) for x in lazy_pinyin(w, style=Style.NORMAL, v_to_u=False, errors=lambda x: list(x))]
    if len(py) != len(w): return None
    for i, c in enumerate(w):
        known = chars.get(c)
        if known and py[i] not in known: py[i] = BEST[c]
        if not re.fullmatch('[a-z]+', py[i]): return None
    return ' '.join(py)

def simp(s): return t2s.convert(s)
def ja_to_zh(s): return t2s.convert(jp2t.convert(s))

entries = {}                                 # (text, pinyin) -> (weight, source)
PRI = {s: i for i, s in enumerate(['char', 'base', 'ext', 'others', 'jp', 'moe', 'slang', 'tencent', 'rare'])}
def add(w, py, wt, src):
    k = (w, py); o = entries.get(k)
    if o is None: entries[k] = (wt, src)
    else: entries[k] = (max(wt, o[0]), src if PRI[src] < PRI[o[1]] else o[1])

for c, r in chars.items():
    for py, wt in r.items(): add(c, py, wt, 'char')
for p in rime('41448'):
    if len(p) > 1 and p[0] not in chars: add(p[0], norm_py(p[1]), 0, 'rare')
for name in ('base', 'ext', 'others'):
    for p in rime(name):
        if len(p) < 2 or not HAN.match(p[0]) or len(p[1].split()) != len(p[0]): continue
        add(p[0], norm_py(p[1]), int(p[2]) if len(p) > 2 and p[2].isdigit() else 100, name)
have = {k[0] for k in entries}
n0 = len(entries)

# ---- ACG
moe = []
for line in open(f'{RAW}/moe/moegirl.txt', encoding='utf-8'):
    w, py, _ = line.rstrip('\n').split(' ')
    py = [norm_py(x) for x in py.split("'")]
    w = simp(w)
    if HAN.match(w) and len(py) == len(w) and 2 <= len(w) <= 14: add(w, ' '.join(py), 0, 'moe')
n1 = len(entries)

# ---- Japan: Wikidata (CC0) + curated
jp = {}
SUFFIX = {'stations': ['站'], 'munis': ['市', '町', '村', '区', '县']}
def label(row):
    ja, zh, cn, hs = [(row[i][1:row[i].rfind('"')] if row[i] else '') for i in range(4)]
    for v in (cn, hs, zh, ja):
        if v and not KANA.search(v):
            v = simp(v) if v is not ja else ja_to_zh(ja)
            v = re.sub(r'\s*[(（].*$', '', v).replace('·', '')
            if HAN.match(v): return v
    return None
for f in sorted(glob.glob(f'{RAW}/wd/*.tsv')):
    name = os.path.basename(f)[:-4]
    for row in csv.reader(open(f, encoding='utf-8'), delimiter='\t', quoting=csv.QUOTE_NONE):
        if len(row) < 5 or row[0] == '?ja': continue
        w = label(row)
        if not w or not 2 <= len(w) <= 12: continue
        links = int(re.match(r'"?(\d+)', row[4]).group(1)) if re.match(r'"?(\d+)', row[4]) else 0
        floor = 5 if name.startswith('z_p_') else 3 if name in ('z_c_Q4830453', 'z_c_Q6881511', 'z_c_Q210167') else 1 if name in ('z_c_Q845945', 'z_c_Q5393308') else 0
        if links < floor: continue          # keep out companies, shrines and people nobody types
        jp[w] = max(jp.get(w, 0), links)
        for s in SUFFIX.get(name, []):
            if w.endswith(s) and len(w) > 2: jp[w[:-1]] = max(jp.get(w[:-1], 0), links)
cur = {}
for f in sorted(glob.glob(f'{CUR}/*_zh.txt')):
    for line in open(f, encoding='utf-8'):
        if line.startswith('#') or not line.strip(): continue
        if '\t' in line:
            w, py = line.rstrip('\n').split('\t'); cur[w] = py; continue
        for w in line.split():
            w = simp(w)
            if HAN.match(w): cur.setdefault(w, None)

ten = [p[0] for p in rime('tencent') if HAN.match(p[0]) and p[0] not in have]
slang = [p for p in (l.rstrip('\n').split('\t') for l in open(f'{RAW}/arch/x_zhwiki/usr/share/rime-data/web-slang.dict.yaml', encoding='utf-8')) if len(p) > 1 and HAN.match(p[0])]
for w, py, *_ in slang: add(w, norm_py(py), 0, 'slang')

with Pool(4) as pool:
    todo = [w for w in jp if w not in have]
    for w, py in zip(todo, pool.map(annotate, todo, 2000)):
        if py: add(w, py, jp[w], 'jp')
    todo = [w for w in cur if cur[w] or w not in have]
    for w in todo:
        py = cur[w] or annotate(w)
        if py: add(w, py, 60, 'jp')
    n2 = len(entries)
    for w, py in zip(ten, pool.map(annotate, ten, 5000)):
        # Known to both Moegirlpedia and rime-ice: build-zh decides which file it belongs in.
        if py and entries.get((w, py), (0, ''))[1] == 'moe': entries[(w, py)] = (0, 'moet')
        elif py: add(w, py, 0, 'tencent')

with open(OUT, 'w', encoding='utf-8') as o:
    for (w, py), (wt, src) in entries.items(): o.write(f'{w}\t{py}\t{wt}\t{src}\n')
print(f'rime core {n0}  +moegirl {n1-n0}  +japan/slang {n2-n1}  +tencent {len(entries)-n2}  total {len(entries)}')
