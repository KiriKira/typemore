//! Writing words out the way other programs read them.
use super::{books, index::letters, names, open, Entry, Kind};
use crate::{ja::unit_char, pinyin::SYL};
use std::{fmt::Write, io, path::Path};

/// The order is that of the list in the settings.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Format { Rime, Sogou, Qq, Baidu, Fcitx, Gboard, Mozc, MsIme, Plain, Own, Japan }
impl Format {
    pub const ALL: [Format; 11] = [Self::Rime, Self::Sogou, Self::Qq, Self::Baidu, Self::Fcitx, Self::Gboard, Self::Mozc, Self::MsIme, Self::Plain, Self::Own, Self::Japan];
    fn takes(self, k: Kind) -> bool { match self { Self::Rime | Self::Sogou | Self::Qq | Self::Baidu | Self::Fcitx => k == Kind::Zh, Self::Mozc | Self::MsIme => k == Kind::Ja, Self::Gboard => k != Kind::Jp, Self::Plain | Self::Own => true, Self::Japan => k == Kind::Jp } }
}

/// What the engine has learned, as it was last saved. Words with a reading of one syllable only say how characters are used.
pub(super) fn learned(dir: &Path, singles: bool) -> Vec<Entry> {
    let mut out = vec![]; let user = |n: &str| crate::store::peek(&dir.join(n));
    for (kind, file) in [(Kind::Zh, "zh.user"), (Kind::Zh, "hant.user"), (Kind::Ja, "ja.user"), (Kind::Raw, "en.user")] {
        let u = user(file); let mut v: Vec<Entry> = u.iter().filter(|(_, t, _)| !u.is_blocked(t) && !t.chars().any(char::is_control) && (singles || t.chars().count() > 1)).filter_map(|(k, t, n)| {
            let key = match kind { Kind::Zh => k.iter().map(|&s| SYL.get(s as usize).copied()).collect::<Option<Vec<_>>>()?.join(" "), Kind::Ja => k.iter().map(|&u| unit_char(u)).collect(), Kind::Raw | Kind::Jp => t.to_lowercase() };
            // Hiragana typed as hiragana is nothing to learn from.
            if kind == Kind::Ja && !singles && key == t { return None; } Some(Entry { kind, key, text: t.into(), weight: n })
        }).collect();
        // Many words look the same in simplified and traditional characters.
        if file == "hant.user" { v.retain(|e| match out.iter_mut().find(|o: &&mut Entry| o.key == e.key && o.text == e.text) { Some(o) => { o.weight += e.weight; false } None => true }); }
        v.sort_by(|a, b| b.weight.total_cmp(&a.weight)); out.extend(v);
    }
    out
}

/// `from`: a book, "" for what was learned, "*" for that and all books. Returns the file and how many words are in it.
pub fn export(dir: &Path, from: &str, f: Format) -> io::Result<(Vec<u8>, usize)> {
    let mut es = if from.is_empty() || from == "*" { learned(dir, f == Format::Own) } else { vec![] };
    if from == "*" { for p in super::list(dir) { es.extend(open(&p)?); } } else if !from.is_empty() { if !from.bytes().all(|b| b.is_ascii_digit()) { return Err(io::ErrorKind::NotFound.into()); } es = open(&books(dir).join(format!("{from}.book")))?; }
    let mut seen = std::collections::HashSet::new(); es.retain(|e| f.takes(e.kind) && seen.insert((e.kind, e.key.clone(), e.text.clone()))); let n = es.len(); if n == 0 { return Ok((vec![], 0)); }
    let quote = |k: &str| k.replace(' ', "'"); let whole = |w: f32| w.round().max(1.0) as u64; let mut s = String::new();
    Ok((match f {
        Format::Rime => { let _ = write!(s, "# Rime dictionary\n# encoding: utf-8\n---\nname: typemore\nversion: \"1\"\nsort: by_weight\n...\n\n"); for e in &es { let _ = writeln!(s, "{}\t{}\t{}", e.text, e.key, whole(e.weight)); } s.into_bytes() }
        Format::Sogou => { for e in &es { let _ = write!(s, "'{} {}\r\n", quote(&e.key), e.text); } let (b, _, lost) = encoding_rs::GBK.encode(&s); if lost { utf16(&s) } else { b.into_owned() } }
        Format::Qq => { for e in &es { let _ = write!(s, "{} {} {}\r\n", quote(&e.key), e.text, whole(e.weight)); } utf16(&s) }
        Format::Baidu => { for e in &es { let _ = write!(s, "{}\t{}\t{}\r\n", e.text, quote(&e.key), whole(e.weight)); } utf16(&s) }
        Format::Fcitx => { for e in &es { let _ = writeln!(s, "{} {} {}", e.text, quote(&e.key), whole(e.weight)); } s.into_bytes() }
        Format::Gboard => {
            s.push_str("# Gboard Dictionary version:1\n"); for e in &es { let (k, l) = match e.kind { Kind::Zh => (e.key.replace(' ', ""), "zh-CN"), Kind::Ja => (e.key.clone(), "ja-JP"), Kind::Raw | Kind::Jp => (if letters(&e.text) == letters(&e.key) { String::new() } else { e.key.clone() }, if e.text.is_ascii() { "en-US" } else { "zh-CN" }) }; let _ = writeln!(s, "{k}\t{}\t{l}", e.text); }
            zip("dictionary.txt", s.as_bytes()) }
        Format::Mozc => { for e in &es { let _ = writeln!(s, "{}\t{}\t名詞\t", e.key, e.text); } s.into_bytes() }
        Format::MsIme => { s.push_str("!Microsoft IME Dictionary Tool\r\n!Version:\r\n!Format:WORDLIST\r\n\r\n"); for e in &es { let _ = write!(s, "{}\t{}\t名詞\r\n", e.key, e.text); } utf16(&s) }
        Format::Plain => { for e in &es { let _ = writeln!(s, "{}", if e.kind == Kind::Jp { e.text.replace('|', "\n") } else { e.text.clone() }); } s.into_bytes() }
        Format::Japan => { let _ = writeln!(s, "{} 1", names::HEAD); for e in &es { s.push_str(&names::line(e)); } s.into_bytes() }
        Format::Own => { let _ = writeln!(s, "{}", super::OWN); for e in &es { let _ = writeln!(s, "{}\t{}\t{}\t{:.2}", e.kind.tag(), e.key, e.text, e.weight.max(0.1)); } s.into_bytes() }
    }, n))
}
fn utf16(s: &str) -> Vec<u8> { [0xFF, 0xFE].into_iter().chain(s.encode_utf16().flat_map(u16::to_le_bytes)).collect() }

/// An archive of one file, not compressed.
fn zip(name: &str, d: &[u8]) -> Vec<u8> {
    let mut crc = !0u32; for &b in d { crc ^= b as u32; for _ in 0..8 { crc = if crc & 1 == 1 { crc >> 1 ^ 0xEDB8_8320 } else { crc >> 1 }; } } let crc = !crc;
    // Version, flags (names are UTF-8), method, time and date (1 January 1980), checksum, sizes, length of name and extras.
    let mut h = vec![]; for x in [20u16, 0x800, 0, 0, 0x21] { h.extend(x.to_le_bytes()); } for x in [crc, d.len() as u32, d.len() as u32] { h.extend(x.to_le_bytes()); } h.extend((name.len() as u16).to_le_bytes()); h.extend([0, 0]);
    let mut o = b"PK\x03\x04".to_vec(); o.extend(&h); o.extend(name.bytes()); o.extend(d);
    let at = o.len() as u32; o.extend(b"PK\x01\x02\x14\x00"); o.extend(&h); o.extend([0; 14]); o.extend(name.bytes()); let len = o.len() as u32 - at;
    o.extend(b"PK\x05\x06\0\0\0\0\x01\0\x01\0"); o.extend(len.to_le_bytes()); o.extend(at.to_le_bytes()); o.extend([0, 0]); o
}
