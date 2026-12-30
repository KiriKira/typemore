//! The language model of `zh.bin`, made anew from the counts of `count-zh`: pairs of words, triples where they tell more than the pair,
//! classes of words for pairs that were never seen, and how likely a text is to end after a word. Everything else of the file stays as it is.
//!
//! Pairs and triples are kept where they make the text that was counted likelier by enough (`PAIRS`, `TRIPLES`, in counts times nats).
//! What a kept one does not explain goes to the next lower level, with absolute discounting. The lower level is made of what is left
//! over (as Kneser-Ney does with what is not kept), so that a word that comes mostly in kept pairs is not offered for others as often.
use crate::{classes::cluster, ngram::{shard, vocab, DIGIT, EOS, LIM, SH}};
use typemore_core::{bin::{Container, Ranked, Writer}, zhdict::ZhDict};
use std::{collections::HashMap, fs, path::Path, sync::{atomic::{AtomicUsize, Ordering}, Mutex}, time::Instant};

fn env(k: &str, d: f64) -> f64 { std::env::var(k).ok().and_then(|v| v.parse().ok()).unwrap_or(d) }
/// `f(i)` for every i below `n`, four at a time, in order.
pub fn par<T: Send>(n: usize, f: impl Fn(usize) -> T + Sync) -> Vec<T> { let next = AtomicUsize::new(0); let out: Vec<Mutex<Option<T>>> = (0..n).map(|_| Mutex::new(None)).collect(); std::thread::scope(|s| for _ in 0..4 { s.spawn(|| loop { let i = next.fetch_add(1, Ordering::Relaxed); if i >= n { break; } let r = f(i); *out[i].lock().unwrap() = Some(r); }); }); out.into_iter().map(|x| x.into_inner().unwrap().unwrap()).collect() }
/// The least that is left over for what was not seen after a word.
const ROW: f64 = 0.02;
/// How likely what is typed ends where it does although the text goes on, because somebody pauses there.
const PAUSE: f64 = 0.1;
const LOW: u64 = LIM as u64 - 1;
/// What comes after a digit is only counted for itself: it says nothing about how likely a word is after another, or about classes.
fn digit(x: &(u64, f32)) -> bool { (x.0 >> 20) as u32 == DIGIT }

/// One file of counts and its weight.
struct Counts { m: memmap2::Mmap, w: f64, lens: Vec<usize> }
impl Counts {
    // SAFETY: nobody writes to it meanwhile.
    fn open(p: &str, w: f64) -> Self { let m = unsafe { memmap2::Mmap::map(&fs::File::open(p).unwrap_or_else(|e| panic!("{p}: {e}"))).unwrap() }; let lens = (0..SH).map(|i| u64::from_le_bytes(m[i * 8..i * 8 + 8].try_into().unwrap()) as usize).collect(); Counts { m, w, lens } }
    fn part(&self, s: usize, f: &mut impl FnMut(u64, f64)) { let at = SH * 8 + self.lens[..s].iter().sum::<usize>() * 12; let n = self.lens[s]; let (k, c) = (&self.m[at..at + n * 8], &self.m[at + n * 8..at + n * 12]); for i in 0..n { f(u64::from_le_bytes(k[i * 8..i * 8 + 8].try_into().unwrap()), u32::from_le_bytes(c[i * 4..i * 4 + 4].try_into().unwrap()) as f64 * self.w); } }
}
/// Part `s` of all files together, weighted.
fn merged(fs: &[Counts], s: usize) -> Vec<(u64, f32)> {
    let mut v: Vec<(u64, f64)> = Vec::with_capacity(fs.iter().map(|f| f.lens[s]).sum()); for f in fs { f.part(s, &mut |k, c| v.push((k, c))); } v.sort_unstable_by_key(|x| x.0);
    v.chunk_by(|a, b| a.0 == b.0).map(|g| (g[0].0, g.iter().map(|x| x.1).sum::<f64>() as f32)).collect()
}
/// Where the rows of a sorted part begin and end: (first word, from, to).
fn rows(b: &[(u64, f32)]) -> Vec<(u32, usize, usize)> { let mut o = vec![]; let mut at = 0; for g in b.chunk_by(|x, y| x.0 >> 20 == y.0 >> 20) { o.push(((g[0].0 >> 20) as u32, at, at + g.len())); at += g.len(); } o }
/// How much likelier than on its own a word of one class is after one of another; 1 without classes.
struct Fac { k: usize, g: Vec<u16>, c: Vec<u16>, f: Vec<f32> }
impl Fac { #[inline] fn of(&self, h: u32, w: usize) -> f64 { if self.k == 0 || h == DIGIT || w >= LIM as usize { 1.0 } else { self.f[self.g[h as usize] as usize * self.k + self.c[w] as usize] as f64 } } }
/// Probabilities of the pairs that are kept, and per first word what is left for the others and how likely the text ends there.
struct Model { p: Vec<Vec<f32>>, bo: Vec<f32>, eos: Vec<f32> }

/// lm-zh ZH.BIN COUNTS OUT NAME:WEIGHT...  PAIRS, TRIPLES: how much a pair or a triple must be worth, CLASSES: how many classes, 0 for none.
pub fn build(bin: &str, dir: &str, out: &str, corpora: &[&str]) {
    let t0 = Instant::now(); let (t2, t3, k) = (env("PAIRS", 100.0), env("TRIPLES", 200.0), env("CLASSES", 512.0) as usize); let (d2, d3) = (2.0, 2.0);
    let base = Container::open(Path::new(bin)).unwrap(); let d = ZhDict::open(Path::new(bin)).unwrap(); let v = vocab(&d); let nv = v.len() + 2;
    let ws: Vec<(&str, f64)> = corpora.iter().map(|x| { let (n, w) = x.rsplit_once(':').unwrap(); (n, w.parse().unwrap()) }).collect(); let open = |t: &str| -> Vec<Counts> { ws.iter().map(|(n, w)| Counts::open(&format!("{dir}/{n}.{t}"), *w)).collect() };
    let mut c1 = vec![0f64; nv]; for (n, w) in &ws { let b = fs::read(format!("{dir}/{n}.uni")).unwrap(); assert_eq!(b.len(), nv * 8, "{n}.uni was counted with another dictionary"); for (c, x) in c1.iter_mut().zip(b.chunks_exact(8)) { *c += u64::from_le_bytes(x.try_into().unwrap()) as f64 * w; } }
    let tokens: f64 = c1[2..].iter().sum(); eprintln!("[{:.0?}] {:.0}M words counted, weighted", t0.elapsed(), tokens / 1e6);
    // How likely words are on their own: counted, and some of what the dictionary says, for those the texts lack.
    let own: Vec<f64> = (0..nv).map(|i| if i < 2 { 0.0 } else { (-v[i - 2].1 as f64).exp() }).collect(); let all: f64 = own.iter().sum();
    let p1: Vec<f64> = (0..nv).map(|i| 0.7 * if i > 1 { c1[i] / tokens } else { 0.0 } + 0.3 * own[i] / all).collect();
    let bf = open("bi"); let mut bi: Vec<Vec<(u64, f32)>> = par(SH, |s| merged(&bf, s)); drop(bf); eprintln!("[{:.0?}] {:.0}M pairs", t0.elapsed(), bi.iter().map(|b| b.len()).sum::<usize>() as f64 / 1e6);

    // Which pairs are worth keeping, when `pb` is what the word is worth after any other.
    let pick = |bi: &[Vec<(u64, f32)>], s: usize, pb: &[f64], fac: &Fac| -> Vec<bool> { let b = &bi[s]; let mut keep = vec![false; b.len()]; for (h, from, to) in rows(b) { let r = &b[from..to]; let n: f64 = r.iter().map(|x| x.1 as f64).sum(); let bo = (1.0 - r.iter().map(|x| (x.1 as f64 - d2).max(0.0) / n).sum::<f64>()).clamp(ROW, 1.0);
        for (i, x) in r.iter().enumerate() { let w = (x.0 & LOW) as usize; if w == EOS as usize { continue; } let c = x.1 as f64; let low = bo * pb[w] * fac.of(h, w); keep[from + i] = c * (((c - d2).max(0.0) / n + low) / low).ln() > t2; } } keep };
    let model = |bi: &[Vec<(u64, f32)>], keep: &[Vec<bool>], pb: &[f64], fac: &Fac| -> Model { let mut m = Model { p: vec![], bo: vec![1.0; LIM as usize], eos: vec![0.0; LIM as usize] };
        for (p, bos) in par(SH, |s| { let b = &bi[s]; let mut p = vec![0f32; b.len()]; let mut bos = vec![]; for (h, from, to) in rows(b) { let n = b[from..to].iter().map(|x| x.1 as f64).sum::<f64>().max(1e-9); let (mut kept, mut eos) = (0.0, 0.0);
            for i in from..to { let w = (b[i].0 & LOW) as u32; if w == EOS { eos = b[i].1 as f64 / n; kept += eos; } else if keep[s][i] { kept += (b[i].1 as f64 - d2).max(0.0) / n; } }
            let bo = (1.0 - kept).clamp(ROW, 1.0); for i in from..to { let w = (b[i].0 & LOW) as usize; if keep[s][i] { p[i] = ((b[i].1 as f64 - d2).max(0.0) / n + bo * pb[w] * fac.of(h, w)) as f32; } } bos.push((h, bo as f32, eos as f32)); } (p, bos) }) {
            m.p.push(p); for (h, bo, e) in bos { m.bo[h as usize] = bo; m.eos[h as usize] = e; } } m };
    // What is left of every word's count where it comes second, once the kept pairs have taken theirs; and some of `p1`.
    let back = |bi: &[Vec<(u64, f32)>], keep: &[Vec<bool>]| -> Vec<f64> { let mut r = vec![0f64; nv]; for part in par(8, |g| { let mut r = vec![0f64; LIM as usize]; for s in (g..SH).step_by(8) { for (x, k) in bi[s].iter().zip(&keep[s]).filter(|x| !digit(x.0)) { r[(x.0 & LOW) as usize] += if *k { (x.1 as f64).min(d2) } else { x.1 as f64 }; } } r }) { for (a, b) in r.iter_mut().zip(part) { *a += b; } }
        r[0] = 0.0; r[1] = 0.0; let z: f64 = r.iter().sum(); (0..nv).map(|i| 0.9 * r[i] / z + 0.1 * p1[i]).collect() };
    let factors = |bi: &[Vec<(u64, f32)>], keep: &[Vec<bool>], g: &[u16], c: &[u16]| -> Vec<f32> { let mut j = vec![0f64; k * k]; for part in par(8, |q| { let mut j = vec![0f64; k * k]; for s in (q..SH).step_by(8) { for (x, kp) in bi[s].iter().zip(&keep[s]).filter(|x| !digit(x.0)) { let w = (x.0 & LOW) as usize; if w != EOS as usize { j[g[(x.0 >> 20) as usize] as usize * k + c[w] as usize] += if *kp { (x.1 as f64).min(d2) } else { x.1 as f64 }; } } } j }) { for (a, b) in j.iter_mut().zip(part) { *a += b; } }
        let z: f64 = j.iter().sum(); let (mut row, mut col) = (vec![0f64; k], vec![0f64; k]); for i in 0..k * k { row[i / k] += j[i]; col[i % k] += j[i]; }
        (0..k * k).map(|i| { let q = col[i % k] / z; (((j[i] + 20.0 * q) / (row[i / k] + 20.0)) / q.max(1e-12)) as f32 }).collect() };
    let mut fac = Fac { k: 0, g: vec![], c: vec![], f: vec![] };
    let mut keep: Vec<Vec<bool>> = par(SH, |s| pick(&bi, s, &p1, &fac)); let mut pb = back(&bi, &keep); eprintln!("[{:.0?}] {:.2}M pairs kept", t0.elapsed(), keep.iter().flatten().filter(|x| **x).count() as f64 / 1e6);
    if k > 0 {
        // Classes from what the kept pairs leave over, then the pairs again, now that the classes explain some of them.
        let left: Vec<Vec<(u64, f32)>> = par(SH, |s| bi[s].iter().zip(&keep[s]).filter(|x| x.0 .0 & LOW != EOS as u64 && !digit(x.0)).map(|(x, kp)| (x.0, if *kp { x.1.min(d2 as f32) } else { x.1 })).collect());
        let cl = cluster(&left, LIM as usize, k, 12); drop(left); fac = Fac { k, f: factors(&bi, &keep, &cl.g, &cl.c), g: cl.g, c: cl.c }; eprintln!("[{:.0?}] {k} classes", t0.elapsed());
        for _ in 0..2 { keep = par(SH, |s| pick(&bi, s, &pb, &fac)); pb = back(&bi, &keep); fac.f = factors(&bi, &keep, &fac.g, &fac.c); }
        eprintln!("[{:.0?}] {:.2}M pairs kept", t0.elapsed(), keep.iter().flatten().filter(|x| **x).count() as f64 / 1e6);
    }
    let mut m = model(&bi, &keep, &pb, &fac);

    // Triples, from first two words that come together at least 8 times, and of which the third came at least 6 times.
    let mut tri: Vec<Vec<(u64, f32)>> = vec![vec![]; SH]; let mut ctx: HashMap<u64, f32> = HashMap::new();
    if t3 > 0.0 {
        let tf = open("tri"); let find = |b: u32, c: u32| -> Option<f32> { let s = shard(b as u64); let k = (b as u64) << 20 | c as u64; bi[s].binary_search_by_key(&k, |x| x.0).ok().filter(|&i| keep[s][i]).map(|i| m.p[s][i]) };
        let got = par(SH, |s| { let t = merged(&tf, s); let mut o = vec![];
            for g in t.chunk_by(|x, y| x.0 >> 20 == y.0 >> 20) { let n: f64 = g.iter().map(|x| x.1 as f64).sum(); if n < 8.0 { continue; } let bo = (1.0 - g.iter().map(|x| (x.1 as f64 - d3).max(0.0) / n).sum::<f64>()).clamp(ROW, 1.0); let b = ((g[0].0 >> 20) & LOW) as u32;
                for x in g { let c = x.1 as f64; let w = (x.0 & LOW) as u32; if c < 6.0 || w == EOS { continue; } let low = find(b, w).map_or(m.bo[b as usize] as f64 * pb[w as usize] * fac.of(b, w as usize), |p| p as f64); if c * (((c - d3) / n + bo * low) / (bo * low)).ln() > t3 { o.push((*x, n as f32)); } } }
            o });
        drop(tf); for (s, g) in got.into_iter().enumerate() { for (x, n) in g { ctx.insert(x.0 >> 20, n); tri[s].push(x); } }
        // The first two words must be a pair that is kept, and what the triples explain is not for the pairs to explain.
        let mut more = 0; for ab in ctx.keys() { let s = shard(ab >> 20); if let Ok(i) = bi[s].binary_search_by_key(ab, |x| x.0) { if !keep[s][i] { keep[s][i] = true; more += 1; } } }
        for x in tri.iter().flatten() { let bc = x.0 & ((1u64 << 40) - 1); let s = shard(bc >> 20); if let Ok(i) = bi[s].binary_search_by_key(&bc, |y| y.0) { bi[s][i].1 = (bi[s][i].1 - (x.1 - d3 as f32)).max(0.0); } }
        eprintln!("[{:.0?}] {:.2}M triples after {:.2}M pairs, {:.2}M of those kept only for them", t0.elapsed(), tri.iter().map(Vec::len).sum::<usize>() as f64 / 1e6, ctx.len() as f64 / 1e6, more as f64 / 1e6);
        pb = back(&bi, &keep); if k > 0 { fac.f = factors(&bi, &keep, &fac.g, &fac.c); } m = model(&bi, &keep, &pb, &fac);
    }

    // Numbers in the file: the words that some kept pair has, likeliest first; 0 is the beginning of the text and the last one a digit.
    let mut used = vec![false; LIM as usize]; for (b, k) in bi.iter().zip(&keep) { for (x, _) in b.iter().zip(k).filter(|x| *x.1) { used[(x.0 >> 20) as usize] = true; used[(x.0 & LOW) as usize] = true; } }
    let mut order: Vec<u32> = (2..LIM).filter(|&i| used[i as usize]).collect(); order.sort_by(|&a, &b| p1[b as usize].total_cmp(&p1[a as usize]).then(a.cmp(&b)));
    let mut id = vec![u32::MAX; LIM as usize]; id[0] = 0; for (i, &w) in order.iter().enumerate() { id[w as usize] = i as u32 + 1; } id[DIGIT as usize] = order.len() as u32 + 1; let n = order.len() + 2; let word = |i: usize| if i == 0 { 0 } else { order.get(i - 1).map_or(DIGIT as usize, |&w| w as usize) };
    let q = |p: f64| ((-p.max(1e-12).ln() / 0.005).round().clamp(0.0, 4095.0)) as u32; let small = |p: f64, step: f64| (-p.max(1e-9).ln() / step).round().clamp(0.0, 255.0) as u8;
    let mut rs: Vec<Vec<(u32, u32, u64)>> = vec![vec![]; n]; for s in 0..SH { for (i, x) in bi[s].iter().enumerate() { if keep[s][i] { rs[id[(x.0 >> 20) as usize] as usize].push((id[(x.0 & LOW) as usize], q(m.p[s][i] as f64), x.0)); } } }
    let mut ts: HashMap<u64, Vec<(u32, f32)>> = HashMap::new(); for x in tri.iter().flatten() { ts.entry(x.0 >> 20).or_default().push(((x.0 & LOW) as u32, x.1)); }
    // Pairs by their first word; the triples of a pair in a row of their own, with what they leave over in the top 8 bits.
    let (mut brow, mut bbo, mut big, mut has, mut trow, mut tr) = (vec![0u32], vec![], vec![], vec![], vec![], vec![]);
    for (i, r) in rs.iter_mut().enumerate() { r.sort_unstable(); bbo.push(small(m.bo[word(i)] as f64, 0.02));
        for &(w, c, key) in r.iter() {
            if let Some(t) = ts.get(&key) { let nn = ctx[&key] as f64; let b = (key & LOW) as u32; let s = shard(b as u64); let bo = (1.0 - t.iter().map(|x| (x.1 as f64 - d3) / nn).sum::<f64>()).clamp(ROW, 1.0);
                let mut e: Vec<u32> = t.iter().filter(|x| id[x.0 as usize] != u32::MAX).map(|x| { let k = (b as u64) << 20 | x.0 as u64; let low = bi[s].binary_search_by_key(&k, |y| y.0).ok().filter(|&i| keep[s][i]).map_or(m.bo[b as usize] as f64 * pb[x.0 as usize] * fac.of(b, x.0 as usize), |i| m.p[s][i] as f64); id[x.0 as usize] << 12 | q((x.1 as f64 - d3) / nn + bo * low) }).collect(); e.sort_unstable();
                if !e.is_empty() { has.push(big.len()); trow.push(tr.len() as u32 | (small(bo, 0.02) as u32) << 24); tr.extend(e); } }
            big.push(w << 12 | c); }
        brow.push(big.len() as u32); }
    assert!(tr.len() < 1 << 24, "too many triples for TROW"); trow.push(tr.len() as u32);
    // Every word of the dictionary with a number: the number and the cost of its reading, then the cost without a pair and its class as the second of one.
    let mut of: HashMap<&str, u32> = HashMap::new(); for (i, &w) in order.iter().enumerate() { of.insert(&v[w as usize - 2].0, i as u32 + 1); } let alone: HashMap<&str, f32> = v.iter().map(|x| (x.0.as_str(), x.1)).collect();
    let cls = |i: usize, second: bool| -> u32 { if k == 0 || i == n - 1 { 0xffff } else { (if second { fac.c[word(i)] } else { fac.g[word(i)] }) as u32 } };
    let (mut lhas, mut lmid) = (vec![], vec![]); let mut lmwd = vec![0u32; n]; lmwd[n - 1] = u32::MAX; let mut best = vec![f32::MAX; n]; let mut t = String::new();
    for w in 0..d.words() as u32 { t.clear(); d.push_text(w, &mut t); let Some(&l) = of.get(t.as_str()) else { continue }; let share = match d.lm_of(w) { (u32::MAX, _) => (d.cost(w) - alone[t.as_str()]).max(0.0), (_, s) => s };
        let q = (share / 0.02).round().min(4095.0) as u32; let back = -pb[word(l as usize)].ln() + q as f64 * 0.02; lhas.push(w as usize); lmid.extend([l | q << 20, ((back / 0.005).round().min(65535.0) as u32) << 16 | cls(l as usize, true)]); if share < best[l as usize] { best[l as usize] = share; lmwd[l as usize] = w; } }
    let be: Vec<u32> = (0..n).map(|i| cls(i, false) << 8 | if i == 0 { 0 } else { let p = m.eos[word(i)] as f64; small(p + PAUSE * (1.0 - p), 0.01) as u32 }).collect();

    let mut wr = Writer::default(); let mut level = base.sec::<u32>(b"LEVL").unwrap().to_vec();
    for tag in [b"NLAB", b"NCHB", b"NCHD", b"NWOB", b"NWOD", b"NMAX", b"WCST", b"WTXT", b"ASTR", b"EKEY", b"EVAL", b"GBKT", b"GOFB", b"GOFD", b"GTXT", b"GCST", b"GIDS"] { if let Ok(s) = base.sec::<u8>(tag) { wr.add(tag, &s); } }
    let (x, y) = Ranked::encode(d.words(), lhas.into_iter()); wr.add(b"LHAS", &x); wr.add(b"LRNK", &y); wr.add(b"LMI2", &lmid); wr.add(b"LMWD", &lmwd); wr.add(b"BROW", &brow); wr.add(b"BBOF", &bbo); wr.add(b"BIGR", &big); wr.add(b"LMBE", &be);
    if k > 0 { wr.add(b"CLSM", &fac.f.iter().map(|&x| ((-x.max(1e-9).ln() + 6.0) / 0.06).round().clamp(0.0, 255.0) as u8).collect::<Vec<_>>()); }
    if !tr.is_empty() { let (x, y) = Ranked::encode(big.len(), has.into_iter()); wr.add(b"THAS", &x); wr.add(b"TRNK", &y); wr.add(b"TROW", &trow); wr.add(b"TRIG", &tr); }
    // Learned words find theirs by number as long as this is the same.
    let all = wr.to_bytes(); let h = all.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3)); level[1] = (h ^ h >> 32) as u32; wr.add(b"LEVL", &level);
    eprintln!("[{:.0?}] {} words, {:.2}M pairs, {:.2}M triples", t0.elapsed(), n, big.len() as f64 / 1e6, tr.len() as f64 / 1e6); wr.write(Path::new(out)).unwrap();
}
