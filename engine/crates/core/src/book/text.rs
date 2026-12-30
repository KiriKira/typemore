//! Word lists as text. There are dozens of layouts, but a line always has the word, mostly how it is typed, and maybe a
//! number, and which is which can be told from the characters. So the formats are recognised for their name and their few
//! peculiarities, and otherwise read alike.
use super::{names, Kind, Row, Source};
use encoding_rs::{EUC_JP, GB18030, SHIFT_JIS, UTF_16BE, UTF_16LE, UTF_8};

pub(super) fn is_kana(c: char) -> bool { matches!(c, 'ぁ'..='ゖ' | 'ァ'..='ヺ' | 'ー' | 'ヽ' | 'ヾ' | 'ゝ' | 'ゞ') }
pub(super) fn is_han(c: char) -> bool { matches!(c as u32, 0x3400..=0x9fff | 0xf900..=0xfaff | 0x20000..=0x3ffff | 0x3007) }

/// Text in whatever encoding it came. Old Japanese and Chinese files do not say which they have.
pub(super) fn decode(b: &[u8]) -> String {
    if let Some((e, n)) = encoding_rs::Encoding::for_bom(b) { return e.decode_without_bom_handling(&b[n..]).0.into_owned(); }
    if let Ok(s) = std::str::from_utf8(b) { if !s.contains('\0') { return s.to_string(); } }
    // UTF-16 without a mark: line ends and digits have a zero byte, always on the same side.
    let head = &b[..b.len().min(4096)]; let zero = |odd: usize| head.iter().skip(odd).step_by(2).filter(|&&x| x == 0).count();
    let (even, odd) = (zero(0), zero(1)); if (even.max(odd)) * 50 > head.len() { return if odd >= even { UTF_16LE } else { UTF_16BE }.decode_without_bom_handling(b).0.into_owned(); }
    // A Japanese list is full of kana for the readings. The kana of EUC-JP are the same bytes in GBK, but with the wrong kanji
    // beside them, so it has to be asked first.
    let kana = |s: &str| { let (mut k, mut n) = (0, 0); for c in s.chars().filter(|c| !c.is_ascii()).take(20_000) { n += 1; if is_kana(c) { k += 1; } } k * 4 > n && n > 0 };
    for e in [SHIFT_JIS, EUC_JP] { if let Some(s) = e.decode_without_bom_handling_and_without_replacement(b) { if kana(&s) { return s.into_owned(); } } }
    match GB18030.decode_without_bom_handling_and_without_replacement(b) { Some(s) => s.into_owned(), None => UTF_8.decode_without_bom_handling(b).0.into_owned() }
}

pub(super) fn read(s: &str) -> Source {
    let head = &s[..s.char_indices().map(|x| x.0).take_while(|&i| i < 4000).last().unwrap_or(0)];
    if head.starts_with(super::OWN) { return own(s); }
    if head.lines().take(5).any(|l| l.trim_start_matches('\u{feff}').starts_with(names::HEAD)) { return named(s); }
    if head.contains("<plist") { return tagged(s, "苹果文本替换", "<dict>", |d| { let get = |k: &str| within(&d[d.find(&format!("<key>{k}</key>"))? + k.len() + 11..], "<string>", "</string>"); Some((get("phrase")?, get("shortcut")?)) }, true); }
    if head.contains("microsoft.com/ime/dctx") { return tagged(s, "微软输入法扩展词典", "DictionaryEntry>", |d| Some((within(d, "OutputString>", "</")?, within(d, "InputString>", "</")?)), false); }
    // Some other XML, or a web page that was saved under the name of a list.
    if head.trim_start_matches(['\u{feff}', ' ', '\r', '\n']).starts_with('<') { return Source::default(); }
    if head.contains(";; okuri-ari entries") || head.contains(";; okuri-nasi entries") { return skk(s); }
    let mut out = Source::default(); let mut body = s; let (mut shortcut_first, mut japanese, mut user) = (false, false, false);
    if head.contains("# Rime user dictionary") { out.format = "Rime 用户词典"; user = true; out.title = field(head, "#@/db_name").or_else(|| field(head, "# db_name:")).map(|t| t.trim_end_matches(".userdb").to_string()); }
    else if let Some((h, b)) = rime(s) { out.format = "Rime 词典"; body = b; out.title = field(h, "name:").map(|t| t.trim_matches(['"', '\'']).to_string());
        if let Some((_, t)) = h.split_once("import_tables:") { out.refers = t.lines().skip(1).map(|l| l.split('#').next().unwrap().trim()).skip_while(|l| l.is_empty()).take_while(|l| l.starts_with('-') || l.is_empty()).filter(|l| !l.is_empty()).map(|l| l[1..].trim().to_string()).collect(); } }
    else if head.contains("# Gboard Dictionary") { out.format = "Gboard 个人词典"; shortcut_first = true; }
    else if head.contains("Microsoft IME Dictionary Tool") { out.format = "微软日文输入法词典"; japanese = true; }
    else if head.contains("!!ATOK_TANGO_TEXT_HEADER") || head.contains("!!DICUT") { out.format = "ATOK 单词列表"; japanese = true; }
    else if head.lines().take(20).filter(|l| l.starts_with('\'') && l.contains(' ')).count() > 0 { out.format = "搜狗拼音文本"; }
    else { out.format = "词表文本"; }

    // In a list with a reading on every line, the Japanese ones have the reading first even when both are kana.
    if !japanese { let l: Vec<&str> = body.lines().filter(|l| !l.starts_with('#') && !l.trim().is_empty()).take(200).collect(); let k = l.iter().filter(|l| { let mut f = l.split('\t'); f.next().is_some_and(|x| !x.is_empty() && x.chars().all(is_kana)) && f.next().is_some() }).count(); japanese = k > 0 && k * 10 >= l.len() * 7; if japanese && out.format == "词表文本" { out.format = "Google 日文输入法词典"; } }
    for l in body.lines() {
        let l = l.trim_matches(['\u{feff}', '\r', ' ', '\u{3000}']); if l.is_empty() || l.starts_with(['#', '[']) || l.contains("=$[") || japanese && l.starts_with('!') { continue; }
        if out.rows.len() >= super::MAX_ROWS { out.cut = true; break; }
        match line(l, shortcut_first, japanese, user) { Some(r) => out.rows.push(r), None => out.bad += 1 }
    }
    out
}
fn field(head: &str, k: &str) -> Option<String> { head.lines().find_map(|l| l.trim_start().strip_prefix(k)).map(|v| v.split(" #").next().unwrap().trim().to_string()).filter(|v| !v.is_empty()) }
/// Header and entries of a .dict.yaml.
fn rime(s: &str) -> Option<(&str, &str)> { let mut at = 0; let mut named = false; for l in s.split_inclusive('\n').take(400) { let t = l.trim_end(); named |= t.starts_with("name:"); if t == "..." && named { return Some((&s[..at], &s[at + l.len()..])); } at += l.len(); } None }

fn number(s: &str) -> Option<f32> { let t = s.trim_end_matches(['%', ',', '，']); if t.is_empty() || !t.bytes().all(|b| b.is_ascii_digit() || matches!(b, b'.' | b'-' | b'e' | b'E' | b'+')) || !t.bytes().any(|b| b.is_ascii_digit()) { return None; } t.parse().ok().filter(|x: &f32| x.is_finite()) }
/// Latin letters, with tone marks or tone numbers, and what separates syllables.
fn is_code(s: &str) -> bool { s.chars().any(|c| c.is_alphabetic()) && s.chars().all(|c| super::plain(c).is_some() || matches!(c, '\'' | ' ' | '|' | '-' | '_' | ';' | ':' | '0'..='9')) }

fn line(l: &str, shortcut_first: bool, japanese: bool, user: bool) -> Option<Row> {
    if l.contains('\t') {
        let f: Vec<&str> = l.split('\t').map(str::trim).collect();
        if japanese { if f.len() < 2 || f[0].is_empty() || f[1].is_empty() { return None; } return Some(Row { text: f[1].into(), code: f[0].into(), lang: Some(Kind::Ja), ..Row::default() }); }
        if shortcut_first { if f.len() < 2 || f[1].is_empty() { return None; } let lang = f.get(2).copied().unwrap_or("");
            return Some(Row { text: f[1].into(), code: f[0].into(), lang: if lang.starts_with("ja") { Some(Kind::Ja) } else { None }, short: true, ..Row::default() }); }
        let uses = if user { let c = f.iter().find_map(|x| x.strip_prefix("c=").map(|x| x.split(' ').next().unwrap()))
            .or(f.get(2).copied()).and_then(number).unwrap_or(1.0); if c <= 0.0 { return None; } c } else { 0.0 };
        // The word is the first thing that cannot be a reading. Where all is Latin, the word comes first.
        let words: Vec<&str> = f.iter().copied().filter(|x| !x.is_empty() && !x.starts_with("c=")).collect();
        let w = words.iter().position(|x| !is_code(x) && number(x).is_none()).or_else(|| words.iter().position(|x| number(x).is_none()))?;
        // れいむ 霊夢 and omw "On my way": here the reading or the shortcut comes first.
        let kana = |x: &str| x.chars().all(is_kana); let short = |x: &str| x.len() <= 12 && x.bytes().all(|b| b.is_ascii_lowercase());
        let after = words.iter().enumerate().skip(w + 1).find(|(_, x)| if kana(words[w]) { x.chars().any(is_han) } else { short(words[w]) && is_code(words[w]) && number(x).is_none() && x.bytes().any(|b| b == b' ' || b.is_ascii_uppercase()) }).map(|x| x.0);
        if let Some(t) = after { return Some(Row { text: words[t].into(), code: words[w].into(), uses, short: !kana(words[w]), ..Row::default() }); }
        let c = words.iter().enumerate().find(|(i, x)| *i != w && (is_code(x) || kana(x))).map_or("", |x| x.1);
        let weight = words.iter().enumerate().find_map(|(i, x)| if i != w { number(x) } else { None }).unwrap_or(0.0);
        return Some(Row { text: words[w].into(), code: c.into(), weight: weight.max(0.0), uses, ..Row::default() });
    }
    // Lists of English words: word,count
    if let Some((w, n)) = l.rsplit_once(',') { if number(n).is_some() && is_code(w) { return Some(Row { text: w.into(), weight: number(n).unwrap().max(0.0), ..Row::default() }); } }
    // Phrases of Sogou and QQ: code,1=phrase and code=1,phrase
    if let Some((a, t)) = l.split_once('=') { let mut p = a.split(','); let k = p.next().unwrap(); let t = if p.next().is_some_and(|n| number(n).is_some()) { Some(t) } else { t.split_once(',').filter(|x| number(x.0).is_some()).map(|x| x.1) };
        if let Some(t) = t { // Those that insert the time of day or the like only mean something to the program they were made for.
            if t.starts_with('$') || t.contains("$(") { return None; } if !k.is_empty() && k.bytes().all(|b| b.is_ascii_alphabetic()) && !t.is_empty() { return Some(Row { text: t.into(), code: k.into(), short: true, ..Row::default() }); } } }
    // Baidu on phones: 词(pin|yin) 20000
    if let Some((w, r)) = l.split_once('(') { if let Some((c, n)) = r.split_once(')') { if is_code(c) && !w.is_empty() && !is_code(w) { return Some(Row { text: w.trim().into(), code: c.into(), weight: number(n.trim()).unwrap_or(0.0), ..Row::default() }); } } }
    let t: Vec<&str> = l.split_whitespace().collect();
    let Some(w) = t.iter().position(|x| !is_code(x) && number(x).is_none()) else {
        // Latin only: an entry of an English list, maybe with a count.
        let n = if t.len() > 1 { t.last().and_then(|x| number(x)) } else { None }; let t = &t[..t.len() - n.is_some() as usize]; if t.iter().all(|x| number(x).is_some()) { return None; }
        return Some(Row { text: t.join(" "), weight: n.unwrap_or(0.0), ..Row::default() });
    };
    // The reading may be split by blanks as well; it ends at the first number.
    let code: Vec<&str> = if w > 0 { t[..w].to_vec() } else { t[1..].iter().copied().take_while(|x| is_code(x)).collect() };
    Some(Row { text: t[w].into(), code: code.join(" "), weight: t.iter().skip(1).find_map(|x| number(x)).unwrap_or(0.0).max(0.0), ..Row::default() })
}

/// SKK: `よみ /候補/候補;注釈/`. Entries with okurigana are stems, which are no words.
fn skk(s: &str) -> Source {
    let mut out = Source { format: "SKK 辞書", ..Source::default() }; let mut nasi = !s.contains(";; okuri-ari entries");
    for l in s.lines() {
        if l.starts_with(";; okuri-ari") { nasi = false; } if l.starts_with(";; okuri-nasi") { nasi = true; } if !nasi || l.starts_with(';') { continue; }
        let Some((k, v)) = l.split_once(" /") else { continue }; let n = v.matches('/').count();
        for (i, c) in v.split('/').enumerate() { let c = c.split(';').next().unwrap(); if c.is_empty() || c.starts_with('(') || c.contains('#') { continue; } if out.rows.len() >= super::MAX_ROWS { out.cut = true; return out; }
            out.rows.push(Row { text: c.into(), code: k.into(), weight: (n - i.min(n)) as f32, lang: k.chars().all(is_kana).then_some(Kind::Ja), ..Row::default() }); }
    }
    out
}

/// What stands between two marks.
fn within(s: &str, a: &str, b: &str) -> Option<String> { let r = &s[s.find(a)? + a.len()..]; let e = r.find(b)?; Some(r[..e].replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")) }
/// Lists in XML: text replacements of macOS and iOS, and what Microsoft's IMEs call open extended dictionaries.
fn tagged(s: &str, format: &'static str, each: &str, get: impl Fn(&str) -> Option<(String, String)>, short: bool) -> Source {
    let mut out = Source { format, ..Source::default() };
    for d in s.split(each).skip(1) { match get(d) { Some((text, code)) if !text.is_empty() => out.rows.push(Row { text, code, short, ..Row::default() }), _ if short => out.bad += 1, _ => {} } } out
}

/// What is written in Japan, its Chinese names and its Latin letters.
fn named(s: &str) -> Source {
    let mut out = Source { format: "日文写法词库", ..Source::default() };
    for l in s.lines() {
        let l = l.trim_matches(['\u{feff}', '\r', ' ']); if let Some(t) = l.strip_prefix(names::TITLE) { out.title = Some(t.trim().into()); } if l.trim().is_empty() || l.starts_with('#') { continue; }
        if out.rows.len() >= super::MAX_ROWS { out.cut = true; break; } let mut f = l.split('\t'); let mut next = || f.next().unwrap_or("").to_string(); out.rows.push(Row { text: next(), code: next(), latin: next(), lang: Some(Kind::Jp), ..Row::default() });
    }
    out
}

/// This app's own list, with how often each word was used.
fn own(s: &str) -> Source {
    let mut out = Source { format: "文乃个人词", ..Source::default() };
    for l in s.lines().skip(1) { let f: Vec<&str> = l.split('\t').collect(); if f.len() < 4 { continue; } let Some(k) = Kind::of(f[0]) else { continue }; if k == Kind::Jp { let (zh, latin) = names::halves(f[1]); out.rows.push(Row { text: f[2].into(), code: zh.into(), latin: latin.into(), lang: Some(k), ..Row::default() }); continue; } out.rows.push(Row { code: f[1].into(), text: f[2].into(), uses: number(f[3]).unwrap_or(1.0).max(0.1), lang: Some(k), ..Row::default() }); }
    out
}
