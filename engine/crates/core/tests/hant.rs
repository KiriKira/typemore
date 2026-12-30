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
/// Something Japanese with a Chinese name is found by that name in traditional characters as well, however the file has it.
#[test] fn imported_names() {
    let (d, u) = need!("names"); let p = ["zh", "moe", "ja", "en", "hant", "jp"].map(|n| d.join(format!("{n}.bin"))); let k = Known::at(p.each_ref().map(|p| p.as_path())); assert_eq!(import(&u.0, &k, "# Typemore Japanese 1\nサカナクション\t鱼韵团\t\nよるしかぜ\t風鈴魂\t\n".as_bytes(), "a.txt").unwrap().jp, 2);
    let mut s = load(&u.0, &d); for (t, ja, hant, zh) in [("yuyuntuan", "サカナクション", "魚韻團", "鱼韵团"), ("fenglinghun", "よるしかぜ", "風鈴魂", "风铃魂")] { let v = ty(&mut s, Lang::Hant, t); assert_eq!(v[..2], [ja, hant], "{v:?}"); assert!(!v.contains(&zh.into())); let v = ty(&mut s, Lang::Zh, t); assert_eq!(v[..2], [ja, zh], "{v:?}"); assert!(!v.contains(&hant.into())); }
    let z = k.hant.as_ref().unwrap(); let f = z.unfolded(); for (a, b) in [("鱼韵", Some("魚韻")), ("东京", Some("東京")), ("名取", Some("名取")), ("理发", None), ("米津玄师", Some("米津玄師")), ("国王", Some("國王"))] { assert_eq!(f(a).as_deref(), b, "{a}"); } assert_eq!(k.zh.as_ref().unwrap().unfolded()("鱼韵").unwrap(), "鱼韵");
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
/// Everything on offer after typing `t`.
fn all(s: &mut Session, l: Lang, t: &str) -> Vec<String> { ty(s, l, t); (0..s.count()).filter_map(|i| s.text(i)).collect() }
/// Where the simplified forms start: they are the last ones, whatever else there is.
fn tail(v: &[String], simplified: impl Fn(&str) -> bool) -> usize { let n = v.iter().rev().take_while(|x| simplified(x)).count(); assert!(!v[..v.len() - n].iter().any(|x| simplified(x)), "{v:?}"); v.len() - n }
/// Simplified ways of writing that the sources of the dictionary had come after everything else, and are not put together from its characters.
#[test] fn simplified_comes_last() {
    let (d, u) = need!("never"); let mut s = load(&u.0, &d); let list = include_str!("../../../../data/curated/hant_simplified.tsv"); let dict = s.chinese_of(Lang::Hant).unwrap().dict().clone();
    let pairs: Vec<(&str, &str)> = list.lines().filter(|l| !l.starts_with(['#', '~'])).filter_map(|l| { let mut f = l.split('\t'); Some((f.next()?, f.next().filter(|x| !x.is_ascii())?)) }).collect(); assert!(pairs.len() > 300);
    let (chars, words): (Vec<_>, Vec<_>) = pairs.into_iter().partition(|p| p.0.chars().count() == 1); let chars: String = chars.iter().map(|p| p.0).filter(|c| !list.lines().any(|l| l == *c)).collect();
    let double = typemore_core::pinyin::Pinyin::new(Scheme::Flypy, 0);
    let mut missing = vec![];
    for (n, scheme) in [Scheme::Full, Scheme::T9, Scheme::Flypy].into_iter().enumerate() {
        for z in s.chinese() { z.configure(scheme, 0, true); z.japanese = 2; }
        for (wrong, right) in &words {
            let Some(w) = dict.word_for(&right.encode_utf16().collect::<Vec<_>>()) else { panic!("{right} is not in the dictionary") }; let key = dict.key_of(w);
            let t: String = key.iter().map(|&k| { let y = typemore_core::pinyin::SYL[k as usize]; match n { 0 => y.to_string(), 1 => y.bytes().map(|c| b"22233344455566677778889999"[(c - b'a') as usize] as char).collect(), _ => double.double_keys(y).unwrap().iter().map(|&b| b as char).collect() } }).collect();
            let v = all(&mut s, Lang::Hant, &t); let from = tail(&v, |x| words.iter().any(|w| w.0 == x) || x.chars().any(|c| chars.contains(c))); if n == 0 { assert!(at(&v, right) < from, "{t}: {v:?}"); if !v[from..].iter().any(|x| x == wrong) { missing.push(*wrong); } }
        }
    }
    // Those whose sources read them in another way.
    assert!(missing.len() < 5, "{missing:?}");
    for z in s.chinese() { z.configure(Scheme::Full, 0, true); }
    for (t, w) in [("miaobiao", "秒錶"), ("yumimian", "玉米麵"), ("shuang", "雙"), ("cong", "從"), ("ting", "聽"), ("cunzhuang", "村莊"), ("zhizao", "製造"), ("tezheng", "特徵"), ("huzi", "鬍子"), ("yushi", "於是")] { let v = ty(&mut s, Lang::Hant, t); assert!(at(&v, w) < 3, "{t}: {v:?}"); }
    // Written like that in Taiwan as well.
    for (t, w) in [("nanzhuang", "南庄"), ("tianhou", "天后"), ("gongli", "公里"), ("zhidu", "制度")] { let v = ty(&mut s, Lang::Hant, t); assert!(v.contains(&w.into()), "{t}: {v:?}"); }
    // Neither in a sentence nor in what comes next, and choosing one does not bring it forward.
    let simple = |x: &str| words.iter().any(|w| w.0 == x) || x.chars().any(|c| chars.contains(c)); let v = all(&mut s, Lang::Hant, "womenzhizao"); assert!(v[0] == "我們製造" && !v.iter().any(|x| x.contains("制造")), "{v:?}");
    for (t, w) in [("cong", "从"), ("zhizao", "制造"), ("shuang", "双")] { for _ in 0..5 { let v = all(&mut s, Lang::Hant, t); let i = at(&v, w); assert!(i + 1 == v.len() && i > 20, "{t}: {i} of {v:?}"); s.select(i); assert_eq!(shown(&mut s).1, w); assert!((0..s.count()).filter_map(|i| s.text(i)).all(|x| !simple(&x))); s.reset(); } }
    // Written both ways there: the usual one first, also in a sentence. Or other words altogether.
    for l in list.lines().filter_map(|l| l.strip_prefix('~')) { let mut f = l.split('\t'); let (second, first) = (f.next().unwrap(), f.next().unwrap()); let find = |t: &str| dict.word_for(&t.encode_utf16().collect::<Vec<_>>()).unwrap_or_else(|| panic!("{t}")); let (a, b) = (find(first), find(second));
        assert!(dict.cost(a) < dict.cost(b) && dict.lm_of(a).0 == dict.lm_of(b).0); let t: String = dict.key_of(b).iter().map(|&k| typemore_core::pinyin::SYL[k as usize]).collect(); let v = all(&mut s, Lang::Hant, &t); assert!(at(&v, first) < at(&v, second), "{t}: {v:?}"); }
    for (t, w) in [("shoubiao", "手錶"), ("woxiangmaishoubiao", "我想買手錶"), ("zhongbiao", "鐘錶"), ("mabiao", "碼表")] { let v = ty(&mut s, Lang::Hant, t); assert!(at(&v, w) < 2, "{t}: {v:?}"); }
    for (t, w) in [("zizhi", "自制"), ("zizhi", "自製"), ("houzuo", "后座"), ("zhengren", "征人"), ("xiaojie", "小杰")] { assert!(all(&mut s, Lang::Hant, t).contains(&w.into()), "{t}"); }
    assert_eq!(ty(&mut s, Lang::Zh, "miaobiao")[0], "秒表"); assert_eq!(ty(&mut s, Lang::Zh, "zhizao")[0], "制造");
}
/// Japanese that shares its characters with simplified Chinese would pass for it. What is written otherwise stays, and so does romaji.
#[test] fn japanese_that_looks_simplified() {
    let (d, u) = need!("looks"); let mut s = load(&u.0, &d);
    for (t, zh, ja) in [("taidongdaxue", "臺東大學", "台東大学"), ("banqiaoqu", "板橋區", "板橋区"), ("hengbin", "橫濱", "横浜"), ("zaodaotiandaxue", "早稻田大學", "早稲田大学"), ("sushi", "素食", "寿司"), ("caiyin", "", "会員")] {
        let v = all(&mut s, Lang::Hant, t); assert!(!v.contains(&ja.into()), "{t}: {v:?}"); if !zh.is_empty() { assert_eq!(v[0], zh, "{t}: {v:?}"); }
    }
    assert!(at(&ty(&mut s, Lang::Zh, "hengbin"), "横浜") < 2); assert!(at(&ty(&mut s, Lang::Hant, "segu"), "渋谷") < 2); assert!(at(&ty(&mut s, Lang::Hant, "yokohama"), "横浜") < 2);
}
/// Nor does it come from what was imported, or learned before.
#[test] fn nothing_simplified_from_outside() {
    let (d, u) = need!("outside"); let k = Known::open(&d); import(&u.0, &k, "制造\tzhi zao\t5\n以后\tyi hou\t5\n双语\tshuang yu\t5\n".as_bytes(), "a.txt").unwrap();
    { let mut s = load(&u.0, &d); let z = s.chinese_of(Lang::Hant).unwrap().dict().clone(); let writes = z.writes(); for t in ["制造", "以后", "双语", "从", "秒表", "玉米面"] { assert!(!writes(t), "{t}"); } for t in ["製造", "以後", "皇后", "制度", "公里", "南庄", "后羿", "台灣", "系統", "恒生"] { assert!(writes(t), "{t}"); }
        for (t, w) in [("zhizao", "制造"), ("yihou", "以后"), ("shuangyu", "双语")] { let v = all(&mut s, Lang::Hant, t); assert!(v.iter().position(|x| x == w).is_none_or(|i| i + 1 == v.len()), "{t}: {v:?}"); assert!(at(&all(&mut s, Lang::Zh, t), w) < 3, "{t}"); } }
    // Shortcuts, those in Japanese left alone.
    import(&u.0, &k, "# Gboard Dictionary version:1\n# Gboard Dictionary format:shortcut\tword\tlanguage_tag\nxqdz\t东京都台东区\tzh-CN\nxqdy\t臺北市信義區\tzh-TW\nxqdj\t東京都台東区のとこ\tzh-CN\n".as_bytes(), "dictionary.txt").unwrap();
    let mut s = load(&u.0, &d); for (t, w, hant) in [("xqdz", "东京都台东区", false), ("xqdy", "臺北市信義區", true), ("xqdj", "東京都台東区のとこ", true)] { assert_eq!(all(&mut s, Lang::Hant, t).contains(&w.into()), hant, "{t}"); assert!(all(&mut s, Lang::Zh, t).contains(&w.into()), "{t}"); }
    // 秒表 was put together from its characters once, and 霧灘琪露 is a word of somebody's own.
    let id = |t: &str| t.split(' ').map(|y| typemore_core::pinyin::id(y).unwrap()).collect::<Vec<_>>(); let z = s.chinese().find(|z| z.dict().is_hant()).unwrap(); z.user.merge([("miao biao", "秒表"), ("wu tan qi lu", "霧灘琪露")].map(|(k, t)| (id(k), t.to_string(), typemore_core::user::NONE, 9.0)).into()); s.save().unwrap(); drop(s);
    let mut s = load(&u.0, &d); let v = all(&mut s, Lang::Hant, "miaobiao"); assert_eq!(at(&v, "秒表") + 1, v.len()); assert_eq!(ty(&mut s, Lang::Hant, "wutanqilu")[0], "霧灘琪露");
}
