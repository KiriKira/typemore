//! Japanese dictionary built from Mozc's open-source data (BSD): kana trie, entries with left/right
//! part-of-speech ids and costs, and the connection matrix (deduplicated rows, 8-bit costs).
use crate::bin::{Container, Mono, Sec};
use std::io;

pub const CONN_STEP: i32 = 64;
pub const BEST_STEP: i32 = 64;
pub const KATA: u16 = 0xE000;

/// Set in node and entry ids that belong to the words the user imported, which have a trie of their own.
pub const BOOK: u32 = 1 << 29;

pub struct JaDict {
    c: Container,
    chars: Sec<u16>, label: Sec<u8>, child: Mono, ent: Mono, best: Sec<u8>,
    pos: Sec<u16>, cost: Sec<u16>, val: Mono, text: Sec<u16>, pair: Sec<u16>,
    crow: Sec<u16>, conn: Sec<u8>, n: usize, meta: Sec<u32>,
    book: Option<Box<JaDict>>,
}
impl JaDict {
    pub fn new(c: Container) -> io::Result<Self> {
        let crow: Sec<u16> = c.sec(b"CROW")?; let n = crow.len();
        Ok(Self { chars: c.sec(b"CHRS")?, label: c.sec(b"NLAB")?, child: Mono::load(&c, b"NCHB", b"NCHD")?, ent: Mono::load(&c, b"NENB", b"NEND")?, best: c.sec(b"NMAX")?,
            pos: c.sec(b"EPOS")?, cost: c.sec(b"ECST")?, val: Mono::load(&c, b"EVLB", b"EVLD")?, text: c.sec(b"ETXT")?, pair: c.sec(b"PAIR")?, crow, conn: c.sec(b"CONN")?, n, meta: c.sec(b"META")?, c, book: None })
    }
    pub fn set_book(&mut self, d: Option<JaDict>) { self.book = d.map(Box::new); }
    /// Root of the imported words.
    pub fn book(&self) -> Option<u32> { self.book.as_ref().map(|_| BOOK) }
    pub fn chars(&self) -> &[u16] { &self.chars }
    /// The dictionary an id belongs to, the id within it, and the bit that turns results back into global ids.
    #[inline(always)] fn at(&self, id: u32) -> (&Self, usize, u32) { if id & BOOK == 0 { (self, id as usize, 0) } else { (self.book.as_deref().unwrap(), (id ^ BOOK) as usize, BOOK) } }
    pub fn release(&self) { self.c.release(); if let Some(b) = &self.book { b.release(); } }
    pub fn prefetch(&self) { self.c.prefetch(&[b"NLAB", b"NCHB", b"NCHD", b"NENB", b"NEND", b"EPOS", b"ECST", b"CROW", b"CONN", b"PAIR"]); }
    pub fn build_id(&self) -> u32 { self.meta[0] ^ self.book.as_ref().map_or(0, |b| b.meta[0].rotate_left(13)) }
    pub fn code(&self, c: char) -> Option<u8> { let c = u16::try_from(c as u32).ok()?; self.chars.binary_search(&c).ok().map(|i| i as u8) }
    pub fn char_of(&self, node: u32) -> char { { let (t, n, _) = self.at(node); char::from_u32(self.chars[t.label[n] as usize] as u32) }.unwrap_or('?') }
    #[inline] pub fn step(&self, node: u32, code: u8) -> Option<u32> { let (t, n, bit) = self.at(node); let r = t.child.range(n); t.label[r.clone()].binary_search(&code).ok().map(|i| (r.start + i) as u32 | bit) }
    #[inline] pub fn children(&self, node: u32) -> std::ops::Range<u32> { let (t, n, bit) = self.at(node); let r = t.child.range(n); r.start as u32 | bit..r.end as u32 | bit }
    #[inline] pub fn entries(&self, node: u32) -> std::ops::Range<u32> { let (t, n, bit) = self.at(node); let r = t.ent.range(n); r.start as u32 | bit..r.end as u32 | bit }
    #[inline] pub fn node_best(&self, node: u32) -> i32 { let (t, n, _) = self.at(node); t.best[n] as i32 * BEST_STEP }
    #[inline] pub fn cost(&self, e: u32) -> i32 { let (t, e, _) = self.at(e); t.cost[e] as i32 }
    #[inline] pub fn ids(&self, e: u32) -> (u16, u16) { let (t, e, _) = self.at(e); let p = t.pos[e] as usize * 2; (t.pair[p], t.pair[p + 1]) }
    #[inline(always)] pub fn conn(&self, rid: u16, lid: u16) -> i32 { self.conn[self.crow[rid as usize] as usize * self.n + lid as usize] as i32 * CONN_STEP }
    /// Surface form; hiragana and katakana spellings of the key are not stored.
    pub fn push_text(&self, e: u32, key: &[char], out: &mut String) {
        let (d, e, _) = self.at(e); let t = &d.text[d.val.range(e)];
        match t { [] => out.extend(key), [KATA] => out.push_str(&crate::romaji::to_katakana(&key.iter().collect::<String>())), _ => out.push_str(&String::from_utf16_lossy(t)) }
    }
    pub fn find(&self, key: &[char], text: &str) -> Option<u32> {
        let mut b = String::new();
        [0].into_iter().chain(self.book()).find_map(|root| {
            let mut n = root; for &c in key { n = self.step(n, self.code(c)?)?; }
            self.entries(n).find(|&e| { b.clear(); self.push_text(e, key, &mut b); b == text })
        })
    }
}

/// Writing what the rest of this file reads.
pub mod build {
    use super::{BEST_STEP, KATA};
    use crate::{bin::{Mono, Writer}, romaji::to_katakana};
    use std::collections::BTreeMap;

    /// Reading in letters of `chars`, left id, right id, cost, word, reading.
    pub type Row = (Vec<u8>, u16, u16, u16, String, Vec<char>);
    pub fn emit(mut rows: Vec<Row>, chars: &[u16], crow: &[u16], conn: &[u8], id: Option<u32>) -> Writer {
        rows.sort_by(|a, b| a.0.cmp(&b.0).then(a.3.cmp(&b.3)));
        let (mut label, mut child, mut ent, mut order) = (vec![0u8], vec![], vec![], vec![]); let mut q = vec![(0usize, rows.len(), 0usize)]; let mut i = 0;
        while i < q.len() {
            let (lo, hi, d) = q[i]; child.push(q.len() as u32); ent.push(order.len() as u32); let mut p = lo;
            while p < hi && rows[p].0.len() == d { order.push(p); p += 1; }
            while p < hi { let s = rows[p].0[d]; let e = p + rows[p..hi].partition_point(|x| x.0[d] == s); q.push((p, e, d + 1)); label.push(s); p = e; }
            i += 1;
        }
        child.push(q.len() as u32); ent.push(order.len() as u32);
        let mut best = vec![255u8; q.len()];
        for n in (0..q.len()).rev() { let mut b = 255; if ent[n] < ent[n + 1] { b = (rows[order[ent[n] as usize]].3 as i32 / BEST_STEP).min(255) as u8; } for c in child[n]..child[n + 1] { b = b.min(best[c as usize]); } best[n] = b; }
        let mut pairs: BTreeMap<(u16, u16), u16> = BTreeMap::new(); for r in &rows { pairs.insert((r.1, r.2), 0); } for (i, v) in pairs.values_mut().enumerate() { *v = u16::try_from(i).unwrap(); }
        let (mut pos, mut cost, mut val, mut text) = (vec![], vec![], vec![0u32], Vec::<u16>::new());
        for &o in &order { let r = &rows[o]; pos.push(pairs[&(r.1, r.2)]); cost.push(r.3); let k: String = r.5.iter().collect(); if r.4 == k {} else if r.4 == to_katakana(&k) { text.push(KATA); } else { text.extend(r.4.encode_utf16()); } val.push(text.len() as u32); }
        let mut w = Writer::default(); let pv: Vec<u16> = pairs.keys().flat_map(|p| [p.0, p.1]).collect();
        w.add(b"CHRS", chars); w.add(b"NLAB", &label); let (a, b) = Mono::encode(&child); w.add(b"NCHB", &a); w.add(b"NCHD", &b); let (a, b) = Mono::encode(&ent); w.add(b"NENB", &a); w.add(b"NEND", &b); w.add(b"NMAX", &best);
        w.add(b"EPOS", &pos); w.add(b"ECST", &cost); let (a, b) = Mono::encode(&val); w.add(b"EVLB", &a); w.add(b"EVLD", &b); w.add(b"ETXT", &text); w.add(b"PAIR", &pv); w.add(b"CROW", crow); w.add(b"CONN", conn); w.add(b"META", &[id.unwrap_or(text.len() as u32 ^ (order.len() as u32) << 8)]);
        w
    }
}
