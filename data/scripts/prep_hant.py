#!/usr/bin/env python3
"""Merge the word lists written in traditional characters into one TSV:  text \\t pinyin(space separated, v=ü) \\t weight \\t source
Nothing here is converted from simplified characters. The weight is a count in the scale of the corpora.
usage: prep_hant.py RAW_DIR CURATED_DIR SYLLABLES_RS OUT_TSV VARIANTS_TSV FOLD_TSV

  RAW_DIR/libchewing-data/   github.com/chewing/libchewing-data
  RAW_DIR/mcbopomofo/        github.com/openvanilla/McBopomofo
  RAW_DIR/naer.tsv           sources/naer-word-frequency/frequency.tsv of github.com/chiakich/ChiaKey-Lexicon
  RAW_DIR/cc-cedict.dict.dz  from the Debian package dict-cc-cedict
  RAW_DIR/luna_pinyin.dict.yaml  from the Debian package rime-data-luna-pinyin"""
import collections, csv, gzip, re, sys, unicodedata

RAW, CUR, SYL, OUT, VARIANTS, FOLD = sys.argv[1:7]
HAN = re.compile(r'^[\u3400-\u4dbf\u4e00-\u9fff〇]+$')
SYLLABLES = set(re.findall('"([a-z]+)"', open(SYL, encoding='utf-8').read()))
PER_MILLION = 200         # what one per million in the frequency list counts for among the corpora

# ---- the same character, written another way: what Taiwan does not use is counted as what it uses
SAME = dict(zip('裏爲着綫喫衞羣麪説産内啓戸靑淸峯鷄牀塲敎鈎氷吿緖舖蔘濶晣皁凖湼揷冐毁嘗歎靣粧幷麽邨値',
                '裡為著線吃衛群麵說產內啟戶青清峰雞床場教鉤冰告緒鋪參闊晰皂準涅插冒毀嚐嘆面妝並麼村值'))
del SAME['嘗']            # 未嘗, 嘗試
with open(VARIANTS, 'w', encoding='utf-8') as o:
    for a, b in SAME.items(): o.write(f'{a}\t{b}\n')

# ---- bopomofo and pinyin with tone marks -> the syllables of the engine
FIRST = dict(zip('ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙ', 'b p m f d t n l g k h j q x zh ch sh r z c s'.split()))
REST = {'': 'i', 'ㄚ': 'a', 'ㄛ': 'o', 'ㄜ': 'e', 'ㄝ': 'e', 'ㄞ': 'ai', 'ㄟ': 'ei', 'ㄠ': 'ao', 'ㄡ': 'ou', 'ㄢ': 'an', 'ㄣ': 'en', 'ㄤ': 'ang', 'ㄥ': 'eng', 'ㄦ': 'er',
        'ㄧ': 'i', 'ㄧㄚ': 'ia', 'ㄧㄛ': 'io', 'ㄧㄝ': 'ie', 'ㄧㄞ': 'ia', 'ㄧㄠ': 'iao', 'ㄧㄡ': 'iu', 'ㄧㄢ': 'ian', 'ㄧㄣ': 'in', 'ㄧㄤ': 'iang', 'ㄧㄥ': 'ing',
        'ㄨ': 'u', 'ㄨㄚ': 'ua', 'ㄨㄛ': 'uo', 'ㄨㄞ': 'uai', 'ㄨㄟ': 'ui', 'ㄨㄢ': 'uan', 'ㄨㄣ': 'un', 'ㄨㄤ': 'uang', 'ㄨㄥ': 'ong',
        'ㄩ': 'v', 'ㄩㄝ': 've', 'ㄩㄢ': 'van', 'ㄩㄣ': 'vn', 'ㄩㄥ': 'iong'}
ALONE = {'i': 'yi', 'in': 'yin', 'ing': 'ying', 'iu': 'you', 'u': 'wu', 'ui': 'wei', 'un': 'wen', 'ong': 'weng', 'v': 'yu', 've': 'yue', 'van': 'yuan', 'vn': 'yun', 'iong': 'yong'}
def bopomofo(s):
    s = re.sub('[ˊˇˋ˙]', '', s); c = FIRST.get(s[:1], ''); r = REST.get(s[1:] if c else s) if s else None
    if r is None: return None
    if not c: r = ALONE.get(r) or ('y' + r[1:] if r[0] == 'i' else 'w' + r[1:] if r[0] == 'u' and len(r) > 1 else r)
    elif r[0] == 'v' and (c not in 'nl' or len(r) > 2): r = 'u' + r[1:]
    elif c in 'bpmf' and r == 'eng' and c == 'f': r = 'eng'
    return c + r if c + r in SYLLABLES else None
def marked(s):
    s = unicodedata.normalize('NFD', s.lower()).replace('u\u0308', 'v'); s = re.sub('[^a-z]', '', s)
    if s == 'r': return 'er'
    if s.startswith(('nv', 'lv')) and s[2:] == 'e' or s in SYLLABLES: return s
    return None

# ---- characters that are only ever written on the simplified side of CC-CEDICT have no place here. The other use of that side is
# to find names in the Japanese table, which knows them by their simplified spelling.
CEDICT = re.findall(r'^([^\s|\[\]]+)(?:\|([^\n]+))?\n\[([^\]\n]+)\]$', gzip.open(f'{RAW}/cc-cedict.dict.dz', 'rt', encoding='utf-8').read(), re.M)
fold = collections.defaultdict(collections.Counter)
for w, simple, _ in CEDICT:
    if len(simple or w) == len(w):
        for x, y in zip(w, simple or w): fold[x][y] += 1
SIMPLE = {y for n in fold.values() for y in n} - fold.keys()

read = collections.defaultdict(lambda: collections.defaultdict(float)); known = {}      # word -> {reading: how much of the word}
def add(w, key, share):
    if HAN.match(w) and SIMPLE.isdisjoint(w) and None not in key and len(key) == len(w) <= 14: read[w][' '.join(key)] = max(read[w][' '.join(key)], share); return True

# ---- single characters: every reading, and how common each is
luna = collections.defaultdict(dict); body = False
for line in open(f'{RAW}/luna_pinyin.dict.yaml', encoding='utf-8'):
    line = line.rstrip('\n')
    if line == '...': body = True; continue
    p = line.split('\t')
    if body and len(p) > 1 and len(p[0]) == 1 and HAN.match(p[0]): luna[p[0]][p[1].replace('ü', 'v')] = float(p[2].rstrip('%')) / 100 if len(p) > 2 and p[2] else 1.0
chewing = {}
def rows(name):
    for p in csv.reader(open(f'{RAW}/libchewing-data/dict/chewing/{name}.csv', encoding='utf-8')):
        if p and not p[0].startswith('#') and len(p) > 2: yield p[0], int(p[1]), [bopomofo(s) for s in p[2].split()]
TAIWAN = {('和', 'han'): 0.15, ('著', 'zhu'): 0.03}      # where the table says next to never, or nearly always
CHARS = set()
def single(c, s): return TAIWAN.get((c, s)) or max(luna[c].get(s, 0.03), 0.004) if c in luna else 1.0
for w, n, key in [*rows('word'), *rows('tsi')]:
    if len(w) == 1 and add(w, key, single(w, key[0])): CHARS.add(w); chewing[w] = max(chewing.get(w, 0), n)
for c in CHARS & luna.keys():
    for s in luna[c]:
        if s in SYLLABLES: add(c, [s], single(c, s))
# ---- words. Taiwan and the mainland read some differently (垃圾 lese, laji): both are typed.
for w, n, key in rows('tsi'):
    if len(w) > 1 and add(w, key, 1.0): chewing[w] = max(chewing.get(w, 0), n)
for line in open(f'{RAW}/mcbopomofo/Source/Data/BPMFMappings.txt', encoding='utf-8'):
    p = line.split()
    if len(p) > 2: add(p[0], [bopomofo(s) for s in p[1:]], 1.0)
for w, _, py in CEDICT:
    if len(w) > 1 and set(w) <= CHARS: add(w, [marked(s) for s in py.split()], 1.0)
with open(FOLD, 'w', encoding='utf-8') as o:
    for a, n in fold.items():
        b = n.most_common(1)[0][0]
        if a != b and HAN.match(a + b): o.write(f'{a}\t{b}\n')

naer = {p[0]: float(p[1]) for p in (l.rstrip('\n').split('\t') for l in open(f'{RAW}/naer.tsv', encoding='utf-8')) if len(p) == 2 and p[0][0] != '#'}
# Words that only the frequency list has are read like the words they are made of.
def spell(w):
    best = [(0, '')] + [None] * len(w)
    for i in range(len(w)):
        for j in range(i + 1, len(w) + 1):
            if best[i] and w[i:j] in read and (not best[j] or best[i][0] + 1 < best[j][0]): best[j] = (best[i][0] + 1, best[i][1] + ' ' + max(read[w[i:j]], key=read[w[i:j]].get))
    return best[-1] and best[-1][1].split()
for w, k in [(w, spell(w)) for w in naer if w not in read and HAN.match(w) and SIMPLE.isdisjoint(w)]:
    if k: add(w, k, 1.0)
for line in open(f'{CUR}/hant.txt', encoding='utf-8'):
    line = line.rstrip('\n')
    if line.startswith('#') or not line: continue
    p = line.split('\t')
    for w, k in [(p[0], p[1].split())] if len(p) > 1 else [(w, None) for w in line.split()]:
        known[w] = float(p[2]) if len(p) > 2 else 400.0
        if k or w not in read: assert add(w, k or spell(w), 1.0) and all(x in SYLLABLES for x in (k or [])), w
top = max(chewing.values())
with open(OUT, 'w', encoding='utf-8') as o:
    n = 0
    for w, keys in read.items():
        # Where the frequency list does not know a word, being in the old list of Chewing with a count is worth a little.
        old = 40.0 * (chewing.get(w, 0) / top) ** 0.5; weight = max(naer.get(w, 0) * PER_MILLION, known.get(w, 0), old if len(w) > 1 else old / 4, 0.02 if len(w) == 1 else 1.0)
        if w in SAME: weight = min(weight, 20.0)
        z = sum(keys.values())
        for py, share in keys.items(): o.write(f'{w}\t{py}\t{weight * share / z:.4f}\t{"tw" if len(w) > 1 or weight > 1 else "rare"}\n'); n += 1
print(f'{len(read)} words, {n} readings, {sum(w in read for w in naer)} of {len(naer)} in the frequency list')
