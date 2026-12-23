#!/usr/bin/env python3
"""The pixel mascot, drawn by hand after her sprite sheet (docs/art/pixel-w3f-blonde.jpg): scripts/pixel.py [preview.png].
Needs Pillow. Writes res/drawable-nodpi/ayano.png: the frames of FRAMES side by side, and below them their shapes, one pixel
larger, for a rim on dark keyboards. The open eyes of the frontal frames are left out; the app draws them (ui/Mascot.kt).

A part is a list of rows, one character per pixel ('.' is nothing). Digits are tones of the part's own material, 1 the
lightest and 6 its outline; letters are colours that everything shares. The light comes from the upper left."""
import os, sys
from PIL import Image
OX, W, H = 8, 63, 64     # room at the sides for whatever flies; the middle column is 23 of the figure, 31 of the picture
BLUE = ('8b99ce', '6e7cb5', '5967a1', '49558b', '383f70', '26284d')
HAIR = ('fff3c8', 'fde29c', 'f4cc79', 'e0ab5f', 'b98045', '7c4f30')
LILAC = ('ddccf1', 'c0a7e1', 'a486cd', '8667af', '66498c', '3c2b5c')
C = dict(a='fffdf6', b='f3e9de', c='dfd0c6', d='b8a5a2', n='7a5a50',                    # linen, and the line around it
         g='f8dd92', G='d9a84f', y='9c6c30', j='ffeab0', k='f1c871', l='cd9850', o='7c4f30',   # gold; the tassel
         p='fff5ea', q='ffe8d7', s='fad0b9', t='e2a58c', u='f9b5a6', M='a0786a', m='cf5a64', v='f29a98',   # skin, cheeks, mouth
         R='b72f46', E='2a2230', e='40384a', i='f1f4fb', I='c0c9da', J='8691aa',              # the sign, eyes, the nib
         B='54433f', C='76625a', D='3d2f31', N='251b21')                                     # boots, the pen, and their line

HAT = (0, '''
666
62336
6123346
6223346
612333346
612333346
61223333446
62233633446
612236b633446
6236baaab6456
6126baaRaab6456
626bRRRRRRRb656
626baaRaaaRaab656
65baaaaRaRaaaab56
65baaaaaaRaaaaaab56
6caaaaaRRaRRaaaaac6
6cbaaaaRaaaaaRaaaabc6
6dcbbaaaaaaaaaaaaabbcd6
6dccc6666666666666cccd6
66666.............66666''')
HEAD = (19, '''
6544444444444444444444456
6433222332221222332223346
643221223521123223532222346
643211235s52123225s52112346
64321235ss52125235ss5212346
64321225sqs5323535sqs52123346
6432125spqqs53355sqqqs5213346
6432235ppqqqs55ssqqqpp5223546
643325ppqqqqqssqqqqqqpp523546
643235ppqqqqqqqqqqqqqpp532546
642335ppqqqqqqqqqqqqqpp532546
643235pqqqqqqqqqqqqqqqp533546
643325pqqqqqqqqqqqqqqqp525346
643335uuuqqqqqqqqqqquuu525346
644325uuqqqqqqqqqqqqquu535446
6433235qqqqqqMMMqqqqqq5335346
64432345sqqqqqqqqqqqs54354446
654433455ssqqqqqqqss554534456
.65464566...........66546456.
..66.6656...........6566.66..''')
BRAID = [(26, 11, '54345'), (27, 11, '52135'), (28, 11, '53254'), (29, 11, '45325'), (30, 11, '52135'), (31, 11, '53254'), (32, 11, '45325'), (33, 11, '52135'), (34, 11, '53254'), (35, 11, '45325'),
         (36, 11, '62136'), (37, 12, '63256'), (38, 12, '65326'), (39, 12, '6GgG6'), (40, 12, '62136'), (41, 12, '63246'), (42, 12, '64356'), (43, 13, '666')]
BOW = [(15, 5, '666.....666'), (16, 5, '62166.66126'), (17, 5, '62123632136'), (18, 5, '62245154236'), (19, 5, '62345254336'), (20, 5, '63334643346'), (21, 5, '63466666346'), (22, 5, '666.....666')]
TAIL = [(22, 8, '6456'), (23, 8, '6346'), (24, 7, '6346'), (25, 7, '6346'), (26, 6, '6236'), (27, 6, '6236'), (28, 5, '62346'), (29, 5, '6236'), (30, 4, '62346'), (31, 4, '6236'), (32, 3, '62236'), (33, 3, '62236'), (34, 2, '62236'), (35, 2, '62236'),
        (36, 1, '612236'), (37, 1, '612236'), (38, 1, '612236'), (39, 0, '612236'), (40, 0, '612236'), (41, 0, '622346'), (42, 0, '622346'), (43, 0, '622346'), (44, 0, '623446'), (45, 0, '634446'), (46, 0, '646646'), (47, 0, '66..66')]
FLYING = [(20, 3, '636'), (21, 1, '62346'), (22, -1, '622346'), (23, -3, '6123466'), (24, -5, '6122466'), (25, -6, '612236'), (26, -7, '612236'), (27, -8, '612236'), (28, -8, '62236'), (29, -8, '62346'), (30, -8, '64646'), (31, -8, '66.66')]
BOOTS = '''
NtsqN..
NsqpN..
NDBBN..
NBCBN..
NBCCN..
NDBBN..
NNNNN..'''
BODY = (37, '''
644336tt
6433326ts
6433223GyG
643223yg6G
6Gg32234yG6
6b6yGgGGgyGc
6ba65555yG6c
6baa6434GyGcb
6caab6334GyGba
6caac6324Gdyaa
6cbac6433gycaaa
65dccd6324Gybaaa
646qpq64334Gybaaa
63ysqs6432gycbaaa
63G6st6yGgGycdbaaa
63g4556ayyycbdbaaa
643G4456caabbccbaaa
643G54456cbabcdbaaa
.64G6655566dccdbaaa
.6y6.6666666666666''' + BOOTS)

HAT_BACK = (0, '''
666
62236
6122346
6123546
612235446
612254446
61223o44456
6122oGo4456
61223oGo34456
6122okjko4456
6122okjjklo4456
6122okjkklo4456
61223olklklo34456
612234ooooo434456
6122333444443334456
6122333333344444456
6b33333333334444444c6
6baab4444444444444bbac6
6dcbaaaa5555555aaabbcd6
666dccbbaaaaaaabbccd666
...666ddcccccccdd666...
.......666666666.......''')
HEAD_BACK = (19, '''
644444444444444444444444446
644444444444444444444444446
644444444444444444444444446
643334433344333443334433346
64322343223432234322343223446
64211321132113211321132113246
64321332133213321332133213346
64332343323433234332343323446
64333533235322353233533353346
64333533235322353233533353346
64333533235322353233533353346
64433543235432354333543354446
64433543235432354333543354446
64443544335443354433544454446
64443544335443354433544454446
65444554445544455444554455456
65445654456544565445654456556
.6556.6556.65566.6556.65566..
..66...66...66....66...66....''')
BODY_BACK = (36, '''
64444444
643333333
6433333333
64333333322
6GG33333322
6b6yGG333333
6ba66yGGG333
6baa6466yGGGG
6caa643466666
6caac643344444
6cbac643343333
6dcbc6433343333
66dcd6433543333
6qpq64335433333
6sqs643355433335
.666433355433345
.6433333554333445
6y4333335543333455
66GG33333433333344
..66GGGG3333333333
....666gGGGGGGGGG
.......6666666666''' + '''
NDDDN..
NDBBN..
NDBBN..
NDBBN..
NDDDN..
NNNNN..''')

SIDE_HAT = [(0, 32, '66666'), (1, 30, '662233366'), (2, 28, '661222333346'), (3, 27, '6122233333446'), (4, 25, '661222333334446'), (5, 24, '61122333333344456'), (6, 23, '612233333334455456'), (7, 22, '6122333333344556666'), (8, 20, '66222333333344556'),
            (9, 19, '6ab622333333344556'), (10, 18, '6aaab62233333344556'), (11, 17, '6aRaab62233333344556'), (12, 16, '6RRRRRab6233333344556'), (13, 16, '6aRaRaab6233333344556'), (14, 15, '6aaaRaaaab633333344556'), (15, 14, '6baaRaRaaaab63333344556'), (16, 13, '6baaRaaaRaaaab6433344556'),
            (17, 13, '6cbaaaaaaaaaaaabc6644556'), (18, 12, '6666666ccbbbaaaabbc665556'), (19, 19, '6666'),
            (5, 41, 'oo'), (6, 40, 'oGGo'), (7, 41, 'oGgo'), (8, 41, 'olkoo'), (9, 41, 'olkjkoo'), (10, 42, 'olkjjko'), (11, 42, 'olkkjkko'), (12, 42, 'ollkkjko'), (13, 43, 'ollkklo'), (14, 43, 'oolllo'), (15, 44, 'oooo')]
_1, _2, _3 = '23345233453446', '33445344554456', '44545546556556'
SIDE_HEAD = [(19, 12, '6' + '4' * 23 + '6'), (20, 11, '6433344' + '4' * 19 + '6'), (21, 10, '64322334443333' + '3' * 13 + '6'), (22, 10, '64321255332234' + '3' * 13 + '6'), (23, 10, '642125ss532234' + '3' * 13 + '6'), (24, 10, '64325sqqs53234' + '3' * 13 + '6'), (25, 10, '65435sqqqs5334' + '3' * 13 + '6'),
             (26, 11, '6545qEEqps534' + _1), (27, 13, '6qpEEEpp534' + _1), (28, 13, '6qpEEppp534' + _1), (29, 13, '6qpeeppp524' + _1), (30, 12, '6qqpeeppp524' + _1), (31, 12, '6qqqqquuq534' + _1), (32, 12, '6qqqqquus534' + _2), (33, 13, '6Mqqqqqs534' + _2), (34, 14, '6qqqqqs544' + _2), (35, 15, '66ssqs554' + _3), (36, 17, '6666556.6556.6566566'), (37, 22, '66...66...66..66')]
SIDE_TIP = [(22, 37, 'NN'), (23, 37, 'bcN'), (24, 37, 'abcN'), (25, 37, 'bccN'), (26, 37, 'NNN')]
SIDE_BODY = [(36, 18, '6y6'), (37, 17, '64yG6444444446'), (38, 16, '643yG43333333446'), (39, 15, '6432yG433333333446'), (40, 15, '6yGy6G4333334GggG6'), (41, 14, '6ba6G6yGgGGGyy66666'), (42, 13, '6baa6Gby655556bb6G446'), (43, 12, '6baac6bayG4346baab6G346'), (44, 11, '6baacd6aayG4346aaabc6G346'), (45, 10, '6qbbcd6baabyG336baabc6yG346'),
             (46, 9, '6sqdd66baaabyG3346cbcd65G3346'), (47, 9, '6ts6.6caaaabyG4334666655yG3346'), (48, 14, '6caabaabyG3346qp6455G33346'), (49, 14, '6baacaabyG4346sq6445yG33346'), (50, 13, '6cbaacaabcyG3446654455G33346'), (51, 13, '6cbabcaaabyGGGGy644445yG33446'), (52, 12, '6dbaabdaaaabyyyyc6444455G33446'),
             (53, 12, '6dcaacdbaaaabcbbcd644455yG3446'), (54, 13, '66dccddcbbbcdccdd6544455Gg46'), (55, 15, '6666666666666666666666yG6'), (56, 36, '6666')]
SIDE_BOW = [(18, 22, '6666.......6666'), (19, 22, '621266...662136'), (20, 22, '621123666321236'), (21, 22, '622234616432236'), (22, 22, '622345626543236'), (23, 22, '622334636433346'), (24, 22, '623346666643346'), (25, 22, '633466.6.664446'), (26, 22, '6666.......6666')]
SIDE_TAILS = [(25, 26, '6346'), (26, 26, '6236'), (27, 26, '6236'), (28, 26, '6236'), (29, 25, '62346'), (30, 25, '62236'), (31, 25, '62236'), (32, 25, '62236'), (33, 25, '62346'), (34, 24, '62236'), (35, 24, '612236'), (36, 24, '612236'), (37, 23, '612236'), (38, 23, '612236'), (39, 23, '622346'), (40, 23, '622346'), (41, 22, '622346'), (42, 22, '623446'), (43, 22, '646646'), (44, 22, '66..66'),
              (25, 30, '6346'), (26, 30, '6236'), (27, 31, '6236'), (28, 31, '6236'), (29, 32, '6236'), (30, 32, '62346'), (31, 33, '6236'), (32, 33, '62346'), (33, 34, '62236'), (34, 34, '62236'), (35, 35, '62236'), (36, 35, '612236'), (37, 36, '612236'), (38, 36, '612236'), (39, 37, '612236'), (40, 37, '622346'), (41, 37, '622346'), (42, 37, '623446'), (43, 37, '646646'), (44, 37, '66..66')]
PEN = [(33, 3, 'NN'), (34, 3, 'NIN'), (35, 3, 'NiIN'), (36, 3, 'NiNIN'), (37, 4, 'NiIJN'), (38, 5, 'NIJN'), (39, 6, 'NNNN'), (40, 7, 'NCBN'), (41, 8, 'NCBN'), (42, 8, 'NCBDN'), (43, 9, 'NCBN'), (44, 10, 'NCBN'), (47, 12, 'NBDN'), (48, 13, 'NBDN'), (49, 14, 'NBN'), (50, 15, 'NN')]
HAND = [(43, 10, 'nnn'), (44, 9, 'nqpqn'), (45, 9, 'nqqqsn'), (46, 10, 'nsqsn'), (47, 11, 'nnn')]
STEP = [(56, 17, 'NtsqN'), (57, 16, 'NsqqN'), (58, 16, 'NDBDN'), (59, 15, 'NBBBDN'), (60, 14, 'NBCCBDN'), (61, 13, 'NBCCCBDN'), (62, 13, 'NDBBBBDN'), (63, 13, 'NNNNNNN'), (56, 25, 'NtsqN'), (57, 26, 'NtsqN'), (58, 27, 'NDBBN'), (59, 27, 'NDBCBN'), (60, 27, 'NBCCBDN'), (61, 28, 'NBCBDN'), (62, 28, 'NDBDN'), (63, 29, 'NNN')]
STAND = [(56, 23, 'NttsN'), (57, 23, 'NttsN'), (58, 22, 'NDDDN'), (59, 22, 'NDBDN'), (60, 21, 'NDBBDN'), (61, 20, 'NDBBBDN'), (62, 20, 'NDDBBDN'), (63, 20, 'NNNNNNN'), (56, 19, 'NtsqN'), (57, 19, 'NsqqN'), (58, 19, 'NDBDN'), (59, 18, 'NBBBDN'), (60, 17, 'NBCCBDN'), (61, 16, 'NBCCCBDN'), (62, 16, 'NDBBBBDN'), (63, 16, 'NNNNNNNN')]

BODY_JUMP = (37, '''
644336tt
6433326ts
6433223GyG
643223yg6G
6Gg32234yG6
66yGgGGgyGc
6346566666yGcb
634G55556dcbGyba
623G555556cbaaybaa
633G545556cbaaabaa
633G5445556cbaacaaa
6334G5445556cbaacaaa
634G5544556dbaacbaaa
643G6544556cbabdaaaa
64G6655456dcbacdbaaa
.6y6.666556dccbddcbb
..6...66666666666666
NtsqN...
NsqqN...
NDBBN...
NBCBDN..
NBCBDN.
NDBBDN.
.NNNN..''')
ARM_UP = [(28, 3, 'nnn'), (29, 2, 'nqpqn'), (30, 2, 'nqpqsn'), (31, 2, 'nsqqsn'), (32, 3, 'nbaabn'), (33, 3, 'nbaaabn'), (34, 4, 'nbaaaabn'), (35, 5, 'ncbaaaabn'), (36, 6, 'ncbbaaaabn'), (37, 8, 'nccbbaabn'), (38, 10, 'nndccbbn'), (39, 12, 'nnddcn'), (40, 14, 'nnn')]
TASSEL = [(1, 25, 'oo'), (2, 26, 'oGGo'), (3, 28, 'oGgoo'), (4, 29, 'olkjkoo'), (5, 30, 'olkjjko'), (6, 31, 'olkkjko'), (7, 32, 'ollkko'), (8, 33, 'oolo'), (9, 35, 'oo')]
ARM_CAST = [(30, 42, 'nnn'), (31, 41, 'nqpqn'), (32, 41, 'nsqpqn'), (33, 40, 'nbaqqn'), (34, 39, 'nbaaabn'), (35, 37, 'nbaaaabn'), (36, 36, 'nbaaaabcn'), (37, 35, 'nbaaabbcn'), (38, 34, 'nbaabbccn'), (39, 33, 'nbbbbccnn'), (40, 33, 'ndcccdn'), (41, 33, 'nnnnn')]
PEN_CAST = [(15, 52, 'NN'), (16, 51, 'NiN'), (17, 50, 'NiIN'), (18, 49, 'NiNIN'), (19, 49, 'NIIJN'), (20, 49, 'NIJN'), (21, 48, 'NNNN'), (22, 47, 'NCBN'), (23, 46, 'NCBN'), (24, 46, 'NCBN'), (25, 45, 'NCBN'), (26, 44, 'NCBN'), (27, 44, 'NCBN'), (28, 43, 'NCBN'), (29, 43, 'NCBN'), (34, 40, 'NCBN'), (35, 39, 'NBDN'), (36, 39, 'NDN'), (37, 38, 'NN')]
EYES = [(27 + n, x, c * 2) for n, c in enumerate('EEEee') for x in (18, 27)]
GLAD = [(27, 18, 'EE'), (28, 17, 'E..E'), (27, 27, 'EE'), (28, 26, 'E..E'), (32, 21, 'MMMMM'), (33, 21, 'MmmmM'), (34, 22, 'MvM')]
AWAKE = EYES + [(33, 22, 'MMM'), (34, 22, 'MmM')]

def full(part):
    r0, rows = part; out = []
    for n, r in enumerate(rows.strip('\n').split('\n')): assert len(r) % 2, (r0 + n, r, len(r)); out.append((r0 + n, 23 - len(r) // 2, r))
    return out
def half(part):
    """Only the left half is written down, with the middle column; the right one is its mirror image, a little darker."""
    r0, rows = part; dim = str.maketrans('12', '23'); return [(r0 + n, 24 - len(r), r + r[-2::-1].translate(dim)) for n, r in enumerate(rows.strip('\n').split('\n'))]
def mirrored(rows): return [(r, 47 - c - len(p), p[::-1]) for r, c, p in rows]
def swayed(rows, k, start=30): return [(r, c - k if r >= start else c, p) for r, c, p in rows]
class Frame:
    def __init__(self): self.i = Image.new('RGBA', (W, H))
    def at(self, rows, tones=BLUE, dy=0):
        for r, c, p in rows:
            for n, q in enumerate(p):
                x, y = c + n + OX, r + dy
                if q != '.' and 0 <= x < W and 0 <= y < H: v = tones[int(q) - 1] if q.isdigit() else C[q]; self.i.putpixel((x, y), tuple(int(v[k:k + 2], 16) for k in (0, 2, 4)) + (255,))
        return self
    def flip(self): f = Frame(); f.i = self.i.transpose(Image.FLIP_LEFT_RIGHT); return f
    def both(self, rows, tones=BLUE, dy=0): return self.at(rows, tones, dy).at(mirrored(rows), tones, dy)
def front(dy, sway): return Frame().at(half(BODY)).at(full(HEAD), HAIR, dy).at(full(HAT), BLUE, dy).both(swayed(TAIL, sway), LILAC, dy).both(BOW, LILAC, dy).at(BRAID, HAIR, dy)
def back(): return Frame().at(half(BODY_BACK)).both(TAIL, LILAC).both(BOW, LILAC).at(full(HEAD_BACK), HAIR).at(full(HAT_BACK))
def side(legs): return Frame().at(legs).at(SIDE_BODY).at(PEN).at(HAND).at(SIDE_TIP).at(SIDE_HEAD, HAIR).at(SIDE_HAT).at(SIDE_TAILS, LILAC).at(SIDE_BOW, LILAC)
def jump(): return Frame().at(TASSEL).at(half(BODY_JUMP)).at(full(HEAD), HAIR).at(full(HAT)).at(GLAD).both(FLYING, LILAC).both(BOW, LILAC).at(BRAID, HAIR).both(ARM_UP)
def cast():
    bare = [(r, c, ''.join('5' if n > 31 and q in 'abcdqpst' and r < 52 else q for n, q in enumerate(p, c))) for r, c, p in half(BODY)]   # that sleeve is up in the air
    return Frame().at(bare).at(mirrored(TAIL), LILAC).at(full(HEAD), HAIR).at(full(HAT)).at(AWAKE).at(FLYING, LILAC).both(BOW, LILAC).at(BRAID, HAIR).at(PEN_CAST).at(ARM_CAST)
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
        pick = sys.argv[2].split(',') if len(sys.argv) > 2 else list(FRAMES); per = min(5, len(pick)); S = 2400 // (W * per); sheet = Image.new('RGBA', (W * S * per, H * S * ((len(pick) + per - 1) // per)), (222, 236, 245, 255))
        for n, k in enumerate(pick):
            i = Frame(); i.i = FRAMES[k].i.copy()
            if k in ('front', 'breath', 'squash'): i.at(EYES, BLUE, dict(front=0, breath=1, squash=2)[k])
            i = i.i.resize((W * S, H * S), 0); sheet.paste(i, (n % per * W * S, n // per * H * S), i)
        sheet.save(sys.argv[1])
