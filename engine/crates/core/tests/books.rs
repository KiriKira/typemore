//! Importing and exporting word lists. Needs the dictionaries: TYPEMORE_DICT=dir cargo test --release
use std::path::{Path, PathBuf};
use typemore_core::{bin::Container, book::{self, check, export, import, make, misread, shelf, shipped, take_queue, teach, Entry, Format, Kind, Known, Refused}, session::{Lang, Session}};

fn dicts() -> Option<PathBuf> { std::env::var("TYPEMORE_DICT").ok().map(PathBuf::from) }
struct Tmp(PathBuf);
impl Tmp { fn new(n: &str) -> Self { let p = std::env::temp_dir().join(format!("typemore-{n}-{}", std::process::id())); let _ = std::fs::remove_dir_all(&p); std::fs::create_dir_all(&p).unwrap(); Tmp(p) } }
impl Drop for Tmp { fn drop(&mut self) { let _ = std::fs::remove_dir_all(&self.0); } }
fn session(dir: &Path, d: &Path) -> Session { let mut s = Session::new(dir); s.add_pack(Container::open(&d.join("moe.bin")).unwrap()); for (l, f) in [(Lang::Zh, "zh.bin"), (Lang::En, "en.bin"), (Lang::Ja, "ja.bin")] { s.load(l, Container::open(&d.join(f)).unwrap()).unwrap(); } s }
fn cands(s: &mut Session, l: Lang, t: &str) -> Vec<String> { s.set_lang(l); for c in t.chars() { assert!(s.key(c, &[]), "{c}"); } let v = (0..s.count().min(30)).map(|i| s.text(i).unwrap()).collect(); s.reset(); v }
fn utf16(s: &str) -> Vec<u8> { s.encode_utf16().flat_map(u16::to_le_bytes).collect() }
fn bom(s: &str) -> Vec<u8> { [vec![0xFF, 0xFE], utf16(s)].concat() }
fn words(dir: &Path, r: &book::Report) -> Vec<Entry> { if r.id.is_empty() { Kind::ALL.iter().flat_map(|&k| book::take_queue(dir, k)).collect() } else { book::open(&book::books(dir).join(format!("{}.book", r.id))).unwrap() } }

/// A cell dictionary the way Sogou writes it.
fn scel(title: &str, words: &[(&[&str], &str, u16)]) -> Vec<u8> {
    let mut b = vec![0u8; 0x1540]; b[..12].copy_from_slice(&[0x40, 0x15, 0, 0, 0x44, 0x43, 0x53, 1, 1, 0, 0, 0]); let t = utf16(title); b[0x130..0x130 + t.len()].copy_from_slice(&t);
    let mut py: Vec<&str> = words.iter().flat_map(|w| w.0.iter().copied()).collect(); py.sort(); py.dedup(); let u = |b: &mut Vec<u8>, x: usize| b.extend((x as u16).to_le_bytes());
    b.extend((py.len() as u32).to_le_bytes()); for (i, p) in py.iter().enumerate() { u(&mut b, i); u(&mut b, p.len() * 2); b.extend(utf16(p)); }
    for (k, w, n) in words { u(&mut b, 1); u(&mut b, k.len() * 2); for s in *k { u(&mut b, py.iter().position(|p| p == s).unwrap()); } let t = utf16(w); u(&mut b, t.len()); b.extend(t); u(&mut b, 10); u(&mut b, *n as usize); b.extend([0; 8]); }
    b
}
fn bdict() -> Vec<u8> {
    let mut b = vec![0u8; 0x350]; b[..8].copy_from_slice(b"biptbdsw"); let t = utf16("测试"); b[0x90..0x90 + t.len()].copy_from_slice(&t);
    b.extend([2, 0, 44, 1, 5, 29, 6, 6]); b.extend(utf16("琪露")); // h+i, ch+iao: any syllables will do as long as they exist
    b.extend([2, 0, 0, 0, 7, 29, 9, 31]); b.extend(utf16("鸡炉")); b.extend([5, 0, 0, 0]); b.extend(b"Cirno"); b.extend([0, 0, 0, 0, 4, 0, 2, 0]); b.extend(utf16("k'la拉K")); b
}
fn qpyd() -> Vec<u8> {
    let (mut index, mut data) = (vec![], vec![]); let ws = [("qi'lu'nuo", "琪露诺"), ("bo'li", "博丽")]; for (k, w) in ws { let o = (ws.len() * 10 + data.len()) as u32; index.extend([k.len() as u8, w.chars().count() as u8 * 2, 0, 0, 0, 0]); index.extend(o.to_le_bytes()); data.extend(k.bytes()); data.extend(utf16(w)); }
    let mut b = vec![0u8; 0x60]; b.extend(utf16("Name: 东方\r\nType: 动漫\r\n")); let at = b.len() as u32; b[0x38..0x3C].copy_from_slice(&at.to_le_bytes()); index.extend(data); b.extend(miniz_oxide::deflate::compress_to_vec_zlib(&index, 6)); b
}
fn mschxudp() -> Vec<u8> {
    let recs: Vec<Vec<u8>> = [("dz", "东京都台东区上野1-1"), ("qilunuo", "琪露诺")].iter().map(|(k, w)| { let mut r = vec![0x10, 0, 0x10, 0]; r.extend((18 + k.len() as u16 * 2).to_le_bytes()); r.extend([1, 6, 0, 0, 0, 0, 0, 0, 0, 0]); r.extend(utf16(k)); r.extend([0, 0]); r.extend(utf16(w)); r.extend([0, 0]); r }).collect();
    let mut b = b"mschxudp\x02\0\x60\0\x01\0\0\0".to_vec(); let start = 0x40 + recs.len() * 4; let len: usize = recs.iter().map(Vec::len).sum(); for x in [0x40, start, start + len, recs.len()] { b.extend((x as u32).to_le_bytes()); } b.resize(0x40, 0);
    let mut o = 0; for r in &recs { b.extend((o as u32).to_le_bytes()); o += r.len(); } b.extend(recs.concat()); b
}

/// Every format, with what must come out of it.
fn samples() -> Vec<(&'static str, &'static str, Vec<u8>, Vec<(Kind, &'static str, &'static str)>)> {
    use Kind::*; let sjis = |s: &str| encoding_rs::SHIFT_JIS.encode(s).0.into_owned(); let gbk = |s: &str| encoding_rs::GBK.encode(s).0.into_owned(); let euc = |s: &str| encoding_rs::EUC_JP.encode(s).0.into_owned();
    let touhou = vec![(Zh, "qi lu nuo", "琪露诺"), (Zh, "bo li ling meng", "博丽灵梦")];
    vec![
        ("Rime 词典", "touhou.dict.yaml", "# Rime dictionary\n---\nname: touhou\nversion: \"1\"\nsort: by_weight\n...\n\n# 注释\n琪露诺\tqi lu nuo\t99\n博丽灵梦\tbo li ling meng\n".into(), touhou.clone()),
        ("Rime 词典", "tone.dict.yaml", "---\nname: tone\ncolumns:\n  - code\n  - text\n...\nqí lù nuò\t琪露诺\nlǜ sè tú chuán qí\t绿色涂传奇\nnüè dài\t虐待\n".into(), vec![(Zh, "qi lu nuo", "琪露诺"), (Zh, "lv se tu chuan qi", "绿色涂传奇"), (Zh, "nve dai", "虐待")]),
        ("Rime 用户词典", "luna_pinyin.userdb.txt", "# Rime user dictionary\n#@/db_name\tluna_pinyin\n#@/db_type\tuserdb\nqi lu nuo \t琪露诺\tc=12 d=0.5 t=99\nbo li ling meng \t博丽灵梦\tc=1 d=0.1 t=9\nbu yao \t不要\tc=-1 d=0 t=5\n".into(), touhou.clone()),
        ("Rime 用户词典", "export.txt", "# Rime user dictionary export\n# db_name: luna_pinyin\n\n琪露诺\tqi lu nuo\t12\n博丽灵梦\tbo li ling meng\t1\n".into(), touhou.clone()),
        ("搜狗拼音文本", "sogou.txt", gbk("'qi'lu'nuo 琪露诺\r\n'bo'li'ling'meng 博丽灵梦\r\n"), touhou.clone()),
        ("词表文本", "qq.txt", bom("qi'lu'nuo 琪露诺 3, qi'lu'n 1\r\nbo'li'ling'meng 博丽灵梦 1\r\n"), touhou.clone()),
        ("词表文本", "baidu.txt", utf16("琪露诺\tqi'lu'nuo'\t3\r\n博丽灵梦\tbo'li'ling'meng'\t1\r\n"), touhou.clone()),
        ("词表文本", "baidu-phone.txt", bom("琪露诺(qi|lu|nuo) 20000\n博丽灵梦(bo|li|ling|meng) 20000\n"), touhou.clone()),
        ("词表文本", "fcitx.txt", "琪露诺 qi'lu'nuo 3\n博丽灵梦 bo'li'ling'meng 0\n".into(), touhou.clone()),
        ("词表文本", "google.txt", gbk("琪露诺\t100\tqi lu nuo\r\n博丽灵梦\t5\tbo li ling meng\r\n"), touhou.clone()),
        ("词表文本", "words.txt", "\u{feff}琪露诺\n博丽灵梦\n重庆森林\n银行行长\n".into(), vec![(Zh, "qi lu nuo", "琪露诺"), (Zh, "bo li ling meng", "博丽灵梦"), (Zh, "chong qing sen lin", "重庆森林"), (Zh, "yin hang hang zhang", "银行行长")]),
        ("词表文本", "mixed.txt", "维生素C\n卡拉OK\tka la o k\nkubectl\nTypemore,5\nれいむ\t麗夢\n魔理沙\tまりさ\nomw\tOn my way\nGitHub\tgithub\n".into(), vec![(Raw, "weishengsuc", "维生素C"), (Raw, "kalaok", "卡拉OK"), (Ja, "れいむ", "麗夢"), (Ja, "まりさ", "魔理沙"), (Raw, "omw", "On my way"), (Raw, "github", "GitHub"), (Raw, "kubectl", "kubectl"), (Raw, "typemore", "Typemore")]),
        ("词表文本", "phrases.ini", bom("[短语]\nyx,1=me@example.com\ndz=2,上野1-1\nsj=1,$(YYYY)\n"), vec![(Raw, "yx", "me@example.com"), (Raw, "dz", "上野1-1")]),
        ("Gboard 个人词典", "dictionary.txt", "# Gboard Dictionary version:1\n# Gboard Dictionary format:shortcut\tword\tlanguage_tag\nqilunuo\t琪露诺\tzh-CN\nomw\tOn my way!\ten-US\n\tKirisame\ten-US\nれいむ\t霊夢\tja-JP\n\t银行行长\tzh-CN\n".into(), vec![(Zh, "qi lu nuo", "琪露诺"), (Raw, "omw", "On my way!"), (Raw, "kirisame", "Kirisame"), (Ja, "れいむ", "霊夢"), (Zh, "yin hang hang zhang", "银行行长")]),
        ("Google 日文输入法词典", "mozc.txt", "れいむ\t博麗霊夢\t人名\t\nちるの\tチルノ\t名詞\tバカ\nあいす\tあいす\t名詞\t\n".into(), vec![(Ja, "れいむ", "博麗霊夢"), (Ja, "ちるの", "チルノ"), (Ja, "あいす", "あいす")]),
        ("微软日文输入法词典", "msime.txt", bom("!Microsoft IME Dictionary Tool\r\n!Version:\r\n!Format:WORDLIST\r\n\r\nれいむ\t博麗霊夢\t人名\r\n"), vec![(Ja, "れいむ", "博麗霊夢")]),
        ("微软日文输入法词典", "msime98.txt", sjis("!Microsoft IME Dictionary Tool 98A\r\n\r\nれいむ\t博麗霊夢\t人名\r\nちるの\tチルノ\t名詞\r\n"), vec![(Ja, "れいむ", "博麗霊夢"), (Ja, "ちるの", "チルノ")]),
        ("ATOK 单词列表", "atok.txt", bom("!!ATOK_TANGO_TEXT_HEADER_1\r\nレイム\t博麗霊夢\t固有人名\r\n"), vec![(Ja, "れいむ", "博麗霊夢")]),
        ("SKK 辞書", "SKK-JISYO.L", euc(";; okuri-ari entries.\nあるk /歩/\n;; okuri-nasi entries.\nれいむ /霊夢;博麗/零夢/\nちるの /チルノ/\n"), vec![(Ja, "れいむ", "霊夢"), (Ja, "れいむ", "零夢"), (Ja, "ちるの", "チルノ")]),
        ("苹果文本替换", "Text Substitutions.plist", "<?xml version=\"1.0\"?>\n<plist version=\"1.0\"><array><dict><key>phrase</key><string>A &amp; B</string><key>shortcut</key><string>ab</string></dict><dict><key>phrase</key><string>琪露诺</string><key>shortcut</key><string>qln</string></dict></array></plist>".into(), vec![(Raw, "ab", "A & B"), (Raw, "qln", "琪露诺")]),
        ("微软输入法扩展词典", "x.dctx", "<?xml version=\"1.0\"?>\n<ns1:Dictionary xmlns:ns1=\"http://www.microsoft.com/ime/dctx\"><ns1:DictionaryEntry><ns1:InputString>qi2 lu4 nuo4</ns1:InputString><ns1:OutputString>琪露诺</ns1:OutputString></ns1:DictionaryEntry></ns1:Dictionary>".into(), vec![(Zh, "qi lu nuo", "琪露诺")]),
        ("搜狗细胞词库", "touhou.scel", scel("东方", &[(&["qi", "lu", "nuo"], "琪露诺", 7), (&["bo", "li", "ling", "meng"], "博丽灵梦", 9)]), touhou.clone()),
        ("百度分类词库", "x.bdict", bdict(), vec![(Raw, "hichiao", "琪露"), (Zh, "ji lu", "鸡炉"), (Raw, "cirno", "Cirno"), (Raw, "kla", "拉K")]),
        ("QQ 拼音分类词库", "x.qpyd", qpyd(), vec![(Zh, "qi lu nuo", "琪露诺"), (Zh, "bo li", "博丽")]),
        ("微软自定义短语", "UserDefinedPhrase.dat", mschxudp(), vec![(Raw, "dz", "东京都台东区上野1-1"), (Zh, "qi lu nuo", "琪露诺")]),
        ("文乃个人词", "own.txt", "# Typemore words 1\nzh\tqi lu nuo\t琪露诺\t12.50\nja\tれいむ\t霊夢\t3\nabc\tkubectl\tkubectl\t2\n".into(), vec![(Zh, "qi lu nuo", "琪露诺"), (Ja, "れいむ", "霊夢"), (Raw, "kubectl", "kubectl")]),
    ]
}

#[test] fn every_format() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("formats"); let k = Known::open(&d);
    for (format, name, bytes, want) in samples() {
        let r = import(&t.0, &k, &bytes, name).unwrap_or_else(|e| panic!("{name}: {e:?}")); assert_eq!(r.format, format, "{name}");
        let got = words(&t.0, &r); let got: Vec<(Kind, &str, &str)> = got.iter().map(|e| (e.kind, e.key.as_str(), e.text.as_str())).collect();
        let sort = |mut v: Vec<(Kind, String, String)>| { v.sort(); v }; let own = |v: Vec<(Kind, &str, &str)>| sort(v.into_iter().map(|x| (x.0, x.1.to_string(), x.2.to_string())).collect()); assert_eq!(own(got), own(want), "{name}");
    }
    let title = |b: &[u8], n: &str| import(&t.0, &k, b, n).unwrap().title; let s = samples(); let of = |n: &str| s.iter().find(|x| x.1 == n).unwrap().2.clone();
    assert_eq!([title(&of("touhou.scel"), "a.scel"), title(&of("x.bdict"), "a"), title(&of("x.qpyd"), "a"), title(&of("touhou.dict.yaml"), "a"), title(&of("words.txt"), "/some/我的词.txt")], ["东方", "测试", "东方", "touhou", "我的词"]);
}

/// A table for a shape-based method has codes that say nothing about the sound.
#[test] fn wubi_words_get_readings() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("wubi"); let k = Known::open(&d); let z = k.zh.as_ref().unwrap(); let mut s = String::new(); let mut n = 0;
    let mut st = vec![(0u32, 0)]; while let Some((x, dep)) = st.pop() { if dep == 2 { for w in z.node_words(x).take(1) { if n < 400 { let mut b = String::new(); z.push_text(w, &mut b); s.push_str(&format!("{b}\t{}\n", ["wqvb", "ggll", "trnt"][n % 3])); n += 1; } } } else { st.extend(z.children(x).map(|c| (c, dep + 1))); } }
    let r = import(&t.0, &k, s.as_bytes(), "wubi.txt").unwrap(); assert_eq!((r.zh, r.raw), (400, 0)); assert!(r.known > 380, "{}", r.known);
}

#[test] fn refusals() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("refused"); let k = Known::open(&d); let no = |b: &[u8], n: &str| import(&t.0, &k, b, n).unwrap_err();
    assert_eq!(no(b"", "a.txt"), Refused::Empty); assert_eq!(no(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR\0\0\x01\0", "a.png"), Refused::Unknown); assert_eq!(no(b"SQLite format 3\0\x10\0\x01\x01\0\x40\x20\x20", "a.db"), Refused::Unknown); assert_eq!(no(b"<!DOCTYPE html><html><body>404</body></html>", "a.scel"), Refused::Empty);
    assert_eq!(no("---\nname: rime_ice\nversion: \"1\"\nimport_tables:\n  - cn_dicts/8105     # 字表\n  # - cn_dicts/41448\n  - cn_dicts/base\n...\n".as_bytes(), "rime_ice.dict.yaml"), Refused::Refers(vec!["cn_dicts/8105".into(), "cn_dicts/base".into()]));
    assert!(std::fs::read_dir(book::books(&t.0)).map_or(0, |d| d.count()) == 0);
}

#[test] fn the_shelf() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("shelf"); let k = Known::open(&d); let a = import(&t.0, &k, "琪露诺\n中国\n".as_bytes(), "一.txt").unwrap(); let b = import(&t.0, &k, "れいむ\t麗夢\t名詞\n".as_bytes(), "二.txt").unwrap();
    let v = book::shelf(&t.0); assert_eq!(v, [b, a]); book::prepare(&t.0, &k); let mut n: Vec<String> = std::fs::read_dir(book::books(&t.0)).unwrap().map(|e| e.unwrap().file_name().into_string().unwrap()).filter(|n| !n.ends_with(".book")).collect(); n.sort(); assert_eq!(n, ["abc.index", "ja.index", "jp.index", "zh.index"]);
}

/// Files come from anywhere and a panic would take the keyboard down with it.
#[test] fn damaged_files() {
    let t = Tmp::new("damaged"); let k = dicts().map(|d| Known::open(&d)).unwrap_or_default(); let mut x = 0x9E37_79B9_7F4A_7C15u64; let mut rnd = move |n: usize| { x ^= x << 13; x ^= x >> 7; x ^= x << 17; (x % n.max(1) as u64) as usize };
    let mut all: Vec<Vec<u8>> = samples().into_iter().map(|s| s.2).collect(); let own = import(&t.0, &k, &all[0], "a").unwrap(); all.push(export(&t.0, &own.id, Format::Gboard).unwrap().0); all.push("# Typemore Japanese 1\n# title: x\nサカナクション|魚\t鱼韵(yu yun)|~名取\tsakanaction|~natori|!abc\nなとり\t名取凛\t\nOddRe:\t\t\n".into()); all.push("# Typemore words 1\njp\t鱼韵(yu yun)|~名取(ming qu)/~sakana\tサカナ|魚\t1\nzh\tni hao\t你好\t3\n".into());
    for b in &all { for i in 0..std::env::var("TYPEMORE_FUZZ").map_or(60, |n| n.parse().unwrap()) { let mut b = b.clone(); if i % 3 == 0 { b.truncate(rnd(b.len())); } for _ in 0..rnd(6) { if !b.is_empty() { let at = if rnd(2) == 0 { rnd(b.len()) } else { b.len() - 1 - rnd(b.len().min(200)) }; b[at] = [0, 0xFF, rnd(256) as u8][rnd(3)]; } } let _ = import(&t.0, &k, &b, "x"); } }
    if let Some(z) = &k.zh { book::index::chinese(&t.0, z); } if let Some(j) = &k.ja { book::index::japanese(&t.0, j); } book::index::Letters::load(&t.0); if let Some(j) = book::index::japan(&t.0) { for k in ["natori", "sakanaction", "a"] { j.latin(k).chain(j.begins(k, 9).into_iter().map(|e| (e, true))).for_each(|e| assert!(j.forms(e.0).count() > 0)); } }
}

#[test] fn typing_imported_words() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("typing"); let k = Known::open(&d); let mut s = session(&t.0, &d);
    assert!(!cands(&mut s, Lang::Zh, "helanmeiluwutan").contains(&"荷兰梅鹿雾滩".to_string()));
    let zh = import(&t.0, &k, "荷兰梅鹿雾滩\the lan mei lu wu tan\t5\n呵呵，谁知道\the he shui zhi dao\t3\n𠮷野家店\tji ye jia dian\t3\n增益\tzeng yi\t9\ndz\t上野一丁目\nkubewave\nTypemore\n".as_bytes(), "a.txt").unwrap(); assert_eq!((zh.zh, zh.raw, zh.known), (4, 3, 1));
    let ja = import(&t.0, &k, "ちるのちゃん\tチルノちゃん⑨\t名詞\nこうまかん\t紅魔館亭\t名詞\n".as_bytes(), "b.txt").unwrap(); assert_eq!(ja.ja, 2);
    s.books_changed(); let has = |v: Vec<String>, w: &str, n: usize| assert!(v.iter().take(n).any(|x| x == w), "{w}: {v:?}");
    has(cands(&mut s, Lang::Zh, "helanmeiluwutan"), "荷兰梅鹿雾滩", 1); has(cands(&mut s, Lang::Zh, "hlmlwt"), "荷兰梅鹿雾滩", 3); has(cands(&mut s, Lang::Zh, "heheshuizhidao"), "呵呵，谁知道", 2); has(cands(&mut s, Lang::Zh, "jiyejiadian"), "𠮷野家店", 2); has(cands(&mut s, Lang::Zh, "wozaihelanmeiluwutanne"), "我在荷兰梅鹿雾滩呢", 1);
    has(cands(&mut s, Lang::Zh, "dz"), "上野一丁目", 2); has(cands(&mut s, Lang::Zh, "kubewave"), "kubewave", 2); has(cands(&mut s, Lang::En, "kubewave"), "kubewave", 1); has(cands(&mut s, Lang::En, "kube"), "kubewave", 6); has(cands(&mut s, Lang::En, "typemore"), "Typemore", 2); assert!({ cands(&mut s, Lang::En, "dz"); s.set_lang(Lang::En); for c in "kubewave".chars() { s.key(c, &[]); } !s.will_fix() }); s.reset();
    has(cands(&mut s, Lang::Ja, "chirunochan"), "チルノちゃん⑨", 3); has(cands(&mut s, Lang::Ja, "koumakan"), "紅魔館亭", 6); has(cands(&mut s, Lang::Ja, "chiruno"), "チルノちゃん⑨", 12);
    // Picked, it is learned like any word; and stays known when its book goes.
    s.set_lang(Lang::Zh); for c in "helanmeiluwutan".chars() { s.key(c, &[]); } assert!(s.select(0)); s.save().unwrap(); drop(s);
    let mut s = session(&t.0, &d); has(cands(&mut s, Lang::Zh, "hlmlwt"), "荷兰梅鹿雾滩", 1); has(cands(&mut s, Lang::Ja, "koumakan"), "紅魔館亭", 6);
    for id in [&zh.id, &ja.id] { std::fs::remove_file(book::books(&t.0).join(format!("{id}.book"))).unwrap(); } s.books_changed();
    has(cands(&mut s, Lang::Zh, "helanmeiluwutan"), "荷兰梅鹿雾滩", 1); assert!(!cands(&mut s, Lang::Zh, "heheshuizhidao").contains(&"呵呵，谁知道".to_string())); assert!(!cands(&mut s, Lang::Zh, "dz").contains(&"上野一丁目".to_string())); assert!(!cands(&mut s, Lang::Ja, "koumakan").contains(&"紅魔館亭".to_string()));
    assert_eq!(std::fs::read_dir(book::books(&t.0)).unwrap().count(), 0, "an index without books is not kept");
}

/// How often words were used elsewhere counts here.
#[test] fn used_words_are_learned() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("used"); let k = Known::open(&d); let mut s = session(&t.0, &d); let first = cands(&mut s, Lang::Zh, "shijian")[0].clone(); assert_ne!(first, "实践");
    let r = import(&t.0, &k, "# Rime user dictionary\n#@/db_name\tx\nshi jian \t实践\tc=80 d=9 t=99\nhe lan mei lu \t荷兰梅鹿\tc=3 d=1 t=9\n".as_bytes(), "x").unwrap(); assert_eq!((r.learned, r.id.as_str()), (2, "")); s.books_changed();
    assert_eq!(cands(&mut s, Lang::Zh, "shijian")[0], "实践"); assert_eq!(cands(&mut s, Lang::Zh, "helanmeilu")[0], "荷兰梅鹿"); s.save().unwrap(); drop(s);
    // The language need not be loaded at the time.
    import(&t.0, &k, "# Typemore words 1\nja\tれいむ\t麗夢\t9\nabc\tkubectl\tkubectl\t5\n".as_bytes(), "y").unwrap(); let mut s = session(&t.0, &d); assert!(cands(&mut s, Lang::Ja, "reimu")[..2].contains(&"麗夢".to_string())); assert!(cands(&mut s, Lang::En, "kube").contains(&"kubectl".to_string())); assert_eq!(cands(&mut s, Lang::Zh, "shijian")[0], "实践");
}

/// Whatever is written can be read again, by the names other programs use for it.
#[test] fn round_trips() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("trip"); let k = Known::open(&d); let mut s = session(&t.0, &d);
    for (l, w, i) in [(Lang::Zh, "nihao", 0), (Lang::Zh, "zhongguo", 0), (Lang::Ja, "toukyou", 0), (Lang::En, "hello", 0)] { s.set_lang(l); for c in w.chars() { s.key(c, &[]); } s.select(i); s.reset(); } s.save().unwrap();
    let b = import(&t.0, &k, "荷兰梅鹿\the lan mei lu\t5\n绿豆\tlv dou\nれいむ\t麗夢\nomw\tOn my way\n上野一丁目\tdz\n".as_bytes(), "a.txt").unwrap();
    for f in Format::ALL.into_iter().filter(|&f| f != Format::Japan) {
        let (out, n) = export(&t.0, "*", f).unwrap(); assert!(n > 0, "{f:?}"); let u = Tmp::new("back"); let r = import(&u.0, &k, &out, "x").unwrap_or_else(|e| panic!("{f:?} {e:?}")); assert_eq!(r.bad, 0, "{f:?}"); let v = words(&u.0, &r); let has = |k: Kind, key: &str, w: &str| v.iter().any(|e| e.kind == k && e.key == key && e.text == w);
        let zh = !matches!(f, Format::Mozc | Format::MsIme); let ja = matches!(f, Format::Mozc | Format::MsIme | Format::Gboard | Format::Own);
        assert_eq!(has(Kind::Zh, "ni hao", "你好") && has(Kind::Zh, "he lan mei lu", "荷兰梅鹿") && has(Kind::Zh, "lv dou", "绿豆"), zh, "{f:?} {v:?}"); assert_eq!(has(Kind::Ja, "とうきょう", "東京") && has(Kind::Ja, "れいむ", "麗夢"), ja, "{f:?} {v:?}"); if f == Format::Gboard { assert!(has(Kind::Raw, "dz", "上野一丁目") && has(Kind::Raw, "hello", "hello"), "{v:?}"); }
    }
    assert_eq!(export(&t.0, &b.id, Format::Fcitx).unwrap().1, 2); assert_eq!(export(&t.0, "", Format::Mozc).unwrap().1, 1); assert!(export(&t.0, "../zh", Format::Rime).is_err());
}

/// What somebody else suggests is taken only if it can be typed.
#[test]
fn suggested() {
    let Some(d) = dicts() else { return }; let known = Known::open(&d); let k = |t: &str, c: &str| check(&known, &[(t, c)]).pop().unwrap().map(|e| (e.kind, e.key));
    assert_eq!(k("琪露诺", "qi lu nuo"), Some((Kind::Zh, "qi lu nuo".into()))); assert_eq!(k("琪露诺", "qilunuo"), Some((Kind::Zh, "qi lu nuo".into()))); assert_eq!(k("银行", "yín háng"), Some((Kind::Zh, "yin hang".into())));
    assert_eq!(k("琪露诺", "qi lu"), None); assert_eq!(k("琪露诺", "ni hao ma"), None); assert_eq!(k("你好", "ni3 hao3"), None); assert_eq!(k("你好", ""), None); assert_eq!(k("你\n好", "ni hao"), None);
    assert_eq!(k("東京", "トウキョウ"), Some((Kind::Ja, "とうきょう".into()))); assert_eq!(k("Kotlin", "kotlin"), Some((Kind::Raw, "kotlin".into()))); assert_eq!(k("维生素C", "weishengsuc"), Some((Kind::Raw, "weishengsuc".into()))); assert_eq!(k("K", "k"), None);
    let t = Tmp::new("suggested"); let es: Vec<Entry> = check(&known, &[("琪露诺", "qi lu nuo"), ("你好", "ni hao")]).into_iter().flatten().collect(); assert_eq!(shipped(&known, &es)[1], true);
    let id = make(&t.0, &known, "调优", "一\t二", &es).unwrap(); let s = shelf(&t.0); assert_eq!((s[0].id.clone(), s[0].zh, s[0].format.as_str()), (id, 2, "调优")); teach(&t.0, &es).unwrap(); assert_eq!(take_queue(&t.0, Kind::Zh).len(), 2);
}

/// What is written in Japanese and typed in Chinese.
#[test] fn suggested_names() {
    let Some(d) = dicts() else { return }; let known = Known::open(&d); let k = |f: &str, zh: &str, l: &str| book::check_names(&known, &[[f, zh, l]]).pop().unwrap().map(|e| (e.kind, e.text, e.key));
    let is = |t: &str, key: &str| Some((Kind::Jp, t.to_string(), key.to_string()));
    assert_eq!(k("サカナクション", "鱼韵|~名取(ming qu)", "Sakanaction"), is("サカナクション", "鱼韵(yu yun)|~名取(ming qu)/sakanaction|さかなくしょん")); assert_eq!(k("OddRe:", "", ""), is("OddRe:", "/oddre")); assert_eq!(k("名取|なとり", "长谷川(changguchuan)|重庆", "~natori"), is("名取|なとり", "长谷川(chang gu chuan)|重庆(chong qing)/~natori"));
    // What cannot be typed is left out, and nothing is left of what has only that.
    assert_eq!(k("東京", "东京1|东|ab|东京(dong)", "to|1a"), None); assert_eq!(k("", "东京", "tokyo"), None); assert_eq!(k("東\n京", "东京", ""), None); assert_eq!(k("東京", "", ""), None); assert_eq!(k("10-FEET", "", ""), None); assert_eq!(k("中古", "", "chuko"), is("中古", "/~chuko")); assert_eq!(k("中古", "", "!chuko"), is("中古", "/!chuko"));
    let es: Vec<Entry> = book::check_names(&known, &[["ドンキ", "唐吉诃德", "donki"], ["ドンキ", "唐吉诃德|鱼韵", ""], ["なとりん", "", ""]]).into_iter().flatten().collect(); assert_eq!(shipped(&known, &es), [true, false, false]); assert_eq!(misread(&known, &es), [false; 3]);
    let t = Tmp::new("names"); make(&t.0, &known, book::TUNED, "方案", &es).unwrap(); assert_eq!((shelf(&t.0)[0].jp, shelf(&t.0)[0].known), (3, 1)); assert!(book::lifted(&t.0).is_empty()); assert!(book::index::japan(&t.0).unwrap().latin("natorin").next().is_some());
}
/// Nor is it in vain for somebody who has just begun, for whom three uses are a large part of everything.
#[test] fn lifted_above_what_was_used() {
    let Some(d) = dicts() else { return }; let known = Known::open(&d);
    for uses in [1, 3] {
        let t = Tmp::new(&format!("lifted-{uses}")); let mut s = session(&t.0, &d); s.set_lang(Lang::Zh); for _ in 0..uses { for c in "shijian".chars() { s.key(c, &[]); } assert_eq!(s.text(0).unwrap(), "时间"); s.select(0); } s.reset();
        make(&t.0, &known, book::TUNED, "x", &book::lines("zh\tshi jian\t实践\t20\n")).unwrap(); s.books_changed(); assert_eq!(cands(&mut s, Lang::Zh, "shijian")[..2], ["实践", "时间"], "{uses}");
    }
}
/// A word that is to rank higher does so without a trace in what was learned, and only as long as its book is there.
#[test] fn lifted_words() {
    let Some(d) = dicts() else { return }; let t = Tmp::new("lifted"); let known = Known::open(&d); let mut s = session(&t.0, &d); let was = cands(&mut s, Lang::Zh, "shijian"); assert_ne!(was[0], "实践"); let ja = cands(&mut s, Lang::Ja, "kikai"); let other = ja[1].clone();
    // One that is really used, but only a little.
    let used = cands(&mut s, Lang::Zh, "shishi")[2].clone(); teach(&t.0, &book::lines(&format!("zh\tshi shi\t{used}\t4"))).unwrap(); s.books_changed(); let mine = cands(&mut s, Lang::Zh, "shishi"); s.save().unwrap(); let learned = export(&t.0, "", Format::Own).unwrap();
    let mut l = format!("zh\tshi jian\t实践\t16\nja\tきかい\t{other}\t12\nabc\tkubectl\tkubectl\t12\nzh\the lan mei lu\t荷兰梅鹿\t0\n"); let sy = ["ba", "bo", "da", "fa", "ga", "ha", "ka", "la", "ma", "na", "pa", "sa", "ta", "wa", "ya", "za", "zi", "ci", "si", "li", "mi", "ni"];
    for (n, a) in sy.iter().enumerate() { for (m, b) in sy.iter().enumerate() { l += &format!("zh\t{a} {b}\t{}{}\t20\n", char::from_u32(0x4e00 + n as u32 * 50).unwrap(), char::from_u32(0x4e07 + m as u32 * 50).unwrap()); } }
    let id = make(&t.0, &known, book::TUNED, "x", &book::lines(&l)).unwrap(); s.books_changed();
    assert_eq!(cands(&mut s, Lang::Zh, "shijian")[0], "实践"); assert_eq!(cands(&mut s, Lang::Ja, "kikai")[0], other); assert!(cands(&mut s, Lang::En, "kubectl").contains(&"kubectl".to_string())); assert_eq!(cands(&mut s, Lang::Zh, "helanmeilu")[0], "荷兰梅鹿");
    assert_eq!(cands(&mut s, Lang::Zh, "shishi"), mine, "hundreds of them do not push away what is really used"); s.save().unwrap(); assert_eq!(export(&t.0, "", Format::Own).unwrap(), learned);
    // Still there the next time, and what is learned meanwhile stays when the book goes.
    drop(s); let mut s = session(&t.0, &d); assert_eq!(cands(&mut s, Lang::Zh, "shijian")[0], "实践"); s.set_lang(Lang::Zh); for c in "helanmeilu".chars() { s.key(c, &[]); } assert!(s.select(0)); s.reset();
    std::fs::remove_file(book::books(&t.0).join(format!("{id}.book"))).unwrap(); s.books_changed(); assert_eq!(cands(&mut s, Lang::Zh, "shijian"), was); assert_eq!(cands(&mut s, Lang::Ja, "kikai"), ja); assert_eq!(cands(&mut s, Lang::Zh, "shishi"), mine); assert_eq!(cands(&mut s, Lang::Zh, "helanmeilu")[0], "荷兰梅鹿");
    // Before the word is complete as well, and the more so the more uses it is given.
    let mut at = |w: &str, lang: Lang, typed: &str, line: &str, word: &str| { let id = make(&t.0, &known, book::TUNED, "x", &book::lines(&format!("{line}\t{w}\n"))).unwrap(); s.books_changed(); let c = cands(&mut s, lang, typed); std::fs::remove_file(book::books(&t.0).join(format!("{id}.book"))).unwrap(); s.books_changed(); c.iter().position(|x| x == word).unwrap_or(99) };
    let (none, much) = (at("0", Lang::En, "comm", "abc\tcommitlintx\tcommitlintx", "commitlintx"), at("20", Lang::En, "comm", "abc\tcommitlintx\tcommitlintx", "commitlintx")); assert!(much < none, "{much} {none}");
    let (none, much) = (at("0", Lang::Ja, "kik", "ja\tきかいがく\t機械学", "機械学"), at("20", Lang::Ja, "kik", "ja\tきかいがく\t機械学", "機械学")); assert!(much < none, "{much} {none}");
    let m = |t: &str, k: &str| misread(&known, &book::lines(&format!("zh\t{k}\t{t}\t0")))[0]; assert!(m("银行", "yin xing") && m("音乐", "yin le")); assert!(!m("银行", "yin hang") && !m("荷兰梅鹿", "he lan mei lu"));
}
