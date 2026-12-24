#!/usr/bin/env python3
"""Paints the parts of the second pixel mascot, after her sprite sheet (docs/art/pixel-w4d-silver.jpg): scripts/pixel_silver.py
[preview.png]. Needs Pillow. Writes res/drawable-nodpi/ayano_silver.png.

Drawn with the curves of pixelkit.py, in the proportions of the sheet's front view. The light comes from the upper left. The app
moves the parts, hangs the drops of the brim and draws the ribbons itself (ui/Puppet.kt)."""
import sys, math
from pixelkit import *
grid(79, 90)                    # the middle column is 39
HAT = ramp('8a8fbc', '7a7dac', '61649a', '55588a', '434572', '35365e', '1f1e42')
BRIM = ramp('858fc0', '7078aa', '5e6394', '505484', '41446f', '32355f', '1f1e42')
UNDER = ramp('454b7e', '3c4170', '333762', '2a2c54', '1f1e42')
COAT = ramp('a3b8e0', '7b92c4', '5a70a6', '4b5e94', '3d4d80', '2d3561', '1f1d40')
HAIR = ramp('faf6fc', 'ebe5f3', 'dcd5ea', 'cac1dc', 'b1a7c8', '9086ab', '6c6288', '4e466c')
SKIN = ramp('fff8ec', 'ffeedb', 'fde2ca', 'f6caae', 'e2a48c', 'b07566', '6b3f42')
IVORY = ramp('fffef6', 'f8f4e8', 'e8e3d6', 'd2ccc1', 'b3aca6', '8b8384', '4d434f')
LACE = ramp('fbf0cc', 'ecdcae', 'd9c48e', 'bfa670', '957f56', '3a2b34')
TRIM = ramp('f3dba0', 'd6b67e', 'b39263', '86694f', '3a2b34')
GOLD = ramp('fff6cc', 'f8e2a0', 'e6c27a', 'c4975a', '8f6846', '5a3d3c')
RIBBON = ramp('fdf2d2', 'f7e5ba', 'edd2a0', 'd9b98a', 'b7977c', '8d7a8c', '5f5678')
BOOT = ramp('a3938c', '85766f', '6b5d59', '514543', '3b2f33', '231a22')
RED = ramp('f08a86', 'd64b52', 'a92334', '6f1526')
BLUSH = ramp('ffd9c9', 'fdc8b8', 'f8b3a6')
DROP = ramp('fff6da', 'f7e2b4', 'd9c096', 'ab9270', '85705a')
QUILL = ramp('ffffff', 'eef3f4', 'd3dcde', 'aab5ba', '6f7480')

# ------------------------------------------------------------------------------------------------ hat

LIP = [(6, 28.2), (9.4, 26), (14.6, 24.7), (20, 24.2), (25.6, 24.5), (30, 25.4), (35, 26.8), (40, 28.5), (45, 30.3), (50, 32), (55, 33.4), (60, 34.2), (66, 34.4), (73, 33.6)]
def lip(x):
    """The row of the front edge of the brim."""
    for a, b in zip(LIP, LIP[1:]):
        if a[0] <= x <= b[0]: return a[1] + (b[1] - a[1]) * (x - a[0]) / (b[0] - a[0])
    return LIP[0][1] if x < 9 else LIP[-1][1]
def under():
    """What is seen of the underside of the brim, behind the head."""
    m = shape((5, 28, 1), (12, 23.6), (30, 23), (52, 28), (73.6, 32.6, 1), (73.4, 34.6), (71.4, 36.4), (68.6, 38.2), (64.6, 39.6), (58, 40), (50, 38), (30, 38), (21.4, 39.8, 1), (17.4, 38.4), (12.6, 36.6), (8.4, 33.9), (5.6, 31))
    p = Part().tone(m, UNDER, lambda u, v, x, y: 2 + (1 if y < lip(x) + 2.6 else 0) - (1 if x < 20 and y > 33.4 + (x - 8) * .17 else 0) - (1 if x < 20 and y > 34.6 + (x - 8) * .17 else 0) - (1 if x > 58 and y > 37 else 0))
    return p.paint(edge(m), UNDER[4])
def crown():
    """The pointed part, bent over to the side, with its tip rolled up."""
    m = shape((24.6, 23, 1), (25.4, 19.4), (27.6, 16), (29.8, 12.8), (32, 9.4), (34.6, 6), (37.6, 3), (40.6, 1), (44.6, .1), (48.4, .5), (51.4, 2.4), (54.6, 5.2), (57.8, 7.8), (59.8, 8.9),
              (61.8, 8.2), (64, 9.6), (65.3, 12.4), (65, 15.4), (63.2, 17.8), (60.4, 18.8), (57.7, 17.9), (56.3, 15.6), (56.7, 14.2, 1), (58.8, 14.2, 1), (59, 15.6), (60.4, 16.1), (61.5, 15), (61.2, 13.4), (59.2, 12.9), (55.6, 13.4), (52.2, 13.6, 1),
              (52, 16.4), (52.6, 19), (54, 22.4), (55.6, 27, 1), (40, 27, 1))
    fold = shape((46, 6.2, 1), (49.6, 7.6, 1), (52.6, 9.4), (57, 10.6), (62.4, 11.6), (64.8, 13), (64, 16.6), (60, 19), (56, 16), (58, 12.8), (51.8, 13.4, 1), (52, 17), (53, 20), (55.6, 27, 1), (49, 26, 1), (46.6, 21), (45.6, 17.4), (47.4, 14), (44.8, 10.4, 1), (48.4, 11, 1))
    deep = shape((48.4, 8.4, 1), (51.4, 10.4), (56, 11.6), (60.6, 12.2), (60, 13.6, 1), (52, 13.6, 1), (52, 17), (52.8, 21), (54.6, 26, 1), (50.8, 24), (49.2, 19), (49.6, 14))
    def t(u, v, x, y):
        d = min(math.hypot(x - a, y - b) for a, b in rim)              # how far from the lit side
        lit = 0 if d < 2.1 and y < 18 else 1 if d < 3.6 + .7 * math.sin(y * 1.1) else 2 if x < 45.5 + 2.4 * math.sin(y * .55) or y < 6 else 3
        return max(lit, 5 if (int(x), int(y)) in deep else 4 if (int(x), int(y)) in fold else 0)
    rim = [(x + .5, y + .5) for x, y in edge(m) if (x < 40 and y < 21) or (40 <= x < 58 and y < 9 and (x, y - 1) not in m)]
    p = Part().tone(m, HAT, t)
    p.paint({(62, 9), (63, 10), (63, 11), (64, 12), (62, 10)} & m, HAT[1]); p.paint({(56, 9), (57, 9), (58, 10), (54, 7), (55, 8), (59, 10)} & m, HAT[2]); p.paint(stroke((36, 16), (39, 11), (42, 7)) & m, HAT[2]); return p.paint(edge(m), HAT[6])
def brim():
    """Its upper side: a crescent that is high on the one side and comes down on the other."""
    top = [(4.9, 29.6, 1), (6, 26.6), (9, 24.4), (13.4, 22.6), (19, 21.2), (25, 20.6, 1), (32, 21.4), (40, 22), (47, 23.4), (54.2, 24.2, 1), (58, 26), (63, 27.6), (68, 29.6), (73.9, 32, 1), (73.9, 34.2, 1)]
    m = shape(*top, *[(x, y + .9) for x, y in LIP[-2:0:-1]]); e = edge(m)
    p = Part().tone(m, BRIM, lambda u, v, x, y: 5 if y > lip(x) + 1 else 0 if y > lip(x) - (.9 if x < 60 else 1.3) else 1 if y > lip(x) - (2 if x < 36 else 1.8) else (2 if x < 38 + (y - 22) * 1.4 else 3 if x < 48 + (y - 24) * .8 else 4) if y > 22.6 + max(0, x - 40) * .16 else 4 if x < 50 else 5)
    p.paint(e, BRIM[6])
    p.paint({(x, y) for x, y in e if 25 <= x <= 53 and (x, y - 1) not in m}, BRIM[5]); return p
def bead(p, cx, cy, big, dark):
    """A diamond of gold on the string around the hat."""
    for y in range(cy - 4, cy + 5):
        for x in range(cx - 4, cx + 5):
            d = abs(x - cx) + abs(y - cy); r = 2 if big else 1.6
            if d <= r: p.p[x, y] = GOLD[min(4, (0 if (x - cx) + (y - cy) * 1.3 < -.9 else 1 if (x - cx) + (y - cy) < 1.2 else 2) + dark)]
            elif d <= r + 1.1: p.p.setdefault((x, y), GOLD[5])
def beads():
    p = Part(); at = [(27, 18, 0, 1), (33, 18, 1, 0), (39, 19, 1, 0), (45, 20, 1, 0), (51, 22, 1, 1), (54, 26, 0, 2)]
    line = stroke(*[(x + .5, y + .5) for x, y, *_ in at])
    for a in at: bead(p, *a)
    for q in line: p.p.setdefault(q, GOLD[4]); p.p.setdefault((q[0], q[1] + 1), GOLD[5])
    for q in line:
        if p.p[q] == GOLD[5]: p.p[q] = GOLD[4]
    return p
def drop():
    """One of the drops along the edge of the brim; the column in the middle hangs on it."""
    return typed(0, 0, DROP, """.4.
.3.
303
303
203
313
.4.""")

# ------------------------------------------------------------------------------------------------ head

def strands(p, m, base, lines, light=()):
    """Hair: a tone, dark lines between the locks, light ones on them, and a soft outline."""
    p.tone(m, HAIR, base)
    for l in light: p.paint(stroke(*l) & m, HAIR[0])
    for l in lines: p.paint(stroke(*l) & m, HAIR[5])
    return p
def back_hair():
    half = [(20.6, 27, 1), (20.4, 33), (20.6, 38), (21.4, 42.6, 1), (26.4, 43, 1), (26.6, 48), (28.4, 51.4), (31, 52.4), (34, 50, 1)]
    m = shape(*half, *[(79 - q[0], *q[1:]) for q in half[::-1]]); return Part().tone(m, HAIR, lambda u, v, x, y: 5 if abs(x - 39.5) > 15 else 6).paint(edge(m), HAIR[6])
def ring(f):
    """The plait that is rolled into a ring beside the cheek: twists around a hole."""
    p = typed(18, 41, HAIR, """....6666....
...621526...
..6112511266
.61125551126
.62256665236
6555g...6556
61156...6226
61126...6226
622356665236
.65511511556
.6351251256.
..65235236..
...666666...""".replace('g', '6')); return p.flipped() if f else p
def face():
    half = [(28.4, 30, 1), (28.2, 39), (28.6, 43), (30, 46.4), (32.4, 48.9), (35.6, 50.4), (39.5, 50.9)]; m = shape(*half, *[(79 - q[0], *q[1:]) for q in half[-2::-1]])
    p = Part().tone(m, SKIN, lambda u, v, x, y: 3 if y < 34.4 else 2 if y < 36.4 - abs(x - 39.5) * .1 else 0 if (abs(x - 39.5) - 9) ** 2 / 4 + (y - 41) ** 2 / 9 < 1 else 1)
    low = {(x, y) for x, y in edge(m) if y > 42}; p.paint({(x, y) for x, y in near(low, -1, -1) & m if x > 42} - low, SKIN[2]); p.paint({(x, y) for x, y in near(low, 0, -1) & m if y > 47} - low, SKIN[2])
    p.paint(low, SKIN[4]); p.paint({(x, y) for x, y in low if y > 46}, SKIN[5]); return p
def blush():
    p = Part(); m = shape((29, 44.4), (31, 43.6), (34, 43.8), (34.4, 45.2), (32.6, 46.4), (29.8, 46.2))
    for q in (m, flip(m)): p.tone(q, BLUSH, lambda u, v, x, y: 1 + (v > .5))
    return p
def fringe():
    p = Part()
    # Long locks in front of the ears, wide on top and pointed below.
    l = shape((21.4, 24, 1), (32.4, 24, 1), (32, 29.6), (30.4, 33.4), (28.9, 37), (28.7, 41), (29.2, 44.8), (28.6, 47.4, 1), (26.6, 45.6), (24.4, 43.6), (22.4, 42.6, 1), (21.6, 38), (21.2, 31))
    r = shape((47, 27, 1), (57.6, 30, 1), (57.6, 34), (57.4, 39), (56.6, 42.6, 1), (54.6, 43.6), (52.4, 45.6), (50.4, 47.4, 1), (49.8, 44.8), (50.3, 41), (50.2, 38), (48.6, 35), (46.6, 32))
    side = lambda u, v, x, y: (3 if y < 29 else 1 if u < .45 else 2 if u < .8 else 3) + (1 if y > 42 else 0)
    strands(p, l, side, [((25.4, 34), (24.6, 38), (24.8, 42.6)), ((31, 27), (29.4, 31), (27.8, 34.6), (27.4, 39))], [((23.4, 29), (22.8, 33), (23, 38)), ((27, 28), (26.2, 32), (26.3, 37))])
    strands(p, r, lambda u, v, x, y: side(u, v, x, y) + (1 if x > 54.6 else 0), [((53.4, 35), (53.9, 39), (53.6, 43))], [((52, 34), (51.6, 38), (51.6, 42))])
    for m, w in ((l, 0), (r, 1)):
        for x, y in edge(m):
            if y > 30: p.p[x, y] = HAIR[6 if y > 41 else 5]
    # Between them three locks swept to the side, the middle one the longest.
    a = shape((28, 25, 1), (37, 26, 1), (36.4, 29.6), (34, 32.4), (31.6, 35), (29.8, 38.4, 1), (29.2, 35), (29, 30)); c = shape((40, 27, 1), (52, 30, 1), (52, 34), (51.6, 38, 1), (49.4, 36.4), (46.8, 34.6), (44.4, 32.2)); b = shape((34.4, 25.4, 1), (46.4, 29, 1), (45.8, 32), (44.8, 35.4), (43.6, 38.4, 1), (41.6, 37), (40.4, 36.4, 1), (39, 38.2, 1), (37, 36.4), (35.6, 33.8), (34.6, 30))
    for m, ls, hs in ((a, [((34.6, 28), (32.6, 31.4), (30.8, 34.6))], [((31.6, 27), (30.8, 31))]), (c, [((46.6, 31), (48.6, 33.6), (50.4, 36.4))], [((49, 31), (50.4, 34))]), (b, [((37.4, 29), (38, 33), (39.2, 36.6)), ((42.4, 30), (42, 33.4), (42.6, 36.6))], [((39.6, 30), (39.8, 33), (40.4, 35)), ((36, 28), (36.4, 31.6))])):
        strands(p, m, lambda u, v, x, y: (3 if y < lip(x) + 2.4 else 1 if v < .72 else 2) + (1 if u > .82 else 0), ls, hs)
        for x, y in edge(m):
            if y > lip(x) + 3.4: p.p[x, y] = HAIR[5 if y < 36 else 6]
    return p

# ------------------------------------------------------------------------------------------------ body

def both(p, f):
    """[f] draws the left half; the right one is its mirror, a little darker because the light comes from the left."""
    l = f(0); r = f(1).flipped(); return p.put(r).put(l)
def neck(): return Part().tone(shape((37, 49, 1), (42, 49, 1), (42, 54.4, 1), (37, 54.4, 1)), SKIN, lambda u, v, x, y: 4 if y < 52 else 3)
def collar():
    """A standing blue collar, the lace of old gold over the shoulders, and the red stone between."""
    p = Part()
    def half(f):
        q = Part(); s = shape((30, 50.6, 1), (37.4, 50.4, 1), (38.4, 53.4), (39.4, 56.6, 1), (35, 55.6), (31, 53)); q.lined(s, COAT, lambda u, v, x, y: 3 + f + (1 if v < .3 else 0))
        m = shape((30.6, 51.6), (28, 53.6), (25.4, 56), (24.2, 57.2, 1), (27.4, 58.8), (31, 60.4), (34.6, 60.7), (36.2, 59.2), (37.7, 56.2, 1), (34.8, 55.4), (32.4, 53.6))
        def t(u, v, x, y):
            a = int(x) + int(y); b = int(x) - int(y); low = (int(x), int(y) + 2) not in m
            return (0 if a % 2 else 1) if low else (3 if a % 4 == 0 and b % 4 == 0 else 0 if a % 4 == 2 and b % 4 == 2 else 2 if (x > 33 and y < 57) or f else 1 if a % 2 else 2)
        q.tone(m, LACE, t); q.paint(edge(m), LACE[5]); q.paint({(x, y) for x, y in edge(m) if (x, y - 1) not in m and 28 < x < 36}, LACE[4]); return q
    both(p, half)
    return p.put(typed(37, 52, RED, """..1..
.303.
31013
02120
31213
.303.
..3.."""))
def corset():
    p = Part(); m = shape((36.2, 56.6, 1), (42.8, 56.6, 1), (43.2, 60), (42.6, 64, 1), (36.4, 64, 1), (35.8, 60)); p.lined(m, BOOT, lambda u, v, x, y: 1 + step(abs(u - .45) * 2, .5, .8) + (1 if v < .2 else 0)); p.paint(stroke((39.5, 58), (39.5, 63)), BOOT[3])
    return p.put(typed(38, 60, GOLD, """242
101
202
353"""))
def cape():
    """The long one behind her: dark inside, its lit outer side folded over the golden trim on the left and right."""
    p = Part()
    def half(f):
        q = Part(); m = shape((27, 54, 1), (24.4, 58.4), (21.6, 62), (18.8, 66), (16.6, 70), (14.9, 74), (14, 78, 1), (15.6, 80), (18.4, 81, 1), (18.9, 78.6, 1), (23, 78.6), (27, 79.4), (40, 79.6, 1), (40, 54, 1))
        q.tone(m, COAT, lambda u, v, x, y: 4 if 71 < y < 76 and 19 < x < 24 else 5)
        o = shape((25, 58, 1), (21.6, 62), (18.8, 66), (16.6, 70), (14.9, 74), (14, 78, 1), (15.6, 80), (17.4, 80.4, 1), (17.6, 76), (18.8, 71), (21, 66, 1)); q.tone(o & m, COAT, lambda u, v, x, y: (2 if u < .5 else 3) + f + (1 if y > 77 or y < 66 else 0)); q.paint(edge(m), COAT[6])
        s = stroke((20.6, 66.6), (18.9, 70.6), (17.9, 75), (17.6, 79.6)); q.paint(near(s, 1, 0) & m, COAT[6]); q.paint(s & m, TRIM[1 + f]); q.paint({(x, y) for x, y in s & m if y % 5 == 1}, TRIM[0]); q.paint({(16, 75), (16, 76), (17, 73)}, COAT[1 + f]); return q
    return both(p, half)
def skirt(p, m, folds, hem):
    p.tone(m, IVORY, lambda u, v, x, y: step(abs(x - 39), 5.4, 9.4, 13) + (1 if v < .1 else 0)); s = set()
    for f in folds: s = stroke(*f); p.paint(s & m, IVORY[3]); p.paint(near(s, 1, 0) & m, IVORY[1]); p.paint(near(s, -1, 0) & m, IVORY[2])
    e = edge(m); p.paint(e, IVORY[6]); p.paint({(x, y) for x, y in e if y < hem and abs(x - 39) < 7}, IVORY[4]); return p
def dress():
    m = shape((36.8, 62, 1), (42.4, 62, 1), (44, 66), (46.4, 70), (50.4, 72.6), (54.6, 73.8), (55.2, 76), (52.8, 78), (47, 79.6), (39.5, 79.9), (32, 79.6), (26.2, 78), (23.8, 76), (24.4, 73.8), (28.6, 72.6), (32.6, 70), (35.2, 66))
    return skirt(Part(), m, [((35.6, 69), (34.4, 74), (34, 79)), ((43.6, 69), (44.6, 74), (45, 79)), ((29.6, 74.6), (28.6, 78)), ((49.6, 74.6), (50.4, 78))], 76)
def lap():
    """Her dress when she sits: over the knees and down the edge."""
    m = shape((36.8, 62, 1), (42.4, 62, 1), (44, 65.4), (47.4, 68.4), (52.4, 70.4), (54.6, 73), (54, 76), (51, 78.2), (46.6, 79), (43, 78.2), (39.5, 77.2), (36, 78.2), (32.4, 79), (28, 78.2), (25, 76), (24.4, 73), (26.6, 70.4), (31.6, 68.4), (35.2, 65.4))
    p = skirt(Part(), m, [((37.2, 67), (37.6, 72), (39, 76.6)), ((42, 67), (41.4, 72), (40, 76.6))], 74)
    for f in (0, 1): k = shape((29, 73.6), (32.6, 71.6), (36, 73.4), (35.4, 75), (32.4, 74), (29.6, 75.2)); p.paint(flip(k) if f else k, IVORY[0]); s = stroke((27.6, 76.4), (29.6, 74), (32.6, 72.8)); p.paint(flip(s) if f else s, IVORY[3])
    return p
def flaps():
    """The front of the coat over the dress, with golden edges and a curl of pale blue on it."""
    def half(f):
        q = Part(); m = shape((25.6, 57, 1), (36.8, 57, 1), (36.4, 61), (35.4, 65), (34, 68.6), (32.4, 71.8), (30.6, 74), (27.6, 74.3), (25, 73, 1), (25.2, 67))
        q.tone(m, COAT, lambda u, v, x, y: (5 if x < 27.4 and y < 68 else 4 if y < 62 or x < 28.4 - (y - 60) * .2 else 2 if u > .3 and y > 64 else 3) + f * (y < 70)); q.paint(edge(m), COAT[6])
        s = stroke((35.8, 60), (34.7, 64.6), (33.3, 68), (31.7, 71.2), (30, 72.7), (27.4, 73), (25.6, 72.2)); q.paint(near(s, 0, 1) & m, TRIM[4]); q.paint(near(s, -1, 0) & m, TRIM[2]); q.paint(s & m, TRIM[1]); q.paint({(x, y) for x, y in s if (x + y) % 4 == 0}, TRIM[0])
        c = {(28, 68), (29, 68), (30, 69), (30, 70), (29, 71), (28, 70), (27, 69)}; q.paint(c, COAT[1 + (f and 1)]); q.paint({(29, 68), (30, 69), (28, 70)}, COAT[0 + f]); return q
    return both(Part(), half)
def hand(p, pts, f): p.lined(shape(*pts), SKIN, lambda u, v, x, y: 1 + step(v, .6) + f, SKIN[5])
def arm(f):
    """A wide sleeve with a golden cuff, and the hand below."""
    p = Part(); hand(p, [(20.6, 67.4), (23.8, 67.8), (25, 69.6), (24.4, 71.6), (22, 72), (20, 70.6)], f)
    m = shape((26, 57.4, 1), (24, 59.6), (21.4, 63), (19.9, 65.8, 1), (22.4, 67.9), (25.8, 69.4, 1), (27.6, 66), (29.2, 61.6), (29.4, 58, 1)); p.lined(m, COAT, lambda u, v, x, y: (1 if u < .3 and .16 < v < .5 else 2 if u < .56 else 3 if u < .8 else 4) + f)
    s = stroke((20.8, 65.6), (23, 67.2), (25.6, 68.4)); p.paint(s & m, TRIM[1 + f]); p.paint({(21, 65), (23, 67)} & m, TRIM[0]); p.paint(near(s, 0, -1) & m - s, TRIM[2]); return p.flipped() if f else p
def arm_up(f):
    p = Part(); hand(p, [(16.4, 46.4), (15.6, 43.4), (16.8, 40.8), (19.4, 40.2), (21.6, 41.6), (22, 44.8), (20.4, 47)], f); p.paint({(18, 42), (18, 43)}, SKIN[3 + f])
    m = shape((27.4, 60.4, 1), (23.6, 58.2), (19.6, 54), (16.8, 49.8), (16, 46.8, 1), (19.4, 45.6), (23.4, 45.8, 1), (25.4, 49), (28, 52.6), (30.6, 55.6, 1)); p.lined(m, COAT, lambda u, v, x, y: (2 if x + y < 74 else 3 if x + y < 80 else 4) + f)
    s = stroke((16.8, 47.6), (19.8, 46.8), (23.2, 46.8)); p.paint(s & m, TRIM[1 + f]); p.paint(near(s, 0, 1) & m - s, TRIM[2]); p.paint({(18, 47), (21, 46)} & m, TRIM[0]); return p.flipped() if f else p
def leg(f):
    p = Part(); m = shape((31.4, 74, 1), (36.8, 74, 1), (36.4, 83, 1), (31.6, 83, 1)); p.lined(m, SKIN, lambda u, v, x, y: (3 if y < 81 else 1) + (u > .7) + f, SKIN[6])
    b = shape((30.6, 81.4, 1), (37, 81.4, 1), (37.2, 84.6), (37, 87.4), (35.4, 88), (31.8, 88), (30.2, 87), (30.2, 84.4)); p.lined(b, BOOT, lambda u, v, x, y: 3 if v < .24 else (1 if .2 < u < .6 else 2) + (v > .8) + f); p.paint({(32, 85), (33, 85)}, BOOT[0]); return p.flipped() if f else p
def shin(): m = {(x, y) for x in range(0, 6) for y in range(0, 14)}; return Part().tone(m, SKIN, lambda u, v, x, y: 1 + step(u, .55, .75) + (2 if y < 2 else 0)).paint({q for q in m if q[0] in (0, 5)}, SKIN[6])
def dangling(k):
    """A boot at the end of a hanging leg: 0 hanging straight, 1 swung to the front, with its sole to be seen, 2 swung back. Eight wide."""
    return typed(0, 0, BOOT, (""".555555.
53222335
52100235
52111235
51112235
52222335
53333345
.555555.""", """.555555.
53222235
53555535
55111155
51000115
51111125
54555545
51112225
.555555.""", """.555555.
54333345
54344345
54433445
.555555.""")[k])
def quill():
    """Held up in the right hand; the tip at (76, 25)."""
    p = Part(); p.paint(stroke((61.6, 47.6), (64, 43.4), (66, 40)), BOOT[4]); p.paint({(65, 41), (66, 40), (65, 40)}, GOLD[3])
    m = shape((65.4, 41, 1), (65.6, 36.6), (68, 32.4), (71.6, 28.4), (76.6, 24.6, 1), (77, 30), (75, 35), (71.4, 38.8)); p.lined(m, QUILL, lambda u, v, x, y: 0 if u < .42 else 1 if u < .7 else 2)
    p.paint(stroke((67, 39.6), (70.8, 34), (75, 28)) & m - edge(m), QUILL[3]); p.paint({(73, 36), (72, 37), (74, 34)} & m, QUILL[3]); return p

def ramps():
    """Colours for what the app draws: ribbons, eyes and mouth, sparks."""
    p = Part()
    for y, c in enumerate((RIBBON, ramp('241a24', '4a2f36', 'a5705f', 'c9525f', 'f0918f', 'fffefa'), ramp('fff8d8', 'fbd98a', 'f0b64f', 'e39a3c'))):
        for x, q in enumerate(c): p.p[x, y] = q
    return p
PARTS = dict(under=under(), back_hair=back_hair(), ring_l=ring(0), ring_r=ring(1), cape=cape(), leg_l=leg(0), leg_r=leg(1), dress=dress(), lap=lap(), flaps=flaps(), neck=neck(), corset=corset(), collar=collar(), arm_l=arm(0), arm_r=arm(1), up_l=arm_up(0), up_r=arm_up(1), quill=quill(),
             face=face(), blush=blush(), fringe=fringe(), crown=crown(), brim=brim(), beads=beads(), drop=drop(), shin=shin(), boot0=dangling(0), boot1=dangling(1), boot2=dangling(2), ramps=ramps())
DROPS = [6, 12, 18, 23, 29, 35, 40, 44, 50, 56, 62, 67, 72]

if __name__ == '__main__':
    write(PARTS, 'ayano_silver')
    if len(sys.argv) > 1:
        e = {(x, y): (36, 26, 36) if y < 40 else (74, 47, 54) for c in (32, 46) for x in (c - 1, c, c + 1) for y in range(37, 44)} | {(x, 47): (165, 112, 95) for x in (38, 39, 40)}
        for x0, y0 in [(x, int(lip(x + .5)) + 1) for x in DROPS] + [(9, 33), (14, 37)]:
            for (x, y), c in PARTS['drop'].p.items(): e[x0 - 1 + x, y0 + y] = c
        preview(sys.argv[1], [pose(PARTS, 'cape leg_l leg_r dress corset flaps neck collar arm_l arm_r back_hair under ring_l ring_r neck collar face blush fringe crown brim beads', e), pose(PARTS, 'cape lap corset flaps neck collar back_hair under ring_l ring_r neck collar face blush fringe crown brim beads up_l quill up_r', e, 'quill up_r')], 12)
