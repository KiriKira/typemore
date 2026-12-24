use typemore_core::{japan::{build::{emit, Entry}, canon, romaji}, zh::syllable, zhdict::ZhDict};
use std::{collections::HashMap, fs, path::Path};

/// A Chinese word this common keeps its place when a Japanese one is spelled the same: 出口 and 中古 are both chuko(u).
const COMMON: f32 = 13.0;

/// `tsv` comes from data/scripts/make_jp.py, `zh` is the finished Chinese dictionary.
/// A key in Latin letters may have `~` in front: always after the Chinese, or `!`: before it all the same.
pub fn build(tsv: &str, zh: &str, out: &str) {
    let d = ZhDict::open(Path::new(zh)).unwrap(); let mut taken: HashMap<String, (f32, u32)> = HashMap::new();
    for w in 0..d.words() as u32 { let c = d.cost(w); if c < COMMON && d.text(w).len() > 1 { let k = canon(&d.key_of(w).iter().map(|&s| syllable(s)).collect::<String>()); let e = taken.entry(k).or_insert((c, w)); if c < e.0 { *e = (c, w); } } }
    let list = |s: &str| s.split('|').filter(|x| !x.is_empty()).map(str::to_string).collect::<Vec<_>>(); let mut gave_way = vec![];
    let es: Vec<Entry> = fs::read_to_string(tsv).unwrap().lines().map(|l| {
        let p: Vec<&str> = l.split('\t').collect(); let forms = list(p[0]); let rank: u8 = p[1].parse().unwrap();
        let mut keys: Vec<(String, u8)> = vec![];
        for k in list(p[3]) {
            let bare = k.trim_start_matches(['~', '!']); let c = if bare.is_ascii() { canon(bare) } else { romaji(bare) };
            let how = if k.starts_with('!') { 2 } else if k.starts_with('~') { 1 } else if let Some(t) = taken.get(&c) { if rank == 0 { gave_way.push(format!("{} {k} {}", forms[0], String::from_utf16_lossy(d.text(t.1)))); } 1 } else { 0 };
            match keys.iter_mut().find(|x| x.0 == c) { Some(x) => x.1 = x.1.max(how), None => keys.push((c, how)) }
        }
        let keys = keys.into_iter().map(|(k, how)| if how == 1 { format!("~{k}") } else { k }).collect();
        Entry { forms, rank, zh: list(p[2]).into_iter().map(|z| (z.trim_start_matches('~').to_string(), z.starts_with('~'))).collect(), keys }
    }).collect();
    let w = emit(&es); w.write(Path::new(out)).unwrap(); eprintln!("{} entries, {} bytes. After the Chinese: {}", es.len(), fs::metadata(out).unwrap().len(), gave_way.join(", "));
}
