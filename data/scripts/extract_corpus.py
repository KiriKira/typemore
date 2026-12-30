#!/usr/bin/env python3
"""Raw corpora -> plain UTF-8 text, one utterance/paragraph per line.
usage: extract_corpus.py KIND INPUT OUTPUT"""
import sys, re, gzip, json
kind, src, dst = sys.argv[1:4]
out = open(dst, 'w', encoding='utf-8', buffering=1 << 20)

def lccc():
    with gzip.open(src, 'rt', encoding='utf-8') as f:
        for line in f:
            try: turns = json.loads(line)
            except ValueError: continue
            if isinstance(turns, dict): turns = turns.get('dialog', [])
            for t in turns: out.write(t.replace(' ', '') + '\n')

def subs():
    f = gzip.open(src, 'rt', encoding='utf-8', errors='ignore')
    try:
        for line in f:
            out.write(line)
    except (EOFError, OSError):   # a ranged download ends mid-stream
        pass

han = re.compile('[\u4e00-\u9fff]')
def lines(v):
    """A text as lines, leaving out those without a Han character."""
    if v:
        for l in v.replace('\r', '\n').split('\n'):
            if han.search(l): out.write(l + '\n')

def parquet():
    """Zhihu-KOL, Wikipedia, OpenSubtitles (FradSer), baikeqa, webtextqa: every column with text, a title only where there is no text."""
    import pyarrow.parquet as pq
    pf = pq.ParquetFile(src)
    cols = [c for c in ('INSTRUCTION', 'RESPONSE', 'text', 'target', 'title', 'desc', 'answer', 'content') if c in pf.schema_arrow.names]
    if 'text' in cols and 'title' in cols: cols.remove('title')
    for b in pf.iter_batches(batch_size=4000, columns=cols):
        for c in cols:
            for v in b.column(c).to_pylist(): lines(v)

def c4():
    """chinese-c4: zstd-compressed JSON lines."""
    import io, zstandard
    with open(src, 'rb') as f:
        for l in io.TextIOWrapper(zstandard.ZstdDecompressor().stream_reader(f, read_across_frames=True), encoding='utf-8'):
            try: d = json.loads(l)
            except ValueError: continue
            lines(d.get('text') or d.get('content'))

def douban():
    """ChineseDialogue douban.jsonl: dialogues, words separated by spaces."""
    def walk(x):
        if isinstance(x, str): lines(x.replace(' ', ''))
        elif isinstance(x, list):
            for y in x: walk(y)
        elif isinstance(x, dict):
            for y in x.values(): walk(y)
    with open(src, encoding='utf-8') as f:
        for l in f: walk(json.loads(l))

def moe():
    import tarfile
    pats = [(re.compile(r'(?s)<!--.*?-->|<ref[^>]*?/>|<ref.*?</ref>|<(?:style|script|gallery|nowiki).*?</(?:style|script|gallery|nowiki)>'), ''),
            (re.compile(r"'{2,}"), ''), (re.compile(r'-\{(?:[^{}|]*\|)?([^{}]*)\}-'), r'\1')]
    tpl = re.compile(r'\{\{[^{}]*\}\}'); tbl = re.compile(r'(?m)^[ :]*[{|!].*$')
    file_ = re.compile(r'\[\[(?:File|文件|Image|图片|Category|分类):[^\[\]]*\]\]', re.I)
    link = re.compile(r'\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)\]\]'); tag = re.compile(r'<[^<>]{0,300}>')
    ext = re.compile(r'\[?https?://\S+')
    with tarfile.open(src, 'r|gz') as t:
        for m in t:
            if not m.isfile() or m.size > 2_000_000: continue
            s = t.extractfile(m).read().decode('utf-8', 'ignore')
            if s.startswith('#') or len(s) < 200: continue
            for p, r in pats: s = p.sub(r, s)
            for _ in range(4):
                n = tpl.sub('', s)
                if n == s: break
                s = n
            s = link.sub(r'\1', file_.sub('', s)); s = tag.sub('', ext.sub('', tbl.sub('', s)))
            out.write('\n'.join(l for l in s.split('\n') if len(l) > 4) + '\n')

# ---- written in traditional characters by people in Taiwan. SRC is the checkout of the repository.
def ptt():
    import glob, os
    for f in sorted(glob.glob(f'{src}/*.json'), key=lambda f: int(os.path.basename(f)[:-5])):
        with open(f, encoding='utf-8') as g:
            for article in json.load(g):
                for r in article: out.write(r['Content'].replace('\n', ' ').strip() + '\n')

def gossip():
    import csv
    seen = set()
    with open(f'{src}/data/Gossiping-QA-Dataset-2_0.csv', encoding='utf-8') as f:
        for row in csv.reader(f):
            for t in row:
                if t not in seen: seen.add(t); out.write(t.replace('\n', ' ') + '\n')

def drcd():
    for name in ('training', 'dev', 'test'):
        with open(f'{src}/DRCD_{name}.json', encoding='utf-8') as f:
            for d in json.load(f)['data']:
                for p in d['paragraphs']: out.write('\n'.join([p['context'].replace('\n', '')] + [q['question'] for q in p['qas']]) + '\n')

def law():
    import glob
    def walk(x, key=''):
        if isinstance(x, dict):
            for k, v in x.items(): walk(v, k)
        elif isinstance(x, list):
            for v in x: walk(v, key)
        elif key in ('條文內容', '前言') and isinstance(x, str): out.write(x.replace('\r', '') + '\n')
    for f in sorted(glob.glob(f'{src}/FalVMingLing/*.json')):
        with open(f, encoding='utf-8-sig') as g: walk(json.load(g))

{'lccc': lccc, 'subs': subs, 'parquet': parquet, 'c4': c4, 'douban': douban, 'moe': moe, 'ptt': ptt, 'gossip': gossip, 'drcd': drcd, 'law': law}[kind]()
out.close()
