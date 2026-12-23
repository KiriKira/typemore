//! Memory and latency of the whole engine: `footprint DICTDIR SENTENCES.tsv`. Pages of the mapped dictionaries are
//! clean and shared with the page cache, so the private figure is what the keyboard really costs.
use typemore_core::{bin::Container, session::{Lang, Session}};
use std::{fs, path::Path, time::Instant};
fn mem(k: &str) -> u64 { fs::read_to_string("/proc/self/smaps_rollup").unwrap().lines().filter(|l| l.starts_with(k)).filter_map(|l| l.split_whitespace().nth(1)?.parse::<u64>().ok()).sum() }
fn show(what: &str) { println!("{what:<34} private {:>6} KB   file-backed resident {:>6} KB", mem("Private_Dirty"), mem("Rss") - mem("Anonymous")); }
fn main() {
    let a: Vec<String> = std::env::args().collect(); let dir = std::env::temp_dir().join(format!("typemore-{}", std::process::id())); fs::create_dir_all(&dir).unwrap(); show("process");
    let mut s = Session::new(&dir); let t = Instant::now(); if let Ok(p) = Container::open(&Path::new(&a[1]).join("moe.bin")) { s.add_pack(p); } for (l, f) in [(Lang::Zh, "zh.bin"), (Lang::En, "en.bin")] { s.load(l, Container::open(&Path::new(&a[1]).join(f)).unwrap()).unwrap(); } println!("open zh+en: {:?}", t.elapsed()); show("zh+en opened"); s.set_lang(Lang::Zh);
    let t = Instant::now(); for c in "nihao".chars() { s.key(c, &[]); } println!("first word after opening: {:?}", t.elapsed()); s.select(0); show("first word");
    let mut lat = vec![]; let mut buf = vec![0u16; 16384];
    for l in fs::read_to_string(&a[2]).unwrap().lines().take(400) { let py = l.split('\t').nth(1).unwrap(); for c in py.chars().filter(|c| *c != ' ') { let t = Instant::now(); s.key(c, &[]); s.write(0, 48, &mut buf); lat.push(t.elapsed().as_nanos() as u64); } while s.is_composing() { s.select(0); } s.write(0, 48, &mut buf); }
    show("after 400 sentences, learning on"); lat.sort_unstable(); println!("key to candidates, whole session: p50 {} us  p99 {} us  max {} us  ({} keys)", lat[lat.len() / 2] / 1000, lat[lat.len() * 99 / 100] / 1000, lat[lat.len() - 1] / 1000, lat.len());
    let t = Instant::now(); s.load(Lang::Ja, Container::open(&Path::new(&a[1]).join("ja.bin")).unwrap()).unwrap(); s.set_lang(Lang::Ja); for c in "toukyoueki".chars() { s.key(c, &[]); } println!("switch to Japanese and convert: {:?}", t.elapsed()); show("with Japanese"); let t = Instant::now(); s.save().unwrap(); println!("save: {:?}", t.elapsed()); let t = Instant::now(); s.release(); println!("release: {:?}", t.elapsed()); show("keyboard hidden"); s.set_lang(Lang::Zh); let t = Instant::now(); for c in "nihao".chars() { s.key(c, &[]); } println!("first word after showing it again: {:?}", t.elapsed()); show("typing again"); let _ = fs::remove_dir_all(dir);
}
