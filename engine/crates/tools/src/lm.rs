//! Word-bigram counting over raw text. Two passes: segment with lexicon priors, then re-segment with
//! the counts of pass one and collect bigrams.
use std::{collections::HashMap, fs, io::Write, sync::{atomic::{AtomicUsize, Ordering}, Mutex}, time::Instant};

pub const BOS: u32 = 0;
const THREADS: usize = 4;
const SHARDS: usize = 256;
const MAXW: usize = 14;

pub struct Lex { pub words: Vec<String>, pub prior: Vec<f64> }
pub fn load_lex(path: &str) -> Lex {
    let s = fs::read_to_string(path).unwrap();
    let mut ids: HashMap<&str, usize> = HashMap::with_capacity(2_200_000);
    let (mut words, mut prior) = (vec!["<s>".to_string()], vec![0.0]);
    for l in s.lines() {
        let mut p = l.split('\t'); let (w, _, wt, src) = (p.next().unwrap(), p.next(), p.next().unwrap(), p.next().unwrap());
        // rime-ice carries a few joke weights (19260817, 12345678); cap multi-character words.
        let mut wt: f64 = wt.parse().unwrap();
        if w.chars().count() > 1 { wt = wt.min(3_000_000.0); }
        if matches!(src, "moe" | "jp" | "tencent" | "slang") { wt = wt.min(20.0); }
        let i = *ids.entry(w).or_insert_with(|| { words.push(w.to_string()); prior.push(0.0); words.len() - 1 });
        prior[i] += wt;
    }
    Lex { words, prior }
}

/// Words by their characters. `code` numbers the characters that occur in words; 0 is none of them.
pub struct Trie { pub code: Vec<u16>, slots: Vec<(u64, u32)>, mask: usize, pub word: Vec<u32> }
impl Trie {
    fn new(words: &[String]) -> Self { Self::of(words.iter().enumerate().skip(1).map(|(i, w)| (i as u32, w.as_str()))) }
    /// The words with their numbers, none of them 0.
    pub fn of<'a>(words: impl Iterator<Item = (u32, &'a str)>) -> Self {
        let mut code = vec![0u16; 0x34000]; let mut n = 0u16;
        let mut t = Trie { code: vec![], slots: vec![(u64::MAX, 0); 1 << 23], mask: (1 << 23) - 1, word: vec![0] };
        for (i, w) in words {
            let mut node = 0u32;
            for c in w.chars() {
                let c = c as usize; if code[c] == 0 { n += 1; code[c] = n; }
                let k = (node as u64) << 16 | code[c] as u64; let mut h = Self::h(k) & t.mask;
                node = loop { let s = t.slots[h]; if s.0 == k { break s.1; } if s.0 == u64::MAX { let id = t.word.len() as u32; t.word.push(0); t.slots[h] = (k, id); break id; } h = (h + 1) & t.mask; };
            }
            t.word[node as usize] = i;
        }
        t.code = code; t
    }
    #[inline(always)] fn h(k: u64) -> usize { (k.wrapping_mul(0x9E3779B97F4A7C15) >> 40) as usize }
    #[inline(always)] pub fn step(&self, node: u32, c: u16) -> u32 {
        let k = (node as u64) << 16 | c as u64; let mut h = Self::h(k) & self.mask;
        loop { let s = self.slots[h]; if s.0 == k { return s.1; } if s.0 == u64::MAX { return 0; } h = (h + 1) & self.mask; }
    }
}

/// Runs `f(run of char codes, weight)` for each Han run, multi-threaded, skipping held-out lines.
fn scan<A: Send>(files: &[(memmap2::Mmap, u32)], t2s: &[u32], trie: &Trie, held: &Mutex<Vec<String>>, mk: impl Fn() -> A + Sync, f: impl Fn(&mut A, &[u16], u32) + Sync) -> Vec<A> {
    let chunk = 8 << 20;
    let jobs: Vec<(usize, usize)> = files.iter().enumerate().flat_map(|(i, f)| (0..f.0.len()).step_by(chunk).map(move |o| (i, o))).collect();
    let next = AtomicUsize::new(0);
    std::thread::scope(|s| {
        let hs: Vec<_> = (0..THREADS).map(|_| s.spawn(|| {
            let mut a = mk(); let mut run: Vec<u16> = vec![];
            loop {
                let j = next.fetch_add(1, Ordering::Relaxed); let Some(&(fi, off)) = jobs.get(j) else { return a };
                let (b, w) = (&files[fi].0[..], files[fi].1);
                let nl = |p: usize| if p == 0 { 0 } else { b[p.min(b.len())..].iter().position(|&c| c == b'\n').map_or(b.len(), |x| p + x + 1) };
                let (st, en) = (nl(off), nl((off + chunk).min(b.len())));
                if st >= en { continue; }
                for line in b[st..en].split(|&c| c == b'\n') {
                    let Ok(l) = std::str::from_utf8(line) else { continue };
                    let hash = line.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3));
                    if hash % 3001 == 0 { let mut h = held.lock().unwrap(); h.push(format!("{fi}\t{l}")); continue; }
                    run.clear();
                    for c in l.chars() {
                        let c = c as usize; let c = if c < t2s.len() { t2s[c] as usize } else { 0 };
                        let k = trie.code.get(c).copied().unwrap_or(0);
                        if k != 0 { run.push(k); } else if !run.is_empty() { f(&mut a, &run, w); run.clear(); }
                    }
                    if !run.is_empty() { f(&mut a, &run, w); }
                }
            }
        })).collect();
        hs.into_iter().map(|h| h.join().unwrap()).collect()
    })
}

/// The likeliest way to split a run of characters into words, by their costs alone.
pub struct Seg { cost: Vec<f32>, back: Vec<(u32, u32)>, pub out: Vec<u32> }
impl Seg {
    pub fn new() -> Self { Seg { cost: vec![], back: vec![], out: vec![] } }
    pub fn run(&mut self, t: &Trie, c: &[u16], uni: &[f32]) {
        let n = c.len(); self.cost.clear(); self.cost.resize(n + 1, f32::MAX); self.back.clear(); self.back.resize(n + 1, (0, 0)); self.cost[0] = 0.0;
        for i in 0..n {
            let base = self.cost[i]; if base == f32::MAX { continue; }
            let mut node = 0;
            for j in i..n.min(i + MAXW) {
                node = t.step(node, c[j]); if node == 0 { break; }
                let w = t.word[node as usize];
                if w != 0 { let s = base + uni[w as usize]; if s < self.cost[j + 1] { self.cost[j + 1] = s; self.back[j + 1] = (i as u32, w); } }
            }
        }
        self.out.clear(); if self.cost[n] == f32::MAX { return; }
        let mut j = n; while j > 0 { let (i, w) = self.back[j]; self.out.push(w); j = i as usize; }
        self.out.reverse();
    }
}
fn costs(c: &[f64], floor: f64) -> Vec<f32> { let z: f64 = c.iter().map(|x| x + floor).sum(); c.iter().map(|x| -((x + floor) / z).ln() as f32).collect() }

pub fn train(lex: &str, t2s_path: &str, out: &str, corpora: &[&str]) {
    let t0 = Instant::now();
    let lx = load_lex(lex); let n = lx.words.len();
    let mut t2s: Vec<u32> = (0..0x34000u32).map(|c| if (0x3400..0xa000).contains(&c) || c >= 0x20000 || c == 0x3007 { c } else { 0 }).collect();
    for l in fs::read_to_string(t2s_path).unwrap().lines() { let mut c = l.split('\t'); let f = |s: Option<&str>| s.unwrap().chars().next().unwrap() as u32; let (a, b) = (f(c.next()), f(c.next())); t2s[a as usize] = b; }
    // SAFETY: corpus files are not modified while training.
    let files: Vec<_> = corpora.iter().map(|c| { let (p, w) = c.rsplit_once(':').unwrap(); (unsafe { memmap2::Mmap::map(&fs::File::open(p).unwrap()).unwrap() }, w.parse().unwrap()) }).collect();
    let trie = Trie::new(&lx.words);
    eprintln!("[{:.1?}] {} words, {} trie nodes", t0.elapsed(), n, trie.word.len());
    let held = Mutex::new(vec![]);

    let uni = costs(&lx.prior, 0.5);
    let parts = scan(&files, &t2s, &trie, &held, || (Seg::new(), vec![0u32; n]), |(sg, cnt), run, w| { sg.run(&trie, run, &uni); for &x in &sg.out { cnt[x as usize] += w; } });
    let mut cnt = vec![0f64; n]; for p in &parts { for i in 0..n { cnt[i] += p.1[i] as f64; } } drop(parts);
    eprintln!("[{:.1?}] pass 1: {:.0}M tokens", t0.elapsed(), cnt.iter().sum::<f64>() / 1e6);
    held.lock().unwrap().clear();

    let uni = costs(&cnt, 0.3);
    let shards: Vec<Mutex<Vec<u64>>> = (0..SHARDS).map(|_| Mutex::new(vec![])).collect();
    let parts = scan(&files, &t2s, &trie, &held, || (Seg::new(), vec![0u32; n], vec![Vec::<u64>::with_capacity(1 << 15); SHARDS]), |(sg, cnt, buf), run, w| {
        sg.run(&trie, run, &uni); let mut p = BOS; cnt[0] += w;
        for &x in &sg.out {
            cnt[x as usize] += w;
            let b = &mut buf[p as usize % SHARDS]; b.push((p as u64) << 32 | (x as u64) << 4 | w as u64);
            if b.len() == 1 << 15 { shards[p as usize % SHARDS].lock().unwrap().extend_from_slice(b); b.clear(); }
            p = x;
        }
    });
    let mut cnt = vec![0f64; n];
    for p in &parts { for i in 0..n { cnt[i] += p.1[i] as f64; } for (s, b) in shards.iter().zip(&p.2) { s.lock().unwrap().extend_from_slice(b); } }
    drop(parts);
    let total: f64 = cnt.iter().skip(1).sum();
    eprintln!("[{:.1?}] pass 2: {:.0}M tokens, {:.0}M raw pairs", t0.elapsed(), total / 1e6, shards.iter().map(|s| s.lock().unwrap().len()).sum::<usize>() as f64 / 1e6);

    let next = AtomicUsize::new(0); let kept = Mutex::new(Vec::<(u32, u32, u32)>::new()); let distinct = AtomicUsize::new(0);
    std::thread::scope(|s| for _ in 0..THREADS { s.spawn(|| loop {
        let i = next.fetch_add(1, Ordering::Relaxed); if i >= SHARDS { break; }
        let mut v = std::mem::take(&mut *shards[i].lock().unwrap()); v.sort_unstable();
        let mut o = vec![]; let mut k = 0; let mut d = 0;
        while k < v.len() { let key = v[k] >> 4; let mut c = 0u32; while k < v.len() && v[k] >> 4 == key { c += (v[k] & 15) as u32; k += 1; } d += 1; if c >= 4 { o.push(((key >> 28) as u32, key as u32 & 0xfff_ffff, c)); } }
        distinct.fetch_add(d, Ordering::Relaxed); kept.lock().unwrap().extend(o);
    }); });
    let mut kept = kept.into_inner().unwrap(); kept.sort_unstable();
    eprintln!("[{:.1?}] {:.1}M distinct bigrams, {:.1}M with count >= 4", t0.elapsed(), distinct.into_inner() as f64 / 1e6, kept.len() as f64 / 1e6);

    let mut o = std::io::BufWriter::new(fs::File::create(format!("{out}.uni.tsv")).unwrap());
    for i in 0..n { if cnt[i] > 0.0 { writeln!(o, "{}\t{}", lx.words[i], cnt[i]).unwrap(); } }
    let mut o = std::io::BufWriter::with_capacity(1 << 20, fs::File::create(format!("{out}.bi.bin")).unwrap());
    for (a, b, c) in &kept { o.write_all(&a.to_le_bytes()).unwrap(); o.write_all(&b.to_le_bytes()).unwrap(); o.write_all(&c.to_le_bytes()).unwrap(); }
    fs::write(format!("{out}.held.txt"), held.into_inner().unwrap().join("\n")).unwrap();
    eprintln!("[{:.1?}] done", t0.elapsed());
}
