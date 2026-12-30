//! Counts of single words, pairs and triples in text, split into words the way `zh.bin` knows them. See `build_lm`.
//!
//! Every file of text gives NAME.uni, NAME.bi and NAME.tri in the folder of counts, and NAME.held: about one line in 3001, which is not
//! counted and is there to make test sentences of (`data/scripts/held_eval.py`).
use crate::lm::{Seg, Trie};
use typemore_core::zhdict::ZhDict;
use std::{collections::{HashMap, HashSet}, fs, io::Write, path::Path, sync::{atomic::{AtomicUsize, Ordering}, Mutex}, time::Instant};

/// Numbers of words: in front of the text and after punctuation, where it was cut off by a letter or a digit, and the first word.
pub const BOS: u32 = 0; pub const CUT: u32 = 1; pub const FIRST: u32 = 2;
/// What ends a text, and as the first of a pair a digit that is in front of it. Words from `LIM` on are too rare to count in pairs.
pub const EOS: u32 = 1; pub const DIGIT: u32 = 1; pub const LIM: u32 = 1 << 20;
const AFTER_DIGIT: u32 = u32::MAX;
/// Pairs and triples are kept in parts by their first word(s).
pub const SH: usize = 64;
#[inline(always)] pub fn shard(ab: u64) -> usize { (ab.wrapping_mul(0x9E3779B97F4A7C15) >> 58) as usize }
pub fn bytes<T: Copy>(v: &[T]) -> &[u8] { unsafe { std::slice::from_raw_parts(v.as_ptr() as *const u8, std::mem::size_of_val(v)) } }

/// Every text of the dictionary once, with the cost of all of its readings together, likeliest first. A word's number is its place here plus `FIRST`.
pub fn vocab(d: &ZhDict) -> Vec<(String, f32)> {
    let mut m: HashMap<String, f64> = HashMap::new(); let mut t = String::new();
    for w in 0..d.words() as u32 { t.clear(); d.push_text(w, &mut t); *m.entry(t.clone()).or_default() += (-d.cost(w) as f64).exp(); }
    let mut v: Vec<(String, f32)> = m.into_iter().map(|(t, p)| (t, -p.ln() as f32)).collect(); v.sort_by(|a, b| a.1.total_cmp(&b.1).then(a.0.cmp(&b.0))); v
}
/// Traditional characters as simplified ones, other characters than Han as 0.
pub fn t2s(path: &str) -> Vec<u32> {
    let mut t: Vec<u32> = (0..0x34000u32).map(|c| if (0x3400..0xa000).contains(&c) || c >= 0x20000 || c == 0x3007 { c } else { 0 }).collect();
    for l in fs::read_to_string(path).unwrap().lines() { let c: Vec<char> = l.chars().collect(); t[c[0] as usize] = c[2] as u32; } t
}
fn collapse(mut v: Vec<u64>) -> (Vec<u64>, Vec<u32>) { v.sort_unstable(); let (mut k, mut c) = (vec![], vec![]); for g in v.chunk_by(|a, b| a == b) { k.push(g[0]); c.push(g.len() as u32); } (k, c) }
/// A file of parts: how many in each, then the keys and the counts of each part.
fn write(path: String, parts: Vec<Mutex<Vec<u64>>>) -> usize {
    let done: Vec<(Vec<u64>, Vec<u32>)> = crate::build_lm::par(SH, |i| collapse(std::mem::take(&mut *parts[i].lock().unwrap())));
    let mut o = std::io::BufWriter::with_capacity(1 << 22, fs::File::create(path).unwrap()); let lens: Vec<u64> = done.iter().map(|d| d.0.len() as u64).collect(); o.write_all(bytes(&lens)).unwrap();
    for (k, c) in &done { o.write_all(bytes(k)).unwrap(); o.write_all(bytes(c)).unwrap(); } lens.iter().sum::<u64>() as usize
}

/// count-zh ZH.BIN T2S OUT AVOID FILE[:d]...  AVOID: test sentences (`text \t pinyin`, comma separated, or -) whose first eight characters no line
/// that is counted may have. `:d`: a line of ten characters or more is counted once, however often it is there.
pub fn count(bin: &str, t2s_path: &str, out: &str, avoid: &str, files: &[&str]) {
    let t0 = Instant::now(); let d = ZhDict::open(Path::new(bin)).unwrap(); let v = vocab(&d); fs::create_dir_all(out).unwrap();
    let trie = Trie::of(v.iter().enumerate().map(|(i, x)| (i as u32 + FIRST, x.0.as_str()))); let mut cost = vec![99.0f32; v.len() + 2]; for (i, x) in v.iter().enumerate() { cost[i + 2] = x.1; } let t2s = t2s(t2s_path);
    let hash = |c: &[u16]| c.iter().fold(7u64, |h, &x| (h ^ x as u64).wrapping_mul(0x100000001b3)); let mut ban: HashSet<u64> = HashSet::new(); let mut bloom = vec![0u64; 1 << 14];
    for f in avoid.split(',').filter(|f| *f != "-") { for l in fs::read_to_string(f).unwrap().lines() { let c: Vec<u16> = l.split('\t').next().unwrap().chars().map(|c| trie.code[t2s[c as usize] as usize]).collect(); if c.len() >= 8 { let h = hash(&c[..8]); ban.insert(h); bloom[(h >> 50) as usize] |= 1 << (h >> 44 & 63); } } }
    let banned = |run: &[u16]| run.len() >= 8 && run.windows(8).any(|w| { let h = hash(w); bloom[(h >> 50) as usize] >> (h >> 44 & 63) & 1 == 1 && ban.contains(&h) });
    eprintln!("[{:.0?}] {} words, {} sentences to avoid", t0.elapsed(), v.len(), ban.len());
    for f in files {
        let (f, once) = match f.strip_suffix(":d") { Some(f) => (f, true), None => (*f, false) }; let name = Path::new(f).file_stem().unwrap().to_str().unwrap();
        // SAFETY: nobody writes to it meanwhile.
        let m = unsafe { memmap2::Mmap::map(&fs::File::open(f).unwrap()).unwrap() }; let b = &m[..]; let chunk = 8 << 20; let next = AtomicUsize::new(0);
        let seen: Vec<Mutex<HashSet<u64>>> = (0..256).map(|_| Mutex::new(HashSet::new())).collect(); let held = Mutex::new(String::new());
        let (bi, tri): (Vec<Mutex<Vec<u64>>>, Vec<Mutex<Vec<u64>>>) = ((0..SH).map(|_| Mutex::new(vec![])).collect(), (0..SH).map(|_| Mutex::new(vec![])).collect()); let uni = Mutex::new(vec![0u64; v.len() + 2]);
        let (tokens, twice, avoided) = (AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0));
        std::thread::scope(|s| for _ in 0..4 { s.spawn(|| {
            let (mut sg, mut run, mut u) = (Seg::new(), vec![], vec![0u64; v.len() + 2]); let (mut bb, mut tb): (Vec<Vec<u64>>, Vec<Vec<u64>>) = (vec![vec![]; SH], vec![vec![]; SH]); let mut words: Vec<u32> = vec![];
            let push = |b: &mut Vec<Vec<u64>>, to: &[Mutex<Vec<u64>>], s: usize, k: u64| { b[s].push(k); if b[s].len() == 4096 { to[s].lock().unwrap().extend_from_slice(&b[s]); b[s].clear(); } };
            loop {
                let off = next.fetch_add(1, Ordering::Relaxed) * chunk; if off >= b.len() { break; }
                let nl = |p: usize| if p == 0 { 0 } else { b[p.min(b.len())..].iter().position(|&c| c == b'\n').map_or(b.len(), |x| (p + x + 1).min(b.len())) }; let (st, en) = (nl(off), nl((off + chunk).min(b.len())));
                for line in b[st..en].split(|&c| c == b'\n') {
                    let Ok(l) = std::str::from_utf8(line) else { continue }; let h = line.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3));
                    if h % 3001 == 0 { let mut x = held.lock().unwrap(); x.push_str(l); x.push('\n'); continue; }
                    if once && line.len() >= 30 && !seen[h as usize & 255].lock().unwrap().insert(h) { twice.fetch_add(1, Ordering::Relaxed); continue; }
                    // Words of the line, each text between two marks of where it begins and ends.
                    words.clear(); let mut last = BOS; let mut bad = false; run.clear();
                    let mut flush = |run: &mut Vec<u16>, start: u32, end: u32, words: &mut Vec<u32>| { if run.is_empty() { return; } bad |= banned(run); sg.run(&trie, run, &cost); words.push(start); words.extend(&sg.out); words.push(end); run.clear(); };
                    for ch in l.chars() { let c = ch as usize; let k = if c < t2s.len() { trie.code.get(t2s[c] as usize).copied().unwrap_or(0) } else { 0 }; if k != 0 { run.push(k); } else { let e = if ch.is_alphanumeric() { CUT } else { BOS }; flush(&mut run, last, e, &mut words); last = if ch.is_numeric() { AFTER_DIGIT } else { e }; } }
                    flush(&mut run, last, BOS, &mut words); if bad { avoided.fetch_add(1, Ordering::Relaxed); continue; }
                    let mut i = 0; let mut n = 0;
                    while i < words.len() {
                        let start = words[i]; i += 1; let (mut x, mut y) = (u32::MAX, match start { BOS => BOS, AFTER_DIGIT => DIGIT, _ => u32::MAX }); if start == BOS { u[0] += 1; }
                        loop { let w = words[i]; i += 1; let end = w < FIRST; if !end { u[w as usize] += 1; n += 1; }
                            let z = if end { if w == CUT { u32::MAX } else { EOS } } else if w < LIM { w } else { u32::MAX };
                            if z != u32::MAX && y != u32::MAX { push(&mut bb, &bi, shard(y as u64), (y as u64) << 20 | z as u64); if x != u32::MAX { let c = (x as u64) << 20 | y as u64; push(&mut tb, &tri, shard(c), c << 20 | z as u64); } }
                            if end { break; } x = y; y = z; }
                    }
                    tokens.fetch_add(n, Ordering::Relaxed);
                }
            }
            for s in 0..SH { bi[s].lock().unwrap().extend_from_slice(&bb[s]); tri[s].lock().unwrap().extend_from_slice(&tb[s]); } let mut g = uni.lock().unwrap(); for (a, b) in g.iter_mut().zip(&u) { *a += b; }
        }); });
        fs::write(format!("{out}/{name}.held"), held.into_inner().unwrap()).unwrap(); fs::write(format!("{out}/{name}.uni"), bytes(&uni.into_inner().unwrap())).unwrap();
        let (b, t) = (write(format!("{out}/{name}.bi"), bi), write(format!("{out}/{name}.tri"), tri));
        eprintln!("[{:.0?}] {name}: {:.0}M words, {:.0}M pairs and {:.0}M triples that differ; {} lines left out as repeated, {} as in test sentences", t0.elapsed(), tokens.into_inner() as f64 / 1e6, b as f64 / 1e6, t as f64 / 1e6, twice.into_inner(), avoided.into_inner());
    }
}
