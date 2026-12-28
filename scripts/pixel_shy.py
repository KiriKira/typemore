#!/usr/bin/env python3
"""Paints the small heads that hide their eyes from a password: scripts/pixel_shy.py [preview.png]. Needs Pillow.
Writes res/drawable-nodpi/shy.png: a row for each of Girls, a column for each step, SIZE x SIZE each. What is drawn here is the left half."""
import sys
from pathlib import Path
from PIL import Image

SIZE = 20
INK = {'I': '#23264a', 'B': '#46508c', 'b': '#6873b4', 'W': '#fbf4e4', 'w': '#d9cfc0', 'R': '#b23142', 'S': '#fde3cc', 's': '#f4b7a0', 'E': '#33262c', 'M': '#b4685c',
       'P': '#9374bd', 'p': '#583f80', 'G': '#e2b457', 'g': '#a9792e', 'T': '#b5705a', 'K': '#ffe9d6'}
HAIR = [{'O': '#8b5a2c', 'H': '#dca44c', 'h': '#f4cd7c'}, {'O': '#6f6289', 'H': '#b7a8cc', 'h': '#e0d8ec'}]
HEADS = ["""
........II
.......IbB
......IbBB
.....IbBBB
.....IBBWW
....IBWWWR
....IWWRRR
.pp.IWWWRW
pPPpIIIIII
pPPPOhhhhh
pPPpOhHhhh
.ppOhhHhHh
..OHhHSSHS
..OHhSSESS
..OHHSSESS
..OHHSSESS
..OHHsSSSS
...OHSSSSM
...pOOSSSS
..pPIBIOOO""", """
.......III
......IbBB
.....IbBBB
.....IBBBB
....IBBBBB
....IGgGGg
..IIBBBBBB
IIbBBBBBBB
IBBBBBBBBB
gIIIIIIIII
GgOhhhhhhh
g.OhHhhHhh
..OhhHhSHh
..OHhSSESS
..OHhSSESS
.OHOhSSESS
OhOHOsSSSS
OHOHOSSSSM
.OHOOOSSSS
..OIBBIGRR"""]
# Both hands, as they lie on the eyes, with the sleeves below them.
HANDS = [["....TTTT..", "...TKsKsT.", "...TKsKsT.", "...TKsKKT.", "...TKKKKT.", "..wWTKKT..", "..wWWTT...", ".wWWw.....", ".wWw......"],
         ["....TTTT..", "...TKsKsT.", "...TKsKsT.", "...TKsKKT.", "...TKKKKT.", "..IBTKKT..", "..IBBTT...", ".IBBI.....", ".IBI......"]]
TOP = 12
# How far below the eyes the hands are at each step; the first one has none.
STEPS = [None, 5, 2, 0]


def paint(girl, step):
    out = Image.new('RGBA', (SIZE, SIZE)); ink = INK | HAIR[girl]

    def put(x, y, c):
        if c != '.' and 0 <= y < SIZE:
            for q in (x, SIZE - 1 - x): out.putpixel((q, y), tuple(bytes.fromhex(ink[c][1:])) + (255,))
    for y, row in enumerate(HEADS[girl].split()):
        assert len(row) == SIZE // 2, (girl, y, row)
        for x, c in enumerate(row): put(x, y, c)
    if STEPS[step] is not None:
        for y, row in enumerate(HANDS[girl]):
            for x, c in enumerate(row): put(x, TOP + STEPS[step] + y, c)
    return out


sheet = Image.new('RGBA', (SIZE * len(STEPS), SIZE * len(HEADS)))
for g in range(len(HEADS)):
    for s in range(len(STEPS)): sheet.paste(paint(g, s), (s * SIZE, g * SIZE))
sheet.save(Path(__file__).resolve().parent.parent / 'app/src/main/res/drawable-nodpi/shy.png')
if len(sys.argv) > 1:
    look = Image.new('RGBA', sheet.size, '#a5d8f0'); look.alpha_composite(sheet); look.resize((sheet.width * 12, sheet.height * 12), 0).convert('RGB').save(sys.argv[1])
