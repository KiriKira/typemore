//! What the engine learns on device: words, phrases and word pairs with exponential decay, used as a
//! cache language model mixed into the static one. Bounded in size, written as one small snapshot.
use std::{collections::HashMap, fs, hash::{BuildHasherDefault, Hasher}, io::{self, Write}, path::Path};

#[derive(Default, Clone)]
pub struct Fx(u64);
impl Hasher for Fx {
    fn finish(&self) -> u64 { self.0 }
    fn write(&mut self, b: &[u8]) { for &x in b { self.write_u32(x as u32); } }
    fn write_u32(&mut self, x: u32) { self.0 = (self.0.rotate_left(5) ^ x as u64).wrapping_mul(0x517cc1b727220a95); }
    fn write_u64(&mut self, x: u64) { self.0 = (self.0.rotate_left(5) ^ x).wrapping_mul(0x517cc1b727220a95); }
}
pub type FxMap<K, V> = HashMap<K, V, BuildHasherDefault<Fx>>;

pub const NONE: u32 = u32::MAX;
const HALF_LIFE: f32 = 3000.0;
const MAX_WORDS: usize = 24_000;
const MAX_NEXT: usize = 24;
const MAGIC: &[u8; 8] = b"TMDUSR01";

#[derive(Clone)]
pub struct Word { pub text: Box<str>, pub key: Box<[u16]>, pub sid: u32, count: f32, last: u32 }
#[derive(Clone, Copy)]
struct Next { w: u32, count: f32, last: u32 }

#[derive(Default)]
pub struct User {
    words: Vec<Word>,
    order: Vec<u32>,              // indices sorted by (key, idx)
    first: Vec<u32>,              // order offset per first key unit
    sid: FxMap<u32, u32>,
    next: FxMap<u32, Vec<Next>>,
    blocked: std::collections::HashSet<Box<str>>,
    tick: u32, total: f32, total_at: u32, dirty: bool,
}

#[inline] fn decay(c: f32, dt: u32) -> f32 { if dt == 0 { c } else { c * (-(dt as f32) / HALF_LIFE).exp2() } }

impl User {
    pub fn len(&self) -> usize { self.words.len() }
    pub fn is_empty(&self) -> bool { self.words.is_empty() }
    pub fn is_dirty(&self) -> bool { self.dirty }
    #[inline] pub fn word(&self, i: u32) -> &Word { &self.words[i as usize] }
    #[inline] pub fn by_sid(&self, sid: u32) -> u32 { self.sid.get(&sid).copied().unwrap_or(NONE) }
    pub fn has_blocked(&self) -> bool { !self.blocked.is_empty() }
    pub fn is_blocked(&self, t: &str) -> bool { !self.blocked.is_empty() && self.blocked.contains(t) }
    #[inline] pub fn eff(&self, i: u32) -> f32 { let w = &self.words[i as usize]; decay(w.count, self.tick - w.last) }
    fn total(&self) -> f32 { decay(self.total, self.tick - self.total_at) }
    #[inline] pub fn p_uni(&self, i: u32) -> f32 { self.eff(i) / (self.total() + 60.0) }
    #[inline] pub fn p_bi(&self, prev: u32, i: u32) -> f32 {
        if prev == NONE { return 0.0; }
        let Some(v) = self.next.get(&prev) else { return 0.0 };
        match v.iter().find(|n| n.w == i) { Some(n) => { let c = decay(n.count, self.tick - n.last); c / (self.eff(prev).max(c) + 1.0) } None => 0.0 }
    }
    pub fn nexts(&self, prev: u32) -> Vec<(u32, f32)> {
        let Some(v) = self.next.get(&prev) else { return vec![] };
        let mut r: Vec<_> = v.iter().map(|n| (n.w, decay(n.count, self.tick - n.last))).filter(|n| n.1 > 0.2).collect();
        r.sort_by(|a, b| b.1.total_cmp(&a.1)); r
    }

    fn reindex(&mut self) {
        let w = &self.words;
        self.order = (0..w.len() as u32).collect();
        self.order.sort_unstable_by(|&a, &b| w[a as usize].key.cmp(&w[b as usize].key).then(a.cmp(&b)));
        self.sid = w.iter().enumerate().filter(|(_, x)| x.sid != NONE).map(|(i, x)| (x.sid, i as u32)).collect();
        self.index_first();
    }
    fn index_first(&mut self) {
        let max = self.order.last().map_or(0, |&i| self.words[i as usize].key[0] as usize);
        self.first.clear(); self.first.resize(max + 2, 0);
        for &i in &self.order { self.first[self.words[i as usize].key[0] as usize + 1] += 1; }
        for i in 1..self.first.len() { self.first[i] += self.first[i - 1]; }
    }
    pub fn root(&self) -> (u32, u32) { (0, self.order.len() as u32) }
    /// Narrow an `order` range (all sharing `depth` key units) to those whose next unit is in [lo, hi).
    #[inline]
    pub fn step(&self, r: (u32, u32), depth: usize, lo: u16, hi: u16) -> (u32, u32) {
        if r.0 >= r.1 { return (0, 0); }
        if depth == 0 { let f = |x: u16| self.first[(x as usize).min(self.first.len() - 1)]; return (f(lo), f(hi)); }
        let s = &self.order[r.0 as usize..r.1 as usize];
        let at = |i: &u32| self.words[*i as usize].key.get(depth).map_or(-1, |&x| x as i32);
        let a = s.partition_point(|i| at(i) < lo as i32); let b = a + s[a..].partition_point(|i| at(i) < hi as i32);
        (r.0 + a as u32, r.0 + b as u32)
    }
    #[inline] pub fn at(&self, order_pos: u32) -> u32 { self.order[order_pos as usize] }
    #[inline] pub fn key_at(&self, order_pos: u32, depth: usize) -> Option<u16> { self.words[self.at(order_pos) as usize].key.get(depth).copied() }

    pub fn find(&self, key: &[u16], text: &str) -> u32 {
        let s = self.order.partition_point(|&i| *self.words[i as usize].key < *key);
        self.order[s..].iter().take_while(|&&i| *self.words[i as usize].key == *key).find(|&&i| &*self.words[i as usize].text == text).copied().unwrap_or(NONE)
    }

    /// Record one use. `weight` > 1 when the user had to go looking for the word.
    pub fn observe(&mut self, prev: u32, key: &[u16], text: &str, sid: u32, weight: f32) -> u32 {
        if key.is_empty() || text.is_empty() { return NONE; }
        self.blocked.remove(text);
        let mut i = self.find(key, text);
        if i == NONE {
            i = self.words.len() as u32;
            let pos = self.order.partition_point(|&o| *self.words[o as usize].key <= *key);
            self.words.push(Word { text: text.into(), key: key.into(), sid, count: 0.0, last: self.tick });
            self.order.insert(pos, i);
            if sid != NONE { self.sid.insert(sid, i); }
            let k = key[0] as usize;
            if self.first.len() < k + 2 { let l = self.first.last().copied().unwrap_or(0); self.first.resize(k + 2, l); }
            for f in &mut self.first[k + 1..] { *f += 1; }
        }
        self.tick += 1; self.dirty = true;
        self.total = self.total() + weight; self.total_at = self.tick;
        let c = self.eff(i) + weight; let w = &mut self.words[i as usize]; w.count = c; w.last = self.tick;
        if prev != NONE {
            let t = self.tick; let v = self.next.entry(prev).or_default();
            match v.iter_mut().find(|n| n.w == i) {
                Some(n) => { n.count = decay(n.count, t - n.last) + 1.0; n.last = t; }
                None => {
                    if v.len() >= MAX_NEXT { let k = v.iter().enumerate().min_by(|a, b| decay(a.1.count, t - a.1.last).total_cmp(&decay(b.1.count, t - b.1.last))).unwrap().0; v.swap_remove(k); }
                    v.push(Next { w: i, count: 1.0, last: t });
                }
            }
        }
        i
    }
    /// Look all words up again after the dictionaries behind them changed.
    pub fn relink(&mut self, resolve: impl Fn(&[u16], &str) -> u32) { for w in &mut self.words { w.sid = resolve(&w.key, &w.text); } self.sid = self.words.iter().enumerate().filter(|(_, x)| x.sid != NONE).map(|(i, x)| (x.sid, i as u32)).collect(); if !self.words.is_empty() { self.dirty = true; } }
    /// Take in words used elsewhere, with how often. They count as used just now, but no more than a few dozen times.
    pub fn merge(&mut self, es: Vec<(Vec<u16>, String, u32, f32)>) {
        let at: std::collections::HashMap<(Box<[u16]>, Box<str>), usize> = self.words.iter().enumerate().map(|(i, w)| ((w.key.clone(), w.text.clone()), i)).collect(); let mut sum = self.total(); let mut fresh: std::collections::HashMap<(Box<[u16]>, Box<str>), usize> = Default::default();
        for (key, text, sid, n) in es {
            if key.is_empty() || key.len() > 255 || text.is_empty() || text.len() > 1000 || !n.is_finite() || n <= 0.0 { continue; } let n = n.min(40.0); self.blocked.remove(text.as_str());
            let k = (key.into_boxed_slice(), text.into_boxed_str());
            match at.get(&k).or(fresh.get(&k)).copied() {
                Some(i) => { let had = self.eff(i as u32); let c = had.max(n); sum += c - had; let w = &mut self.words[i]; w.count = c; w.last = self.tick; }
                None => { sum += n; self.words.push(Word { text: k.1.clone(), key: k.0.clone(), sid, count: n, last: self.tick }); fresh.insert(k, self.words.len() - 1); }
            }
        }
        self.total = sum; self.total_at = self.tick; self.reindex(); self.dirty = true; if self.needs_compaction() { self.compact(); }
    }
    /// Everything learned: key, text, and what is left of its uses.
    pub fn iter(&self) -> impl Iterator<Item = (&[u16], &str, f32)> { (0..self.words.len()).map(|i| (&*self.words[i].key, &*self.words[i].text, self.eff(i as u32))) }
    pub fn needs_compaction(&self) -> bool { self.words.len() > MAX_WORDS }
    /// Drops the least useful quarter once the table is full. Indices change, so call between compositions.
    pub fn compact(&mut self) {
        let mut v: Vec<u32> = (0..self.words.len() as u32).collect();
        v.sort_by(|&a, &b| self.eff(b).total_cmp(&self.eff(a)));
        v.truncate(MAX_WORDS * 3 / 4);
        self.keep(&v);
    }
    fn keep(&mut self, v: &[u32]) {
        let map: FxMap<u32, u32> = v.iter().enumerate().map(|(n, &o)| (o, n as u32)).collect();
        self.words = v.iter().map(|&o| self.words[o as usize].clone()).collect();
        let old = std::mem::take(&mut self.next);
        for (p, ns) in old { if let Some(&p) = map.get(&p) { let n: Vec<_> = ns.into_iter().filter_map(|n| Some(Next { w: *map.get(&n.w)?, ..n })).collect(); if !n.is_empty() { self.next.insert(p, n); } } }
        self.reindex(); self.dirty = true;
    }
    /// "Never suggest this again."
    pub fn forget(&mut self, text: &str) {
        let v: Vec<u32> = (0..self.words.len() as u32).filter(|&i| &*self.words[i as usize].text != text).collect();
        if v.len() != self.words.len() { self.keep(&v); }
        self.blocked.insert(text.into()); self.dirty = true;
    }
    pub fn clear(&mut self) { *self = User { dirty: true, ..Default::default() }; }

    pub fn save(&mut self, path: &Path, dict_id: u32) -> io::Result<()> {
        let mut o: Vec<u8> = Vec::with_capacity(64 + self.words.len() * 40);
        o.extend(MAGIC);
        let u32s = |o: &mut Vec<u8>, x: u32| o.extend(x.to_le_bytes());
        let strs = |o: &mut Vec<u8>, s: &str| { o.extend((s.len() as u16).to_le_bytes()); o.extend(s.as_bytes()); };
        for x in [dict_id, self.tick, self.total.to_bits(), self.total_at, self.words.len() as u32] { u32s(&mut o, x); }
        for w in &self.words { strs(&mut o, &w.text); o.push(w.key.len() as u8); for k in w.key.iter() { o.extend(k.to_le_bytes()); } for x in [w.sid, w.count.to_bits(), w.last] { u32s(&mut o, x); } }
        u32s(&mut o, self.next.len() as u32);
        for (p, v) in &self.next { u32s(&mut o, *p); o.push(v.len() as u8); for n in v { for x in [n.w, n.count.to_bits(), n.last] { u32s(&mut o, x); } } }
        u32s(&mut o, self.blocked.len() as u32);
        for b in &self.blocked { strs(&mut o, b); }
        let sum = o.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3)) as u32; u32s(&mut o, sum);
        let tmp = path.with_extension("tmp");
        { let mut f = fs::File::create(&tmp)?; f.write_all(&o)?; f.sync_data()?; }
        fs::rename(&tmp, path)?; self.dirty = false; Ok(())
    }
    /// `resolve` re-links words to the static dictionary after a dictionary update.
    pub fn load(path: &Path, dict_id: u32, resolve: impl Fn(&[u16], &str) -> u32) -> io::Result<Self> {
        let b = fs::read(path)?; let err = || io::Error::new(io::ErrorKind::InvalidData, "user data damaged");
        if b.len() < 32 || &b[..8] != MAGIC { return Err(err()); }
        let (body, tail) = b.split_at(b.len() - 4);
        let sum = body.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3)) as u32;
        if sum.to_le_bytes() != tail { return Err(err()); }
        let mut p = 8usize;
        let mut take = |n: usize| -> io::Result<&[u8]> { let s = body.get(p..p + n).ok_or_else(err)?; p += n; Ok(s) };
        macro_rules! u32r { () => { u32::from_le_bytes(take(4)?.try_into().unwrap()) } }
        macro_rules! strr { () => {{ let n = u16::from_le_bytes(take(2)?.try_into().unwrap()) as usize; std::str::from_utf8(take(n)?).map_err(|_| err())?.into() }} }
        let mut u = User::default();
        let same = u32r!() == dict_id; u.tick = u32r!(); u.total = f32::from_bits(u32r!()); u.total_at = u32r!();
        let n = u32r!() as usize;
        for _ in 0..n {
            let text: Box<str> = strr!(); let k = take(1)?[0] as usize; let key: Box<[u16]> = take(k * 2)?.chunks(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect();
            let (sid, count, last) = (u32r!(), f32::from_bits(u32r!()), u32r!());
            if key.is_empty() || last > u.tick { return Err(err()); }
            let sid = if same || sid == NONE { sid } else { resolve(&key, &text) };
            u.words.push(Word { text, key, sid, count, last });
        }
        for _ in 0..u32r!() { let pr = u32r!(); let k = take(1)?[0]; let mut v = Vec::with_capacity(k as usize); for _ in 0..k { let x = Next { w: u32r!(), count: f32::from_bits(u32r!()), last: u32r!() }; if x.w as usize >= n || x.last > u.tick { return Err(err()); } v.push(x); } if pr as usize >= n { return Err(err()); } u.next.insert(pr, v); }
        for _ in 0..u32r!() { u.blocked.insert(strr!()); }
        u.reindex(); Ok(u)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn learn_save_load_forget() {
        let mut u = User::default();
        let a = u.observe(NONE, &[3, 5], "ab", 7, 1.0); let b = u.observe(a, &[3, 9], "ac", NONE, 1.0); u.observe(a, &[3, 9], "ac", NONE, 1.0); u.observe(NONE, &[1], "z", NONE, 1.0);
        assert!(u.p_uni(b) > u.p_uni(a)); assert!(u.p_bi(a, b) > 0.5); assert_eq!(u.nexts(a)[0].0, b);
        let r = u.step(u.root(), 0, 3, 4); assert_eq!(r.1 - r.0, 2); let r2 = u.step(r, 1, 9, 10); assert_eq!(&*u.word(u.at(r2.0)).text, "ac");
        let dir = std::env::temp_dir().join(format!("hyt{}", std::process::id())); std::fs::create_dir_all(&dir).unwrap(); let p = dir.join("u.bin");
        u.save(&p, 1).unwrap(); let v = User::load(&p, 2, |_, _| 42).unwrap();
        assert_eq!(v.len(), 3); assert_eq!(v.by_sid(42), v.find(&[3, 5], "ab")); assert!((v.p_uni(b) - u.p_uni(b)).abs() < 1e-6);
        let mut raw = std::fs::read(&p).unwrap(); raw[20] ^= 1; std::fs::write(&p, raw).unwrap(); assert!(User::load(&p, 1, |_, _| NONE).is_err());
        u.forget("ac"); assert!(u.is_blocked("ac")); assert_eq!(u.find(&[3, 9], "ac"), NONE); assert_eq!(u.len(), 2);
        std::fs::remove_dir_all(dir).unwrap();
    }
}
