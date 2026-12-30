//! What names in romaji cost somebody who types nothing but Chinese.  misfire DICT_DIR TSV...   (text, pinyin, maybe weight)
use typemore_core::{bin::Container, session::{Lang, Session}}; use std::{path::Path, time::Instant};
fn main() {
    let a: Vec<String> = std::env::args().collect(); let d = Path::new(&a[1]); let t = std::env::temp_dir().join(format!("tm-misfire-{}", std::process::id())); std::fs::create_dir_all(&t).unwrap();
    // BOOK=file: with these words imported.
    if let Ok(f) = std::env::var("BOOK") { use typemore_core::book; let t0 = Instant::now(); let r = book::import(&t, &book::Known::open(d), &std::fs::read(&f).unwrap(), &f).unwrap(); let t1 = Instant::now(); book::prepare(&t, &book::Known::open(d)); println!("{r:?}, read in {:?}, indexed in {:?}", t1 - t0, t1.elapsed()); }
    let mut s = Session::new(&t); let c = |n: &str| Container::open(&d.join(n)).unwrap(); s.add_pack(c("moe.bin")); s.add_japan(c("jp.bin")).unwrap(); s.load(Lang::Zh, c("zh.bin")).unwrap(); s.load(Lang::En, c("en.bin")).unwrap(); s.load(Lang::Ja, c("ja.bin")).unwrap(); s.set_learning(false);
    // T9=1: on nine keys.
    let nine = std::env::var("T9").is_ok(); if nine { s.zh.as_mut().unwrap().configure(typemore_core::pinyin::Scheme::T9, 0, true); }
    for f in &a[2..] {
        let raw = std::fs::read_to_string(f).unwrap(); let (mut all, mut ok, mut moved, mut lost) = (0.0, [0.0; 2], 0.0, vec![]); let mut us = [vec![], vec![]];
        for l in raw.lines() { let p: Vec<&str> = l.split('\t').collect(); let w: f64 = p.get(2).map_or(1.0, |x| x.parse().unwrap()); let typed: String = p[1].split(' ').flat_map(str::chars).map(|c| if nine { b"22233344455566677778889999"[(c as u8 - b'a') as usize] as char } else { c }).collect(); all += w; let mut top = [String::new(), String::new()];
            for m in 0..2 { s.zh.as_mut().unwrap().japanese = m as u8; s.committed_other(); if std::env::var("AFTER").is_ok() { for c in "xiexie".chars() { s.key(c, &[]); } s.select(0); } for c in typed.chars() { let t = Instant::now(); s.key(c, &[]); us[m].push(t.elapsed().as_nanos() as u32); } top[m] = s.text(0).unwrap_or_default(); if top[m] == p[0] { ok[m] += w; } }
            if top[0] != top[1] { moved += w; if top[0] == p[0] { lost.push((w, p[0].to_string(), typed, top[1].clone())); } }
        }
        lost.sort_by(|a, b| b.0.total_cmp(&a.0)); let pc = |v: &mut Vec<u32>, q: f64| { v.sort_unstable(); v[((v.len() - 1) as f64 * q) as usize] as f64 / 1000.0 }; let n = lost.len(); let [u0, u1] = &mut us;
        println!("{}: first right {:.3}% -> {:.3}%, first changed {:.3}%; key {:.0}/{:.0} -> {:.0}/{:.0} us (mean of middle/99%)\n   {n}: {}", f.rsplit('/').next().unwrap(), ok[0] / all * 100.0, ok[1] / all * 100.0, moved / all * 100.0, pc(u0, 0.5), pc(u0, 0.99), pc(u1, 0.5), pc(u1, 0.99), lost.iter().take(60).map(|x| format!("{} {}→{}", x.1, x.2, x.3)).collect::<Vec<_>>().join("  "));
    }
    std::fs::remove_dir_all(&t).unwrap();
}
