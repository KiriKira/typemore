use typemore_core::{bin::{Mono, Writer}, jadict::{BEST_STEP, CONN_STEP, KATA}, romaji::to_katakana};
use std::{collections::{BTreeMap, HashMap, HashSet}, fs, path::Path};

pub fn build(dir: &str, out: &str) {
    let mut es: Vec<(Vec<char>, u16, u16, u16, String)> = vec![];
    for i in 0..10 { for l in fs::read_to_string(format!("{dir}/dictionary0{i}.txt")).unwrap().lines() {
        let p: Vec<&str> = l.split('\t').collect(); let pen = if p.len() > 5 { 2000 } else { 0 };
        es.push((p[0].chars().collect(), p[1].parse().unwrap(), p[2].parse().unwrap(), (p[3].parse::<u32>().unwrap() + pen).min(16000) as u16, p[4].to_string()));
    } }
    let base = es.len(); let mut have: HashSet<(Vec<char>, String)> = es.iter().map(|e| (e.0.clone(), e.4.clone())).collect();
    let kana = |s: &str| !s.is_empty() && s.chars().all(|c| ('ぁ'..='ゖ').contains(&c) || c == 'ー');
    let mut extra = |key: &str, val: &str, cost: u16, es: &mut Vec<_>| if kana(key) && have.insert((key.chars().collect(), val.to_string())) { es.push((key.chars().collect(), 1851, 1851, cost, val.to_string())); };
    for l in fs::read_to_string(format!("{dir}/emoji_data.tsv")).unwrap().lines().filter(|l| !l.starts_with('#')) { let p: Vec<&str> = l.split('\t').collect(); if p.len() > 2 && !p[1].is_empty() { for k in p[2].split(' ') { extra(k, p[1], 11000, &mut es); } } }
    for l in fs::read_to_string(format!("{dir}/symbol.tsv")).unwrap().lines().skip(1) { let p: Vec<&str> = l.split('\t').collect(); if p.len() > 2 && !p[1].is_empty() { for k in p[2].split(' ') { extra(k, p[1], 11500, &mut es); } } }
    for l in fs::read_to_string(format!("{dir}/categorized.tsv")).unwrap().lines().filter(|l| !l.starts_with("# ")) { let p: Vec<&str> = l.split('\t').collect(); if p.len() > 2 { for k in p[2].split(' ').chain(["かおもじ"]) { extra(k, p[0], 12500, &mut es); } } }
    for l in fs::read_to_string(format!("{dir}/single_kanji.tsv")).unwrap().lines().filter(|l| !l.starts_with('#')) { if let Some((k, v)) = l.split_once('\t') { for (i, c) in v.chars().enumerate() { extra(k, &c.to_string(), 11000 + i.min(200) as u16 * 10, &mut es); } } }
    let mut freq: HashMap<char, usize> = HashMap::new(); for e in &es { for &c in &e.0 { *freq.entry(c).or_default() += 1; } }
    let mut cs: Vec<(usize, char)> = freq.iter().map(|(c, n)| (*n, *c)).collect(); cs.sort_by(|a, b| b.cmp(a)); cs.truncate(250);
    let mut chars: Vec<u16> = cs.iter().filter(|c| (c.1 as u32) < 0x10000).map(|c| c.1 as u16).collect(); chars.sort_unstable();
    let code = |c: char| chars.binary_search(&(c as u32 as u16)).ok().map(|i| i as u8);
    let n_all = es.len(); let mut rows: Vec<(Vec<u8>, u16, u16, u16, String, Vec<char>)> = es.into_iter().filter_map(|e| { let k: Option<Vec<u8>> = e.0.iter().map(|&c| code(c)).collect(); Some((k?, e.1, e.2, e.3, e.4, e.0)) }).collect();
    rows.sort_by(|a, b| a.0.cmp(&b.0).then(a.3.cmp(&b.3)));
    eprintln!("{base} Mozc entries + {} emoji/symbol/kanji, {} dropped", n_all - base, n_all - rows.len());

    let (mut label, mut child, mut ent, mut order) = (vec![0u8], vec![], vec![], vec![]); let mut q = vec![(0usize, rows.len(), 0usize)]; let mut i = 0;
    while i < q.len() {
        let (lo, hi, d) = q[i]; child.push(q.len() as u32); ent.push(order.len() as u32); let mut p = lo;
        while p < hi && rows[p].0.len() == d { order.push(p); p += 1; }
        while p < hi { let s = rows[p].0[d]; let e = p + rows[p..hi].partition_point(|x| x.0[d] == s); q.push((p, e, d + 1)); label.push(s); p = e; }
        i += 1;
    }
    child.push(q.len() as u32); ent.push(order.len() as u32);
    let mut best = vec![255u8; q.len()];
    for n in (0..q.len()).rev() { let mut b = 255; if ent[n] < ent[n + 1] { b = (rows[order[ent[n] as usize]].3 as i32 / BEST_STEP).min(255) as u8; } for c in child[n]..child[n + 1] { b = b.min(best[c as usize]); } best[n] = b; }
    let mut pairs: BTreeMap<(u16, u16), u16> = BTreeMap::new(); for r in &rows { pairs.insert((r.1, r.2), 0); } for (i, v) in pairs.values_mut().enumerate() { *v = u16::try_from(i).unwrap(); }
    let (mut pos, mut cost, mut val, mut text) = (vec![], vec![], vec![0u32], Vec::<u16>::new());
    for &o in &order { let r = &rows[o]; pos.push(pairs[&(r.1, r.2)]); cost.push(r.3); let k: String = r.5.iter().collect(); if r.4 == k {} else if r.4 == to_katakana(&k) { text.push(KATA); } else { text.extend(r.4.encode_utf16()); } val.push(text.len() as u32); }
    let c = fs::read_to_string(format!("{dir}/connection_single_column.txt")).unwrap(); let mut it = c.lines().map(|l| l.trim().parse::<i32>().unwrap()); let n = it.next().unwrap() as usize;
    let m: Vec<u8> = it.map(|x| ((x + CONN_STEP / 2) / CONN_STEP).min(255) as u8).collect(); assert_eq!(m.len(), n * n);
    let mut ids: HashMap<&[u8], u16> = HashMap::new(); let (mut crow, mut conn) = (vec![], vec![]);
    for r in m.chunks(n) { let k = ids.len() as u16; let id = *ids.entry(r).or_insert_with(|| { conn.extend_from_slice(r); k }); crow.push(id); }
    eprintln!("{} nodes, {} entries, {} of {n} connection rows unique", q.len(), order.len(), ids.len());
    let mut w = Writer::default(); let pv: Vec<u16> = pairs.keys().flat_map(|p| [p.0, p.1]).collect();
    w.add(b"CHRS", &chars); w.add(b"NLAB", &label); let (a, b) = Mono::encode(&child); w.add(b"NCHB", &a); w.add(b"NCHD", &b); let (a, b) = Mono::encode(&ent); w.add(b"NENB", &a); w.add(b"NEND", &b); w.add(b"NMAX", &best);
    w.add(b"EPOS", &pos); w.add(b"ECST", &cost); let (a, b) = Mono::encode(&val); w.add(b"EVLB", &a); w.add(b"EVLD", &b); w.add(b"ETXT", &text); w.add(b"PAIR", &pv); w.add(b"CROW", &crow); w.add(b"CONN", &conn); w.add(b"META", &[text.len() as u32 ^ (order.len() as u32) << 8]);
    w.write(Path::new(out)).unwrap();
}
