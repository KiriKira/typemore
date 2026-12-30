//! All books of one kind as one file to look things up in. It is made again whenever a book comes or goes or the app brings a
//! new dictionary, which its number tells.
use super::{books, list, names, open, units, Entry, Kind};
use crate::{bin::{Container, Mono, Sec, Writer}, jadict::{self, JaDict}, japan::{self, Japan}, zhdict::{build as zh, ZhDict}};
use std::{collections::{HashMap, HashSet}, fs, io, path::Path};

/// Raise it to have every index made anew.
const VERSION: u64 = 2;
/// Words that share a reading beyond this many could never be found among each other.
const SAME: usize = 400;
/// "名詞,一般" in the connection table.
const NOUN: u16 = 1851;

/// A number for the books there are now, given the dictionary they add to. None if there are no books.
fn number(dir: &Path, base: u32) -> Option<u32> {
    let l = list(dir); if l.is_empty() { return None; }
    let mut h = 0xcbf29ce484222325u64; let mut add = |b: &[u8]| for &c in b { h = (h ^ c as u64).wrapping_mul(0x100000001b3); };
    add(&VERSION.to_le_bytes()); add(&base.to_le_bytes()); for p in l { add(p.file_name()?.as_encoded_bytes()); add(&fs::metadata(&p).map_or(0, |m| m.len()).to_le_bytes()); }
    Some((h ^ h >> 32) as u32 | 1)
}
/// The index of `kind`, from the file `name` if that is current. `make` writes a new one from all entries, or nothing if there are none.
fn current(dir: &Path, kind: Kind, name: &str, base: u32, make: impl FnOnce(Vec<(Entry, f32)>, u32) -> Option<Writer>) -> Option<Container> {
    let path = books(dir).join(format!("{name}.index")); let Some(id) = number(dir, base) else { let _ = fs::remove_file(path); return None };
    let good = |p: &Path| -> io::Result<Container> { let c = Container::open(p)?; if c.sec::<u32>(b"BKID")?.first() != Some(&id) { return Err(io::ErrorKind::InvalidData.into()); } Ok(c) };
    if let Ok(c) = good(&path) { return (c.sec::<u32>(b"BKID").ok()?.len() == 1).then_some(c); }
    let w = make(entries(dir, kind), id); let empty = w.is_none(); let mut w = w.unwrap_or_default(); w.add(b"BKID", &[id, 0][..1 + empty as usize]);
    super::write_new(&path, |f| io::Write::write_all(f, &w.to_bytes())).ok()?; if empty { None } else { good(&path).ok() }
}
/// Every word of `kind` with its rank from 0 to 1 within its book and how big that book is: a name in a list of fifty means
/// more than one in a list of a million.
fn entries(dir: &Path, kind: Kind) -> Vec<(Entry, f32)> {
    let mut at: HashMap<(String, String), usize> = HashMap::new(); let mut out: Vec<(Entry, f32)> = vec![];
    for p in list(dir) {
        if kind == Kind::Jp && !super::names(&p) { continue; }
        let Ok(mut es) = open(&p) else { continue }; if super::tuned(&p) { for e in &mut es { e.weight = 0.0; } } let es: Vec<Entry> = es.into_iter().filter(|e| e.kind == kind).collect(); if es.is_empty() { continue; }
        let (lo, hi) = es.iter().fold((f32::MAX, 0f32), |a, e| (a.0.min(e.weight), a.1.max(e.weight))); let middle = 15.0 + 0.6 * (es.len().max(10) as f32 / 10.0).log10();
        for e in es {
            let r = if hi <= lo { 0.5 } else { (1.0 + e.weight).ln() / (1.0 + hi).ln() }; let c = middle + 1.5 - 3.0 * r;
            match at.get(&(e.key.clone(), e.text.clone())) { Some(&i) => { let x = &mut out[i]; x.1 = x.1.min(c); } None => { at.insert((e.key.clone(), e.text.clone()), out.len()); out.push((e, c)); } }
        }
    }
    // A key shared by thousands would break the index and helps nobody.
    out.sort_by(|a, b| a.0.key.cmp(&b.0.key).then(a.1.total_cmp(&b.1))); let mut n = 0; let mut last = String::new();
    out.retain(|e| { if e.0.key == last { n += 1; } else { n = 0; last.clone_from(&e.0.key); } n < SAME }); out
}

/// The Chinese names of everything Japanese, in the characters of `d`: whoever types one must be able to get there. Nothing here says how common they are.
/// Long ones count as more common: hardly anything else sounds like them, and on nine keys they would be given up before they are typed.
fn said(dir: &Path, d: &ZhDict) -> Vec<(Entry, f32)> {
    let mut seen = HashSet::new(); let unfolded = d.unfolded(); let mut out = vec![];
    for e in list(dir).iter().filter(|p| super::names(p)).filter_map(|p| open(p).ok()).flatten().filter(|e| e.kind == Kind::Jp) { for (w, k, _) in names::chinese(&e.key) { let Some(text) = unfolded(w) else { continue }; if seen.insert((k.to_string(), text.clone())) { out.push((Entry { kind: Kind::Zh, key: k.into(), text, weight: 0.0 }, 17.6 - k.split(' ').count().clamp(2, 4) as f32)); } } } out
}
/// Imported Chinese words that `d` does not have itself.
pub fn chinese(dir: &Path, d: &ZhDict) -> Option<ZhDict> {
    ZhDict::new(current(dir, Kind::Zh, if d.is_hant() { "hant" } else { "zh" }, d.build_id(), |mut es, id| {
        let more = said(dir, d); if !more.is_empty() { let have: HashSet<(String, String)> = es.iter().map(|e| (e.0.key.clone(), e.0.text.clone())).collect(); es.extend(more.into_iter().filter(|e| !have.contains(&(e.0.key.clone(), e.0.text.clone())))); }
        let mut astral: Vec<u32> = vec![]; let writes = d.writes();
        let v: Vec<zh::E> = es.into_iter().filter_map(|(e, cost)| {
            let key = units(Kind::Zh, &e.key)?; if key.is_empty() || key.len() > crate::zhdict::MAX_SYL || d.find(&key, &e.text).is_some() || !writes(&e.text) { return None; }
            let text: Vec<u16> = e.text.chars().filter_map(|c| { let c = c as u32; if c < 0x10000 { return Some(c as u16); } let i = astral.iter().position(|&x| x == c).unwrap_or_else(|| { astral.push(c); astral.len() - 1 }); (i < 6400).then_some(0xE000 + i as u16) }).collect();
            if text.is_empty() || text.len() > 64 { return None; } Some(zh::E { key, text, cost, lm: u32::MAX, share: 0.0 })
        }).collect();
        (!v.is_empty()).then(|| zh::emit(v, astral, zh::Lm::none(), "", Some(id)))
    })?).ok()
}
/// Imported Japanese words. They are nouns to the grammar: hardly any list says otherwise in a way that could be trusted.
pub fn japanese(dir: &Path, d: &JaDict) -> Option<JaDict> {
    JaDict::new(current(dir, Kind::Ja, "ja", d.build_id(), |es, id| {
        let v: Vec<jadict::build::Row> = es.into_iter().filter_map(|(e, c)| {
            let key: Vec<char> = e.key.chars().collect(); if key.is_empty() || key.len() > 40 || e.text.encode_utf16().count() > 64 || d.find(&key, &e.text).is_some() { return None; }
            // Rather too late than in the middle of every sentence: short readings are particles more often than names.
            let cost = 6000.0 + (c - 15.0) * 500.0 + match key.len() { 1 => 3000.0, 2 => 1000.0, _ => 0.0 };
            Some((key.iter().map(|&c| d.code(c)).collect::<Option<Vec<u8>>>()?, NOUN, NOUN, cost as u16, e.text, key))
        }).collect();
        (!v.is_empty()).then(|| jadict::build::emit(v, &[], &[], &[], Some(id)))
    })?).ok()
}

/// Everything Japanese that is found by a Chinese name or Latin letters.
pub fn japan(dir: &Path) -> Option<Japan> { Japan::new(current(dir, Kind::Jp, "jp", 0, |es, _| (!es.is_empty()).then(|| japan::build::emit(&es.iter().map(|e| names::built(&e.0)).collect::<Vec<_>>())))?).ok() }

/// Words and phrases typed by their letters: English, and whatever somebody has a shortcut for.
pub struct Letters { key: Sec<u8>, kat: Mono, text: Sec<u8>, tat: Mono, cost: Sec<u8> }
/// How a word is typed on a keyboard that has only letters.
pub fn letters(s: &str) -> String { s.chars().filter(char::is_ascii_alphabetic).map(|c| c.to_ascii_lowercase()).collect() }
impl Letters {
    pub fn load(dir: &Path) -> Option<Self> {
        let c = current(dir, Kind::Raw, "abc", 0, |es, _| {
            if es.is_empty() { return None; } let (mut key, mut kat, mut text, mut tat, mut cost) = (vec![], vec![0u32], vec![], vec![0u32], vec![]);
            for (e, c) in &es { if e.key.len() > 48 || e.text.len() > 1200 { continue; } key.extend(e.key.bytes()); kat.push(key.len() as u32); text.extend(e.text.bytes()); tat.push(text.len() as u32); cost.push((c * 10.0) as u8); }
            let mut w = Writer::default(); w.add(b"RKEY", &key); let (a, b) = Mono::encode(&kat); w.add(b"RKAB", &a); w.add(b"RKAD", &b); w.add(b"RTXT", &text); let (a, b) = Mono::encode(&tat); w.add(b"RTAB", &a); w.add(b"RTAD", &b); w.add(b"RCST", &cost); Some(w)
        })?;
        Some(Self { key: c.sec(b"RKEY").ok()?, kat: Mono::load(&c, b"RKAB", b"RKAD").ok()?, text: c.sec(b"RTXT").ok()?, tat: Mono::load(&c, b"RTAB", b"RTAD").ok()?, cost: c.sec(b"RCST").ok()? })
    }
    fn len(&self) -> usize { self.cost.len() }
    fn key(&self, i: usize) -> &[u8] { &self.key[self.kat.range(i)] }
    fn text(&self, i: usize) -> &str { std::str::from_utf8(&self.text[self.tat.range(i)]).unwrap_or("") }
    fn below(&self, f: impl Fn(&[u8]) -> bool) -> usize { let (mut lo, mut hi) = (0, self.len()); while lo < hi { let m = (lo + hi) / 2; if f(self.key(m)) { lo = m + 1 } else { hi = m } } lo }
    pub fn texts(&self) -> impl Iterator<Item = &str> { (0..self.len()).map(|i| self.text(i)) }
    /// What is typed exactly like this, best first.
    pub fn exact(&self, k: &str) -> impl Iterator<Item = (&str, f32)> { let k = k.to_string(); let a = self.below(|x| x < k.as_bytes()); (a..self.len()).take_while(move |&i| self.key(i) == k.as_bytes()).map(|i| (self.text(i), self.cost[i] as f32 / 10.0)) }
    /// Words that go on from here: the shortest and most common of those next to it.
    pub fn longer(&self, k: &str, max: usize) -> Vec<(&str, f32)> {
        let a = self.below(|x| x <= k.as_bytes()); let mut v: Vec<(&str, f32)> = (a..self.len()).take(400).take_while(|&i| self.key(i).starts_with(k.as_bytes())).map(|i| (self.text(i), self.cost[i] as f32 / 10.0 + 0.35 * (self.key(i).len() - k.len()) as f32)).collect();
        v.sort_by(|a, b| a.1.total_cmp(&b.1)); v.truncate(max); v
    }
}
