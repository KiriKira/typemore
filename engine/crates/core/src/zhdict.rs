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

pub struct ZhDict {
    c: Container,
    label: Sec<u16>, child: Mono, word: Mono, maxc: Sec<u8>,
    cost: Sec<u8>, text: Sec<u16>, level: Sec<u32>,
    lm_has: Ranked, lm_id: Sec<u32>, lm_word: Sec<u32>,
    bi_row: Sec<u32>, bi_bo: Sec<u8>, bi: Sec<u32>,
    emo_key: Sec<u32>, emo_val: Sec<u16>, astral: Sec<u32>, pub glide: GlideIndex,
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
            emo_key: c.sec(b"EKEY")?, emo_val: c.sec(b"EVAL")?, astral: c.sec(b"ASTR")?, glide: GlideIndex::load(&c, COST_STEP)?, c,
        })
    }
    pub fn release(&self) { self.c.release(); }
    pub fn prefetch(&self) { self.c.prefetch(&[b"NLAB", b"NCHB", b"NCHD", b"NWOB", b"NWOD", b"NMAX", b"WCST", b"LEVL", b"LHAS", b"LRNK", b"LMID", b"BROW", b"BBOF"]); }
    pub fn build_id(&self) -> u32 { self.level[1] }
    pub fn words(&self) -> usize { self.cost.len() }

    /// Children of `node` whose syllable id lies in [lo, hi).
    #[inline]
    pub fn step(&self, node: u32, lo: u16, hi: u16) -> std::ops::Range<u32> {
        let r = self.child.range(node as usize); let l = &self.label[r.clone()];
        let a = l.partition_point(|&x| x < lo);
        let b = if hi == lo + 1 { a + (l.get(a) == Some(&lo)) as usize } else { a + l[a..].partition_point(|&x| x < hi) };
        (r.start + a) as u32..(r.start + b) as u32
    }
    pub fn children(&self, node: u32) -> std::ops::Range<u32> { let r = self.child.range(node as usize); r.start as u32..r.end as u32 }
    #[inline(always)] pub fn label(&self, node: u32) -> u16 { self.label[node as usize] }
    #[inline(always)] pub fn node_words(&self, node: u32) -> std::ops::Range<u32> { let r = self.word.range(node as usize); r.start as u32..r.end as u32 }
    /// Cost of the most likely word anywhere below `node`.
    #[inline(always)] pub fn node_best(&self, node: u32) -> f32 { self.maxc[node as usize] as f32 * COST_STEP }
    #[inline(always)] pub fn cost(&self, w: u32) -> f32 { self.cost[w as usize] as f32 * COST_STEP }
    /// (language-model id, cost of this particular reading among all readings of the same text)
    #[inline(always)] pub fn lm_of(&self, w: u32) -> (u32, f32) { match self.lm_has.get(w as usize) { Some(i) => { let x = self.lm_id[i]; (x & 0xf_ffff, (x >> 20) as f32 * 0.02) } None => (LM_NONE, 0.0) } }
    pub fn word_of_lm(&self, lm: u32) -> u32 { self.lm_word[lm as usize] }

    pub fn depth_of(&self, w: u32) -> usize { let n = self.level.len() / 2; (1..n).rev().find(|&d| self.level[d * 2] <= w).unwrap_or(1) }
    pub fn text(&self, w: u32) -> &[u16] {
        let d = self.depth_of(w); let o = self.level[d * 2 + 1] as usize + (w - self.level[d * 2]) as usize * d;
        &self.text[o..o + d]
    }
    pub fn push_text(&self, w: u32, out: &mut String) {
        for &u in self.text(w) {
            let c = if (0xE000..0xF900).contains(&u) { self.astral.get(u as usize - 0xE000).copied().unwrap_or(0xfffd) } else { u as u32 };
            out.push(char::from_u32(c).unwrap_or('\u{fffd}'));
        }
    }

    /// Syllables of a word: walk down from the root towards the node that owns it.
    pub fn key_of(&self, w: u32) -> Vec<u16> {
        // Owner node: last node whose first word is <= w (word ranges are monotone in BFS order).
        let (mut lo, mut hi) = (0usize, self.word.len() - 1);
        while lo + 1 < hi { let m = (lo + hi) / 2; if self.word.get(m) <= w { lo = m } else { hi = m } }
        self.node_key(lo as u32)
    }
    pub fn node_key(&self, n: u32) -> Vec<u16> {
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
        let mut n = 0; for &s in syl { n = self.step(n, s, s + 1).next()?; }
        let mut buf = String::new();
        self.node_words(n).find(|&w| { buf.clear(); self.push_text(w, &mut buf); buf == text })
    }
    /// Emoji attached to a word, as UTF-16 separated by 0.
    pub fn emoji(&self, w: u32) -> impl Iterator<Item = String> + '_ {
        let n = self.emo_key.len() / 2; let (mut lo, mut hi) = (0, n);
        while lo < hi { let m = (lo + hi) / 2; if self.emo_key[m * 2] < w { lo = m + 1 } else { hi = m } }
        let s = if lo < n && self.emo_key[lo * 2] == w { &self.emo_val[self.emo_key[lo * 2 + 1] as usize..] } else { &[][..] };
        let e = s.windows(2).position(|p| p == [0, 0]).unwrap_or(0);
        s[..e].split(|&c| c == 0).filter(|x| !x.is_empty()).map(|x| String::from_utf16_lossy(x)).collect::<Vec<_>>().into_iter()
    }
}

