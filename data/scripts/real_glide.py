#!/usr/bin/env python3
"""Real strokes for `eval-real` and `eval-real-zh`, from FUTO's public swipes (MIT, English, who drew what is only a random number):
https://huggingface.co/datasets/futo-org/swipe.futo.org

  pip install numpy scipy
  real_glide.py strokes OUT.tsv FILE.jsonl...
      One line for each stroke on QWERTY with one finger: who, word, how much higher than wide the keys are, width of the keyboard, FUTO's `distance`, when, points (ms,x,y;... in key
      widths and rows). OUT.fit.tsv and OUT.held.tsv get at most 60 of each person, people in the one are not in the other: tune with the first, report the second.
  typemore-tools letters REAL.tsv > REAL.let
      Where each letter was drawn. Set P=side=.5,start=.5,end=.5 so that what is assumed of hands does not shape what is found.
  real_glide.py piece REAL.tsv REAL.let WORDS OUT SEED LIMIT
      There is no public set of pinyin strokes, so these are put together from pieces of real ones, the way speech is from recordings: every letter as somebody drew it between two letters
      that lie the same way from it. WORDS is a file of `glide_eval.py`, or strokes, to draw the same English words again and see how close this comes to the real ones."""
import collections, hashlib, json, random, re, sys

KEYS = {c: (off + i, r + .5) for r, (row, off) in enumerate([("qwertyuiop", .5), ("asdfghjkl", 1.), ("zxcvbnm", 2.)]) for i, c in enumerate(row)}

def strokes(out, files):
    people = collections.defaultdict(list)
    with open(out, "w") as o:
        for f in files:
            for l in open(f):
                d = json.loads(l); p = d["data"]; word = d["word"].lower().replace("'", "")
                if d.get("dual_finger") or d.get("layout", "qwerty") != "qwerty" or not re.fullmatch("[a-z]{2,}", word) or len(p) < 4 or d["distance"] > 110: continue
                path = ";".join("%d,%.3f,%.3f" % (q["t"] - p[0]["t"], q["x"] * 10, q["y"] * 3) for q in p)
                line = "\t".join([d["session"].removeprefix("anon-session-"), word, "%.4f" % (d["canvas_height"] / 3 / (d["canvas_width"] / 10)), str(round(d["canvas_width"])), "%.1f" % d["distance"], str(d["timestamp"]), path]) + "\n"
                o.write(line); people[line.split("\t", 1)[0]].append(line)
    random.seed(1); base = out.removesuffix(".tsv")
    with open(base + ".fit.tsv", "w") as fit, open(base + ".held.tsv", "w") as held:
        for who, v in sorted(people.items()):
            if len(v) >= 10: (held if int(hashlib.md5(who.encode()).hexdigest(), 16) % 10 >= 6 else fit).writelines(random.sample(v, min(len(v), 60)))

def piece(real, letters, words, out, seed, limit):
    import numpy as np
    from scipy.spatial import cKDTree
    # HIGH: rows to key widths. EVEN: points a hop is kept as. STYLE: how much a like hand counts next to a like way, OF: pieces to choose from.
    HIGH, EVEN, STYLE, OF = 1.35, 16, .35, 8; rng = np.random.default_rng(int(seed)); pick = np.random.default_rng(int(seed) + 1000); limit = int(limit); R, G = [], collections.defaultdict(list)
    for l in open(real):
        v = l.rstrip().split("\t"); p = np.array([[float(x) for x in q.split(",")] for q in v[-1].split(";")]); keep = [0]
        for i in range(1, len(p)):  # like the keyboard, and `letters`
            if np.hypot(*(p[i, 1:] - p[keep[-1], 1:])) >= .04: keep.append(i)
        R.append((v[0], v[1], float(v[2]), p[keep]))
    for l in open(letters): v = l.rstrip().split("\t"); G[int(v[1])].append((v[4], float(v[10]), float(v[7]), float(v[8]), v[2]))
    # Pieces of first, middle and last letters: the word, who, what comes before, what comes after; and which way the letters next to it lie.
    kind, feat, hands = ([], [], []), ([], [], []), collections.defaultdict(list)
    for n, g in G.items():
        who, word, hi, p = R[n]; assert all(x[4] == word for x in g), "the letters are of another file"; t = [x[1] for x in g]; L = len(g) - 1
        # Something else was drawn, or two letters at the same place.
        if not 1.1 < hi < 1.7 or L < 1 or any(np.hypot(x[2], x[3]) > 1.3 for x in g) or (np.diff(t) < 8).any(): continue
        k = np.array([(KEYS[x[0]][0], KEYS[x[0]][1] * hi) for x in g]); T, X, Y = p[:, 0], p[:, 1], p[:, 2] * hi
        def part(a, b, m, at): s = np.linspace(a, b, m); return np.stack([np.interp(s, T, X), np.interp(s, T, Y)], 1) - at, b - a
        hops = [part(t[i], t[i + 1], EVEN, k[i]) for i in range(L)]; back = lambda i: (hops[i][0] - (k[i + 1] - k[i]), hops[i][1])
        hands[who].append((np.log(np.mean([h[1] for h in hops])), np.mean([np.hypot(x[2], x[3]) for x in g])))
        for i in range(L + 1):
            c = 0 if i == 0 else 2 if i == L else 1; near = ([] if i == 0 else [(k[i - 1] - k[i]) / [1, hi]]) + ([] if i == L else [(k[i + 1] - k[i]) / [1, hi]])
            kind[c].append((word, who, part(0, t[0], 4, k[0]) if i == 0 else back(i - 1), part(t[L], T[-1], 4, k[L]) if i == L else hops[i])); feat[c].append(np.concatenate(near))
    hands = {w: np.mean(v, 0) for w, v in hands.items() if len(v) >= 10}; names = list(hands); v = np.array(list(hands.values())); style = {w: (h - v.mean(0)) / v.std(0) * STYLE for w, h in hands.items()}; trees = []
    for c in range(3):
        ok = [j for j, x in enumerate(kind[c]) if x[1] in style]; kind[c][:] = [kind[c][j] for j in ok]; f = np.array([feat[c][j] for j in ok]); trees.append((cKDTree(np.hstack([f, [style[x[1]] for x in kind[c]]])), f))
    off = []
    def draw(word, hand):
        w = [c for i, c in enumerate(word) if i == 0 or c != word[i - 1]]; k = np.array([(KEYS[c][0], KEYS[c][1] * HIGH) for c in w]); L = len(w) - 1; got = []
        if L < 1: return None
        for i in range(L + 1):
            c = 0 if i == 0 else 2 if i == L else 1; q = np.concatenate(([] if i == 0 else [(k[i - 1] - k[i]) / [1, HIGH]]) + ([] if i == L else [(k[i + 1] - k[i]) / [1, HIGH]])); tree, f = trees[c]
            j = tree.query(np.concatenate([q, hand]), 3 * OF)[1]; j = [x for x in j if kind[c][x][0] != word][:OF] or j[:1]; j = j[rng.integers(len(j))]; off.append(abs(f[j] - q).max()); got.append((kind[c][j], f[j]))
        s = np.linspace(0, 1, EVEN); mix = (s * s * (3 - 2 * s))[:, None]; (pre, d), at = got[0][0][2], 0; pts = [(d * m / 3, *(pre[m] + k[0])) for m in range(3)]; at = d
        for i in range(L):
            # A hop is what the one letter's piece did after it, turning into what the next one's did before it. Where these went another way, the rest is made up for on the way.
            # It takes as long as one of the two did: their mean would be steadier than any hand.
            (a, da), (b, db), h = got[i][0][3], got[i + 1][0][2], k[i + 1] - k[i]
            a = a + (h - got[i][1][-2:] * [1, HIGH]) * s[:, None] + k[i]; b = b - (h + got[i + 1][1][:2] * [1, HIGH]) * (1 - s[:, None]) + k[i + 1]; z = (1 - mix) * a + mix * b; d = (da, db)[pick.integers(2)]; pts += [(at + d * s[m], *z[m]) for m in range(EVEN - 1)]; at += d
        post, d = got[-1][0][3]; pts += [(at + d * m / 3, *(post[m] + k[L])) for m in range(4)]; keep = [pts[0]]
        for q in pts[1:]:
            if np.hypot(q[1] - keep[-1][1], (q[2] - keep[-1][2]) / HIGH) >= .04: keep.append(q)
        return ";".join("%d,%.3f,%.3f" % (a, b, c / HIGH) for a, b, c in keep) if len(keep) > 1 else None
    lines = [l.rstrip("\n").split("\t") for l in open(words, encoding="utf-8")]; zh = len(lines[0]) == 2
    with open(out, "w", encoding="utf-8") as o:
        for v in (lines[:limit] if zh else [lines[i] for i in rng.choice(len(lines), min(limit, len(lines)), replace=False)]):
            who = names[rng.integers(len(names))]; who = who if zh or v[0] not in style else v[0]; s = [draw(p.replace(" ", ""), style[who]) for p in (v[1].split("|") if zh else [v[1]])]
            if all(s): o.write("\t".join([who, v[0], str(HIGH), v[1], "|".join(s)] if zh else [who, v[1], str(HIGH), s[0]]) + "\n")
    print("pieces that lie more than half a key otherwise: %.1f%%" % (100 * np.mean(np.array(off) > .5)), file=sys.stderr)

if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["strokes"] and len(a) > 2: strokes(a[1], a[2:])
    elif a[:1] == ["piece"] and len(a) == 7: piece(*a[1:])
    else: sys.exit(__doc__)
