#!/usr/bin/env python3
"""Paints the parts of the pixel mascot, after her sprite sheet (docs/art/pixel-w3f-blonde.jpg): scripts/pixel.py [preview.png].
Needs Pillow. Writes res/drawable-nodpi/ayano.png: the parts of PARTS side by side, each on a sheet of W x H, in its place.

Everything is drawn here with curves on a pixel grid, in the proportions of the sheet. A curve is a list of points; the third
value of a point makes it a corner. A tone is a position in the ramp of a material: 0 the lightest, the last one its outline.
The light comes from the upper left. The app moves the parts and draws ribbons, braid and tassel itself (ui/Puppet.kt)."""
import os, sys, math
from PIL import Image, ImageDraw
W, H, MID = 61, 90, 30.5      # the middle column is 30
def ramp(*c): return [tuple(int(v[k:k + 2], 16) for k in (0, 2, 4)) for v in c]
HAT = ramp('93a0d0', '7583b8', '5f6ca0', '515c90', '434c7f', '353b6b', '211e4b')
CAPE = ramp('8fa8e6', '6c88d0', '5170ba', '4260a6', '354d8c', '2a3a70', '1d1f48')
HAIR = ramp('fff6d2', 'fde9ae', 'fbdc8e', 'f3c873', 'e3ab5b', 'c88b47', 'a06a37', '7a4e2e')
SKIN = ramp('fff7ee', 'ffeddd', 'fee0cb', 'f9c9b0', 'eaa88f', 'b9775f', '7b4a42')
LINEN = ramp('fffefa', 'fbf5ea', 'efe5da', 'dccfc8', 'bfb0b2', '94868f', '4a3f55')
LILAC = ramp('e3d3f5', 'cbb3ea', 'b498da', '9a7cc4', '7d5fa8', '5d4386', '38285c')
GOLD = ramp('fff0b8', 'f7d987', 'e0b45a', 'b98a3f', '86602e')
BOOT = ramp('9c8982', '7a6761', '5c4b49', '463839', '33282c', '221a20')
RED = ramp('d2495c', 'b12b43', '8f1f38')
BLUSH = ramp('ffc9bd', 'fbb3a8', 'f39f97')

def spline(pts, closed=True, n=12):
    """Catmull-Rom through the points, straight into and out of corners."""
    P = [p[:2] for p in pts]; K = [len(p) > 2 for p in pts]; out = []; m = len(P)
    for i in range(m if closed else m - 1):
        a, b = P[i], P[(i + 1) % m]; z = P[i - 1] if (closed or i) and not K[i] else a; y = P[(i + 2) % m] if (closed or i + 2 < m) and not K[(i + 1) % m] else b
        for k in range(n):
            t = k / n; out.append(tuple(.5 * (2 * a[d] + (b[d] - z[d]) * t + (2 * z[d] - 5 * a[d] + 4 * b[d] - y[d]) * t * t + (3 * a[d] - z[d] - 3 * b[d] + y[d]) * t ** 3) for d in (0, 1)))
    return out + ([] if closed else [P[-1]])
def shape(*pts):
    """The pixels at least half inside a closed curve."""
    S = 8; i = Image.new('L', (W * S, H * S)); ImageDraw.Draw(i).polygon([(x * S, y * S) for x, y in spline(pts)], fill=255); p = i.resize((W, H), Image.BOX).load()
    return {(x, y) for x in range(W) for y in range(H) if p[x, y] >= 128}
def stroke(*pts):
    """One pixel wide, without corners that are filled in."""
    c = spline(pts, False, 40); out = []
    for x, y in c:
        q = (math.floor(x), math.floor(y))
        if not out or out[-1] != q: out.append(q)
    n = 1
    while n < len(out) - 1:
        a, b, d = out[n - 1], out[n], out[n + 1]
        if abs(a[0] - d[0]) == 1 and abs(a[1] - d[1]) == 1 and (a[0] == b[0] or a[1] == b[1]) and (b[0] == d[0] or b[1] == d[1]): out.pop(n)
        else: n += 1
    return set(out)
def flip(m): return {(60 - x, y) for x, y in m}
def near(m, dx, dy): return {(x + dx, y + dy) for x, y in m}
def edge(m): return {(x, y) for x, y in m if any(q not in m for q in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)))}

class Part:
    def __init__(self): self.p = {}
    def paint(self, m, colour):
        for q in m: self.p[q] = colour
        return self
    def tone(self, m, r, f):
        """[f] gives a tone for (u, v, x, y): u and v run from 0 to 1 across and down the shape."""
        rows, cols = {}, {}
        for x, y in m: a, b = rows.get(y, (x, x)); rows[y] = (min(a, x), max(b, x)); a, b = cols.get(x, (y, y)); cols[x] = (min(a, y), max(b, y))
        for x, y in m:
            a, b = rows[y]; c, d = cols[x]; t = f((x - a + .5) / (b - a + 1), (y - c + .5) / (d - c + 1), x + .5, y + .5); self.p[x, y] = r[max(0, min(len(r) - 1, round(t)))]
        return self
    def lined(self, m, r, f, line=None): return self.tone(m, r, f).paint(edge(m), line or r[-1])
    def put(self, o, only=None):
        for q, c in o.p.items():
            if only is None or q in only: self.p[q] = c
        return self
    def flipped(self): o = Part(); o.p = {(60 - x, y): c for (x, y), c in self.p.items()}; return o
    def without(self, m):
        for q in m: self.p.pop(q, None)
        return self
    def image(self):
        i = Image.new('RGBA', (W, H))
        for (x, y), c in self.p.items():
            if 0 <= x < W and 0 <= y < H: i.putpixel((x, y), c + (255,))
        return i
def typed(x0, y0, r, rows):
    """Small things pixel by pixel: every digit is a tone."""
    p = Part()
    for y, l in enumerate(rows.split()):
        for x, c in enumerate(l):
            if c != '.': p.p[x0 + x, y0 + y] = r[int(c)]
    return p
def step(u, *at):
    """How many of the thresholds u has passed."""
    return sum(u >= a for a in at)

# ------------------------------------------------------------------------------------------------ head

def brim(x):
    """The row of the edge over the forehead, a flat arc."""
    return 27 + (abs(x - 30) > 6) + (abs(x - 30) > 11)
def hat():
    half = [(29.4, 1.2), (27.2, 2.2), (25.9, 4.4), (24.6, 7.4), (22.9, 11), (21, 14.8), (19.2, 18.8), (17.4, 22.6), (15.9, 25.6), (15.2, 28)]
    m = shape(*half, (15.6, 29.6, 1), (45.4, 29.6, 1), *[(61 - x, y) for x, y in half[::-1]])
    p = Part().lined(m, HAT, lambda u, v, x, y: (1 if u < .1 else 0 if u < .1 + .11 * min(1, y / 9) and y < 21 else 1 if u < .27 else 2 if u < .6 + .06 * math.sin(y * .7) else 3 if u < .8 else 4))
    p.paint(stroke((33.5, 4), (34.3, 8), (36.5, 13), (39, 18)), HAT[4]); p.paint({(29, 2), (30, 2), (31, 2)}, HAT[1])
    for x, y in [q for q in p.p if q[1] > brim(q[0])]: del p.p[x, y]
    return p, m
def panel(hat_mask):
    """The white front with the sign on it, which slides over the hat when she turns her head."""
    left = [(30.5, 12.8), (28.2, 14.6), (25.4, 17), (22.3, 19.8), (19.6, 22.4), (17.4, 25.2), (17, 27.4)]
    m = shape((30.5, 12.8), *left[1:], (18.2, 29.8, 1), (24, 28.4), (30.5, 27.9), (37, 28.4), (42.8, 29.8, 1), *[(61 - x, y) for x, y in left[:0:-1]])
    p = Part().tone(m, LINEN, lambda u, v, x, y: max(step(abs(u - .46) * 2, .78, .9), 1 if v < .16 else 0) + (1 if u > .8 else 0) + (1 if y > 27 and abs(x - 30.5) > 7 else 0))
    p.paint({(x, y) for x, y in edge(m) if (x, y - 1) not in m or ((x - 1, y) not in m and x < 30) or ((x + 1, y) not in m and x > 30)} & {(x, y) for x, y in m if y < 25}, HAT[6])
    s = {(30, 16), (30, 17)} | {(x, 18) for x in range(26, 35)} | {(28, 19), (28, 20), (29, 21), (32, 19), (32, 20), (31, 21), (30, 22), (29, 23), (31, 23), (28, 24), (27, 24), (32, 24), (33, 24), (26, 25), (34, 25)}
    p.paint(s, RED[1]); p.paint({(30, 16), (26, 18), (34, 18), (30, 22)}, RED[0]); p.paint({(26, 25), (34, 25)}, RED[2])
    return p
def band():
    """The edge of the hat over the forehead, and its shadow on the hair."""
    b = {(x, brim(x)) for x in range(15, 46)}; return Part().paint(near(b, 0, 1), HAIR[5]).paint(b, HAT[6])
def lock(p, m, f, dark=5):
    """Hair without a line at the roots, a soft one along the sides and a dark one at the tip."""
    p.tone(m, HAIR, f); low = max(y for x, y in m)
    for x, y in edge(m):
        if y > 31: p.p[x, y] = HAIR[dark + (y > low - 5)]
    return p
def back_hair():
    half = [(17, 27, 1), (15.4, 31), (14.2, 35.6), (12.9, 40), (12.1, 43.6), (12.4, 46.8), (13.8, 49.2), (15.8, 50.6), (17.4, 50.2, 1), (18.8, 52), (21, 52.6), (23.4, 50.4), (24.6, 47, 1)]
    m = shape(*half, *[(61 - q[0], *q[1:]) for q in half[::-1]]); inner = shape((21, 30), (40, 30), (40.6, 48), (36, 54), (25, 54), (20.4, 48))
    p = Part().tone(m, HAIR, lambda u, v, x, y: 3 + (y > 46 + abs(x - 14) * .3) + (x > 45) - (x < 16 and 33 < y < 38)); p.paint(inner & m, HAIR[6]); p.paint(edge(m), HAIR[7])
    a = stroke((17.6, 38), (15.6, 43), (14.8, 46.4), (15.8, 49)); p.paint(a & m, HAIR[5]); p.paint(flip(a) & m, HAIR[5])
    p.paint(stroke((16.4, 31), (15.3, 36), (14, 41)) & m - edge(m), HAIR[2]); p.paint({(15, 34), (15, 35), (14, 37)} & m - edge(m), HAIR[1]); return p
def face():
    half = [(19.6, 30, 1), (19.4, 38), (19.8, 42.4), (21.2, 45.6), (23.6, 48.3), (26.8, 50.3), (30.5, 51)]; m = shape(*half, *[(61 - q[0], *q[1:]) for q in half[-2::-1]])
    p = Part().tone(m, SKIN, lambda u, v, x, y: 3 if y < 33 else 2 if y < 36 - abs(x - 30.5) * .12 else 0 if (x - 22.4) ** 2 / 6 + (y - 41) ** 2 / 9 < 1 or (x - 38.8) ** 2 / 5 + (y - 41) ** 2 / 8 < 1 else 1)
    low = {(x, y) for x, y in edge(m) if y > 42}; p.paint({(x, y) for x, y in near(low, -1, -1) & m if x > 31} - low, SKIN[2]); p.paint({(x, y) for x, y in near(low, 0, -1) & m if y > 47} - low, SKIN[2]); p.paint(low, SKIN[4]); p.paint({(x, y) for x, y in low if y > 48}, SKIN[5]); return p
def blush():
    p = Part(); m = shape((20.6, 44.6), (22.4, 43.4), (25, 44), (25.2, 45.6), (23.6, 46.8), (21.4, 46.6))
    for q in (m, flip(m)): p.tone(q, BLUSH, lambda u, v, x, y: (v > .3) + 0)
    return p
def fringe():
    """Locks that overlap and end round: two wide ones swept to one side, small ones beside them, and long ones around the cheeks."""
    p = Part(); ring = lambda x, y, c: abs(y - c - abs(x - 30) * .16)
    def curtain():
        q = Part()
        a = shape((17, 28, 1), (27.4, 28, 1), (26.6, 31), (25, 33.6), (23, 36), (21.7, 39), (21.2, 42.6), (21.7, 46.2), (21.4, 49.4), (20, 52, 1), (17.8, 50.2), (16.4, 47), (15.6, 42), (15.4, 36), (15.8, 31.4))
        lock(q, a, lambda u, v, x, y: 1 if ring(x, y, 32.4) < 1.5 and u < .7 else (3 if y < 30.4 else 2) + (u > .74) + (y > 47))
        for x, y in edge(a):
            if x < 19 and y < 49: q.p[x, y] = HAIR[3 if y < 40 else 4]
        q.paint(stroke((24.6, 31), (20.8, 34.6), (18.7, 39.4), (18.2, 44), (18.9, 49)) & a, HAIR[4]); q.paint({(18, 34), (19, 34), (19, 33), (17, 35), (21, 33), (20, 33)}, HAIR[0]); return q
    l = curtain(); r = curtain().flipped(); p.p.update(r.p); p.put(l)
    for x, y in list(r.p):                                             # the side away from the light
        if p.p[x, y] in (HAIR[2], HAIR[3]) and x > 41: p.p[x, y] = HAIR[HAIR.index(p.p[x, y]) + 1]
    def tuft(pts, c, *line):
        m = shape(*pts); lock(p, m, lambda u, v, x, y: 1 if ring(x, y, c) < 1.3 and u < .75 else 2 + (u > .72) + (y < 30) + (v > .86)); p.paint(stroke(*line) & m - edge(m), HAIR[4])
    tuft([(23.6, 28, 1), (28, 28, 1), (28, 32), (27, 34.8), (25.4, 36.6), (24.2, 36.2), (23.9, 33.4), (24, 31)], 31.8, (26.6, 32), (25.6, 35))
    tuft([(33, 28, 1), (37.4, 28, 1), (37.2, 32), (36.6, 34.6), (35.4, 36.4), (34.2, 36.2), (33.4, 34)], 31.6, (35.6, 32), (35.2, 35))
    tuft([(30, 28, 1), (34.8, 28, 1), (34.9, 32), (34.2, 35.4), (32.8, 37.8), (31.2, 38), (30.2, 35)], 31.8, (33.4, 32), (32.4, 36))
    tuft([(25.6, 28, 1), (31.8, 28, 1), (32.2, 32), (31.7, 35.6), (30.3, 38.4), (28.4, 38.6), (27, 36.4), (26, 33)], 32, (30.2, 32.6), (29.6, 37))
    p.paint({(27, 31), (28, 31), (28, 32), (29, 32), (27, 32), (33, 31), (33, 32)}, HAIR[0]); return p
def bow():
    """The left one, around its knot at (15, 29)."""
    return typed(9, 25, LILAC, """..666...666..
.60126.62106.
6012266622106
6112346432116
6123451543216
6123456543216
6223364633226
6233666663326
.63366.66336.
..666...666..""")
# ------------------------------------------------------------------------------------------------ body

def neck(): m = shape((28, 48, 1), (33, 48, 1), (33, 54, 1), (28, 54, 1)); return Part().tone(m, SKIN, lambda u, v, x, y: 4 if y < 52 else 3)
def trim(p, pts, w=1):
    s = stroke(*pts); p.paint(near(s, 0, 1), CAPE[6]); p.paint(s, GOLD[2])
    for n, q in enumerate(sorted(s)):
        if n % 4 == 1: p.paint({q}, GOLD[1])
def collar():
    m = shape((23, 49.6), (28.4, 50.6, 1), (30.5, 54.6, 1), (32.6, 50.6, 1), (38, 49.6), (41.6, 52.4), (43.8, 56.6), (44, 59, 1), (37.5, 59.6), (30.5, 58.4), (23.5, 59.6), (17, 59, 1), (17.2, 56.6), (19.4, 52.4))
    p = Part().lined(m, CAPE, lambda u, v, x, y: (3 if y < 52 else 1 if u < .3 and v < .6 else 2 if u < .72 else 3) + (1 if abs(x - 30.5) < 3.4 else 0))
    p.paint(stroke((21.8, 53), (20.4, 57)) , CAPE[3]); p.paint(stroke((39.6, 53), (41, 57)), CAPE[4]); trim(p, [(17.6, 57.8), (23.5, 58.4), (27.5, 57.8)]); trim(p, [(33.5, 57.8), (37.5, 58.4), (43.4, 57.8)]); return p
def tie():
    """The little golden bow under the collar, with two loose ends."""
    p = Part(); loops = typed(25, 53, GOLD, """.3.......3.
313.....313
31133.33113
32223332223
.33.333.33.""")
    e = shape((30.4, 57), (28.6, 59.4), (27, 62.6), (25.8, 65.6, 1), (27.4, 65.2, 1), (28.4, 66.2, 1), (29.8, 61.6), (31, 58))
    for f in (0, 1):
        x = flip(e) if f else e; p.tone(x, GOLD, lambda u, v, x, y: 1 + step(u, .4, .75) + (v > .8)).paint({q for q in edge(x) if (q[0] + (-1 if f else 1), q[1]) not in x}, GOLD[3])
    p.put(loops); k = {(x, y) for x in (29, 30, 31) for y in (55, 56, 57)}; return p.paint(k, CAPE[6]).paint({(30, 55), (30, 56)}, CAPE[2]).paint({(29, 55)}, CAPE[0])
def cape():
    """The long one behind her, open in front."""
    half = [(18.6, 53, 1), (15.8, 58), (12.4, 63.6), (9.4, 69), (7.4, 73.4), (7.2, 76), (9, 78.4), (11.6, 79.4, 1), (12, 77.4, 1), (17, 78.4), (23, 78.8, 1), (24, 60, 1)]
    m = shape(*half, *[(61 - q[0], *q[1:]) for q in half[::-1]])
    p = Part().lined(m, CAPE, lambda u, v, x, y: 4 if abs(x - 30.5) < 19 - (76 - y) * .4 else (1 if x < 30 else 3) + (1 if y > 74 else 0))
    for f in (0, 1):
        s = stroke((17.6, 58), (15, 63.6), (12.6, 69.6), (11.4, 74), (11.2, 78.4)); s = flip(s) if f else s; p.paint(near(s, -1 if f else 1, 0) & m, CAPE[6]); p.paint(s & m, GOLD[2]); p.paint({q for q in s if q[1] % 5 == 2}, GOLD[1]); p.paint({q for q in s if q[1] > 74}, GOLD[3])
        d = stroke((16.5, 68), (15.4, 74), (15, 78)); p.paint((flip(d) if f else d) & m, CAPE[5]); d = stroke((20, 70), (19.4, 78)); p.paint((flip(d) if f else d) & m, CAPE[5])
    return p
def skirt(m, folds, hem):
    p = Part().tone(m, LINEN, lambda u, v, x, y: step(abs(x - 29.8), 5, 8, 11) + (1 if v < .14 else 0) + (1 if x > 38 else 0))
    for f in folds: s = stroke(*f); p.paint(s & m, LINEN[4]); p.paint(near(s, 1, 0) & m, LINEN[1])
    e = edge(m); p.paint({q for q in e if q[1] > hem or abs(q[0] - 30) > 6}, LINEN[6]); return p
def dress():
    m = shape((27, 57, 1), (34, 57, 1), (35.4, 63), (38.6, 68.6), (42.4, 72.6), (43.4, 75), (41, 76.8), (36, 77.8), (30.5, 77.9), (25, 77.8), (20, 76.8), (17.6, 75), (18.6, 72.6), (22.4, 68.6), (25.6, 63))
    return skirt(m, [[(27.4, 68), (26.4, 73), (26.2, 77)], [(33.4, 68), (34.6, 73), (34.8, 77)], [(22.8, 71.5), (21.8, 76)], [(38, 71.5), (39.2, 76)]], 75)
def lap():
    """Her dress when she sits: over the knees and down the edge."""
    m = shape((27, 57, 1), (34, 57, 1), (35.4, 62), (38.6, 66.4), (43, 69.6), (44.8, 72.4), (44, 75.4), (41, 77.6), (37, 78.4), (33.6, 77.6), (30.5, 76.6), (27.4, 77.6), (24, 78.4), (20, 77.6), (17, 75.4), (16.2, 72.4), (18, 69.6), (22.4, 66.4), (25.6, 62))
    p = skirt(m, [[(28.4, 66), (28.8, 71), (30, 76)], [(32.8, 66), (32.2, 71), (31, 76)]], 74)
    for f in (0, 1): k = shape((21, 73), (24.4, 71.4), (27.4, 73), (27, 74.6), (24, 73.6), (21.6, 74.6)); p.paint(flip(k) if f else k, LINEN[0]); s = stroke((19.6, 76), (21.6, 73.6), (24.4, 72.6)); p.paint(flip(s) if f else s, LINEN[3])
    return p
def flaps():
    """The front of the cape over the dress."""
    p = Part()
    for f in (0, 1):
        m = shape((20.4, 58.4, 1), (28.6, 58, 1), (28, 61.4), (26.8, 65.4), (25, 69), (22.8, 71.2), (20, 71.4), (17.6, 70.2, 1), (18.6, 66), (19.8, 62)); m = flip(m) if f else m
        p.lined(m, CAPE, (lambda u, v, x, y: 2 if u < .28 else 1 if u < .5 and y > 62 else 2 if u < .8 else 3) if not f else (lambda u, v, x, y: 2 if u < .45 else 3 if u < .8 else 4))
        s = stroke((28, 59), (27.2, 62.4), (25.8, 66.2), (24, 69.2), (21.8, 70.6), (18.2, 69.8)); p.paint(flip(s) if f else s, GOLD[2]); t = {q for q in s if (q[0] + q[1]) % 5 == 0}; p.paint(flip(t) if f else t, GOLD[0])
        p.paint({(22, 68), (22, 67), (23, 68), (21, 68)} if not f else {(38, 68), (38, 67)}, CAPE[1]); d = stroke((21.8, 61), (20.8, 65), (20, 69)); p.paint(flip(d) if f else d, CAPE[4])
    return p
def hand(p, pts, dark): p.lined(shape(*pts), SKIN, lambda u, v, x, y: 1 + step(v, .6) + dark, SKIN[5])
def arm(f):
    p = Part(); s = shape((20.6, 57.6, 1), (18, 58.4), (15.2, 61.4), (13, 64.8), (12.4, 67.2), (14.6, 68.4), (17.4, 68), (19.2, 65), (20.8, 61.4)); hand(p, [(13.4, 67), (17, 67), (17.4, 69.4), (15.8, 71.2), (13.6, 70.8), (12.8, 69)], f)
    p.lined(s, LINEN, lambda u, v, x, y: (0 if u < .5 else 1 if u < .7 else 3) + (1 if v > .8 else 0) + f); p.paint(stroke((16.8, 62), (15.4, 65.4)), LINEN[3 + f]); return p.flipped() if f else p
def arm_up(f):
    """Thrown up in the air."""
    p = Part(); s = shape((21.6, 58.6), (17.6, 56.8), (13.2, 52.8), (10, 48.4), (8.2, 45), (10.2, 43), (13, 43.2), (16, 47), (19.6, 51.2), (22.6, 54.6)); hand(p, [(8.2, 44.6), (7, 42), (7.6, 39.4), (9.8, 38.8), (11.6, 40.4), (12.2, 43.2)], f)
    p.lined(s, LINEN, lambda u, v, x, y: (0 if v < .4 else 1 if v < .66 else 3) + f); p.paint(stroke((12.4, 48), (15.8, 51.4)), LINEN[3 + f]); return p.flipped() if f else p
def leg(f):
    p = Part(); m = shape((22.8, 73, 1), (28, 73, 1), (27.8, 81.4, 1), (23, 81.4, 1)); p.lined(m, SKIN, lambda u, v, x, y: (3 if y < 79 else 1) + (u > .7) + f, SKIN[6])
    b = shape((22.4, 80, 1), (28.4, 80, 1), (28.7, 83.6), (28.4, 86), (27, 87.4), (24, 87.4), (22.4, 86), (22.1, 83.6)); p.lined(b, BOOT, lambda u, v, x, y: 3 if v < .3 else (1 if .25 < u < .6 else 2) + (v > .8) + f); p.paint({(24, 83), (25, 83)}, BOOT[0]); return p.flipped() if f else p
def shin(): m = {(x, y) for x in range(0, 5) for y in range(0, 14)}; return Part().tone(m, SKIN, lambda u, v, x, y: 1 + step(u, .55, .75) + (2 if y < 2 else 0)).paint({q for q in m if q[0] in (0, 4)}, SKIN[6])
def dangling(k):
    """A boot at the end of a hanging leg: 0 hanging straight, 1 swung to the front, with its sole to be seen, 2 swung back. Seven wide."""
    return typed(0, 0, BOOT, (""".55555.
5311235
5210235
5111235
5122335
5333345
.55555.""", """.55555.
5321235
5355535
5511155
5100115
5111125
5455545
5112225
.55555.""", """.55555.
5433345
5434345
5443445
.55555.""")[k])
def pen():
    """Held in the right hand when both arms are up; the tip at (57, 14)."""
    p = Part(); m = shape((50.6, 40.6, 1), (52.6, 41.4, 1), (56.6, 24.8, 1), (54.2, 24.2, 1)); p.lined(m, BOOT, lambda u, v, x, y: 1 + step(u, .5)); g = shape((53.8, 25.4, 1), (56.8, 26.2, 1), (57.4, 22.8, 1), (54.4, 22, 1)); p.lined(g, GOLD, lambda u, v, x, y: step(u, .3, .7), GOLD[4])
    n = shape((54.2, 23, 1), (53.6, 19), (56.8, 12.6, 1), (59, 19.8), (57.4, 23.6, 1)); p.lined(n, LINEN, lambda u, v, x, y: 0 if u < .5 else 3); p.paint(stroke((56.4, 14), (56.4, 19)), LINEN[6]); return p

def ramps():
    """Colours for what the app draws: ribbons, hair, gold, eyes and mouth."""
    p = Part()
    for y, c in enumerate((LILAC, HAIR, GOLD, ramp('2a2230', '463a4e', '96605a', 'c9525f', 'f0918f', 'fffefa'))):
        for x, q in enumerate(c): p.p[x, y] = q
    return p
_h, _m = hat()
PARTS = dict(back_hair=back_hair(), cape=cape(), leg_l=leg(0), leg_r=leg(1), dress=dress(), lap=lap(), flaps=flaps(), neck=neck(), collar=collar(), tie=tie(), arm_l=arm(0), arm_r=arm(1), up_l=arm_up(0), up_r=arm_up(1), pen=pen(),
             face=face(), blush=blush(), fringe=fringe(), hat=_h, panel=panel(_m), band=band(), bow_l=bow(), bow_r=bow().flipped(), shin=shin(), boot0=dangling(0), boot1=dangling(1), boot2=dangling(2), ramps=ramps())

if __name__ == '__main__':
    out = Image.new('RGBA', (W * len(PARTS), H))
    for n, p in enumerate(PARTS.values()): out.paste(p.image(), (n * W, 0))
    d = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/res/drawable-nodpi'); os.makedirs(d, exist_ok=True); out.save(d + '/ayano.png', optimize=True)
    if len(sys.argv) > 1:
        def pose(names, eyes):
            i = Image.new('RGBA', (W, H))
            for n in names.split(): i.alpha_composite(PARTS[n].image())
            for x in (24, 35):
                for y in range(38, 44):
                    for k in (0, 1): i.putpixel((x + k, y), (42, 34, 48, 255) if y < 41 else (70, 58, 78, 255))
            for x in (29, 30, 31): i.putpixel((x, 47), (150, 96, 88, 255))
            return i
        S = 14; a = [pose('back_hair cape leg_l leg_r dress flaps neck collar tie arm_l arm_r face blush fringe hat panel band bow_l bow_r', 0), pose('back_hair cape lap flaps neck collar tie up_l up_r face blush fringe hat panel band bow_l bow_r pen', 0)]
        sheet = Image.new('RGBA', (W * S * 2, H * S), (222, 236, 245, 255))
        for n, i in enumerate(a): i = i.resize((W * S, H * S), 0); sheet.alpha_composite(i, (n * W * S, 0))
        sheet.save(sys.argv[1])
