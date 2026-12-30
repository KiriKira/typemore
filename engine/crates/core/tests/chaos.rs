//! Random operations in random order. A panic here would take the keyboard down with it.
use typemore_core::{bin::Container, pinyin::Scheme, session::{Lang, Session}};
use std::path::Path;
const ZHUYIN: [char; 24] = ['ㄅ', 'ㄉ', 'ㄋ', 'ㄍ', 'ㄏ', 'ㄐ', 'ㄒ', 'ㄓ', 'ㄕ', 'ㄙ', 'ㄧ', 'ㄧ', 'ㄨ', 'ㄨ', 'ㄩ', 'ㄚ', 'ㄜ', 'ㄢ', 'ㄤ', 'ㄦ', 'ˊ', 'ˇ', 'ˋ', '˙'];
#[test]
fn never_panics() {
    let Ok(dict) = std::env::var("TYPEMORE_DICT") else { return }; let rounds: usize = std::env::var("ROUNDS").ok().and_then(|r| r.parse().ok()).unwrap_or(30_000);
    std::thread::scope(|sc| for seed in 1..=3u64 { let dict = &dict; sc.spawn(move || {
        let dir = std::env::temp_dir().join(format!("typemore-chaos-{}-{seed}", std::process::id())); std::fs::create_dir_all(&dir).unwrap();
        let mut s = Session::new(&dir); if let Ok(p) = Container::open(&Path::new(&dict).join("moe.bin")) { s.add_pack(p); } if let Ok(p) = Container::open(&Path::new(&dict).join("jp.bin")) { s.add_japan(p).unwrap(); } for (l, f) in [(Lang::Zh, "zh.bin"), (Lang::En, "en.bin"), (Lang::Ja, "ja.bin"), (Lang::Hant, "hant.bin")] { s.load(l, Container::open(&Path::new(dict).join(f)).unwrap()).unwrap(); }
        let mut r = seed.wrapping_mul(0x9E3779B97F4A7C15); let mut rnd = move |n: usize| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) as usize % n }; let mut buf = vec![0u16; 65536]; s.firsts = true;
        for _ in 0..rounds {
            if rnd(12) == 0 { s.point(rnd(12)); }
            match rnd(133) {
                0 => { s.set_lang([Lang::Zh, Lang::En, Lang::Ja, Lang::Hant][rnd(4)]); if rnd(3) == 0 { s.zh.as_mut().unwrap().configure(Scheme::from_u8(rnd(7) as u8), if rnd(2) == 0 { 0 } else { 0x1ff }, rnd(4) > 0); } }
                104..=129 if s.zh.as_ref().unwrap().scheme() == Scheme::Zhuyin => { let near: Vec<(u8, f32)> = (0..rnd(5)).map(|_| (0x80 + rnd(37) as u8, 0.25 + rnd(100) as f32 / 10.0)).collect(); s.key(ZHUYIN[rnd(ZHUYIN.len())], &near); }
                100..=103 => { let n = rnd(24) + 1; s.syllable(rnd(n)); }
                130..=132 => { let n = rnd(24) + 1; let i = rnd(n); let v = s.pieces(i); if !v.is_empty() { assert_eq!(Some(v.concat()), s.text(i)); } let n = rnd(v.len() + 2); assert_eq!(s.keep(i, n), n > 0 && n < v.len()); }
                1..=9 => { s.backspace(); } 10..=17 => { s.select(rnd(20)); } 18 => { s.commit_raw(); } 19 => { s.reset(); } 20 => { s.committed_other(); } 29 | 30 => { s.erased(rnd(6)); } 21 => { s.forget(rnd(8)); } 22 => { s.modify(); } 23 => { s.save().unwrap(); s.release(); }
                28 => { let t = ["行李", "东海道新干", "的", "abc ", "，", "𠮷野", ""][rnd(7)]; s.set_context(if rnd(8) == 0 { None } else { Some(t) }); }
                24..=26 => { let c = ['\'', ';', '2', '9', 'あ', 'ー', 'é', '한', '😀', '\0'][rnd(10)]; s.key(c, &[]); }
                27 => { let n = rnd(40); let path: Vec<(f32, f32)> = (0..n).map(|_| (rnd(1300) as f32 / 100.0 - 1.5, rnd(500) as f32 / 100.0 - 1.0)).collect(); let ms: Vec<f32> = (0..n).map(|i| (i * rnd(90)) as f32).collect(); s.glide_timed(&path, &ms, rnd(2) == 0); if rnd(2) == 0 { s.end_glide(); } }
                _ => { let near: Vec<(u8, f32)> = (0..rnd(5)).map(|_| (b'a' + rnd(26) as u8, 0.25 + rnd(100) as f32 / 10.0)).collect(); s.key((b'a' + rnd(26) as u8) as char, &near); }
            }
            s.write(rnd(4) * rnd(30), 1 + rnd(60), &mut buf);
        }
        let _ = std::fs::remove_dir_all(dir);
    }); });
}
#[test]
fn stroke_after_nonsense() {
    let Ok(dict) = std::env::var("TYPEMORE_DICT") else { return }; let dir = std::env::temp_dir().join(format!("typemore-nonsense-{}", std::process::id())); std::fs::create_dir_all(&dir).unwrap();
    let mut s = Session::new(&dir); s.load(Lang::Zh, Container::open(&Path::new(&dict).join("zh.bin")).unwrap()).unwrap(); let k = typemore_core::glide::qwerty(); let path: Vec<(f32, f32)> = "nihao".bytes().map(|c| k[(c - b'a') as usize]).collect();
    for junk in ["v", "vv", "uuu", "ivu", "nihaov"] { s.reset(); for c in junk.chars() { s.key(c, &[]); } s.glide(&path, false); s.end_glide(); let _ = (s.preedit(), s.text(0)); s.key('a', &[]); while s.backspace() {} assert!(!s.is_composing(), "{junk}"); }
    s.reset(); assert!(s.glide(&path, false)); s.end_glide(); assert_eq!(s.text(0).as_deref(), Some("你好"));
    let before: Vec<_> = (0..12).map(|i| s.text(i)).collect(); s.key('\'', &[]); assert_eq!(before, (0..12).map(|i| s.text(i)).collect::<Vec<_>>()); let _ = std::fs::remove_dir_all(dir);
}
/// Another guess for a stroke brings candidates of its own, and there may be fewer of them than stood in front of it. What is chosen is still what was shown.
#[test]
fn every_guess_for_a_stroke() {
    let Ok(dict) = std::env::var("TYPEMORE_DICT") else { return }; let dir = std::env::temp_dir().join(format!("typemore-guess-{}", std::process::id())); std::fs::create_dir_all(&dir).unwrap();
    let mut s = Session::new(&dir); s.add_japan(Container::open(&Path::new(&dict).join("jp.bin")).unwrap()).unwrap(); s.load(Lang::Zh, Container::open(&Path::new(&dict).join("zh.bin")).unwrap()).unwrap(); let k = typemore_core::glide::qwerty(); let mut b = vec![0u16; 4096];
    for (typed, word) in [("", "nihao"), ("", "nve"), ("xi", "an"), ("xi", "ou"), ("wo", "zhuang"), ("vv", "women"), ("vbgxyjqvpbbpfpovo", "shijianchangdian")] {
        let path: Vec<(f32, f32)> = word.bytes().map(|c| k[(c - b'a') as usize]).collect();
        // What was picked for the keys in front of the stroke holds as well.
        for (i, told) in (0..14).flat_map(|i| [(i, false), (i, true)]) {
            s.reset(); for c in typed.chars() { s.key(c, &[]); } if told && !typed.is_empty() { s.syllable(1); } s.glide(&path, false); s.end_glide(); let Some(shown) = s.text(i) else { continue }; s.select(i);
            // What is not needed for it stays behind it.
            s.write(0, 0, &mut b); let got = String::from_utf16_lossy(&b[3..3 + b[2] as usize]) + &s.preedit(); assert!(got.starts_with(&shown), "{typed} + {word}, {i}: {shown} became {got}");
        }
    }
    let _ = std::fs::remove_dir_all(dir);
}
#[test]
fn letters_after_an_english_stroke() {
    let Ok(dict) = std::env::var("TYPEMORE_DICT") else { return }; let dir = std::env::temp_dir().join(format!("typemore-suffix-{}", std::process::id())); std::fs::create_dir_all(&dir).unwrap();
    let mut s = Session::new(&dir); s.load(Lang::En, Container::open(&Path::new(&dict).join("en.bin")).unwrap()).unwrap(); s.set_lang(Lang::En); let k = typemore_core::glide::qwerty(); let path: Vec<(f32, f32)> = "keyboard".bytes().map(|c| k[(c - b'a') as usize]).collect();
    assert!(s.glide(&path, false)); s.end_glide(); assert_eq!(s.text(0).as_deref(), Some("keyboard")); s.key('s', &[]); assert_eq!(s.text(0).as_deref(), Some("keyboards"));
    let mut n = 0; while s.backspace() { n += 1; } assert_eq!(n, 9); assert!(!s.is_composing()); let _ = std::fs::remove_dir_all(dir);
}
/// Much is kept from one key to the next. None of it may show: however the input came about, the candidates are those of the same keys typed straight away.
#[test]
fn candidates_do_not_depend_on_the_way_there() {
    use typemore_core::{japan::Japan, user::User, zh::Zh, zhdict::ZhDict};
    let Ok(dict) = std::env::var("TYPEMORE_DICT") else { return }; let dict = Path::new(&dict); let d = std::sync::Arc::new(ZhDict::open(&dict.join("zh.bin")).unwrap()); let jp = Japan::open(&dict.join("jp.bin")).ok().map(std::sync::Arc::new);
    std::thread::scope(|sc| for scheme in [Scheme::Full, Scheme::T9, Scheme::Flypy, Scheme::Zhuyin] { let (d, jp) = (&d, &jp); sc.spawn(move || {
        let new = || { let mut z = Zh::new(d.clone(), User::default()); z.japan = jp.clone(); z.configure(scheme, 0, true); z };
        let (mut z, mut fresh) = (new(), new()); let mut r = 0x9E3779B97F4A7C15u64; let mut rnd = |n: usize| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) as usize % n };
        let text = b"womenmingtianqushanghaixianzaizhonghuarenmingongheguodangaoxiangshibuyachifanxiang"; let spoken: Vec<char> = "ㄨㄛˇㄇㄣ˙ㄇㄧㄥˊㄊㄧㄢㄑㄩˋㄕㄤˋㄏㄞˇㄒㄧㄢㄗㄞㄓㄨㄥㄏㄨㄚㄖㄣㄇㄧㄣㄍㄨㄥˋㄏㄜˊㄍㄨㄛˊㄉㄢˋㄍㄠㄨㄛㄕㄇㄐㄊㄊㄑ".chars().collect(); let mut at = 0; let mut keys: Vec<u8> = vec![];
        for _ in 0..600 {
            if rnd(4) == 0 && !keys.is_empty() { z.backspace(); keys.pop(); at = rnd(text.len()); }
            else if keys.len() > 24 { z.committed_other(); keys.clear(); }
            else { let c = text[at % text.len()]; at += 1; let c = match scheme { /* Now and then the letter itself. */ Scheme::T9 if rnd(5) == 0 => c, Scheme::T9 => b"22233344455566677778889999"[(c - b'a') as usize], Scheme::Zhuyin => typemore_core::zhuyin::byte(spoken[at % spoken.len()]).unwrap(), _ => c }; z.push(c, &[]); keys.push(c); }
            fresh.committed_other(); for &k in &keys { fresh.push(k, &[]); }
            let all = |z: &Zh| (0..z.count()).map(|i| z.text(i)).collect::<Vec<_>>(); assert_eq!(all(&z), all(&fresh), "{scheme:?} {}", String::from_utf8_lossy(&keys));
            // The same with syllables picked by hand, after which everything starts over.
            if rnd(8) == 0 && scheme != Scheme::T9 { for _ in 0..4 { let i = z.told().len() + rnd(3); let i = if rnd(5) == 0 { rnd(i + 1) } else { i }; assert_eq!(z.pick_syllable(i), fresh.pick_syllable(i)); assert_eq!((all(&z), z.next_syllables()), (all(&fresh), fresh.next_syllables()), "{scheme:?} {} {i}", String::from_utf8_lossy(&keys)); } z.committed_other(); keys.clear(); }
        }
    }); });
}
/// Nor does it show that keys were typed in the middle.
#[test]
fn candidates_after_typing_in_the_middle() {
    use typemore_core::{user::User, zh::Zh, zhdict::ZhDict};
    let Ok(dict) = std::env::var("TYPEMORE_DICT") else { return }; let d = std::sync::Arc::new(ZhDict::open(&Path::new(&dict).join("zh.bin")).unwrap());
    std::thread::scope(|sc| for scheme in [Scheme::Full, Scheme::T9, Scheme::Flypy, Scheme::Zhuyin] { let d = &d; sc.spawn(move || {
        let new = || { let mut z = Zh::new(d.clone(), User::default()); z.configure(scheme, 0, true); z }; let (mut z, mut fresh) = (new(), new()); let mut r = 0x9E3779B97F4A7C15u64; let mut rnd = |n: usize| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) as usize % n };
        let words: [&[&str]; 4] = [&["wo", "men", "ming", "tian", "qu", "shang", "hai", "an", "xi", "zh"], &["96", "636", "6464", "8426", "78", "74264", "424", "26", "94"], &["wo", "mf", "mk", "tm", "qu", "uh", "hd", "aj", "xi", "v"], &["ㄨㄛˇ", "ㄇㄣ˙", "ㄇㄧㄥˊ", "ㄊㄧㄢ", "ㄑㄩˋ", "ㄕㄤ", "ㄏㄞˇ", "ㄢ", "ㄒㄧ"]];
        let words = words[match scheme { Scheme::Full => 0, Scheme::T9 => 1, Scheme::Flypy => 2, _ => 3 }]; let byte = |c: char| if scheme == Scheme::Zhuyin { typemore_core::zhuyin::byte(c).unwrap() } else { c as u8 }; let mut same = 0;
        for _ in 0..250 {
            z.committed_other(); for _ in 0..2 + rnd(5) { for c in words[rnd(words.len())].chars() { z.push(byte(c), &[]); } }
            for _ in 0..3 { let n = z.line().len(); z.point(rnd(n + 1)); for _ in 0..rnd(4) { z.backspace(); } if rnd(4) > 0 { for c in words[rnd(words.len())].chars() { z.push(byte(c), &[]); } } }
            fresh.committed_other(); let keys = z.input().to_vec(); assert!(!keys.windows(2).any(|w| w == b"''") && keys.first() != Some(&b'\''), "{}", String::from_utf8_lossy(&keys)); for &k in &keys { fresh.push(k, &[]); } if keys.is_empty() || fresh.strain() > 3.0 { continue; }
            let all = |z: &Zh| (0..z.count()).map(|i| z.text(i)).collect::<Vec<_>>(); assert_eq!(all(&z), all(&fresh), "{scheme:?} {}", String::from_utf8_lossy(&keys)); same += 1;
        }
        assert!(same > 80, "{scheme:?} {same}");
    }); });
}
/// However much is typed at once, no key is lost and all of it can be taken back.
#[test]
fn far_too_much_at_once() {
    use typemore_core::{japan::Japan, user::User, zh::Zh, zhdict::ZhDict};
    let Ok(dict) = std::env::var("TYPEMORE_DICT") else { return }; let dict = Path::new(&dict); let d = std::sync::Arc::new(ZhDict::open(&dict.join("zh.bin")).unwrap()); let jp = Japan::open(&dict.join("jp.bin")).ok().map(std::sync::Arc::new);
    std::thread::scope(|sc| for (n, scheme) in [Scheme::Full, Scheme::T9, Scheme::Flypy, Scheme::Zhuyin, Scheme::Full].into_iter().enumerate() { let (d, jp) = (&d, &jp); sc.spawn(move || {
        let mut z = Zh::new(d.clone(), User::default()); z.japan = jp.clone(); z.configure(scheme, 0, true); let mut r = 0x9E3779B97F4A7C15u64; let mut rnd = |n: usize| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) as usize % n };
        let words: &[&str] = match (n, scheme) { (4, _) => &["v", "https", "www", "uuu", "ni", "iiii", "example", "hao", "qwrt"], (_, Scheme::T9) => &["96", "636", "6464", "8426", "78", "74264"], (_, Scheme::Flypy) => &["wo", "mf", "mk", "tm", "qu", "uh"], (_, Scheme::Zhuyin) => &["ㄨㄛˇ", "ㄇㄣ˙", "ㄇㄧㄥˊ", "ㄊㄧㄢ", "ㄒㄧ"], _ => &["wo", "men", "ming", "tian", "qu", "shang", "hai", "xian", "zh", "zhuang"] };
        for round in 0..6 {
            z.committed_other(); let mut typed: Vec<char> = vec![]; let much = [90, 100, 140, 200, 500, 900][round];
            while typed.len() < much { if rnd(6) == 0 && !typed.is_empty() { for _ in 0..rnd(9).min(typed.len()) { assert!(z.backspace()); typed.pop(); } } for c in words[rnd(words.len())].chars() { assert!(z.push(if scheme == Scheme::Zhuyin { typemore_core::zhuyin::byte(c).unwrap() } else { c as u8 }, &[])); typed.push(c); } assert!(z.input().len() <= 96); }
            assert_eq!(z.raw(), typed.iter().collect::<String>(), "{scheme:?}"); assert_eq!(z.line().iter().map(|p| p.text.as_str()).collect::<String>().chars().filter(|c| c.is_ascii()).count() > 0, scheme != Scheme::Zhuyin || n == 4);
            // The first word is open again, and everything behind it with it.
            if round < 4 { z.point(0); assert_eq!(z.raw(), typed.iter().collect::<String>()); let n = z.line().len(); z.point(n); assert!(z.push(b'\'', &[])); assert_eq!(z.raw(), typed.iter().collect::<String>()); assert!(z.backspace()); }
            let mut n = 0; while z.is_composing() { assert!(z.backspace()); n += 1; } assert_eq!(n, typed.len(), "{scheme:?} {much}");
        }
    }); });
}
