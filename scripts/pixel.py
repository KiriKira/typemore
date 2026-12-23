#!/usr/bin/env python3
"""The pixel mascot, drawn by hand after her sprite sheet (docs/art/pixel-w3f-blonde.jpg): scripts/pixel.py [preview.png].
Needs Pillow. Writes res/drawable-nodpi/ayano.png: the frames of FRAMES side by side, and below them their shapes, one pixel
larger, for a rim on dark keyboards. The open eyes of the frontal frames are left out; the app draws them (ui/Mascot.kt).

A part is a list of rows, one letter per pixel ('.' is nothing). half(): the left half up to and including the middle column,
right-aligned; the other half mirrors it. at(): (row, column, pixels), columns counted from the left end of the standing figure."""
import os, sys
from PIL import Image
OX, W, H = 7, 57, 58     # room at the sides for whatever flies; the middle column is 21 of the figure, 28 of the picture
C = dict(K='2b2747', B='4d568f', D='383c6c', L='707bb5', W='fdf8ea', w='dccfc6', G='d2a04a', R='ab2a40', Y='f4cf84', y='d6a05b', h='fdeab6', O='7d5133', o='b98148',
         S='ffeedd', s='f0c0a4', P='f8b3a2', E='2a2230', e='3b3341', M='a88472', m='c9575c', V='a287cb', v='7b60a8', U='c4aee0', Q='3f2d5e', T='51403f', t='77605c', N='2a1f26', I='c3cde0', i='6d7791')
def rgb(c): v = C[c]; return tuple(int(v[i:i + 2], 16) for i in (0, 2, 4)) + (255,)

HAT = (0, '''
KKK
KLBB
KLBBB
KLBBBB
KLBBBB
KLBBBBB
KLBBBBBB
KLBBBBBBW
KLBBBBWWW
KLBBBBWWWR
KLBBWWRRRR
KLBBWWWWRWW
KLBWWWWWWRW
KLBWWWWWWWWR
KLBWWWWWWWRRW
KBWWWWWWWRWWW
KWWwwwKKKKKKKK
KKKKKKyyyyyyyy''')
HAIR = (17, '''
OYYYYYyyyyyyyy
OYYYYYhhhYYYhh
OYYYYYYhhhYhhh
OYYYYYYoooYYYY
OYYYYYooSSoYYY
OYYYYoSSSSSoYY
OYYYYoSSSSSSSoY
OYYYYoSSSSSSSSo
OYYhYoSSSSSSSSS
OYYhYoSSSSSSSSS
OYYhYoSSSSSSSSS
OYYYYoSSSSSSSSS
OYYYYoPPPSSSSSS
OYYYYYoPPSSSSSS
OYYyYYYoSSSSSSS
OyYYOyYyooossss
.OyO.OyO.......
..O...O........''')
BODY = (32, '''
KBBBBBKs
KBBBBBKss
KLBBBBBGGG
KLBBBBBBGKG
KBBBBBBBGKw
KGGBBBBBBGKw
KWWGGGBBGKGw
KWWKKKGGGKww
KWWWKBBBGKWWW
KwWWKBBBGKWWW
KwWwKBBBGKWWW
KKwwwKBBBGKWWW
KBKSSKBBBBGKWW
KBBKSsKBBBBGKWW
KBGBKKKGBBBGKWW
KBGDDDKwGGGGKWW
KBBGDDDKWwKKKwWW
KBBGDDDKWWwWWwWW
KBGDDDDKWwWWWwWW
KBGKDDDKwwWWwwWW
KGKKKKKKKKKKKKKK
KK......OSSsO..
NtTTN..
NtTTN..
NTTTN..
NNNNN..''')
BRAID = [(24, 8, 'oYhYo'), (25, 8, 'oYYoo'), (26, 8, 'ooYYo'), (27, 8, 'oYhYo'), (28, 8, 'oYYoo'), (29, 8, 'ooYYo'), (30, 8, 'oYhYo'), (31, 8, 'OYYoO'), (32, 8, 'OoYYO'), (33, 8, 'OYhYO'), (34, 8, 'OyyyO'), (35, 8, 'OGGGO'), (36, 8, 'OYhYO'), (37, 8, 'OyYyO'), (38, 9, 'OOO')]
BOW = [(14, 3, 'QQQ...QQQ'), (15, 3, 'QUVQ.QVUQ'), (16, 3, 'QUVVQVVUQ'), (17, 3, 'QVVvUvVVQ'), (18, 3, 'QVvQvQvVQ'), (19, 3, 'QVVQQQVVQ'), (20, 3, 'QQQ...QQQ')]
TAIL = [(20, 6, 'QVvQ'), (21, 6, 'QVvQ'), (22, 5, 'QVvQ'), (23, 5, 'QVvQ'), (24, 4, 'QVvQ'), (25, 4, 'QVvQ'), (26, 3, 'QVvQ'), (27, 3, 'QVvQ'), (28, 2, 'QUVvQ'), (29, 2, 'QUVvQ'), (30, 1, 'QUVvQ'), (31, 1, 'QUVvQ')] + \
       [(r, 0, 'QUVVvQ') for r in range(32, 38)] + [(38, 0, 'QUQQvQ'), (39, 0, 'QQ..QQ')]
FLYING = [(19, 5, 'QVVQ'), (20, 3, 'QVVvQ'), (21, 1, 'QVVvQQ'), (22, -1, 'QUVvQQ'), (23, -3, 'QUVvQQ'), (24, -5, 'QUVVQQ'), (25, -6, 'QUVVvQ'), (26, -7, 'QUVVvQ'), (27, -7, 'QUVvQ'), (28, -7, 'QVQvQ'), (29, -7, 'QQ.QQ')]

HAT_BACK = (0, '''
KKK
KLLB
KLLBB
KLLBDD
KLBBBD
KLBBBBB
KLBBBBOG
KLBBBBBOG
KLBBBBOYY
KLBBBBOYhh
KLBBBBOYYh
KLBBBBBOYyY
KLBBBBBOyYy
KLBBBBBBBOOO
KLBBBBBBBBBBB
KWBBBBBBBBBBB
KWWWDDDDDDDDDD
KwWWWWWWDDDDDD
KKwwwwWWWWWWWW
.KKKKKwwwwwwww
......KKKKKKKK''')
HAIR_BACK = (17, '''
OYYYYYYYYYYYYY
OYYYYYYYYYYYYY
OYYYYYYYYYYYYY
Oyyyyyyyyyyyyy
OYYYYYYYyyyyyy
OYYhhYYYhhYYhh
OYYhhhYYhhhYYhh
OYYYhYYYYhYYYYh
OYYYoYYYYYoYYYY
OYYYoYYYYYoYYYY
OYYYoYYYYYoYYYY
OYYYoYYYYYoYYYY
OYyYoYYyYYoYYyY
OYyYoYYyYYoYYyY
OyYyoyYyYyoyYyY
OyyOoyyOyyoOyyo
.OO..OO.OO..OO.''')
BODY_BACK = (32, '''
KBBBBBBBB
KLBBBBBBBB
KLBBBBBBBB
KGBBBBBBBBB
KKGGBBBBBBB
KWWKKGGGBBBB
KWWKBKKKGGGG
KWWKBBBBKKKK
KWWKBBBBBBBBB
KwWKBBBDBBBBB
KwwKBBBDBBBBB
KSSKBBBDBBBBB
KSKBBBDDBBBBB
.KKBBBDDBBBBB
.KBBBBDDBBBBD
KBBBBDDBBBBBD
KBBBBBDDBBBBBD
KBBBBBDDBBBBBDD
KGGBBBBBBBBBBBB
KKKGGGGBBBBBBBB
...KKKKGGGGGGGG
.......KKKKKKKK
NtTTN..
NtTTN..
NTTTN..
NNNNN..''')

SIDE_HAT = [(0, 26, 'KKKKK'), (1, 24, 'KKLBBBBKK'), (2, 22, 'KKLLBBBBBBBK'), (3, 20, 'KKLLBBBBBBBBBBK'), (4, 19, 'KLLBBBBBBBBDDBBBK'), (5, 18, 'KLBBBBBBBBDDDDKKK'), (6, 17, 'KWBBBBBBBBBDDDK'), (7, 16, 'KWWBBBBBBBBDDDDK'), (8, 15, 'KWWWBBBBBBBBDDDDK'),
            (9, 14, 'KWWRWWBBBBBBBDDDDK'), (10, 13, 'KWRRRRRWBBBBBBDDDDK'), (11, 13, 'KWWRWRWWBBBBBBDDDDK'), (12, 12, 'KWWWWRWWWWBBBBBDDDDK'), (13, 12, 'KWWWRWRWWWWBBBBDDDDK'), (14, 11, 'KWWWRWWWRWWWWBBBDDDDK'), (15, 11, 'KWWWWWWWWWWWWWWBBDDDK'), (16, 11, 'KwwwwwwwwwwwWWWWWWDDK'), (17, 11, 'KKKKKKKKKKKKwwwwwwwwK'),
            (5, 34, 'OGO'), (6, 34, 'OGGO'), (7, 34, 'OYGYO'), (8, 34, 'OYhYYO'), (9, 34, 'OYhYYYO'), (10, 35, 'OYhYyYO'), (11, 35, 'OYYhYyO'), (12, 36, 'OyYyYO'), (13, 37, 'OOyOO'), (14, 39, 'O')]
_b = 'YYYYYYYYYYYY'
SIDE_HEAD = [(17, 10, 'OyyyyyyyyyyyyyyyyyyyyO'), (18, 9, 'OYYYhhYYYYYYYYYYYYYYYYO'), (19, 8, 'OYYhhhYYYYYYYYYYYYYYYYYO'), (20, 8, 'OYYhYYYYYYYYYYYYYYYYYYYO'), (21, 8, 'OYYYYYYYoYYYYYYYYYYYYYYO'), (22, 8, 'OYYYYoYoSoYYYYYYYYYYYYYO'), (23, 8, 'OYYYoSSoSSo' + _b + 'O'), (24, 9, 'OOoSSSSSSo' + _b + 'O'),
             (25, 11, 'OSSEESSo' + _b + 'O'), (26, 11, 'OSSEESSo' + _b + 'O'), (27, 11, 'OSSeeSSo' + _b + 'O'), (28, 11, 'OSSeeSSo' + _b + 'O'), (29, 10, 'OSSSeeSSoYYyYYYoYYyYYO'), (30, 10, 'OSSSPPPSoYYyYYYoYYyYYO'), (31, 11, 'OSSSPPSoYYyYYYoYYyYyO'), (32, 11, 'OMSSSSSoyYyyYyoyYyyO'), (33, 12, 'OSSSSsOoyyoyyoOyyoO'), (34, 13, 'OOOssKOOOoOOo.OOO')]
SIDE_BODY = [(33, 17, 'KKKKKKKKKKK'), (34, 16, 'KBGBBBBBBBBBBK'), (35, 15, 'KLBGBBBBBBBBBBBK'), (36, 14, 'KLBBGBBBBBBBBBBBBK'), (37, 14, 'KGGGGBBBBBBBBBBGGK'), (38, 13, 'KWWKKKGGGGGGGGGGKBK'), (39, 12, 'KWWWWwKKKKKKKKKKBBBK'), (40, 10, 'KWWWWwKWWGBBKWWWWKBBBBK'), (41, 9, 'KSWWWWKWWWGBBKWWWWKGBBBBK'), (42, 8, 'KSSwwKKWWWWGBBKwWWwKGBBBBBK'), (43, 9, 'KKK'),
             (43, 13, 'KWWWWWGBBKwwwwKKGBBBBBK'), (44, 13, 'KWWWWWGBBKSSSKDKGBBBBBBK'), (45, 12, 'KWwWWWWGBBBKKKDDKGBBBBBBBK'), (46, 12, 'KWwWWWWGBBBBKDDDDKGBBBBBBBK'), (47, 12, 'KWwWWWWWGBBBGKDDDDKGBBBBBBK'), (48, 11, 'KWWwWWWWWWGGGGwKDDDDKGBBBBBBK'), (49, 11, 'KWwWWWWWwWWWWWWKDDDDDKGBBBBBK'), (50, 11, 'KwwWWWWwwWWWWWwKDDDDDDKGBBBK'),
             (51, 11, 'KKKKKKKKKKKKKKKKKKKKKKKKGGK'), (52, 34, 'KKK')]
SIDE_BOW = [(15, 19, 'QQQ.......QQQ'), (16, 19, 'QUVQQ...QQVUQ'), (17, 19, 'QUVVVQQQVVVUQ'), (18, 19, 'QVVVvQUQvVVVQ'), (19, 19, 'QVVvvQVQvvVVQ'), (20, 19, 'QVVvQQvQQvVVQ'), (21, 19, 'QVQQQQQQQQQVQ'), (22, 19, 'QQ.........QQ')]
SIDE_TAILS = [(r, 23, 'QVvQ') for r in (22, 23, 24, 25)] + [(r, 22, 'QVvQ') for r in (26, 27, 28)] + [(r, 21, 'QUVvQ') for r in (29, 30, 31)] + [(r, 20, 'QUVVvQ') for r in (32, 33, 34, 35)] + [(36, 19, 'QUVVvQ'), (37, 19, 'QUVVvQ'), (38, 19, 'QUVVvQ'), (39, 19, 'QUQQvQ'), (40, 19, 'QQ..QQ')] + \
             [(22, 25, 'QVvQ'), (23, 26, 'QVvQ'), (24, 26, 'QVvQ'), (25, 27, 'QVvQ'), (26, 27, 'QVvQ'), (27, 28, 'QVvQ'), (28, 28, 'QVvQ'), (29, 29, 'QVvQ'), (30, 29, 'QVVvQ'), (31, 30, 'QVVvQ'), (32, 31, 'QUVvQ'), (33, 31, 'QUVvQ'), (34, 32, 'QUVVvQ'), (35, 32, 'QUVVvQ'), (36, 33, 'QUVVvQ'), (37, 33, 'QUVVvQ'), (38, 33, 'QUVVvQ'), (39, 33, 'QUQQvQ'), (40, 33, 'QQ..QQ')]
PEN = [(29, 0, 'NN'), (30, 0, 'NIN'), (31, 0, 'NIIN'), (32, 1, 'NIiIN'), (33, 2, 'NIIN'), (34, 3, 'NNNN'), (35, 4, 'NtTN'), (36, 5, 'NtTN'), (37, 5, 'NtTN'), (38, 6, 'NtTN'), (39, 7, 'NtTN'), (40, 7, 'NtTN'), (43, 10, 'NtTN'), (44, 11, 'NtTN'), (45, 12, 'NTN'), (46, 13, 'NN')]
STEP = [(52, 15, 'OSSsO'), (53, 14, 'OSSsO'), (54, 13, 'NtTTTN'), (55, 12, 'NtTTTTN'), (56, 11, 'NtTTTTTN'), (57, 11, 'NNNNNNNN'), (52, 22, 'OSSsO'), (53, 23, 'OSSsO'), (54, 24, 'NTTTTN'), (55, 24, 'NtTTTTN'), (56, 25, 'NtTTTN'), (57, 26, 'NNNNN')]
STAND = [(52, 20, 'OsssO'), (53, 20, 'OsssO'), (54, 20, 'NTTTN'), (55, 19, 'NTTTTN'), (56, 18, 'NTTTTTN'), (57, 18, 'NNNNNNN'), (52, 17, 'OSSsO'), (53, 17, 'OSSsO'), (54, 16, 'NtTTTN'), (55, 15, 'NtTTTTN'), (56, 14, 'NtTTTTTN'), (57, 14, 'NNNNNNNN')]

BODY_JUMP = (32, '''
KBBBBBKs
KBBBBBKss
KLBBBBBGGG
KLBBBBBBGKG
KGGBBBBBGKw
KKKKGGGBBGKGw
KBBDDKKKGGGKwww
KBBDDDDDKwwwwWWW
KBBGDDDDDKwWWWWWW
KBBGDDDDDDKwWWWWWW
KBBGDDDDDDDKwWWwWWW
KBGDDDDDDDKwWWWwWWW
KBBGDDDDDDDKWWWWwWWW
KBGDDDDDDDKwWWWwWWWW
KBGKDDDDDDKwWWwWWWWW
KGK.KKDDDKwWWWwWWWWW
.K....KKKKwwWWwwWWWW
KKKKKKKKKKK
OSSSO...
NtTTN...
NtTTTN..
NtTTN..
NNNN...''')
ARM_UP = [(26, 3, 'OOO'), (27, 2, 'OSSSO'), (28, 2, 'OSSSO'), (29, 2, 'OSSsO'), (30, 3, 'OWWWO'), (31, 3, 'OWWWWO'), (32, 4, 'OWWWWWO'), (33, 5, 'OwWWWWWO'), (34, 6, 'OwwWWWWO'), (35, 8, 'OwwwWWO'), (36, 10, 'OOwwO'), (37, 12, 'OOO')]
TASSEL = [(1, 23, 'OOO'), (2, 24, 'OGGO'), (3, 26, 'OGYOO'), (4, 27, 'OYhYYO'), (5, 28, 'OYhYYO'), (6, 29, 'OYYyO'), (7, 30, 'OyOO'), (8, 31, 'O')]
ARM_CAST = [(27, 38, 'OOO'), (28, 37, 'OSSSO'), (29, 37, 'OSSsO'), (30, 36, 'OWWWO'), (31, 35, 'OWWWWO'), (32, 33, 'OWWWWWwO'), (33, 32, 'OWWWWWwO'), (34, 31, 'OWWWWwwO'), (35, 30, 'OWWWwwO'), (36, 30, 'OwwwwO'), (37, 30, 'OOOOO')]
PEN_CAST = [(14, 48, 'NN'), (15, 47, 'NIN'), (16, 46, 'NIIN'), (17, 45, 'NIiIN'), (18, 45, 'NIIN'), (19, 44, 'NNNN'), (20, 43, 'NtTN'), (21, 43, 'NtTN'), (22, 42, 'NtTN'), (23, 41, 'NtTN'), (24, 41, 'NtTN'), (25, 40, 'NtTN'), (26, 39, 'NtTN'), (30, 37, 'NtTN'), (31, 37, 'NtTN'), (32, 36, 'NTN'), (33, 36, 'NN')]
GLAD = [(25, 16, 'EE'), (26, 15, 'E..E'), (25, 25, 'EE'), (26, 24, 'E..E'), (29, 19, 'MMMMM'), (30, 19, 'MmmmM'), (31, 20, 'MMM')]
AWAKE = [(24, 16, 'EE'), (25, 16, 'EE'), (26, 16, 'ee'), (27, 16, 'ee'), (28, 16, 'ee'), (24, 25, 'EE'), (25, 25, 'EE'), (26, 25, 'ee'), (27, 25, 'ee'), (28, 25, 'ee'), (29, 20, 'MMM'), (30, 20, 'MmM')]
MOUTH = [(30, 20, 'MMM')]

def half(part): r0, rows = part; rows = rows.strip('\n').split('\n'); return [(r0 + n, 22 - len(r), r + r[-2::-1]) for n, r in enumerate(rows)]
def mirrored(rows): return [(r, 43 - c - len(p), p[::-1]) for r, c, p in rows]
def swayed(rows, k, start=27): return [(r, c - k if r >= start else c, p) for r, c, p in rows]
class Frame:
    def __init__(self): self.i = Image.new('RGBA', (W, H))
    def at(self, rows, dy=0, dx=0):
        for r, c, p in rows:
            for n, q in enumerate(p):
                x, y = c + n + dx + OX, r + dy
                if q != '.' and 0 <= x < W and 0 <= y < H: self.i.putpixel((x, y), rgb(q))
        return self
    def flip(self): f = Frame(); f.i = self.i.transpose(Image.FLIP_LEFT_RIGHT); return f
def both(f, rows, dy=0): return f.at(rows, dy).at(mirrored(rows), dy)
def front(dy, sway):
    f = Frame().at(half(BODY)).at(half(HAIR), dy).at(half(HAT), dy).at(MOUTH, dy); both(f, swayed(TAIL, sway), dy); both(f, BOW, dy); return f.at(BRAID, dy)
def back(): f = both(Frame().at(half(BODY_BACK)), BOW); f.at(half(HAIR_BACK)); both(f, TAIL); return f.at(half(HAT_BACK))
def side(legs, dy=0): return Frame().at(legs).at(SIDE_BODY, dy).at(PEN, dy).at([r for r in SIDE_BODY if r[0] in (41, 42)][:2], dy).at(SIDE_HEAD, dy).at(SIDE_HAT, dy).at(SIDE_TAILS, dy).at(SIDE_BOW, dy)
def jump(): f = Frame().at(TASSEL).at(half(BODY_JUMP)).at(half(HAIR)).at(half(HAT)).at(GLAD); both(f, FLYING); both(f, BOW); f.at(BRAID); return both(f, ARM_UP)
def cast():
    empty = [(r, c, ''.join('D' if n > 28 and q in 'WwSs' else q for n, q in enumerate(p, c))) for r, c, p in half(BODY)]
    f = Frame().at(empty).at(mirrored(TAIL)).at(half(HAIR)).at(half(HAT)).at(AWAKE).at(FLYING); both(f, BOW); return f.at(BRAID).at(PEN_CAST).at(ARM_CAST)
FRAMES = dict(front=front(0, 0), breath=front(1, 1), squash=front(2, 1), back=back(), left=side(STAND), left2=side(STEP), right=side(STAND).flip(), right2=side(STEP).flip(), jump=jump(), cast=cast())

if __name__ == '__main__':
    def rim(f):
        o = Image.new('RGBA', (W, H)); a = f.getchannel('A').load()
        for y in range(H):
            for x in range(W):
                if any(a[u, v] for u, v in ((x, y), (x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)) if 0 <= u < W and 0 <= v < H): o.putpixel((x, y), (255, 255, 255, 255))
        return o
    out = Image.new('RGBA', (W * len(FRAMES), H * 2))
    for n, f in enumerate(FRAMES.values()): out.paste(f.i, (n * W, 0)); out.paste(rim(f.i), (n * W, H))
    p = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/res/drawable-nodpi'); os.makedirs(p, exist_ok=True); out.save(p + '/ayano.png', optimize=True)
    if len(sys.argv) > 1:
        S = 7; sheet = Image.new('RGBA', (W * S * 5, H * S * 2), rgb('W')); sheet.paste((222, 236, 245, 255), (0, 0) + sheet.size)
        for n, (k, f) in enumerate(FRAMES.items()):
            i = f.i.copy()
            if k in ('front', 'breath', 'squash'): g = Frame(); g.i = i; g.at([r for r in AWAKE if r[2] != 'MMM' and r[2] != 'MmM'], dict(front=0, breath=1, squash=2)[k])
            i = i.resize((W * S, H * S), 0); sheet.paste(i, (n % 5 * W * S, n // 5 * H * S), i)
        sheet.save(sys.argv[1])
