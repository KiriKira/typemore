#!/usr/bin/env python3
"""Single-character traditional -> simplified table used while counting corpora. usage: make_t2s.py OUT_TSV"""
import sys
import opencc
c = opencc.OpenCC('t2s')
with open(sys.argv[1], 'w', encoding='utf-8') as o:
    for lo, hi in ((0x3400, 0x9fff), (0x20000, 0x2ffff)):
        for i in range(lo, hi + 1):
            a = chr(i); b = c.convert(a)
            if a != b and len(b) == 1: o.write(f'{a}\t{b}\n')
