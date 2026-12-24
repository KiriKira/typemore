//! What typing these gives, and how likely each is held to be.  costs DICT_DIR INPUT...
use typemore_core::{bin::Container, session::{Lang, Session}}; use std::path::Path;
fn main() {
    let a: Vec<String> = std::env::args().collect(); let d = Path::new(&a[1]); let t = std::env::temp_dir().join(format!("tm-costs-{}", std::process::id())); std::fs::create_dir_all(&t).unwrap();
    let mut s = Session::new(&t); let c = |n: &str| Container::open(&d.join(n)); if let Ok(p) = c("moe.bin") { s.add_pack(p); } if let Ok(p) = c("jp.bin") { s.add_japan(p).unwrap(); } s.load(Lang::Zh, c("zh.bin").unwrap()).unwrap(); s.load(Lang::En, c("en.bin").unwrap()).unwrap();
    if let Ok(j) = c("ja.bin") { s.load(Lang::Ja, j).unwrap(); }
    if let Ok(m) = std::env::var("JAPANESE") { s.zh.as_mut().unwrap().japanese = m.parse().unwrap(); }
    for i in &a[2..] { s.committed_other(); for c in i.chars() { s.key(c, &[]); } let z = s.zh.as_ref().unwrap(); println!("{i} [{}] {:.1}  {}", s.preedit(), z.strain(), (0..8.min(z.count())).map(|k| format!("{} {:.1}", z.text(k).unwrap(), z.cost(k))).collect::<Vec<_>>().join("  ")); }
    std::fs::remove_dir_all(&t).unwrap();
}
