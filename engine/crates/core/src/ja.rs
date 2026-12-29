//! Kana-kanji conversion: incremental Viterbi over Mozc's part-of-speech bigram model, n-best by
//! backward A*, plus completions and learned words.
use crate::{jadict::{JaDict, BOOK}, romaji::{self, Composer}, user::{User, NONE}};
use std::{cmp::Reverse, collections::{BinaryHeap, HashSet}, sync::Arc};

const USER_BIT: u32 = 1 << 31;
const KANA_NODE: u32 = USER_BIT - 1;
const KATA_NODE: u32 = USER_BIT - 2;
const NOUN: u16 = 1851;
const BEAM: usize = 48;
const MAX_NODES: usize = 256;
const MAX_KANA: usize = 80;
const S: f32 = 500.0; // Mozc cost per nat
const W_S: f32 = 0.70; const W_U: f32 = 0.10; const W_B: f32 = 0.20;
const C_USER_ONLY: i32 = 8500;

#[derive(Clone, Copy)] struct State { node: u32, user: (u32, u32), start: u16, pen: i32, alt: u32 }
#[derive(Clone, Copy)] struct Node { e: u32, uidx: u32, lid: u16, rid: u16, cost: i32, start: u16, end: u16, best: i32, prev: u32, alt: u32 }
#[derive(Clone, Copy, Default)] struct Col { s0: u32, s1: u32, n0: u32, n1: u32, b0: u32, b1: u32 }

#[derive(Clone)] struct Seg { text: String, key: Vec<char>, sid: u32 }
#[derive(Clone)] struct Fixed { key: Vec<char>, segs: Vec<Seg> }
#[derive(Clone)] enum Ref { Path(Vec<u32>), One { e: u32, key: Vec<char> }, Text(String), Next(u32) }
#[derive(Clone)] struct Cand { r: Ref, consumed: usize, text: String }

pub struct Ja {
    d: Arc<JaDict>, pub user: User, pub comp: Composer, fixed: Vec<Fixed>,
    units: Vec<(char, char)>, st: Vec<State>, nd: Vec<Node>, br: Vec<(u16, i32, u32)>, cols: Vec<Col>,
    cands: Vec<Cand>, ctx: u32, pub learn: bool, pub predict: bool, heard: String,
}

pub fn unit(c: char) -> u16 { let c = c as u32; if (0x3000..0x3100).contains(&c) { (c - 0x3000) as u16 } else { (c + 0x100).min(0xffff) as u16 } }
pub fn key_units(k: &[char]) -> Vec<u16> { k.iter().map(|&c| unit(c)).collect() }
pub fn unit_char(u: u16) -> char { char::from_u32(if u < 0x100 { u as u32 + 0x3000 } else { u as u32 - 0x100 }).unwrap_or('?') }

impl Ja {
    pub fn new(d: Arc<JaDict>, user: User) -> Self {
        let mut j = Self { d, user, comp: Composer::default(), fixed: vec![], units: vec![], st: vec![], nd: vec![], br: vec![], cols: vec![], cands: vec![], ctx: NONE, learn: true, predict: true, heard: String::new() };
        j.reset(); j
    }
    pub fn dict(&self) -> &Arc<JaDict> { &self.d }
    /// Exchange the imported words. What was learned finds its words again by their text.
    pub fn set_book(&mut self, make: impl FnOnce(&JaDict) -> Option<JaDict>) {
        self.clear(); self.forget_context(); let d = Arc::get_mut(&mut self.d).expect("dictionary in use elsewhere"); d.set_book(None); let b = make(d); d.set_book(b);
        let d = self.d.clone(); self.user.relink(|k, t| { let k: Vec<char> = k.iter().map(|&x| unit_char(x)).collect(); d.find(&k, t).unwrap_or(NONE) }); self.reset();
    }
    fn reset(&mut self) {
        self.units.clear(); self.st.clear(); self.nd.clear(); self.br.clear(); self.cols.clear();
        let u = self.fixed.last().and_then(|f| f.segs.last()).map_or(self.ctx, |s| self.user.find(&key_units(&s.key), &s.text));
        let rid = match self.fixed.last().and_then(|f| f.segs.last()) { Some(s) if s.sid != NONE => self.d.ids(s.sid).1, Some(_) => NOUN, None => 0 };
        self.nd.push(Node { e: KANA_NODE, uidx: u, lid: 0, rid, cost: 0, start: 0, end: 0, best: 0, prev: NONE, alt: 0 });
        self.br.push((rid, 0, 0)); self.cols.push(Col { s0: 0, s1: 0, n0: 0, n1: 1, b0: 0, b1: 1 });
    }

    /// Bring the lattice in line with the composer: keep the common prefix, compute the rest.
    fn sync(&mut self) {
        let mut want: Vec<(char, char)> = self.comp.kana.iter().copied().zip(self.comp.alt.iter().copied()).collect();
        if self.comp.pending == "n" { want.push(('ん', '\0')); }
        let keep = self.units.iter().zip(&want).take_while(|(a, b)| a == b).count();
        self.cols.truncate(keep + 1); let c = *self.cols.last().unwrap();
        self.st.truncate(c.s1 as usize); self.nd.truncate(c.n1 as usize); self.br.truncate(c.b1 as usize); self.units.truncate(keep);
        for &u in &want[keep..] { self.units.push(u); let c = self.column(self.units.len()); self.cols.push(c); }
    }

    fn edge(&self, p: &Node, n: &Node) -> i32 {
        let st = self.d.conn(p.rid, n.lid) + n.cost;
        if n.uidx == NONE { return st; }
        let pr = W_S * (-(st as f32) / S).exp() + W_U * self.user.p_uni(n.uidx) + W_B * self.user.p_bi(p.uidx, n.uidx);
        (-pr.max(1e-13).ln() * S) as i32
    }

    fn column(&mut self, j: usize) -> Col {
        let d = self.d.clone(); let prev = self.cols[j - 1]; let (s0, n0, b0) = (self.st.len() as u32, self.nd.len() as u32, self.br.len() as u32);
        let (main, alt) = self.units[j - 1];
        for (c, pen) in [(main, 0), (alt, 400)] {
            if c == '\0' { continue; }
            let (code, un) = (d.code(c), unit(c));
            let go = |s: &State, depth: usize| -> Option<State> {
                let node = if s.node != NONE { code.and_then(|k| d.step(s.node, k)).unwrap_or(NONE) } else { NONE };
                let user = self.user.step(s.user, depth, un, un + 1);
                (node != NONE || user.0 < user.1).then_some(State { node, user, pen: s.pen + pen, alt: s.alt | if pen > 0 { 1u32.checked_shl(depth as u32).unwrap_or(0) } else { 0 }, ..*s })
            };
            let mut new: Vec<State> = (prev.s0..prev.s1).filter_map(|k| { let s = self.st[k as usize]; go(&s, j - 1 - s.start as usize) }).collect();
            if prev.n0 < prev.n1 { let s = State { node: 0, user: self.user.root(), start: j as u16 - 1, pen: 0, alt: 0 }; new.extend(go(&s, 0)); new.extend(d.book().and_then(|node| go(&State { node, user: (0, 0), ..s }, 0))); }
            self.st.extend(new);
        }
        let s1 = self.st.len() as u32;
        let mut single = false;
        for k in s0..s1 {
            let s = self.st[k as usize]; let base = Node { e: 0, uidx: NONE, lid: 0, rid: 0, cost: 0, start: s.start, end: j as u16, best: 0, prev: NONE, alt: s.alt };
            if s.node != NONE { for e in d.entries(s.node) {
                let (lid, rid) = d.ids(e); if s.start as usize == j - 1 { single = true; }
                self.nd.push(Node { e, lid, rid, cost: d.cost(e) + s.pen, uidx: if self.user.is_empty() { NONE } else { self.user.by_sid(e) }, ..base });
            } }
            for o in s.user.0..s.user.1 { let u = self.user.at(o); let w = self.user.word(u); if w.key.len() != j - s.start as usize { break; } if w.sid != NONE { continue; } self.nd.push(Node { e: u | USER_BIT, uidx: u, lid: NOUN, rid: NOUN, cost: C_USER_ONLY + s.pen, ..base }); }
        }
        let fb = Node { e: KANA_NODE, uidx: NONE, lid: NOUN, rid: NOUN, cost: 13000, start: j as u16 - 1, end: j as u16, best: 0, prev: NONE, alt: 0 };
        if !single { self.nd.push(fb); }
        for len in 2..=j.min(12) { self.nd.push(Node { e: KATA_NODE, cost: 10500 + 450 * len as i32, start: (j - len) as u16, ..fb }); }
        // Relax. Words sharing (start, left id) share their best predecessor.
        let mut memo: Vec<(u16, u16, i32, u32)> = Vec::with_capacity(32);
        for k in n0 as usize..self.nd.len() {
            let n = self.nd[k]; let c = self.cols[n.start as usize];
            let (best, prev) = if n.uidx == NONE {
                let (b, p) = match memo.iter().rev().take(48).find(|m| m.0 == n.start && m.1 == n.lid) { Some(m) => (m.2, m.3), None => {
                    let (mut b, mut p) = (i32::MAX / 2, NONE);
                    for &(rid, t, i) in &self.br[c.b0 as usize..c.b1 as usize] { if t >= b { break; } let v = t + d.conn(rid, n.lid); if v < b { b = v; p = i; } }
                    memo.push((n.start, n.lid, b, p)); (b, p) } };
                (b + n.cost, p)
            } else {
                let (mut b, mut p) = (i32::MAX / 2, NONE);
                for &(_, t, i) in &self.br[c.b0 as usize..c.b1 as usize] { let v = t + self.edge(&self.nd[i as usize], &n); if v < b { b = v; p = i; } }
                (b, p)
            };
            self.nd[k].best = best; self.nd[k].prev = prev;
        }
        let v = &mut self.nd[n0 as usize..]; v.sort_unstable_by_key(|n| n.best);
        if v.len() > MAX_NODES { self.nd.truncate(n0 as usize + MAX_NODES); }
        for k in n0 as usize..self.nd.len() { let n = self.nd[k]; if self.br.len() - b0 as usize >= BEAM { break; } if n.uidx != NONE || !self.br[b0 as usize..].iter().any(|b| b.0 == n.rid) { self.br.push((n.rid, n.best, k as u32)); } }
        Col { s0, s1, n0, n1: self.nd.len() as u32, b0, b1: self.br.len() as u32 }
    }

    fn nbest(&self, want: usize) -> Vec<Vec<u32>> {
        let c = *self.cols.last().unwrap(); let mut heap = BinaryHeap::new(); let mut link: Vec<(u32, u32, i32)> = vec![]; let mut out = vec![];
        for k in c.n0..c.n1 { let n = &self.nd[k as usize]; let g = self.d.conn(n.rid, 0); link.push((k, NONE, g)); heap.push(Reverse((g + n.best, link.len() as u32 - 1))); }
        let mut pops = 0;
        while let Some(Reverse((_, l))) = heap.pop() {
            pops += 1; if pops > 400 { break; }
            let (k, _, g) = link[l as usize]; let n = self.nd[k as usize];
            if n.start == 0 { let mut p = vec![]; let mut x = l; while x != NONE { p.push(link[x as usize].0); x = link[x as usize].1; } out.push(p); if out.len() >= want { break; } continue; }
            let c = self.cols[n.start as usize];
            for q in c.n0..c.n1.min(c.n0 + 64) { let p = &self.nd[q as usize]; let g2 = g + self.edge(p, &n); link.push((q, l, g2)); heap.push(Reverse((g2 + p.best, link.len() as u32 - 1))); }
        }
        out
    }

    fn node_key(&self, n: &Node) -> Vec<char> { (n.start..n.end).enumerate().map(|(i, p)| { let u = self.units[p as usize]; if i < 32 && n.alt >> i & 1 == 1 { u.1 } else { u.0 } }).collect() }
    fn node_seg(&self, k: u32) -> Seg { let n = self.nd[k as usize]; let key = self.node_key(&n); Seg { text: self.surface(n.e, &key), sid: if n.e & USER_BIT != 0 || n.e >= KATA_NODE { NONE } else { n.e }, key } }
    fn surface(&self, e: u32, key: &[char]) -> String {
        if e == KANA_NODE { return key.iter().collect(); } if e == KATA_NODE { return romaji::to_katakana(&key.iter().collect::<String>()); }
        if e & USER_BIT != 0 { return self.user.word(e & !USER_BIT).text.to_string(); }
        let mut s = String::new(); self.d.push_text(e, key, &mut s); s
    }

    fn refresh(&mut self) {
        self.sync(); self.cands.clear();
        let n = self.units.len();
        if n == 0 { if !self.comp.pending.is_empty() { let t = self.comp.pending.clone(); self.cands.push(Cand { r: Ref::Text(t.clone()), consumed: 0, text: t }); } return; }
        let mut out: Vec<Cand> = vec![];
        // A dangling consonant ("k") is not part of the conversion but narrows completions.
        let dangling = !self.comp.pending.is_empty() && self.comp.pending != "n";
        let hint: Vec<char> = if dangling { self.comp.next_kana() } else { vec![] };
        let mut paths = self.nbest(8).into_iter().map(|p| { let t: String = p.iter().map(|&k| self.node_seg(k).text).collect(); Cand { r: Ref::Path(p), consumed: n, text: t } });
        let comps = self.completions(&hint);
        if dangling { out.extend(comps); out.extend(paths); } else {
            out.extend(paths.by_ref().take(1));
            let rest: Vec<Cand> = paths.collect(); let mut comps = comps.into_iter();
            out.extend(comps.by_ref().take(2)); out.extend(rest.iter().take(3).cloned()); out.extend(comps.by_ref().take(3)); out.extend(rest.into_iter().skip(3)); out.extend(comps);
        }
        let kana: Vec<char> = self.units.iter().map(|u| u.0).collect(); let h: String = kana.iter().collect();
        out.extend(self.spans(n)); let k = romaji::to_katakana(&h);
        let at = out.len().min(6); out.insert(at, Cand { r: Ref::Text(k.clone()), consumed: n, text: k }); out.insert(at, Cand { r: Ref::Text(h.clone()), consumed: n, text: h });
        for j in (1..n).rev() { out.extend(self.spans(j).into_iter().take(40)); }
        let mut seen = HashSet::new();
        out.retain(|c| !(c.text.chars().count() > 1 && self.user.is_blocked(&c.text)) && seen.insert(c.text.clone()));
        self.cands = out;
    }
    /// Single words covering exactly the first `j` kana.
    fn spans(&self, j: usize) -> Vec<Cand> {
        let c = self.cols[j]; let mut v: Vec<(i32, u32)> = (c.n0..c.n1).filter(|&k| { let n = &self.nd[k as usize]; n.start == 0 && n.e != KATA_NODE && n.e != KANA_NODE }).map(|k| (self.nd[k as usize].best, k)).collect();
        v.sort_unstable(); v.into_iter().map(|(_, k)| Cand { text: self.node_seg(k).text, r: Ref::Path(vec![k]), consumed: j }).collect()
    }
    fn completions(&self, hint: &[char]) -> Vec<Cand> {
        let c = *self.cols.last().unwrap(); let n = self.units.len(); let mut found: Vec<(i32, Cand)> = vec![];
        // The words that begin with all of the input, in the dictionary and in the imported words.
        let whole = |book: bool| (c.s0..c.s1).map(|k| self.st[k as usize]).find(|s| s.start == 0 && (s.node != NONE && s.node & BOOK != 0) == book);
        if n == 0 { return vec![]; } let (own, book) = (whole(false), whole(true)); if own.is_none() && book.is_none() { return vec![]; }
        if let Some(s) = own { for o in s.user.0..s.user.1 {
            let u = self.user.at(o); let w = self.user.word(u); if w.key.len() <= n { continue; }
            if !hint.is_empty() && !hint.contains(&unit_char(w.key[n])) { continue; }
            let e = self.user.worth(u); if e < 0.4 { continue; }
            let k: Vec<char> = w.key.iter().map(|&u| unit_char(u)).collect();
            found.push((-(e * 1000.0) as i32, Cand { text: w.text.to_string(), r: Ref::One { e: if w.sid != NONE { w.sid } else { u | USER_BIT }, key: k }, consumed: n }));
        } }
        found.sort_by_key(|f| f.0); found.truncate(4); let mut all = vec![];
        for s in own.into_iter().chain(book).filter(|s| s.node != NONE) {
            let key: Vec<char> = self.units.iter().enumerate().map(|(i, u)| if i < 32 && s.alt >> i & 1 == 1 { u.1 } else { u.0 }).collect();
            let mut heap = BinaryHeap::new(); heap.push(Reverse((0, s.node, 0u16, NONE))); let mut arena: Vec<(u32, u32)> = vec![]; let mut st: Vec<(i32, Cand)> = vec![]; let mut budget = 1500;
            while let Some(Reverse((b, node, extra, link))) = heap.pop() {
                if st.len() >= 10 && st[9].0 <= b { break; }
                if extra > 0 { for e in self.d.entries(node).take(3) {
                    let cost = self.d.cost(e) + self.d.conn(0, self.d.ids(e).0) + 250 * extra as i32; if cost > 9500 { continue; }
                    let mut k: Vec<char> = vec![]; let mut l = link; while l != NONE { k.push(self.d.char_of(arena[l as usize].0)); l = arena[l as usize].1; } k.reverse(); let mut full = key.clone(); full.extend(k);
                    st.push((cost, Cand { text: self.surface(e, &full), r: Ref::One { e, key: full }, consumed: n }));
                } st.sort_by_key(|x| x.0); st.truncate(10); }
                if extra >= 12 { continue; }
                for ch in self.d.children(node) { budget -= 1; if budget < 0 { break; } if extra == 0 && !hint.is_empty() && !hint.contains(&self.d.char_of(ch)) { continue; } arena.push((ch, link)); heap.push(Reverse((self.d.node_best(ch) + 250 * (extra as i32 + 1), ch, extra + 1, arena.len() as u32 - 1))); }
            }
            all.extend(st);
        }
        all.sort_by_key(|x| x.0); all.truncate(10); found.extend(all);
        found.into_iter().map(|f| f.1).collect()
    }

    /// For somebody typing Chinese: what `typed` is as romaji, the likeliest first, and how likely the first is, in nats. Nothing when it is no romaji.
    pub fn hear(&mut self, typed: &str) -> Option<(Vec<String>, f32)> {
        if self.heard.is_empty() || !typed.starts_with(&self.heard) { self.comp.clear(); self.cands.clear(); self.heard.clear(); }
        for c in typed[self.heard.len()..].chars() { self.comp.key(c); } self.heard = typed.into();
        if self.comp.kana.len() < 2 || !(self.comp.pending.is_empty() || self.comp.pending == "n") || !self.comp.kana.iter().all(|c| ('ぁ'..='ー').contains(c)) { return None; }
        self.sync(); let p = self.nbest(3); let cost = |p: &[u32]| { let mut c = 0.0; let mut at = 0; for &k in p { let n = &self.nd[k as usize]; c += self.edge(&self.nd[at as usize], n) as f32; at = k; } (c + self.d.conn(self.nd[at as usize].rid, 0) as f32) / S }; let best = cost(p.first()?);
        // Spelled out for want of a word: then it was no Japanese.
        let made_up = |p: &[u32]| p.iter().any(|&k| matches!(self.nd[k as usize].e, KATA_NODE | KANA_NODE)); if made_up(&p[0]) { return None; }
        let mut v: Vec<String> = vec![]; for p in &p { if cost(p) > best + 3.0 { break; } if made_up(p) { continue; } let t: String = p.iter().map(|&k| self.node_seg(k).text).collect(); if !v.contains(&t) && !self.user.is_blocked(&t) { v.push(t); } } Some((v, best))
    }
    /// One of those was taken: learn from it like from anything typed as Japanese.
    pub fn heard_right(&mut self, text: &str) { if !self.heard.is_empty() { self.refresh(); if let Some(i) = self.cands.iter().position(|c| c.text == text) { self.select(i); } } self.forget_heard(); }
    pub fn forget_heard(&mut self) { if !self.heard.is_empty() { self.heard.clear(); self.ctx = NONE; self.clear(); } }

    // ---------------------------------------------------------------- editing
    pub fn is_composing(&self) -> bool { !self.comp.is_empty() || !self.fixed.is_empty() }
    pub fn push(&mut self, c: char) -> bool { if self.comp.kana.len() >= MAX_KANA { return false; } self.comp.key(c); self.refresh(); true }
    /// ゛゜小 key.
    pub fn modify_last(&mut self) -> bool { let Some(&c) = self.comp.kana.last() else { return false }; let m = romaji::modify(c); if m == c || !self.comp.pending.is_empty() { return false; } self.comp.set_last(m); self.refresh(); true }
    pub fn backspace(&mut self) -> bool {
        if self.comp.backspace() { if !self.comp.is_empty() || self.fixed.is_empty() { self.refresh(); return true; } }
        let Some(f) = self.fixed.pop() else { return false }; self.comp.prepend(&f.key); self.reset(); self.refresh(); true
    }
    pub fn clear(&mut self) { self.comp.clear(); self.fixed.clear(); self.cands.clear(); self.reset(); }
    pub fn forget_context(&mut self) { self.ctx = NONE; if !self.is_composing() { self.clear(); } }
    pub fn preedit(&self) -> String { let mut s: String = self.fixed.iter().flat_map(|f| f.segs.iter().map(|s| s.text.as_str())).collect(); s.push_str(&self.comp.display()); s }
    pub fn raw(&mut self) -> String { self.comp.flush(); self.preedit() }
    pub fn count(&self) -> usize { self.cands.len() }
    pub fn text(&self, i: usize) -> Option<String> { self.cands.get(i).map(|c| c.text.clone()) }
    pub fn insert_extra(&mut self, at: usize, text: String) { if self.cands.iter().take(12).any(|c| c.text == text) { return; } let c = Cand { consumed: self.units.len(), r: Ref::Text(text.clone()), text }; self.cands.insert(at.min(self.cands.len()), c); }
    pub fn reading(&self) -> String { self.units.iter().map(|u| u.0).collect() }

    pub fn select(&mut self, i: usize) -> Option<String> {
        let c = self.cands.get(i)?.clone();
        let segs = match &c.r {
            Ref::Path(p) => p.iter().map(|&k| self.node_seg(k)).collect(),
            Ref::One { e, key } => vec![Seg { text: c.text.clone(), key: key.clone(), sid: if e & USER_BIT != 0 { NONE } else { *e } }],
            Ref::Text(t) => vec![Seg { text: t.clone(), key: self.units[..c.consumed].iter().map(|u| u.0).collect(), sid: NONE }],
            Ref::Next(u) => { let w = self.user.word(*u); vec![Seg { text: c.text.clone(), key: w.key.iter().map(|&k| unit_char(k)).collect(), sid: w.sid }] }
        };
        if self.comp.pending == "n" { self.comp.flush(); }
        let whole = c.consumed >= self.comp.kana.len(); let used = self.comp.drain(c.consumed.min(self.comp.kana.len()));
        self.fixed.push(Fixed { key: used, segs });
        if !whole { self.reset(); self.refresh(); return None; }
        let segs: Vec<Seg> = std::mem::take(&mut self.fixed).into_iter().flat_map(|f| f.segs).collect();
        let text: String = segs.iter().map(|s| s.text.as_str()).collect();
        if self.learn {
            let mut prev = self.ctx;
            for s in &segs { self.user.say(s.text.chars().count()); if s.key.is_empty() { prev = NONE; continue; } let sid = if s.sid != NONE { s.sid } else { self.d.find(&s.key, &s.text).unwrap_or(NONE) }; prev = self.user.observe(prev, &key_units(&s.key), &s.text, sid, if i > 0 && segs.len() <= 2 { 4.0 } else { 1.0 }); }
            self.ctx = prev;
            let key: Vec<char> = segs.iter().flat_map(|s| s.key.iter().copied()).collect();
            if segs.len() > 1 && key.len() <= 16 { self.user.observe(NONE, &key_units(&key), &text, NONE, if i > 0 { 3.0 } else { 1.0 }); }
            if self.user.needs_compaction() { self.user.compact(); self.ctx = NONE; }
        }
        self.clear();
        if self.predict && self.ctx != NONE { self.cands = self.user.nexts(self.ctx).into_iter().take(12).map(|(w, _)| Cand { r: Ref::Next(w), consumed: 0, text: self.user.word(w).text.to_string() }).collect(); }
        Some(text)
    }
    pub fn committed_other(&mut self) { self.user.settle(); self.erased(0); }
    /// The user deleted `n` characters in front of the cursor, right after what was committed last.
    pub fn erased(&mut self, n: usize) { self.user.unsay(n); self.ctx = NONE; self.clear(); }
    pub fn forget(&mut self, i: usize) { if let Some(t) = self.text(i) { self.user.forget(&t); self.ctx = NONE; self.reset(); if self.comp.is_empty() { self.cands.retain(|c| c.text != t); } else { self.refresh(); } } }
}
