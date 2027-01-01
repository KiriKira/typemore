#!/usr/bin/env python3
"""Run python3 scripts/make_emoji.py to refresh the offline search table.
An optional argument points at a local checkout of the same CLDR revision.
"""
import re
import sys
import unicodedata
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.request import urlopen

# Unicode CLDR 48, Unicode-3.0 (see assets/LICENSES.txt).
REV = 'acd6d88ae493633240e19a87a721076a8a75c310'
HERE = Path(__file__).resolve().parent
ASSETS = HERE.parent / 'app/src/main/assets'
LOCALES = ('en', 'zh', 'zh_Hant', 'ja')


def catalog():
    wide = False
    for line in (ASSETS / 'emoji.txt').read_text(encoding='utf-8').splitlines():
        if line.startswith('@@'):
            wide = line == '@@(^^)'
        elif line and not wide:
            yield line.partition('\t')[0]


def annotations(locale):
    names, keywords = {}, {}
    for section in ('annotations', 'annotationsDerived'):
        path = f'common/{section}/{locale}.xml'
        if len(sys.argv) > 1:
            source = (Path(sys.argv[1]) / path).open('rb')
        else:
            source = urlopen(f'https://raw.githubusercontent.com/unicode-org/cldr/{REV}/{path}', timeout=30)
        with source:
            for a in ET.parse(source).iter('annotation'):
                if a.get('type') == 'tts':
                    names[a.attrib['cp']] = a.text
                else:
                    keywords[a.attrib['cp']] = a.text.split(' | ')
    return names, keywords


# Same tokenization as EmojiIndex. Fold katakana to hiragana for unconverted input.
KANA = {c: c - 0x60 for c in range(ord('ァ'), ord('ヶ') + 1)}


def terms(s):
    s = unicodedata.normalize('NFKC', s).lower().translate(KANA).strip()
    return re.findall(r'[+<-][0-9]+|[^\W_]+|[#*]', s) or [s]


def own():
    """What people call them and CLDR does not."""
    lines = (HERE / 'emoji-words.tsv').read_text(encoding='utf-8').splitlines()
    return {glyph: words.split(' ') for glyph, words in (line.split('\t') for line in lines)}


def record(glyph, sources, more):
    cp = glyph.replace('\ufe0f', '')  # CLDR omits the emoji presentation selector.
    names, words = {}, {}
    for locale, (labels, keys) in sources.items():
        if cp not in labels or cp not in keys or labels[cp] == '↑↑↑' or '↑↑↑' in keys[cp]:
            raise ValueError(f'Missing CLDR annotations: {locale} {glyph}')
        name = terms(labels[cp])
        names[' '.join(name)] = None
        words.update(dict.fromkeys(name))
        for keyword in keys[cp]:
            words.update(dict.fromkeys(terms(keyword)))
    for word in more:
        words.update(dict.fromkeys(terms(word)))
    # Only the Latin words need individual comparisons for spelling errors.
    # For mixed terms like OK手勢, keep both the original and its Latin part.
    latin, cjk = {}, []
    for word in words:
        if any(c >= '\u3000' for c in word):
            cjk.append(word)
            latin.update(dict.fromkeys(re.findall('[a-z0-9]+', word)))
        else:
            latin[word] = None
    return '\t'.join((glyph, '|'.join(names), ' '.join(latin), ' '.join(cjk)))


if __name__ == '__main__':
    sources = {loc: annotations(loc) for loc in LOCALES}
    more, glyphs = own(), list(catalog())
    if unknown := more.keys() - set(glyphs):
        raise ValueError(f'Not in the picker: {unknown}')
    records = [record(glyph, sources, more.get(glyph, ())) for glyph in glyphs]
    (ASSETS / 'emoji-search.tsv').write_bytes(('\n'.join(records) + '\n').encode('utf-8'))
    print(f'{len(records)} picker rows with names and keywords in {", ".join(LOCALES)}')
