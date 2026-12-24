//! Read-only Chinese dictionary: BFS syllable trie + word table + bigram model.
//!
//! Words at trie depth d are exactly d UTF-16 units long, so their text needs no offsets at all:
//! position = level_text[d] + (id - level_word[d]) * d.
use crate::{bin::{Container, Mono, Ranked, Sec}, glide::GlideIndex};
use std::io;

// Characters outside the BMP live in the table ASTR and are stored as private-use units, so that one
// character is always one unit.

pub const COST_STEP: f32 = 0.085;
pub const BI_STEP: f32 = 0.005;
pub const LM_NONE: u32 = u32::MAX;
pub const LM_BOS: u32 = 0;
pub const MAX_SYL: usize = 16;
/// Set in node and word ids that belong to the pack. The pack has its own trie, root included.
pub const PACK: u32 = 1 << 30;

pub struct ZhDict {
    c: Container,
    label: Sec<u16>, child: Mono, word: Mono, maxc: Sec<u8>,
    cost: Sec<u8>, text: Sec<u16>, level: Sec<u32>,
    lm_has: Ranked, lm_id: Sec<u32>, lm_word: Sec<u32>,
    bi_row: Sec<u32>, bi_bo: Sec<u8>, bi: Sec<u32>,
    emo_key: Sec<u32>, emo_val: Sec<u16>, astral: Sec<u32>, glide: GlideIndex,
    /// More words from a separate file, so that data under another licence never mixes with this one.
    pack: Option<Box<ZhDict>>,
}

#[derive(Clone, Copy)]
pub struct Row<'a> { pub e: &'a [u32], pub bo: f32 }
impl Row<'_> {
    #[inline(always)]
    pub fn find(&self, lm: u32) -> Option<f32> {
        if lm == LM_NONE { return None; }
        let k = lm << 12; let i = self.e.partition_point(|&x| x < k);
        match self.e.get(i) { Some(&x) if x >> 12 == lm => Some((x & 0xfff) as f32 * BI_STEP), _ => None }
    }
}

impl ZhDict {
    pub fn new(c: Container) -> io::Result<Self> {
        Ok(Self {
            label: c.sec(b"NLAB")?, child: Mono::load(&c, b"NCHB", b"NCHD")?, word: Mono::load(&c, b"NWOB", b"NWOD")?, maxc: c.sec(b"NMAX")?,
            cost: c.sec(b"WCST")?, text: c.sec(b"WTXT")?, level: c.sec(b"LEVL")?,
            lm_has: Ranked::load(&c, b"LHAS", b"LRNK")?, lm_id: c.sec(b"LMID")?, lm_word: c.sec(b"LMWD")?,
            bi_row: c.sec(b"BROW")?, bi_bo: c.sec(b"BBOF")?, bi: c.sec(b"BIGR")?,
            emo_key: c.sec(b"EKEY")?, emo_val: c.sec(b"EVAL")?, astral: c.sec(b"ASTR")?, glide: GlideIndex::load(&c, COST_STEP)?, c, pack: None,
        })
    }
    pub fn set_pack(&mut self, c: Container) -> io::Result<()> { self.pack = Some(Box::new(Self::new(c)?)); Ok(()) }
    /// For tools and tests: a dictionary file, with the pack lying next to it if there is one.
    pub fn open(path: &std::path::Path) -> io::Result<Self> { let mut d = Self::new(Container::open(path)?)?; if let Ok(p) = Container::open(&path.with_file_name("moe.bin")) { d.set_pack(p)?; } Ok(d) }
    pub fn has_pack(&self) -> bool { self.pack.is_some() }
    /// The file an id belongs to, the id within it, and the bit that turns results back into global ids.
    #[inline(always)]
    fn at(&self, id: u32) -> (&Self, usize, u32) { if id & PACK == 0 { (self, id as usize, 0) } else { (self.pack.as_deref().unwrap(), (id ^ PACK) as usize, PACK) } }
    pub fn release(&self) { self.c.release(); if let Some(p) = &self.pack { p.release(); } }
    pub fn prefetch(&self) { self.c.prefetch(&[b"NLAB", b"NCHB", b"NCHD", b"NWOB", b"NWOD", b"NMAX", b"WCST", b"LEVL", b"LHAS", b"LRNK", b"LMID", b"BROW", b"BBOF"]); if let Some(p) = &self.pack { p.prefetch(); } }
    pub fn build_id(&self) -> u32 { self.level[1] ^ self.pack.as_ref().map_or(0, |p| p.build_id().rotate_left(7) | 1) }
    pub fn words(&self) -> usize { self.cost.len() }

    /// Children of `node` whose syllable id lies in [lo, hi).
    #[inline]
    pub fn step(&self, node: u32, lo: u16, hi: u16) -> std::ops::Range<u32> {
        let (t, node, bit) = self.at(node); let r = t.child.range(node); let l = &t.label[r.clone()];
        let a = l.partition_point(|&x| x < lo);
        let b = if hi == lo + 1 { a + (l.get(a) == Some(&lo)) as usize } else { a + l[a..].partition_point(|&x| x < hi) };
        (r.start + a) as u32 | bit..(r.start + b) as u32 | bit
    }
    pub fn children(&self, node: u32) -> std::ops::Range<u32> { let (t, node, bit) = self.at(node); let r = t.child.range(node); r.start as u32 | bit..r.end as u32 | bit }
    #[inline(always)] pub fn label(&self, node: u32) -> u16 { let (t, node, _) = self.at(node); t.label[node] }
    #[inline(always)] pub fn node_words(&self, node: u32) -> std::ops::Range<u32> { let (t, node, bit) = self.at(node); let r = t.word.range(node); r.start as u32 | bit..r.end as u32 | bit }
    /// Cost of the most likely word anywhere below `node`.
    #[inline(always)] pub fn node_best(&self, node: u32) -> f32 { let (t, node, _) = self.at(node); t.maxc[node] as f32 * COST_STEP }
    #[inline(always)] pub fn cost(&self, w: u32) -> f32 { let (t, w, _) = self.at(w); t.cost[w] as f32 * COST_STEP }
    /// (language-model id, cost of this particular reading among all readings of the same text)
    #[inline(always)] pub fn lm_of(&self, w: u32) -> (u32, f32) { if w & PACK != 0 { return (LM_NONE, 0.0); } match self.lm_has.get(w as usize) { Some(i) => { let x = self.lm_id[i]; (x & 0xf_ffff, (x >> 20) as f32 * 0.02) } None => (LM_NONE, 0.0) } }
    pub fn word_of_lm(&self, lm: u32) -> u32 { self.lm_word[lm as usize] }

    pub fn depth_of(&self, w: u32) -> usize { let (t, w, _) = self.at(w); t.depth(w as u32) }
    fn depth(&self, w: u32) -> usize { let n = self.level.len() / 2; (1..n).rev().find(|&d| self.level[d * 2] <= w).unwrap_or(1) }
    pub fn text(&self, w: u32) -> &[u16] {
        let (t, w, _) = self.at(w); let d = t.depth(w as u32); let o = t.level[d * 2 + 1] as usize + (w - t.level[d * 2] as usize) * d;
        &t.text[o..o + d]
    }
    pub fn push_text(&self, w: u32, out: &mut String) {
        let astral = &self.at(w).0.astral;
        for &u in self.text(w) {
            let c = if (0xE000..0xF900).contains(&u) { astral.get(u as usize - 0xE000).copied().unwrap_or(0xfffd) } else { u as u32 };
            out.push(char::from_u32(c).unwrap_or('\u{fffd}'));
        }
    }

    /// Syllables of a word: walk down from the root towards the node that owns it.
    pub fn key_of(&self, w: u32) -> Vec<u16> {
        if w & PACK != 0 { let (t, w, _) = self.at(w); return t.key_of(w as u32); }
        // Owner node: last node whose first word is <= w (word ranges are monotone in BFS order).
        let (mut lo, mut hi) = (0usize, self.word.len() - 1);
        while lo + 1 < hi { let m = (lo + hi) / 2; if self.word.get(m) <= w { lo = m } else { hi = m } }
        self.node_key(lo as u32)
    }
    pub fn node_key(&self, n: u32) -> Vec<u16> {
        if n & PACK != 0 { let (t, n, _) = self.at(n); return t.node_key(n as u32); }
        let mut n = n as usize; let mut key = vec![];
        while n != 0 {
            key.push(self.label[n]);
            let (mut a, mut b) = (0usize, n);
            while a + 1 < b { let m = (a + b) / 2; if self.child.get(m) as usize <= n { a = m } else { b = m } }
            n = a;
        }
        key.reverse(); key
    }
    pub fn row(&self, lm: u32) -> Row<'_> {
        if lm == LM_NONE || lm as usize + 1 >= self.bi_row.len() { return Row { e: &[], bo: 0.0 }; }
        let (a, b) = (self.bi_row[lm as usize] as usize, self.bi_row[lm as usize + 1] as usize);
        Row { e: &self.bi[a..b], bo: self.bi_bo[lm as usize] as f32 * 0.02 }
    }
    /// Exact lookup of (syllables, text).
    pub fn find(&self, syl: &[u16], text: &str) -> Option<u32> {
        let mut buf = String::new();
        [0, PACK].into_iter().take(1 + self.has_pack() as usize).find_map(|root| {
            let mut n = root; for &s in syl { n = self.step(n, s, s + 1).next()?; }
            self.node_words(n).find(|&w| { buf.clear(); self.push_text(w, &mut buf); buf == text })
        })
    }
    /// Every reading of a character, from the words that are just this character.
    fn readings(&self, c: u16) -> Vec<u16> {
        let (a, b, o) = (self.level[2] as usize, self.level.get(4).map_or(self.cost.len(), |&x| x as usize), self.level[3] as usize);
        let mut v: Vec<u16> = self.text[o..o + b - a].iter().enumerate().filter(|x| *x.1 == c).map(|(i, _)| self.key_of((a + i) as u32)[0]).collect(); v.sort_unstable(); v.dedup(); v
    }
    /// Nodes that could spell `text`, in both tries. Not all of them have a word with this very text.
    fn spellings(&self, text: &[u16]) -> Vec<u32> {
        let mut at: Vec<u32> = if self.has_pack() { vec![0, PACK] } else { vec![0] };
        for &c in text { let r = self.readings(c); at = at.iter().flat_map(|&n| r.iter().flat_map(move |&s| self.step(n, s, s + 1))).collect(); if at.is_empty() { break; } }
        at
    }
    /// The likeliest word with exactly this text.
    pub fn word_for(&self, text: &[u16]) -> Option<u32> { self.spellings(text).into_iter().flat_map(|n| self.node_words(n)).filter(|&w| self.text(w) == text).min_by(|&a, &b| self.cost(a).total_cmp(&self.cost(b))) }
    /// Longer words that begin with `text`: (syllables of the rest, word, cost), and the cost of `text` itself.
    pub fn longer(&self, text: &[u16], reach: f32) -> (f32, Vec<(Vec<u16>, u32, f32)>) {
        let from = self.spellings(text); let own = from.iter().flat_map(|&n| self.node_words(n)).filter(|&w| self.text(w) == text).map(|w| self.cost(w)).fold(f32::MAX, f32::min);
        let limit = if own == f32::MAX { 17.0 } else { own + reach }; let mut out = vec![]; let mut stack: Vec<(u32, Vec<u16>)> = from.into_iter().map(|n| (n, vec![])).collect(); let mut budget = 6000;
        while let Some((n, key)) = stack.pop() {
            for c in self.children(n) {
                budget -= 1; if budget < 0 { return (own, out); }
                if self.node_best(c) > limit { continue; }
                let mut k = key.clone(); k.push(self.label(c));
                for w in self.node_words(c) { let v = self.cost(w); if v > limit { break; } if self.text(w).starts_with(text) { out.push((k.clone(), w, v)); } }
                if k.len() < 4 { stack.push((c, k)); }
            }
        }
        (own, out)
    }
    /// Exact lookup by (syllables, characters): the word and the nodes on the way to it.
    pub fn locate(&self, key: &[u16], text: &[u16]) -> Option<(u32, Vec<u32>)> {
        [0, PACK].into_iter().take(1 + self.has_pack() as usize).find_map(|root| {
            let mut path = vec![]; let mut n = root; for &s in key { n = self.step(n, s, s + 1).next()?; path.push(n); }
            self.node_words(n).find(|&w| self.text(w) == text).map(|w| (w, path))
        })
    }
    /// Nodes whose spelling fits a stroke, best first.
    pub fn glide(&self, path: &[(f32, f32)], keys: &crate::glide::Keys, top: usize) -> Vec<crate::glide::Hit> {
        let mut v = self.glide.decode(path, keys, top);
        if let Some(p) = &self.pack { v.extend(p.glide.decode(path, keys, top).into_iter().map(|h| crate::glide::Hit { id: h.id | PACK, ..h })); v.sort_by(|a, b| a.score().total_cmp(&b.score())); v.truncate(top); }
        v
    }
    /// Emoji attached to a word, as UTF-16 separated by 0.
    pub fn emoji(&self, w: u32) -> impl Iterator<Item = String> + '_ {
        let n = if w & PACK == 0 { self.emo_key.len() / 2 } else { 0 }; let (mut lo, mut hi) = (0, n);
        while lo < hi { let m = (lo + hi) / 2; if self.emo_key[m * 2] < w { lo = m + 1 } else { hi = m } }
        let s = if lo < n && self.emo_key[lo * 2] == w { &self.emo_val[self.emo_key[lo * 2 + 1] as usize..] } else { &[][..] };
        let e = s.windows(2).position(|p| p == [0, 0]).unwrap_or(0);
        s[..e].split(|&c| c == 0).filter(|x| !x.is_empty()).map(|x| String::from_utf16_lossy(x)).collect::<Vec<_>>().into_iter()
    }
}

