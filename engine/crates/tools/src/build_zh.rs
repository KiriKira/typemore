use typemore_core::{bin::{Mono, Ranked, Writer}, pinyin, zhdict::{BI_STEP, COST_STEP}};
use std::{collections::HashMap, fs, path::Path};

const LM_VOCAB: usize = (1 << 20) - 2;
const DISCOUNT: f64 = 2.0;

/// What the bigram model contributes to a file; the pack has none.
struct Lm { n: usize, row: Vec<u32>, bo: Vec<u8>, bi: Vec<u32> }
struct E { key: Vec<u16>, text: Vec<u16>, cost: f32, lm: u32, share: f32 }

fn env(k: &str, d: f64) -> f64 { std::env::var(k).ok().and_then(|v| v.parse().ok()).unwrap_or(d) }

/// Writes two files: `out`, and `pack` with the words only Moegirlpedia knows. Its licence (CC BY-NC-SA) and that of
/// rime-ice (GPL) do not allow mixing, so nothing taken from its word list may end up in `out`.
pub fn build(lex: &str, uni: &str, bi: &str, emoji: &str, out: &str, pack: &str) {
    let raw = fs::read_to_string(lex).unwrap(); let uni_s = fs::read_to_string(uni).unwrap();
    let count: HashMap<&str, f64> = uni_s.lines().map(|l| { let (w, c) = l.split_once('\t').unwrap(); (w, c.parse().unwrap()) }).collect();
    let mut rows: Vec<(&str, Vec<u16>, f64, &str)> = vec![]; let mut bad = 0;
    for l in raw.lines() {
        let p: Vec<&str> = l.split('\t').collect();
        let key: Option<Vec<u16>> = p[1].split(' ').map(pinyin::id).collect();
        match key { Some(k) if k.len() == p[0].chars().count() && k.len() <= 16 => rows.push((p[0], k, p[2].parse().unwrap(), p[3])), _ => bad += 1 }
    }
    // Scale rime-ice weights to corpus counts so that they can back up words the corpora rarely contain.
    let mut ratios: Vec<f64> = rows.iter().filter(|r| r.3 == "base" && r.2 >= 200.0).filter_map(|r| count.get(r.0).map(|c| c / r.2)).collect();
    ratios.sort_by(f64::total_cmp); let k = ratios[ratios.len() / 2];
    let mut by_text: HashMap<&str, (f64, f64)> = HashMap::new(); // sum of reading weights, estimated count
    for r in &rows {
        let floor = match r.3 { "jp" => if r.2 == 60.0 { 2000.0 } else { 6.0 + r.2 * 4.0 }, "moe" | "moet" => 12.0, "tencent" => 0.0, "rare" => 0.02, "char" => 1.0, _ => 4.0 + (r.2.min(1e6) * k * 0.25).min(4000.0) };
        let e = by_text.entry(r.0).or_insert((0.0, 0.0)); e.0 += r.2 + 0.5; e.1 = e.1.max(floor);
    }
    for (t, e) in by_text.iter_mut() { e.1 += count.get(t).copied().unwrap_or(0.0); }
    let min_t = env("MIN_TENCENT", 12.0);
    let before = rows.len(); rows.retain(|r| r.3 != "tencent" || by_text[r.0].1 >= min_t);
    rows.retain(|r| r.3 != "rare" || r.0.chars().all(|c| (c as u32) < 0x10000));
    eprintln!("{} entries ({} unparsable, {} dropped); rime weight -> count x{k:.3}", rows.len(), bad, before - rows.len());
    let z: f64 = by_text.values().map(|v| v.1).sum();

    // "moet" words are in rime-ice's biggest list too. Common ones can stand on their counts there; for the rest, being in
    // Moegirlpedia is the only sign that they are worth offering.
    let packed = |r: &(&str, Vec<u16>, f64, &str)| r.3 == "moe" || r.3 == "moet" && count.get(r.0).copied().unwrap_or(0.0) < 24.0;
    let own: std::collections::HashSet<&str> = rows.iter().filter(|r| !packed(r)).map(|r| r.0).collect();

    let mut order: Vec<(&str, f64)> = count.iter().filter(|(w, c)| **c >= 24.0 && own.contains(*w)).map(|(w, c)| (*w, *c)).collect();
    order.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(b.0))); order.truncate(LM_VOCAB);
    let lmid: HashMap<&str, u32> = order.iter().enumerate().map(|(i, w)| (w.0, i as u32 + 1)).collect();

    let make = |side: bool| -> (Vec<E>, Vec<u32>) { let mut astral: Vec<u32> = vec![]; let es = rows.iter().filter(|r| packed(r) == side).map(|(t, key, wt, _)| {
        let (s, c) = by_text[t]; let share = (wt + 0.5) / s;
        let text = t.chars().map(|c| { let c = c as u32; if c < 0x10000 { return c as u16; } let i = astral.iter().position(|&x| x == c).unwrap_or_else(|| { astral.push(c); astral.len() - 1 }); 0xE000 + i as u16 }).collect();
        E { key: key.clone(), text, cost: -(c * share / z).max(1e-12).ln() as f32, lm: if side { u32::MAX } else { lmid.get(t).copied().unwrap_or(u32::MAX) }, share: -share.ln() as f32 }
    }).collect(); assert!(astral.len() < 6400); (es, astral) };

    // ---- bigrams
    let nlm = order.len() + 1; let vocab_old: Vec<u32> = { // trainer id -> lm id
        let lx = crate::lm::load_lex(lex); lx.words.iter().enumerate().map(|(i, w)| if i == 0 { 0 } else { lmid.get(w.as_str()).copied().unwrap_or(u32::MAX) }).collect() };
    let mut c1 = vec![0f64; nlm]; c1[0] = count["<s>"]; for (i, o) in order.iter().enumerate() { c1[i + 1] = o.1; }
    let p1: Vec<f64> = (0..nlm).map(|i| if i == 0 { 1e-12 } else { by_text[order[i - 1].0].1 / z }).collect();
    let b = fs::read(bi).unwrap(); let thr = env("PRUNE", 24.0);
    let mut pairs: Vec<(u32, u32, f64)> = b.chunks_exact(12).filter_map(|x| { let u = |i: usize| u32::from_le_bytes(x[i..i + 4].try_into().unwrap()); let (a, b) = (vocab_old[u(0) as usize], vocab_old[u(4) as usize]); (a != u32::MAX && b != u32::MAX).then(|| (a, b, u(8) as f64)) }).collect();
    pairs.sort_unstable_by_key(|p| (p.0, p.1));
    // The trainer numbers words by their place in the lexicon, so a word added anywhere but at the end shifts every later one
    // and silently pairs up the wrong words. A word cannot be followed by others more often than it occurs.
    let mut follow = vec![0f64; nlm]; for q in &pairs { follow[q.0 as usize] += q.2; }
    let off = (1..nlm).filter(|&i| follow[i] > c1[i] * 1.01 + 1.0).count();
    assert!(off * 1000 < nlm, "{off} of {nlm} words have more followers than occurrences: the lexicon does not match the trained bigrams. Add new words at its end, or train again.");
    let (mut brow, mut bbo, mut big) = (vec![0u32], vec![], vec![]); let mut k = 0;
    for a in 0..nlm as u32 {
        let st = k; while k < pairs.len() && pairs[k].0 == a { k += 1; }
        let row = &pairs[st..k]; let n1 = c1[a as usize].max(1.0);
        let full: f64 = row.iter().map(|r| (r.2 - DISCOUNT).max(0.0) / n1).sum(); let bo0 = (1.0 - full).clamp(0.02, 1.0);
        let keep: Vec<&(u32, u32, f64)> = row.iter().filter(|r| { let pb = bo0 * p1[r.1 as usize]; let p = (r.2 - DISCOUNT).max(0.0) / n1 + pb; r.2 * (p / pb).ln() > thr }).collect();
        let bo = (1.0 - keep.iter().map(|r| (r.2 - DISCOUNT).max(0.0) / n1).sum::<f64>()).clamp(0.02, 1.0);
        for r in keep { let p = (r.2 - DISCOUNT).max(0.0) / n1 + bo * p1[r.1 as usize]; big.push(r.1 << 12 | ((-p.ln() as f32 / BI_STEP).round().clamp(0.0, 4095.0) as u32)); }
        brow.push(big.len() as u32); bbo.push((-bo.ln() / 0.02).round().min(255.0) as u8);
    }
    eprintln!("{} LM words, {} of {} bigrams kept", nlm, big.len(), pairs.len());
    let (es, astral) = make(false); emit(es, astral, Lm { n: nlm, row: brow, bo: bbo, bi: big }, emoji, out);
    let (es, astral) = make(true); emit(es, astral, Lm { n: 1, row: vec![0, 0], bo: vec![0], bi: vec![] }, "", pack);
}

fn emit(mut es: Vec<E>, astral: Vec<u32>, lm: Lm, emoji: &str, out: &str) {
    es.sort_by(|a, b| a.key.cmp(&b.key).then(a.cost.total_cmp(&b.cost)));

    // Breadth-first trie: siblings are adjacent and every level's words have the same length.
    let (mut label, mut child, mut word) = (vec![0u16], vec![], vec![]);
    let (mut order_w, mut level): (Vec<usize>, Vec<u32>) = (vec![], vec![0, 0]);
    let mut q: Vec<(usize, usize, usize)> = vec![(0, es.len(), 0)]; let (mut i, mut cur, mut text_len) = (0, 0, 0u32);
    while i < q.len() {
        let (lo, hi, d) = q[i];
        while cur < d { cur += 1; level.extend([order_w.len() as u32, text_len]); }
        child.push(q.len() as u32); word.push(order_w.len() as u32);
        let mut p = lo; while p < hi && es[p].key.len() == d { order_w.push(p); text_len += d as u32; p += 1; }
        while p < hi { let s = es[p].key[d]; let e = p + es[p..hi].partition_point(|x| x.key[d] == s); q.push((p, e, d + 1)); label.push(s); p = e; }
        i += 1;
    }
    child.push(q.len() as u32); word.push(order_w.len() as u32);
    let quant = |c: f32| (c / COST_STEP).round().clamp(0.0, 255.0) as u8;
    let cost: Vec<u8> = order_w.iter().map(|&i| quant(es[i].cost)).collect();
    let mut maxc = vec![255u8; q.len()];
    for n in (0..q.len()).rev() { let mut b = 255; for w in word[n]..word[n + 1] { b = b.min(cost[w as usize]); } for c in child[n]..child[n + 1] { b = b.min(maxc[c as usize]); } maxc[n] = b; }
    let text: Vec<u16> = order_w.iter().flat_map(|&i| es[i].text.iter().copied()).collect();
    eprintln!("{} nodes, {} words, max depth {}", q.len(), cost.len(), level.len() / 2 - 1);

    let (lhas, lrnk) = Ranked::encode(cost.len(), (0..cost.len()).filter(|&w| es[order_w[w]].lm != u32::MAX));
    let lmids: Vec<u32> = order_w.iter().map(|&i| &es[i]).filter(|e| e.lm != u32::MAX).map(|e| e.lm | ((e.share / 0.02).round().min(4095.0) as u32) << 20).collect();
    let mut lmwd = vec![0u32; lm.n]; let mut best = vec![f32::MAX; lm.n];
    for (w, &i) in order_w.iter().enumerate() { let e = &es[i]; if e.lm != u32::MAX && e.share < best[e.lm as usize] { best[e.lm as usize] = e.share; lmwd[e.lm as usize] = w as u32; } }

    // ---- emoji
    let mut emo: Vec<(u32, Vec<u16>)> = vec![]; let es_txt = if emoji.is_empty() { String::new() } else { fs::read_to_string(emoji).unwrap() };
    let mut m: HashMap<Vec<u16>, Vec<u16>> = HashMap::new();
    for l in es_txt.lines() { let Some((w, v)) = l.split_once('\t') else { continue }; let mut o = vec![]; for e in v.split(' ').skip(1) { o.extend(e.encode_utf16()); o.push(0); } o.push(0); m.insert(w.encode_utf16().collect(), o); }
    for (w, &i) in order_w.iter().enumerate() { if let Some(o) = m.get(&es[i].text) { if es[i].share < 1.0 { emo.push((w as u32, o.clone())); } } }
    let (mut ek, mut ev) = (vec![], vec![]); for (w, o) in emo { ek.extend([w, ev.len() as u32]); ev.extend(o); } ev.extend([0, 0]);

    // ---- glide templates: spellings of reasonably common words
    let mut spell: HashMap<Vec<u8>, (u8, u32)> = HashMap::new(); let mut stack = vec![(0u32, Vec::<u8>::new(), 0usize)];
    while let Some((n, s, dep)) = stack.pop() {
        if word[n as usize] < word[n as usize + 1] { let c = cost[word[n as usize] as usize]; if c as f32 * COST_STEP < 15.5 && s.len() >= 2 { let e = spell.entry(s.clone()).or_insert((255, 0)); if c < e.0 { *e = (c, n); } } }
        if dep < 5 { for c in child[n as usize]..child[n as usize + 1] { if maxc[c as usize] as f32 * COST_STEP < 15.5 { let mut t = s.clone(); t.extend(pinyin::SYL[label[c as usize] as usize].bytes()); stack.push((c, t, dep + 1)); } } }
    }
    eprintln!("{} glide templates", spell.len());
    let mut wr = Writer::default(); typemore_core::glide::build(&mut wr, spell.into_iter().map(|(s, (c, n))| (s, c, n)).collect());
    level[1] = (cost.len() as u32).wrapping_mul(0x9E37_79B1) ^ lm.bi.len() as u32; // build id
    let (a, b) = Mono::encode(&child); wr.add(b"NLAB", &label); wr.add(b"NCHB", &a); wr.add(b"NCHD", &b);
    let (a, b) = Mono::encode(&word); wr.add(b"NWOB", &a); wr.add(b"NWOD", &b); wr.add(b"NMAX", &maxc);
    wr.add(b"WCST", &cost); wr.add(b"WTXT", &text); wr.add(b"LEVL", &level); wr.add(b"ASTR", &astral);
    wr.add(b"LHAS", &lhas); wr.add(b"LRNK", &lrnk); wr.add(b"LMID", &lmids); wr.add(b"LMWD", &lmwd);
    wr.add(b"BROW", &lm.row); wr.add(b"BBOF", &lm.bo); wr.add(b"BIGR", &lm.bi); wr.add(b"EKEY", &ek); wr.add(b"EVAL", &ev);
    wr.write(Path::new(out)).unwrap();
}
