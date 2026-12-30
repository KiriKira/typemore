//! Classes of words by what stands next to them: words are put into the class, as the first of a pair and as the second, that makes the
//! classes of the two tell most about each other (information-theoretic co-clustering). `build_lm` uses them for pairs that were never seen.
use std::sync::atomic::{AtomicU16, Ordering};
pub struct Classes { /** as the word before */ pub g: Vec<u16>, /** as the word after */ pub c: Vec<u16> }
/// `pairs`: by part, (first << 20 | second, weight). `n` words in `k` classes (a multiple of 16), at most `rounds` times each side. The same pairs always give the same classes.
pub fn cluster(pairs: &[Vec<(u64, f32)>], n: usize, k: usize, rounds: usize) -> Classes {
    let mut r = 88172645463325252u64; let mut rnd = || { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 20) as usize };
    // Words are numbered by how common they are: the common ones begin apart.
    let mut cl = Classes { g: (0..n).map(|i| if i < k { i as u16 } else { (rnd() % k) as u16 }).collect(), c: (0..n).map(|i| if i < k { i as u16 } else { (rnd() % k) as u16 }).collect() };
    let mask = (1u64 << 20) - 1; let mut m = vec![0f32; n * k]; let mut last = f64::MIN;
    for round in 0..rounds * 2 {
        // Which side is put into classes anew; every word gets, for every class on the other side, how often it is next to it.
        let second = round % 2 == 0; m.iter_mut().for_each(|x| *x = 0.0);
        { let rows: Vec<&mut [f32]> = m.chunks_mut(k).collect(); let mut by: Vec<Vec<&mut [f32]>> = (0..4).map(|_| vec![]).collect(); for (i, r) in rows.into_iter().enumerate() { by[i % 4].push(r); }
          // Every thread has its own words, and adds up what belongs to them in the same order every time.
          std::thread::scope(|s| for (t, mut mine) in by.into_iter().enumerate() { let cl = &cl; s.spawn(move || for p in pairs { for &(x, w) in p { let (a, b) = ((x >> 20) as usize, (x & mask) as usize); let (row, col) = if second { (b, cl.g[a]) } else { (a, cl.c[b]) }; if row % 4 == t { mine[row / 4][col as usize] += w; } } }); }); }
        let own = if second { &cl.c } else { &cl.g }; let mut joint = vec![0f64; k * k];
        for i in 0..n { let row = &m[i * k..(i + 1) * k]; let t = own[i] as usize; for j in 0..k { joint[t * k + j] += row[j] as f64; } }
        let total: f64 = joint.iter().sum(); let (mut row, mut col) = (vec![0f64; k], vec![0f64; k]); for i in 0..k * k { row[i / k] += joint[i]; col[i % k] += joint[i]; }
        let mi: f64 = (0..k * k).filter(|&i| joint[i] > 0.0).map(|i| joint[i] / total * (joint[i] * total / (row[i / k] * col[i % k])).ln()).sum();
        eprintln!("   classes, round {round}: {mi:.4} nats"); if mi - last < 1e-4 && round > 6 { break; } last = mi;
        // A word goes to the class that makes what stands next to it likeliest.
        let lp: Vec<f32> = (0..k * k).map(|i| { let (t, j) = (i / k, i % k); ((joint[i] + 50.0 * col[j] / total) / (row[t] + 50.0)).max(1e-12).ln() as f32 }).collect();
        let new: Vec<AtomicU16> = own.iter().map(|&x| x.into()).collect();
        crate::build_lm::par(n.div_ceil(512), |p| for i in p * 512..(p * 512 + 512).min(n) {
            let v = &m[i * k..(i + 1) * k]; let nz: Vec<(usize, f32)> = v.iter().copied().enumerate().filter(|x| x.1 > 0.0).collect(); if nz.is_empty() { continue; } let mut best = (f32::MIN, 0);
            // Most words have few neighbours; the others are added up sixteen at a time.
            for t in 0..k { let l = &lp[t * k..(t + 1) * k]; let s: f32 = if nz.len() * 4 < k { nz.iter().map(|x| x.1 * l[x.0]).sum() } else { let mut acc = [0f32; 16]; for (a, b) in v.chunks_exact(16).zip(l.chunks_exact(16)) { for q in 0..16 { acc[q] += a[q] * b[q]; } } acc.iter().sum() }; if s > best.0 { best = (s, t); } }
            new[i].store(best.1 as u16, Ordering::Relaxed); });
        let new: Vec<u16> = new.into_iter().map(AtomicU16::into_inner).collect(); if second { cl.c = new; } else { cl.g = new; }
    }
    cl
}
