//! What the engine learns on device: words, phrases and word pairs with exponential decay, used as a
//! cache language model mixed into the static one. Bounded in size, written as one small snapshot.
use std::{collections::HashMap, fs, hash::{BuildHasherDefault, Hasher}, io, path::Path};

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
/// About what the uses of somebody who writes every day add up to, old ones counting less.
const A_LOT: f32 = 4000.0;
/// How many times the uses of the word used most of those that read the same a word is given that is to rank higher.
const OUTDO: f32 = 2.0;
const MAX_WORDS: usize = 24_000;
const MAX_NEXT: usize = 24;
/// How many pieces of text can be taken back.
const MAX_SAID: usize = 64;
const MAGIC: &[u8; 8] = b"TMDUSR01";

#[derive(Clone)]
pub struct Word { pub text: Box<str>, pub key: Box<[u16]>, pub sid: u32, count: f32, last: u32, /** Uses it is given on top of its own, see [`User::lift`]. Never in the file. */ lift: f32 }
#[derive(Clone, Copy)]
struct Next { w: u32, count: f32, last: u32 }
/// What one use changed, to put it back as it was.
struct Undo { i: u32, fresh: bool, was: (f32, u32), prev: u32, next: Option<Next>, dropped: Option<Next>, unblocked: bool, clock: (u32, f32, u32) }

/// Which of the words belongs to an id of the dictionary. The lattice asks for thousands with every key, nearly all of them
/// not in here: a bit per hash says so without a visit to the table.
#[derive(Default)]
struct Sids { of: FxMap<u32, u32>, maybe: Vec<u64> }
impl Sids {
    #[inline(always)] fn bit(sid: u32) -> (usize, u64) { let h = sid.wrapping_mul(0x9E37_79B1) >> 15; ((h >> 6) as usize, 1 << (h & 63)) }
    #[inline(always)] fn get(&self, sid: u32) -> u32 { let (i, b) = Self::bit(sid); if self.maybe.get(i).is_none_or(|x| x & b == 0) { NONE } else { self.of.get(&sid).copied().unwrap_or(NONE) } }
    fn insert(&mut self, sid: u32, i: u32) { self.maybe.resize(1 << 11, 0); let (k, b) = Self::bit(sid); self.maybe[k] |= b; self.of.insert(sid, i); }
    fn new(w: &[Word]) -> Self { let mut s = Self::default(); for (i, x) in w.iter().enumerate() { if x.sid != NONE { s.insert(x.sid, i as u32); } } s }
}

#[derive(Default)]
pub struct User {
    words: Vec<Word>,
    order: Vec<u32>,              // indices sorted by (key, idx)
    first: Vec<u32>,              // order offset per first key unit
    sid: Sids,
    next: FxMap<u32, Vec<Next>>,
    blocked: std::collections::HashSet<Box<str>>,
    tick: u32, total: f32, total_at: u32, dirty: bool,
    /// What went into the text last: how many characters are left of each piece, and where in `log` its learning begins.
    said: Vec<(usize, usize)>, log: Vec<Undo>,
}

#[inline] fn decay(c: f32, dt: u32) -> f32 { if dt == 0 { c } else { c * (-(dt as f32) / HALF_LIFE).exp2() } }

impl User {
    pub fn len(&self) -> usize { self.words.len() }
    pub fn is_empty(&self) -> bool { self.words.is_empty() }
    pub fn is_dirty(&self) -> bool { self.dirty }
    #[inline] pub fn word(&self, i: u32) -> &Word { &self.words[i as usize] }
    #[inline] pub fn by_sid(&self, sid: u32) -> u32 { self.sid.get(sid) }
    pub fn has_blocked(&self) -> bool { !self.blocked.is_empty() }
    pub fn is_blocked(&self, t: &str) -> bool { !self.blocked.is_empty() && self.blocked.contains(t) }
    #[inline] pub fn eff(&self, i: u32) -> f32 { let w = &self.words[i as usize]; decay(w.count, self.tick - w.last) }
    /// How much it is used, with what it is given on top.
    #[inline] pub fn worth(&self, i: u32) -> f32 { self.eff(i) + self.words[i as usize].lift }
    fn total(&self) -> f32 { decay(self.total, self.tick - self.total_at) }
    /// Its share of everything written. What it is given on top counts as it does for somebody who has written a lot: as a share of next to nothing, a handful of uses would make it as likely as 的.
    /// Before that it makes up for the uses of other words that read the same: somebody who has just begun has used 时间 for a twentieth of everything after three times, and 实践 is to rank higher all the same.
    #[inline] pub fn p_uni(&self, i: u32) -> f32 {
        let n = self.total() + 60.0; let own = self.eff(i); let lift = self.words[i as usize].lift; if lift == 0.0 { return own / n; }
        (own + (OUTDO * self.most_used_beside(i) - own).clamp(0.0, lift)) / n + lift / n.max(A_LOT)
    }
    /// Uses of the word used most of the others that read like `i`.
    fn most_used_beside(&self, i: u32) -> f32 {
        let key = &self.words[i as usize].key; let s = self.order.partition_point(|&o| self.words[o as usize].key < *key);
        self.order[s..].iter().take_while(|&&o| self.words[o as usize].key == *key).filter(|&&o| o != i).map(|&o| self.eff(o)).fold(0.0, f32::max)
    }
    /// How many more uses raise the share of a word, new or not, by `more`.
    pub fn uses_for(&self, i: u32, more: f32) -> f32 { let n = self.total() + 60.0; let to = more + if i == NONE { 0.0 } else { self.eff(i) / n }; if to < 1.0 { more * n / (1.0 - to) } else { f32::MAX } }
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
        self.sid = Sids::new(w);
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

    /// A piece of `chars` characters goes into the text; what is observed from here on belongs to it.
    pub fn say(&mut self, chars: usize) {
        if self.said.len() >= MAX_SAID { self.said.drain(..MAX_SAID / 2); let from = self.said[0].1; self.log.drain(..from); for x in &mut self.said { x.1 -= from; } }
        self.said.push((chars, self.log.len()));
    }
    /// The text goes on somewhere else, or indices are about to change.
    pub fn settle(&mut self) { self.said.clear(); self.log.clear(); }
    /// `n` characters were deleted right after they were written: whatever they are part of was a mistake, so it is unlearned.
    pub fn unsay(&mut self, mut n: usize) {
        while n > 0 {
            let Some(&(left, from)) = self.said.last() else { break };
            while self.log.len() > from { let u = self.log.pop().unwrap(); self.undo(u); }
            if left > n { self.said.last_mut().unwrap().0 -= n; break; } n -= left; self.said.pop();
        }
    }
    fn undo(&mut self, u: Undo) {
        if u.prev != NONE { if let Some(v) = self.next.get_mut(&u.prev) {
            if let Some(k) = v.iter().position(|n| n.w == u.i) { match u.next { Some(n) => v[k] = n, None => { v.swap_remove(k); } } }
            v.extend(u.dropped); if v.is_empty() { self.next.remove(&u.prev); }
        } }
        if u.fresh {
            let pos = self.order.iter().position(|&o| o == u.i).unwrap(); self.order.remove(pos); let w = self.words.pop().unwrap(); debug_assert_eq!(self.words.len(), u.i as usize);
            if w.sid != NONE { self.sid.of.remove(&w.sid); } for f in &mut self.first[w.key[0] as usize + 1..] { *f -= 1; }
            if u.unblocked { self.blocked.insert(w.text); }
        } else { let w = &mut self.words[u.i as usize]; (w.count, w.last) = u.was; if u.unblocked { let t = w.text.clone(); self.blocked.insert(t); } }
        (self.tick, self.total, self.total_at) = u.clock; self.dirty = true;
    }

    /// Record one use. `weight` > 1 when the user had to go looking for the word.
    pub fn observe(&mut self, prev: u32, key: &[u16], text: &str, sid: u32, weight: f32) -> u32 {
        if key.is_empty() || text.is_empty() { return NONE; }
        let unblocked = self.blocked.remove(text); let clock = (self.tick, self.total, self.total_at);
        let mut i = self.find(key, text); let fresh = i == NONE;
        if fresh {
            i = self.words.len() as u32;
            let pos = self.order.partition_point(|&o| *self.words[o as usize].key <= *key);
            self.words.push(Word { text: text.into(), key: key.into(), sid, count: 0.0, last: self.tick, lift: 0.0 });
            self.order.insert(pos, i);
            if sid != NONE { self.sid.insert(sid, i); }
            let k = key[0] as usize;
            if self.first.len() < k + 2 { let l = self.first.last().copied().unwrap_or(0); self.first.resize(k + 2, l); }
            for f in &mut self.first[k + 1..] { *f += 1; }
        }
        self.tick += 1; self.dirty = true;
        self.total = self.total() + weight; self.total_at = self.tick;
        let c = self.eff(i) + weight; let w = &mut self.words[i as usize]; let was = (w.count, w.last); w.count = c; w.last = self.tick;
        let (mut next, mut dropped) = (None, None);
        if prev != NONE {
            let t = self.tick; let v = self.next.entry(prev).or_default();
            match v.iter_mut().find(|n| n.w == i) {
                Some(n) => { next = Some(*n); n.count = decay(n.count, t - n.last) + 1.0; n.last = t; }
                None => {
                    if v.len() >= MAX_NEXT { let k = v.iter().enumerate().min_by(|a, b| decay(a.1.count, t - a.1.last).total_cmp(&decay(b.1.count, t - b.1.last))).unwrap().0; dropped = Some(v.swap_remove(k)); }
                    v.push(Next { w: i, count: 1.0, last: t });
                }
            }
        }
        if !self.said.is_empty() { self.log.push(Undo { i, fresh, was, prev, next, dropped, unblocked, clock }); }
        i
    }
    /// Look all words up again after the dictionaries behind them changed.
    pub fn relink(&mut self, resolve: impl Fn(&[u16], &str) -> u32) { self.settle(); for w in &mut self.words { w.sid = resolve(&w.key, &w.text); } self.sid = Sids::new(&self.words); if !self.words.is_empty() { self.dirty = true; } }
    /// Take in words used elsewhere, with how often. They count as used just now, but no more than a few dozen times.
    pub fn merge(&mut self, es: Vec<(Vec<u16>, String, u32, f32)>) {
        self.settle();
        let at: std::collections::HashMap<(Box<[u16]>, Box<str>), usize> = self.words.iter().enumerate().map(|(i, w)| ((w.key.clone(), w.text.clone()), i)).collect(); let mut sum = self.total(); let mut fresh: std::collections::HashMap<(Box<[u16]>, Box<str>), usize> = Default::default();
        for (key, text, sid, n) in es {
            if key.is_empty() || key.len() > 255 || text.is_empty() || text.len() > 1000 || !n.is_finite() || n <= 0.0 { continue; } let n = n.min(40.0); self.blocked.remove(text.as_str());
            let k = (key.into_boxed_slice(), text.into_boxed_str());
            match at.get(&k).or(fresh.get(&k)).copied() {
                Some(i) => { let had = self.eff(i as u32); let c = had.max(n); sum += c - had; let w = &mut self.words[i]; w.count = c; w.last = self.tick; }
                None => { sum += n; self.words.push(Word { text: k.1.clone(), key: k.0.clone(), sid, count: n, last: self.tick, lift: 0.0 }); fresh.insert(k, self.words.len() - 1); }
            }
        }
        self.total = sum; self.total_at = self.tick; self.reindex(); self.dirty = true; if self.needs_compaction() { self.compact(); }
    }
    /// Exactly these words are to rank as if they had been used so many times more by somebody who writes a lot, until this is called again. It is not learning: what was really used counts
    /// as before, for these words and all others, and nothing is left of it once a word is no longer among them.
    pub fn lift(&mut self, es: Vec<(Vec<u16>, String, u32, f32)>) {
        let mut want: HashMap<(Vec<u16>, String), (u32, f32)> = HashMap::new();
        for (key, text, sid, n) in es { if key.is_empty() || key.len() > 255 || text.is_empty() || text.len() > 1000 || !n.is_finite() || n <= 0.0 { continue; } let w = want.entry((key, text)).or_insert((sid, 0.0)); w.1 = w.1.max(n.min(40.0)); }
        // Usually nothing has changed, and then whatever points into the table stays good.
        let odd = |w: &Word| w.lift > 0.0 || w.count <= 0.0;
        if self.words.iter().filter(|w| odd(w)).count() == want.len() && want.iter().all(|((k, t), v)| { let i = self.find(k, t); i != NONE && self.words[i as usize].lift == v.1 }) { return; }
        self.settle(); for w in &mut self.words { w.lift = 0.0; }
        let mut fresh = vec![]; for ((key, text), (sid, n)) in want { match self.find(&key, &text) { NONE => fresh.push(Word { text: text.into(), key: key.into(), sid, count: 0.0, last: self.tick, lift: n }), i => self.words[i as usize].lift = n } }
        fresh.sort_by(|a, b| a.key.cmp(&b.key).then_with(|| a.text.cmp(&b.text))); self.words.extend(fresh);
        let v: Vec<u32> = (0..self.words.len() as u32).filter(|&i| { let w = &self.words[i as usize]; w.count > 0.0 || w.lift > 0.0 }).collect(); if v.len() != self.words.len() { let d = self.dirty; self.keep(&v); self.dirty = d; } else { self.reindex(); }
    }
    /// Everything learned: key, text, and what is left of its uses.
    pub fn iter(&self) -> impl Iterator<Item = (&[u16], &str, f32)> { (0..self.words.len()).filter(|&i| self.words[i].count > 0.0).map(|i| (&*self.words[i].key, &*self.words[i].text, self.eff(i as u32))) }
    pub fn needs_compaction(&self) -> bool { self.words.len() > MAX_WORDS }
    /// Drops the least useful quarter once the table is full. Indices change, so call between compositions.
    pub fn compact(&mut self) {
        let mut v: Vec<u32> = (0..self.words.len() as u32).collect();
        v.sort_by(|&a, &b| self.worth(b).total_cmp(&self.worth(a)));
        v.truncate(MAX_WORDS * 3 / 4);
        self.keep(&v);
    }
    fn keep(&mut self, v: &[u32]) {
        self.settle();
        let map: FxMap<u32, u32> = v.iter().enumerate().map(|(n, &o)| (o, n as u32)).collect();
        self.words = v.iter().map(|&o| self.words[o as usize].clone()).collect();
        let old = std::mem::take(&mut self.next);
        for (p, ns) in old { if let Some(&p) = map.get(&p) { let n: Vec<_> = ns.into_iter().filter_map(|n| Some(Next { w: *map.get(&n.w)?, ..n })).collect(); if !n.is_empty() { self.next.insert(p, n); } } }
        self.reindex(); self.dirty = true;
    }
    /// Forgets the words that are not wanted any more.
    pub fn retain(&mut self, wanted: impl Fn(&str) -> bool) { let v: Vec<u32> = (0..self.words.len() as u32).filter(|&i| wanted(&self.words[i as usize].text)).collect(); if v.len() != self.words.len() { self.keep(&v); } }
    /// "Never suggest this again."
    pub fn forget(&mut self, text: &str) {
        self.settle();
        let v: Vec<u32> = (0..self.words.len() as u32).filter(|&i| &*self.words[i as usize].text != text).collect();
        if v.len() != self.words.len() { self.keep(&v); }
        self.blocked.insert(text.into()); self.dirty = true;
    }
    /// What is never suggested, in no order.
    pub fn blocked(&self) -> impl Iterator<Item = &str> { self.blocked.iter().map(|b| &**b) }
    pub fn unblock(&mut self, text: &str) { if self.blocked.remove(text) { self.dirty = true; } }
    pub fn clear(&mut self) { *self = User { dirty: true, ..Default::default() }; }

    /// There is something to save again.
    pub fn touch(&mut self) { self.dirty = true; }
    /// What `load` reads, but for the checksum that `seal` adds. Counts as saved from here on. Words that were never used, only lifted, are left out.
    pub fn image(&mut self, dict_id: u32) -> Vec<u8> {
        let mut o: Vec<u8> = Vec::with_capacity(64 + self.words.len() * 40);
        o.extend(MAGIC);
        let u32s = |o: &mut Vec<u8>, x: u32| o.extend(x.to_le_bytes());
        let strs = |o: &mut Vec<u8>, s: &str| { o.extend((s.len() as u16).to_le_bytes()); o.extend(s.as_bytes()); };
        let mut n = 0; let at: Vec<u32> = self.words.iter().map(|w| if w.count > 0.0 { n += 1; n - 1 } else { NONE }).collect();
        for x in [dict_id, self.tick, self.total.to_bits(), self.total_at, n] { u32s(&mut o, x); }
        for w in self.words.iter().filter(|w| w.count > 0.0) { strs(&mut o, &w.text); o.push(w.key.len() as u8); for k in w.key.iter() { o.extend(k.to_le_bytes()); } for x in [w.sid, w.count.to_bits(), w.last] { u32s(&mut o, x); } }
        // One of them may have been what the cursor was put behind, so that something follows on it.
        let used = |w: u32| at[w as usize] != NONE; let next: Vec<(u32, Vec<&Next>)> = self.next.iter().filter(|(p, _)| used(**p)).map(|(p, v)| (at[*p as usize], v.iter().filter(|n| used(n.w)).collect())).collect();
        u32s(&mut o, next.len() as u32);
        for (p, v) in &next { u32s(&mut o, *p); o.push(v.len() as u8); for n in v { for x in [at[n.w as usize], n.count.to_bits(), n.last] { u32s(&mut o, x); } } }
        u32s(&mut o, self.blocked.len() as u32);
        for b in &self.blocked { strs(&mut o, b); }
        self.dirty = false; o
    }
    fn sum(b: &[u8]) -> [u8; 4] { (b.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3)) as u32).to_le_bytes() }
    pub fn seal(o: &mut Vec<u8>) { let s = Self::sum(o); o.extend(s); }
    /// `resolve` re-links words to the static dictionary after a dictionary update.
    pub fn load(path: &Path, dict_id: u32, resolve: impl Fn(&[u16], &str) -> u32) -> io::Result<Self> {
        let b = fs::read(path)?; let err = || io::Error::new(io::ErrorKind::InvalidData, "user data damaged");
        if b.len() < 32 || &b[..8] != MAGIC { return Err(err()); }
        let (body, tail) = b.split_at(b.len() - 4);
        if Self::sum(body) != tail { return Err(err()); }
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
            u.words.push(Word { text, key, sid, count, last, lift: 0.0 });
        }
        for _ in 0..u32r!() { let pr = u32r!(); let k = take(1)?[0]; let mut v = Vec::with_capacity(k as usize); for _ in 0..k { let x = Next { w: u32r!(), count: f32::from_bits(u32r!()), last: u32r!() }; if x.w as usize >= n || x.last > u.tick { return Err(err()); } v.push(x); } if pr as usize >= n { return Err(err()); } u.next.insert(pr, v); }
        for _ in 0..u32r!() { u.blocked.insert(strr!()); }
        u.reindex(); Ok(u)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    /// Taking back has to leave exactly what was there, whatever was learned in between.
    #[test] fn take_back() {
        let image = |u: &User| { let mut v: Vec<String> = u.words.iter().map(|w| format!("{} {:?} {} {} {}", w.text, w.key, w.sid, w.count, w.last)).collect(); v.push(format!("{:?} {} {} {}", u.order, u.tick, u.total, u.total_at));
            let mut n: Vec<_> = u.next.iter().map(|(p, v)| { let mut v: Vec<_> = v.iter().map(|n| (n.w, n.count.to_bits(), n.last)).collect(); v.sort(); (*p, v) }).collect(); n.sort(); v.push(format!("{n:?}")); let mut b: Vec<_> = u.blocked.iter().collect(); b.sort(); v.push(format!("{b:?}")); for k in 0..9 { v.push(format!("{:?} {}", u.step(u.root(), 0, k, k + 1), u.by_sid(k as u32))); } v };
        let mut u = User::default(); let mut r = 0x9E37_79B9_7F4A_7C15u64; let mut rnd = |n: u64| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; r % n };
        let mut was = vec![image(&u)]; let mut prev = NONE;
        for round in 0..400 {
            if round == 100 { u.forget("w7"); prev = NONE; was = vec![image(&u)]; }
            if rnd(3) > 0 || was.len() < 2 || was.len() > 24 { if was.len() > 24 { u.settle(); was = vec![image(&u)]; } u.say(2); for _ in 0..1 + rnd(3) { let w = rnd(if round > 200 { 60 } else { 9 }); prev = u.observe(prev, &[(w % 7) as u16, w as u16], &format!("w{w}"), if w < 9 { w as u32 } else { NONE }, 1.0 + rnd(4) as f32); } was.push(image(&u)); }
            else { u.unsay(1); was.pop(); assert_eq!(&image(&u), was.last().unwrap(), "round {round}"); u.unsay(1); assert_eq!(&image(&u), was.last().unwrap(), "the other half has nothing left to take back"); prev = NONE; }
        }
        for _ in 0..200 { u.say(1); u.observe(NONE, &[1], "z", NONE, 1.0); } u.unsay(500); assert!(u.find(&[1], "z") != NONE); u.unsay(1);
    }
    /// One choice is enough, however much was written before.
    #[test] fn enough_uses() {
        let mut u = User::default(); for i in 0..5000u32 { u.observe(NONE, &[(i % 300) as u16], &format!("w{}", i % 300), NONE, 1.0); }
        for (i, t) in [(NONE, "new"), (u.find(&[7], "w7"), "w7")] { let had = if i == NONE { 0.0 } else { u.p_uni(i) }; let n = u.uses_for(i, 0.004); u.say(1); let i = u.observe(NONE, &[if t == "new" { 1 } else { 7 }], t, NONE, n); assert!((u.p_uni(i) - had - 0.004).abs() < 1e-4, "{t} {n}"); u.unsay(1); }
        assert_eq!(u.uses_for(NONE, 1.5), f32::MAX); assert!(u.uses_for(NONE, -0.1) < 0.0);
    }
    /// A lift leaves no trace, neither on other words nor on what the same words were really used.
    #[test] fn lifts() {
        let all = |u: &User| { let mut v: Vec<_> = u.iter().map(|(k, t, n)| (k.to_vec(), t.to_string(), n.to_bits())).collect(); v.sort(); v }; let e = |k: &[u16], t: &str, n: f32| (k.to_vec(), t.to_string(), NONE, n);
        let mut u = User::default(); let a = u.observe(NONE, &[3, 5], "ab", 7, 1.0); let b = u.observe(a, &[3, 9], "ac", NONE, 2.0); let was = all(&u); let (pa, pb) = (u.p_uni(a), u.p_uni(b));
        u.lift(vec![e(&[3, 5], "ab", 8.0), e(&[4], "new", 20.0), e(&[4], "new", 5.0), e(&[], "x", 5.0), e(&[1], "y", f32::NAN)]); let n = u.find(&[4], "new"); let given = u.p_uni(u.find(&[3, 5], "ab")) - pa; assert!(given > 0.0 && u.p_uni(n) > given); assert!(u.p_uni(n) < 0.01, "somebody who has written next to nothing is not taken to write little else"); assert_eq!(u.p_uni(u.find(&[3, 9], "ac")), pb); assert_eq!(all(&u), was); assert_eq!(u.len(), 3);
        // The same again changes nothing, not even what can still be taken back.
        u.say(3); u.observe(NONE, &[4], "new", NONE, 1.0); u.lift(vec![e(&[4], "new", 20.0), e(&[3, 5], "ab", 8.0)]); u.unsay(3); assert_eq!(all(&u), was); u.observe(NONE, &[4], "new", NONE, 1.0); u.observe(NONE, &[3, 5], "ab", 7, 1.0);
        // In the file there are only the uses; a word without any goes with its lift.
        u.lift(vec![e(&[4], "new", 9.0), e(&[8], "never used", 9.0)]); let mut o = u.image(1); User::seal(&mut o); let p = std::env::temp_dir().join(format!("typemore-lift-{}", std::process::id())); std::fs::write(&p, o).unwrap(); let mut v = User::load(&p, 1, |_, _| NONE).unwrap(); std::fs::remove_file(p).unwrap();
        v.lift(vec![]); u.lift(vec![]); for u in [&u, &v] { assert_eq!(u.len(), 3); assert_eq!(u.find(&[8], "never used"), NONE); let n = u.find(&[4], "new"); assert!((u.eff(n) - 1.0).abs() < 0.01 && u.p_uni(n) < 0.02); assert!(u.p_bi(u.find(&[3, 5], "ab"), u.find(&[3, 9], "ac")) > 0.0); }
        u.forget("ab"); u.lift(vec![e(&[3, 5], "ab", 8.0)]); assert!(u.is_blocked("ab"), "what is never to be suggested stays so");
    }
    /// A word that has only a lift is not in the file, and what follows on what is still right without it.
    #[test] fn lifts_stay_out_of_the_file() {
        let e = |k: &[u16], t: &str| (k.to_vec(), t.to_string(), NONE, 9.0); let load = |u: &mut User| { let mut o = u.image(1); User::seal(&mut o); let p = std::env::temp_dir().join(format!("typemore-lift-file-{}", std::process::id())); std::fs::write(&p, o).unwrap(); let v = User::load(&p, 1, |_, _| NONE).unwrap(); std::fs::remove_file(p).unwrap(); v };
        let mut u = User::default(); let a = u.observe(NONE, &[1], "a", NONE, 1.0); u.lift(vec![e(&[2], "only lifted"), e(&[3], "lifted too")]); let l = u.find(&[2], "only lifted"); let b = u.observe(a, &[4], "b", NONE, 1.0); u.observe(l, &[5], "c", NONE, 1.0); assert!(l < b);
        let v = load(&mut u); assert_eq!(v.len(), 3); assert_eq!(v.find(&[2], "only lifted"), NONE); let (x, y) = (v.find(&[1], "a"), v.find(&[4], "b")); assert_eq!(v.p_bi(x, y), u.p_bi(a, b)); assert!(v.p_bi(x, y) > 0.0); assert_eq!(v.nexts(x).len(), 1);
        assert!(!u.is_dirty()); u.lift(vec![]); assert_eq!(u.len(), 3); assert!(!u.is_dirty(), "there is nothing new to save");
    }
    #[test] fn learn_save_load_forget() {
        let mut u = User::default();
        let a = u.observe(NONE, &[3, 5], "ab", 7, 1.0); let b = u.observe(a, &[3, 9], "ac", NONE, 1.0); u.observe(a, &[3, 9], "ac", NONE, 1.0); u.observe(NONE, &[1], "z", NONE, 1.0);
        assert!(u.p_uni(b) > u.p_uni(a)); assert!(u.p_bi(a, b) > 0.5); assert_eq!(u.nexts(a)[0].0, b);
        let r = u.step(u.root(), 0, 3, 4); assert_eq!(r.1 - r.0, 2); let r2 = u.step(r, 1, 9, 10); assert_eq!(&*u.word(u.at(r2.0)).text, "ac");
        let dir = std::env::temp_dir().join(format!("hyt{}", std::process::id())); std::fs::create_dir_all(&dir).unwrap(); let p = dir.join("u.bin");
        let mut o = u.image(1); User::seal(&mut o); std::fs::write(&p, o).unwrap(); let v = User::load(&p, 2, |_, _| 42).unwrap();
        assert_eq!(v.len(), 3); assert_eq!(v.by_sid(42), v.find(&[3, 5], "ab")); assert!((v.p_uni(b) - u.p_uni(b)).abs() < 1e-6);
        let mut raw = std::fs::read(&p).unwrap(); raw[20] ^= 1; std::fs::write(&p, raw).unwrap(); assert!(User::load(&p, 1, |_, _| NONE).is_err());
        u.forget("ac"); assert!(u.is_blocked("ac")); assert_eq!(u.find(&[3, 9], "ac"), NONE); assert_eq!(u.len(), 2);
        std::fs::remove_dir_all(dir).unwrap();
    }
}
