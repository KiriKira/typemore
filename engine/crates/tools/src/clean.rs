use typemore_core::{bin::Container, pinyin, zhdict::{build::{emit, Lm, E}, ZhDict, LM_NONE}};
use std::{collections::{HashMap, HashSet}, fs, path::Path};

/// How much less likely the second way of writing a word is.
const SECOND: f32 = 2.5;

/// Takes the simplified ways of writing out of the words of a traditional dictionary. `list`: see data/curated/hant_simplified.tsv.
/// A word whose traditional form is there already leaves it what it was used, one that has none gets it. If people write it both ways, it is
/// there again right behind that; otherwise it is only noted along with it, to come after everything else. The rest stays as it is.
pub fn hant(bin: &str, list: &str, out: &str) {
    let d = ZhDict::open(Path::new(bin)).unwrap(); let c = Container::open(Path::new(bin)).unwrap(); let list = fs::read_to_string(list).unwrap();
    let both: HashSet<&str> = list.lines().filter_map(|l| l.strip_prefix('~')?.split('\t').next()).collect();
    let (mut chars, mut words, mut keep, mut misread, mut most): (HashMap<char, char>, HashMap<&str, &str>, HashSet<&str>, HashSet<(&str, &str)>, HashMap<&str, f32>) = Default::default();
    for l in list.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) { match l.trim_start_matches('~').split_once('\t') { None => { keep.insert(l); } Some(x) if x.1.is_ascii() => { misread.insert(x); } Some((a, b)) if a.chars().count() == 1 => { chars.insert(a.chars().next().unwrap(), b.chars().next().unwrap()); } Some((a, b)) => { let b = match b.split_once('\t') { Some((b, c)) => { most.insert(b, c.parse().unwrap()); b } None => b }; assert!(a != b && a.chars().count() == b.chars().count(), "{l}"); words.insert(a, b); } } }
    let right = |t: &str| -> Option<String> { if keep.contains(t) { return None; } let r: String = words.get(t).copied().unwrap_or(t).chars().map(|c| *chars.get(&c).unwrap_or(&c)).collect(); (r != t).then_some(r) };
    let astral: Vec<u32> = c.sec(b"ASTR").unwrap().to_vec(); let (mut es, mut emoji, mut gone, mut new, mut two) = (vec![], String::new(), 0, 0, 0); let mut last: Vec<(Vec<u16>, String, String)> = vec![]; let mut seen: HashSet<&str> = HashSet::new();
    let text = |w: u32| { let mut t = String::new(); d.push_text(w, &mut t); t };
    let mut stack = vec![(0u32, vec![])];
    while let Some((n, key)) = stack.pop() {
        let v: Vec<(u32, String)> = d.node_words(n).map(|w| (w, text(w))).collect(); let mut added: HashSet<String> = HashSet::new(); let (mut second, start): (Vec<(String, Vec<u16>)>, _) = (vec![], es.len());
        let rights: Vec<Option<String>> = v.iter().map(|x| right(&x.1)).collect();
        for (i, (w, t)) in v.iter().enumerate() {
            if key.len() == 1 && misread.contains(&(t.as_str(), pinyin::SYL[key[0] as usize])) { gone += 1; continue; }
            let ((mut lm, mut share), mut cost) = (d.lm_of(*w), d.cost(*w)); let mut units = d.text(*w).to_vec();
            if let Some(r) = rights[i].clone() {
                if both.contains(t.as_str()) { second.push((r.clone(), d.text(*w).to_vec())); } else { last.push((key.clone(), r.clone(), t.clone())); }
                if t.chars().count() == 1 || v.iter().any(|x| x.1 == r) || !added.insert(r.clone()) { gone += 1; if let Some((k, _)) = words.get_key_value(t.as_str()) { seen.insert(k); } continue; }
                new += 1; if let Some((k, _)) = words.get_key_value(t.as_str()) { seen.insert(k); } units = r.encode_utf16().collect();
            }
            // The same word was counted under both spellings.
            for (x, _) in v.iter().zip(&rights).enumerate().filter(|(j, x)| *j != i && x.1.is_some() && (x.1.as_deref() == Some(t.as_str()) || *x.1 == rights[i])).map(|x| x.1) { cost = -((-cost).exp() + (-d.cost(x.0)).exp()).ln(); if lm == LM_NONE { (lm, share) = d.lm_of(x.0); } }
            if let Some(&c) = most.get(String::from_utf16_lossy(&units).as_str()) { cost = cost.min(c); }
            let e: Vec<String> = d.emoji(*w).collect(); if !e.is_empty() { emoji += &format!("{}\t{} {}\n", String::from_utf16_lossy(&units), t, e.join(" ")); }
            es.push(E { key: key.clone(), text: units, cost, lm, share });
        }
        for (r, text) in second { let r: Vec<u16> = r.encode_utf16().collect(); let e = es[start..].iter().find(|e: &&E| e.text == r).unwrap(); let e = E { key: key.clone(), text, cost: e.cost + SECOND, lm: e.lm, share: e.share + SECOND }; es.push(e); two += 1; }
        for c in d.children(n) { let mut k = key.clone(); k.push(d.label(c)); stack.push((c, k)); }
    }
    for w in words.keys().filter(|w| !seen.contains(*w)) { eprintln!("not in the dictionary: {w}"); }
    // Pairs with a word that is gone would lead nowhere.
    let alive: HashSet<u32> = es.iter().map(|e| e.lm).collect(); let row = c.sec::<u32>(b"BROW").unwrap(); let old = c.sec::<u32>(b"BIGR").unwrap(); let (mut r, mut bi) = (vec![0u32], vec![]);
    for x in row.windows(2) { bi.extend(old[x[0] as usize..x[1] as usize].iter().filter(|b| alive.contains(&(**b >> 12)))); r.push(bi.len() as u32); }
    eprintln!("{gone} words gone, {new} written differently, {two} of all these back behind the usual form, {} left, {} of {} pairs", es.len(), bi.len(), old.len());
    let mut w = emit(es, astral, Lm { n: row.len() - 1, row: r, bo: c.sec::<u8>(b"BBOF").unwrap().to_vec(), bi }, &emoji, None);
    w.add(b"FOLD", &c.sec::<u16>(b"FOLD").unwrap());
    let d = ZhDict::new(Container::from_bytes(&w.to_bytes()).unwrap()).unwrap(); let mut last: Vec<(u32, String)> = last.into_iter().filter_map(|(k, r, t)| { let w = d.find(&k, &r); if w.is_none() { eprintln!("{r} is not read {:?}, nor is {t}", k.iter().map(|&s| pinyin::SYL[s as usize]).collect::<Vec<_>>()); } Some((w?, t)) }).collect(); last.sort();
    let (mut at, mut tx) = (vec![0u32], Vec::<u16>::new()); for l in &last { tx.extend(l.1.encode_utf16()); at.push(tx.len() as u32); }
    eprintln!("{} come after everything else", last.len());
    w.add(b"OLDW", &last.iter().map(|l| l.0).collect::<Vec<_>>()); w.add(b"OLDO", &at); w.add(b"OLDT", &tx); w.write(Path::new(out)).unwrap();
}
