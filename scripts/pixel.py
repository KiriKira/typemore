#!/usr/bin/env python3
"""Draws the pixel version of the mascot after docs/art/concept-w3f-blonde.jpg: scripts/pixel.py [preview.png].
Writes res/drawable-nodpi/ayano.png, one frame after another; the app adds the eyes and the blush (ui/Mascot.kt).

Every part is an outline traced in the coordinates of the concept art. A pixel takes the colour that fills most of it, and
each part gets a line of its own around it, so that shapes stay clean at this size. Small things are set pixel by pixel."""
import os, sys
from PIL import Image, ImageDraw
CELL, X0 = 8.4, 12  # size of one pixel in the concept art, and its left edge there
W, H = 50, 74
C = dict(hat='4b4c7d', hatD='3a3a66', hatL='6d6ea6', gold='d2a04a', goldL='f3d68a', ivory='fffaf0', ivoryD='e9dccf', red='b3263c', hair='f2cf8f', hairD='d9a263', hairL='fde9bb',
         skin='ffeee0', skinD='f6cdb6', bow='8f8ac4', bowD='6a669f', bowL='b9b5e2', boot='45416f', bootL='6b67a0', tuft='f7e3bb', tuftD='d9b583', lineCool='2a2646', lineHair='8d5d36', lineSkin='c98b72', lineWhite='8b7d90', lineBow='3d3768')
def rgb(n): v = C.get(n, n); return tuple(int(v[i:i + 2], 16) for i in (0, 2, 4)) + (255,)
def curve(p, closed=True, n=8):
    out = []; k = len(p)
    for i in range(k if closed else k - 1):
        a, b, c, d = (p[(i + j) % k] if closed else p[min(max(i + j, 0), k - 1)] for j in (-1, 0, 1, 2))
        for s in range(n):
            t = s / n; out.append(tuple(.5 * (2 * b[q] + (c[q] - a[q]) * t + (2 * a[q] - 5 * b[q] + 4 * c[q] - d[q]) * t * t + (3 * b[q] - a[q] - 3 * c[q] + d[q]) * t ** 3) for q in (0, 1)))
    return out
class Frame:
    def __init__(self): self.i = Image.new('RGBA', (W, H))
    def part(self, line, shapes, dy=0):
        """[shapes]: (colour, points, round?) from back to front; the first one also bounds the others. [line]: colour around it."""
        S = 4; k = S / CELL; big = Image.new('RGBA', (W * S, H * S)); d = ImageDraw.Draw(big); mask = None
        for col, pts, soft in shapes:
            q = [((x - X0) * k, (y + dy) * k) for x, y in (curve(pts) if soft else pts)]
            if mask is None: mask = Image.new('L', big.size); ImageDraw.Draw(mask).polygon(q, fill=255); d.polygon(q, fill=rgb(col))
            else: top = Image.new('RGBA', big.size); ImageDraw.Draw(top).polygon(q, fill=rgb(col)); big.paste(top, (0, 0), Image.composite(top.getchannel('A'), Image.new('L', big.size), mask)); d = ImageDraw.Draw(big)
        b = big.load(); fill = {}
        for y in range(H):
            for x in range(W):
                n = {}
                for v in range(S):
                    for u in range(S): c = b[x * S + u, y * S + v]; n[c] = n.get(c, 0) + 1
                e = n.pop((0, 0, 0, 0), 0)
                if n and e <= S * S // 2: fill[x, y] = max(n, key=n.get)
        if line:
            for x, y in fill:
                for u, v in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
                    if (u, v) not in fill and 0 <= u < W and 0 <= v < H: self.i.putpixel((u, v), rgb(line))
        for p, c in fill.items(): self.i.putpixel(p, c)
        return self
    def dots(self, x, y, rows, pal, flip=False):
        for j, r in enumerate(rows):
            for k, c in enumerate(r[::-1] if flip else r):
                if c in pal and 0 <= x + k < W and 0 <= y + j < H: self.i.putpixel((x + k, y + j), rgb(pal[c]))
        return self
def mirror(p, c=222): return [(2 * c - x, y) for x, y in p]

MID = 222
BOW = '''
.KKK...KKK.
KVVVK.KVVVK
KVLLVKVLLVK
KVLVDDDVLVK
KVVVDLDVVVK
KVVDDVDDVVK
KDVK.K.KVDK
.KK.....KK.
'''.split()
TAILS = '''
..KVVKVVK..
..KVVKVVK..
.KVVDKDVVK.
.KVVDKDVVK.
KVVDK.KDVVK
KVDDK.KDDVK
.KKK...KKK.
'''.split()
GLYPH = '''
...R...
RRRRRRR
.R...R.
..R.R..
...R...
..R.R..
RR...RR
'''.split()
RING = '''
.GGGG.
G....g
G....G
g....G
.GGGG.
'''.split()
# Fringe: everything above the face that is not hair stays skin.
FRINGE = '''
YYYYYYYYYYYYYYYYYYYYYYYYYYYY
YYYYYYYYYYYYYYYYYYYYYYYYYYYY
YYYYYYYYYYYYYYYYYYYYYYYYYYYY
YYYYYYDYYYYYYDYYYYYYDYYYYYYY
YYYYYDDYYYYYYDYYYYYDDYYYYYYY
YYYYYDsDYYYYDDYYYYDsDYYYYYYY
YYYYDssDDYYYDsDYYDDssDYYYYYY
YYYDssssDYYDDsDYYDssssDYYYYY
YYYDsssssDDDsssDDDssssDYYYYY
YYDsssssssssssssssssssDYYYYY
YYDssssssssssssssssssssDYYYY
YYDssssssssssssssssssssDYYYY
YYDsssssssssssssssssssssDYYY
YYDsssssssssssssssssssssDYYY
YYDsssssssssssssssssssssDYYY
YYDsssssssssssssssssssssDYYY
YYYDsssssssssssssssssssDYYYY
YYYYDsssssssssssssssssDYYYYY
'''.split()
BRAID = '''
.KKKK.
KYLYDK
KDYYYK
.KYLYK
.KDYDK
.KYLYK
.KDYYK
.KYLDK
.KDYYK
..KGK.
..KYYK
..KYDK
...KK.
'''.split()
BPAL = dict(K='lineBow', V='bow', D='bowD', L='bowL')

def body(up):
    f = Frame()
    cloak = [(160, 425), (284, 425), (318, 480), (336, 530), (348, 566), (300, 572), (222, 566), (144, 572), (96, 566), (108, 530), (126, 480)]
    if up: cloak = [(160, 425), (284, 425), (326, 466), (356, 506), (384, 540), (330, 560), (222, 556), (114, 560), (60, 540), (88, 506), (118, 466)]
    x, y = cloak[4]; trim = [(x - 52, y + 14), (x + 20, y + 10), (x - 6, y - 10), (x - 56, y - 1)]
    f.part('lineCool', [('hatD', cloak, True), ('gold', trim, False), ('gold', mirror(trim), False)])
    for m in (False, True):
        g = (lambda p: mirror(p)) if m else (lambda p: p)
        t = 14 if up else 0; q = 7 if up else 0
        f.part('lineSkin', [('skin', g([(188 + q, 555), (208 + q, 555), (208 + q, 600 - t), (188 + q, 600 - t)]), False), ('skinD', g([(180 + q, 555), (218 + q, 555), (218 + q, 580), (180 + q, 580)]), False)])
        f.part('lineCool', [('boot', g([(184 + q, 592 - t), (211 + q, 592 - t), (211 + q, 613 - t), (175 + q, 613 - t), (175 + q, 604 - t), (184 + q, 600 - t)]), False), ('bootL', g([(184 + q, 592 - t), (193 + q, 592 - t), (193 + q, 604 - t), (184 + q, 604 - t)]), False)])
    dress = [(186, 450), (258, 450), (266, 492), (296, 530), (308, 552), (136, 552), (148, 530), (178, 492)]
    f.part('lineWhite', [('ivory', [(134, 545), (310, 545), (318, 570), (126, 570)], False)] + [('ivoryD', [(134 + n * 25.2, 545), (142.4 + n * 25.2, 545), (142.4 + n * 25.2, 572), (134 + n * 25.2, 572)], False) for n in range(8)])
    f.part('lineWhite', [('ivory', dress, False), ('ivoryD', [(192, 505), (199, 505), (184, 552), (172, 552)], False), ('ivoryD', [(252, 505), (245, 505), (260, 552), (272, 552)], False), ('ivoryD', [(176, 484), (268, 484), (270, 493), (174, 493)], False)])
    for m in (False, True):
        g = (lambda p: mirror(p)) if m else (lambda p: p)
        if up:
            f.part('lineSkin', [('skin', g([(70, 420), (90, 414), (100, 432), (80, 442)]), True)])
            f.part('lineWhite', [('ivory', g([(82, 440), (100, 430), (136, 446), (152, 474), (128, 486), (98, 470)]), True), ('ivoryD', g([(98, 462), (150, 474), (126, 490), (98, 474)]), False)])
        else:
            f.part('lineSkin', [('skin', g([(118, 522), (134, 522), (134, 542), (116, 542)]), True)])
            f.part('lineWhite', [('ivory', g([(136, 458), (158, 468), (160, 498), (144, 526), (120, 526), (110, 500)]), True), ('ivoryD', g([(142, 480), (164, 480), (150, 530), (134, 530)]), False)])
    f.part('lineCool', [('hat', [(172, 412), (272, 412), (308, 440), (326, 480), (276, 488), (222, 470), (168, 488), (118, 480), (136, 440)], True), ('gold', [(106, 474), (168, 480), (222, 461), (276, 480), (338, 474), (334, 500), (222, 500), (110, 500)], False), ('hatL', [(146, 448), (158, 440), (152, 464), (140, 466)], False), ('hatL', [(286, 440), (296, 446), (302, 464), (290, 462)], False)])
    f.dots(22, 50, RING, dict(G='gold', g='goldL')); f.dots(22, 55, ['.G..G.', '.g..g.', '.G..G.', '.g..g.', 'GG..GG'], dict(G='gold', g='goldL')); return f

def head(sway):
    """[sway]: 0 and 1 hanging, 2 blown up by a fall."""
    k = sway % 2
    f = Frame(); fp = dict(Y='hair', D='hairD', s='skin')
    side = [(250, 228), (314, 250), (338, 290), (349, 335), (351, 372), (368, 402), (346, 408), (340, 432), (318, 414), (300, 430), (286, 412), (222, 408)]
    f.part('lineHair', [('hair', mirror(side)[::-1] + side, False), ('hairD', [(146, 300), (298, 300), (298, 440), (146, 440)], False), ('hairD', [(128, 390), (146, 380), (146, 440), (116, 440)], False), ('hairD', mirror([(128, 390), (146, 380), (146, 440), (116, 440)]), False)])
    f.part('lineSkin', [('skin', [(126, 290), (124, 350), (134, 384), (164, 408), (222, 414), (280, 408), (310, 384), (320, 350), (318, 290), (222, 270)], False)])
    f.dots(11, 30, FRINGE, fp)
    # light on the hair
    f.dots(14, 32, ['..LLLL..LLLLL..LLLL..', '.LLL.......L......LLL'], dict(L='hairL'))
    f.dots(35, 45, BRAID, dict(K='lineHair', Y='hair', D='hairD', L='hairL', G='gold'))
    f.part('lineCool', [('hat', [(188, 16), (200, 34), (228, 84), (262, 148), (296, 204), (322, 250), (274, 236), (222, 230), (168, 236), (118, 252), (140, 172), (158, 94), (174, 34)], False),
        ('hatL', [(184, 60), (200, 66), (204, 100), (184, 112), (176, 92)], False), ('hatL', [(176, 128), (196, 124), (180, 150), (160, 158)], False), ('hatD', [(214, 70), (250, 130), (330, 260), (300, 240), (250, 170), (222, 116)], False), ('hatD', [(158, 104), (200, 118), (196, 124), (154, 116)], False), ('hatD', [(146, 160), (180, 166), (176, 172), (142, 172)], False)])
    f.part('gold', [('ivory', [(214, 122), (250, 162), (290, 204), (318, 238), (326, 268), (276, 250), (222, 243), (168, 250), (112, 270), (120, 240), (148, 204), (180, 162)], False), ('ivoryD', [(110, 262), (168, 241), (222, 234), (276, 241), (328, 260), (328, 280), (222, 250), (110, 280)], False)])
    f.part('lineCool', [('gold', [(188, 12), (203, 38), (198, 56), (188, 46), (178, 58), (172, 38)], False), ('goldL', [(186, 14), (190, 14), (188, 46), (180, 46)], False)])
    s = 6 * k
    f.part('lineHair', [('gold', [(184, 12), (190, 20), (160, 62), (146, 78), (136, 70), (150, 46)], False), ('goldL', [(172, 26), (178, 30), (152, 62), (146, 56)], False)])
    f.part('lineHair', [('tuft', [(140, 72), (152, 82), (138 - s, 118), (120 - s, 142), (112 - s, 164), (98 - s, 150), (90 - s, 162), (82 - s, 142), (66 - s, 140), (88 - s, 110), (118, 84)], False), ('tuftD', [(140, 86), (150, 84), (118 - s, 140), (110 - s, 166), (102 - s, 150)], False), ('tuftD', [(100 - s, 112), (106 - s, 116), (86 - s, 146), (78 - s, 146)], False)])
    f.dots(21, 18, GLYPH, dict(R='red'))
    # the bows are pinned to the corners of the brim
    for m in (False, True):
        for n, row in enumerate(TAILS): out = [0, n // 3, (n + 1) // 2][sway]; f.dots(5 - out if m else 34 + out, 32 + n, [row], BPAL, m)
        f.dots(5 if m else 34, 25, BOW, BPAL, m)
    return f
def face(i, dx=0, dy=0, mood=''):
    """What the app draws, for the preview: the plain oval eyes of the icon, and no mouth."""
    def d(x, y, w, h, c):
        for v in range(h):
            for u in range(w): i.putpixel((x + u, y + v), rgb(c))
    t = max(-1, min(1, dx)); k = '2a2230'
    for x in (18, 29):
        if mood == 'glad': d(x + t, 41, 2, 1, k); d(x + t - 1, 42, 1, 1, k); d(x + t + 2, 42, 1, 1, k)
        elif mood == 'shut': d(x + t - 1, 43, 4, 1, k)
        else: d(x + dx, 40 + dy, 2, 5, k)
    d(15 + t, 46, 3, 1, 'ffc0b2'); d(31 + t, 46, 3, 1, 'ffc0b2')
FRAMES = [body(False), body(True), head(0), head(1), head(2)]
if __name__ == '__main__':
    # Below every frame its shape, one pixel larger: a light rim for dark keyboards.
    def rim(f):
        o = Image.new('RGBA', (W, H)); a = f.getchannel('A').load()
        for y in range(H):
            for x in range(W):
                if any(a[u, v] for u, v in ((x, y), (x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)) if 0 <= u < W and 0 <= v < H): o.putpixel((x, y), (255, 255, 255, 255))
        return o
    out = Image.new('RGBA', (W * len(FRAMES), H * 2))
    for i, f in enumerate(FRAMES): out.paste(f.i, (i * W, 0)); out.paste(rim(f.i), (i * W, H))
    p = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/res/drawable-nodpi'); os.makedirs(p, exist_ok=True); out.save(p + '/ayano.png', optimize=True)
    if len(sys.argv) > 1:
        S = 9; sheet = Image.new('RGBA', (W * S * 4, H * S))
        for n, (d, h, dx, dy, mood, bg) in enumerate(((0, 2, 0, 0, '', 'deecf5'), (0, 3, 2, 1, '', 'deecf5'), (1, 4, 0, 0, 'glad', 'deecf5'), (0, 2, -2, -1, '', '1d2024'))):
            i = Image.new('RGBA', (W, H), rgb(bg))
            for k in (d, h): i.alpha_composite(FRAMES[k].i)
            face(i, dx, dy, mood); sheet.paste(i.resize((W * S, H * S), 0), (n * W * S, 0))
        sheet.save(sys.argv[1])
