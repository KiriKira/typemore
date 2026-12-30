//! Japanese while typing Chinese. Needs the dictionaries: TYPEMORE_DICT=dir cargo test --release
use typemore_core::{bin::Container, pinyin::Scheme, session::{Lang, Session}};
use std::path::{Path, PathBuf};

fn load(dir: &Path, d: &Path) -> Session {
    let mut s = Session::new(dir); s.add_pack(Container::open(&d.join("moe.bin")).unwrap()); s.add_japan(Container::open(&d.join("jp.bin")).unwrap()).unwrap();
    for (l, f) in [(Lang::Zh, "zh.bin"), (Lang::En, "en.bin"), (Lang::Ja, "ja.bin")] { s.load(l, Container::open(&d.join(f)).unwrap()).unwrap(); } s
}
fn open(name: &str) -> Option<(Session, PathBuf)> { let d = PathBuf::from(std::env::var_os("TYPEMORE_DICT")?); let u = std::env::temp_dir().join(format!("typemore-jp-{}-{name}", std::process::id())); let _ = std::fs::remove_dir_all(&u); std::fs::create_dir_all(&u).unwrap(); Some((load(&u, &d), u)) }
macro_rules! need { ($n:expr) => { match open($n) { Some(x) => x, None => { eprintln!("TYPEMORE_DICT not set, skipped"); return } } } }
fn ty(s: &mut Session, t: &str) -> Vec<String> { s.committed_other(); more(s, t) }
fn more(s: &mut Session, t: &str) -> Vec<String> { for c in t.chars() { assert!(s.key(c, &[]), "{c}"); } top(s) }
fn top(s: &Session) -> Vec<String> { (0..12).filter_map(|i| s.text(i)).collect() }
fn at(v: &[String], w: &str) -> usize { v.iter().position(|x| x == w).unwrap_or_else(|| panic!("{w} not in {v:?}")) }
fn pick(s: &mut Session, t: &str) -> String { let i = at(&top(s), t); s.select(i); let mut b = vec![0u16; 8192]; s.write(0, 0, &mut b); String::from_utf16_lossy(&b[3..3 + b[2] as usize]) }

#[test] fn chinese_names_lead_to_the_japanese_ones() {
    let (mut s, _) = need!("names");
    for (t, ja, zh) in [("tangjihede", "ドンキ", "唐吉诃德"), ("tangjihede", "ドン・キホーテ", "唐吉诃德"), ("qianye", "千葉", "千叶"), ("youyiku", "ユニクロ", "优衣库"), ("luosen", "ローソン", "罗森"), ("xinyuanjieyi", "新垣結衣", "新垣结衣"), ("qianyezhan", "千葉駅", "千叶站"), ("qiuyeyuan", "秋葉原", "秋叶原"), ("tjhd", "ドンキ", "唐吉诃德")] {
        let v = ty(&mut s, t); assert!(at(&v, ja) < at(&v, zh), "{t}: {v:?}"); assert!(at(&v, ja) < 3, "{t}: {v:?}");
    }
    // Words that mean something else as well keep their place.
    let v = ty(&mut s, "quanjia"); assert_eq!(v[..2], ["全家", "ファミマ"]);
}
#[test] fn ordinary_words_stay_chinese() {
    let (mut s, _) = need!("plain"); let kana = |t: &String| t.chars().any(|c| ('ぁ'..='ヺ').contains(&c));
    for t in ["keai", "bianlidian", "dagong", "nihao", "womenmingtianjian", "jintiantianqihenhao", "chukou", "ganshou"] { let v = ty(&mut s, t); assert!(!v[..4].iter().any(|t| kana(t) || t.contains('愛')), "{t}: {v:?}"); }
}
#[test] fn romaji() {
    let (mut s, _) = need!("romaji");
    for (t, w) in [("chiba", "千葉"), ("donki", "ドンキ"), ("donkihote", "ドン・キホーテ"), ("shibuya", "渋谷"), ("sibuya", "渋谷"), ("tokyo", "東京"), ("toukyou", "東京"), ("shinjuku", "新宿"), ("kawaii", "可愛い"), ("sugoi", "すごい"), ("tabetai", "食べたい"), ("arigatou", "ありがとう"), ("wakarimasen", "わかりません"), ("kimochiwarui", "気持ち悪い"), ("watashihagakusei", "私は学生"), ("ohayo", "おはよう")] { assert_eq!(ty(&mut s, t)[0], w, "{t}"); }
    assert!(at(&ty(&mut s, "donk"), "ドンキ") < 3); assert_eq!(ty(&mut s, "github")[0], "GitHub");
    // English is meant more often than が目 and の手, and Chinese than 中古.
    let v = ty(&mut s, "game"); assert!(at(&v, "game") < at(&v, "が目"), "{v:?}"); assert_eq!(ty(&mut s, "note")[0], "note"); assert_eq!(ty(&mut s, "chukou")[0], "出口"); assert_eq!(ty(&mut s, "tiba")[0], "提拔");
}
#[test] fn in_sentences() {
    let (mut s, _) = need!("inside");
    // The Chinese stays first in a sentence until the Japanese has been chosen for that word.
    let v = ty(&mut s, "qutangjihedemaidongxi"); assert!(["去唐吉诃德买东西", "去堂吉诃德买东西"].contains(&v[0].as_str()) && v[1] == "去ドンキ买东西", "{v:?}");
    ty(&mut s, "tangjihede"); assert_eq!(pick(&mut s, "ドンキ"), "ドンキ"); assert_eq!(ty(&mut s, "qutangjihedemaidongxi")[0], "去ドンキ买东西");
    assert_eq!(ty(&mut s, "wozaishibuya")[0], "我在渋谷"); assert_eq!(ty(&mut s, "donkimaidongxi")[0], "ドンキ买东西"); let v = ty(&mut s, "shibuyazhan"); assert_eq!(v[..2], ["渋谷駅", "渋谷站"]);
    s.zh.as_mut().unwrap().japanese = 2; assert_eq!(ty(&mut s, "jintianquqiuyeyuan")[0], "今天去秋葉原");
    s.zh.as_mut().unwrap().japanese = 0; for t in ["tangjihede", "donki", "kawaii", "chiba"] { let v = ty(&mut s, t); assert!(!v.iter().any(|t| t.chars().any(|c| ('ぁ'..='ヺ').contains(&c)) || t == "千葉"), "{t}: {v:?}"); }
}
#[test] fn goes_with_what_is_chosen() {
    let (mut s, u) = need!("taste");
    // The Chinese although the Japanese stood in front: then it is wanted, also after a restart.
    ty(&mut s, "qianye"); assert_eq!(pick(&mut s, "千叶"), "千叶"); let v = ty(&mut s, "qianye"); assert!(at(&v, "千叶") < at(&v, "千葉"), "{v:?}");
    ty(&mut s, "tangjihede"); pick(&mut s, "ドン・キホーテ"); assert_eq!(ty(&mut s, "tangjihede")[0], "ドン・キホーテ");
    s.save().unwrap(); let mut t = load(&u, &PathBuf::from(std::env::var_os("TYPEMORE_DICT").unwrap())); let v = ty(&mut t, "qianye"); assert!(at(&v, "千叶") < at(&v, "千葉"), "{v:?}"); assert_eq!(ty(&mut t, "tangjihede")[0], "ドン・キホーテ");
    ty(&mut t, "qianye"); pick(&mut t, "千葉"); assert_eq!(ty(&mut t, "qianye")[0], "千葉"); t.clear_learned(); assert_eq!(ty(&mut t, "tangjihede")[0], "ドンキ");
    // Nothing is learned where nothing may be.
    t.set_learning(false); ty(&mut t, "tangjihede"); pick(&mut t, "ドン・キホーテ"); assert_eq!(ty(&mut t, "tangjihede")[0], "ドンキ");
}
#[test] fn in_front_only_to_begin_with() {
    let (mut s, _) = need!("first"); let (zh, ja) = ("东京塔", "東京タワー"); let first = |s: &mut Session, t: &str, w: &str| { let v = ty(s, t); assert_eq!(v[0], w, "{t}: {v:?}"); };
    first(&mut s, "dongjingta", ja); pick(&mut s, zh); first(&mut s, "dongjingta", zh); assert_eq!(top(&s)[1], ja); pick(&mut s, ja); first(&mut s, "dongjingta", ja);
    // However often the Japanese was taken, twice the Chinese is enough.
    for _ in 0..5 { ty(&mut s, "dongjingta"); pick(&mut s, ja); } for _ in 0..2 { first(&mut s, "dongjingta", ja); pick(&mut s, zh); } first(&mut s, "dongjingta", zh);
    // In a sentence it is the same, and what was not wanted can still be had.
    s.zh.as_mut().unwrap().japanese = 2; let v = ty(&mut s, "qudongjingta"); assert_eq!(v[..2], ["去东京塔", "去東京タワー"]); pick(&mut s, "去東京タワー"); first(&mut s, "qudongjingta", "去東京タワー"); pick(&mut s, "去东京塔"); first(&mut s, "qudongjingta", "去东京塔");
    // ドンキ is there once, for 堂吉诃德 and 唐吉诃德 alike.
    first(&mut s, "tangjihede", "ドンキ"); pick(&mut s, "唐吉诃德"); first(&mut s, "tangjihede", "唐吉诃德");
}
#[test] fn pieces_and_deletions() {
    let (mut s, _) = need!("pieces");
    // Piece by piece, and back again.
    ty(&mut s, "tangjihedexianzai"); assert_eq!(pick(&mut s, "ドンキ"), ""); assert_eq!(s.preedit(), "ドンキxian'zai"); assert_eq!(pick(&mut s, "现在"), "ドンキ现在");
    ty(&mut s, "tangjihedexianzai"); pick(&mut s, "ドンキ"); for _ in 0..7 { s.backspace(); } assert!(s.preedit().starts_with("tang"), "{}", s.preedit());
    // After 千葉, what follows it is Japanese too.
    ty(&mut s, "qianye"); pick(&mut s, "千葉"); let v = more(&mut s, "xian"); assert!(at(&v, "県") < at(&v, "县"), "{v:?}");
    // Deleted for good; the Chinese is still there.
    let v = ty(&mut s, "youyiku"); s.forget(at(&v, "ユニクロ")); let v = top(&s); assert!(!v.contains(&"ユニクロ".into()) && v.contains(&"优衣库".into()), "{v:?}"); assert!(!ty(&mut s, "youyiku").contains(&"ユニクロ".into()));
    for t in ["shibuya", "wozaishibuyachifan", "tabetai", "donkimaidongxi"] { for cut in 1..t.len() { ty(&mut s, t); for _ in cut..t.len() { s.backspace(); } let a = top(&s); assert_eq!(a, ty(&mut s, &t[..cut]), "{t} @ {cut}"); } }
}
#[test] fn other_keyboards() {
    let (mut s, _) = need!("schemes"); let z = s.zh.as_mut().unwrap(); z.configure(Scheme::T9, 0, true);
    let v = ty(&mut s, "8264544333"); assert!(at(&v, "唐吉诃德") > at(&v, "ドンキ"), "{v:?}");
    s.zh.as_mut().unwrap().configure(Scheme::Flypy, 0, true); let v = ty(&mut s, "qmye"); assert!(at(&v, "千葉") < at(&v, "千叶"), "{v:?}"); assert!(ty(&mut s, "shinjuku").contains(&"新宿".into()));
    for t in ["nihc", "womf", "jbtm", "xmzd", "tama", "nara"] { let v = ty(&mut s, t); assert!(v[0].chars().all(|c| ('\u{4e00}'..'\u{a000}').contains(&c)), "{t}: {v:?}"); }
}
/// Words from a file lead to the Japanese like those that come with the app: by a Chinese name in every scheme, by Latin letters, in sentences.
#[test] fn imported() {
    use typemore_core::book::{self, export, import, shelf, Format, Kind, Known};
    let (mut s, u) = need!("imported"); let d = PathBuf::from(std::env::var_os("TYPEMORE_DICT").unwrap()); let k = Known::open(&d);
    assert!(!ty(&mut s, "yexinghun").contains(&"よるしかぜ".into())); assert!(!ty(&mut s, "sakanagumo").iter().any(|t| t.contains("雲") && t.contains("魚")));
    let file = "# Typemore Japanese 1\n# title: J-POP 测试\n# 说明\nよるしかぜ\t夜行魂|~晚上好|-普通|a不行\t\nなとりん|ナトリン\t名取凛(ming qu lin)\tnatorin\nOddRei:\t\t\n魚雲\t鱼韵云\tsakanagumo|~wo men\n出口屋\t\tchuko|!nihao\n10-FEETX\t\t\n";
    let r = import(&u, &k, file.as_bytes(), "x.txt").unwrap(); assert_eq!((r.format.as_str(), r.title.as_str(), r.jp, r.zh + r.ja + r.raw + r.learned, r.bad), ("日文写法词库", "J-POP 测试", 5, 0, 1), "{r:?}"); assert_eq!(shelf(&u)[0].jp, 5); s.books_changed();
    let v = ty(&mut s, "yexinghun"); assert_eq!(v[..2], ["よるしかぜ", "夜行魂"], "{v:?}"); let v = ty(&mut s, "wanshanghao"); assert_eq!(v[..2], ["晚上好", "よるしかぜ"], "{v:?}");
    assert_eq!(ty(&mut s, "yorushikaze")[0], "よるしかぜ"); assert_eq!(ty(&mut s, "natorin")[0], "なとりん"); assert_eq!(ty(&mut s, "oddrei")[0], "OddRei:"); assert_eq!(ty(&mut s, "wozaitingnatorin")[0], "我在听なとりん");
    assert_eq!(ty(&mut s, "chukou")[0], "出口"); let v = ty(&mut s, "nihao"); assert!(v[0] == "你好" && at(&v, "出口屋") < 3, "{v:?}"); assert!(at(&ty(&mut s, "sakanag"), "魚雲") < 4);
    // In a sentence too, as soon as it was chosen.
    let v = ty(&mut s, "xianzaitingyexinghun"); assert!(v[1].contains("よるしかぜ"), "{v:?}"); ty(&mut s, "yexinghun"); pick(&mut s, "よるしかぜ"); assert_eq!(ty(&mut s, "xianzaitingyexinghun")[0], "现在听よるしかぜ");
    // A name that looks like two common words, of which others that sound the same are likelier.
    let id2 = import(&u, &k, "# Typemore Japanese 1\nあたらよ\t可惜夜\t\nmilet\t米蕾\t\n".as_bytes(), "y").unwrap().id; s.books_changed(); for (t, ja, zh) in [("kexiye", "あたらよ", "可惜夜"), ("milei", "milet", "米蕾"), ("yingban", "櫻坂46", "樱坂")] { let v = ty(&mut s, t); let _ = (at(&v, ja), at(&v, zh)); }
    ty(&mut s, "kexiye"); assert_eq!(pick(&mut s, "あたらよ"), "あたらよ"); assert_eq!(ty(&mut s, "kexiye")[0], "あたらよ"); std::fs::remove_file(book::books(&u).join(format!("{id2}.book"))).unwrap(); s.books_changed();
    // Longer than what is looked for within sentences; and long Chinese names are found on nine keys.
    let id3 = import(&u, &k, "# Typemore Japanese 1\nFirst Love is Never Returned|ふぁすとらぶ\t\tfirstloveis\n石川紅奈\t石川红奈\t\n".as_bytes(), "y").unwrap().id; s.books_changed(); assert_eq!(ty(&mut s, "firstloveisneverreturned")[0], "First Love is Never Returned");
    s.zh.as_mut().unwrap().configure(Scheme::T9, 0, true); let v = ty(&mut s, "744248264664624"); assert!(at(&v, "石川紅奈") < 6, "{v:?}"); s.zh.as_mut().unwrap().configure(Scheme::Full, 0, true); std::fs::remove_file(book::books(&u).join(format!("{id3}.book"))).unwrap(); s.books_changed();
    // The app's own are still there, and what is known already is counted as such.
    assert_eq!(ty(&mut s, "tangjihede")[0], "ドンキ"); assert_eq!(import(&u, &k, "# Typemore Japanese 1\nドンキ\t唐吉诃德\tdonki\nドンキ\t唐吉诃德(tang ji he de)|新的说法\t\n".as_bytes(), "y").unwrap().known, 1);
    let z = s.zh.as_mut().unwrap(); z.configure(Scheme::T9, 0, true); let v = ty(&mut s, "939464486"); assert!(at(&v, "よるしかぜ") < at(&v, "夜行魂"), "{v:?}"); s.zh.as_mut().unwrap().configure(Scheme::Flypy, 0, true); assert!(ty(&mut s, "yexkhy").contains(&"よるしかぜ".into())); s.zh.as_mut().unwrap().configure(Scheme::Full, 0, true);
    // Out and in again, as a list of its own and among everything.
    let id = r.id; let was = book::open(&book::books(&u).join(format!("{id}.book"))).unwrap(); assert!(was.iter().all(|e| e.kind == Kind::Jp));
    for f in [Format::Japan, Format::Own] { let (b, n) = export(&u, &id, f).unwrap(); assert_eq!(n, 5); let r = import(&u, &k, &b, "z").unwrap(); assert_eq!((r.jp, r.learned, r.bad), (5, 0, 0)); assert_eq!(book::open(&book::books(&u).join(format!("{}.book", r.id))).unwrap(), was, "{f:?}"); }
    assert_eq!(export(&u, &id, Format::Rime).unwrap().1, 0); assert!(String::from_utf8(export(&u, &id, Format::Plain).unwrap().0).unwrap().contains("なとりん\nナトリン\n"));
    // Also after a restart, and gone with the file.
    s.save().unwrap(); let mut t = load(&u, &d); assert_eq!(ty(&mut t, "natorin")[0], "なとりん"); assert_eq!(ty(&mut t, "yexinghun")[0], "よるしかぜ");
    for r in shelf(&u) { std::fs::remove_file(book::books(&u).join(format!("{}.book", r.id))).unwrap(); } t.books_changed(); assert!(!ty(&mut t, "natorin").contains(&"なとりん".into())); assert_eq!(ty(&mut t, "tangjihede")[0], "ドンキ");
}
