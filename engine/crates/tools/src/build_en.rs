use typemore_core::{bin::{Mono, Writer}, en::STEP};
use std::{collections::HashMap, fs, path::Path};

fn toks(l: &str, f: &mut impl FnMut(Option<&str>)) { f(None); for t in l.split(|c: char| !(c.is_ascii_alphabetic() || c == '\'')) { let t = t.trim_matches('\''); if t.is_empty() { continue; } f(Some(t)); } }

/// Common misspellings that word lists carry along. In the dictionary they would never be corrected.
const WRONG: &[&str] = &["definately", "seperate", "seperately", "occured", "untill", "wierd", "alot", "recieve", "beleive", "tommorow", "tomorow", "goverment", "neccessary", "acheive", "wich", "thier"];

pub fn build(aosp: &str, corpus: &str, extra: &[&str], out: &str) {
    let mut words: HashMap<String, f64> = HashMap::new(); // display form -> prior
    for l in fs::read_to_string(aosp).unwrap().lines() {
        let l = l.trim(); if !l.starts_with("word=") { continue; } let g = |k: &str| l.split(',').find_map(|p| p.strip_prefix(k)); let w = g("word=").unwrap(); let f: f64 = g("f=").unwrap_or("0").parse().unwrap();
        if f < 1.0 || l.contains("not_a_word=true") || !w.is_ascii() || w.len() > 24 || WRONG.contains(&w) || w.ends_with("'s") && !matches!(w, "it's" | "that's" | "what's" | "he's" | "she's" | "there's" | "let's" | "who's" | "here's" | "where's" | "how's") { continue; }
        words.insert(w.into(), (f / 255.0 * 11.0).exp());
    }
    for e in extra { for l in fs::read_to_string(e).unwrap().lines() { if l.starts_with('#') || !l.contains('\t') { continue; } let w = l.split('\t').next().unwrap(); if w.len() >= 2 && w.len() <= 24 && w.bytes().all(|b| b.is_ascii_alphanumeric() || b"+-.".contains(&b)) { let has = WRONG.contains(&w.to_lowercase().as_str()) || words.contains_key(&w.to_lowercase()) || words.contains_key(w); if !has { words.insert(w.into(), 40.0); } } } }
    let mut list: Vec<String> = words.keys().cloned().collect(); list.sort();
    let mut low: HashMap<&str, Vec<u32>> = HashMap::new(); let lows: Vec<String> = list.iter().map(|w| w.to_ascii_lowercase()).collect(); for (i, l) in lows.iter().enumerate() { low.entry(l).or_default().push(i as u32); }
    let exact: HashMap<&str, u32> = list.iter().enumerate().map(|(i, w)| (w.as_str(), i as u32)).collect();
    // SAFETY: the corpus is not modified while mapped.
    let m = unsafe { memmap2::Mmap::map(&fs::File::open(corpus).unwrap()).unwrap() }; let n = list.len(); let th = 4; let sz = m.len() / th;
    let parts: Vec<(Vec<f64>, HashMap<u64, u32>)> = std::thread::scope(|s| (0..th).map(|t| { let (m, low, exact) = (&m, &low, &exact); s.spawn(move || {
        let (mut c, mut b) = (vec![0f64; n], HashMap::<u64, u32>::new()); let mut p = NONE; let mut first = true;
        for l in m[t * sz..if t + 1 == th { m.len() } else { (t + 1) * sz }].split(|&x| x == b'\n') { let Ok(l) = std::str::from_utf8(l) else { continue };
            toks(l, &mut |w| { let Some(w) = w else { p = NONE; first = true; return }; let lw = w.to_ascii_lowercase();
                let id = if !first { exact.get(w).copied() } else { None }.or_else(|| exact.get(lw.as_str()).copied()).or_else(|| low.get(lw.as_str()).map(|v| v[0])); first = false;
                let Some(i) = id else { p = NONE; return }; c[i as usize] += 1.0; if p != NONE { *b.entry((p as u64) << 32 | i as u64).or_default() += 1; } p = i; }); }
        (c, b) }) }).collect::<Vec<_>>().into_iter().map(|h| h.join().unwrap()).collect());
    let mut c = vec![0f64; n]; let mut bi: HashMap<u64, u32> = HashMap::new(); for (a, b) in parts { for i in 0..n { c[i] += a[i]; } for (k, v) in b { *bi.entry(k).or_default() += v; } }
    let tot: f64 = c.iter().sum(); let pz: f64 = words.values().sum(); let p: Vec<f64> = (0..n).map(|i| 0.7 * c[i] / tot + 0.3 * words[&list[i]] / pz + 1e-9).collect();
    let mut es: Vec<u32> = (0..n as u32).collect(); es.sort_by(|&a, &b| lows[a as usize].cmp(&lows[b as usize]).then(p[b as usize].total_cmp(&p[a as usize])));
    let (mut label, mut child, mut word, mut ord) = (vec![0u8], vec![], vec![], vec![]); let mut q = vec![(0usize, n, 0usize)]; let mut i = 0;
    while i < q.len() { let (lo, hi, d) = q[i]; child.push(q.len() as u32); word.push(ord.len() as u32); let mut x = lo; let at = |x: usize| lows[es[x] as usize].as_bytes(); while x < hi && at(x).len() == d { ord.push(es[x]); x += 1; } while x < hi { let s = at(x)[d]; let mut e = x; while e < hi && at(e)[d] == s { e += 1; } q.push((x, e, d + 1)); label.push(s); x = e; } i += 1; }
    child.push(q.len() as u32); word.push(ord.len() as u32);
    let cost: Vec<u8> = ord.iter().map(|&w| ((-p[w as usize].ln()) as f32 / STEP).round().min(255.0) as u8).collect(); let mut best = vec![255u8; q.len()];
    for x in (0..q.len()).rev() { let mut b = 255; for w in word[x]..word[x + 1] { b = b.min(cost[w as usize]); } for c in child[x]..child[x + 1] { b = b.min(best[c as usize]); } best[x] = b; }
    let mut new = vec![0u32; n]; for (i, &o) in ord.iter().enumerate() { new[o as usize] = i as u32; }
    let (mut to, mut tx) = (vec![0u32], vec![]); for &o in &ord { tx.extend(list[o as usize].bytes()); to.push(tx.len() as u32); }
    let mut bs: Vec<(u32, u32, f64)> = bi.into_iter().filter(|x| x.1 >= 5).map(|(k, v)| (new[(k >> 32) as usize], new[k as u32 as usize], v as f64)).collect(); bs.sort_unstable_by_key(|x| (x.0, x.1));
    let (mut row, mut bo, mut big, mut k) = (vec![0u32], vec![], vec![], 0);
    for a in 0..n as u32 { let st = k; while k < bs.len() && bs[k].0 == a { k += 1; } let n1 = c[ord[a as usize] as usize].max(1.0); let r: Vec<_> = bs[st..k].iter().filter(|x| { let pb = p[ord[x.1 as usize] as usize]; x.2 * (x.2 / n1 / pb).ln() > 14.0 }).collect(); let b = (1.0 - r.iter().map(|x| (x.2 - 0.8) / n1).sum::<f64>()).clamp(0.03, 1.0); for x in r { let pr = (x.2 - 0.8) / n1 + b * p[ord[x.1 as usize] as usize]; big.push(x.1 << 8 | ((-pr.ln()) as f32 / STEP).round().clamp(0.0, 255.0) as u32); } row.push(big.len() as u32); bo.push((-b.ln() as f32 / STEP).round() as u8); }
    eprintln!("{n} words, {:.0}M tokens, {} nodes, {} bigrams", tot / 1e6, q.len(), big.len());
    let mut w = Writer::default();
    typemore_core::glide::build(&mut w, ord.iter().enumerate().filter_map(|(i, &o)| { let t: Vec<u8> = lows[o as usize].bytes().filter(|c| *c != b'\'').collect(); (t.len() >= 2 && t.iter().all(u8::is_ascii_lowercase) && (cost[i] as f32) * STEP < 17.0).then_some((t, cost[i], i as u32)) }).collect());
    let (a, b) = Mono::encode(&child); w.add(b"NLAB", &label); w.add(b"NCHB", &a); w.add(b"NCHD", &b); let (a, b) = Mono::encode(&word); w.add(b"NWOB", &a); w.add(b"NWOD", &b); w.add(b"NMAX", &best); w.add(b"WCST", &cost); let (a, b) = Mono::encode(&to); w.add(b"WTXB", &a); w.add(b"WTXD", &b); w.add(b"WTXT", &tx); w.add(b"BROW", &row); w.add(b"BIGR", &big); w.add(b"BBOF", &bo);
    w.write(Path::new(out)).unwrap();
}
const NONE: u32 = u32::MAX;
