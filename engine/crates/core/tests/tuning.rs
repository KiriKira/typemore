//! What the engine finds out for AI 调优. Set TYPEMORE_DICT to the directory with the dictionaries.
use typemore_core::{bin::Container, pinyin::Scheme, session::{Lang, Session}};
use std::path::PathBuf;

fn open(name: &str) -> Option<(Session, PathBuf)> {
    let d = std::env::var_os("TYPEMORE_DICT").map(PathBuf::from)?; let u = std::env::temp_dir().join(format!("typemore-tuning-{}-{name}", std::process::id())); let _ = std::fs::remove_dir_all(&u); std::fs::create_dir_all(&u).unwrap();
    let mut s = Session::new(&u); s.add_pack(Container::open(&d.join("moe.bin")).unwrap()); for (l, f) in [(Lang::Zh, "zh.bin"), (Lang::En, "en.bin")] { s.load(l, Container::open(&d.join(f)).unwrap()).unwrap(); } s.set_lang(Lang::Zh); Some((s, u))
}
macro_rules! need { ($n:expr) => { match open($n) { Some(x) => x, None => { eprintln!("TYPEMORE_DICT not set, skipped"); return } } } }
fn ty(s: &mut Session, t: &str) { for c in t.chars() { assert!(s.key(c, &[]), "{c}"); } }
fn pick(s: &mut Session, t: &str) { let i = (0..s.count()).find(|&i| s.text(i).as_deref() == Some(t)).unwrap_or_else(|| panic!("{t} not offered")); s.select(i); }

/// As it is really typed: the counts come from what was chosen, in every scheme with letters or digits.
#[test] fn sounds_mixed_up() {
    let (mut s, u) = need!("sounds"); let take = |s: &mut Session| std::mem::take(&mut s.zh.as_mut().unwrap().sounds.counts);
    // No candidate is right, so it is typed again.
    ty(&mut s, "lihao"); for _ in 0..5 { s.backspace(); } ty(&mut s, "nihao"); pick(&mut s, "你好"); let c = take(&mut s); assert_eq!((c.mixed[3], c.seen[3], c.syllables), (1, 1, 2));
    // Only the wrong syllable, from the end back to it.
    ty(&mut s, "zongguo"); for _ in 0..6 { s.backspace(); } ty(&mut s, "hongguo"); pick(&mut s, "中国"); assert_eq!(take(&mut s).mixed[0], 1);
    // Written, deleted, written again.
    ty(&mut s, "xinfu"); s.select(0); s.erased(1); s.erased(1); ty(&mut s, "xingfu"); pick(&mut s, "幸福"); assert_eq!(take(&mut s).mixed[8], 1);
    // The sounds count as the same already: then it shows at once.
    s.configure(Scheme::Full, Scheme::Full, 1, true); s.set_lang(Lang::Zh); ty(&mut s, "zongguo"); pick(&mut s, "中国"); assert_eq!(take(&mut s).mixed[0], 1); ty(&mut s, "zhongguo"); pick(&mut s, "中国"); let c = take(&mut s); assert_eq!((c.mixed[0], c.seen[0]), (0, 1));
    // Something else was wanted, or nothing is to be learned.
    ty(&mut s, "liang"); for _ in 0..5 { s.backspace(); } ty(&mut s, "women"); pick(&mut s, "我们"); assert_eq!(take(&mut s).mixed, [0; 9]); s.set_learning(false); ty(&mut s, "zongguo"); pick(&mut s, "中国"); assert_eq!(take(&mut s), Default::default()); s.set_learning(true);
    s.configure(Scheme::T9, Scheme::T9, 8, true); ty(&mut s, "54426"); pick(&mut s, "你好"); assert_eq!(take(&mut s).mixed[3], 1); s.configure(Scheme::Flypy, Scheme::Flypy, 0, true); ty(&mut s, "zsgo"); for _ in 0..4 { s.backspace(); } ty(&mut s, "vsgo"); pick(&mut s, "中国"); assert_eq!(take(&mut s).mixed[0], 1);
    std::fs::remove_dir_all(u).unwrap();
}
