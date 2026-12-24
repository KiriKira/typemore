//! Glide typing. Templates (words, or pinyin of words) are bucketed by first and last letter, so one
//! gesture is compared with a few thousand of them: letters must appear along the path in order, the
//! overall shape must agree, and the language model breaks ties.
use crate::bin::{Container, Mono, Sec};
use std::io;

const N: usize = 40;
pub type Keys = [(f32, f32); 26];

pub struct GlideIndex { bucket: Sec<u32>, off: Mono, text: Sec<u8>, cost: Sec<u8>, id: Sec<u32>, step: f32 }
#[derive(Clone, Copy, Debug)]
pub struct Hit { pub idx: u32, pub id: u32, pub shape: f32, pub lm: f32 }
impl Hit { pub fn score(&self) -> f32 { self.shape + W_LM * self.lm } }
pub const W_LM: f32 = 0.75;
const LETTER: f32 = 2.2;

impl GlideIndex {
    pub fn load(c: &Container, step: f32) -> io::Result<Self> { Ok(Self { bucket: c.sec(b"GBKT")?, off: Mono::load(c, b"GOFB", b"GOFD")?, text: c.sec(b"GTXT")?, cost: c.sec(b"GCST")?, id: c.sec(b"GIDS")?, step }) }
    pub fn text(&self, i: u32) -> &[u8] { &self.text[self.off.range(i as usize)] }

    pub fn decode(&self, raw: &[(f32, f32)], keys: &Keys, top: usize) -> Vec<Hit> {
        if raw.len() < 2 { return vec![]; }
        let (p, len) = resample(raw); let d2 = |a: (f32, f32), b: (f32, f32)| (a.0 - b.0).powi(2) + (a.1 - b.1).powi(2);
        let mut dist = [[0f32; N]; 26]; for (k, row) in dist.iter_mut().enumerate() { for (j, v) in row.iter_mut().enumerate() { *v = d2(keys[k], p[j]); } }
        let mut hop = [[0f32; 26]; 26]; for a in 0..26 { for b in 0..26 { hop[a][b] = d2(keys[a], keys[b]).sqrt(); } }
        // The closest the stroke ever gets to each letter: a bound that rejects most words from their letters alone.
        let mut reach = [0f32; 26]; for k in 0..26 { reach[k] = dist[k].iter().copied().fold(f32::MAX, f32::min); }
        let near = |j: usize, r: f32| { let mut v: Vec<usize> = (0..26).filter(|&k| dist[k][j] < r * r).collect(); v.sort_by(|&a, &b| dist[a][j].total_cmp(&dist[b][j])); v.truncate(5); v };
        let mut out: Vec<Hit> = Vec::with_capacity(top + 1);
        for &f in &near(0, 1.25) { for &l in &near(N - 1, 1.35) {
            let b = f * 26 + l;
            for i in self.bucket[b]..self.bucket[b + 1] {
                let lm = self.cost[i as usize] as f32 * self.step; let worst = if out.len() == top { out[top - 1].score() } else { f32::MAX };
                if W_LM * lm > worst { break; } // buckets are sorted by cost
                let t = self.text(i); let room = worst - W_LM * lm; let mut least = 0.0; for &c in t { least += reach[c as usize]; } if least > 3.0 || least * LETTER > room { continue; }
                let mut tl = 0.0; for w in t.windows(2) { tl += hop[w[0] as usize][w[1] as usize]; }
                let dl = (len - tl).abs(); if dl > 1.4 + 0.33 * tl.max(len) || least * LETTER + dl * 0.8 > room { continue; }
                // Letters in order along the path.
                // Abandon as soon as the letters so far plus the bound for the rest cannot win.
                let budget = room - dl * 0.8; let mut left = least; let mut dead = false; let mut best = [0f32; N]; let mut from = 0;
                for (n, &c) in t.iter().enumerate() {
                    left -= reach[c as usize]; if n > 0 && t[n - 1] == c { continue; }
                    let row = &dist[c as usize]; let mut m = f32::MAX; let mut low = f32::MAX;
                    for j in from..N { m = m.min(best[j]); let v = m + row[j]; best[j] = v; low = low.min(v); }
                    if n == 0 { for v in best.iter_mut().skip(6) { *v += 2.0; } }
                    if (low + left) * LETTER > budget { dead = true; break; }
                    // Cells that are hopeless on their own can never lead a winning path.
                    while from < N && (best[from] + left) * LETTER > budget { best[from] = f32::MAX; from += 1; }
                }
                if dead { continue; }
                let letters = best[N - 3..].iter().copied().fold(f32::MAX, f32::min);
                let a = letters * LETTER; if a + W_LM * lm + dl * 0.8 > worst { continue; }
                let shape = a + shape_cost(t, keys, &hop, tl, &p) * 9.0 + dl * 0.8;
                let h = Hit { idx: i, id: self.id[i as usize], shape, lm }; if h.score() >= worst { continue; }
                let at = out.partition_point(|x| x.score() <= h.score()); out.insert(at, h); out.truncate(top);
            }
        } }
        out
    }
}

/// Mean squared distance between path and template, both sampled evenly by arc length.
fn shape_cost(t: &[u8], keys: &Keys, hop: &[[f32; 26]; 26], tl: f32, p: &[(f32, f32); N]) -> f32 {
    let mut s = 0.0; let (mut seg, mut done) = (0usize, 0.0f32); let step = tl / (N - 1) as f32;
    for (j, q) in p.iter().enumerate() {
        let want = step * j as f32;
        while seg + 2 < t.len() && done + hop[t[seg] as usize][t[seg + 1] as usize] < want { done += hop[t[seg] as usize][t[seg + 1] as usize]; seg += 1; }
        let a = keys[t[seg] as usize]; let b = keys[t[(seg + 1).min(t.len() - 1)] as usize]; let l = hop[t[seg] as usize][t[(seg + 1).min(t.len() - 1)] as usize];
        let f = if l > 0.0 { ((want - done) / l).clamp(0.0, 1.0) } else { 0.0 }; let x = (a.0 + (b.0 - a.0) * f - q.0, a.1 + (b.1 - a.1) * f - q.1); s += x.0 * x.0 + x.1 * x.1;
    }
    s / N as f32
}
fn resample(raw: &[(f32, f32)]) -> ([(f32, f32); N], f32) {
    let seg = |i: usize| ((raw[i + 1].0 - raw[i].0).powi(2) + (raw[i + 1].1 - raw[i].1).powi(2)).sqrt();
    let len: f32 = (0..raw.len() - 1).map(seg).sum(); let mut out = [raw[0]; N]; let (mut i, mut done) = (0, 0.0);
    for (j, o) in out.iter_mut().enumerate().skip(1) {
        let want = len * j as f32 / (N - 1) as f32; while i + 2 < raw.len() && done + seg(i) < want { done += seg(i); i += 1; }
        let l = seg(i); let f = if l > 0.0 { ((want - done) / l).clamp(0.0, 1.0) } else { 0.0 }; *o = (raw[i].0 + (raw[i + 1].0 - raw[i].0) * f, raw[i].1 + (raw[i + 1].1 - raw[i].1) * f);
    }
    (out, len)
}

/// Unit-square QWERTY geometry; hosts override it with the real one.
pub fn qwerty() -> Keys { let mut k = [(0.0, 0.0); 26]; for (r, (row, off)) in [("qwertyuiop", 0.5), ("asdfghjkl", 1.0), ("zxcvbnm", 2.0)].iter().enumerate() { for (i, c) in row.bytes().enumerate() { k[(c - b'a') as usize] = (off + i as f32, r as f32 + 0.5); } } k }

/// Sections for a list of (letters a-z, quantised cost, id).
pub fn build(w: &mut crate::bin::Writer, mut v: Vec<(Vec<u8>, u8, u32)>) {
    for e in &mut v { for c in &mut e.0 { *c -= b'a'; } }
    let key = |e: &(Vec<u8>, u8, u32)| e.0[0] as usize * 26 + *e.0.last().unwrap() as usize; v.sort_by(|a, b| key(a).cmp(&key(b)).then(a.1.cmp(&b.1)).then_with(|| a.0.cmp(&b.0)));
    let mut bucket = vec![0u32; 26 * 26 + 1]; for e in &v { bucket[key(e) + 1] += 1; } for i in 1..bucket.len() { bucket[i] += bucket[i - 1]; }
    let (mut off, mut text) = (vec![0u32], Vec::<u8>::new()); for e in &v { text.extend(&e.0); off.push(text.len() as u32); }
    let (a, b) = Mono::encode(&off); w.add(b"GBKT", &bucket); w.add(b"GOFB", &a); w.add(b"GOFD", &b); w.add(b"GTXT", &text);
    w.add(b"GCST", &v.iter().map(|e| e.1).collect::<Vec<_>>()); w.add(b"GIDS", &v.iter().map(|e| e.2).collect::<Vec<_>>());
}
