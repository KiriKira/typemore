//! Traditional Chinese next to the simplified one. Needs the dictionaries: TYPEMORE_DICT=dir cargo test --release
use typemore_core::{bin::Container, book::{self, import, Known}, pinyin::Scheme, session::{Lang, Session}};
use std::path::{Path, PathBuf};

fn load(dir: &Path, d: &Path) -> Session {
    let mut s = Session::new(dir); s.add_pack(Container::open(&d.join("moe.bin")).unwrap()); s.add_japan(Container::open(&d.join("jp.bin")).unwrap()).unwrap();
    for (l, f) in [(Lang::Hant, "hant.bin"), (Lang::Zh, "zh.bin"), (Lang::En, "en.bin"), (Lang::Ja, "ja.bin")] { s.load(l, Container::open(&d.join(f)).unwrap()).unwrap(); } s
}
struct Dir(PathBuf); impl Drop for Dir { fn drop(&mut self) { let _ = std::fs::remove_dir_all(&self.0); } }
fn dir(name: &str) -> Option<(PathBuf, Dir)> { let d = PathBuf::from(std::env::var_os("TYPEMORE_DICT")?); let u = std::env::temp_dir().join(format!("typemore-hant-{}-{name}", std::process::id())); let _ = std::fs::remove_dir_all(&u); std::fs::create_dir_all(&u).unwrap(); Some((d, Dir(u))) }
macro_rules! need { ($n:expr) => { match dir($n) { Some(x) => x, None => { eprintln!("TYPEMORE_DICT not set, skipped"); return } } } }
fn top(s: &Session) -> Vec<String> { (0..12).filter_map(|i| s.text(i)).collect() }
fn ty(s: &mut Session, l: Lang, t: &str) -> Vec<String> { if s.lang() != l { s.set_lang(l); } s.reset(); for c in t.chars() { assert!(s.key(c, &[]), "{c}"); } top(s) }
fn at(v: &[String], w: &str) -> usize { v.iter().position(|x| x == w).unwrap_or_else(|| panic!("{w} not in {v:?}")) }
fn pick(s: &mut Session, w: &str) { let i = at(&top(s), w); s.select(i); s.reset(); }

#[test] fn words_of_taiwan() {
    let (d, u) = need!("words"); let mut s = load(&u.0, &d);
    for (t, w) in [("ruanti", "軟體"), ("jichengche", "計程車"), ("wanglu", "網路"), ("huashu", "滑鼠"), ("jieyun", "捷運"), ("women", "我們"), ("shenme", "什麼"), ("taiwan", "台灣"), ("lese", "垃圾"), ("laji", "垃圾"), ("toufa", "頭髮"), ("huanghou", "皇后"), ("miantiao", "麵條"), ("ganzao", "乾燥"), ("ganbu", "幹部"), ("lvyou", "旅遊"), ("nver", "女兒"),
        ("womenmingtianyiqiquchifan", "我們明天一起去吃飯"), ("jintiantianqihenhao", "今天天氣很好"), ("xiexieninbangwo", "謝謝您幫我"), ("zhegeruantizenmeyong", "這個軟體怎麼用"), ("nizainali", "你在哪裡")] {
        let v = ty(&mut s, Lang::Hant, t); assert_eq!(v[0], w, "{t}: {v:?}");
    }
    for t in ["women", "ruanjian", "zhegedongxi", "guojia", "xuexi", "dianhua", "wo", "guo", "xue", "che"] { let v = ty(&mut s, Lang::Hant, t); assert!(!v.iter().any(|w| w.chars().any(|c| "们软这东国学习电话车个".contains(c))), "{t}: {v:?}"); }
    assert_eq!(ty(&mut s, Lang::Zh, "women")[0], "我们"); assert_eq!(ty(&mut s, Lang::Zh, "ruanjian")[0], "软件");
}
/// All that is set for one goes for the other, and so do English, emoji, dates and the Japanese names.
#[test] fn the_rest_is_shared() {
    let (d, u) = need!("rest"); let mut s = load(&u.0, &d); s.set_now(1_800_000_000); for z in s.chinese() { z.emoji = true; }
    assert!(ty(&mut s, Lang::Hant, "github").contains(&"GitHub".into())); let v = ty(&mut s, Lang::Hant, "jichengche"); assert!(v.iter().any(|t| t.contains('🚕')), "{v:?}");
    let v = ty(&mut s, Lang::Hant, "xianzai"); assert!(v.iter().any(|t| t.contains('點')) && !v.iter().any(|t| t.contains('点')), "{v:?}");
    for (t, ja, zh) in [("tangjihede", "ドンキ", "唐吉訶德"), ("segu", "渋谷", "澀谷"), ("youyiku", "ユニクロ", "優衣庫"), ("luosen", "ローソン", "羅森")] { let v = ty(&mut s, Lang::Hant, t); assert!(at(&v, ja) < at(&v, zh), "{t}: {v:?}"); }
    assert!(at(&ty(&mut s, Lang::Hant, "chiba"), "千葉") < 2);
    // 東京 is 東京 in Japan as well and must not be there twice.
    let v = ty(&mut s, Lang::Hant, "dongjing"); assert_eq!(v.iter().filter(|t| *t == "東京").count(), 1, "{v:?}");
    for z in s.chinese() { z.configure(Scheme::Flypy, 0, true); } assert_eq!(ty(&mut s, Lang::Hant, "womf")[0], "我們"); assert_eq!(ty(&mut s, Lang::Zh, "womf")[0], "我们");
    for z in s.chinese() { z.configure(Scheme::T9, 0, true); } assert_eq!(ty(&mut s, Lang::Hant, "96636")[0], "我們");
}
#[test] fn each_learns_for_itself() {
    let (d, u) = need!("learn"); let mut s = load(&u.0, &d); let zh = ty(&mut s, Lang::Zh, "shijian"); assert_eq!(ty(&mut s, Lang::Hant, "shijian")[0], "時間");
    for _ in 0..3 { ty(&mut s, Lang::Hant, "shijian"); pick(&mut s, "事件"); } assert_eq!(ty(&mut s, Lang::Zh, "shijian"), zh); s.save().unwrap(); drop(s);
    let mut s = load(&u.0, &d); assert_eq!(ty(&mut s, Lang::Hant, "shijian")[0], "事件"); assert_eq!(ty(&mut s, Lang::Zh, "shijian"), zh);
    let (out, n) = book::export(&u.0, "", book::Format::Rime).unwrap(); assert!(n == 1 && String::from_utf8(out).unwrap().contains("事件"));
    s.clear_learned(); assert_eq!(ty(&mut s, Lang::Hant, "shijian")[0], "時間"); drop(s); assert_eq!(ty(&mut load(&u.0, &d), Lang::Hant, "shijian")[0], "時間");
}
/// Lists are often in simplified characters: those words are not offered among the traditional ones.
#[test] fn imported_words() {
    let (d, u) = need!("books"); let k = Known::open(&d); import(&u.0, &k, "荷兰梅鹿\the lan mei lu\t5\n荷蘭梅鹿\the lan mei lu\t5\n霧灘琪露\twu tan qi lu\t5\n".as_bytes(), "a.txt").unwrap();
    import(&u.0, &k, "# Rime user dictionary\n#@/db_name\tx\nshi jian \t事件\tc=80 d=9 t=99\nshi jian \t实践\tc=90 d=9 t=99\n".as_bytes(), "x").unwrap();
    let mut s = load(&u.0, &d); let v = ty(&mut s, Lang::Hant, "helanmeilu"); assert!(v.contains(&"荷蘭梅鹿".into()) && !v.contains(&"荷兰梅鹿".into()), "{v:?}"); assert_eq!(ty(&mut s, Lang::Hant, "wutanqilu")[0], "霧灘琪露");
    let v = ty(&mut s, Lang::Hant, "shijian"); assert!(v[0] == "事件" && !v.contains(&"实践".into()), "{v:?}"); assert!(at(&ty(&mut s, Lang::Zh, "shijian"), "实践") < 2); assert!(ty(&mut s, Lang::Zh, "helanmeilu").contains(&"荷兰梅鹿".into()));
}
/// English that was chosen is remembered, each Chinese for itself, and candidates can be kept in part.
#[test] fn english_and_halves() {
    let (d, u) = need!("halves"); let mut s = load(&u.0, &d); let first = at(&ty(&mut s, Lang::Hant, "change"), "change"); assert!(first > 1, "{:?}", top(&s)); pick(&mut s, "change"); assert_eq!(at(&ty(&mut s, Lang::Hant, "change"), "change"), 1); pick(&mut s, "change"); assert_eq!(ty(&mut s, Lang::Hant, "change")[0], "change");
    assert!(at(&ty(&mut s, Lang::Zh, "change"), "change") > 1); s.save().unwrap(); drop(s); let mut s = load(&u.0, &d); assert_eq!(ty(&mut s, Lang::Hant, "change")[0], "change");
    let v = ty(&mut s, Lang::Hant, "womenmingtianyiqiquchifan"); assert_eq!(s.pieces(0).concat(), v[0]); assert!(s.keep(0, 4)); assert!(s.preedit().starts_with("我們明天yi")); assert!(!s.text(0).unwrap().contains('们'));
}

/// The syllables on offer, and what was committed.
fn shown(s: &mut Session) -> (Vec<String>, String) { let mut b = vec![0u16; 8192]; s.firsts = true; s.write(0, 0, &mut b); let mut at = 2; let mut text = |b: &[u16]| { let n = b[at] as usize; at += n + 1; String::from_utf16_lossy(&b[at - n..at]) }; let commit = text(&b); let _ = text(&b); let n = b[at]; at += 1; let side = (0..n).map(|_| { let l = b[at + 1] as usize; at += l + 2; String::from_utf16_lossy(&b[at - l..at]) }).collect(); (side, commit) }
/// Zhuyin is only another way to spell the same syllables.
#[test] fn in_zhuyin() {
    let (d, u) = need!("zhuyin"); let mut s = load(&u.0, &d); s.configure(Scheme::Full, Scheme::Zhuyin, 0, true); for z in s.chinese() { z.japanese = 2; }
    for (t, w) in [("ㄖㄨㄢㄊㄧ", "軟體"), ("ㄐㄧㄔㄥㄔㄜ", "計程車"), ("ㄨㄤˇㄌㄨˋ", "網路"), ("ㄕㄣˊㄇㄜ˙", "什麼"), ("ㄊㄞㄨㄢ", "台灣"), ("ㄌㄜㄙㄜ", "垃圾"), ("ㄋㄩˇㄦˊ", "女兒"), ("ㄌㄩㄧㄡ", "旅遊"), ("ㄒㄩㄝㄒㄧ", "學習"), ("ㄕˋ", "是"), ("ㄉㄜ", "的"), ("ㄉ", "的"), 
        ("ㄨㄛˇㄇㄣ˙ㄇㄧㄥˊㄊㄧㄢㄧˋㄑㄧˇㄑㄩˋㄔㄈㄢˋ", "我們明天一起去吃飯"), ("ㄐㄧㄣㄊㄧㄢㄊㄧㄢㄑㄧㄏㄣㄏㄠ", "今天天氣很好"), ("ㄓㄜㄍㄜㄖㄨㄢㄊㄧㄗㄣㄇㄜㄩㄥ", "這個軟體怎麼用")] {
        let v = ty(&mut s, Lang::Hant, t); assert_eq!(v[0], w, "{t}: {v:?}");
    }
    assert!(ty(&mut s, Lang::Hant, "ㄋㄏ").contains(&"你好".into()));
    // The simplified one goes on in pinyin, and neither knows the keys of the other.
    assert_eq!(ty(&mut s, Lang::Zh, "women")[0], "我们"); assert!(!s.key('ㄅ', &[])); s.set_lang(Lang::Hant); assert!(!s.key('a', &[]) && !s.key('2', &[]) && !s.key('ˉ', &[]));
}
/// A tone ends a syllable and stays in sight, but does not choose between characters.
#[test] fn tones() {
    let (d, u) = need!("tones"); let mut s = load(&u.0, &d); s.configure(Scheme::Full, Scheme::Zhuyin, 0, true);
    assert_eq!(ty(&mut s, Lang::Hant, "ㄇㄚˇ"), ty(&mut s, Lang::Hant, "ㄇㄚˋ")); assert_eq!(ty(&mut s, Lang::Hant, "ㄒㄧㄢ")[0].chars().count(), 1);
    let v = ty(&mut s, Lang::Hant, "ㄒㄧˊㄢˋ"); assert_eq!(v[0].chars().count(), 2, "{v:?}");
    ty(&mut s, Lang::Hant, "ㄋㄧˇㄏㄠˇ"); assert_eq!(s.preedit(), "ㄋㄧˇㄏㄠˇ"); ty(&mut s, Lang::Hant, "ㄋㄧㄏㄠˇ"); assert_eq!(s.preedit(), "ㄋㄧ ㄏㄠˇ");
    // On its own it does nothing, a second one replaces the first, and it can be deleted.
    s.reset(); assert!(s.key('ˇ', &[]) && !s.is_composing()); ty(&mut s, Lang::Hant, "ㄋㄧˋˇ"); assert_eq!(s.preedit(), "ㄋㄧˇ"); s.backspace(); assert_eq!(s.preedit(), "ㄋㄧ");
    // The tone goes with the character that is chosen, and comes back with it.
    ty(&mut s, Lang::Hant, "ㄋㄧˇㄏㄠˇ"); let i = at(&top(&s), "你"); s.select(i); assert_eq!(s.preedit(), "你ㄏㄠˇ"); for _ in "ㄏㄠˇ".chars() { s.backspace(); } assert_eq!(s.preedit(), "ㄋㄧˇ");
    ty(&mut s, Lang::Hant, "ㄅㄧㄤˋ"); s.commit_raw(); assert_eq!(shown(&mut s).1, "ㄅㄧㄤˋ");
}
/// A candidate can be kept in part, and the tones stay with their characters.
#[test] fn halves_in_zhuyin() {
    let (d, u) = need!("parts"); let mut s = load(&u.0, &d); s.configure(Scheme::Full, Scheme::Zhuyin, 0, true);
    for (t, rest) in [("ㄨㄛˇㄇㄣ˙ㄇㄧㄥˊㄊㄧㄢㄧˋㄑㄧˇㄑㄩˋㄔㄈㄢˋ", "ㄊㄧㄢ ㄧˋㄑㄧˇㄑㄩˋㄔ ㄈㄢˋ"), ("ㄨㄛㄇㄣㄇㄧㄥㄊㄧㄢㄧㄑㄧㄑㄩㄔㄈㄢ", "ㄊㄧㄢ ㄧ ㄑㄧ ㄑㄩ ㄔ ㄈㄢ")] {
        for n in 1..9 { let v = ty(&mut s, Lang::Hant, t); assert_eq!(v[0], "我們明天一起去吃飯"); let p = s.pieces(0); assert_eq!(p.len(), 9); assert!(s.keep(0, n)); assert!(s.preedit().starts_with(&p[..n].concat()), "{}", s.preedit()); if n == 3 { assert_eq!(s.preedit(), format!("我們明{rest}")); }
            while !s.preedit().starts_with('ㄨ') { assert!(s.backspace()); } let left = s.preedit(); let typed: String = t.chars().filter(|c| *c != ' ').collect(); assert!(typed.starts_with(&left.replace(' ', "")), "{left}"); }
    }
    ty(&mut s, Lang::Hant, "ㄋㄧˇㄏㄠˇ"); assert_eq!(s.pieces(0), ["你", "好"]); assert!(s.keep(0, 1)); assert_eq!(s.preedit(), "你ㄏㄠˇ"); s.select(0); assert!(shown(&mut s).1.starts_with('你'));
}
/// What a character may be read as is offered in zhuyin too, also when only its beginning was typed.
#[test] fn syllables_in_zhuyin() {
    let (d, u) = need!("spelled"); let mut s = load(&u.0, &d); s.configure(Scheme::Full, Scheme::Zhuyin, 0, true); ty(&mut s, Lang::Hant, "ㄋㄏㄠˇ"); let v = shown(&mut s).0; let i = at(&v, "ㄋㄧ"); assert!(v.iter().all(|x| x.starts_with('ㄋ')), "{v:?}");
    s.syllable(i); assert_eq!(top(&s)[0], "你好"); let v = shown(&mut s).0; assert!(v[0] == "ㄋㄧ" && v.contains(&"ㄏㄠ".into()), "{v:?}");
}
/// A finger that landed next to the key.
#[test] fn slips_in_zhuyin() {
    let (d, u) = need!("near"); let mut s = load(&u.0, &d); s.configure(Scheme::Full, Scheme::Zhuyin, 0, true); s.set_lang(Lang::Hant); let b = |c| typemore_core::zhuyin::byte(c).unwrap();
    for (c, near) in [('ㄖ', None), ('ㄨ', None), ('ㄢ', None), ('ㄊ', None), ('ㄛ', Some('ㄧ'))] { s.key(c, &near.map(|n| (b(n), 1.0)).into_iter().collect::<Vec<_>>()); } assert_eq!(top(&s)[0], "軟體", "{:?}", top(&s)); s.key('ˇ', &[]); assert_eq!(top(&s)[0], "軟體", "{:?}", top(&s));
}
