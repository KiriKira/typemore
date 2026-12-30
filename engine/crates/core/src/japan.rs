//! Names and words as they are written in Japan, for people who live there and type Chinese: what they are called in
//! Chinese (唐吉诃德) or in Latin letters (donki, chiba) leads to ドンキ and 千葉.
use crate::bin::{Container, Pod, Sec};
use std::{collections::HashMap, io, path::Path};

/// In what a Chinese word leads to: it has another use in Chinese, so the Japanese comes second.
const SECOND: u32 = 1 << 31;

/// 16 KB L1-resident Bloom filter (2 probes, 131,072 bits) so ordinary Chinese words and pinyin substrings skip `jp.bin` binary searches.
const BLOOM_WORDS: usize = 2048;
const BLOOM_MASK: usize = BLOOM_WORDS * 64 - 1;
#[inline(always)] fn hash_u16(s: &[u16]) -> u64 { s.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3)) }
#[inline(always)] fn hash_u8(s: &[u8]) -> u64 { s.iter().fold(0xcbf29ce484222325u64, |h, &c| (h ^ c as u64).wrapping_mul(0x100000001b3)) }
#[inline(always)] fn bloom_set(b: &mut [u64], h: u64) {
    let a = (h >> 47) as usize & BLOOM_MASK;
    let c = (h.wrapping_mul(0x9E3779B97F4A7C15) >> 47) as usize & BLOOM_MASK;
    b[a >> 6] |= 1 << (a & 63);
    b[c >> 6] |= 1 << (c & 63);
}
#[inline(always)] fn bloom_has(b: &[u64], h: u64) -> bool {
    let a = (h >> 47) as usize & BLOOM_MASK;
    if b[a >> 6] >> (a & 63) & 1 == 0 { return false; }
    let c = (h.wrapping_mul(0x9E3779B97F4A7C15) >> 47) as usize & BLOOM_MASK;
    b[c >> 6] >> (c & 63) & 1 != 0
}
const ENDINGS_U16: &[&[u16]] = &[&[0x673a, 0x573a], &[0x8f66, 0x7ad9], &[0x4e1c, 0x53e3], &[0x897f, 0x53e3], &[0x5357, 0x53e3], &[0x5317, 0x53e3], &[0x5927, 0x5b66], &[0x795e, 0x793e], &[0x6e29, 0x6cc9], &[0x516c, 0x56ed], &[0x7ad9], &[0x53bf], &[0x7ebf], &[0x5e02], &[0x533a], &[0x753a], &[0x6751], &[0x5e97]];
#[inline(always)] pub(crate) fn is_ending(w: &[u16]) -> bool { w.len() <= 2 && ENDINGS_U16.contains(&w) }

struct Table<T: Pod> { at: Sec<u32>, data: Sec<T>, to: Sec<u32> }
impl<T: Pod + Ord> Table<T> {
    fn load(c: &Container, at: &[u8; 4], data: &[u8; 4], to: &[u8; 4]) -> io::Result<Self> {
        let t = Self { at: c.sec(at)?, data: c.sec(data)?, to: c.sec(to)? };
        if t.at.len() != t.to.len() + 1 || t.at.windows(2).any(|w| w[0] > w[1]) || t.at.last().copied().unwrap_or(0) as usize > t.data.len() { return Err(io::ErrorKind::InvalidData.into()); } Ok(t)
    }
    fn key(&self, i: usize) -> &[T] { &self.data[self.at[i] as usize..self.at[i + 1] as usize] }
    fn keys(&self) -> impl Iterator<Item = &[T]> { (0..self.to.len()).map(|i| self.key(i)) }
    /// Where everything for `k` is.
    fn all(&self, k: &[T]) -> &[u32] { let a = self.first(k); let n = (a..self.to.len()).take_while(|&i| self.key(i) == k).count(); &self.to[a..a + n] }
    fn first(&self, k: &[T]) -> usize { let (mut a, mut b) = (0, self.to.len()); while a < b { let m = (a + b) / 2; if self.key(m) < k { a = m + 1 } else { b = m } } a }
}

pub struct Japan { c: Container, zh: Table<u16>, latin: Table<u8>, zh_bloom: Vec<u64>, zh_max: usize, latin_bloom: Vec<u64>, latin_max: usize, form_at: Sec<u32>, forms: Sec<u16>, rank: Sec<u8>, /** Imported entries. Their numbers go on after those of the app's own; they are in the filters above as well, so that whatever is in neither is turned away as fast as ever. */ book: Option<Box<Japan>> }

impl Japan {
    pub fn new(c: Container) -> io::Result<Self> {
        let zh = Table::load(&c, b"JZAT", b"JZTX", b"JZTO")?;
        let latin = Table::load(&c, b"JLAT", b"JLTX", b"JLTO")?;
        let mut s = Self { zh, latin, zh_bloom: vec![], zh_max: 0, latin_bloom: vec![], latin_max: 0, book: None, form_at: c.sec(b"JFAT")?, forms: c.sec(b"JFTX")?, rank: c.sec(b"JRNK")?, c };
        let n = s.rank.len() as u32; if s.form_at.len() != n as usize + 1 || s.form_at[n as usize] as usize > s.forms.len() || s.zh.to.iter().any(|x| x & !SECOND >= n) || s.latin.to.iter().any(|x| x & !SECOND >= n) { return Err(io::ErrorKind::InvalidData.into()); } s.set_book(None); Ok(s)
    }
    pub fn open(path: &Path) -> io::Result<Self> { Self::new(Container::open(path)?) }
    /// Exchange the imported entries.
    pub fn set_book(&mut self, book: Option<Japan>) {
        self.book = book.map(Box::new); let all = || [&*self].into_iter().chain(self.book.as_deref());
        let (mut zb, mut zm, mut lb, mut lm) = (vec![0u64; BLOOM_WORDS], 0, vec![0u64; BLOOM_WORDS], 0);
        for k in all().flat_map(|j| j.zh.keys()) { zm = k.len().max(zm); bloom_set(&mut zb, hash_u16(k)); } for k in all().flat_map(|j| j.latin.keys()) { lm = k.len().max(lm); bloom_set(&mut lb, hash_u8(k)); }
        (self.zh_bloom, self.zh_max, self.latin_bloom, self.latin_max) = (zb, zm, lb, lm);
    }
    /// How many entries came with the app.
    pub fn len(&self) -> usize { self.rank.len() }
    pub fn is_empty(&self) -> bool { self.rank.is_empty() }
    pub fn release(&self) { self.c.release(); if let Some(b) = &self.book { b.release(); } }
    /// Where entry `e` is, and its number there.
    fn at(&self, e: u32) -> (&Self, usize) { let e = e as usize; match &self.book { Some(b) if e >= self.len() => (b, e - self.len()), _ => (self, e) } }
    /// The imported entries first: somebody wanted those.
    fn both<'a>(&self, book: &'a [u32], own: &'a [u32]) -> impl Iterator<Item = (u32, bool)> + 'a { let n = self.len() as u32; book.iter().map(move |&x| ((x & !SECOND) + n, x & SECOND == 0)).chain(own.iter().map(|&x| (x & !SECOND, x & SECOND == 0))) }
    /// Ways of writing entry `e`, the usual one first.
    pub fn forms(&self, e: u32) -> impl Iterator<Item = String> + '_ { let (j, e) = self.at(e); j.forms[j.form_at[e] as usize..j.form_at[e + 1] as usize].split(|&c| c == 0).map(String::from_utf16_lossy) }
    /// 0: a place, shop or word everybody there knows, 2: one that few people type.
    pub fn rank(&self, e: u32) -> u8 { let (j, e) = self.at(e); j.rank[e] }
    /// Entries for a Chinese word, and whether they go in front of it.
    pub fn chinese(&self, w: &[u16]) -> impl Iterator<Item = (u32, bool)> + '_ {
        if w.len() > self.zh_max || !bloom_has(&self.zh_bloom, hash_u16(w)) { self.both(&[], &[]) } else { self.both(self.book.as_ref().map_or(&[], |b| b.zh.all(w)), self.zh.all(w)) }
    }
    #[inline] pub(crate) fn has_chinese(&self, w: &[u16]) -> bool {
        if w.len() > self.zh_max || !bloom_has(&self.zh_bloom, hash_u16(w)) { return false; }
        let has = |z: &Table<u16>| { let a = z.first(w); a < z.to.len() && z.key(a) == w }; has(&self.zh) || self.book.as_ref().is_some_and(|b| has(&b.zh))
    }
    /// Fast exact pre-check for `abroad_for` on UTF-16 text without allocations.
    #[inline] pub(crate) fn has_chinese_or_ending(&self, w: &[u16]) -> bool {
        if w.len() < 2 { return false; }
        if self.has_chinese(w) { return true; }
        match w[w.len() - 1] {
            0x533a | 0x53bf | 0x53e3 | 0x56ed | 0x573a | 0x5b66 | 0x5e02 | 0x5e97 | 0x6751 | 0x6cc9 | 0x753a | 0x793e | 0x7ad9 | 0x7ebf => {
                ENDINGS_U16.iter().any(|e| w.len() >= e.len() + 2 && w.ends_with(e) && self.has_chinese(&w[..w.len() - e.len()]))
            }
            _ => false,
        }
    }
    /// Entries for romaji or an English name (in the spelling of `canon`), and whether they may go in front of what it is as pinyin.
    pub fn latin(&self, k: &str) -> impl Iterator<Item = (u32, bool)> + '_ { self.latin_bytes(k.as_bytes()) }
    pub fn latin_bytes(&self, k: &[u8]) -> impl Iterator<Item = (u32, bool)> + '_ {
        if k.len() > self.latin_max || !bloom_has(&self.latin_bloom, hash_u8(k)) { self.both(&[], &[]) } else { self.both(self.book.as_ref().map_or(&[], |b| b.latin.all(k)), self.latin.all(k)) }
    }
    /// The best known entries among those that begin like this.
    pub fn begins(&self, k: &str, max: usize) -> Vec<u32> {
        let k = k.as_bytes(); let mut v: Vec<(u8, usize, u32)> = vec![];
        for (j, n) in [(self, 0)].into_iter().chain(self.book.as_deref().map(|b| (b, self.len() as u32))) { let l = &j.latin; v.extend((l.first(k)..l.to.len()).take_while(|&i| l.key(i).starts_with(k)).take(3000).filter(|&i| l.key(i).len() > k.len()).map(|i| { let e = l.to[i] & !SECOND; (j.rank[e as usize], l.key(i).len(), e + n) })); }
        v.sort_unstable(); let mut o: Vec<u32> = vec![]; for (_, _, e) in v { if !o.contains(&e) { o.push(e); if o.len() == max { break; } } } o
    }
}

fn canon_core(b: &[u8], out: &mut [u8]) -> usize {
    let mut n = 0usize; let mut i = 0; let at = |i: usize| b.get(i).copied().unwrap_or(0); let vowel = |c: u8| b"aiueo".contains(&c);
    while i < b.len() {
        let last = if n > 0 { Some(out[n - 1]) } else { None };
        match (b[i], at(i + 1), at(i + 2)) {
            // matcha
            (b't' | b'c', b'c', b'h') => { out[n] = b't'; n += 1; i += 1; }
            (x @ (b's' | b'c'), b'h', v) if vowel(v) => { out[n] = if x == b's' { b's' } else { b't' }; n += 1; if v != b'i' { out[n] = b'y'; n += 1; } i += 2; }
            (b't', b's', b'u') => { out[n] = b't'; n += 1; i += 2; }
            (b'f', b'u', _) => { out[n] = b'h'; n += 1; i += 1; }
            (b'j', b'i', _) => { out[n] = b'z'; n += 1; i += 1; } (b'j', b'y', _) => { out[n] = b'z'; n += 1; i += 1; } (b'j', v, _) if vowel(v) => { out[n] = b'z'; out[n + 1] = b'y'; n += 2; i += 1; }
            // Shimbashi, Namba, and nn typed for ん
            (b'm', b'b' | b'p' | b'm', _) => { out[n] = b'n'; n += 1; i += 1; } (b'n', b'n', _) => i += 1,
            // Ohtani
            (b'h', nx, _) if !vowel(nx) && nx != b'y' && last == Some(b'o') => i += 1,
            (b'u', ..) if last == Some(b'o') => i += 1,
            (v, ..) if vowel(v) && last == Some(v) => i += 1,
            (c, ..) => { out[n] = c; n += 1; i += 1; }
        }
    }
    n
}

/// Zero-allocation `canon` for short ASCII slices (`s.len() <= 24`).
#[inline]
pub(crate) fn canon_stack<'a>(s: &[u8], out: &'a mut [u8; 48]) -> &'a [u8] {
    let mut b = [0u8; 24]; let mut bn = 0usize;
    for &c in s { if c.is_ascii_alphabetic() && bn < 24 { b[bn] = c.to_ascii_lowercase(); bn += 1; } }
    let n = canon_core(&b[..bn], out);
    &out[..n]
}

/// People write long vowels, し, ち, ん in many ways; what they mean is the same. Applied to both sides.
pub fn canon(s: &str) -> String {
    let b: Vec<u8> = s.bytes().filter(u8::is_ascii_alphabetic).map(|c| c.to_ascii_lowercase()).collect();
    let mut o = vec![0u8; b.len() * 2];
    let n = canon_core(&b, &mut o);
    o.truncate(n);
    String::from_utf8(o).unwrap()
}

/// Kana in the spelling `canon` arrives at.
pub fn romaji(kana: &str) -> String {
    const ROWS: &[(&str, &str)] = &[("", "あいうえお"), ("k", "かきくけこ"), ("g", "がぎぐげご"), ("s", "さしすせそ"), ("z", "ざじずぜぞ"), ("t", "たちつてと"), ("d", "だ  でど"), ("n", "なにぬねの"), ("h", "はひふへほ"), ("b", "ばびぶべぼ"), ("p", "ぱぴぷぺぽ"), ("m", "まみむめも"), ("r", "らりるれろ"), ("v", "  ゔ  ")];
    let hira = |c: char| if ('ァ'..='ヶ').contains(&c) { char::from_u32(c as u32 - 0x60).unwrap() } else { c }; let mut o = String::new(); let mut double = false;
    for c in kana.chars().map(hira) {
        let small = "ぁぃぅぇぉゃゅょゎ".chars().position(|x| x == c);
        let s = if let Some((k, i)) = ROWS.iter().find_map(|(k, r)| r.chars().position(|x| x == c).map(|i| (k, i))) { format!("{k}{}", b"aiueo"[i] as char) }
            else if let Some(i) = small {
                // Small vowels replace the one before them: ファ, ティ; ゃゅょ go with a y: きゃ. After し, ち, じ both do: シェ.
                let b = o.pop(); let y = if (5..8).contains(&i) || i < 5 && b == Some('i') && o.ends_with(['s', 't', 'z']) { "y" } else { "" }; if b == Some('u') && o.is_empty() | o.ends_with(['a', 'i', 'u', 'e', 'o', 'n']) { o.push('w'); } if b == Some('u') && o.ends_with('h') { o.pop(); o.push('f'); }
                format!("{y}{}", ["a", "i", "u", "e", "o", "a", "u", "o", "a"][i])
            }
            else { match c { 'や' => "ya", 'ゆ' => "yu", 'よ' => "yo", 'わ' => "wa", 'を' => "o", 'ん' => "n", 'ぢ' => "zi", 'づ' => "zu", 'ゐ' => "i", 'ゑ' => "e", 'っ' => { double = true; continue } _ => "" }.to_string() };
        if double { if let Some(f) = s.chars().next().filter(|f| !"aiueon".contains(*f)) { o.push(f); } double = false; }
        o += &s;
    }
    canon(&o)
}

/// What Chinese and Japanese stations, prefectures and the like end with. The first one a name ends with counts.
pub const ENDINGS: &[(&str, &str)] = &[("机场", "空港"), ("车站", "駅"), ("东口", "東口"), ("西口", "西口"), ("南口", "南口"), ("北口", "北口"), ("大学", "大学"), ("神社", "神社"), ("温泉", "温泉"), ("公园", "公園"), ("站", "駅"), ("县", "県"), ("线", "線"), ("市", "市"), ("区", "区"), ("町", "町"), ("村", "村"), ("店", "店")];

/// Which way of writing somebody prefers: for a Chinese word or something typed in Latin letters, how often the Japanese was chosen
/// over the Chinese, and which form of it. What was chosen last goes first next time; only when the Japanese was chosen again and again
/// does it take the Chinese twice.
#[derive(Default)]
pub struct Taste { m: HashMap<Box<str>, (Box<str>, i8)>, dirty: bool }
impl Taste {
    pub fn get(&self, w: &str) -> Option<(&str, i8)> { self.m.get(w).map(|x| (&*x.0, x.1)) }
    /// `form`: the Japanese that was chosen, or None for the Chinese. `from`: where counting starts.
    pub fn choose(&mut self, w: &str, form: Option<&str>, from: i8) {
        if self.m.len() > 4000 && !self.m.contains_key(w) { return; }
        let x = self.m.entry(w.into()).or_insert(("".into(), from)); if let Some(f) = form { x.0 = f.into(); x.1 = (x.1 + 1).clamp(1, 3); } else { x.1 = if x.1 > 2 { 1 } else { (x.1 - 1).clamp(-2, 0) }; } self.dirty = true;
    }
    /// English is kept beside the Japanese, by the letters it was typed with, which no name begins like this.
    fn latin(k: &[u8]) -> String { format!("@{}", String::from_utf8_lossy(k)) }
    /// The English word last chosen for these letters, and how much it is wanted: 1 and more, early on.
    pub fn english(&self, k: &[u8]) -> Option<(&str, i8)> { if self.m.is_empty() { None } else { self.get(&Self::latin(k)) } }
    /// `t`: the English that was chosen, or None for something else although it was offered first.
    pub fn choose_english(&mut self, k: &[u8], t: Option<&str>) { self.choose(&Self::latin(k), t, 0); }
    pub fn drop_english(&mut self, t: &str) { let n = self.m.len(); self.m.retain(|k, x| !(k.starts_with('@') && &*x.0 == t)); self.dirty |= n != self.m.len(); }
    pub fn clear(&mut self) { self.dirty |= !self.m.is_empty(); self.m.clear(); }
    pub fn load(p: &Path) -> Self { let mut t = Self::default(); if let Ok(s) = std::fs::read_to_string(p) { for l in s.lines() { let mut f = l.split('\t'); if let (Some(w), Some(j), Some(Ok(n))) = (f.next(), f.next(), f.next().map(str::parse)) { t.m.insert(w.into(), (j.into(), n)); } } } t }
    pub fn is_dirty(&self) -> bool { self.dirty }
    /// There is something to save again.
    pub fn touch(&mut self) { self.dirty = true; }
    /// What `load` reads. Counts as saved from here on.
    pub fn image(&mut self) -> Vec<u8> {
        let mut v: Vec<_> = self.m.iter().collect(); v.sort(); let s: String = v.into_iter().map(|(w, (j, n))| format!("{w}\t{j}\t{n}\n")).collect(); self.dirty = false; s.into_bytes()
    }
}

/// Writing what the rest of this file reads.
pub mod build {
    use super::{canon, romaji, SECOND};
    use crate::bin::Writer;
    pub struct Entry { pub forms: Vec<String>, pub rank: u8, pub zh: Vec<(String, bool)>, pub keys: Vec<String> }

    pub fn emit(es: &[Entry]) -> Writer {
        let mut w = Writer::default(); let (mut fa, mut ft) = (vec![0u32], vec![]);
        for e in es { for (i, f) in e.forms.iter().enumerate() { if i > 0 { ft.push(0u16); } ft.extend(f.encode_utf16()); } fa.push(ft.len() as u32); }
        let mut zh: Vec<(Vec<u16>, u32)> = es.iter().enumerate().flat_map(|(i, e)| e.zh.iter().map(move |(z, second)| (z.encode_utf16().collect(), i as u32 | if *second { SECOND } else { 0 }))).collect(); zh.sort_by(|a, b| a.0.cmp(&b.0)); zh.dedup();
        let mut la: Vec<(Vec<u8>, u8, u32)> = es.iter().enumerate().flat_map(|(i, e)| e.keys.iter().map(move |k| { let second = k.starts_with('~'); let k = k.trim_start_matches('~'); (if k.is_ascii() { canon(k) } else { romaji(k) }.into_bytes(), e.rank, i as u32 | if second { SECOND } else { 0 }) })).filter(|k| k.0.len() > 1).collect(); la.sort_by(|a, b| a.0.cmp(&b.0).then(a.1.cmp(&b.1)).then((a.2 & !SECOND).cmp(&(b.2 & !SECOND))).then(b.2.cmp(&a.2))); la.dedup_by(|a, b| a.0 == b.0 && a.2 & !SECOND == b.2 & !SECOND);
        let (mut at, mut tx) = (vec![0u32], Vec::<u16>::new()); for k in &zh { tx.extend(&k.0); at.push(tx.len() as u32); } w.add(b"JZAT", &at); w.add(b"JZTX", &tx); w.add(b"JZTO", &zh.iter().map(|k| k.1).collect::<Vec<_>>());
        let (mut at, mut tx) = (vec![0u32], Vec::<u8>::new()); for k in &la { tx.extend(&k.0); at.push(tx.len() as u32); } w.add(b"JLAT", &at); w.add(b"JLTX", &tx); w.add(b"JLTO", &la.iter().map(|k| k.2).collect::<Vec<_>>());
        w.add(b"JFAT", &fa); w.add(b"JFTX", &ft); w.add(b"JRNK", &es.iter().map(|e| e.rank).collect::<Vec<_>>()); w
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn spellings_agree() {
        for (kana, typed) in [("ちば", "chiba tiba"), ("とうきょう", "tokyo toukyou tookyoo toukyo"), ("しんじゅく", "shinjuku sinjuku shinnjuku sinzyuku"), ("しぶや", "shibuya sibuya"), ("しんばし", "shimbashi shinbashi sinbasi"), ("おおたに", "ohtani ootani otani"), ("きょうと", "kyoto kyouto"),
            ("ふじさん", "fujisan huzisan"), ("まっちゃ", "matcha maccha mattya"), ("ドンキ", "donki"), ("ファミマ", "famima"), ("ジェットスター", "jettosuta"), ("スターバックス", "sutabakkusu suta-bakkusu"), ("チケット", "chiketto tiketto"), ("ウィ", "wi"), ("ちょうふ", "chofu choufu tyouhu"), ("つくば", "tsukuba tukuba"), ("ディズニー", "dizuni"), ("ヴァンガード", "vangado"), ("にいがた", "niigata"), ("さっぽろ", "sapporo"), ("こういち", "koichi kouichi"), ("シェア", "shea")] {
            for t in typed.split(' ') { assert_eq!(romaji(kana), canon(t), "{kana} {t}"); }
        }
    }
    #[test] fn finds() {
        let e = |f: &str, rank, zh: &str, keys: &str| build::Entry { forms: f.split('|').map(Into::into).collect(), rank, zh: zh.split('|').map(|z| (z.trim_start_matches('~').to_string(), z.starts_with('~'))).collect(), keys: keys.split('|').map(Into::into).collect() };
        let b = build::emit(&[e("ドンキ|ドン・キホーテ", 0, "唐吉诃德|唐吉", "donki|donquijote"), e("千葉", 1, "千叶", "ちば"), e("コンビニ", 0, "~便利店", "コンビニ"), e("千早", 2, "", "ちはや|~chihaya")]).to_bytes(); let j = Japan::new(Container::from_bytes(&b).unwrap()).unwrap();
        let z = |s: &str| j.chinese(&s.encode_utf16().collect::<Vec<_>>()).collect::<Vec<_>>();
        assert_eq!(z("唐吉"), [(0, true)]); assert_eq!(z("便利店"), [(2, false)]); assert!(z("唐").is_empty()); let l = |s: &str| j.latin(&canon(s)).collect::<Vec<_>>(); assert_eq!(l("chiba"), [(1, true)]); assert_eq!(l("tiba"), [(1, true)]); assert_eq!(l("chihaya"), [(3, false)]); assert!(l("chi").is_empty()); assert_eq!(j.begins(&canon("chi"), 5), [1, 3]); assert_eq!(j.begins("donk", 5), [0]); assert_eq!(j.forms(0).collect::<Vec<_>>(), ["ドンキ", "ドン・キホーテ"]);
        assert!(Japan::new(Container::from_bytes(&build::emit(&[]).to_bytes()).unwrap()).unwrap().latin("tiba").next().is_none());
    }
    #[test] fn imported() {
        let e = |f: &str, zh: &str, k: &str| build::Entry { forms: vec![f.into()], rank: 0, zh: vec![(zh.into(), false)], keys: vec![k.into()] }; let make = |v: &[build::Entry]| Japan::new(Container::from_bytes(&build::emit(v).to_bytes()).unwrap()).unwrap();
        let mut j = make(&[e("千葉", "千叶", "chiba"), e("名取", "名取", "natori")]); j.set_book(Some(make(&[e("なとり", "名取", "natori"), e("サカナクション", "鱼韵", "sakanaction")])));
        let form = |j: &Japan, e: u32| j.forms(e).next().unwrap(); let z = |j: &Japan, s: &str| j.chinese(&s.encode_utf16().collect::<Vec<_>>()).map(|x| form(j, x.0)).collect::<Vec<_>>();
        assert_eq!(z(&j, "名取"), ["なとり", "名取"]); assert_eq!(z(&j, "千叶"), ["千葉"]); assert_eq!(z(&j, "鱼韵"), ["サカナクション"]); assert!(j.has_chinese(&"鱼韵".encode_utf16().collect::<Vec<_>>()));
        assert_eq!(j.latin(&canon("natori")).map(|x| form(&j, x.0)).collect::<Vec<_>>(), ["なとり", "名取"]); assert_eq!(j.begins(&canon("sakan"), 3).into_iter().map(|e| form(&j, e)).collect::<Vec<_>>(), ["サカナクション"]);
        j.set_book(None); assert!(z(&j, "鱼韵").is_empty()); assert_eq!(z(&j, "名取"), ["名取"]);
    }
    #[test] fn taste() {
        let mut t = Taste::default(); assert!(t.get("千叶").is_none()); t.choose("千叶", None, 1); assert_eq!(t.get("千叶"), Some(("", 0))); t.choose("千叶", None, 1); assert_eq!(t.get("千叶").unwrap().1, -1); t.choose("千叶", Some("千葉"), 1); assert_eq!(t.get("千叶"), Some(("千葉", 1)));
        let mut n = |f: Option<&str>| { t.choose("东京塔", f, 2); t.get("东京塔").unwrap().1 }; assert_eq!(n(None), 0); assert_eq!([Some("東京タワー"); 4].map(&mut n), [1, 2, 3, 3]); assert_eq!([None; 4].map(&mut n), [1, 0, -1, -2]); assert_eq!(n(Some("東京タワー")), 1); assert_eq!(n(None), 0);
        let p = std::env::temp_dir().join(format!("tm-taste-{}", std::process::id())); std::fs::write(&p, t.image()).unwrap(); assert!(!t.is_dirty()); assert_eq!(Taste::load(&p).get("千叶"), Some(("千葉", 1))); std::fs::remove_file(&p).unwrap();
    }
}
