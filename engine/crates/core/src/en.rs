//! English: touch-aware correction and completion by beam search over a word trie, with a bigram
//! model for ranking and next-word prediction. One beam per key, so backspace is free.
use crate::{bin::{Container, Mono, Sec}, glide::{Drawn, Glider, Keys, Lexicon, Next, W_LM}, user::{User, NONE}, book::index::{letters, Letters}};
use std::{collections::BinaryHeap, cmp::Reverse, io, sync::{Arc, OnceLock}};

pub const STEP: f32 = 0.08;
const BEAM: usize = 220;
const C_INSERT: f32 = 5.5; const C_OMIT: f32 = 5.0; const C_DOUBLE: f32 = 3.0; const C_SWAP: f32 = 4.0; /// Spelling by ear mixes up vowels (seperate, definatly) no matter where the keys are.
const C_VOWEL: f32 = 5.0;
fn vowel(c: u8) -> bool { matches!(c, b'a' | b'e' | b'i' | b'o' | b'u') }
const C_APOS: f32 = 0.7; const C_USER: f32 = 14.0;

pub struct EnDict { label: Sec<u8>, child: Mono, word: Mono, best: Sec<u8>, cost: Sec<u8>, toff: Mono, text: Sec<u8>, row: Sec<u32>, bi: Sec<u32>, bo: Sec<u8>, pairs: OnceLock<[u32; 26]>, c: Container }
impl EnDict {
    pub fn new(c: Container) -> io::Result<Self> { Ok(Self { label: c.sec(b"NLAB")?, child: Mono::load(&c, b"NCHB", b"NCHD")?, word: Mono::load(&c, b"NWOB", b"NWOD")?, best: c.sec(b"NMAX")?, cost: c.sec(b"WCST")?, toff: Mono::load(&c, b"WTXB", b"WTXD")?, text: c.sec(b"WTXT")?, row: c.sec(b"BROW")?, bi: c.sec(b"BIGR")?, bo: c.sec(b"BBOF")?, pairs: OnceLock::new(), c }) }
    pub fn release(&self) { self.c.release(); }
    pub fn prefetch(&self) { self.c.prefetch(&[b"NLAB", b"NCHB", b"NCHD", b"NWOB", b"NWOD", b"NMAX", b"WCST"]); }
    /// Files from before there was a number in them have one made of how much is in them.
    pub fn build_id(&self) -> u32 { self.c.sec::<u32>(b"META").ok().and_then(|m| m.first().copied()).unwrap_or(self.cost.len() as u32 ^ (self.bi.len() as u32) << 8) }
    #[inline] fn children(&self, n: u32) -> std::ops::Range<u32> { let r = self.child.range(n as usize); r.start as u32..r.end as u32 }
    #[inline] fn step(&self, n: u32, c: u8) -> Option<u32> { let r = self.child.range(n as usize); self.label[r.clone()].iter().position(|&x| x == c).map(|i| (r.start + i) as u32) }
    #[inline] fn words(&self, n: u32) -> std::ops::Range<u32> { let r = self.word.range(n as usize); r.start as u32..r.end as u32 }
    fn cost(&self, w: u32) -> f32 { self.cost[w as usize] as f32 * STEP }
    pub fn text(&self, w: u32) -> &str { std::str::from_utf8(&self.text[self.toff.range(w as usize)]).unwrap_or("") }
    fn node(&self, s: &str) -> Option<u32> { let mut n = 0; for b in s.bytes() { n = self.step(n, b)?; } Some(n) }
    pub fn find(&self, s: &str) -> Option<u32> { let n = self.node(&s.to_ascii_lowercase())?; let r = self.words(n); r.clone().find(|&w| self.text(w) == s).or(r.clone().next()) }
    /// One letter further down the trie, if a word of at most this cost still lies there.
    #[inline] pub fn follow(&self, n: u32, c: u8, most: f32) -> Option<u32> { self.step(n, c).filter(|&n| self.best[n as usize] as f32 * STEP <= most) }
    /// The usual way to write what ends at `n`, and its cost.
    pub fn word_at(&self, n: u32) -> Option<(u32, f32)> { self.words(n).map(|w| (w, self.cost(w))).min_by(|a, b| a.1.total_cmp(&b.1)) }
    fn bigram(&self, prev: u32, w: u32) -> f32 {
        if prev == NONE || prev as usize + 1 >= self.row.len() { return self.cost(w); }
        let e = &self.bi[self.row[prev as usize] as usize..self.row[prev as usize + 1] as usize]; let i = e.partition_point(|&x| x >> 8 < w);
        match e.get(i) { Some(&x) if x >> 8 == w => (x & 255) as f32 * STEP, _ => self.bo[prev as usize] as f32 * STEP + self.cost(w) }
    }
    fn next(&self, prev: u32) -> Vec<(f32, u32)> { if prev == NONE { return vec![]; } let mut v: Vec<_> = self.bi[self.row[prev as usize] as usize..self.row[prev as usize + 1] as usize].iter().map(|&x| ((x & 255) as f32 * STEP, x >> 8)).collect(); v.sort_by(|a, b| a.0.total_cmp(&b.0)); v.truncate(12); v }
    /// Words starting with `p`, most frequent first (used for English inside Chinese input).
    pub fn prefix(&self, p: &str, max: usize) -> Vec<(String, f32, bool)> {
        let Some(n) = self.node(p) else { return vec![] }; let mut out = vec![]; let mut h = BinaryHeap::new(); h.push(Reverse((0u32, n, 0u8))); let mut k = 0;
        while let Some(Reverse((_, n, d))) = h.pop() { k += 1; if k > 200 || out.len() >= max * 3 { break; } for w in self.words(n).take(2) { out.push((self.text(w).to_string(), self.cost(w) + d as f32 * 0.6, d == 0)); } if d < 12 { for c in self.children(n) { h.push(Reverse((self.best[c as usize] as u32 + d as u32 * 8, c, d + 1))); } } }
        out.sort_by(|a, b| b.2.cmp(&a.2).then(a.1.total_cmp(&b.1))); out.truncate(max); out
    }
}

impl Lexicon for EnDict {
    type Place = u32;
    fn begin(&self, out: &mut Vec<Next<u32>>) { Lexicon::follow(self, 0, out) }
    /// Apostrophes are not drawn.
    fn follow(&self, n: u32, out: &mut Vec<Next<u32>>) { for c in self.children(n) { match self.label[c as usize] { l @ b'a'..=b'z' => out.push(Next { letter: l - b'a', place: c, best: self.best[c as usize] as f32 * STEP, after: None }), b'\'' => Lexicon::follow(self, c, out), _ => {} } } }
    fn end(&self, n: u32) -> Option<(u32, f32)> { self.word_at(n) }
    fn key(&self, ids: &[u32]) -> Vec<u16> { ids.iter().flat_map(|&i| [i as u16, (i >> 16) as u16]).collect() }
    fn pairs(&self) -> &[u32; 26] {
        self.pairs.get_or_init(|| { let mut p = [0; 26]; let at = |c: u8| (c as usize).wrapping_sub(b'a' as usize); for n in 1..self.label.len() as u32 { let x = at(self.label[n as usize]); if x < 26 { for c in self.children(n) { let y = at(self.label[c as usize]); if y < 26 { p[x] |= 1 << y; } else if self.label[c as usize] == b'\'' { for c in self.children(c) { let y = at(self.label[c as usize]); if y < 26 { p[x] |= 1 << y; } } } } } } p })
    }
}

#[derive(Clone, Copy)] struct St { node: u32, cost: f32, last: u8, swap: u8 }
#[derive(Clone)] pub struct Cand { pub text: String, cost: f32, pub literal: bool }
pub struct En { d: Arc<EnDict>, pub user: User, typed: String, cols: Vec<Vec<St>>, cands: Vec<Cand>, prev: (u32, u32), pub autocorrect: bool, address: bool, fix: bool, glided: bool, glider: Glider, path: Option<Arc<Drawn>>, /** A stroke and what the user took it to be. */ pub sure: Option<(Vec<u8>, Arc<Drawn>)>, pub learn: bool, pub predict: bool, pub book: Option<Arc<Letters>> }

fn key(s: &str) -> Vec<u16> { s.to_lowercase().encode_utf16().collect() }

impl En {
    pub fn new(d: Arc<EnDict>, user: User) -> Self { Self { d, user, typed: String::new(), cols: vec![vec![St { node: 0, cost: 0.0, last: 0, swap: 0 }]], cands: vec![], prev: (NONE, NONE), autocorrect: true, address: false, fix: false, glided: false, glider: Glider::default(), path: None, sure: None, learn: true, predict: true, book: None } }
    pub fn dict(&self) -> &Arc<EnDict> { &self.d }
    pub fn typed(&self) -> &str { &self.typed }
    pub fn address(&self) -> bool { self.address }
    pub fn set_address(&mut self, on: bool) { if self.address != on { self.committed_other(); self.address = on; } }
    /// Type an address as one literal candidate, without a dictionary or touch correction.
    fn address_key(&mut self, c: char) -> bool {
        if self.typed.len() >= 254 || !(c.is_ascii_alphanumeric() || "!#$%&'*+-./=?^_`{|}~@".contains(c)) { return false; }
        self.typed.push(c); self.literal_address(); true
    }
    fn literal_address(&mut self) {
        self.cands.clear();
        if !self.typed.is_empty() { self.cands.push(Cand { text: self.typed.clone(), cost: 0.0, literal: true }); }
    }
    pub fn is_composing(&self) -> bool { !self.typed.is_empty() }
    /// `near`: keys around the touch point with their cost in nats (the typed key itself is implied).
    pub fn push(&mut self, c: char, near: &[(u8, f32)]) -> bool {
        if self.address { return self.address_key(c); }
        if self.typed.len() >= 48 { return false; }
        // Letters after a stroke extend its word, so from here on it has to look as if it had been typed.
        if self.glided { let w = std::mem::take(&mut self.typed); self.clear(); for x in w.chars() { self.push(x, &[]); } }
        self.typed.push(c); let lc = c.to_lowercase().next().unwrap_or(c); let b = if lc.is_ascii() { lc as u8 } else { 0 };
        let mut out: Vec<St> = Vec::with_capacity(512); let d = &self.d;
        let hit = |s: &St, node: u32, cost: f32, last: u8, out: &mut Vec<St>| {
            for ch in d.children(node) {
                let l = d.label[ch as usize];
                let k = if l == b { 0.0 } else { near.iter().find(|n| n.0 == l).map_or(f32::MAX, |n| n.1).min(if vowel(l) && vowel(b) { C_VOWEL } else { f32::MAX }) };
                if k < 20.0 { out.push(St { node: ch, cost: s.cost + cost + k, last: l, swap: 0 }); }
                if l == b'\'' && b != b'\'' && cost == 0.0 { if let Some(x) = d.step(ch, b) { out.push(St { node: x, cost: s.cost + C_APOS, last: b, swap: 0 }); } }
            }
            let _ = last;
        };
        for s in self.cols.last().unwrap() {
            if s.swap != 0 { if s.swap == b { out.push(St { swap: 0, ..*s }); } continue; }
            hit(s, s.node, 0.0, s.last, &mut out);
            if s.cost < 9.0 && self.typed.len() > 1 {
                if s.cost + C_INSERT < 11.0 { out.push(St { cost: s.cost + if s.last == b { C_DOUBLE } else { C_INSERT }, ..*s }); }
                for ch in d.children(s.node) { let l = d.label[ch as usize]; if l == b'\'' { continue; }
                    let om = if l == s.last { C_DOUBLE } else { C_OMIT };
                    if let Some(x) = d.step(ch, b) { out.push(St { node: x, cost: s.cost + om, last: b, swap: 0 }); out.push(St { node: x, cost: s.cost + C_SWAP, last: l, swap: l }); }
                }
            }
        }
        out.sort_unstable_by(|a, b| (a.node, a.swap).cmp(&(b.node, b.swap)).then(a.cost.total_cmp(&b.cost))); out.dedup_by(|a, b| a.node == b.node && a.swap == b.swap);
        let k = |s: &St| s.cost + d.best[s.node as usize] as f32 * STEP * 0.6;
        if out.len() > BEAM { out.select_nth_unstable_by(BEAM, |a, b| k(a).total_cmp(&k(b))); out.truncate(BEAM); }
        self.cols.push(out); self.refresh(); true
    }
    pub fn backspace(&mut self) -> bool { if self.glided { self.clear(); return true; } if self.typed.pop().is_none() { return false; } if self.address { self.literal_address(); return true; } self.cols.pop(); if self.typed.is_empty() { self.cands.clear(); self.fix = false; } else { self.refresh(); } true }
    /// Give back memory that is only needed while strokes are drawn.
    pub fn rest(&mut self) { self.glider = Glider::default(); }
    pub fn set_hand(&mut self, high: f32, manner: crate::glide::Manner, ms: &[f32]) { let g = &mut self.glider; g.high = high; g.manner = manner; g.ms.clear(); g.ms.extend(ms); }
    pub fn is_glided(&self) -> bool { self.glided }
    /// The whole word in one stroke; may be called repeatedly while the finger is still moving.
    pub fn glide(&mut self, path: &[(f32, f32)], keys: &Keys, caps: bool) -> bool {
        if self.address { return false; }
        let d = self.d.clone(); let mut v: Vec<Cand> = self.glider.decode(&*d, path, keys, 12).into_iter().map(|h| { let t = d.text(h.ids[0]); Cand { text: t.into(), cost: h.shape + W_LM * self.score(h.ids[0], t), literal: false } }).filter(|c| !self.user.is_blocked(&c.text)).collect();
        v.sort_by(|a, b| a.cost.total_cmp(&b.cost)); let mut seen = std::collections::HashSet::new(); v.retain(|c| seen.insert(c.text.clone())); self.clear(); if v.is_empty() { return false; }
        if caps { for c in &mut v { let mut x = c.text.chars(); if let Some(f) = x.next() { c.text = f.to_uppercase().chain(x).collect(); } } }
        self.typed = v[0].text.clone(); self.cands = v; self.glided = true; self.path = Some(self.glider.drawn(path)); true
    }
    pub fn clear(&mut self) { self.glided = false; self.typed.clear(); self.cols.truncate(1); self.cands.clear(); self.fix = false; }
    pub fn set_context(&mut self, word: Option<&str>) { self.prev = match word { Some(w) => (self.d.find(w).unwrap_or(NONE), self.user.find(&key(w), w)), None => (NONE, NONE) }; }

    fn score(&self, w: u32, text: &str) -> f32 {
        let st = self.d.bigram(self.prev.0, w); if self.user.is_empty() { return st; } let mut u = self.user.by_sid(w); if u == NONE { u = self.user.find(&key(text), text); } if u == NONE { return st; }
        -(0.75 * (-st).exp() + 0.10 * self.user.p_uni(u) + 0.15 * self.user.p_bi(self.prev.1, u)).ln()
    }
    fn refresh(&mut self) {
        let d = self.d.clone(); let low = self.typed.to_lowercase(); let mut v: Vec<Cand> = vec![]; let n = self.typed.chars().count();
        for s in self.cols.last().unwrap().iter().filter(|s| s.swap == 0) {
            for w in d.words(s.node).take(3) { let t = d.text(w); let c = s.cost + self.score(w, t) * 0.9; v.push(Cand { text: t.into(), cost: c, literal: false }); }
        }
        // Completions from the most promising prefixes.
        let mut tops: Vec<&St> = self.cols.last().unwrap().iter().filter(|s| s.swap == 0).collect(); tops.sort_by(|a, b| (a.cost + d.best[a.node as usize] as f32 * STEP).total_cmp(&(b.cost + d.best[b.node as usize] as f32 * STEP))); tops.truncate(6);
        for s in tops { let mut h = BinaryHeap::new(); h.push(Reverse((0u32, s.node, 0u8))); let mut k = 0;
            while let Some(Reverse((_, nd, e))) = h.pop() { k += 1; if k > 60 { break; } if e > 0 { for w in d.words(nd).take(1) { let t = d.text(w); v.push(Cand { text: t.into(), cost: s.cost * 1.3 + self.score(w, t) * 0.9 + 1.6 + 0.35 * e as f32, literal: false }); } } if e < 14 { for c in d.children(nd) { h.push(Reverse((d.best[c as usize] as u32 + 4 * e as u32, c, e + 1))); } } } }
        let ku: Vec<u16> = key(&low); let mut r = self.user.root(); for (i, &x) in ku.iter().enumerate() { r = self.user.step(r, i, x, x + 1); }
        for o in r.0..r.1.min(r.0 + 64) { let u = self.user.at(o); let w = self.user.word(u); if w.sid != NONE || self.user.worth(u) < 1.5 { continue; } let st = C_USER; let c = -(0.75 * f32::exp(-st) + 0.10 * self.user.p_uni(u) + 0.15 * self.user.p_bi(self.prev.1, u)).ln(); v.push(Cand { text: w.text.to_string(), cost: c * 0.9 + if w.key.len() > ku.len() { 1.6 } else { 0.0 }, literal: false }); }
        let mut listed = false;
        if let Some(b) = self.book.as_ref().filter(|_| n > 1) { let k = letters(&low);
            // A shortcut stands for something else; a word is what was typed, only maybe with capitals.
            for (t, c) in b.exact(&k).take(4) { listed = true; v.push(Cand { text: t.into(), cost: if letters(t) == k { c * 0.9 } else { 2.0 }, literal: false }); }
            for (t, c) in b.longer(&k, 5) { v.push(Cand { text: t.into(), cost: c * 0.9 + 1.6, literal: false }); } }
        v.sort_by(|a, b| a.cost.total_cmp(&b.cost));
        let caps = self.typed.chars().next().is_some_and(char::is_uppercase); let all = n > 1 && self.typed.chars().all(|c| !c.is_lowercase());
        for c in &mut v { if all { c.text = c.text.to_uppercase(); } else if caps { let mut x = c.text.chars(); if let Some(f) = x.next() { c.text = f.to_uppercase().chain(x).collect(); } } }
        let mut seen = std::collections::HashSet::new(); v.retain(|c| !self.user.is_blocked(&c.text) && seen.insert(c.text.clone())); v.truncate(18);
        let exact = d.find(&low); let known = listed || exact.is_some_and(|w| d.cost(w) < 15.5) || self.user.find(&ku, &self.typed) != NONE || self.typed.chars().any(|c| !c.is_ascii_alphabetic() && c != '\'') || (n > 1 && self.typed.chars().skip(1).any(char::is_uppercase));
        let lit = v.iter().position(|c| c.text == self.typed);
        self.fix = false;
        if self.typed == "i" { if let Some(k) = v.iter().position(|c| c.text == "I") { let c = v.remove(k); v.insert(0, c); self.fix = true; } }
        match lit {
            _ if self.fix => {}
            Some(0) => {}
            Some(i) if known => { let same = v[0].text.to_lowercase().replace('\'', "") == low; if same && v[0].cost + 1.5 < v[i].cost && v[0].text.chars().count() <= n + 1 { self.fix = true; } else { let l = v.remove(i); v.insert(0, l); } }
            _ => {
                let l = lit.map(|i| v.remove(i)); self.fix = !known && v.first().is_some_and(|c| c.cost < 9.0 + n as f32 * 1.1 && { let m = c.text.chars().filter(|&x| x != '\'').count(); n > 1 && m <= n + match n { 2 => 0, 3..=5 => 1, _ => 2 } || c.text.to_lowercase() == low });
                let l = l.unwrap_or(Cand { text: self.typed.clone(), cost: 99.0, literal: true }); v.insert(if self.fix { 1.min(v.len()) } else { 0 }, l);
            }
        }
        if let Some(c) = v.iter_mut().find(|c| c.text == self.typed) { c.literal = true; }
        if !self.autocorrect && self.fix { self.fix = false; if let Some(i) = v.iter().position(|c| c.literal) { let l = v.remove(i); v.insert(0, l); } }
        self.cands = v;
    }
    /// True when space should replace what was typed with candidate 0.
    pub fn will_fix(&self) -> bool { self.fix }
    pub fn count(&self) -> usize { self.cands.len() }
    pub fn text(&self, i: usize) -> Option<&str> { self.cands.get(i).map(|c| c.text.as_str()) }
    pub fn cands(&self) -> &[Cand] { &self.cands }
    pub fn select(&mut self, i: usize) -> Option<String> { let c = self.cands.get(i)?.clone(); self.commit_word(&c.text, if i > 0 && !self.typed.is_empty() { 3.0 } else { 1.0 }); Some(c.text) }
    pub fn commit_word(&mut self, t: &str, weight: f32) {
        if self.address { self.committed_other(); return; }
        if self.glided { self.sure = self.path.clone().map(|p| (t.to_ascii_lowercase().into_bytes(), p)); }
        let sid = self.d.find(t).unwrap_or(NONE);
        // Sentence-initial capitals should not become a new word.
        let norm = if sid != NONE { self.d.text(sid).to_string() } else { t.to_string() };
        let u = if self.learn && t.chars().all(|c| c.is_alphabetic() || c == '\'' || c == '-') { self.user.observe(self.prev.1, &key(&norm), &norm, sid, weight) } else { NONE };
        if self.user.needs_compaction() { self.user.compact(); }
        self.clear(); self.prev = (sid, u); if self.predict { self.predictions(); }
    }
    pub fn unlearn_fix(&mut self, typed: &str) { if self.learn { self.user.observe(NONE, &key(typed), typed, self.d.find(typed).unwrap_or(NONE), 3.0); } }
    fn predictions(&mut self) {
        let mut v: Vec<Cand> = self.user.nexts(self.prev.1).into_iter().take(6).map(|(w, c)| Cand { text: self.user.word(w).text.to_string(), cost: -c, literal: false }).collect();
        for (c, w) in self.d.next(self.prev.0) { let t = self.d.text(w); if !v.iter().any(|x| x.text == t) { v.push(Cand { text: t.into(), cost: c, literal: false }); } }
        v.truncate(8); self.cands = v;
    }
    pub fn committed_other(&mut self) { self.clear(); self.prev = (NONE, NONE); }
    pub fn forget(&mut self, i: usize) { if let Some(c) = self.cands.get(i) { if self.address { return; } let t = c.text.clone(); self.user.forget(&t); self.prev.1 = NONE; if self.typed.is_empty() { self.cands.remove(i); } else { self.refresh(); } } }
}
