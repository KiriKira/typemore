//! End-to-end checks against the real dictionaries. Set HAYATE_DICT to the directory with zh/en/ja.bin.
use hayate_core::{bin::Container, pinyin::{fuzzy, Scheme}, session::{Lang, Session}};
use std::path::{Path, PathBuf};

fn dict() -> Option<PathBuf> { std::env::var_os("HAYATE_DICT").map(PathBuf::from) }
fn load(s: &mut Session, d: &Path) { for (l, f) in [(Lang::Zh, "zh.bin"), (Lang::En, "en.bin"), (Lang::Ja, "ja.bin")] { s.load(l, Container::open(&d.join(f)).unwrap()).unwrap(); } }
fn open(name: &str) -> Option<(Session, PathBuf)> {
    let d = dict()?; let u = std::env::temp_dir().join(format!("hayate-{}-{name}", std::process::id())); std::fs::create_dir_all(&u).unwrap();
    let mut s = Session::new(&u); load(&mut s, &d); Some((s, u))
}
fn ty(s: &mut Session, t: &str) { for c in t.chars() { assert!(s.key(c, &[]), "{c}"); } }
fn fresh(s: &mut Session, t: &str) { s.reset(); ty(s, t); }
fn top(s: &Session, n: usize) -> Vec<String> { (0..n).filter_map(|i| s.text(i)).collect() }
fn pick(s: &mut Session, t: &str) { let i = (0..s.count()).find(|&i| s.text(i).as_deref() == Some(t)).unwrap_or_else(|| panic!("{t} not offered: {:?}", top(s, 20))); s.select(i); }
fn committed(s: &mut Session) -> String { let mut b = vec![0u16; 8192]; s.write(0, 0, &mut b); String::from_utf16_lossy(&b[3..3 + b[2] as usize]) }
macro_rules! need { ($n:expr) => { match open($n) { Some(x) => x, None => { eprintln!("HAYATE_DICT not set, skipped"); return } } } }

#[test] fn lexicons_present() {
    let (mut s, _u) = need!("lex");
    for (p, w) in [("nihao", "你好"), ("qiuyeyuan", "秋叶原"), ("songbenqing", "松本清"), ("jiyejia", "吉野家"), ("zailiuka", "在留卡"), ("gaotianmachang", "高田马场"), ("chuyinweilai", "初音未来"), ("leimu", "雷姆"), ("zaojianshazhi", "早见沙织"), ("luosen", "罗森"), ("tangjihede", "唐吉诃德")] {
        fresh(&mut s, p); assert!(top(&s, 5).iter().any(|x| x == w), "{p}: {:?}", top(&s, 5));
    }
}
#[test] fn backspace_equals_fresh_typing() {
    let (mut s, _u) = need!("bs");
    for t in ["woxiangqudongjingwan", "nhmzhongg", "xianzaijidianle", "zhshch"] { for cut in 1..t.len() {
        fresh(&mut s, t); for _ in cut..t.len() { s.backspace(); } let a = top(&s, 8); fresh(&mut s, &t[..cut]); assert_eq!(a, top(&s, 8), "{t} @ {cut}");
    } }
}
#[test] fn learns_after_one_correction() {
    let (mut s, u) = need!("learn"); let han = |t: &str| t.chars().count() == 2 && t.chars().all(|c| ('\u{4e00}'..'\u{a000}').contains(&c));
    ty(&mut s, "shishi"); let before = s.text(0).unwrap(); let other = (1..12).filter_map(|i| s.text(i)).find(|t| han(t) && *t != before).unwrap();
    pick(&mut s, &other); committed(&mut s); fresh(&mut s, "shishi"); assert_eq!(s.text(0).unwrap(), other);
    s.save().unwrap(); let mut t = Session::new(&u); load(&mut t, &dict().unwrap()); ty(&mut t, "shishi"); assert_eq!(t.text(0).unwrap(), other, "survives restart");
}
#[test] fn builds_new_phrases_and_forgets() {
    let (mut s, _u) = need!("phrase"); let w = "晨雾悠".to_string();
    ty(&mut s, "chenwuyou"); for c in ["晨", "雾", "悠"] { pick(&mut s, c); } assert_eq!(committed(&mut s), w);
    fresh(&mut s, "chenwuyou"); assert!(top(&s, 3).contains(&w), "{:?}", top(&s, 5));
    let i = (0..5).find(|&i| s.text(i).unwrap() == w).unwrap(); s.forget(i); fresh(&mut s, "chenwuyou"); assert!(!top(&s, 30).contains(&w));
}
#[test] fn partial_selection_and_undo() {
    let (mut s, _u) = need!("partial"); ty(&mut s, "woxihuanni"); pick(&mut s, "我"); assert!(s.preedit().starts_with('我') && s.is_composing()); assert_eq!(s.text(0).unwrap(), "喜欢你");
    for _ in 0.."xihuanni".len() { s.backspace(); } assert_eq!(s.preedit(), "wo"); s.commit_raw(); assert_eq!(committed(&mut s), "wo"); assert!(!s.is_composing());
}
#[test] fn schemes() {
    let (mut s, _u) = need!("schemes");
    for (sc, f, k, w) in [(Scheme::Flypy, 0, "nihc", "你好"), (Scheme::Zrm, 0, "nihk", "你好"), (Scheme::Mspy, 0, "nihk", "你好"), (Scheme::T9, 0, "64426", "你好"), (Scheme::Full, fuzzy::SH, "sanghai", "上海")] {
        s.zh.as_mut().unwrap().configure(sc, f, true); fresh(&mut s, k); assert!(top(&s, 3).iter().any(|x| x == w), "{sc:?} {k}: {:?}", top(&s, 5));
    }
}
#[test] fn mixed_english_and_dates() {
    let (mut s, _u) = need!("mix"); ty(&mut s, "github"); assert_eq!(s.text(0).unwrap(), "GitHub");
    s.set_now(1_766_448_000); s.tz_minutes = 540; fresh(&mut s, "riqi"); assert!(top(&s, 5).contains(&"2025年12月23日".to_string()), "{:?}", top(&s, 6));
}
#[test] fn japanese() {
    let (mut s, _u) = need!("ja"); s.set_lang(Lang::Ja);
    for (k, w) in [("konnichiha", "こんにちは"), ("わたしのなまえはなかのです", "私の名前は中野です"), ("nihongowobenkyousiteimasu", "日本語を勉強しています")] { fresh(&mut s, k); assert_eq!(s.text(0).unwrap(), w); }
    fresh(&mut s, "ありか"); assert!(s.modify()); ty(&mut s, "とう"); assert_eq!(s.text(0).unwrap(), "ありがとう");
    for _ in 0..5 { s.backspace(); } assert!(!s.is_composing());
}
#[test] fn english() {
    let (mut s, _u) = need!("en"); s.set_lang(Lang::En); ty(&mut s, "teh"); assert!(s.will_fix()); assert_eq!(s.text(0).unwrap(), "the");
    fresh(&mut s, "hello"); assert!(!s.will_fix()); assert_eq!(s.text(0).unwrap(), "hello"); s.select(0); assert_eq!(committed(&mut s), "hello"); assert!(s.count() > 0, "next-word predictions");
}
/// Random keys, deletes and selections must never panic.
#[test] fn fuzz() {
    let (mut s, _u) = need!("fuzz"); let mut r = 0x1234_5678_9abc_def1u64; let mut rnd = |n: u64| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; r % n };
    for round in 0..6 { let l = [Lang::Zh, Lang::Ja, Lang::En][round % 3]; let t9 = round > 2; s.set_lang(l); if l == Lang::Zh { s.zh.as_mut().unwrap().configure(if t9 { Scheme::T9 } else { Scheme::Full }, if t9 { 0 } else { 511 }, true); }
        for _ in 0..2500 { match rnd(20) { 0..=13 => { let c = if l == Lang::Zh && t9 { b'2' + rnd(8) as u8 } else { b"aaeeiioouunnghhzcsxjqtkmwylrdbpfgv'"[rnd(35) as usize] }; s.key(c as char, &[(b's', 2.0)]); } 14..=16 => { s.backspace(); } 17 | 18 => { let n = s.count() as u64; if n > 0 { s.select(rnd(n) as usize); committed(&mut s); } } _ => { if rnd(4) == 0 { s.commit_raw(); committed(&mut s); } } } s.preedit(); }
    }
}
/// Straight strokes through the key centres: words chain, alternatives work, one backspace removes one stroke.
#[test] fn glide() {
    use hayate_core::glide::qwerty; let (mut s, _u) = need!("glide");
    let path = |w: &str| { let k = qwerty(); let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).collect(); let mut p = vec![]; for x in c.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * t, x[0].1 + (x[1].1 - x[0].1) * t)); } } p.push(*c.last().unwrap()); p };
    // The same stroke is sent repeatedly while the finger moves; only the last state counts.
    let p = path("mingtian"); s.glide(&p[..p.len() / 2], false); s.glide(&p, false); s.end_glide(); assert_eq!(s.text(0).unwrap(), "明天");
    s.glide(&path("tianqi"), false); s.end_glide(); assert_eq!(s.text(0).unwrap(), "明天天气"); s.backspace(); assert_eq!(s.text(0).unwrap(), "明天");
    ty(&mut s, "jian"); assert_eq!(s.text(0).unwrap(), "明天见"); s.select(0); assert_eq!(committed(&mut s), "明天见");
    s.reset(); s.glide(&path("women"), false); s.end_glide(); for i in 0..s.count().min(12) { let t = s.text(i).unwrap(); let mut b = vec![0u16; 4096]; s.write(0, 4, &mut b); assert!(!t.is_empty()); }
    let alt = s.text(1).unwrap(); s.select(1); let c = committed(&mut s); assert!(c == alt || s.is_composing(), "{c} {alt}");
    s.set_lang(Lang::En); s.glide(&path("keyboard"), true); assert_eq!(s.text(0).unwrap(), "Keyboard"); s.backspace(); assert!(!s.is_composing());
}
