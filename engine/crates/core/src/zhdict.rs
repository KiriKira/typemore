//! Read-only Chinese dictionary: BFS syllable trie + word table + bigram model.
//!
//! Words at trie depth d are exactly d UTF-16 units long, so their text needs no offsets at all:
//! position = level_text[d] + (id - level_word[d]) * d.
use crate::{bin::{Container, Mono, Ranked, Sec}, glide::{Glider, CHAIN, Hit, Lexicon, Next}, pinyin::SYL};
use std::{borrow::Cow, collections::HashMap, io, sync::OnceLock};

// Characters outside the BMP live in the table ASTR and are stored as private-use units, so that one
// character is always one unit.

pub const COST_STEP: f32 = 0.085;
pub const BI_STEP: f32 = 0.005;
/// A single character that costs more is in the traditional dictionary for the sake of completeness only.
const RARE: f32 = 20.0;
pub const LM_NONE: u32 = u32::MAX;
pub const LM_BOS: u32 = 0;
pub const NO_CLASS: u32 = u32::MAX;
const LONG: u32 = 4096; const BLOCK: u32 = 6;
pub(crate) const CLASS_STEP: f32 = 0.06; pub(crate) const CLASS_LEAST: f32 = 6.0;
/// What the language model knows of a word: its number, the cost of this reading among all of the same text, what it costs
/// where nothing is known about the pair (the reading included), and its class as the second of a pair.
#[derive(Clone, Copy, Debug)]
pub struct Lw { pub lm: u32, pub share: f32, pub alone: f32, pub class: u32 }
impl Lw { pub fn only(cost: f32) -> Self { Lw { lm: LM_NONE, share: 0.0, alone: cost, class: NO_CLASS } } }
pub const MAX_SYL: usize = 16;
/// Set in node and word ids that belong to the pack. The pack has its own trie, root included.
pub const PACK: u32 = 1 << 30;
/// The same for the words the user imported.
pub const BOOK: u32 = 1 << 29;
pub const EXTRA: u32 = PACK | BOOK;

pub struct ZhDict {
    c: Container,
    label: Sec<u16>, child: Mono, word: Mono, maxc: Sec<u8>,
    cost: Sec<u8>, text: Sec<u16>, level: Sec<u32>,
    lm_has: Ranked, lm_id: Sec<u32>, /** 2 if every entry of `lm_id` is followed by what `Lw` has of it. */ lm_step: usize, lm_word: Sec<u32>,
    bi_row: Sec<u32>, bi_bo: Sec<u8>, bi: Sec<u32>,
    /** Per language-model word: its class as the first of a pair (from bit 8) and what it costs to end the text after it (u8). */ lm_more: Option<Sec<u32>>, /** Dense 1-byte EOS costs extracted from `lm_more` for cache-friendly candidate scoring. */ lm_stop: Vec<u8>, tri: Option<Tri>, /** Class pair table (row-major in mmap + transposed column-major with a neutral column for `NO_CLASS`) and per-class lower bounds. */ cls: Option<Cls>,
    emo_key: Sec<u32>, emo_val: Sec<u16>, astral: Sec<u32>, /** See `find2()`. */ bos: OnceLock<Vec<u32>>, /** First letters of all words, for `glide`. */ heads: OnceLock<Vec<Next<Spot>>>, /** See `simple()`. */ simple: OnceLock<Vec<(u16, bool)>>,
    /// Where words begin in `text`, if they need not be as long as their readings.
    off: Option<Mono>,
    /// Traditional characters, each with the simplified one next to it. Only a traditional dictionary has them.
    fold: Option<Sec<u16>>, /** Words that have a simplified form as well: which ones, and where it is in the text after them. */ shown_last: Option<(Sec<u32>, Sec<u32>, Sec<u16>)>,
    /// More words from files of their own: the pack, so that data under another licence never mixes with this one, and the
    /// words the user imported.
    extra: [Option<Box<ZhDict>>; 2],
}

/// Where a row is, for those who come back to it.
#[derive(Clone, Copy, Default, Debug)]
pub struct RowAt { pub(crate) from: u32, pub(crate) to: u32, pub bo: f32 }
/// Triples: which pairs have some, where in `e` their row begins (24 bits) with what it leaves for the others (8 bits), the rows.
struct Tri { has: Ranked, row: Sec<u32>, e: Sec<u32> }
/// Class interaction matrix: mmap row-major `[g * k + c]` for fixed `g`, transposed `[c * (k + 1) + g]` with neutral column `k` (`100` -> `0.0`) for fixed `c`.
struct Cls { row: Sec<u8>, col: Vec<u8>, least: Vec<f32>, k: usize }
#[inline(always)]
pub(crate) fn search_lm(e: &[u32], lm: u32) -> Option<f32> {
    let mut size = e.len();
    if size == 0 { return None; }
    if size <= 8 {
        for &x in e { let w = x >> 12; if w >= lm { return (w == lm).then_some((x & 0xfff) as f32 * BI_STEP); } }
        return None;
    }
    let hi = lm << 12 | 0xfff;
    let mut base = 0usize;
    while size > 1 {
        let half = size >> 1;
        let mid = base + half;
        base = std::hint::select_unpredictable(e[mid] <= hi, mid, base);
        size -= half;
    }
    let x = e[base];
    if x >> 12 == lm { Some((x & 0xfff) as f32 * BI_STEP) } else { None }
}
#[derive(Clone, Copy)]
pub struct Row<'a> { pub e: &'a [u32], pub bo: f32 }
impl Row<'_> {
    #[inline(always)]
    pub fn find(&self, lm: u32) -> Option<f32> { if lm == LM_NONE { None } else { search_lm(self.e, lm) } }
}

impl ZhDict {
    pub fn new(c: Container) -> io::Result<Self> {
        let lm_more = c.sec::<u32>(b"LMBE").ok();
        let lm_stop = lm_more.as_ref().map_or_else(Vec::new, |m| m.iter().map(|&x| (x & 0xff) as u8).collect());
        let cls = c.sec::<u8>(b"CLSM").ok().and_then(|m| {
            let k = (m.len() as f64).sqrt() as usize;
            if k == 0 || k * k != m.len() { return None; }
            let stride = k + 1;
            let mut col = vec![100u8; k * stride];
            let mut least = vec![0.0f32; k];
            for j in 0..k {
                let mut mn = 100u8;
                let dst = &mut col[j * stride..j * stride + k];
                for g in 0..k { let v = m[g * k + j]; dst[g] = v; if v < mn { mn = v; } }
                least[j] = mn as f32 * CLASS_STEP - CLASS_LEAST;
            }
            Some(Cls { row: m, col, least, k })
        });
        Ok(Self {
            label: c.sec(b"NLAB")?, child: Mono::load(&c, b"NCHB", b"NCHD")?, word: Mono::load(&c, b"NWOB", b"NWOD")?, maxc: c.sec(b"NMAX")?,
            cost: c.sec(b"WCST")?, text: c.sec(b"WTXT")?, level: c.sec(b"LEVL")?,
            lm_has: Ranked::load(&c, b"LHAS", b"LRNK")?, lm_step: if c.sec::<u32>(b"LMI2").is_ok() { 2 } else { 1 }, lm_id: c.sec(b"LMI2").or_else(|_| c.sec(b"LMID"))?, lm_word: c.sec(b"LMWD")?,
            bi_row: c.sec(b"BROW")?, bi_bo: c.sec(b"BBOF")?, bi: c.sec(b"BIGR")?,
            lm_more, lm_stop, cls, tri: match (Ranked::load(&c, b"THAS", b"TRNK"), c.sec(b"TROW"), c.sec(b"TRIG")) { (Ok(has), Ok(row), Ok(e)) => Some(Tri { has, row, e }), _ => None },
            emo_key: c.sec(b"EKEY")?, emo_val: c.sec(b"EVAL")?, astral: c.sec(b"ASTR")?, bos: OnceLock::new(), heads: OnceLock::new(), simple: OnceLock::new(), off: Mono::load(&c, b"WOFB", b"WOFD").ok(), fold: c.sec(b"FOLD").ok(), shown_last: match (c.sec(b"OLDW"), c.sec(b"OLDO"), c.sec(b"OLDT")) { (Ok(w), Ok(o), Ok(t)) if o.len() == w.len() + 1 && o.last().is_some_and(|&x| x as usize <= t.len()) && o.windows(2).all(|x| x[0] <= x[1]) => Some((w, o, t)), _ => None }, c, extra: [None, None],
        })
    }
    pub fn set_pack(&mut self, c: Container) -> io::Result<()> { self.extra[0] = Some(Box::new(Self::new(c)?)); Ok(()) }
    pub fn set_book(&mut self, d: Option<ZhDict>) { self.extra[1] = d.map(Box::new); }
    /// For tools and tests: a dictionary file, with the pack lying next to it if there is one.
    pub fn open(path: &std::path::Path) -> io::Result<Self> { let mut d = Self::new(Container::open(path)?)?; if let (false, Ok(p)) = (d.is_hant(), Container::open(&path.with_file_name("moe.bin"))) { d.set_pack(p)?; } Ok(d) }
    pub fn has_pack(&self) -> bool { self.extra[0].is_some() }
    /// Roots of the tries besides the first.
    pub fn roots(&self) -> impl Iterator<Item = u32> + '_ { [PACK, BOOK].into_iter().zip(&self.extra).filter(|x| x.1.is_some()).map(|x| x.0) }
    /// The file an id belongs to, the id within it, and the bit that turns results back into global ids.
    #[inline(always)]
    fn at(&self, id: u32) -> (&Self, usize, u32) { if id & EXTRA == 0 { (self, id as usize, 0) } else { (self.extra[(id & BOOK != 0) as usize].as_deref().unwrap(), (id & !EXTRA) as usize, id & EXTRA) } }
    pub fn release(&self) { self.c.release(); for p in self.extra.iter().flatten() { p.release(); } }
    pub fn prefetch(&self) { self.c.prefetch(&[b"NLAB", b"NCHB", b"NCHD", b"NWOB", b"NWOD", b"NMAX", b"WCST", b"LEVL", b"LHAS", b"LRNK", b"LMID", b"LMI2", b"LMBE", b"BROW", b"BBOF", b"THAS", b"TRNK", b"TROW"]); for p in self.extra.iter().flatten() { p.prefetch(); } }
    pub fn build_id(&self) -> u32 { self.level[1] ^ self.extra[0].as_ref().map_or(0, |p| p.build_id().rotate_left(7) | 1) ^ self.extra[1].as_ref().map_or(0, |p| p.build_id().rotate_left(13)) }
    pub fn words(&self) -> usize { self.cost.len() }

    /// Children of `node` whose syllable id lies in [lo, hi).
    #[inline]
    pub fn step(&self, node: u32, lo: u16, hi: u16) -> std::ops::Range<u32> {
        let (t, node, bit) = self.at(node); let r = t.child.range(node); let l = &t.label[r.clone()];
        if l.is_empty() { return r.start as u32 | bit..r.start as u32 | bit; }
        if hi == lo + 1 {
            let a = if l.len() <= 8 {
                let mut i = 0; while i < l.len() && l[i] < lo { i += 1; } i
            } else {
                let mut size = l.len(); let mut base = 0;
                while size > 1 { let half = size >> 1; let mid = base + half; base = std::hint::select_unpredictable(l[mid] < lo, mid, base); size -= half; }
                base + (l[base] < lo) as usize
            };
            let b = a + (l.get(a) == Some(&lo)) as usize;
            return (r.start + a) as u32 | bit..(r.start + b) as u32 | bit;
        }
        let a = l.partition_point(|&x| x < lo);
        let b = a + l[a..].partition_point(|&x| x < hi);
        (r.start + a) as u32 | bit..(r.start + b) as u32 | bit
    }
    pub fn children(&self, node: u32) -> std::ops::Range<u32> { let (t, node, bit) = self.at(node); let r = t.child.range(node); r.start as u32 | bit..r.end as u32 | bit }
    #[inline(always)] pub fn label(&self, node: u32) -> u16 { let (t, node, _) = self.at(node); t.label[node] }
    #[inline(always)] pub fn node_words(&self, node: u32) -> std::ops::Range<u32> { let (t, node, bit) = self.at(node); let r = t.word.range(node); r.start as u32 | bit..r.end as u32 | bit }
    /// Cost of the most likely word anywhere below `node`.
    #[inline(always)] pub fn node_best(&self, node: u32) -> f32 { let (t, node, _) = self.at(node); t.maxc[node] as f32 * COST_STEP }
    #[inline(always)] pub fn cost(&self, w: u32) -> f32 { let (t, w, _) = self.at(w); t.cost[w] as f32 * COST_STEP }
    /// (language-model id, cost of this particular reading among all readings of the same text)
    #[inline(always)] pub fn lm_of(&self, w: u32) -> (u32, f32) { if w & EXTRA != 0 { return (LM_NONE, 0.0); } match self.lm_has.get(w as usize) { Some(i) => { let x = self.lm_id[i * self.lm_step]; (x & 0xf_ffff, (x >> 20) as f32 * 0.02) } None => (LM_NONE, 0.0) } }
    /// What the language model knows of a word.
    #[inline(always)] pub fn lw(&self, w: u32) -> Lw {
        if w & EXTRA != 0 { return Lw::only(self.cost(w)); }
        let Some(i) = self.lm_has.get(w as usize) else { return Lw::only(self.cost(w)) };
        if self.lm_step == 2 {
            let at = i * 2; let x = self.lm_id[at]; let y = self.lm_id[at + 1];
            let c = y & 0xffff;
            Lw { lm: x & 0xf_ffff, share: (x >> 20) as f32 * 0.02, alone: (y >> 16) as f32 * BI_STEP, class: if (c as usize) < self.class_count() { c } else { NO_CLASS } }
        } else {
            let x = self.lm_id[i];
            Lw { lm: x & 0xf_ffff, share: (x >> 20) as f32 * 0.02, alone: self.cost(w), class: NO_CLASS }
        }
    }
    /// Like [`ZhDict::lw`], reusing a word cost the caller already read.
    #[inline(always)] pub(crate) fn lw_with(&self, w: u32, uni: f32) -> Lw {
        if w & EXTRA != 0 { return Lw::only(uni); }
        let Some(i) = self.lm_has.get(w as usize) else { return Lw::only(uni) };
        if self.lm_step == 2 {
            let at = i * 2; let x = self.lm_id[at]; let y = self.lm_id[at + 1];
            let c = y & 0xffff;
            Lw { lm: x & 0xf_ffff, share: (x >> 20) as f32 * 0.02, alone: (y >> 16) as f32 * BI_STEP, class: if (c as usize) < self.class_count() { c } else { NO_CLASS } }
        } else {
            let x = self.lm_id[i];
            Lw { lm: x & 0xf_ffff, share: (x >> 20) as f32 * 0.02, alone: uni, class: NO_CLASS }
        }
    }
    pub fn word_of_lm(&self, lm: u32) -> u32 { self.lm_word[lm as usize] }
    /// What stands for a digit in the language model: its last number if that is no word, and the beginning of the text where digits were not counted.
    pub fn digit(&self) -> u32 { if self.lm_word.last() == Some(&u32::MAX) { self.lm_word.len() as u32 - 1 } else { LM_BOS } }

    pub fn depth_of(&self, w: u32) -> usize { let (t, w, _) = self.at(w); t.depth(w as u32) }
    fn depth(&self, w: u32) -> usize { let n = self.level.len() / 2; (1..n).rev().find(|&d| self.level[d * 2] <= w).unwrap_or(1) }
    pub fn text(&self, w: u32) -> &[u16] {
        let (t, w, _) = self.at(w); if let Some(o) = &t.off { return &t.text[o.range(w)]; } let d = t.depth(w as u32); let o = t.level[d * 2 + 1] as usize + (w - t.level[d * 2] as usize) * d;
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
        if w & EXTRA != 0 { let (t, w, _) = self.at(w); return t.key_of(w as u32); }
        // Owner node: last node whose first word is <= w (word ranges are monotone in BFS order).
        let (mut lo, mut hi) = (0usize, self.word.len() - 1);
        while lo + 1 < hi { let m = (lo + hi) / 2; if self.word.get(m) <= w { lo = m } else { hi = m } }
        self.node_key(lo as u32)
    }
    pub fn node_key(&self, n: u32) -> Vec<u16> {
        if n & EXTRA != 0 { let (t, n, _) = self.at(n); return t.node_key(n as u32); }
        let mut n = n as usize; let mut key = vec![];
        while n != 0 {
            key.push(self.label[n]);
            let (mut a, mut b) = (0usize, n);
            while a + 1 < b { let m = (a + b) / 2; if self.child.get(m) as usize <= n { a = m } else { b = m } }
            n = a;
        }
        key.reverse(); key
    }
    pub fn row(&self, lm: u32) -> Row<'_> { self.follow(self.row_at(lm)) }
    pub fn row_at(&self, lm: u32) -> RowAt {
        if lm == LM_NONE || lm as usize + 1 >= self.bi_row.len() { return RowAt::default(); }
        RowAt { from: self.bi_row[lm as usize], to: self.bi_row[lm as usize + 1], bo: self.bi_bo[lm as usize] as f32 * 0.02 }
    }
    #[inline(always)] pub fn follow(&self, r: RowAt) -> Row<'_> { Row { e: &self.bi[r.from as usize..r.to as usize], bo: r.bo } }
    /// The cost of a word in the pairs `from..to`. Most words may begin a text and all that are typed there are looked up in that one
    /// row of 400,000, so for every 64 words in a row it is known where they are.
    #[inline(always)] pub(crate) fn find2(&self, from: u32, to: u32, lm: u32) -> Option<f32> {
        if to - from <= LONG || from != self.bi_row[LM_BOS as usize] { return search_lm(&self.bi[from as usize..to as usize], lm); }
        let at = self.bos.get_or_init(|| { let e = &self.bi[from as usize..to as usize]; let mut i = 0usize;
            (0..=(self.lm_word.len() >> BLOCK) + 1).map(|b| { let k = (b as u64) << (BLOCK + 12); let mut n = 1; while i + n < e.len() && (e[i + n] as u64) < k { n *= 2; } i += e[i..e.len().min(i + n + 1)].partition_point(|&x| (x as u64) < k); from + i as u32 }).collect() });
        let b = (lm >> BLOCK) as usize; search_lm(&self.bi[at[b] as usize..at[b + 1] as usize], lm)
    }
    #[inline(always)] pub(crate) fn tri_slice(&self) -> &[u32] { self.tri.as_ref().map_or(&[], |t| &t.e) }
    /// The class of a word as the first of a pair (`0..k`), or [`NO_CLASS`].
    #[inline(always)] pub fn first_class(&self, lm: u32) -> u32 { match (&self.lm_more, &self.cls) { (Some(m), Some(c)) if lm != LM_NONE && (lm as usize) < m.len() => { let g = m[lm as usize] >> 8; if (g as usize) < c.k { g } else { NO_CLASS } } _ => NO_CLASS } }
    /// Number of word classes in this dictionary, 0 if none.
    #[inline(always)] pub(crate) fn class_count(&self) -> usize { self.cls.as_ref().map_or(0, |c| c.k) }
    /// Contiguous column of `CLSM` for second-class `c`, indexed by first-class `g` (`0..k`, and `k` is neutral `0.0`).
    #[inline(always)] pub(crate) fn class_row(&self, c: u32) -> &[u8] { let cls = self.cls.as_ref().unwrap(); let stride = cls.k + 1; let off = c as usize * stride; &cls.col[off..off + stride] }
    /// What a word of class `c` costs more than on its own after one of class `g`.
    #[inline(always)] pub fn classes(&self, g: u32, c: u32) -> f32 { if g == NO_CLASS || c == NO_CLASS { 0.0 } else { let cls = self.cls.as_ref().unwrap(); cls.row[g as usize * cls.k + c as usize] as f32 * CLASS_STEP - CLASS_LEAST } }
    /// The least that may be after any class.
    #[inline(always)] pub fn class_floor(&self, c: u32) -> f32 { self.cls.as_ref().unwrap().least[c as usize] }
    /// What it costs to end the text after a word.
    #[inline(always)] pub fn stop(&self, lm: u32) -> f32 { if lm == LM_NONE || (lm as usize) >= self.lm_stop.len() { 0.0 } else { self.lm_stop[lm as usize] as f32 * 0.01 } }
    /// Number of the pair, if there is one.
    #[inline] pub fn pair(&self, r: RowAt, lm: u32) -> Option<u32> { if lm == LM_NONE { return None; } let e = &self.bi[r.from as usize..r.to as usize]; let k = lm << 12; let i = e.partition_point(|&x| x < k); e.get(i).filter(|&&x| x >> 12 == lm).map(|_| r.from + i as u32) }
    /// The triples that begin with a pair.
    #[inline] pub fn after(&self, pair: Option<u32>) -> RowAt { match (&self.tri, pair) { (Some(t), Some(p)) => t.has.get(p as usize).map_or(RowAt::default(), |i| { let x = t.row[i]; RowAt { from: x & 0xff_ffff, to: t.row[i + 1] & 0xff_ffff, bo: (x >> 24) as f32 * 0.02 } }), _ => RowAt::default() } }
    /// The cost of a word after the pair of `r`, if the three are a triple that is known.
    #[inline(always)] pub fn find3(&self, r: RowAt, lm: u32) -> Option<f32> { if r.from >= r.to || lm == LM_NONE { None } else { search_lm(&self.tri.as_ref().unwrap().e[r.from as usize..r.to as usize], lm) } }
    /// Exact lookup of (syllables, text).
    pub fn find(&self, syl: &[u16], text: &str) -> Option<u32> {
        let mut buf = String::new();
        [0].into_iter().chain(self.roots()).find_map(|root| {
            let mut n = root; for &s in syl { n = self.step(n, s, s + 1).next()?; }
            self.node_words(n).find(|&w| { buf.clear(); self.push_text(w, &mut buf); buf == text })
        })
    }
    pub fn is_hant(&self) -> bool { self.fold.is_some() }
    /// `text` as a list in simplified characters has it. Only for looking things up: nobody gets to see it.
    pub fn folded<'a>(&self, text: &'a str) -> Cow<'a, str> {
        let Some(f) = &self.fold else { return Cow::Borrowed(text) }; let n = f.len() / 2;
        Cow::Owned(text.encode_utf16().map(|c| { let (mut a, mut b) = (0, n); while a < b { let m = (a + b) / 2; if f[m * 2] < c { a = m + 1 } else { b = m } } if a < n && f[a * 2] == c { f[a * 2 + 1] } else { c } }).map(|c| char::from_u32(c as u32).unwrap_or('\u{fffd}')).collect())
    }
    /// Turns `text`, in simplified characters, into those used here; None where it is not clear which one is meant: 发 is 發 and 髮.
    pub fn unfolded(&self) -> impl Fn(&str) -> Option<String> + '_ {
        let ways = self.fold.as_ref().map(|f| {
            let (a, b, o) = (self.level[2] as usize, self.level[4] as usize, self.level[3] as usize); let mut cost: HashMap<u16, f32> = HashMap::new(); for i in 0..b - a { let c = cost.entry(self.text[o + i]).or_insert(f32::MAX); *c = c.min(self.cost[a + i] as f32 * COST_STEP); }
            let mut m: HashMap<u16, Vec<(f32, u16)>> = HashMap::new(); let mut add = |t: u16, s: u16| if let Some(&c) = cost.get(&t) { let v = m.entry(s).or_default(); if !v.iter().any(|x| x.1 == t) { v.push((c, t)); } };
            for p in f.chunks_exact(2).filter(|p| p[0] != p[1]) { add(p[0], p[1]); add(p[1], p[1]); } for v in m.values_mut() { v.sort_by(|a, b| a.0.total_cmp(&b.0)); } m
        });
        // Twenty times as common is clear enough.
        move |t| { let Some(m) = &ways else { return Some(t.into()) }; let v: Option<Vec<u16>> = t.encode_utf16().map(|c| match m.get(&c).map_or(&[][..], |v| v) { [] => Some(c), [x] => Some(x.1), [x, y, ..] => (x.0 + 3.0 < y.0).then_some(x.1) }).collect(); String::from_utf16(&v?).ok() }
    }
    /// Characters written on their own that are not rare.
    fn known(&self) -> Vec<bool> { let (a, b, o) = (self.level[2] as usize, self.level[4] as usize, self.level[3] as usize); let mut k = vec![false; 1 << 16]; for i in 0..b - a { if self.cost[a + i] as f32 * COST_STEP < RARE { k[self.text[o + i] as usize] = true; } } k }
    /// Simplified ways of writing a word that the sources of the traditional dictionary had. They are not words to the decoder.
    pub fn simplified_forms(&self, w: u32) -> impl Iterator<Item = String> + '_ { self.shown_last.iter().flat_map(move |(id, at, text)| { let a = id.partition_point(|&x| x < w); (a..id.len()).take_while(move |&i| id[i] == w).map(move |i| String::from_utf16_lossy(&text[at[i] as usize..at[i + 1] as usize])) }) }
    /// The simplified characters that have a traditional form, and whether they are used here nevertheless: 后 in 皇后.
    fn simple(&self) -> &[(u16, bool)] { self.simple.get_or_init(|| { let Some(f) = &self.fold else { return vec![] }; let known = self.known(); let mut v: Vec<_> = f.chunks_exact(2).filter(|p| p[0] != p[1]).map(|p| (p[1], known[p[1] as usize])).collect(); v.sort_unstable(); v.dedup(); v }) }
    /// Tells whether a character of `text` is a simplified one that this dictionary does not use: 横 for 橫, though not 台.
    pub fn looks_simplified(&self, text: &str) -> bool { let s = self.simple(); !s.is_empty() && text.encode_utf16().any(|c| s.binary_search_by_key(&c, |x| x.0).is_ok_and(|i| !s[i].1)) }
    /// Tells whether a character of `text` could be a simplified one.
    pub fn doubtful(&self, text: &str) -> bool { let s = self.simple(); text.encode_utf16().any(|c| s.binary_search_by_key(&c, |x| x.0).is_ok()) }
    /// Tells whether words next to each other are together the simplified way of writing another word: 秒 and 表, which is 秒錶.
    /// `parts`: syllables and text of each.
    pub fn miswritten(&self, parts: &[(Vec<u16>, String)]) -> bool {
        (0..parts.len()).any(|a| {
            let (mut key, mut text) = (parts[a].0.clone(), parts[a].1.clone());
            parts[a + 1..].iter().take(3).any(|p| {
                key.extend(&p.0); text += &p.1; if key.len() > 4 || !self.doubtful(&text) { return false; } let mut wrong = false; let mut w = String::new();
                for root in [0].into_iter().chain(self.roots()) { let mut n = root; if !key.iter().all(|&s| self.step(n, s, s + 1).next().map(|x| n = x).is_some()) { continue; } for x in self.node_words(n) { w.clear(); self.push_text(x, &mut w); if w == text { return false; } wrong |= n & EXTRA == 0 && self.folded(&w) == self.folded(&text); } }
                wrong
            })
        })
    }
    /// Tells whether text is in simplified characters where this dictionary writes traditional ones: 双 for 雙, and also 制造 for 製造, though 制 is
    /// right in 制度. A word that is here is always right.
    pub fn simplified(&self) -> impl Fn(&str) -> bool + '_ {
        let tables = self.fold.as_ref().map(|f| {
            let mut simple = vec![false; 1 << 16]; for p in f.chunks_exact(2).filter(|p| p[0] != p[1]) { simple[p[1] as usize] = true; }
            let mut read: HashMap<u16, Vec<u16>> = HashMap::new(); for n in self.children(0) { for w in self.node_words(n) { let v = read.entry(self.text(w)[0]).or_default(); if !v.contains(&self.label(n)) { v.push(self.label(n)); } } }
            (self.known(), simple, read)
        });
        move |t| {
            let Some((known, simple, read)) = &tables else { return false }; let t: Vec<u16> = t.encode_utf16().collect();
            let doubtful: Vec<usize> = (0..t.len()).filter(|&i| simple[t[i] as usize]).collect(); if doubtful.is_empty() { return false; }
            // What stands here as it is, and what does so only in other characters.
            let look = |a: usize, b: usize| -> (bool, bool) {
                let w = &t[a..b]; let Some(r) = w.iter().map(|c| read.get(c)).collect::<Option<Vec<_>>>() else { return (false, false) }; let mut other = false; let mut s = String::new();
                for x in self.spellings(r.into_iter()).into_iter().filter(|n| n & EXTRA == 0).flat_map(|n| self.node_words(n)) { if self.text(x) == w { return (true, false); } if !other { s.clear(); self.push_text(x, &mut s); other = self.folded(&s).encode_utf16().eq(w.iter().copied()); } }
                (false, other)
            };
            doubtful.into_iter().any(|p| { let mut wrong = !known[t[p] as usize]; for a in p.saturating_sub(3)..=p { for b in (p + 1).max(a + 2)..=(a + 4).min(t.len()) { match look(a, b) { (true, _) => return false, (_, o) => wrong |= o } } } wrong })
        }
    }
    /// Tells whether text from elsewhere is in the characters of this dictionary. Only the traditional one minds: it leaves 国 and 软 alone.
    pub fn writes(&self) -> impl Fn(&str) -> bool + '_ {
        let known = self.is_hant().then(|| (self.known(), self.simplified()));
        move |t| known.as_ref().is_none_or(|(k, simplified)| t.encode_utf16().all(|c| k[c as usize] || !(0x3400..0xA000).contains(&c)) && !simplified(t))
    }
    /// Every reading of a character, from the words that are just this character.
    pub fn readings(&self, c: u16) -> Vec<u16> {
        let (a, b, o) = (self.level[2] as usize, self.level.get(4).map_or(self.cost.len(), |&x| x as usize), self.level[3] as usize);
        let mut v: Vec<u16> = self.text[o..o + b - a].iter().enumerate().filter(|x| *x.1 == c).map(|(i, _)| self.key_of((a + i) as u32)[0]).collect(); v.sort_unstable(); v.dedup(); v
    }
    /// Nodes that could spell `text`, in both tries. Not all of them have a word with this very text.
    fn spellings<'a>(&self, readings: impl Iterator<Item = &'a Vec<u16>>) -> Vec<u32> {
        let mut at: Vec<u32> = [0].into_iter().chain(self.roots()).collect();
        for r in readings { at = at.iter().flat_map(|&n| r.iter().flat_map(move |&s| self.step(n, s, s + 1))).collect(); if at.is_empty() { break; } }
        at
    }
    /// The likeliest word with exactly this text.
    pub fn word_for(&self, text: &[u16]) -> Option<u32> { self.spellings(text.iter().map(|&c| self.readings(c)).collect::<Vec<_>>().iter()).into_iter().flat_map(|n| self.node_words(n)).filter(|&w| self.text(w) == text).min_by(|&a, &b| self.cost(a).total_cmp(&self.cost(b))) }
    /// Longer words that begin with `text`: (syllables of the rest, word, cost), and the cost of `text` itself. `readings`: of its characters.
    pub fn longer(&self, text: &[u16], readings: &[&Vec<u16>], reach: f32) -> (f32, Vec<(Vec<u16>, u32, f32)>) {
        self.longer_scan(text, readings, reach, 0.0, false)
    }
    /// Like [`ZhDict::longer`], stopping early once remaining buckets cannot reach `min_ratio` of accumulated probability mass.
    pub(crate) fn longer_for(&self, text: &[u16], readings: &[&Vec<u16>], reach: f32, min_ratio: f32) -> (f32, Vec<(Vec<u16>, u32, f32)>) {
        self.longer_scan(text, readings, reach, min_ratio, false)
    }
    /// Whether any longer word begins with `text` within `reach`.
    pub(crate) fn has_longer(&self, text: &[u16], readings: &[&Vec<u16>], reach: f32) -> bool {
        !self.longer_scan(text, readings, reach, 0.0, true).1.is_empty()
    }
    fn longer_scan(&self, text: &[u16], readings: &[&Vec<u16>], reach: f32, min_ratio: f32, first_only: bool) -> (f32, Vec<(Vec<u16>, u32, f32)>) {
        let from = self.spellings(readings.iter().copied());
        let own = from.iter().flat_map(|&n| self.node_words(n)).filter(|&w| self.text(w) == text).map(|w| self.cost(w)).fold(f32::MAX, f32::min);
        let mut limit = if own == f32::MAX { 17.0 } else { own + reach };
        let mut limit_u8 = ((limit / COST_STEP) + 1e-4).clamp(0.0, 255.0) as u8;
        let mut out = vec![];
        if from.is_empty() { return (own, out); }
        let mut sum = if own == f32::MAX { 0.0 } else { (-own).exp() };
        let mut budget = 12000i32;
        // Intrusive FIFO bucket queue indexed by `maxc` (`u8`): O(1) push/pop in exact best-first order, without a BinaryHeap.
        // `way`: (node, parent index, next in bucket, syllables after `text`).
        let mut head = [u32::MAX; 256];
        let mut tail = [u32::MAX; 256];
        let mut way: Vec<(u32, u32, u32, u8)> = Vec::with_capacity(256);
        for n in from {
            let idx = way.len() as u32;
            way.push((n, 0, u32::MAX, 0));
            if head[0] == u32::MAX { head[0] = idx; } else { way[tail[0] as usize].2 = idx; }
            tail[0] = idx;
        }
        let build_key = |way: &[(u32, u32, u32, u8)], mut at: u32| -> Vec<u16> {
            let mut key = Vec::with_capacity(way[at as usize].3 as usize);
            while way[at as usize].3 > 0 { key.push(self.label(way[at as usize].0)); at = way[at as usize].1; }
            key.reverse();
            key
        };
        let mut cur = 0usize;
        while cur <= limit_u8 as usize {
            let i = head[cur];
            if i == u32::MAX { cur += 1; continue; }
            let next = way[i as usize].2;
            head[cur] = next;
            if next == u32::MAX { tail[cur] = u32::MAX; }
            let (n, _, _, k) = way[i as usize];
            let (t, ni, bit) = self.at(n);
            if k > 0 {
                let d = text.len() + k as usize;
                let ws = t.word.range(ni);
                if ws.start < ws.end {
                    let mut key_cache: Option<Vec<u16>> = None;
                    let fast_level = t.off.is_none() && d * 2 + 1 < t.level.len() && ws.start >= t.level[d * 2] as usize && (d * 2 + 2 >= t.level.len() || ws.end <= t.level[d * 2 + 2] as usize);
                    if fast_level {
                        let base_w = t.level[d * 2] as usize;
                        let base_t = t.level[d * 2 + 1] as usize;
                        for w in ws {
                            let mc = t.cost[w];
                            if mc > limit_u8 { break; }
                            let v = mc as f32 * COST_STEP;
                            if v > limit { break; }
                            let off = base_t + (w - base_w) * d;
                            if t.text[off..off + text.len()] == *text {
                                let key = key_cache.get_or_insert_with(|| build_key(&way, i));
                                out.push((key.clone(), w as u32 | bit, v));
                                if first_only { return (own, out); }
                                if min_ratio > 0.0 { sum += (-v).exp(); }
                            }
                        }
                    } else {
                        for w in ws {
                            let mc = t.cost[w];
                            if mc > limit_u8 { break; }
                            let v = mc as f32 * COST_STEP;
                            if v > limit { break; }
                            let wt = if let Some(o) = &t.off { &t.text[o.range(w)] } else { let dd = t.depth(w as u32); let o = t.level[dd * 2 + 1] as usize + (w - t.level[dd * 2] as usize) * dd; &t.text[o..o + dd] };
                            if wt.len() == d && wt.starts_with(text) {
                                let key = key_cache.get_or_insert_with(|| build_key(&way, i));
                                out.push((key.clone(), w as u32 | bit, v));
                                if first_only { return (own, out); }
                                if min_ratio > 0.0 { sum += (-v).exp(); }
                            }
                        }
                    }
                    if min_ratio > 0.0 && sum > 0.0 && key_cache.is_some() {
                        let cap = -(sum * min_ratio).ln();
                        if cap < limit { limit = cap; limit_u8 = ((limit / COST_STEP) + 1e-4).clamp(0.0, 255.0) as u8; }
                    }
                }
            }
            if k < 4 && cur <= limit_u8 as usize {
                let cs = t.child.range(ni);
                let maxc = &t.maxc[cs.clone()];
                for (off, &mc) in maxc.iter().enumerate() {
                    budget -= 1;
                    if mc <= limit_u8 {
                        let b = (mc as usize).max(cur);
                        let idx = way.len() as u32;
                        way.push(((cs.start + off) as u32 | bit, i, u32::MAX, k + 1));
                        if head[b] == u32::MAX { head[b] = idx; } else { way[tail[b] as usize].2 = idx; }
                        tail[b] = idx;
                    }
                }
            }
            if budget < 0 { break; }
        }
        (own, out)
    }
    /// Exact lookup by (syllables, characters): the word and the nodes on the way to it.
    pub fn locate(&self, key: &[u16], text: &[u16]) -> Option<(u32, Vec<u32>)> {
        [0].into_iter().chain(self.roots()).find_map(|root| {
            let mut path = vec![]; let mut n = root; for &s in key { n = self.step(n, s, s + 1).next()?; path.push(n); }
            self.node_words(n).find(|&w| self.text(w) == text).map(|w| (w, path))
        })
    }
    /// Words whose spelling fits a stroke, best first. Their ids are nodes.
    pub fn glide(&self, g: &mut Glider, path: &[(f32, f32)], keys: &crate::glide::Keys, top: usize) -> Vec<Hit> { g.decode(self, path, keys, top) }
    /// Emoji attached to a word, as UTF-16 separated by 0.
    pub fn emoji(&self, w: u32) -> impl Iterator<Item = String> + '_ {
        let n = if w & EXTRA == 0 { self.emo_key.len() / 2 } else { 0 }; let (mut lo, mut hi) = (0, n);
        while lo < hi { let m = (lo + hi) / 2; if self.emo_key[m * 2] < w { lo = m + 1 } else { hi = m } }
        let s = if lo < n && self.emo_key[lo * 2] == w { &self.emo_val[self.emo_key[lo * 2 + 1] as usize..] } else { &[][..] };
        let e = s.windows(2).position(|p| p == [0, 0]).unwrap_or(0);
        s[..e].split(|&c| c == 0).filter(|x| !x.is_empty()).map(|x| String::from_utf16_lossy(x)).collect::<Vec<_>>().into_iter()
    }
}

/// Siblings from `lo` to `hi` whose syllables have their first `n` letters in common: letters are read off the syllable trie.
#[derive(Clone, Copy, Debug)]
pub struct Spot { lo: u32, hi: u32, n: u8 }
impl ZhDict {
    /// Groups the syllables of a spot by their next letter.
    fn letters(&self, s: Spot, out: &mut Vec<Next<Spot>>) {
        // Where the syllables end that share so many letters with this one.
        static ENDS: OnceLock<Vec<[u16; 6]>> = OnceLock::new();
        let ends = ENDS.get_or_init(|| SYL.iter().map(|s| std::array::from_fn(|k| crate::pinyin::prefix(&s[..s.len().min(k + 1)]).1)).collect());
        let (t, lo, bit) = self.at(s.lo); let n = s.n as usize; let r = lo..lo + (s.hi - s.lo) as usize; let (labels, bests) = (&t.label[r.clone()], &t.maxc[r]); let mut i = 0;
        while let Some(&l) = labels.get(i) { let end = ends[l as usize][n]; let (a, mut best) = (i, u8::MAX); while i < labels.len() && labels[i] < end { best = best.min(bests[i]); i += 1; }
            out.push(Next { letter: SYL[l as usize].as_bytes()[n] - b'a', place: Spot { lo: (lo + a) as u32 | bit, hi: (lo + i) as u32 | bit, n: s.n + 1 }, best: best as f32 * COST_STEP, after: None }); }
    }
    /// The node that ends with the last letter of a spot. It comes first, because the others go on.
    fn whole(&self, s: Spot) -> Option<u32> { (SYL[self.label(s.lo) as usize].len() == s.n as usize).then_some(s.lo) }
    fn heads(&self) -> &[Next<Spot>] { self.heads.get_or_init(|| { let mut v = vec![]; for r in [0].into_iter().chain(self.roots()) { let c = self.children(r); if c.start < c.end { self.letters(Spot { lo: c.start, hi: c.end, n: 0 }, &mut v); } } v }) }
}
impl Lexicon for ZhDict {
    type Place = Spot;
    fn begin(&self, out: &mut Vec<Next<Spot>>) { out.extend_from_slice(self.heads()); }
    fn follow(&self, s: Spot, out: &mut Vec<Next<Spot>>) {
        let Some(n) = self.whole(s) else { return self.letters(s, out) };
        if s.lo + 1 < s.hi { self.letters(Spot { lo: s.lo + 1, ..s }, out); } let c = self.children(n); if c.start < c.end { self.letters(Spot { lo: c.start, hi: c.end, n: 0 }, out); }
        if let Some(e) = self.end(s) { out.extend(self.heads().iter().map(|h| Next { after: Some((e.0, e.1 + CHAIN)), ..*h })); }
    }
    fn end(&self, s: Spot) -> Option<(u32, f32)> { let n = self.whole(s)?; let w = self.node_words(n); (w.start < w.end).then(|| (n, self.cost(w.start))) }
    fn link(&self, before: u32, word: u32) -> f32 {
        let (a, b) = (self.node_words(before).start, self.node_words(word).start); let (la, lb) = (self.lm_of(a).0, self.lm_of(b)); if la == LM_NONE || lb.0 == LM_NONE { return 0.0; }
        ZhDict::follow(self, self.row_at(la)).find(lb.0).map_or(0.0, |p| (p + lb.1 - self.cost(b)).min(0.0))
    }
    fn key(&self, ids: &[u32]) -> Vec<u16> { ids.iter().flat_map(|&n| self.node_key(n)).collect() }
    fn pairs(&self) -> &[u32; 26] {
        static P: OnceLock<[u32; 26]> = OnceLock::new();
        P.get_or_init(|| { let mut p = [0; 26]; let at = |c: u8| (c - b'a') as usize; let first = SYL.iter().fold(0, |m, s| m | 1 << at(s.as_bytes()[0])); for s in SYL { let b = s.as_bytes(); for w in b.windows(2) { p[at(w[0])] |= 1 << at(w[1]); } p[at(b[b.len() - 1])] |= first; } p })
    }
}

/// Writing what the rest of this file reads.
pub mod build {
    use super::COST_STEP;
    use crate::bin::{Mono, Ranked, Writer};
    use std::collections::HashMap;

    /// What the bigram model contributes to a file; packs and books have none.
    pub struct Lm { pub n: usize, pub row: Vec<u32>, pub bo: Vec<u8>, pub bi: Vec<u32> }
    impl Lm { pub fn none() -> Self { Self { n: 1, row: vec![0, 0], bo: vec![0], bi: vec![] } } }
    pub struct E { pub key: Vec<u16>, pub text: Vec<u16>, pub cost: f32, pub lm: u32, pub share: f32 }

    /// Lay out a dictionary. `id`: words may differ in length from their readings, so every word gets an offset, and the file this id.
    pub fn emit(mut es: Vec<E>, astral: Vec<u32>, lm: Lm, emoji: &str, id: Option<u32>) -> Writer {
        es.sort_by(|a, b| a.key.cmp(&b.key).then(a.cost.total_cmp(&b.cost)));

        // Breadth-first trie: siblings are adjacent and every level's words have the same length.
        let (mut label, mut child, mut word) = (vec![0u16], vec![], vec![]);
        let (mut order_w, mut level): (Vec<usize>, Vec<u32>) = (vec![], vec![0, 0]);
        let mut q: Vec<(usize, usize, usize)> = vec![(0, es.len(), 0)]; let (mut i, mut cur, mut text_len) = (0, 0, 0u32);
        while i < q.len() {
            let (lo, hi, d) = q[i];
            while cur < d { cur += 1; level.extend([order_w.len() as u32, text_len]); }
            child.push(q.len() as u32); word.push(order_w.len() as u32);
            let mut p = lo; while p < hi && es[p].key.len() == d { order_w.push(p); text_len += d as u32; p += 1; }
            while p < hi { let s = es[p].key[d]; let e = p + es[p..hi].partition_point(|x| x.key[d] == s); q.push((p, e, d + 1)); label.push(s); p = e; }
            i += 1;
        }
        child.push(q.len() as u32); word.push(order_w.len() as u32);
        let quant = |c: f32| (c / COST_STEP).round().clamp(0.0, 255.0) as u8;
        let cost: Vec<u8> = order_w.iter().map(|&i| quant(es[i].cost)).collect();
        let mut maxc = vec![255u8; q.len()];
        for n in (0..q.len()).rev() { let mut b = 255; for w in word[n]..word[n + 1] { b = b.min(cost[w as usize]); } for c in child[n]..child[n + 1] { b = b.min(maxc[c as usize]); } maxc[n] = b; }
        let text: Vec<u16> = order_w.iter().flat_map(|&i| es[i].text.iter().copied()).collect();

        let (lhas, lrnk) = Ranked::encode(cost.len(), (0..cost.len()).filter(|&w| es[order_w[w]].lm != u32::MAX));
        let lmids: Vec<u32> = order_w.iter().map(|&i| &es[i]).filter(|e| e.lm != u32::MAX).map(|e| e.lm | ((e.share / 0.02).round().min(4095.0) as u32) << 20).collect();
        let mut lmwd = vec![0u32; lm.n]; let mut best = vec![f32::MAX; lm.n];
        for (w, &i) in order_w.iter().enumerate() { let e = &es[i]; if e.lm != u32::MAX && e.share < best[e.lm as usize] { best[e.lm as usize] = e.share; lmwd[e.lm as usize] = w as u32; } }

        // ---- emoji
        let mut emo: Vec<(u32, Vec<u16>)> = vec![]; 
        let mut m: HashMap<Vec<u16>, Vec<u16>> = HashMap::new();
        for l in emoji.lines() { let Some((w, v)) = l.split_once('\t') else { continue }; let mut o = vec![]; for e in v.split(' ').skip(1) { o.extend(e.encode_utf16()); o.push(0); } o.push(0); m.insert(w.encode_utf16().collect(), o); }
        for (w, &i) in order_w.iter().enumerate() { if let Some(o) = m.get(&es[i].text) { if es[i].share < 1.0 { emo.push((w as u32, o.clone())); } } }
        let (mut ek, mut ev) = (vec![], vec![]); for (w, o) in emo { ek.extend([w, ev.len() as u32]); ev.extend(o); } ev.extend([0, 0]);

        let mut wr = Writer::default();
        let (a, b) = Mono::encode(&child); wr.add(b"NLAB", &label); wr.add(b"NCHB", &a); wr.add(b"NCHD", &b);
        let (a, b) = Mono::encode(&word); wr.add(b"NWOB", &a); wr.add(b"NWOD", &b); wr.add(b"NMAX", &maxc);
        wr.add(b"WCST", &cost); wr.add(b"WTXT", &text); wr.add(b"ASTR", &astral);
        wr.add(b"LHAS", &lhas); wr.add(b"LRNK", &lrnk); wr.add(b"LMID", &lmids); wr.add(b"LMWD", &lmwd);
        wr.add(b"BROW", &lm.row); wr.add(b"BBOF", &lm.bo); wr.add(b"BIGR", &lm.bi); wr.add(b"EKEY", &ek); wr.add(b"EVAL", &ev);
        if id.is_some() { let mut off = vec![0u32]; for &i in &order_w { off.push(off.last().unwrap() + es[i].text.len() as u32); } let (a, b) = Mono::encode(&off); wr.add(b"WOFB", &a); wr.add(b"WOFD", &b); }
        level[1] = id.unwrap_or_else(|| wr.id()); wr.add(b"LEVL", &level); wr
    }
}

#[cfg(test)]
mod tests {
    use super::{build::{emit, Lm, E}, ZhDict}; use crate::bin::Container;
    /// Every word is found in the long row where it is without the table. Needs the dictionaries, see tests/session.rs.
    #[test] fn beginnings_of_a_text() {
        let Some(d) = std::env::var_os("TYPEMORE_DICT") else { return }; let d = ZhDict::open(&std::path::Path::new(&d).join("zh.bin")).unwrap();
        let r = d.row_at(super::LM_BOS); assert!(r.to - r.from > super::LONG); for lm in 0..d.lm_word.len() as u32 { assert_eq!(d.find2(r.from, r.to, lm), d.follow(r).find(lm), "{lm}"); }
    }
    /// Learned words find theirs by its place as long as the number is the same.
    #[test] fn another_dictionary_has_another_number() {
        let make = |w: &[(&str, f32)]| { let v = w.iter().map(|(t, c)| E { key: vec![5, 9], text: t.encode_utf16().collect(), cost: *c, lm: u32::MAX, share: 0.0 }).collect(); ZhDict::new(Container::from_bytes(&emit(v, vec![], Lm::none(), "", None).to_bytes()).unwrap()).unwrap() };
        let (a, b, c) = (make(&[("公鸡", 12.0), ("攻击", 9.0)]), make(&[("公鸡", 8.0), ("攻击", 9.0)]), make(&[("公鸡", 12.0), ("攻击", 9.0)])); assert_ne!(a.find(&[5, 9], "攻击"), b.find(&[5, 9], "攻击"));
        assert_ne!(a.build_id(), b.build_id()); assert_eq!(a.build_id(), c.build_id());
    }
}
