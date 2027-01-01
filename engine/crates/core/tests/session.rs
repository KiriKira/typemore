//! End-to-end checks against the real dictionaries. Set TYPEMORE_DICT to the directory with zh/en/ja.bin.
use typemore_core::{bin::Container, pinyin::{fuzzy, Scheme}, session::{Lang, Session}};
use std::path::{Path, PathBuf};

fn dict() -> Option<PathBuf> { std::env::var_os("TYPEMORE_DICT").map(PathBuf::from) }
fn load(s: &mut Session, d: &Path) { if let Ok(p) = Container::open(&d.join("moe.bin")) { s.add_pack(p); } if let Ok(p) = Container::open(&d.join("jp.bin")) { s.add_japan(p).unwrap(); } for (l, f) in [(Lang::Zh, "zh.bin"), (Lang::En, "en.bin"), (Lang::Ja, "ja.bin")] { s.load(l, Container::open(&d.join(f)).unwrap()).unwrap(); } }
fn open(name: &str) -> Option<(Session, PathBuf)> {
    let d = dict()?; let u = std::env::temp_dir().join(format!("typemore-{}-{name}", std::process::id())); std::fs::create_dir_all(&u).unwrap();
    let mut s = Session::new(&u); load(&mut s, &d); Some((s, u))
}
fn ty(s: &mut Session, t: &str) { for c in t.chars() { assert!(s.key(c, &[]), "{c}"); } }
fn fresh(s: &mut Session, t: &str) { s.reset(); ty(s, t); }
fn top(s: &Session, n: usize) -> Vec<String> { (0..n).filter_map(|i| s.text(i)).collect() }
fn pick(s: &mut Session, t: &str) { let i = (0..s.count()).find(|&i| s.text(i).as_deref() == Some(t)).unwrap_or_else(|| panic!("{t} not offered: {:?}", top(s, 20))); s.select(i); }
fn committed(s: &mut Session) -> String { let mut b = vec![0u16; 8192]; s.write(0, 0, &mut b); String::from_utf16_lossy(&b[3..3 + b[2] as usize]) }
macro_rules! need { ($n:expr) => { match open($n) { Some(x) => x, None => { eprintln!("TYPEMORE_DICT not set, skipped"); return } } } }

#[test] fn lexicons_present() {
    let (mut s, _u) = need!("lex");
    for (p, w) in [("nihao", "你好"), ("qiuyeyuan", "秋叶原"), ("songbenqing", "松本清"), ("jiyejia", "吉野家"), ("zailiuka", "在留卡"), ("gaotianmachang", "高田马场"), ("chuyinweilai", "初音未来"), ("leimu", "雷姆"), ("zaojianshazhi", "早见沙织"), ("luosen", "罗森"), ("tangjihede", "唐吉诃德")] {
        fresh(&mut s, p); assert!(top(&s, 5).iter().any(|x| x == w), "{p}: {:?}", top(&s, 5));
    }
}
#[test] fn knows_its_own_name() { let (mut s, _u) = need!("name"); for (p, w) in [("wennai", "文乃"), ("wennaishurufa", "文乃输入法")] { fresh(&mut s, p); assert_eq!(s.text(0).unwrap(), w); } }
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
/// English words within a sentence, but not where the letters are plain pinyin or initials.
#[test] fn english_within_sentences() {
    let (mut s, _u) = need!("latin");
    for (k, w) in [("woyongpythonxiedaima", "我用Python写代码"), ("jintiandeadlinedaole", "今天deadline到了"), ("fayigepdfgeiwo", "发一个PDF给我"), ("iphonehuaile", "iPhone坏了")] { fresh(&mut s, k); assert_eq!(s.text(0).unwrap(), w); }
    assert_eq!(s.preedit(), "iphone'huai'le"); pick(&mut s, "iPhone"); assert_eq!(s.text(0).unwrap(), "坏了"); s.select(0); committed(&mut s);
    for (k, w) in [("womenkaishi", "我们开始"), ("nanrenhenduo", "男人很多"), ("tahenhao", "他很好"), ("shanghaidaxue", "上海大学")] { fresh(&mut s, k); assert_eq!(s.text(0).unwrap(), w); }
    // The English word is not learned, what stands around it is; and deleting counts its letters.
    // Where there is a Japanese name for it as well, that goes first until the English was chosen twice.
    s.clear_learned(); for _ in 0..2 { fresh(&mut s, "womenqukfc"); let v = top(&s, 3); assert!(v[0] == "我们去ケンタッキー" && v.contains(&"我们去KFC".into()), "{v:?}"); pick(&mut s, "我们去KFC"); assert_eq!(committed(&mut s), "我们去KFC"); }
    fresh(&mut s, "womenqukfc"); assert_eq!(s.text(0).unwrap(), "我们去KFC"); s.zh.as_mut().unwrap().user.clear(); fresh(&mut s, "womenqukfc"); pick(&mut s, "我们去KFC"); committed(&mut s); let used = |s: &Session| s.zh.as_ref().unwrap().user.len(); assert_eq!(used(&s), 2); s.erased(3); assert_eq!(used(&s), 2); s.erased(1); assert_eq!(used(&s), 1);
    // Typing on, deleting and typing again come to the same.
    fresh(&mut s, "womenqukfcchifan"); let v = top(&s, 6); for _ in 0..8 { s.backspace(); } ty(&mut s, "fcchifan"); assert_eq!(top(&s, 6), v); s.reset();
    s.mix_english = false; fresh(&mut s, "womenqukfc"); assert!(top(&s, 9).iter().all(|t| t.is_ascii() || !t.contains("KFC"))); s.mix_english = true; fresh(&mut s, "womenqukfc"); assert_eq!(s.text(0).unwrap(), "我们去KFC");
    // Deleting a name counts what it looks like, not what was typed for it.
    s.clear_learned(); fresh(&mut s, "qutangjihede"); pick(&mut s, "去ドンキ"); committed(&mut s); let two = used(&s); s.erased(3); assert!(used(&s) < two && used(&s) > 0); s.erased(1); assert_eq!(used(&s), 0);
}
/// A longer word that was picked once is offered early for its beginning, whether the dictionary has it or not, and keeps its whole reading.
#[test] fn completions_follow_use() {
    let (mut s, u) = need!("complete");
    for (k, w, full) in [("zhiyuan", "志愿者", "zhiyuanzhe"), ("yanjiu", "研究所", "yanjiusuo")] {
        fresh(&mut s, k); let first = s.text(0).unwrap(); pick(&mut s, w); assert_eq!(committed(&mut s), w); fresh(&mut s, k); assert_eq!(top(&s, 2), [first, w.to_string()]);
        pick(&mut s, w); committed(&mut s); fresh(&mut s, full); assert_eq!(s.text(0).unwrap(), w); fresh(&mut s, &k[..k.len() - 2]); s.select(0); committed(&mut s);
    }
    s.reset(); ty(&mut s, "chenwuyou"); for c in ["晨", "雾", "悠"] { pick(&mut s, c); } committed(&mut s); fresh(&mut s, "chenwu"); assert!(top(&s, 3).contains(&"晨雾悠".into()), "{:?}", top(&s, 5)); pick(&mut s, "晨雾悠"); assert_eq!(committed(&mut s), "晨雾悠");
    s.save().unwrap(); let mut t = Session::new(&u); load(&mut t, &dict().unwrap()); ty(&mut t, "zhiyuan"); assert_eq!(t.text(1).unwrap(), "志愿者");
}
/// A damaged file costs what was learned since the save before, not everything; and clearing leaves no copy.
#[test] fn learned_words_have_a_backup() {
    let (mut s, u) = need!("backup"); let has = |u: &Path| { let mut t = Session::new(u); load(&mut t, &dict().unwrap()); ty(&mut t, "gongji"); t.text(0).unwrap() == "公鸡" };
    ty(&mut s, "gongji"); pick(&mut s, "公鸡"); s.save_soon(); ty(&mut s, "shishi"); s.select(1); s.save().unwrap(); assert!(has(&u));
    let f = u.join("zh.user"); let mut b = std::fs::read(&f).unwrap(); let n = b.len(); b[n / 2] ^= 4; std::fs::write(&f, b).unwrap(); assert!(has(&u), "from the backup"); std::fs::remove_file(&f).ok(); assert!(has(&u), "nothing but the backup");
    s.clear_learned(); assert_eq!(std::fs::read_dir(&u).unwrap().count(), 0); s.save().unwrap(); assert!(!has(&u));
    // As when the disk is full: what could not be written is written later.
    std::fs::create_dir(u.join("zh.user.tmp")).unwrap(); s.reset(); ty(&mut s, "gongji"); pick(&mut s, "公鸡"); assert!(s.save().is_err()); std::fs::remove_dir(u.join("zh.user.tmp")).unwrap(); s.save().unwrap(); assert!(has(&u));
}
/// What is deleted right after it was written was a mistake and leaves no trace; what stays keeps what it taught.
#[test] fn deleting_takes_back() {
    let (mut s, _u) = need!("undo"); let used = |s: &Session| { let mut v: Vec<(String, String)> = s.zh.as_ref().unwrap().user.iter().map(|w| (w.1.to_string(), format!("{:.4}", w.2))).collect(); v.sort(); v };
    ty(&mut s, "gongji"); let first = s.text(0).unwrap(); pick(&mut s, "公鸡"); committed(&mut s); s.erased(1); assert!(used(&s).is_empty()); s.erased(1); s.set_context(Some("")); ty(&mut s, "gongji"); assert_eq!(s.text(0).unwrap(), first);
    // Only the last word of two goes, and what follows a deletion is learned as ever.
    s.reset(); ty(&mut s, "women"); pick(&mut s, "我们"); let kept = used(&s); ty(&mut s, "gongji"); pick(&mut s, "公鸡"); assert_eq!(used(&s).len(), 2); s.erased(2); s.set_context(Some("我们")); assert_eq!(used(&s), kept);
    ty(&mut s, "gongji"); pick(&mut s, "攻击"); let two = used(&s); assert_eq!(two.len(), 2); s.erased(1); assert_eq!(used(&s), kept);
    // A phrase put together from pieces goes with its last piece.
    s.clear_learned(); s.reset(); ty(&mut s, "chenwuyou"); for c in ["晨", "雾", "悠"] { pick(&mut s, c); } assert_eq!(used(&s).len(), 4); s.erased(1); assert_eq!(used(&s).iter().map(|x| x.0.as_str()).collect::<Vec<_>>(), ["晨", "雾"]);
    // Text that was there before, or behind a comma, is none of our business.
    s.clear_learned(); s.reset(); ty(&mut s, "gongji"); pick(&mut s, "公鸡"); let kept = used(&s); s.committed_other(); s.erased(3); assert_eq!(used(&s), kept); ty(&mut s, "gongji"); pick(&mut s, "公鸡"); let kept = used(&s); s.reset(); s.erased(2); assert_eq!(used(&s), kept);
    s.set_lang(Lang::Ja); ty(&mut s, "hashi"); let i = (1..s.count()).find(|&i| s.text(i).unwrap() == "橋").unwrap(); s.select(i); assert!(!s.ja.as_ref().unwrap().user.is_empty()); s.erased(1); assert!(s.ja.as_ref().unwrap().user.is_empty());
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
#[test] fn goes_on_from_the_last_word() {
    let (mut s, _u) = need!("follow"); let say = |s: &mut Session, k: &str, w: &str| { ty(s, k); pick(s, w); assert_eq!(committed(s), w); };
    s.reset(); ty(&mut s, "xiang"); assert_ne!(s.text(0).unwrap(), "箱"); s.reset();
    for (k, w, k2, w2) in [("xingli", "行李", "xiang", "箱"), ("xingli", "行李", "xjang", "箱"), ("bianli", "便利", "dian", "店"), ("shanghai", "上海", "dishini", "迪士尼"), ("qiuye", "秋叶", "yuan", "原")] {
        s.clear_learned(); s.reset(); say(&mut s, k, w); assert!(k == "shanghai" || top(&s, 8).iter().any(|x| x == w2), "suggested after {w}: {:?}", top(&s, 8)); ty(&mut s, k2); assert_eq!(s.text(0).unwrap(), w2, "{w} {k2}");
        for _ in 0..k2.len() { s.backspace(); } ty(&mut s, k2); assert_eq!(s.text(0).unwrap(), w2, "typed again");
        s.reset(); s.committed_other(); ty(&mut s, k2); assert!(s.text(0).unwrap() != w2 || k2 == "dishini", "no longer behind {w}");
    }
    // A word put together from single characters, and one that is still being chosen piece by piece.
    s.clear_learned(); s.reset(); say(&mut s, "xin", "新"); say(&mut s, "gan", "干"); ty(&mut s, "xian"); assert_eq!(s.text(0).unwrap(), "线");
    s.clear_learned(); s.reset(); ty(&mut s, "xinglixiang"); pick(&mut s, "行李"); assert_eq!(s.text(0).unwrap(), "箱"); s.backspace(); s.backspace(); assert!(s.is_composing());
}
#[test] fn reads_what_stands_before_the_cursor() {
    let (mut s, _u) = need!("before");
    for (b, k, w) in [("行李", "xiang", "箱"), ("我刚买了个行李", "xiang", "箱"), ("坐东海道新干", "xian", "线"), ("OK，不好意", "si", "思"), ("在秋叶", "yuan", "原")] { s.reset(); s.set_context(Some(b)); assert_eq!(s.count(), 0, "nothing pops up by itself"); ty(&mut s, k); assert_eq!(s.text(0).unwrap(), w, "{b}"); }
    for b in [None, Some(""), Some("行李，"), Some("行李 "), Some("abc"), Some("😀"), Some("𠮷")] { s.reset(); s.set_context(b); ty(&mut s, "xiang"); assert_ne!(s.text(0).unwrap(), "箱", "{b:?}"); }
}
/// Sentences that differ only at their beginning, which the lattice itself does not keep apart.
#[test] fn other_readings_of_a_sentence() {
    let (mut s, _u) = need!("rivals");
    for (k, a, b) in [("tadeshoujihuaile", "他的手机坏了", "她的手机坏了"), ("tamenxianghuijia", "他们想回家", "她们想回家")] {
        fresh(&mut s, k); let v = top(&s, 6); assert!(v.contains(&a.into()) && v.contains(&b.into()), "{v:?}"); let u: std::collections::HashSet<_> = v.iter().collect(); assert_eq!(u.len(), v.len(), "nothing twice");
        pick(&mut s, b); assert_eq!(committed(&mut s), b); fresh(&mut s, k); for _ in 0..2 { s.backspace(); } assert!(s.is_composing());
    }
    // Keys that nothing can be made of, at the front and in between.
    for k in ["vtadeshoujihuaile", "tadeshoujivhuaile", "vvv", "vuivuivui"] { fresh(&mut s, k); for i in 0..s.count().min(8) { assert!(!s.text(i).unwrap().is_empty()); } if s.count() > 1 { s.select(1); } }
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
/// Straight strokes through the key centres: words chain, alternatives work, backspace takes one syllable after the other.
#[test] fn glide() {
    use typemore_core::glide::qwerty; let (mut s, _u) = need!("glide");
    let path = |w: &str| { let k = qwerty(); let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).collect(); let mut p = vec![]; for x in c.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * t, x[0].1 + (x[1].1 - x[0].1) * t)); } } p.push(*c.last().unwrap()); p };
    // The same stroke is sent repeatedly while the finger moves; only the last state counts.
    let p = path("mingtian"); s.glide(&p[..p.len() / 2], false); s.glide(&p, false); s.end_glide(); assert_eq!(s.text(0).unwrap(), "明天");
    s.glide(&path("tianqi"), false); s.end_glide(); assert_eq!(s.text(0).unwrap(), "明天天气"); s.backspace(); assert_eq!(s.preedit(), "ming'tian'tian"); s.backspace(); assert_eq!(s.text(0).unwrap(), "明天");
    ty(&mut s, "jian"); assert_eq!(s.text(0).unwrap(), "明天见"); s.select(0); assert_eq!(committed(&mut s), "明天见");
    s.reset(); s.glide(&path("women"), false); s.end_glide(); for i in 0..s.count().min(12) { let t = s.text(i).unwrap(); let mut b = vec![0u16; 4096]; s.write(0, 4, &mut b); assert!(!t.is_empty()); }
    let alt = s.text(1).unwrap(); s.select(1); let c = committed(&mut s); assert!(c == alt || s.is_composing(), "{c} {alt}");
    s.set_lang(Lang::En); s.glide(&path("keyboard"), true); assert_eq!(s.text(0).unwrap(), "Keyboard"); s.backspace(); assert!(!s.is_composing());
}
/// What came of strokes is deleted by the syllable, what was typed by the letter, whatever happened in between.
#[test] fn backspace_after_strokes() {
    let (mut s, _u) = need!("strokes"); let k = typemore_core::glide::qwerty(); let path = |w: &str| w.bytes().map(|b| k[(b - b'a') as usize]).collect::<Vec<_>>();
    fn slide(s: &mut Session, p: &[(f32, f32)]) { assert!(s.glide(p, false)); s.end_glide(); }
    fn back(s: &mut Session, want: &[&str]) { for w in want { assert!(s.backspace()); assert_eq!(s.preedit(), *w); } }
    // One stroke, and the same candidates as if only that much had been typed.
    slide(&mut s, &path("diyige")); back(&mut s, &["di'yi"]); let left = top(&s, 12); assert_eq!(left[0], "第一"); fresh(&mut s, "di'yi'"); assert_eq!(top(&s, 12), left);
    s.reset(); slide(&mut s, &path("diyige")); back(&mut s, &["di'yi", "di", ""]); assert!(!s.is_composing());
    // Several strokes, with letters before, between and behind them.
    fresh(&mut s, "wo"); slide(&mut s, &path("mingtian")); ty(&mut s, "qu"); slide(&mut s, &path("beijing")); ty(&mut s, "wa"); assert_eq!(s.preedit(), "wo'ming'tian'qu'bei'jing'wa");
    back(&mut s, &["wo'ming'tian'qu'bei'jing'w", "wo'ming'tian'qu'bei'jing", "wo'ming'tian'qu'bei", "wo'ming'tian'qu", "wo'ming'tian'q", "wo'ming'tian", "wo'ming", "wo", "w", ""]);
    // Deleting and going on.
    slide(&mut s, &path("mingtian")); back(&mut s, &["ming"]); slide(&mut s, &path("nian")); assert_eq!(s.text(0).unwrap(), "明年"); back(&mut s, &["ming"]); ty(&mut s, "nian"); assert_eq!(s.text(0).unwrap(), "明年"); back(&mut s, &["ming'nia"]);
    // Words that were chosen come back when nothing is left behind them, still in syllables.
    s.reset(); slide(&mut s, &path("womenmingtianqu")); pick(&mut s, "我们"); back(&mut s, &["我们ming'tian", "我们ming", "wo'men", "wo", ""]); assert!(!s.is_composing());
    // The same when only the first half of a candidate was kept.
    slide(&mut s, &path("womenmingtianqu")); assert!(s.pieces(0).concat().starts_with("我们明天") && s.keep(0, 2)); assert_eq!(s.preedit(), "我们ming'tian'qu"); back(&mut s, &["我们ming'tian", "我们ming", "wo'men", "wo", ""]); assert!(!s.is_composing());
    // A stroke that is still being drawn goes as a whole, and is drawn on.
    slide(&mut s, &path("mingtian")); assert!(s.glide(&path("tianqi"), false)); back(&mut s, &["ming'tian"]); slide(&mut s, &path("tianqi")); assert_eq!(s.text(0).unwrap(), "明天天气");
}
/// Nobody goes all the way to a key before turning around: the corners of these strokes are cut by a third of a key.
#[test] fn glide_in_a_hurry() {
    let (mut s, _u) = need!("hurry"); let k = typemore_core::glide::qwerty();
    let path = |w: &str| { let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).collect(); let mut p = c.clone();
        let to = |a: (f32, f32), b: (f32, f32)| { let l = (b.0 - a.0).hypot(b.1 - a.1); ((b.0 - a.0) / l, (b.1 - a.1) / l) };
        for i in 1..c.len() - 1 { let (a, b) = (to(c[i], c[i - 1]), to(c[i], c[i + 1])); p[i] = (c[i].0 + (a.0 + b.0) * 0.17, c[i].1 + (a.1 + b.1) * 0.17); }
        let mut out = vec![]; for x in p.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; out.push((x[0].0 + (x[1].0 - x[0].0) * t, x[0].1 + (x[1].1 - x[0].1) * t)); } } out.push(*p.last().unwrap()); out };
    for (py, text) in [("diyige", "第一个"), ("womenyiqi", "我们一起"), ("meiguanxi", "没关系"), ("xianzai", "现在")] { s.reset(); assert!(s.glide(&path(py), false)); s.end_glide(); assert_eq!(s.text(0).unwrap(), text, "{py}"); }
    // Several words in one stroke, which the dictionary does not have as one.
    s.reset(); assert!(s.glide(&path("womenmingtianqu"), false)); s.end_glide(); assert_eq!(s.text(0).unwrap(), "我们明天去");
}

/// chong and cong are the same stroke. Which one it was, what comes after it tells, whether that is drawn or typed.
#[test] fn later_strokes_explain_earlier_ones() {
    let (mut s, _u) = need!("explain"); let k = typemore_core::glide::qwerty();
    let path = |w: &str| { let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).collect(); let mut p = vec![]; for x in c.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * t, x[0].1 + (x[1].1 - x[0].1) * t)); } } p.push(*c.last().unwrap()); p };
    fn slide(s: &mut Session, p: &[(f32, f32)]) { assert!(s.glide(p, false)); s.end_glide(); }
    for (v, t) in [(vec!["cong", "lang"], "冲浪"), (vec!["cong", "dian"], "充电"), (vec!["cong", "lai"], "从来"), (vec!["cong", "xin", "kai", "shi"], "重新开始")] { s.reset(); for w in v { slide(&mut s, &path(w)); } assert_eq!(s.text(0).unwrap(), t); }
    s.reset(); slide(&mut s, &path("cong")); assert_eq!(s.preedit(), "cong"); ty(&mut s, "lang"); assert_eq!(s.preedit(), "chong'lang"); assert_eq!(s.text(0).unwrap(), "冲浪"); s.reset(); slide(&mut s, &path("cong")); ty(&mut s, "lai"); assert_eq!(s.text(0).unwrap(), "从来");
    // While the finger moves the first one may change, but a stroke that is taken back leaves everything as it was. Drawn once more it explains as much as before.
    s.reset(); slide(&mut s, &path("cong")); assert!(s.glide(&path("lang"), false)); assert_eq!(s.preedit(), "chong'lang"); assert!(s.backspace()); assert_eq!(s.preedit(), "cong"); s.end_glide();
    slide(&mut s, &path("lang")); assert_eq!(s.text(0).unwrap(), "冲浪"); s.backspace(); assert_eq!(s.preedit(), "chong"); slide(&mut s, &path("lai")); assert_eq!(s.text(0).unwrap(), "从来");
    // What the user has settled stays.
    s.reset(); slide(&mut s, &path("cong")); slide(&mut s, &path("lang")); let i = (0..s.count()).find(|&i| s.text(i).unwrap() == "从狼").unwrap(); s.select(i); assert_eq!(committed(&mut s), "从狼");
    s.reset(); slide(&mut s, &path("cong")); s.firsts = true; s.syllable(0); slide(&mut s, &path("lang")); assert_eq!(s.preedit(), "cong'lang");
}
/// A hand that always lands low and to the right is met there after a few words, and none of it is learned from what was not chosen.
#[test] fn learns_how_somebody_slides() {
    use typemore_core::glide::{qwerty, trace, Habit}; let (mut s, _u) = need!("slides"); let k = qwerty(); let (dx, dy) = (0.3, 0.2);
    let path = |w: &str| { let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).map(|p| (p.0 + dx, p.1 + dy)).collect(); let mut p = vec![]; for x in c.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * t, x[0].1 + (x[1].1 - x[0].1) * t)); } } p.push(*c.last().unwrap()); p };
    s.set_learning(false); s.glide(&path("women"), false); s.end_glide(); s.backspace(); s.reset(); s.key('a', &[]); s.select(0); assert!(s.traced.0.is_empty());
    for w in ["women", "mingtian", "xianzai", "zhongguo", "pengyou", "gongzuo", "women", "mingtian", "xianzai", "pengyou"] { s.reset(); let shown = s.glide(&path(w), false); s.end_glide(); assert!(shown); if s.preedit().replace('\'', "") == w { s.select(0); } let t = std::mem::take(&mut s.traced); s.habit.learn(&t); }
    let a = s.habit.applied(&k); let mean = |f: fn((f32, f32)) -> f32| (0..26).map(|i| f(a[i]) - f(k[i])).sum::<f32>() / 26.0; let (x, y) = (mean(|p| p.0), mean(|p| p.1)); assert!((0.12..0.35).contains(&x) && (0.07..0.25).contains(&y), "{x} {y}");
    assert_eq!(Habit::default().applied(&k), k);
    // A thumb that does not reach the sides: what the other keys show is expected of those that were never seen, each on its own side.
    let mut short = Habit::default(); for c in b"wertyuiosdfghjkxcvbnm" { let i = (c - b'a') as usize; short.learn(&(vec![(i as u8, (5.0 - k[i].0) * 0.06, 0.0); 9], Default::default())); } let a = short.applied(&k); let off = |c: u8| { let i = (c - b'a') as usize; a[i].0 - k[i].0 }; assert!(off(b'q') > 0.1 && off(b'p') < -0.1 && off(b'g').abs() < 0.05, "{} {} {}", off(b'q'), off(b'p'), off(b'g'));
    // In the middle of the keys there is little to learn, only that turns are not cut as short as most people do, and nothing at all from a stroke that means something else.
    let mid: Vec<(f32, f32)> = path("women").into_iter().map(|p| (p.0 - dx, p.1 - dy)).collect(); assert!(trace(&mid, &[], b"women", &k, &k, 0.0, &Default::default()).0.iter().all(|t| t.1.abs() < 0.5 && t.2.abs() < 0.5)); let (v, m) = trace(&mid, &[], b"quanbu", &k, &k, 0.0, &Default::default()); assert!(v.is_empty() && m.iter().all(|&x| x == 0.0));
    s.reset(); s.set_lang(Lang::En); s.glide(&path("keyboard"), false); s.end_glide(); s.select(0); assert_eq!(s.traced.0.len(), 8);
}
/// One hand goes far past the last letter when it slides right and stops short when it slides left. The other hand is taken to do the same the other way round until it has shown what it does.
#[test] fn hands_learn_from_each_other() {
    use typemore_core::glide::{qwerty, trace, From, Habit, Manner}; let k = qwerty(); let m = Manner::default(); let twin = |b: u8| b"lcbjihgfedsazxwqpukyrvontm"[(b - b'a') as usize]; let words = ["women", "mingtian", "xianzai", "zhongguo", "pengyou", "gongzuo", "shijie", "keyi", "zenme", "dajia"];
    let draw = |w: &[u8], way: f32| { let mut c: Vec<(f32, f32)> = w.iter().map(|b| k[(b - b'a') as usize]).collect(); let n = c.len(); let v = (c[n - 1].0 - c[n - 2].0, c[n - 1].1 - c[n - 2].1); let l = v.0.hypot(v.1 * 1.3); let far = if v.0 * way > 0.0 { 0.45 } else { -0.1 }; c[n - 1].0 += v.0 / l * far; c[n - 1].1 += v.1 / l * far;
        let mut p = vec![]; for x in c.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * t + 0.1 * way, x[0].1 + (x[1].1 - x[0].1) * t + 0.15)); } } p.push((c[n - 1].0 + 0.1 * way, c[n - 1].1 + 0.15)); p };
    let hand = |way: f32| { let mut h = Habit::default(); for _ in 0..4 { for w in words { let w: Vec<u8> = w.bytes().map(|b| if way > 0.0 { b } else { twin(b) }).collect(); let a = h.applied(&k); let t = trace(&draw(&w, way), &[], &w, &a, &k, 0.0, &m); h.learn(&t); } } h };
    let (right, left) = (hand(1.0), hand(-1.0)); let past = |h: &Habit, x: f32| { let d = h.manner(&m).drift; d[0] * x + d[4] }; assert!(past(&right, 1.0) > 0.2 && past(&right, -1.0) > -0.1 && past(&left, -1.0) < -0.2 && past(&left, 1.0) < 0.1, "{:?} {:?}", right.manner(&m).drift, left.manner(&m).drift);
    let near = |a: &Habit, b: &Habit| { let (x, y) = (a.applied(&k), b.applied(&k)); (0..26).all(|i| (x[i].0 - y[i].0).abs() < 0.02 && (x[i].1 - y[i].1).abs() < 0.02) && a.manner(&m).drift.iter().zip(b.manner(&m).drift).all(|(x, y)| (x - y).abs() < 0.02) };
    let from = |o: &Habit, f: From, most: f32| { let mut h = Habit::default(); h.borrow(o, f, most); h }; assert!(near(&from(&right, From::Other, 1e4), &left)); assert!(near(&from(&right, From::Same, 1e4), &right)); assert!(!near(&right, &left));
    // Nobody knows which hand: what goes right for one goes left for the other, so only the rest is left. A little is a start and no more.
    let any = from(&right, From::Any, 1e4); assert!(near(&any, &from(&left, From::Any, 1e4))); let a = any.applied(&k); assert!((0..26).map(|i| a[i].0 - k[i].0).sum::<f32>().abs() < 0.3 && (0..26).map(|i| a[i].1 - k[i].1).sum::<f32>() > 1.0);
    let mut own = left; own.borrow(&right, From::Same, 4.0); let (a, b, c) = (past(&own, -1.0), past(&left, -1.0), past(&right, -1.0)); assert!((a - b).abs() < (a - c).abs()); assert!(near(&from(&right, From::Same, 0.0), &Habit::default()));
}
/// The same line is zou or zhou (from z to o it passes over h). How long it took tells, for hands of any speed once they are known.
/// ti and tui are the same line too, but 题 is so much likelier than 腿 on its own that the time of a fast hand is not enough.
#[test] fn letters_on_the_way_take_time() {
    use typemore_core::glide::{qwerty, Habit, Manner}; let (mut s, _u) = need!("pace"); let k = qwerty(); s.set_learning(false);
    // Straight from letter to letter at an even speed, each way taking what it takes with so many ms for a letter.
    let draw = |w: &str, unit: f32| { let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).collect(); let (mut p, mut t, mut at) = (vec![], vec![], 0.0); for x in c.windows(2) { let long = (x[1].0 - x[0].0).hypot((x[1].1 - x[0].1) * 1.3); let ms = unit * (1.0 + 0.19 * long); for i in 0..10 { let i = i as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * i, x[0].1 + (x[1].1 - x[0].1) * i)); t.push(at + ms * i); } at += ms; } p.push(*c.last().unwrap()); t.push(at); (p, t) };
    for unit in [60.0, 130.0, 280.0] {
        s.habit = Habit::default(); s.manner = Manner::default(); for w in ["women", "mingtian", "xianzai", "pengyou", "women", "mingtian"] { s.reset(); let (p, t) = draw(w, unit); assert!(s.glide_timed(&p, &t, false)); s.end_glide(); s.select(0); let t = std::mem::take(&mut s.traced); s.habit.learn(&t); } let pace = s.habit.manner(&s.manner).pace; assert!((pace - unit.ln()).abs() < 0.25, "{unit}: {pace}");
        let mut read = |w: &str, timed: bool| { s.reset(); let (p, t) = draw(w, unit); s.glide_timed(&p, if timed { &t } else { &[] }, false); s.end_glide(); s.preedit() }; assert_eq!((read("zou", true), read("zhou", true)), ("zou".into(), "zhou".into()), "{unit}"); assert_eq!(read("zou", false), read("zhou", false));
    }
    // Times that make no sense are the same as none, and nothing is learned from them.
    let (p, t) = draw("women", 100.0); let stuck: Vec<f32> = t.iter().map(|&x| if x > 200.0 { x - 150.0 } else { x }).collect(); let mut nan = t.clone(); nan[9] = f32::NAN; let slow = t.iter().map(|x| x * 1e4).collect(); let plain = { s.reset(); s.glide(&p, false); s.end_glide(); let c = top(&s, 12); s.reset(); c };
    for t in [vec![0.0; 41], vec![1.0; 3], (0..41).map(|i| -i as f32).collect(), vec![f32::MAX; 41], stuck, nan, slow] { let before = s.habit.moves; s.reset(); assert!(s.glide_timed(&p, &t, false)); s.end_glide(); assert_eq!(top(&s, 12), plain); s.select(0); let t = std::mem::take(&mut s.traced); assert!(t.1[0] == 1.0 && t.1[5..7] == [0.0; 2]); s.habit.learn(&t); let after = s.habit.moves; assert!((after[6] / after[5] - before[6] / before[5]).abs() < 1e-4); }
}

/// Words from the pack behave like any other: found, committed, learned, and still known after a restart.
#[test] fn pack_words() {
    let (Some(d), dir) = (dict(), std::env::temp_dir().join(format!("typemore-pack-{}", std::process::id()))) else { return }; let _ = std::fs::remove_dir_all(&dir); std::fs::create_dir_all(&dir).unwrap();
    use typemore_core::zhdict::{ZhDict, PACK}; let zd = ZhDict::open(&d.join("zh.bin")).unwrap(); assert!(zd.has_pack());
    // The cheapest three-syllable words only the pack has.
    let mut v: Vec<(f32, u32)> = vec![]; let mut st = vec![(PACK, 0)]; while let Some((n, k)) = st.pop() { if k == 3 { v.extend(zd.node_words(n).map(|w| (zd.cost(w), w))); } else { st.extend(zd.children(n).map(|c| (c, k + 1))); } }
    v.sort_by(|a, b| a.0.total_cmp(&b.0)); assert!(v.len() > 1000);
    let text = |w| { let mut t = String::new(); zd.push_text(w, &mut t); t };
    let mut s = Session::new(&dir); load(&mut s, &d); s.set_lang(Lang::Zh); let mut seen = 0;
    for &(_, w) in v.iter().take(40) {
        let t = text(w); let key = zd.key_of(w); assert_eq!(zd.find(&key, &t), Some(w)); let py: String = key.iter().map(|&k| typemore_core::pinyin::SYL[k as usize]).collect::<Vec<_>>().join("'");
        for c in py.chars() { s.key(c, &[]); } let c = top(&s, 40); if let Some(i) = c.iter().position(|x| *x == t) { seen += 1; s.select(i); assert!(!s.is_composing()); } else { s.reset(); }
    }
    assert!(seen >= 36, "{seen} of 40 offered");
    let t = text(v[0].1); let py: String = zd.key_of(v[0].1).iter().map(|&k| typemore_core::pinyin::SYL[k as usize]).collect::<Vec<_>>().join("'");
    for _ in 0..3 { for c in py.chars() { s.key(c, &[]); } let i = top(&s, 40).iter().position(|x| *x == t).unwrap(); s.select(i); }
    s.save().unwrap(); let mut s = Session::new(&dir); load(&mut s, &d); s.set_lang(Lang::Zh); for c in py.chars() { s.key(c, &[]); } assert_eq!(top(&s, 40)[0], t, "learned words come first after a restart");
}

/// A slip somewhere in a sentence must not cost everything after it.
#[test] fn double_pinyin_forgives() {
    let (mut s, _u) = need!("double"); s.zh.as_mut().unwrap().configure(Scheme::Flypy, 0, true);
    for (what, k) in [("as it should be", "veuiyijuhfihdehjzi"), ("a pair that spells nothing", "veuiyijuhfihdejjxi"), ("one key too many", "veuiyijjuhfihdehjzi"), ("swapped", "veuiiyjuhfihdehjzi")] {
        fresh(&mut s, k); let t = s.text(0).unwrap(); assert!(t.starts_with("这是一句很长的") && t.chars().count() == 9, "{what}: {k} {:?}", top(&s, 5)); assert!((1..8).any(|i| s.text(i).as_deref() == Some("这是")), "{what}: {:?}", top(&s, 10));
    }
    // The part before the slip can be had on its own, and what follows stays.
    fresh(&mut s, "veuiyijuhfihdejjxi"); pick(&mut s, "这是一句很长的"); assert_eq!(s.preedit(), "这是一句很长的jj'xi");
    fresh(&mut s, "jbtmtmqhfhc"); assert_eq!(s.text(0).as_deref(), Some("今天天气很好"), "a missing key");
    // Where the finger was says more than which keys are next to each other.
    s.reset(); for c in "nih".chars() { s.key(c, &[]); } s.key('x', &[(b'c', 0.6)]); assert!(top(&s, 2).contains(&"你好".into()), "{:?}", top(&s, 5));
    // Turned off, nothing is corrected, but keys that spell nothing together are read as two initials, as Rime does.
    s.zh.as_mut().unwrap().configure(Scheme::Flypy, 0, false); fresh(&mut s, "veuiyijuhfihdejjzi"); assert!(s.text(0).unwrap().starts_with("这是一句很长的"), "{:?}", top(&s, 5));
    assert_eq!(s.preedit(), "ve'ui'yi'ju'hf'ih'de'j'j'zi"); fresh(&mut s, "nihcjjxmlm"); assert!(s.count() > 0 && s.preedit().split('\'').filter(|p| p.len() == 1).count() >= 2, "{} {:?}", s.preedit(), top(&s, 5));
}
/// Whatever is typed, there is something to choose, every key stays visible, and deleting is the same as not having typed.
#[test] fn never_stuck() {
    let (mut s, _u) = need!("stuck"); let mut r = 88172645463325252u64; let mut rnd = |n: u64| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) % n };
    for sc in [Scheme::Full, Scheme::Flypy, Scheme::Zrm, Scheme::Mspy, Scheme::Sogou] { for typos in [true, false] { s.zh.as_mut().unwrap().configure(sc, 0, typos);
        for _ in 0..60 {
            let t: String = (0..2 + rnd(22)).map(|_| (b'a' + rnd(26) as u8) as char).collect(); fresh(&mut s, &t); let p = s.preedit(); assert_eq!(p.replace('\'', ""), t, "{sc:?}");
            if t.len() > 3 || !t.bytes().any(|c| matches!(c, b'v' | b'i' | b'u')) { assert!(s.count() > 0, "{sc:?} {t}"); }
            let want = top(&s, 12); let more = rnd(6) as usize + 1; for _ in 0..more { s.key((b'a' + rnd(26) as u8) as char, &[]); } for _ in 0..more { s.backspace(); } assert_eq!(top(&s, 12), want, "{sc:?} {t}");
        } } }
}
/// Choosing the first word leaves the rest as readable as it was.
#[test] fn initials_after_a_choice() { let (mut s, _u) = need!("rest"); fresh(&mut s, "nihaozgr"); pick(&mut s, "你好"); assert!(top(&s, 6).contains(&"中国人".into()), "{:?}", top(&s, 6)); }
/// The syllables that were picked, and what the next one may be.
fn syllables(s: &mut Session) -> (Vec<String>, Vec<String>) {
    s.firsts = true; let mut b = vec![0u16; 16384]; s.write(0, 0, &mut b); let mut p = 2; for _ in 0..2 { p += 1 + b[p] as usize; }
    let n = b[p]; p += 1; let (mut told, mut next) = (vec![], vec![]); for _ in 0..n { let l = b[p + 1] as usize; let t = String::from_utf16_lossy(&b[p + 2..p + 2 + l]); if b[p] == 1 { assert!(next.is_empty()); told.push(t); } else { next.push(t); } p += 2 + l; } (told, next)
}
/// Picks this one of them.
fn tell(s: &mut Session, t: &str) { let (told, next) = syllables(s); let i = next.iter().position(|x| x == t).unwrap_or_else(|| panic!("{t} not offered: {next:?}")); assert!(s.syllable(told.len() + i)); }
#[test] fn reads_the_first_character_as_told() {
    let (mut s, _u) = need!("first"); fresh(&mut s, "fangan"); assert!(syllables(&mut s).1.len() == 3); s.firsts = false; let mut b = vec![0u16; 8192]; s.write(0, 0, &mut b); let p = 3 + b[2] as usize; assert_eq!(b[p + 1 + b[p] as usize], 0);
    // What candidates begin with comes first, and picking one leaves only that.
    let start = syllables(&mut s); assert!(start.0.is_empty()); assert_eq!(start.1.join(" "), "fang fan fa"); let before = top(&s, 12); assert_eq!(before[0], "方案");
    s.syllable(1); assert_eq!(s.text(0).unwrap(), "反感"); assert!(!top(&s, 60).iter().any(|t| t.starts_with('方') || t.starts_with('放'))); assert_eq!(syllables(&mut s).0, ["fan"]);
    s.syllable(0); assert_eq!((top(&s, 12), syllables(&mut s)), (before.clone(), start), "the same one again takes it back");
    // It holds while more is typed, and until one of its keys is deleted.
    s.syllable(1); ty(&mut s, "de"); assert_eq!(s.text(0).unwrap(), "反感的"); for _ in 0..5 { s.backspace(); } assert_eq!((s.preedit().as_str(), syllables(&mut s)), ("fan", (vec!["fan".into()], vec![]))); assert_eq!(s.text(0).unwrap().chars().count(), 1); s.backspace(); assert!(syllables(&mut s).0.is_empty()); ty(&mut s, "ngan"); assert_eq!(top(&s, 12), before);
    // Also when letters are missing, and past a separator.
    fresh(&mut s, "nhao"); tell(&mut s, "na"); assert_eq!(s.text(0).unwrap(), "那好"); fresh(&mut s, "xi'an"); assert_eq!(syllables(&mut s).1, ["xi"]); s.syllable(0); assert_eq!(s.text(0).unwrap(), "西安"); assert_eq!(syllables(&mut s).1[0], "an");
    // The rest gets a list of its own once the beginning is settled.
    fresh(&mut s, "fangan"); s.syllable(2); pick(&mut s, "发"); let (told, next) = syllables(&mut s); assert!(told.is_empty() && !next.contains(&"fa".into()) && !next.is_empty(), "{next:?}"); s.reset(); assert_eq!(syllables(&mut s), (vec![], vec![]));
}
/// One syllable after the other can be picked, up to the last one, and taken back from any of them on.
#[test] fn reads_every_character_as_told() {
    let (mut s, _u) = need!("every"); let told = |s: &mut Session| syllables(s).0.join(" ");
    fresh(&mut s, "wenti"); tell(&mut s, "wen"); let one = (top(&s, 12), syllables(&mut s)); assert_eq!((one.1.0.as_slice(), one.1.1[0].as_str()), (["wen".to_string()].as_slice(), "ti")); assert!(one.1.1.len() > 1, "{one:?}");
    let other = one.1.1[1].clone(); tell(&mut s, &other); assert_eq!(told(&mut s), format!("wen {other}")); assert!(!top(&s, 60).contains(&"问题".into())); s.syllable(1); assert_eq!((top(&s, 12), syllables(&mut s)), one);
    tell(&mut s, "ti"); assert_eq!(syllables(&mut s), (vec!["wen".into(), "ti".into()], vec![])); assert_eq!(s.text(0).unwrap(), "问题"); assert!(!s.syllable(2), "there is no third one");
    // The first one again opens both.
    s.syllable(0); assert_eq!(told(&mut s), "");
    // More keys bring more to pick, and deleting takes back only what they belong to.
    fresh(&mut s, "xianshi"); tell(&mut s, "xi"); assert_eq!(syllables(&mut s).1[0], "an"); tell(&mut s, "an"); assert_eq!(s.text(0).unwrap(), "西安市"); ty(&mut s, "zhongxin"); tell(&mut s, "shi"); assert_eq!(syllables(&mut s).1[0], "zhong"); assert_eq!(told(&mut s), "xi an shi");
    for _ in 0..9 { s.backspace(); } assert_eq!(told(&mut s), "xi an"); for _ in 0..3 { s.backspace(); } assert_eq!(told(&mut s), "xi"); assert_eq!(s.preedit(), "xi'a");
    // Choosing a word for the beginning keeps what was picked behind it, separator or not.
    for t in ["fangan", "fan'gan"] { fresh(&mut s, t); tell(&mut s, "fan"); let g = syllables(&mut s).1; assert_eq!(g[0], "gan", "{t}"); tell(&mut s, "gan"); assert_eq!(s.text(0).unwrap(), "反感"); pick(&mut s, "反"); assert_eq!(syllables(&mut s), (vec!["gan".into()], vec![]), "{t}"); assert_eq!(s.text(0).unwrap().chars().count(), 1); s.syllable(0); assert!(syllables(&mut s).1.contains(&"gan".into())); }
    // A key in front that spells nothing takes no choice away, and what stands behind an English word is not the first character.
    fresh(&mut s, "ihao"); tell(&mut s, "hao"); assert_eq!(s.text(0).unwrap(), "好"); fresh(&mut s, "wetni"); assert_eq!(s.text(0).unwrap(), "wet你"); assert!(!syllables(&mut s).1.contains(&"ni".into()));
    // Double pinyin.
    s.zh.as_mut().unwrap().configure(Scheme::Flypy, 0, true); fresh(&mut s, "wfti"); tell(&mut s, "wen"); assert_eq!(syllables(&mut s).1[0], "ti"); tell(&mut s, "ti"); assert_eq!((told(&mut s).as_str(), s.text(0).unwrap().as_str()), ("wen ti", "问题"));
    // Nine keys: letters take the place of the digits, and what is left has a list of its own.
    s.zh.as_mut().unwrap().configure(Scheme::T9, 0, true); fresh(&mut s, "93684"); tell(&mut s, "wen"); let next = syllables(&mut s).1; assert!(next.contains(&"ti".into()) && next.iter().all(|t| "tuv".contains(&t[..1])), "{next:?}"); tell(&mut s, "ti"); assert_eq!(s.text(0).unwrap(), "问题"); assert!(syllables(&mut s).1.is_empty());
    fresh(&mut s, "94'26"); tell(&mut s, "xi"); tell(&mut s, "an"); assert_eq!((s.zh.as_ref().unwrap().input(), s.text(0).unwrap().as_str()), (b"xi'an'".as_slice(), "西安"));
}
/// Nine keys: a letter may be told apart from the others on its key, anywhere in a syllable. The rest of the syllable still goes with it.
#[test] fn letters_among_the_nine_keys() {
    let (mut s, _u) = need!("nineletters"); s.zh.as_mut().unwrap().configure(Scheme::T9, 0, true);
    for k in ["64426", "n4426", "6i426", "ni426", "64h26", "n4h2o", "nihao"] { fresh(&mut s, k); assert_eq!((s.preedit().as_str(), s.text(0).unwrap().as_str()), ("ni'hao", "你好"), "{k}"); }
    for k in ["z4664", "9h664", "zhon4"] { fresh(&mut s, k); assert_eq!(s.preedit(), "zhong", "{k}"); assert!(!top(&s, 20).iter().any(|t| "胸熊兄".contains(t.as_str())), "{k}"); }
    fresh(&mut s, "c26"); assert!(top(&s, 8).iter().all(|t| !"版包班宝抱半办".contains(t.as_str())), "{:?}", top(&s, 8));
    // The syllables on offer keep to it too, and picking one takes the letter along.
    let list = |s: &mut Session| -> Vec<String> { s.zh.as_ref().unwrap().head_syllables().iter().map(|x| x.0.to_string()).collect() };
    fresh(&mut s, "z466484"); let l = list(&mut s); assert_eq!(l[0], "zhong"); assert!(l.iter().all(|t| t.starts_with('z')), "{l:?}"); s.syllable(0); assert_eq!(s.zh.as_ref().unwrap().input(), b"zhong'84");
    fresh(&mut s, "nihao64"); let l = list(&mut s); assert_eq!(l[0], "ni"); s.syllable(0); assert_eq!(list(&mut s)[0], "hao");
    // Deleting takes back a letter like any other key.
    fresh(&mut s, "64h"); s.backspace(); let a = top(&s, 8); fresh(&mut s, "64"); assert_eq!(a, top(&s, 8));
}
/// All that may be meant is on offer, fuzzy sounds and slips included. What was picked is read like that and no other way, by every candidate, while the rest is as open as before.
#[test] fn doubts_nothing_that_was_told() {
    let (mut s, _u) = need!("nodoubt"); s.zh.as_mut().unwrap().japanese = 0; let all = fuzzy::ZH | fuzzy::CH | fuzzy::SH | fuzzy::NL | fuzzy::FH | fuzzy::RL | fuzzy::ANG | fuzzy::ENG | fuzzy::ING;
    // Which characters may stand at the beginning, going by the dictionary. Words it spells in a way of their own are fine, like those with 笹 as shi.
    let wrong = |s: &Session, told: &[String]| -> Vec<String> { let z = s.zh.as_ref().unwrap(); let d = z.dict(); let ids: Vec<u16> = z.told().iter().map(|x| x.0).collect(); (0..s.count()).map(|i| s.text(i).unwrap()).filter(|t| t.chars().zip(told).any(|(c, r)| ('\u{4e00}'..='\u{9fff}').contains(&c) && { let v = d.readings(c as u16); !v.is_empty() && !v.iter().any(|&x| typemore_core::zh::syllable(x) == r) })).filter(|t| !t.starts_with('笹') && d.find(&ids, t).is_none()).collect() };
    let mut n = 0;
    for (sc, keys) in [(Scheme::Flypy, ["ufme", "sigeui", "lhnmde", "wfti", "jqui"]), (Scheme::Zrm, ["ufme", "sigeui", "lhnmde", "wfti", "jqui"]), (Scheme::Mspy, ["ufme", "sigeui", "lhnmde", "wfti", "jqui"]), (Scheme::Sogou, ["ufme", "sigeui", "lhnmde", "wfti", "jqui"]), (Scheme::Full, ["shenme", "sigeshi", "langnide", "wenti", "jiushi"])] {
        s.zh.as_mut().unwrap().configure(sc, all, true);
        for k in keys { fresh(&mut s, k); let first = syllables(&mut s).1; assert!(first.len() >= 2, "{sc:?} {k}: {first:?}");
            for i in 0..first.len() { s.syllable(i); let (told, next) = syllables(&mut s); assert_eq!(told, [first[i].clone()]); assert!(s.count() > 0 && !next.is_empty(), "{sc:?} {k} {told:?}"); let w = wrong(&s, &told); assert!(w.is_empty(), "{sc:?} {k} {told:?}: {w:?}");
                for j in 0..next.len() { s.syllable(1 + j); let told = syllables(&mut s).0; assert_eq!(told, [first[i].clone(), next[j].clone()]); assert!(s.count() > 0); let w = wrong(&s, &told); assert!(w.is_empty(), "{sc:?} {k} {told:?}: {w:?}"); n += 1; s.syllable(1); assert_eq!(syllables(&mut s), (vec![first[i].clone()], next.clone())); }
                s.syllable(0); assert_eq!(syllables(&mut s), (vec![], first.clone()));
            } }
    }
    assert!(n > 500, "{n}");
}
#[test] fn doubts_double_pinyin_only_as_far_as_told() {
    let (mut s, _u) = need!("firstdouble"); s.zh.as_mut().unwrap().configure(Scheme::Flypy, 0, true);
    // jq is jiu; ju or qu when a finger slipped.
    fresh(&mut s, "jqui"); assert_eq!(syllables(&mut s).1[0], "jiu"); tell(&mut s, "qu"); assert!(top(&s, 20).iter().all(|t| "去取趣区曲屈驱趋渠龋瞿蛆祛".contains(t.chars().next().unwrap())), "{:?}", top(&s, 20)); s.syllable(0); assert_eq!(s.text(0).unwrap(), "就是");
    fresh(&mut s, "nihc"); s.syllable(0); assert_eq!(s.text(0).unwrap(), "你好"); assert!((0..s.count()).all(|i| !s.text(i).unwrap().starts_with('比')));
}

/// An English word chosen while typing Chinese is second the next time and first the time after, until something else is chosen.
#[test] fn english_that_was_chosen() {
    let (mut s, u) = need!("english"); let at = |s: &Session, w: &str| (0..s.count()).find(|&i| s.text(i).as_deref() == Some(w));
    for (k, w) in [("game", "game"), ("china", "China"), ("change", "change"), ("token", "token"), ("app", "app"), ("pr", "PR")] {
        s.clear_learned(); fresh(&mut s, k); let first = at(&s, w).unwrap(); assert!(first > 0, "{w}"); let zh = s.text(0).unwrap();
        pick(&mut s, w); assert_eq!(committed(&mut s), w); fresh(&mut s, k); assert_eq!(at(&s, w), Some(1), "{w}: {:?}", top(&s, 5)); pick(&mut s, w); committed(&mut s); fresh(&mut s, k); assert_eq!(at(&s, w), Some(0), "{w}: {:?}", top(&s, 5));
        // Every candidate is there once, and typing the last letter again changes nothing.
        let v = top(&s, 30); let mut d = v.clone(); d.sort(); d.dedup(); assert_eq!(d.len(), v.len(), "{v:?}"); s.backspace(); ty(&mut s, &k[k.len() - 1..]); assert_eq!(top(&s, 30), v);
        // Not wanted this time: back behind the Chinese.
        pick(&mut s, &zh); s.reset(); committed(&mut s); fresh(&mut s, k); assert!(at(&s, w).unwrap() > 0, "{w}: {:?}", top(&s, 5));
    }
    // It is still known after a restart, is not learned when nothing may be, and goes for good when it is not to be recommended.
    s.clear_learned(); for _ in 0..2 { fresh(&mut s, "game"); pick(&mut s, "game"); } s.save().unwrap(); let mut t = Session::new(&u); load(&mut t, &dict().unwrap()); ty(&mut t, "game"); assert_eq!(t.text(0).unwrap(), "game");
    t.forget(0); fresh(&mut t, "game"); assert_eq!(at(&t, "game"), None); t.clear_learned(); t.set_learning(false); for _ in 0..3 { fresh(&mut t, "game"); pick(&mut t, "game"); } fresh(&mut t, "game"); assert_eq!(at(&t, "game"), Some(3));
    // Pinyin does not suffer from English that looks like it.
    s.clear_learned(); for (k, w) in [("men", "men"), ("dan", "Dan"), ("hen", "hen"), ("game", "game")] { for _ in 0..4 { fresh(&mut s, k); if at(&s, w).is_some() { pick(&mut s, w); committed(&mut s); } } }
    for (k, w) in [("womenkaishi", "我们开始"), ("nanrenhenduo", "男人很多"), ("danshiwobuzhidao", "但是我不知道"), ("women", "我们"), ("henhao", "很好")] { fresh(&mut s, k); assert_eq!(s.text(0).unwrap(), w); }
}
/// The first half of a sentence is right: it stays, and what was typed for the rest can be chosen again.
#[test] fn keeping_the_first_half() {
    let (mut s, _u) = need!("keep"); s.set_predict(false);
    fresh(&mut s, "woyongpythonxiedaima"); assert_eq!(s.text(0).unwrap(), "我用Python写代码"); assert_eq!(s.pieces(0), ["我", "用", "Python", "写", "代", "码"]);
    assert!(!s.keep(0, 0) && !s.keep(0, 6) && !s.keep(0, 9)); assert!(s.keep(0, 3)); assert_eq!(s.text(0).unwrap(), "写代码"); assert_eq!(s.preedit(), "我用Pythonxie'dai'ma"); s.select(0); assert_eq!(committed(&mut s), "我用Python写代码");
    // In the middle of a word, for initials, for nine keys and for double pinyin; and deleting goes back over it.
    fresh(&mut s, "zhonghuarenmingongheguo"); assert_eq!(s.text(0).unwrap(), "中华人民共和国"); assert!(s.keep(0, 3)); assert!(s.preedit().starts_with("中华人min")); s.select(0); assert!(committed(&mut s).starts_with("中华人民"));
    fresh(&mut s, "jintiantianqihenhao"); let n = s.pieces(0).len(); assert_eq!(n, 6); for k in 1..n { fresh(&mut s, "jintiantianqihenhao"); let t: String = s.pieces(0)[..k].concat(); assert!(s.keep(0, k)); assert!(s.preedit().starts_with(&t)); while s.is_composing() { s.backspace(); } assert_eq!(s.preedit(), ""); }
    fresh(&mut s, "nihao"); let i = (0..s.count()).find(|&i| s.text(i).as_deref() == Some("你")).unwrap(); assert!(s.pieces(i).is_empty() && !s.keep(i, 1) && s.pieces(9999).is_empty());
    // Syllables picked by hand behind it still hold, those within it are done with; and what comes next can be picked.
    for t in ["fangan", "fan'gan"] { fresh(&mut s, t); tell(&mut s, "fan"); tell(&mut s, "gan"); assert!(s.keep(0, 1), "{t}"); assert_eq!(syllables(&mut s), (vec!["gan".into()], vec![]), "{t}"); assert!(s.preedit().starts_with('反')); s.select(0); assert!(committed(&mut s).starts_with('反')); }
    fresh(&mut s, "wentida"); tell(&mut s, "wen"); assert!(s.keep(0, 1)); let (told, next) = syllables(&mut s); assert!(told.is_empty()); assert_eq!(next[0], "ti");
    let han = |t: &str| t.chars().count();
    for (scheme, k) in [(Scheme::T9, "5468426842644326"), (Scheme::Flypy, "jbtmtmqihfhc")] { s.zh.as_mut().unwrap().configure(scheme, 0, true); fresh(&mut s, k); let p = s.pieces(0); assert_eq!(han(&s.text(0).unwrap()), p.len(), "{p:?}"); assert!(s.keep(0, 2)); assert!(s.preedit().starts_with(&p[..2].concat())); s.select(0); assert!(committed(&mut s).starts_with(&p[..2].concat())); }
    s.set_lang(Lang::En); ty(&mut s, "hello"); assert!(s.pieces(0).is_empty() && !s.keep(0, 1));
}
fn pieces(s: &Session) -> Vec<String> { s.zh.as_ref().unwrap().line().into_iter().map(|p| p.text).collect() }
fn place(s: &Session) -> Option<(usize, bool)> { let z = s.zh.as_ref().unwrap(); z.place(&z.line()) }
/// A syllable that was pointed at is typed anew, and what stands around it stays.
#[test] fn typing_in_the_middle() {
    let (mut s, _u) = need!("middle");
    fresh(&mut s, "jintianwamshangchifan"); let v = pieces(&s); let i = v.iter().position(|t| t.starts_with("wa")).unwrap(); assert_eq!(&v[..2], ["jin", "tian"]);
    let before = top(&s, 9); s.point(i); assert_eq!(top(&s, 9), before, "pointing alone changes nothing"); assert_eq!(place(&s), Some((i + 1, true)));
    s.point(i); assert_eq!(place(&s), None, "again and it is as it was");
    fresh(&mut s, "jintianwenshangchifan"); s.point(2); ty(&mut s, "w"); assert_eq!(pieces(&s), ["jin", "tian", "w", "shang", "chi", "fan"]); assert_eq!(place(&s), Some((3, false)));
    ty(&mut s, "an"); assert_eq!(s.preedit(), "jin'tian'wan'shang'chi'fan"); assert_eq!(s.text(0).unwrap(), "今天晚上吃饭");
    // Letters go one at a time, then those in front; what comes behind it stays.
    for want in ["jin'tian'wa'shang'chi'fan", "jin'tian'w'shang'chi'fan", "jin'tian'shang'chi'fan", "jin'tia'shang'chi'fan"] { s.backspace(); assert_eq!(s.preedit(), want); }
    ty(&mut s, "nwan"); s.point(99); assert_eq!(place(&s), None); ty(&mut s, "le"); assert_eq!(s.preedit(), "jin'tia'n'wan'shang'chi'fan'le");
    fresh(&mut s, "nihao"); s.point(0); for _ in 0..2 { s.backspace(); } assert_eq!(s.preedit(), "hao"); /* Nothing is left in front of it. */ s.backspace(); assert_eq!(s.preedit(), "ha"); while s.backspace() {} assert!(!s.is_composing());
    fresh(&mut s, "nihao"); s.point(1); ty(&mut s, "men"); assert_eq!((s.text(0).unwrap(), place(&s)), ("你们".into(), None));
    fresh(&mut s, "nihao"); s.point(0); ty(&mut s, "women'dou"); assert_eq!(s.preedit(), "wo'men'dou'hao"); s.select(0); assert_eq!(committed(&mut s), "我们都好");
}
/// What was chosen already is open again from the word that was pointed at.
#[test] fn pointing_at_what_was_chosen() {
    let (mut s, _u) = need!("chosen"); fresh(&mut s, "womenjintianwanshang"); pick(&mut s, "我们"); pick(&mut s, "今天"); assert_eq!(pieces(&s), ["我", "们", "今", "天", "wan", "shang"]);
    s.point(3); assert_eq!(pieces(&s), ["我", "们", "jin", "tian", "wan", "shang"]); assert_eq!(place(&s), Some((4, true))); ty(&mut s, "nian"); assert_eq!(s.text(0).unwrap(), "今年晚上"); s.select(0); assert_eq!(committed(&mut s), "我们今年晚上");
    fresh(&mut s, "womenjintian"); pick(&mut s, "我们"); s.point(0); ty(&mut s, "ni"); assert_eq!(pieces(&s), ["ni", "men", "jin", "tian"]);
}
#[test] fn typing_in_the_middle_of_other_schemes() {
    let (mut s, _u) = need!("middle2");
    s.configure(Scheme::Flypy, Scheme::Flypy, 0, true); fresh(&mut s, "jbtmwfuh"); assert_eq!(pieces(&s), ["jb", "tm", "wf", "uh"]); s.point(2); ty(&mut s, "wj"); assert_eq!(s.text(0).unwrap(), "今天晚上");
    s.configure(Scheme::T9, Scheme::T9, 0, true); fresh(&mut s, "54684269367426"); let v = pieces(&s); assert_eq!(v[..2], ["jin", "tian"], "{v:?}"); s.point(2); ty(&mut s, "926"); assert!(["今天晚上", "今天早上"].contains(&s.text(0).unwrap().as_str()), "{:?}", top(&s, 5));
    s.configure(Scheme::Zhuyin, Scheme::Zhuyin, 0, true); fresh(&mut s, "ㄐㄧㄣㄊㄧㄢㄨㄣˇㄕㄤˋ"); let v = pieces(&s); assert_eq!(v.len(), 4, "{v:?}"); s.point(2); ty(&mut s, "ㄨㄢˇ"); assert_eq!(s.text(0).unwrap(), "今天晚上"); s.point(2); ty(&mut s, "ˋ"); assert_eq!(s.text(0).unwrap(), "今天晚上");
}
#[test] fn a_stroke_in_the_middle() {
    let (mut s, _u) = need!("middle3"); let k = typemore_core::glide::qwerty(); let path = |w: &str| w.bytes().map(|c| k[(c - b'a') as usize]).collect::<Vec<_>>();
    fresh(&mut s, "womenmingtianqu"); s.point(2); for n in 1..=3 { s.glide(&path("jin")[..n], false); } s.end_glide(); assert_eq!(s.text(0).unwrap(), "我们今天去"); assert_eq!(place(&s), Some((3, false)));
    s.glide(&path("nian"), false); s.end_glide(); assert_eq!(s.preedit(), "wo'men'jin'nian'tian'qu"); for _ in 0..4 { s.backspace(); } assert_eq!(s.preedit(), "wo'men'jin'tian'qu");
}
/// Keeping half of a candidate and pointing at a syllable go together, whichever comes first.
#[test] fn keeping_and_pointing() {
    let (mut s, _u) = need!("keep_point"); s.set_predict(false); let k = "jintianwanshangchifan";
    fresh(&mut s, k); assert_eq!(s.text(0).unwrap(), "今天晚上吃饭"); assert!(s.keep(0, 4)); assert_eq!(pieces(&s), ["今", "天", "晚", "上", "chi", "fan"]);
    s.point(1); assert_eq!(pieces(&s), ["jin", "tian", "wan", "shang", "chi", "fan"]); assert_eq!(place(&s), Some((2, true))); ty(&mut s, "nian"); s.select(0); assert_eq!(committed(&mut s), "今年晚上吃饭");
    // What is kept ends the typing in the middle, as choosing does: keys go behind it all.
    fresh(&mut s, k); s.point(2); assert!(s.keep(0, 2)); assert_eq!(place(&s), None); ty(&mut s, "le"); assert_eq!(s.preedit(), "今天wan'shang'chi'fan'le");
    fresh(&mut s, "jintianwenshangchifan"); s.point(2); ty(&mut s, "wan"); assert!(s.keep(0, 3)); assert_eq!((s.preedit(), place(&s)), ("今天晚shang'chi'fan".into(), None));
    while s.is_composing() { s.backspace(); } assert_eq!(s.preedit(), "");
}
/// Half of what was slid is kept: strokes within it are known to be right, one it ends in the middle of is not, and the others go on.
#[test] fn keeping_strokes() {
    let (mut s, _u) = need!("keep_strokes"); s.set_predict(false); let k = typemore_core::glide::qwerty(); let path = |w: &str| w.bytes().map(|b| k[(b - b'a') as usize]).collect::<Vec<_>>();
    for (n, left, seen) in [(2, "我们ming'tian", 13), (3, "我们明tian", 5)] {
        s.reset(); for w in ["women", "mingtian"] { assert!(s.glide(&path(w), false)); s.end_glide(); } assert_eq!(s.text(0).unwrap(), "我们明天");
        assert!(s.keep(0, n)); assert_eq!(s.preedit(), left); assert!(s.traced.0.is_empty(), "nothing is written yet"); s.select(0); assert_eq!(committed(&mut s), "我们明天"); assert_eq!(std::mem::take(&mut s.traced).0.len(), seen);
    }
    s.reset(); for w in ["women", "mingtian"] { s.glide(&path(w), false); s.end_glide(); } assert!(s.keep(0, 2)); assert!(s.glide(&path("beijing"), false)); s.end_glide(); assert_eq!(s.preedit(), "我们ming'tian'bei'jing"); s.backspace(); s.backspace(); assert_eq!(s.preedit(), "我们ming'tian"); s.backspace(); assert_eq!(s.preedit(), "我们ming");
}
/// A word with fewer characters than syllables, as lists that people make have them, is one piece, and counts as one when the first half is kept.
#[test] fn keeping_words_shorter_than_their_reading() {
    let (mut s, _u) = need!("keep_short"); s.set_predict(false); let id = |t: &str| typemore_core::pinyin::id(t).unwrap(); let none = typemore_core::user::NONE;
    for _ in 0..30 { s.zh.as_mut().unwrap().user.observe(none, &[id("qian"), id("wa")], "瓩", none, 1.0); s.zh.as_mut().unwrap().user.observe(none, &[id("ying"), id("li"), id("mi")], "吋寸", none, 1.0); }
    s.set_learning(false);
    for (keys, want, parts) in [("qianwajintianwanshang", "瓩今天晚上", vec!["瓩", "今", "天", "晚", "上"]), ("jintianqianwawanshang", "今天瓩晚上", vec!["今", "天", "瓩", "晚", "上"]), ("jintianyinglimiwanshang", "今天吋寸晚上", vec!["今", "天", "吋寸", "晚", "上"])] {
        for n in 1..parts.len() { fresh(&mut s, keys); assert_eq!(s.text(0).unwrap(), want); assert_eq!(s.pieces(0), parts); assert!(s.keep(0, n)); let kept = parts[..n].concat(); assert!(s.preedit().starts_with(&kept), "{}", s.preedit()); s.select(0); assert!(committed(&mut s).starts_with(&kept)); }
    }
}
/// English that was chosen before does not come first any more once it is never to be suggested again, wherever that was said.
#[test] fn english_that_is_blocked() {
    let (mut s, _u) = need!("blocked"); let at = |s: &Session, w: &str| (0..s.count()).find(|&i| s.text(i).as_deref() == Some(w));
    let chosen = |s: &mut Session| { s.clear_learned(); for _ in 0..2 { fresh(s, "game"); pick(s, "game"); committed(s); } fresh(s, "game"); assert_eq!(at(s, "game"), Some(0)); };
    chosen(&mut s); s.zh.as_mut().unwrap().user.forget("game"); fresh(&mut s, "game"); assert_eq!(at(&s, "game"), None, "{:?}", top(&s, 5)); s.zh.as_mut().unwrap().user.unblock("game"); fresh(&mut s, "game"); assert_eq!(at(&s, "game"), Some(0));
    chosen(&mut s); s.en.as_mut().unwrap().user.forget("game"); fresh(&mut s, "game"); assert!(at(&s, "game") != Some(0) && at(&s, "game") != Some(1), "{:?}", top(&s, 5));
}
/// What follows a number is counted for itself: a sentence hardly ever begins with 岁. The finger may well have been nearer to the next key.
#[test] fn after_a_number() {
    let (mut s, _u) = need!("number"); s.mix_english = false;
    for (before, typed, want) in [("我12", "sui", "岁"), ("第3", "ci", "次"), ("买了 2", "ge", "个"), ("8", "yuefen", "月份"), ("跑了5", "gonglile", "公里了"), ("我１２", "suile", "岁了")] {
        s.reset(); s.set_context(Some(before)); for c in typed.chars() { s.key(c, &if c == 's' { vec![('d' as u8, 3.7), ('a' as u8, 3.7)] } else { vec![] }); } assert_eq!(s.text(0).unwrap(), want, "{before} {:?}", top(&s, 5));
        // Nothing is suggested after a number that was not asked for.
        s.reset(); s.set_context(Some(before)); assert_eq!(s.count(), 0);
    }
}
/// Strokes that may be several words, one after the other and with letters in between: the columns of one reading are taken back for those of the next.
#[test] fn strokes_and_letters_by_turns() {
    use typemore_core::glide::qwerty; let (mut s, _u) = need!("turns"); let k = qwerty(); let words = ["jintian", "women", "chifan", "mingtian", "shanghai", "qu", "jian", "zenme", "haode"];
    let path = |w: &str| { let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).collect(); let mut p = vec![]; for x in c.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * t, x[0].1 + (x[1].1 - x[0].1) * t)); } } p.push(*c.last().unwrap()); p };
    for a in words { for b in words { for typed in [0b0000, 0b0001, 0b0010, 0b0101] { s.reset(); for (i, w) in [a, b, "women", a, b].into_iter().enumerate() { if typed >> i & 1 == 1 { ty(&mut s, w); } else if s.unfinished().len() < 70 { s.glide(&path(w), false); s.end_glide(); } assert!(s.count() > 0, "{a} {b} {typed:b}"); } } } }
}
/// The commonest beginnings have hundreds of words below them, and the likeliest of those come up whatever letter they go on with.
#[test] fn the_likeliest_completions() {
    let (mut s, _u) = need!("complete");
    for (k, w) in [("zenme", "怎么样"), ("shenme", "什么时候"), ("yige", "一个月"), ("yizhi", "一直在"), ("buyao", "不要再"), ("ruhe", "如何评价"), ("gongzuo", "工作人员"), ("zhongguo", "中国大陆"), ("shenti", "身体健康")] { fresh(&mut s, k); assert!(top(&s, 16).iter().any(|t| t == w), "{k}: {:?}", top(&s, 16)); }
}
/// A sentence that goes on and on: nothing of it is lost, in letters or in characters.
#[test] fn no_end_of_a_sentence() {
    let (mut s, _u) = need!("long"); let one = "jintiantianqihenhaowomenyiqiquchifanba"; let han = "今天天气很好我们一起去吃饭吧"; let all = one.repeat(5);
    ty(&mut s, &all); s.select(0); assert_eq!(committed(&mut s), han.repeat(5)); assert!(!s.is_composing());
    // Whoever wanted the letters gets them all.
    fresh(&mut s, &all); assert_eq!(s.unfinished(), all); s.commit_raw(); assert_eq!(committed(&mut s), all);
    // What was settled is open again when it is pointed at.
    fresh(&mut s, &all); s.point(0); ty(&mut s, "ming"); s.select(0); assert!(!s.is_composing()); assert!(committed(&mut s).starts_with("明天天气很好"));
    // Strokes as well.
    use typemore_core::glide::qwerty; let path = |w: &str| { let k = qwerty(); let c: Vec<(f32, f32)> = w.bytes().map(|b| k[(b - b'a') as usize]).collect(); let mut p = vec![]; for x in c.windows(2) { for t in 0..10 { let t = t as f32 / 10.0; p.push((x[0].0 + (x[1].0 - x[0].0) * t, x[0].1 + (x[1].1 - x[0].1) * t)); } } p.push(*c.last().unwrap()); p };
    s.reset(); for _ in 0..6 { for w in ["mingtian", "women", "shanghai"] { assert!(s.glide(&path(w), false)); s.end_glide(); } } while s.is_composing() { s.select(0); } assert_eq!(committed(&mut s), "明天我们上海".repeat(6));
}
/// One choice is enough for somebody who has written thousands of words, and it does not reach further than the word.
#[test] fn one_choice_after_a_lot() {
    let (mut s, _u) = need!("lot"); for i in 0..1200 { fresh(&mut s, ["womenyiqiquchifan", "jintiantianqihenhao", "shijianbuzaole", "tashishenmeshihoulaide"][i % 4]); s.select(0); committed(&mut s); }
    fresh(&mut s, "gongji"); let (was, other) = (s.text(0).unwrap(), "公鸡"); assert_ne!(was, other); pick(&mut s, other); committed(&mut s); fresh(&mut s, "gongji"); assert_eq!(s.text(0).unwrap(), other);
    // And one is enough to go back.
    pick(&mut s, &was); committed(&mut s); fresh(&mut s, "gongji"); assert_eq!(s.text(0).unwrap(), was);
    // Not for a longer word that was only begun.
    fresh(&mut s, "zenme"); let was = s.text(0).unwrap(); pick(&mut s, "怎么样"); committed(&mut s); fresh(&mut s, "zenme"); assert_eq!(s.text(0).unwrap(), was);
}
/// 结果 has the better score, but 春天结婚 is good however it is cut into words. What is shown of the letters and what is chosen go with it.
#[test] fn the_sentence_that_goes_first() {
    let (mut s, _u) = need!("lead"); s.configure(Scheme::T9, Scheme::T9, 0, true); let keys = "826363278266464642624868426543486"; let want = "他们打算明年春天结婚";
    fresh(&mut s, keys); assert_eq!(s.text(0).unwrap(), want); let v = pieces(&s); assert_eq!((v.len(), &*v[8], &*v[9]), (10, "jie", "hun"), "{v:?}"); let all = top(&s, 6);
    ty(&mut s, "2"); s.backspace(); assert_eq!((top(&s, 6), pieces(&s)), (all, v)); assert!(s.select(0)); assert_eq!(committed(&mut s), want);
}
/// Words with more or fewer characters than syllables are weighed within a sentence like any other word the user has taught us.
#[test] fn odd_words_in_sentences() {
    let Some(dir) = dict() else { eprintln!("TYPEMORE_DICT not set, skipped"); return }; let d = std::sync::Arc::new(typemore_core::zhdict::ZhDict::open(&dir.join("zh.bin")).unwrap());
    let mut u = typemore_core::user::User::default(); u.lift([("ji xiang si", "𠮷祥寺"), ("ye lu", "ヨルシカ")].map(|(k, t)| (k.split(' ').map(|y| typemore_core::pinyin::id(y).unwrap()).collect(), t.to_string(), u32::MAX, 20.0)).to_vec());
    let mut z = typemore_core::zh::Zh::new(d, u); z.learn = false; z.configure(Scheme::T9, 0, true);
    for (keys, want) in [("tazhuzaijixiangsifujin", "他住在𠮷祥寺附近"), ("tazhuzaiyelufujin", "他住在ヨルシカ附近")] {
        z.committed_other(); for c in keys.bytes() { z.push(b"22233344455566677778889999"[(c - b'a') as usize], &[]); }
        assert_eq!(z.text(0).as_deref(), Some(want));
    }
}
