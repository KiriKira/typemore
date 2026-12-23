//! Japanese dictionary built from Mozc's open-source data (BSD): kana trie, entries with left/right
//! part-of-speech ids and costs, and the connection matrix (deduplicated rows, 8-bit costs).
use crate::bin::{Container, Mono, Sec};
use std::io;

pub const CONN_STEP: i32 = 64;
pub const BEST_STEP: i32 = 64;
pub const KATA: u16 = 0xE000;

pub struct JaDict {
    c: Container,
    chars: Sec<u16>, label: Sec<u8>, child: Mono, ent: Mono, best: Sec<u8>,
    pos: Sec<u16>, cost: Sec<u16>, val: Mono, text: Sec<u16>, pair: Sec<u16>,
    crow: Sec<u16>, conn: Sec<u8>, n: usize, meta: Sec<u32>,
}
impl JaDict {
    pub fn new(c: Container) -> io::Result<Self> {
        let crow: Sec<u16> = c.sec(b"CROW")?; let n = crow.len();
        Ok(Self { chars: c.sec(b"CHRS")?, label: c.sec(b"NLAB")?, child: Mono::load(&c, b"NCHB", b"NCHD")?, ent: Mono::load(&c, b"NENB", b"NEND")?, best: c.sec(b"NMAX")?,
            pos: c.sec(b"EPOS")?, cost: c.sec(b"ECST")?, val: Mono::load(&c, b"EVLB", b"EVLD")?, text: c.sec(b"ETXT")?, pair: c.sec(b"PAIR")?, crow, conn: c.sec(b"CONN")?, n, meta: c.sec(b"META")?, c })
    }
    pub fn release(&self) { self.c.release(); }
    pub fn prefetch(&self) { self.c.prefetch(&[b"NLAB", b"NCHB", b"NCHD", b"NENB", b"NEND", b"EPOS", b"ECST", b"CROW", b"CONN", b"PAIR"]); }
    pub fn build_id(&self) -> u32 { self.meta[0] }
    pub fn code(&self, c: char) -> Option<u8> { let c = u16::try_from(c as u32).ok()?; self.chars.binary_search(&c).ok().map(|i| i as u8) }
    pub fn char_of(&self, node: u32) -> char { char::from_u32(self.chars[self.label[node as usize] as usize] as u32).unwrap_or('?') }
    #[inline] pub fn step(&self, node: u32, code: u8) -> Option<u32> { let r = self.child.range(node as usize); self.label[r.clone()].binary_search(&code).ok().map(|i| (r.start + i) as u32) }
    #[inline] pub fn children(&self, node: u32) -> std::ops::Range<u32> { let r = self.child.range(node as usize); r.start as u32..r.end as u32 }
    #[inline] pub fn entries(&self, node: u32) -> std::ops::Range<u32> { let r = self.ent.range(node as usize); r.start as u32..r.end as u32 }
    #[inline] pub fn node_best(&self, node: u32) -> i32 { self.best[node as usize] as i32 * BEST_STEP }
    #[inline] pub fn cost(&self, e: u32) -> i32 { self.cost[e as usize] as i32 }
    #[inline] pub fn ids(&self, e: u32) -> (u16, u16) { let p = self.pos[e as usize] as usize * 2; (self.pair[p], self.pair[p + 1]) }
    #[inline(always)] pub fn conn(&self, rid: u16, lid: u16) -> i32 { self.conn[self.crow[rid as usize] as usize * self.n + lid as usize] as i32 * CONN_STEP }
    /// Surface form; hiragana and katakana spellings of the key are not stored.
    pub fn push_text(&self, e: u32, key: &[char], out: &mut String) {
        let t = &self.text[self.val.range(e as usize)];
        match t { [] => out.extend(key), [KATA] => out.push_str(&crate::romaji::to_katakana(&key.iter().collect::<String>())), _ => out.push_str(&String::from_utf16_lossy(t)) }
    }
    pub fn find(&self, key: &[char], text: &str) -> Option<u32> {
        let mut n = 0; for &c in key { n = self.step(n, self.code(c)?)?; }
        let mut b = String::new(); self.entries(n).find(|&e| { b.clear(); self.push_text(e, key, &mut b); b == text })
    }
}
