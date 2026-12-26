//! Zhuyin (ㄅㄆㄇㄈ) as another way to spell the syllables of the lexicon. Every symbol is one byte of the input, out of the
//! way of letters and digits: 0x80 for ㄅ and so on in the order of Unicode, then the tones.
//!
//! The lexicon knows no tones, so they do not narrow the candidates down. They do tell where a syllable ends.
use crate::pinyin::SYL;
use std::sync::LazyLock;

const FIRST: u8 = 0x80; const LETTERS: u8 = 37; const TONE: u8 = FIRST + LETTERS;
/// Second, third, fourth and light. The first has no sign.
const TONES: [char; 4] = ['ˊ', 'ˇ', 'ˋ', '˙'];
/// Symbols in the longest syllable.
pub const MAX: usize = 3;
/// Two symbols the wrong way round, and one twice.
const C_SWAP: f32 = 3.5; const C_TWICE: f32 = 4.5;

pub fn byte(c: char) -> Option<u8> { match c { 'ㄅ'..='ㄩ' => Some(FIRST + (c as u32 - 'ㄅ' as u32) as u8), _ => TONES.iter().position(|t| *t == c).map(|i| TONE + i as u8) } }
/// What a byte of the input looks like, whatever the keyboard.
#[inline] pub fn show(b: u8) -> char { if is_tone(b) { TONES.get((b - TONE) as usize).copied().unwrap_or('?') } else if b >= FIRST { char::from_u32('ㄅ' as u32 + (b - FIRST) as u32).unwrap() } else { b as char } }
#[inline] pub fn is_letter(b: u8) -> bool { (FIRST..TONE).contains(&b) }
#[inline] pub fn is_tone(b: u8) -> bool { b >= TONE }
/// Nothing that comes behind it belongs to the same syllable.
#[inline] pub fn closes(b: u8) -> bool { b == b'\'' || is_tone(b) }
/// ㄅ to ㄙ.
pub fn initial(b: u8) -> bool { (FIRST..FIRST + 21).contains(&b) }

/// 6 bits a symbol, so that order and beginnings do not matter: these are only compared.
#[inline] pub fn key(s: &[u8]) -> u32 { s.iter().fold(0, |k, b| k << 6 | (b - FIRST + 1) as u32) }
/// Whatever may be a syllable that ends at `end`, the shortest first: where it begins, and its key.
pub fn keys(input: &[u8], end: usize) -> impl Iterator<Item = (usize, u32)> + '_ { (0..end).rev().take(MAX).take_while(|&i| is_letter(input[i])).map(move |i| (i, key(&input[i..end]))) }

/// Every syllable in zhuyin, in the order of `SYL`.
pub static NAMES: LazyLock<Vec<String>> = LazyLock::new(|| SYL.iter().map(|s| spell(s)).collect());

fn spell(s: &str) -> String {
    const INITIALS: [(&str, char); 21] = [("zh", 'ㄓ'), ("ch", 'ㄔ'), ("sh", 'ㄕ'), ("b", 'ㄅ'), ("p", 'ㄆ'), ("m", 'ㄇ'), ("f", 'ㄈ'), ("d", 'ㄉ'), ("t", 'ㄊ'), ("n", 'ㄋ'), ("l", 'ㄌ'), ("g", 'ㄍ'), ("k", 'ㄎ'), ("h", 'ㄏ'), ("j", 'ㄐ'), ("q", 'ㄑ'), ("x", 'ㄒ'), ("r", 'ㄖ'), ("z", 'ㄗ'), ("c", 'ㄘ'), ("s", 'ㄙ')];
    const FINALS: [(&str, &str); 38] = [("a", "ㄚ"), ("o", "ㄛ"), ("e", "ㄜ"), ("ai", "ㄞ"), ("ei", "ㄟ"), ("ao", "ㄠ"), ("ou", "ㄡ"), ("an", "ㄢ"), ("en", "ㄣ"), ("ang", "ㄤ"), ("eng", "ㄥ"), ("er", "ㄦ"),
        ("i", "ㄧ"), ("ia", "ㄧㄚ"), ("io", "ㄧㄛ"), ("ie", "ㄧㄝ"), ("iao", "ㄧㄠ"), ("iu", "ㄧㄡ"), ("ian", "ㄧㄢ"), ("in", "ㄧㄣ"), ("iang", "ㄧㄤ"), ("ing", "ㄧㄥ"), ("iong", "ㄩㄥ"),
        ("u", "ㄨ"), ("ua", "ㄨㄚ"), ("uo", "ㄨㄛ"), ("uai", "ㄨㄞ"), ("ui", "ㄨㄟ"), ("uan", "ㄨㄢ"), ("un", "ㄨㄣ"), ("uang", "ㄨㄤ"), ("ong", "ㄨㄥ"), ("v", "ㄩ"), ("ve", "ㄩㄝ"), ("van", "ㄩㄢ"), ("vn", "ㄩㄣ"), ("", ""), ("ueng", "ㄨㄥ")];
    // Pinyin writes some syllables differently when nothing stands in front of them, and ü as u where that cannot be mistaken.
    let (mut out, rest) = match INITIALS.iter().find(|i| s.starts_with(i.0)) { Some(&(p, z)) => (z.to_string(), &s[p.len()..]), None => (String::new(), s) };
    let rest = match rest {
        "i" if "ㄓㄔㄕㄖㄗㄘㄙ".contains(out.as_str()) && !out.is_empty() => String::new(),
        r if "ㄐㄑㄒ".contains(out.as_str()) && !out.is_empty() => r.strip_prefix('u').map_or(r.into(), |t| format!("v{t}")),
        "yi" => "i".into(), "yin" => "in".into(), "ying" => "ing".into(), "you" => "iu".into(), "wu" => "u".into(), "wei" => "ui".into(), "wen" => "un".into(),
        r => if let Some(t) = r.strip_prefix("yu") { format!("v{t}") } else if let Some(t) = r.strip_prefix('y') { format!("i{t}") } else if let Some(t) = r.strip_prefix('w') { format!("u{t}") } else { r.into() },
    };
    out.push_str(FINALS.iter().find(|f| f.0 == rest).unwrap_or_else(|| panic!("{s}")).1); out
}

/// All sorted by key.
#[derive(Default)]
pub struct Table { whole: Vec<(u32, u16)>, /** Id ranges of the syllables that go on after this. */ part: Vec<(u32, u16, u16)>, slips: Vec<(u32, u16, f32)> }
impl Table {
    pub fn new() -> Self {
        let mut spelled: Vec<(Vec<u8>, u16)> = NAMES.iter().enumerate().map(|(i, s)| (s.chars().filter_map(byte).collect(), i as u16)).collect();
        // 崖 is ㄧㄞˊ in Taiwan. The lexicon has it, like all its words, under a syllable of pinyin.
        spelled.push(("ㄧㄞ".chars().filter_map(byte).collect(), SYL.binary_search(&"ya").unwrap() as u16));
        let mut whole: Vec<(u32, u16)> = spelled.iter().map(|(b, i)| (key(b), *i)).collect(); whole.sort_unstable();
        let mut open: Vec<(u32, u16)> = spelled.iter().flat_map(|(b, i)| (1..b.len()).map(|n| (key(&b[..n]), *i))).collect(); open.sort_unstable(); open.dedup();
        let mut part: Vec<(u32, u16, u16)> = vec![]; for (k, i) in open { match part.last_mut() { Some(p) if p.0 == k && p.2 == i => p.2 += 1, _ => part.push((k, i, i + 1)) } }
        let mut slips = vec![];
        for (b, i) in spelled.iter().filter(|x| x.0.len() > 1) { for k in 0..b.len() {
            if k + 1 < b.len() { let mut v = b.clone(); v.swap(k, k + 1); slips.push((key(&v), *i, C_SWAP)); }
            if b.len() < MAX { let mut v = b.clone(); v.insert(k, b[k]); slips.push((key(&v), *i, C_TWICE)); }
        } }
        slips.retain(|e| whole.binary_search_by_key(&e.0, |w| w.0).is_err()); slips.sort_unstable_by_key(|e| (e.0, e.1)); slips.dedup_by_key(|e| (e.0, e.1));
        Self { whole, part, slips }
    }
    pub fn exact(&self, k: u32) -> impl Iterator<Item = u16> + '_ { self.whole[self.whole.partition_point(|e| e.0 < k)..].iter().take_while(move |e| e.0 == k).map(|e| e.1) }
    /// Syllables that begin like this and are longer.
    pub fn longer(&self, k: u32) -> impl Iterator<Item = (u16, u16)> + '_ { self.part[self.part.partition_point(|e| e.0 < k)..].iter().take_while(move |e| e.0 == k).map(|e| (e.1, e.2)) }
    pub fn slips(&self, k: u32) -> impl Iterator<Item = (u16, f32)> + '_ { self.slips[self.slips.partition_point(|e| e.0 < k)..].iter().take_while(move |e| e.0 == k).map(|e| (e.1, e.2)) }
    /// Whether `next` may belong to the same syllable.
    pub fn goes_on(&self, k: u32, next: u8) -> bool { is_letter(next) && { let k = k << 6 | (next - FIRST + 1) as u32; self.exact(k).next().is_some() || self.longer(k).next().is_some() } }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::pinyin::{Edge, Kind, Pinyin, Scheme};
    fn b(s: &str) -> Vec<u8> { s.chars().map(|c| byte(c).unwrap()).collect() }
    fn whole(p: &Pinyin, s: &str) -> Vec<(usize, &'static str)> { let b = b(s); let mut v: Vec<Edge> = vec![]; p.edges(&b, b.len(), &mut v); v.iter().filter(|e| e.kind == Kind::Exact).map(|e| (e.start as usize, SYL[e.lo as usize])).collect() }
    #[test] fn spelling() {
        for (p, z) in [("zhi", "ㄓ"), ("si", "ㄙ"), ("yi", "ㄧ"), ("ya", "ㄧㄚ"), ("ye", "ㄧㄝ"), ("yan", "ㄧㄢ"), ("you", "ㄧㄡ"), ("yong", "ㄩㄥ"), ("yu", "ㄩ"), ("yue", "ㄩㄝ"), ("yuan", "ㄩㄢ"), ("yun", "ㄩㄣ"), ("wu", "ㄨ"), ("wei", "ㄨㄟ"), ("wen", "ㄨㄣ"), ("weng", "ㄨㄥ"),
            ("ju", "ㄐㄩ"), ("jue", "ㄐㄩㄝ"), ("quan", "ㄑㄩㄢ"), ("xun", "ㄒㄩㄣ"), ("xiong", "ㄒㄩㄥ"), ("lv", "ㄌㄩ"), ("lve", "ㄌㄩㄝ"), ("lu", "ㄌㄨ"), ("liu", "ㄌㄧㄡ"), ("gui", "ㄍㄨㄟ"), ("dun", "ㄉㄨㄣ"), ("zhong", "ㄓㄨㄥ"), ("bo", "ㄅㄛ"), ("duo", "ㄉㄨㄛ"), ("er", "ㄦ"), ("she", "ㄕㄜ"), ("xie", "ㄒㄧㄝ")] { assert_eq!(NAMES[SYL.binary_search(&p).unwrap()], z, "{p}"); }
        let mut v = NAMES.clone(); assert!(v.iter().all(|s| (1..=MAX).contains(&s.chars().count()))); v.sort(); v.dedup(); assert_eq!(v.len(), SYL.len(), "no two are spelled the same");
        for c in ('ㄅ'..='ㄩ').chain(TONES) { assert_eq!(show(byte(c).unwrap()), c); } assert_eq!(byte('a'), None); assert_eq!(show(b'a'), 'a');
    }
    #[test] fn syllables() {
        let p = Pinyin::new(Scheme::Zhuyin, 0); assert_eq!(whole(&p, "ㄒㄧㄢ"), [(2, "an"), (1, "yan"), (0, "xian")]); assert_eq!(whole(&p, "ㄒㄧㄢˋ"), whole(&p, "ㄒㄧㄢ")); assert_eq!(whole(&p, "ㄒㄧˊㄢ"), [(3, "an")]); assert_eq!(whole(&p, "ㄧㄞˊ"), [(1, "ai"), (0, "ya")]);
        let tail = |s: &str| { let mut v = vec![]; p.tail_edges(&b(s), &mut v); v.iter().flat_map(|e| (e.lo..e.hi).map(|i| SYL[i as usize])).collect::<Vec<_>>() };
        assert_eq!(tail("ㄋㄨ"), ["wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "nong", "nuan", "nuo"]); assert!(tail("ㄋㄨˇ").is_empty()); assert!(tail("ㄋˇ").contains(&"ni"));
        let mut v = vec![]; p.abbr_edges(&b("ㄋㄏ"), 1, &mut v); assert!(!v.is_empty()); p.abbr_edges(&b("ㄋㄧ"), 1, &mut v); assert!(v.is_empty());
    }
}
