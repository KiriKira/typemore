use typemore_core::jadict::{build::Row, CONN_STEP};
use std::{collections::{HashMap, HashSet}, fs, path::Path};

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
    let n_all = es.len(); let rows: Vec<Row> = es.into_iter().filter_map(|e| { let k: Option<Vec<u8>> = e.0.iter().map(|&c| code(c)).collect(); Some((k?, e.1, e.2, e.3, e.4, e.0)) }).collect();
    eprintln!("{base} Mozc entries + {} emoji/symbol/kanji, {} dropped", n_all - base, n_all - rows.len());

    let c = fs::read_to_string(format!("{dir}/connection_single_column.txt")).unwrap(); let mut it = c.lines().map(|l| l.trim().parse::<i32>().unwrap()); let n = it.next().unwrap() as usize;
    let m: Vec<u8> = it.map(|x| ((x + CONN_STEP / 2) / CONN_STEP).min(255) as u8).collect(); assert_eq!(m.len(), n * n);
    let mut ids: HashMap<&[u8], u16> = HashMap::new(); let (mut crow, mut conn) = (vec![], vec![]);
    for r in m.chunks(n) { let k = ids.len() as u16; let id = *ids.entry(r).or_insert_with(|| { conn.extend_from_slice(r); k }); crow.push(id); }
    eprintln!("{} entries, {} of {n} connection rows unique", rows.len(), ids.len());
    typemore_core::jadict::build::emit(rows, &chars, &crow, &conn, None).write(Path::new(out)).unwrap();
}
