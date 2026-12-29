//! Glide typing. A stroke is explained letter by letter, straight on the trie of the dictionary: every letter is given a place
//! along the stroke, and what does not fit costs something: the distance of that place from the key, and whatever the finger did
//! between two letters other than going straight from one to the other. Hands turn too early or too late, so a letter may be missed
//! further that way than to the side; a turn no letter accounts for is what tells words apart.
//!
//! The search goes along the stroke and keeps the best few beginnings of words at every place. How little the rest of the stroke
//! can cost is known beforehand, as in A*, from an explanation of it by any letters that may follow each other, word or not. That
//! makes beginnings of any length comparable, and only a few hundred of them are ever looked at. More in docs/glide.md.
use std::{cmp::Ordering, collections::BinaryHeap, sync::Arc};

pub type Keys = [(f32, f32); 26];

/// One letter further into a dictionary.
#[derive(Clone, Copy, Debug)]
pub struct Next<P> { pub letter: u8, pub place: P, /** The cheapest word from here on. */ pub best: f32, /** The word that ended just before this letter, if a new one begins with it. */ pub after: Option<(u32, f32)> }
/// What strokes are looked up in.
pub trait Lexicon {
    type Place: Copy;
    fn begin(&self, out: &mut Vec<Next<Self::Place>>);
    fn follow(&self, p: Self::Place, out: &mut Vec<Next<Self::Place>>);
    /// What is spelled in full at this place, and its cost. One stroke may be several words if `follow` says so.
    fn end(&self, p: Self::Place) -> Option<(u32, f32)>;
    /// Two readings with the same key are the same to whoever asked.
    fn key(&self, ids: &[u32]) -> Vec<u16>;
    /// How much less a word costs right behind another than on its own.
    fn link(&self, _before: u32, _word: u32) -> f32 { 0.0 }
    /// For every letter, which ones may come after it (one bit each).
    fn pairs(&self) -> &[u32; 26];
}
#[derive(Clone, Debug)]
pub struct Hit { /** Of the words, first to last. */ pub ids: Vec<u32>, /** See `Lexicon::key`. */ pub key: Vec<u16>, pub shape: f32, pub lm: f32, /** Its last letter, and where that is on the stroke. */ way: u32, last: u8 }
impl Hit { pub fn score(&self) -> f32 { self.shape + W_LM * self.lm } }

/// What one unit of the language model counts for against the shape.
pub const W_LM: f32 = 0.75;
/// Rows are this much higher than keys are wide, unless the host says otherwise.
pub const HIGH: f32 = 1.3;
/// How far fingers stray and what that costs. Lengths are in key widths.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Manner {
    /// To the side of a letter.
    pub side: f32,
    /// Towards the inside of a turn, when they turn right around with three key widths to go on the shorter side, see `cut`: how far on average, and how much further than `side` they
    /// stray that way or the other. Most people turn too late nearly as often as too early; the faster they are, the more they cut off.
    pub lean: f32, pub cut: f32,
    /// At the first and at the last letter.
    pub start: f32, pub end: f32,
    /// Some go too far instead, in the direction they came from, and then come back or lift there. That is another way to mean the same letter: it costs `too` to begin with, and
    /// then `over` and `lift` are how far.
    pub too: f32, pub over: f32, pub lift: f32,
    /// Per key width between two letters: the square of the distance from the straight line, and going some other way, up to twice this for going back.
    pub off: f32, pub back: f32,
    /// Being off costs the square of how far only up to about here, and further out no more than in proportion: now and then every hand slips.
    pub soft: f32,
    /// How long it takes to get from one letter to the next, as the logarithm of ms, not counting what `hop` takes off for how far it is.
    pub pace: f32,
    /// How far past the last letter the finger lifts, which depends on where it came from, and on the hand: right and down for going right, right and down for going down, and what is the same for all ways.
    pub drift: [f32; 6],
}
impl Manner { fn past(&self, u: (f32, f32)) -> (f32, f32) { let d = &self.drift; (d[0] * u.0 + d[2] * u.1 + d[4], d[1] * u.0 + d[3] * u.1 + d[5]) } }
impl Default for Manner { fn default() -> Self { Self { side: 0.4, lean: 0.1, cut: 0.2, start: 0.28, end: 0.35, too: 0.9, over: 0.55, lift: 0.72, soft: 4.0, off: 0.28, back: 2.5, pace: PACE, drift: [0.1, 0.0, 0.0, 0.08, 0.0, 0.0] } } }
/// `lean` and `cut` of `Manner` are for turns with three key widths to go on the shorter side. Fast hands cut more off long ways and less off short ones.
fn cut(long: f32) -> f32 { (long / 3.0).clamp(0.33, 2.0).powf(0.7) }
/// How much longer it takes for every key width between two letters.
const FURTHER: f32 = 0.19;
/// The time from one letter to the next compared to how far that is, as a logarithm.
fn hop(ms: f32, long: f32) -> f32 { ms.max(8.0).ln() - (1.0 + FURTHER * long).ln() }
/// The usual difference between two such times of the same hand, and how much more it is for one key width, where nobody can say when exactly the finger got to a letter.
const HESITATE: f32 = 0.3; const NEAR: f32 = 0.5;
/// How much that counts for, and what is given back for every letter, or readings with few of them would always look better.
const TIME: f32 = 0.5; const LETTER: f32 = 1.0;
/// What it costs that the way to a letter took so much longer or shorter than usual. Once in a while everybody stops to think.
fn late(off: f32, long: f32) -> f32 { let v = off / HESITATE.hypot(NEAR / long); TIME * (2.5 * (1.0 + v * v / 4.0).ln() - LETTER) }
/// What a letter in the middle gains by the finger being slower there than it was a little before and after, or loses by being faster. `when` is for points `step` apart.
fn linger(when: &[f32], at: usize, step: f32) -> f32 {
    let end = (when.len() - 1) as f32; let time = |x: f32| { let i = (x as usize).min(when.len() - 2); when[i] + (when[i + 1] - when[i]) * (x - i as f32) };
    let pace = |d: f32| { let (x, y) = ((at as f32 - d / step).max(0.0), (at as f32 + d / step).min(end)); (time(y) - time(x)).clamp(4.0, 1e6) / (y - x) }; 0.8 * (pace(0.8) / pace(3.0)).ln().clamp(-1.0, 1.0)
}
/// Several words in one stroke cost this much more for each.
pub const CHAIN: f32 = 3.0;
/// Beginnings this much worse than the best that got as far are given up, and so are all but the best few.
const REACH: f32 = 11.0; const BEAM: usize = 40;
/// So many ways to have come to the end of a word are gone on from with another, at every place and for every last letter.
const WAYS: usize = 3;
/// So many readings more than asked for are looked at when it is known how long the stroke took.
const MORE: usize = 6;
/// Distance of the points a stroke is cut into, and how many there may be.
const STEP: f32 = 0.35;
const N: usize = 96;
type Row = [f32; N];
const FAR: f32 = 1e9;

/// What it costs to get to a letter by every place along the stroke, for all words that begin with the same letters. Worked out when it is needed.
struct Way { at: u32, lo: u16, hi: u16, letter: u8, /** The letter before, or `NOBODY`. */ before: u8, /** Where it goes on from. */ from: u32, /** The least the whole stroke costs by this way, and where the letter is then. */ least: f32, peak: u8, ready: bool }
struct State<P> { way: u32, place: P, /** Earlier words of the same stroke. */ words: u32, lm: f32, best: f32 }
struct Open { f: f32, i: u32 }
impl PartialEq for Open { fn eq(&self, o: &Self) -> bool { self.f == o.f } } impl Eq for Open {}
impl PartialOrd for Open { fn partial_cmp(&self, o: &Self) -> Option<Ordering> { Some(self.cmp(o)) } } impl Ord for Open { fn cmp(&self, o: &Self) -> Ordering { o.f.total_cmp(&self.f) } }
const NOBODY: u8 = 255; const NONE: u32 = u32::MAX;

/// Two letters in a row: from where to where, which way, how far.
#[derive(Default)]
struct Hops { of: usize, from: [usize; 27], to: Vec<u8>, slot: Vec<u16>, x: Vec<f32>, y: Vec<f32>, ux: Vec<f32>, uy: Vec<f32>, long: Vec<f32> }
/// Memory that is used again for every stroke.
#[derive(Default)]
pub struct Glider { /** See `HIGH`; 0 if nobody said. */ pub high: f32, /** How the hand moves that draws. */ pub manner: Manner, /** When each point of the stroke was reached, in ms. Empty if nobody said. */ pub ms: Vec<f32>, hops: Hops, /** Per place and hop: what moving on to this place costs, the least the rest costs from here with this hop next, and where that hop ends then. */ step: Vec<f32>, rest: Vec<f32>, stop: Vec<u8>, /** Per hop the sum of `step`, if anybody asked. */ sums: Vec<Row>, summed: Vec<bool>,
    rows: Vec<Row>, ways: Vec<Way>, heaps: Vec<BinaryHeap<Open>>, words: Vec<(u32, u32)>, run: Vec<f32>, stops: Vec<u32>, there: Vec<f32> }

impl Glider {
    /// `path` is the stroke that was just looked up.
    pub fn drawn(&self, path: &[(f32, f32)]) -> Arc<Drawn> { Arc::new(Drawn { path: path.into(), ms: self.ms.as_slice().into() }) }
    /// Words for a stroke, best first. Path and keys are in key widths and rows.
    pub fn decode<L: Lexicon>(&mut self, d: &L, raw: &[(f32, f32)], keys: &Keys, top: usize) -> Vec<Hit> {
        if raw.len() < 2 { return vec![]; }
        // From here on the same distance is the same in all directions: fingers do not know about rows.
        let high = ratio(self.high); let keys = keys.map(|k| (k.0, k.1 * high)); let (p, n, step) = resample(raw, high); let Manner { side, cut: vary, start, end: last, too, over: past, lift: lifted, off: astray, back: turned, lean, soft, pace, drift } = self.manner; let manner = self.manner; let timed = credible(&self.ms, raw.len()); let wanted = top; let top = if timed { top + MORE } else { top }; let ease = |v: f32| 2.0 * soft * ((1.0 + v / soft).sqrt() - 1.0); 
        let (mut dx, mut dy) = ([0f32; N], [0f32; N]); for j in 1..n { let v = (p[j].0 - p[j - 1].0, p[j].1 - p[j - 1].1); let l = (v.0 * v.0 + v.1 * v.1).sqrt().max(1e-6); (dx[j], dy[j]) = (v.0 / l, v.1 / l); }
        let mut ex = [[0f32; N]; 26]; let mut ey = [[0f32; N]; 26]; for k in 0..26 { for j in 0..n { ex[k][j] = p[j].0 - keys[k].0; ey[k][j] = p[j].1 - keys[k].1; } }
        let mut unit = [[(0f32, 0f32); 26]; 26]; for x in 0..26 { for y in 0..26 { let v = (keys[y].0 - keys[x].0, keys[y].1 - keys[x].1); let l = (v.0 * v.0 + v.1 * v.1).sqrt(); if l > 0.0 { unit[x][y] = (v.0 / l, v.1 / l); } } }

        let far: [[f32; 26]; 26] = std::array::from_fn(|x| std::array::from_fn(|y| cut((keys[y].0 - keys[x].0).hypot(keys[y].1 - keys[x].1)))); let furthest = cut(f32::MAX);
        let h = &mut self.hops; for v in [&mut h.x, &mut h.y, &mut h.ux, &mut h.uy, &mut h.long] { v.clear(); } h.to.clear(); h.slot.clear(); h.slot.resize(26 * 26, u16::MAX);
        for x in 0..26 { h.from[x] = h.to.len(); for y in 0..26 { if x == y || d.pairs()[x] >> y & 1 == 0 { continue; } h.slot[x * 26 + y] = h.to.len() as u16; h.to.push(y as u8); h.x.push(keys[x].0); h.y.push(keys[x].1); h.ux.push(unit[x][y].0); h.uy.push(unit[x][y].1); h.long.push(((keys[y].0 - keys[x].0).powi(2) + (keys[y].1 - keys[x].1).powi(2)).sqrt()); } }
        h.of = h.to.len(); h.from[26] = h.of; let of = h.of;
        // What the finger does between two letters: away from the straight line, or not towards the second one.
        self.step.resize(of * N, 0.0); self.rest.resize(of * N, 0.0); self.stop.resize(of * N, 0);
        for j in 1..n { let (px, py, vx, vy) = (p[j].0, p[j].1, dx[j], dy[j]); let (off, back) = (astray * step, turned * step);
            let (hx, hy, ux, uy, long, out) = (&h.x[..of], &h.y[..of], &h.ux[..of], &h.uy[..of], &h.long[..of], &mut self.step[j * of..][..of]);
            for s in 0..of { let (x, y) = (px - hx[s], py - hy[s]); let along = (x * ux[s] + y * uy[s]).max(0.0).min(long[s]); let (x, y) = (x - ux[s] * along, y - uy[s] * along); out[s] = off * (x * x + y * y) + back * (1.0 - vx * ux[s] - vy * uy[s]); } }
        // The least that is still to come, from behind.
        let single = |k: usize, j: usize, s: f32| ease((ex[k][j] * ex[k][j] + ey[k][j] * ey[k][j]) / (2.0 * s * s));
        let reach = drift.iter().map(|v| v * v).sum::<f32>().sqrt();
        let waste = 2.0 * turned * step; let end = |k: usize, j: usize| { let e = ((ex[k][j] * ex[k][j] + ey[k][j] * ey[k][j]).sqrt() - reach).max(0.0); let e = e * e * 0.5; ease(e / (last * last)).min(too + ease(e / (lifted * lifted))) + (n - 1 - j) as f32 * waste };
        let lift = |b: usize, k: usize, j: usize| { let u = unit[b][k]; let s = manner.past(u); let (x, y) = (ex[k][j] - s.0, ey[k][j] - s.1); let (a, t) = (x * u.0 + y * u.1, y * u.0 - x * u.1); let v = ease((x * x + y * y) / (2.0 * last * last)); (if a > 0.0 { v.min(too + ease(a * a / (2.0 * lifted * lifted) + t * t / (2.0 * last * last))) } else { v }) + (n - 1 - j) as f32 * waste };
        // Never more than `leave` asks for, whatever the hand: neither at a turn or the first letter, nor for going too far.
        let slack = 0.5 / (side * side + (furthest * vary).powi(2)).max(start * start); let beyond = 0.5 / side.max(past).powi(2); let furthest = furthest * lean.max(0.0); let mut loose = [[0f32; N]; 26]; for k in 0..26 { for j in 0..n { let e = ((ex[k][j] * ex[k][j] + ey[k][j] * ey[k][j]).sqrt() - furthest).max(0.0); loose[k][j] = ease(e * e * slack).min(too + ease(e * e * beyond)); } }
        let mut left = [[FAR; N]; 26]; let run = &mut self.run; run.clear(); run.resize(of, FAR); let stops = &mut self.stops; stops.clear(); stops.resize(of, 0); let there = &mut self.there; there.clear(); there.resize(of, 0.0);
        for j in (0..n).rev() {
            if j + 1 < n { for (r, s) in run.iter_mut().zip(&self.step[(j + 1) * of..][..of]) { *r += s; } }
            let mut here = [0f32; 26]; for x in 0..26 { let m = least(&run[h.from[x]..h.from[x + 1]]); here[x] = (m + loose[x][j]).min(end(x, j)); left[x][j] = here[x]; }
            let (rest, stop) = (&mut self.rest[j * of..][..of], &mut self.stop[j * of..][..of]);
for (v, &y) in there.iter_mut().zip(&h.to) { *v = here[(y & 31).min(25) as usize]; }
            let (run, stops, there) = (&mut run[..of], &mut stops[..of], &there[..of]);
            for s in 0..of { let c = there[s] < run[s]; run[s] = if c { there[s] } else { run[s] }; stops[s] = if c { j as u32 } else { stops[s] }; }
            rest.copy_from_slice(run); for (a, b) in stop.iter_mut().zip(stops) { *a = *b as u8; }
        }

        // What it costs to have got to letter `c` from `b` and to go on to `y`. Only leaving a letter says which way the turn goes there.
        let leave = |old: &Row, lo: usize, hi: usize, b: u8, c: usize, y: usize| { let (exc, eyc) = (&ex[c], &ey[c]); let mut gone = [0f32; N];
            if b == NOBODY { for j in lo..hi { gone[j] = old[j] + single(c, j, start); } } else {
                let v = (unit[c][b as usize].0 + unit[c][y].0, unit[c][b as usize].1 + unit[c][y].1); let l = (v.0 * v.0 + v.1 * v.1).sqrt(); let sharp = l * 0.5; let m = if l > 1e-3 { (v.0 / l, v.1 / l) } else { (1.0, 0.0) };
                let mid = far[c][b as usize].min(far[c][y]) * sharp; let (wi, ws) = (1.0 / (2.0 * (side * side + (mid * vary).powi(2))), 1.0 / (2.0 * side * side)); let mid = mid * lean; let (u, wo) = (unit[b as usize][c], 1.0 / (2.0 * past * past));
                for j in lo..hi { let i = exc[j] * m.0 + eyc[j] * m.1 - mid; let s = eyc[j] * m.0 - exc[j] * m.1; let (a, t) = (exc[j] * u.0 + eyc[j] * u.1, eyc[j] * u.0 - exc[j] * u.1);
                    let v = ease(i * i * wi + s * s * ws); let o = too + ease(a * a * wo + t * t * ws); gone[j] = old[j] + if a > 0.0 && o < v { o } else { v }; } }
            gone };
        self.sums.resize(of.max(self.sums.len()), [0.0; N]); self.summed.clear(); self.summed.resize(of, false); self.rows.clear(); self.ways.clear(); self.words.clear(); for h in &mut self.heaps { h.clear(); } self.heaps.resize_with(N, Default::default);
        let mut st: Vec<State<L::Place>> = Vec::with_capacity(1024); let mut nx: Vec<Next<L::Place>> = vec![]; let mut out: Vec<Hit> = vec![]; let mut bar = FAR;
        d.begin(&mut nx); let mut first = [NONE; 26]; let begin: Row = std::array::from_fn(|j| j as f32 * waste);
        for x in &nx { let c = x.letter as usize;
            if first[c] == NONE { first[c] = self.ways.len() as u32; let (mut least, mut peak) = (FAR, 0); for j in 0..n { let v = begin[j] + left[c][j]; if v < least { least = v; peak = j; } } self.ways.push(Way { at: self.rows.len() as u32, lo: 0, hi: n.min(12) as u16, letter: c as u8, before: NOBODY, from: NONE, least, peak: peak as u8, ready: true }); self.rows.push(begin); }
            let w = &self.ways[first[c] as usize]; self.heaps[w.peak as usize].push(Open { f: w.least + W_LM * x.best, i: st.len() as u32 }); st.push(State { way: first[c], place: x.place, words: NONE, lm: 0.0, best: x.best }); }
        let mut over = [[[FAR; WAYS]; 26]; 2];
        for now in 0..n { let mut took = 0; let mut low = FAR; over.swap(0, 1); over[0] = [[FAR; WAYS]; 26];
          while let Some(o) = self.heaps[now].pop() {
            low = low.min(o.f); let most = bar.min(low + REACH); if o.f >= most || took >= BEAM { break; }
            let State { way, place, words, lm, best } = st[o.i as usize]; let w = &self.ways[way as usize];
            if !w.ready {
                let from = &self.ways[w.from as usize]; let (c, y, b, lo, hi) = (from.letter as usize, w.letter as usize, from.before, from.lo as usize, from.hi as usize); let old = self.rows[from.at as usize];
                let gone = leave(&old, lo, hi, b, c, y);
                let s = h.slot[c * 26 + y] as usize; let t = &mut self.sums[s]; if !self.summed[s] { self.summed[s] = true; t[0] = 0.0; for j in 1..n { t[j] = t[j - 1] + self.step[j * of + s]; } }
                let r = &left[y]; let mut new = [FAR; N]; let (mut m, mut g, mut peak) = (FAR, FAR, now);
                for j in lo..n { if j < hi { m = m.min(gone[j] - t[j]); } let v = m + t[j]; new[j] = v; if v + r[j] < g { g = v + r[j]; peak = j; } }
                // Only places that may still lead somewhere are worth going on from.
                let most = g + REACH; let (mut lo, mut hi) = (lo, n); while lo < hi && new[lo] + r[lo] > most { lo += 1; } while hi > lo && new[hi - 1] + r[hi - 1] > most { hi -= 1; }
                let w = &mut self.ways[way as usize]; *w = Way { at: self.rows.len() as u32, lo: lo as u16, hi: hi as u16, least: g, peak: peak.max(now) as u8, ready: true, ..*w }; self.rows.push(new);
            }
            let w = &self.ways[way as usize]; let f = w.least + W_LM * (lm + best);
            if f >= bar || w.lo >= w.hi { continue; } if f > o.f + 0.01 || w.peak as usize > now { self.heaps[w.peak as usize].push(Open { f, i: o.i }); continue; }
            took += 1;
            let (row, lo, hi, c, b, least) = (&self.rows[w.at as usize], w.lo as usize, w.hi as usize, w.letter as usize, w.before, w.least); let whole = d.end(place); let link = match whole { Some((id, _)) if words != NONE => d.link(self.words[words as usize].0, id), _ => 0.0 };
            if let Some((id, cost)) = whole.filter(|_| b != NOBODY && hi + 12 > n) {
                let (mut m, mut last) = (FAR, 0); for j in lo.max(n.saturating_sub(12))..hi { let v = row[j] + lift(b as usize, c, j); if v < m { m = v; last = j as u8; } } let cost = cost + link; let score = m + W_LM * (lm + cost);
                if score < bar { let mut ids = vec![id]; let mut w = words; while w != NONE { ids.push(self.words[w as usize].0); w = self.words[w as usize].1; } ids.reverse();
                    let key = d.key(&ids); let known = out.iter().position(|x| x.key == key); let k = out.partition_point(|x| x.shape + W_LM * x.lm <= score);
                    if known.is_none_or(|i| i >= k) { if let Some(i) = known { out.remove(i); } out.insert(k, Hit { ids, key, shape: m, lm: lm + cost, way, last }); out.truncate(top); }
                    bar = out[0].shape + W_LM * out[0].lm + REACH; if out.len() == top { bar = bar.min(out[top - 1].shape + W_LM * out[top - 1].lm); } }
            }
            nx.clear(); d.follow(place, &mut nx);
            // The least it costs to go on with each letter.
            let (s0, s1) = (h.from[c], h.from[c + 1]); let mut g = [FAR; 26]; let mut at = [0u32; 26]; { let k = s1 - s0; let (g, at) = (&mut g[..k], &mut at[..k]); for j in lo..hi { let v = row[j] + loose[c][j]; for ((g, at), r) in g.iter_mut().zip(at.iter_mut()).zip(&self.rest[j * of + s0..][..k]) { let v = v + r; let c = v < *g; *g = if c { v } else { *g }; *at = if c { j as u32 } else { *at }; } } }
            // Another word may begin here. What comes after is nearly the same whatever came before: only the best few go on.
            let fresh = whole.is_some_and(|(_, cost)| { let v = least + W_LM * (lm + cost + link); let ok = over.iter().flat_map(|o| &o[c]).filter(|&&x| x <= v).count() < WAYS; if ok { let o = &mut over[0][c]; let at = o.partition_point(|&x| x <= v); o.copy_within(at..WAYS - 1, at + 1); o[at] = v; } ok });
            let mut kids = [NONE; 26]; let mut word = NONE;
            for x in &nx {
                let y = x.letter as usize; let (lm, words) = match x.after { None => (lm, words), Some((id, cost)) => { if !fresh { break; } if word == NONE { word = self.words.len() as u32; self.words.push((id, words)); } (lm + cost + link, word) } };
                if y == c { let f = least + W_LM * (lm + x.best); if f < bar { self.heaps[now].push(Open { f, i: st.len() as u32 }); st.push(State { way, place: x.place, words, lm, best: x.best }); } continue; }
                let s = h.slot[c * 26 + y] as usize - s0; let f = g[s] + W_LM * (lm + x.best); if f >= most { continue; }
                let to = (self.stop[at[s] as usize * of + s0 + s]).max(now as u8);
                if kids[y] == NONE { kids[y] = self.ways.len() as u32; self.ways.push(Way { at: 0, lo: 0, hi: 0, letter: y as u8, before: c as u8, from: way, least: g[s], peak: to, ready: false }); }
                self.heaps[to as usize].push(Open { f, i: st.len() as u32 }); st.push(State { way: kids[y], place: x.place, words, lm, best: x.best });
            }
          } }
        if timed {
            // How long it took from letter to letter, and whether the finger was slower at them. That tells letters that are meant from those that only lie on the way.
            let when = clock(raw, &self.ms, high, n, step);
            for o in &mut out { let (mut w, mut j) = (&self.ways[o.way as usize], o.last as usize);
                while w.from != NONE { let f = &self.ways[w.from as usize]; let (c, y, lo) = (f.letter as usize, w.letter as usize, f.lo as usize); let hi = (f.hi as usize).min(j + 1); let gone = leave(&self.rows[f.at as usize], lo, hi, f.before, c, y); let s = h.slot[c * 26 + y] as usize; let t = &self.sums[s];
                    let (mut m, mut at) = (FAR, lo.min(j)); for i in lo..hi { let v = gone[i] - t[i]; if v < m { m = v; at = i; } } o.shape += late(hop(when[j] - when[at], h.long[s]) - pace, h.long[s]); if f.from != NONE && at > 0 { o.shape -= linger(&when[..n], at, step); } (w, j) = (f, at); } }
            out.sort_by(|a, b| a.score().total_cmp(&b.score())); out.truncate(wanted);
        }
        out
    }
}

/// A stroke as it was drawn: path and `Glider::ms`.
pub struct Drawn { pub path: Box<[(f32, f32)]>, pub ms: Box<[f32]> }

/// How somebody slides, learned from strokes that turned out right: how far from the middle of each key its letter is really drawn, on average, and how often that was seen.
#[derive(Clone, Copy)]
pub struct Habit { pub mean: Keys, pub seen: [f32; 26], pub moves: Moves }
/// What else is counted of strokes, older ones for less: strokes; squared distance of the first and of the last letter from where it is looked for; letters where the stroke turns; squared
/// distance to the side there; ways between letters; `hop` for all of these.
/// Then of last letters: products of the way there with itself (right right, right down, down down) and with how far off the letter is (right right, down right, right down, down down), and the sums of both.
pub type Moves = [f32; MOVES]; pub const MOVES: usize = 18;
impl Default for Habit { fn default() -> Self { Self { mean: [(0.0, 0.0); 26], seen: [0.0; 26], moves: [0.0; MOVES] } } }
/// As good as so many sightings: that letters are off by nothing, that those far out are no further off than others (for one a key width from the middle), and
/// that a letter is off by as much as others where it is.
const DOUBT: f32 = 12.0; const EVEN: f32 = 60.0; const ALIKE: f32 = 6.0;
/// No letter moves further than this, in key widths and rows.
const LEAN: f32 = 0.35;
/// What a stroke, a turn and a way add to `Moves` with most people. Whoever adds more strays more than others.
const FIRST: f32 = 0.109; const LAST: f32 = 0.222; const ASIDE: f32 = 0.067; const PACE: f32 = 4.86;
/// As good as so many strokes or turns, and so many ways: that this hand is like others. What an older stroke still counts for when there is a new one.
const LIKE: f32 = 15.0; const STEADY: f32 = 2.0; const ALL: f32 = 5.0; const WAY: f32 = 10.0; pub const KEEP: f32 = 0.99;
/// So many strokes, and sightings of each letter, are borrowed at most.
pub const LENT: f32 = 4.0;
/// Whose strokes they are that are borrowed: of the same hand, of the other one, or of a way to hold the phone that does not say.
#[derive(Clone, Copy, Debug, PartialEq)] pub enum From { Same, Other, Any }
impl Habit {
    /// The mean of the first few, then one that forgets.
    pub fn learn(&mut self, (v, w): &(Vec<(u8, f32, f32)>, Moves)) {
        for &(l, x, y) in v { let l = l as usize; self.seen[l] += 1.0; let r = (1.0 / self.seen[l]).max(0.02); let m = &mut self.mean[l]; m.0 += (x - m.0) * r; m.1 += (y - m.1) * r; }
        let keep = KEEP.powf(w[0]); for (a, b) in self.moves.iter_mut().zip(w) { *a = *a * keep + b; }
    }
    /// How this hand moves, if others move like `m`.
    pub fn manner(&self, m: &Manner) -> Manner {
        let q = &self.moves; let like = |sum: f32, count: f32, usual: f32| ((sum + LIKE * usual) / (count + LIKE) / usual).clamp(0.2, 5.0).sqrt(); let (first, last, aside) = (like(q[1], q[0], FIRST), like(q[2], q[0], LAST), like(q[4], q[3], ASIDE));
        Manner { side: m.side * aside, cut: m.cut * aside, start: m.start * first, end: m.end * last, lift: m.lift * last, pace: (q[6] + STEADY * m.pace) / (q[5] + STEADY), drift: self.past(&m.drift), ..*m }
    }
    /// Until this hand has shown more of how it slides, what another way of holding the phone showed is a guess at it. Left and right mirror each other; where nobody knows which hand
    /// it was, only what both have in common counts. `most`: so many strokes, and sightings of each letter, are borrowed; `LENT` for all that lend together.
    pub fn borrow(&mut self, o: &Habit, from: From, most: f32) {
        if !(most > 0.0) { return; }
        let other = |i: usize| (b"lcbjihgfedsazxwqpukyrvontm"[i] - b'a') as usize;
        for i in 0..26 { let mut add = |j: usize, way: f32, most: f32| { let n = o.seen[j].min(most); let (m, own) = (&mut self.mean[i], self.seen[i]); if n > 0.0 { m.0 += (o.mean[j].0 * way - m.0) * n / (own + n); m.1 += (o.mean[j].1 - m.1) * n / (own + n); self.seen[i] += n; } };
            match from { From::Same => add(i, 1.0, most), From::Other => add(other(i), -1.0, most), From::Any => { add(i, 1.0, most / 2.0); add(other(i), -1.0, most / 2.0); } } }
        // Whatever goes right for one hand goes left for the other: products with one factor of each kind.
        let odd = match from { From::Same => 1.0, From::Other => -1.0, From::Any => 0.0 }; let less = most / o.moves[0].max(most);
        for (i, (a, b)) in self.moves.iter_mut().zip(&o.moves).enumerate() { *a += b * less * if matches!(i, 8 | 11 | 12 | 14 | 16) { odd } else { 1.0 }; }
    }
    /// `Manner::drift`, by least squares.
    fn past(&self, m: &[f32; 6]) -> [f32; 6] {
        let q = &self.moves; let (n, u, v) = (q[0] + ALL, q[14], q[15]); let (a, b, c) = (q[7] + WAY - u * u / n, q[8] - u * v / n, q[9] + WAY - v * v / n); let d = (a * c - b * b).max(1.0); let mut out = *m;
        // The part that is the same for all ways is taken out first, which leaves two unknown numbers for each of right and down.
        for k in 0..2 { let e = q[16 + k]; let (x, y) = (q[10 + k] - u * e / n, q[12 + k] - v * e / n); let (x, y) = ((x * c - y * b) / d, (y * a - x * b) / d); for (i, v) in [(k, x), (k + 2, y), (k + 4, (e - x * u - y * v) / n)] { out[i] += v.clamp(-LEAN, LEAN); } } out
    }
    /// Where the letters are, for whoever slides like this.
    pub fn applied(&self, keys: &Keys) -> Keys {
        if self.seen.iter().all(|&n| n == 0.0) { return *keys; } let n = self.seen.map(|n| n.min(200.0));
        // A straight line through what is known about all letters: thumbs that do not reach the far side are off there and nowhere else.
        let line = |at: [f32; 26], off: [f32; 26]| { let mid = at.iter().sum::<f32>() / 26.0; let (mut n0, mut n1, mut n2, mut t0, mut t1) = (DOUBT, 0.0, EVEN, 0.0, 0.0);
            for i in 0..26 { let x = at[i] - mid; n0 += n[i]; n1 += n[i] * x; n2 += n[i] * x * x; t0 += n[i] * off[i]; t1 += n[i] * x * off[i]; } let d = n0 * n2 - n1 * n1; let (a, b) = ((t0 * n2 - t1 * n1) / d, (n0 * t1 - n1 * t0) / d);
            std::array::from_fn::<f32, 26, _>(|i| at[i] + ((off[i] * n[i] + (a + b * (at[i] - mid)) * ALIKE) / (n[i] + ALIKE)).clamp(-LEAN, LEAN)) };
        let (x, y) = (line(keys.map(|k| k.0), self.mean.map(|m| m.0)), line(keys.map(|k| k.1), self.mean.map(|m| m.1))); std::array::from_fn(|i| (x[i], y[i]))
    }
}
/// Towards the inside of the turn at a letter, and how much of a turn it is, for `lean` and `cut`.
fn turn(keys: &Keys, w: &[usize], i: usize) -> ((f32, f32), f32) {
    if i == 0 || i + 1 == w.len() { return ((1.0, 0.0), 0.0); } let ((a, la), (b, lb)) = (unit(keys[w[i]], keys[w[i - 1]]), unit(keys[w[i]], keys[w[i + 1]])); let v = (a.0 + b.0, a.1 + b.1); let l = (v.0 * v.0 + v.1 * v.1).sqrt();
    (if l > 1e-3 { (v.0 / l, v.1 / l) } else { (1.0, 0.0) }, l * 0.5 * cut(la.min(lb)))
}
fn unit(a: (f32, f32), b: (f32, f32)) -> ((f32, f32), f32) { let v = (b.0 - a.0, b.1 - a.1); let l = (v.0 * v.0 + v.1 * v.1).sqrt().max(1e-6); ((v.0 / l, v.1 / l), l) }
/// Where along a stroke each letter of `word` is drawn, if it is known to mean that: which letter, the place in key widths both ways, and how far along the stroke that is.
pub fn places(raw: &[(f32, f32)], word: &[u8], keys: &Keys, high: f32, m: &Manner) -> Vec<(u8, (f32, f32), f32)> {
    let mut w: Vec<usize> = word.iter().filter(|c| c.is_ascii_lowercase()).map(|c| (c - b'a') as usize).collect(); w.dedup(); if raw.len() < 2 || w.len() < 2 { return vec![]; }
    let Manner { side, lean, cut: vary, start, end, off, back, soft, .. } = *m; let ease = |v: f32| 2.0 * soft * ((1.0 + v / soft).sqrt() - 1.0); let high = ratio(high); let keys = keys.map(|k| (k.0, k.1 * high)); let (p, n, step) = resample(raw, high); let n1 = n - 1;
    let end_at = w.len() - 1; let past = m.past(unit(keys[w[end_at - 1]], keys[w[end_at]]).0);
    let miss = |i: usize, j: usize| { let mut k = keys[w[i]]; if i == end_at { k = (k.0 + past.0, k.1 + past.1); } let (x, y) = (p[j].0 - k.0, p[j].1 - k.1); if i == 0 || i + 1 == w.len() { let s = if i == 0 { start } else { end }; return ease((x * x + y * y) / (2.0 * s * s)); }
        let (d, turn) = turn(&keys, &w, i); let a = x * d.0 + y * d.1 - turn * lean; let b = y * d.0 - x * d.1; ease(a * a / (2.0 * (side * side + (turn * vary).powi(2))) + b * b / (2.0 * side * side)) };
    let waste = 2.0 * back * step; let mut cost: Vec<f32> = (0..n).map(|j| j as f32 * waste + miss(0, j)).collect(); let mut from: Vec<[u8; N]> = vec![[0; N]; w.len()];
    for i in 1..w.len() {
        let (a, (u, long)) = (keys[w[i - 1]], unit(keys[w[i - 1]], keys[w[i]])); let mut best = cost[0]; let mut at = 0; let mut new = vec![FAR; n]; new[0] = best + miss(i, 0);
        for j in 1..n { let (d, _) = unit(p[j - 1], p[j]); let (x, y) = (p[j].0 - a.0, p[j].1 - a.1); let along = (x * u.0 + y * u.1).clamp(0.0, long); let (x, y) = (x - u.0 * along, y - u.1 * along);
            best += off * step * (x * x + y * y) + back * step * (1.0 - d.0 * u.0 - d.1 * u.1); if cost[j] < best { best = cost[j]; at = j; } new[j] = best + miss(i, j); from[i][j] = at as u8; }
        cost = new;
    }
    for (j, c) in cost.iter_mut().enumerate() { *c += (n1 - j) as f32 * waste; }
    let mut j = (0..n).min_by(|&a, &b| cost[a].total_cmp(&cost[b])).unwrap_or(n1); let mut out = vec![];
    for i in (0..w.len()).rev() { out.push((w[i] as u8, p[j], j as f32 * step)); j = from[i][j] as usize; } out.reverse(); out
}
/// The same for learning how somebody slides: for every letter how far it is from the middle of its key, in key widths and rows, less what turning there explains. `keys` are where
/// the letters were looked for, `middle` is where their keys are. `ms`: see `Glider::ms`.
pub fn trace(raw: &[(f32, f32)], ms: &[f32], word: &[u8], keys: &Keys, middle: &Keys, high: f32, m: &Manner) -> (Vec<(u8, f32, f32)>, Moves) {
    let mut q = [0.0; MOVES]; let mut at = places(raw, word, keys, high, m); let high = ratio(high); let keys = keys.map(|k| (k.0, k.1 * high)); let w: Vec<usize> = at.iter().map(|a| a.0 as usize).collect(); if at.is_empty() { return (vec![], q); }
    let last = w.len() - 1; let to = unit(keys[w[last - 1]], keys[w[last]]).0; let past = m.past(to); at[last].1.0 -= past.0; at[last].1.1 -= past.1;
    // Turns explain no more than how far inside it is, and nothing if it is outside.
    let out: Vec<_> = at.iter().enumerate().map(|(i, &(l, p, _))| { let (d, much) = turn(&keys, &w, i); let mid = much * m.lean; let (k, q) = (middle[w[i]], keys[w[i]]); let mid = mid.min((p.0 - q.0) * d.0 + (p.1 - q.1) * d.1).max(0.0); (l, p.0 - d.0 * mid - k.0, (p.1 - d.1 * mid) / high - k.1) }).collect();
    // Something else was drawn, or the hand slipped.
    if out.iter().any(|o| o.1.abs() > 1.2 || o.2.abs() > 1.0) { return (vec![], q); }
    let off = |i: usize| (at[i].1.0 - keys[w[i]].0, at[i].1.1 - keys[w[i]].1); let square = |a: (f32, f32)| a.0 * a.0 + a.1 * a.1; q[0] = 1.0; q[1] = square(off(0)); q[2] = square(off(last));
    for i in 1..last { let (d, much) = turn(&keys, &w, i); if much < 0.4 { continue; } let e = off(i); q[3] += 1.0; q[4] += (e.1 * d.0 - e.0 * d.1).powi(2); }
    if credible(ms, raw.len()) { let (_, n, step) = resample(raw, high); let when = clock(raw, ms, high, n, step); let when = |i: usize| when[((at[i].2 / step).round() as usize).min(n - 1)]; for i in 1..=last { q[5] += 1.0; q[6] += hop(when(i) - when(i - 1), unit(keys[w[i - 1]], keys[w[i]]).1); } }
    let (e, u) = (off(last), to); for (a, b) in q[7..].iter_mut().zip([u.0 * u.0, u.0 * u.1, u.1 * u.1, e.0 * u.0, e.1 * u.0, e.0 * u.1, e.1 * u.1, u.0, u.1, e.0, e.1]) { *a = b; }
    (out, q)
}

fn ratio(high: f32) -> f32 { if high > 0.0 { high.clamp(0.6, 2.2) } else { HIGH } }

/// Whether these can be the times of so many points. Nothing is read from others, nor learned.
fn credible(ms: &[f32], n: usize) -> bool { ms.len() == n && n > 1 && ms.windows(2).all(|t| t[0] <= t[1]) && (10.0..=60_000.0).contains(&(ms[n - 1] - ms[0])) }
/// When the finger was at the points that `resample` makes.
fn clock(raw: &[(f32, f32)], ms: &[f32], high: f32, n: usize, step: f32) -> [f32; N] {
    let seg = |i: usize| (raw[i + 1].0 - raw[i].0).hypot((raw[i + 1].1 - raw[i].1) * high); let mut out = [ms[0]; N]; let (mut i, mut done, mut l) = (0, 0.0, seg(0));
    for (j, o) in out.iter_mut().enumerate().take(n).skip(1) { let want = step * j as f32; while i + 2 < raw.len() && done + l < want { done += l; i += 1; l = seg(i); } *o = ms[i] + (ms[i + 1] - ms[i]) * if l > 0.0 { ((want - done) / l).clamp(0.0, 1.0) } else { 0.0 }; }
    out[n - 1] = ms[ms.len() - 1]; out
}
/// The smallest number, eight at a time.
#[inline] fn least(v: &[f32]) -> f32 {
    let less = |a: f32, b: f32| if b < a { b } else { a }; let c = v.chunks_exact(8); let rest = c.remainder(); let mut m = [FAR; 8];
    for c in c { for i in 0..8 { m[i] = less(m[i], c[i]); } } m.into_iter().chain(rest.iter().copied()).fold(FAR, less)
}
/// Evenly spaced points, `STEP` apart unless that makes too many; how many, and how far apart they came out.
fn resample(raw: &[(f32, f32)], high: f32) -> ([(f32, f32); N], usize, f32) {
    let q = |i: usize| (raw[i].0, raw[i].1 * high); let seg = |i: usize| { let (a, b) = (q(i), q(i + 1)); ((b.0 - a.0).powi(2) + (b.1 - a.1).powi(2)).sqrt() };
    let len: f32 = (0..raw.len() - 1).map(seg).sum(); let n = ((len / STEP).ceil() as usize + 1).clamp(3, N); let step = len / (n - 1) as f32;
    let mut out = [q(0); N]; let (mut i, mut done, mut l) = (0, 0.0, seg(0));
    for (j, o) in out.iter_mut().enumerate().take(n).skip(1) {
        let want = step * j as f32; while i + 2 < raw.len() && done + l < want { done += l; i += 1; l = seg(i); }
        let f = if l > 0.0 { ((want - done) / l).clamp(0.0, 1.0) } else { 0.0 }; let (a, b) = (q(i), q(i + 1)); *o = (a.0 + (b.0 - a.0) * f, a.1 + (b.1 - a.1) * f);
    }
    (out, n, step)
}

/// Unit-square QWERTY geometry; hosts override it with the real one.
pub fn qwerty() -> Keys { let mut k = [(0.0, 0.0); 26]; for (r, (row, off)) in [("qwertyuiop", 0.5), ("asdfghjkl", 1.0), ("zxcvbnm", 2.0)].iter().enumerate() { for (i, c) in row.bytes().enumerate() { k[(c - b'a') as usize] = (off + i as f32, r as f32 + 0.5); } } k }

