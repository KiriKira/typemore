#!/usr/bin/env python3
"""Names and words as they are written in Japan, and what people type for them.
usage: make_jp.py RAW_DIR CURATED_DIR OUT_TSV
Output:  forms|...  \t  rank (0 well known .. 2)  \t  Chinese|~Chinese|...  \t  kana or Latin|...
"~" in front of a Chinese word: it has another use, so the Japanese comes after it."""
import csv, glob, os, re, sys
from collections import defaultdict
import opencc
RAW, CUR, OUT = sys.argv[1:4]
t2s, jp2t = opencc.OpenCC('t2s'), opencc.OpenCC('jp2t')
HAN = re.compile(r'^[\u3400-\u9fff〇]+$'); JA = re.compile(r'^[\u3040-\u30ff\u3400-\u9fff々ヶ〆〇・ー]+$'); KANA = re.compile(r'[\u3040-\u30ff]')
def simp(s): return t2s.convert(s)
def ja_to_zh(s): return t2s.convert(jp2t.convert(re.sub('(.)々', r'\1\1', s)))
def matches(ja, w, kind):
    """Labels of one thing need not be the same name. Characters have to agree; a name in kana is only taken where it cannot hide a common word."""
    k = ja_to_zh(re.sub(r'[\u3040-\u30ffー・]', '', ja))
    if not k: return len(w) >= (3 if kind == 'name' else 4)
    if not KANA.search(ja): return len(k) == len(w) and sum(a != b for a, b in zip(k, w)) <= len(w) // 3
    return len(k) <= len(w) and all(c in w for c in k) and len(k) * 2 >= len(w)
common = set()
for l in open(f'{CUR}/japan_common_zh.txt', encoding='utf-8'):
    if not l.startswith('#'): common |= set(l.split())
base = {l.split('\t')[0] for l in open(f'{RAW}/rime-ice/cn_dicts/base.dict.yaml', encoding='utf-8')}
def hira(s): return ''.join(chr(ord(c) - 0x60) if 'ァ' <= c <= 'ヶ' else c for c in s)

# ---- readings: the likeliest one in the Japanese dictionary, names before common words
PLACE, SURNAME, NAME = {1920, 1924, 1925, 1926, 1927, 1928, 1929}, {1923}, {1920, 1921, 1922, 1923, 1929}
read = {'place': {}, 'name': {}, 'any': {}}; surnames = {}
def keep(t, w, r, c):
    if w not in t or c < t[w][1]: t[w] = (r, c)
for f in sorted(glob.glob(f'{RAW}/mozc/dictionary0*.txt')):
    for l in open(f, encoding='utf-8'):
        r, a, b, c, w = l.rstrip('\n').split('\t')[:5]; a, c = int(a), int(c)
        if not JA.match(w): continue
        keep(read['any'], w, r, c)
        if a in PLACE: keep(read['place'], w, r, c)
        if a in NAME: keep(read['name'], w, r, c)
        if a in SURNAME and int(b) in SURNAME and re.fullmatch(r'[\u3400-\u9fff々]{2,3}', w): keep(surnames, w, r, c)
SUF = [('駅', 'えき'), ('市', 'し'), ('県', 'けん'), ('府', 'ふ'), ('都', 'と'), ('区', 'く'), ('空港', 'くうこう'), ('大学', 'だいがく'), ('神社', 'じんじゃ'), ('温泉', 'おんせん'), ('公園', 'こうえん'), ('高校', 'こうこう')]
def reading(w, kind):
    if re.fullmatch(r'[\u3040-\u30ffー・]+', w): return hira(w.replace('・', ''))
    for s, r in SUF:                                     # a suffix is read the same everywhere; what stands before it is the name
        if w.endswith(s) and len(w) > len(s):
            b = reading(w[:-len(s)], kind)
            if b: return b + r
    if w[-1] in '町村' and len(w) > 2:                    # these are not: まち or ちょう, むら or そん
        t = read['place'].get(w) or read['any'].get(w); return t[0] if t else None
    t = read[kind].get(w) or read['any'].get(w); return t[0] if t else None

out = {}                                                 # first form -> [forms, rank, {zh: weak}, [keys]]
def add(forms, rank, zh, keys):
    e = out.get(forms[0])
    if e is None: out[forms[0]] = [list(forms), rank, dict(zh), list(keys)]; return
    e[0] += [f for f in forms if f not in e[0]]; e[1] = min(e[1], rank); e[3] += [k for k in keys if k not in e[3]]
    for w, weak in zh.items(): e[2].setdefault(w, weak)

# ---- curated: comes first, so nothing below changes what it says
claimed, plain = set(), set()
for f in sorted(glob.glob(f'{CUR}/japan_ja_*.tsv')) + [f'{CUR}/japan_more.tsv']:
    for l in open(f, encoding='utf-8'):
        l = l.rstrip('\n')
        if not l or l.startswith('#'): continue
        p = (l.split('\t') + ['', ''])[:3]; forms = p[0].split('|'); zh = {}
        for a in filter(None, p[1].split('|')):
            w = simp(a.lstrip('~!-'))
            # Nobody types keai to get 可愛い: ordinary words are found by how they are read in Japanese only.
            if a[0] == '-': plain.add(w)
            elif HAN.match(w): zh[w] = a.startswith('~')
        # Another way of writing characters that have two simplified forms.
        for w in list(zh):
            if '冢' in w: zh[w.replace('冢', '塚')] = zh[w]
        keys = [k for k in p[2].split('|') if re.fullmatch("[~!]?[a-z']{2,}", k)]
        keys += [reading(x, 'any') for x in forms if re.fullmatch(r'[\u3040-\u30ffー・]+', x)]
        add(forms, int(f.endswith('more.tsv')), zh, [k for k in keys if k]); claimed |= set(zh) | plain

# ---- Wikidata: Japanese and Chinese labels of the same thing
def cell(s): return s[1:s.rfind('"')] if s else ''
rows = defaultdict(int)
for f in sorted(glob.glob(f'{RAW}/wd/*.tsv')):
    name = os.path.basename(f)[:-4]; kind = 'name' if name.startswith('z_p_') or name == 'people' else 'place'
    for row in csv.reader(open(f, encoding='utf-8'), delimiter='\t', quoting=csv.QUOTE_NONE):
        if len(row) < 5 or row[0] == '?ja': continue
        ja, zh, cn, hs = map(cell, row[:4]); m = re.match(r'"?(\d+)', row[4]); links = int(m.group(1)) if m else 0
        ja = re.sub(r'\s*[(（].*$', '', ja).replace(' ', '')
        floor = 12 if kind == 'name' else 4 if name in ('z_c_Q4830453', 'z_c_Q6881511', 'z_c_Q210167') else 5 if name in ('z_c_Q845945', 'z_c_Q5393308', 'z_c_Q4022') else 0
        if links < floor or not JA.match(ja) or not 2 <= len(ja) <= 14: continue
        w = next((simp(re.sub(r'\s*[(（].*$', '', v)).replace('·', '') for v in (cn, hs, zh) if v and not KANA.search(v)), None)
        if not w or not HAN.match(w): w = ja_to_zh(ja) if not KANA.search(ja.replace('ヶ', '')) else None
        if w and not HAN.match(w): w = None
        rows[(ja, w, kind, name in ('stations', 'z_c_Q55488'), name == 'munis')] = max(links, rows[(ja, w, kind, name in ('stations', 'z_c_Q55488'), name == 'munis')])
n = 0
for (ja, w, kind, station, muni), links in sorted(rows.items(), key=lambda x: (-x[1], x[0][0])):
    pairs = [(ja, w)]
    if station and ja.endswith('駅') and w and w.endswith('站') and len(ja) > 2 and len(w) > 2: pairs.append((ja[:-1], w[:-1]))
    if muni and w and ja[-1] in '市町村区' and w[-1] in '市町村区' and len(ja) > 2 and len(w) > 2: pairs.append((ja[:-1], w[:-1]))
    for a, b in pairs:
        r = reading(a, kind); same = a == b
        rank = 1 if links >= (25 if kind == 'place' else 40) else 2
        # Little-known places and people do not get in the way of words from a general dictionary.
        if b and not same and (len(b) < 2 or b in common or b in claimed and a not in out or len(b) < 4 and rank == 2 and b in base or not matches(a, b, kind)): b = None
        if same and not r or not same and not b and not r: continue
        add([a], rank, {b: False} if b and not same else {}, [r] if r and len(r) > 1 else []); n += 1

# ---- surnames, by what is read alike in Chinese
top = sorted(surnames.items(), key=lambda x: x[1][1])[:1800]
by = defaultdict(list)
for w, (r, c) in top: by[(ja_to_zh(w), r)].append(w)
common_names = {w for w, _ in top[:300]}
for (z, r), ws in by.items():
    ws = [w for w in ws]; zh = {z: False} if HAN.match(z) and z not in claimed and z not in common and z not in ws else {}
    for part, rank in (([w for w in ws if w in common_names], 1), ([w for w in ws if w not in common_names], 2)):
        if part: add(part, rank, zh, [r])

with open(OUT, 'w', encoding='utf-8') as o:
    for forms, rank, zh, keys in out.values():
        zh = {w: k for w, k in zh.items() if w not in forms}
        if not zh and not keys: continue
        o.write('\t'.join(['|'.join(forms), str(rank), '|'.join(('~' if k else '') + w for w, k in zh.items()), '|'.join(dict.fromkeys(keys))]) + '\n')
print(f'{len(claimed)} curated Chinese words, {len(out)} entries')
