//! Word lists from elsewhere: reading them, keeping them next to what ships with the app, and writing them out again.
//!
//! Every imported file stays a book of its own under `books/`, so that it can be listed and deleted. All books together are
//! compiled into one index per kind, which has the layout of the big dictionaries and like them is only mapped, never loaded.
//! Lists that say how often their owner used each word are not books: they go into what the engine has learned.
mod binary;
mod text;
mod write;
mod names;
pub mod learned;
pub mod index;
use crate::{bin::Container, en::EnDict, jadict::JaDict, japan::Japan, pinyin::{self, SYL}, zhdict::{ZhDict, EXTRA, MAX_SYL}};
use std::{collections::{HashMap, HashSet}, fs, io::{self, Write}, path::{Path, PathBuf}};
pub use write::{export, Format};

pub const MAX_FILE: usize = 128 << 20;
const MAX_ROWS: usize = 1_000_000;
const MAX_TEXT: usize = 64;
/// What people used most goes into learned words, the rest becomes a book: that table is made for thousands.
const MAX_LEARN: usize = 8000;
const OWN: &str = "# Typemore words 1";
/// The format of books that somebody suggested. In these a weight is no rank among the others: it says how many uses a word is to be given, see `lifted`.
pub const TUNED: &str = "AI 词本";

/// How a word is typed: pinyin syllables, kana, or plain letters; the last kind has names in Chinese and Latin letters that lead to something Japanese, see `names`.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Hash, PartialOrd, Ord)]
pub enum Kind { Zh, Ja, Raw, Jp }
impl Kind {
    pub const ALL: [Kind; 4] = [Kind::Zh, Kind::Ja, Kind::Raw, Kind::Jp];
    pub fn tag(self) -> &'static str { match self { Kind::Zh => "zh", Kind::Ja => "ja", Kind::Raw => "abc", Kind::Jp => "jp" } }
    pub fn of(s: &str) -> Option<Kind> { Self::ALL.into_iter().find(|k| k.tag() == s) }
}
#[derive(Clone, Debug, PartialEq)]
pub struct Entry { pub kind: Kind, pub key: String, pub text: String, pub weight: f32 }

/// A line as it stands in the file.
#[derive(Default, Debug)]
struct Row { text: String, code: String, /** Only of the last kind, whose Chinese names are in `code`. */ latin: String, weight: f32, uses: f32, lang: Option<Kind>, short: bool }
#[derive(Default)]
struct Source { format: &'static str, title: Option<String>, rows: Vec<Row>, bad: usize, cut: bool, refers: Vec<String> }

/// The dictionaries the app has, as far as they are there.
#[derive(Default)]
pub struct Known { pub zh: Option<ZhDict>, pub ja: Option<JaDict>, pub en: Option<EnDict>, pub hant: Option<ZhDict>, pub jp: Option<Japan> }
impl Known {
    /// `paths`: zh, moe, ja, en, hant and jp.
    pub fn at(paths: [&Path; 6]) -> Self { let [zh, moe, ja, en, hant, jp] = paths.map(|p| Container::open(p).ok()); Self { hant: hant.and_then(|c| ZhDict::new(c).ok()), jp: jp.and_then(|c| Japan::new(c).ok()), ..Self::from(zh, moe, ja, en) } }
    pub fn open(dir: &Path) -> Self { let o = |n: &str| Container::open(&dir.join(n)).ok(); Self { jp: o("jp.bin").and_then(|c| Japan::new(c).ok()), ..Self::from(o("zh.bin"), o("moe.bin"), o("ja.bin"), o("en.bin")) } }
    pub fn from(zh: Option<Container>, pack: Option<Container>, ja: Option<Container>, en: Option<Container>) -> Self {
        let mut zh = zh.and_then(|c| ZhDict::new(c).ok()); if let (Some(z), Some(p)) = (&mut zh, pack) { let _ = z.set_pack(p); }
        Self { zh, ja: ja.and_then(|c| JaDict::new(c).ok()), en: en.and_then(|c| EnDict::new(c).ok()), hant: None, jp: None }
    }
    fn has(&self, e: &Entry) -> bool { match e.kind {
        Kind::Zh => self.zh.as_ref().is_some_and(|d| zh_key(&e.key).is_some_and(|k| d.find(&k, &e.text).is_some_and(|w| w & EXTRA != crate::zhdict::BOOK))),
        Kind::Ja => self.ja.as_ref().is_some_and(|d| d.find(&e.key.chars().collect::<Vec<_>>(), &e.text).is_some()),
        Kind::Raw => self.en.as_ref().is_some_and(|d| d.find(&e.text).is_some_and(|w| d.text(w) == e.text) && index::letters(&e.text) == e.key),
        Kind::Jp => self.jp.as_ref().is_some_and(|j| names::has(j, e)),
    } }
}
pub(crate) fn zh_key(s: &str) -> Option<Vec<u16>> { s.split(' ').map(pinyin::id).collect() }

/// What became of a file.
#[derive(Debug, Default, PartialEq)]
pub struct Report { pub format: String, pub title: String, pub id: String, pub zh: usize, pub ja: usize, pub raw: usize, pub jp: usize, pub learned: usize, pub known: usize, pub bad: usize, pub cut: bool }
#[derive(Debug, PartialEq)]
pub enum Refused { TooBig, Unknown, Empty, Refers(Vec<String>), Io }

pub fn books(dir: &Path) -> PathBuf { dir.join("books") }

/// Read a file of any known format and keep its words. `name` is what the file was called.
pub fn import(dir: &Path, known: &Known, bytes: &[u8], name: &str) -> Result<Report, Refused> {
    if bytes.len() > MAX_FILE { return Err(Refused::TooBig); }
    let src = read(bytes, 0).ok_or(Refused::Unknown)?;
    if src.rows.is_empty() { return Err(if !src.refers.is_empty() { Refused::Refers(src.refers) } else if src.bad > 0 { Refused::Unknown } else { Refused::Empty }); }
    let mut rep = Report { format: src.format.into(), title: clean(src.title.as_deref().unwrap_or("")), bad: src.bad, cut: src.cut, ..Report::default() };
    if rep.title.is_empty() { let n = name.rsplit('/').next().unwrap(); let n = [".dict.yaml", ".userdb.txt"].iter().find_map(|e| n.strip_suffix(e)).unwrap_or(n.rsplit_once('.').map_or(n, |x| x.0)); rep.title = clean(n); }
    let (book, mut learn) = resolve(src, known, &mut rep.bad);
    learn.sort_by(|a, b| b.weight.total_cmp(&a.weight)); let rest = learn.split_off(learn.len().min(MAX_LEARN));
    let mut seen = HashSet::new(); let book: Vec<Entry> = book.into_iter().chain(rest).filter(|e| seen.insert((e.kind, e.key.clone(), e.text.clone()))).collect();
    if book.is_empty() && learn.is_empty() { return Err(Refused::Unknown); }
    let at = books(dir); fs::create_dir_all(&at).map_err(|_| Refused::Io)?;
    rep.learned = learn.len();
    if !learn.is_empty() { queue(&at, &learn).map_err(|_| Refused::Io)?; }
    if !book.is_empty() {
        for e in &book { match e.kind { Kind::Zh => rep.zh += 1, Kind::Ja => rep.ja += 1, Kind::Raw => rep.raw += 1, Kind::Jp => rep.jp += 1 } }
        rep.known = book.iter().filter(|e| known.has(e)).count();
        let id = fresh(&at);
        save(&at.join(format!("{id}.book")), &rep, &book).map_err(|_| Refused::Io)?; rep.id = id;
    }
    Ok(rep)
}
/// Books are listed in the order of their names.
fn fresh(at: &Path) -> String { let t = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis()); (t..).map(|t| t.to_string()).find(|n| !at.join(format!("{n}.book")).exists()).unwrap() }
fn clean(s: &str) -> String { s.split(|c: char| c.is_control()).collect::<Vec<_>>().join(" ").trim().chars().take(60).collect() }

fn read(b: &[u8], depth: u8) -> Option<Source> {
    if b.starts_with(b"PK\x03\x04") && depth == 0 {
        let mut all: Option<Source> = None;
        for (n, f) in unzip(b)? { if n.ends_with('/') || n.contains("__MACOSX") { continue; } let Some(s) = read(&f, 1) else { continue }; match &mut all { Some(a) if !s.rows.is_empty() => { a.bad += s.bad; a.cut |= s.cut; a.rows.extend(s.rows); } Some(_) => {} None => all = Some(s) } }
        return all;
    }
    if let Some(s) = binary::read(b) { return Some(s); }
    // Anything else that is not text: pictures, databases, backups in formats of their own.
    let t = text::decode(b); let odd = t.chars().take(4000).filter(|&c| c == '\u{fffd}' || c.is_control() && !matches!(c, '\t' | '\r' | '\n' | '\u{1a}')).count(); if odd * 50 > t.chars().take(4000).count() { return None; }
    Some(text::read(&t))
}

/// The files in a zip archive.
fn unzip(b: &[u8]) -> Option<Vec<(String, Vec<u8>)>> {
    let u16at = |p: usize| b.get(p..p + 2).map(|x| u16::from_le_bytes([x[0], x[1]]) as usize); let u32at = |p: usize| b.get(p..p + 4).map(|x| u32::from_le_bytes(x.try_into().unwrap()) as usize);
    let end = (0..=b.len().checked_sub(22)?).rev().take(66_000).find(|&i| b[i..].starts_with(b"PK\x05\x06"))?; let (n, mut p) = (u16at(end + 10)?, u32at(end + 16)?); let mut out = vec![]; let mut left = MAX_FILE;
    for _ in 0..n.min(500) {
        if b.get(p..p + 4)? != b"PK\x01\x02" { break; } let (how, size, nl, xl, cl, at) = (u16at(p + 10)?, u32at(p + 20)?, u16at(p + 28)?, u16at(p + 30)?, u16at(p + 32)?, u32at(p + 42)?);
        let name = String::from_utf8_lossy(b.get(p + 46..p + 46 + nl)?).into_owned(); p += 46 + nl + xl + cl;
        let from = at.checked_add(30)? + u16at(at.checked_add(26)?)? + u16at(at.checked_add(28)?)?; let d = b.get(from..from.checked_add(size)?)?;
        let d = match how { 0 => d.to_vec(), 8 => match miniz_oxide::inflate::decompress_to_vec_with_limit(d, left) { Ok(d) => d, Err(_) => continue }, _ => continue }; left = left.checked_sub(d.len())?; out.push((name, d));
    }
    Some(out)
}

// ---------------------------------------------------------------- readings

/// A letter without its tone mark.
pub(crate) fn plain(c: char) -> Option<char> { Some(match c { 'a'..='z' => c, 'A'..='Z' => c.to_ascii_lowercase(), 'ā' | 'á' | 'ǎ' | 'à' => 'a', 'ē' | 'é' | 'ě' | 'è' | 'ê' => 'e', 'ī' | 'í' | 'ǐ' | 'ì' => 'i', 'ō' | 'ó' | 'ǒ' | 'ò' => 'o', 'ū' | 'ú' | 'ǔ' | 'ù' => 'u', 'ü' | 'ǖ' | 'ǘ' | 'ǚ' | 'ǜ' => 'v', 'ń' | 'ň' | 'ǹ' => 'n', 'ḿ' => 'm', _ => return None }) }
/// Syllables as written, with the spellings that differ between programs evened out.
fn syllables(code: &str) -> Vec<String> {
    code.replace("u:", "v").split(|c: char| matches!(c, '\'' | ' ' | '|' | '-' | '_' | ';' | ':')).map(|s| s.chars().filter_map(plain).collect::<String>()).filter(|s| !s.is_empty()).map(|s| match s.as_str() {
        "lue" => "lve".into(), "nue" => "nve".into(), "jv" | "qv" | "xv" | "yv" => format!("{}u", &s[..1]), _ if s.len() > 2 && s.as_bytes()[1] == b'v' && matches!(s.as_bytes()[0], b'j' | b'q' | b'x' | b'y') => s.replacen('v', "u", 1), _ => s }).collect()
}

/// Works out how words are read that come without a reading, or with one that is not cut into syllables.
struct Reader<'a> { d: &'a ZhDict, chars: HashMap<u16, Vec<(u16, f32)>> }
impl<'a> Reader<'a> {
    fn new(d: &'a ZhDict) -> Self {
        let mut chars: HashMap<u16, Vec<(u16, f32)>> = HashMap::new();
        for n in d.children(0) { for w in d.node_words(n) { chars.entry(d.text(w)[0]).or_default().push((d.label(n), d.cost(w))); } }
        for v in chars.values_mut() { v.sort_by(|a, b| a.1.total_cmp(&b.1)); } Self { d, chars }
    }
    /// The readings of `t` as one word of the dictionary, and its cost.
    fn word(&self, t: &[u16]) -> Option<(Vec<u16>, f32)> {
        let mut at = vec![0u32]; for c in t { let r = self.chars.get(c)?; at = at.iter().flat_map(|&n| r.iter().flat_map(move |s| self.d.step(n, s.0, s.0 + 1))).collect(); if at.is_empty() { return None; } }
        at.into_iter().filter_map(|n| self.d.node_words(n).find(|&w| self.d.text(w) == t).map(|w| (n, self.d.cost(w)))).min_by(|a, b| a.1.total_cmp(&b.1)).map(|(n, c)| (self.d.node_key(n), c))
    }
    /// The likeliest way to cut `t` into words decides.
    fn read(&self, t: &[u16]) -> Option<Vec<u16>> {
        if t.is_empty() || t.len() > 40 { return None; }
        let mut best: Vec<(f32, Vec<u16>)> = vec![(0.0, vec![])];
        for j in 1..=t.len() {
            let mut b: Option<(f32, usize, Vec<u16>)> = None;
            for i in j.saturating_sub(6)..j { let Some((k, c)) = (if j - i == 1 { self.chars.get(&t[i]).map(|r| (vec![r[0].0], r[0].1)) } else { self.word(&t[i..j]) }) else { continue }; let v = best[i].0 + c; if b.as_ref().is_none_or(|b| v < b.0) { b = Some((v, i, k)); } }
            let (v, i, k) = b?; let mut key = best[i].1.clone(); key.extend(k); best.push((v, key));
        }
        best.pop().map(|b| b.1)
    }
    /// Readings of the characters that together spell `code`.
    fn spelled(&self, t: &[u16], code: &str) -> Option<Vec<u16>> {
        let Some((c, rest)) = t.split_first() else { return code.is_empty().then(Vec::new) };
        self.chars.get(c)?.iter().find_map(|r| { let left = code.strip_prefix(SYL[r.0 as usize])?; let mut k = vec![r.0]; k.extend(self.spelled(rest, left)?); Some(k) })
    }
}

fn hiragana(s: &str) -> String { s.chars().map(|c| if ('ァ'..='ヶ').contains(&c) { char::from_u32(c as u32 - 0x60).unwrap() } else { c }).collect() }
fn spell(k: &[u16]) -> String { k.iter().map(|&i| SYL[i as usize]).collect::<Vec<_>>().join(" ") }

/// Turn lines into entries: books first, then what was used and how often (in `weight`).
fn resolve(src: Source, known: &Known, bad: &mut usize) -> (Vec<Entry>, Vec<Entry>) {
    let rd = known.zh.as_ref().map(Reader::new); let (mut out, mut learn, mut odd) = (vec![], vec![], vec![]);
    let mut put = |r: &Row, kind: Kind, key: String| { let e = Entry { kind, key, text: r.text.clone(), weight: if r.uses > 0.0 { r.uses } else { r.weight } }; if r.uses > 0.0 { learn.push(e) } else { out.push(e) } };
    let han = |s: &str| -> Option<Vec<u16>> { s.chars().filter(|&c| text::is_han(c)).map(|c| u16::try_from(c as u32).ok()).collect() };
    let guess = |s: &str| -> Option<String> { let t = han(s)?; let k = rd.as_ref()?.read(&t)?; (k.len() <= MAX_SYL).then(|| spell(&k)) };
    let jp = names::Names::new(known, rd.as_ref()); let mut named = vec![];
    for mut r in src.rows {
        if r.lang == Some(Kind::Jp) { match jp.entry(&r.text, &r.code, &r.latin) { Some(e) => named.push(e), None => *bad += 1 } continue; }
        r.text = r.text.trim().to_string(); let n = r.text.chars().count();
        if n == 0 || n > if r.short { 300 } else { MAX_TEXT } || r.text.chars().any(char::is_control) { *bad += 1; continue; }
        let code = r.code.trim(); let kana = |s: &str| !s.is_empty() && s.chars().all(text::is_kana) && s.chars().count() <= 40;
        if kana(code) { put(&r, Kind::Ja, hiragana(code)); continue; }
        if r.lang == Some(Kind::Ja) && !code.is_empty() { *bad += 1; continue; }
        let hans = r.text.chars().filter(|&c| text::is_han(c)).count(); let latin = r.text.chars().any(|c| c.is_ascii_alphanumeric()); let kanas = r.text.chars().any(text::is_kana);
        if code.is_empty() {
            if hans > 0 && !kanas && !latin { match guess(&r.text) { Some(k) => put(&r, Kind::Zh, k), None => *bad += 1 } }
            else if hans == 0 && kana(&r.text) { let k = hiragana(&r.text); put(&r, Kind::Ja, k); }
            else if hans > 0 && !kanas {
                // 维生素C is typed as weishengsuc.
                let mut key = String::new(); let mut run = String::new(); let mut ok = true;
                for c in r.text.chars().chain(['\0']) { if text::is_han(c) { run.push(c); continue; } if !run.is_empty() { match guess(&run) { Some(k) => key.push_str(&k.replace(' ', "")), None => ok = false } run.clear(); } if c.is_ascii_alphabetic() { key.push(c.to_ascii_lowercase()); } else if c.is_ascii_digit() { ok = false; } }
                if ok && key.len() <= 48 { put(&r, Kind::Raw, key); } else { *bad += 1; }
            }
            else { let k = index::letters(&r.text); if hans == 0 && !kanas && k.len() >= 2 && k.len() <= 48 { put(&r, Kind::Raw, k); } else { *bad += 1; } }
            continue;
        }
        let syl = syllables(code); let joined = syl.concat();
        if hans > 0 && !latin && !kanas {
            if syl.len() == hans && hans <= MAX_SYL && syl.iter().all(|s| pinyin::id(s).is_some()) { put(&r, Kind::Zh, syl.join(" ")); continue; }
            if hans <= MAX_SYL { if let Some(k) = rd.as_ref().and_then(|rd| rd.spelled(&han(&r.text)?, &joined)) { put(&r, Kind::Zh, spell(&k)); continue; } }
            odd.push((r, joined)); continue;
        }
        if joined.len() >= 2 && joined.len() <= 48 && !code.bytes().any(|b| b.is_ascii_digit() && latin && hans > 0) { put(&r, Kind::Raw, joined); } else { *bad += 1; }
    }
    // Chinese words whose code is not how they are read. A few are phrases somebody made up a shortcut for; thousands are a
    // table for Wubi or the like, of which only the words are of use here.
    let table = odd.iter().filter(|x| !x.0.short).count() > 300;
    for (r, code) in odd { if r.short || !table { if code.len() >= 2 && code.len() <= 48 { put(&r, Kind::Raw, code); } else { *bad += 1; } } else { match guess(&r.text) { Some(k) => put(&r, Kind::Zh, k), None => *bad += 1 } } }
    out.extend(named); (out, learn)
}

// ---------------------------------------------------------------- files

fn write_new(path: &Path, f: impl FnOnce(&mut io::BufWriter<fs::File>) -> io::Result<()>) -> io::Result<()> {
    // Settings and keyboard may both be at it.
    static N: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0); let mine = format!("{}-", std::process::id()); let dir = path.parent().unwrap();
    for f in fs::read_dir(dir)?.flatten() { let n = f.file_name(); let n = n.to_string_lossy(); if n.ends_with(".tmp") && !n.starts_with(&mine) { let _ = fs::remove_file(f.path()); } }
    let tmp = dir.join(format!("{mine}{}.tmp", N.fetch_add(1, std::sync::atomic::Ordering::Relaxed))); { let mut w = io::BufWriter::new(fs::File::create(&tmp)?); f(&mut w)?; w.flush()?; w.get_ref().sync_data()?; } fs::rename(tmp, path)
}
/// First line: format, title and counts, the last kind behind the rest because it was the last to come, for the list in the settings. Then one word a line.
fn save(path: &Path, r: &Report, es: &[Entry]) -> io::Result<()> {
    write_new(path, |w| { writeln!(w, "{}\t{}\t{}\t{}\t{}\t{}\t{}", r.format, r.title, r.zh, r.ja, r.raw, r.known, r.jp)?; for e in es { writeln!(w, "{}\t{}\t{}\t{}", e.kind.tag(), e.key, e.text, e.weight)?; } Ok(()) })
}
fn parse(s: &str) -> impl Iterator<Item = Entry> + '_ { s.lines().filter_map(|l| { let mut f = l.split('\t'); Some(Entry { kind: Kind::of(f.next()?)?, key: f.next()?.into(), text: f.next()?.into(), weight: f.next()?.parse().ok()? }) }) }
pub fn open(path: &Path) -> io::Result<Vec<Entry>> { let s = fs::read_to_string(path)?; Ok(parse(s.split_once('\n').map_or("", |x| x.1)).collect()) }
fn first(path: &Path) -> String { let mut l = String::new(); let _ = fs::File::open(path).and_then(|f| io::BufRead::read_line(&mut io::BufReader::new(f), &mut l)); l }
fn tuned(path: &Path) -> bool { first(path).split('\t').next() == Some(TUNED) }
/// Whether there is anything Japanese in it to be found by its Chinese name.
fn names(path: &Path) -> bool { first(path).trim_end().split('\t').nth(6).is_some_and(|n| n != "0") }
/// Words that a book wants to rank higher, those of the dictionary among them, for `User::lift`. They go when the book does.
pub fn lifted(dir: &Path) -> Vec<Entry> { list(dir).iter().filter(|p| tuned(p)).filter_map(|p| open(p).ok()).flatten().filter(|e| e.weight > 0.0).collect() }
/// The books there are, latest first: id and what `import` said about it.
pub fn shelf(dir: &Path) -> Vec<Report> {
    let mut v: Vec<Report> = list(dir).iter().filter_map(|p| { let mut l = String::new(); io::BufRead::read_line(&mut io::BufReader::new(fs::File::open(p).ok()?), &mut l).ok()?; let f: Vec<&str> = l.trim_end().split('\t').collect(); let n = |i: usize| f.get(i).and_then(|x| x.parse().ok()).unwrap_or(0);
        Some(Report { id: p.file_stem()?.to_str()?.into(), format: f.first()?.to_string(), title: f.get(1)?.to_string(), zh: n(2), ja: n(3), raw: n(4), known: n(5), jp: n(6), ..Report::default() }) }).collect(); v.reverse(); v
}
/// Words somebody suggests, each with how it is to be typed, as far as that can be typed at all: characters with a reading they have, kana, or plain letters.
/// Unlike in a file, where it may be a shortcut, characters with any other code are a mistake.
pub fn check(known: &Known, rows: &[(&str, &str)]) -> Vec<Option<Entry>> {
    let rd = known.zh.as_ref().map(Reader::new);
    rows.iter().map(|&(text, code)| {
        let text = text.trim(); let code = code.trim(); let n = text.chars().count(); if n == 0 || n > MAX_TEXT || text.chars().any(char::is_control) || code.is_empty() || code.len() > 120 { return None; } let e = |kind, key| Some(Entry { kind, key, text: text.into(), weight: 0.0 });
        if code.chars().all(text::is_kana) && code.chars().count() <= 40 { return e(Kind::Ja, hiragana(code)); }
        let syl = syllables(code); let joined = syl.concat(); if !joined.bytes().all(|b| b.is_ascii_lowercase()) || code.bytes().any(|b| b.is_ascii_digit()) { return None; }
        if text.chars().all(text::is_han) {
            if n > MAX_SYL { return None; } let t: Vec<u16> = text.chars().map(|c| u16::try_from(c as u32).ok()).collect::<Option<_>>()?; let rd = rd.as_ref()?;
            if let Some(k) = rd.spelled(&t, &joined) { return e(Kind::Zh, spell(&k)); }
            // A rare character, of which nobody here knows how it is read.
            return if t.iter().any(|c| !rd.chars.contains_key(c)) && syl.len() == n && syl.iter().all(|s| pinyin::id(s).is_some()) { e(Kind::Zh, syl.join(" ")) } else { None };
        }
        if (2..=48).contains(&joined.len()) { e(Kind::Raw, joined) } else { None }
    }).collect()
}
/// The same for something Japanese that is to be found while typing Chinese. Of each: how it is written, what it is called in Chinese, and Latin letters, with `|` in between.
/// Names that cannot be typed are left out.
pub fn check_names(known: &Known, rows: &[[&str; 3]]) -> Vec<Option<Entry>> { let rd = known.zh.as_ref().map(Reader::new); let n = names::Names::new(known, rd.as_ref()); rows.iter().map(|[f, zh, latin]| n.entry(f, zh, latin)).collect() }
/// A book made here. Returns its id.
pub fn make(dir: &Path, known: &Known, format: &str, title: &str, es: &[Entry]) -> io::Result<String> {
    let at = books(dir); fs::create_dir_all(&at)?; let n = |k| es.iter().filter(|e| e.kind == k).count(); let r = Report { format: format.into(), title: clean(title), zh: n(Kind::Zh), ja: n(Kind::Ja), raw: n(Kind::Raw), jp: n(Kind::Jp), known: es.iter().filter(|e| known.has(e)).count(), ..Report::default() };
    let id = fresh(&at); save(&at.join(format!("{id}.book")), &r, es)?; Ok(id)
}
/// Which of these come with the app, in either kind of Chinese.
pub fn shipped(known: &Known, es: &[Entry]) -> Vec<bool> { es.iter().map(|e| known.has(e) || e.kind == Kind::Zh && known.hant.as_ref().is_some_and(|d| zh_key(&e.key).is_some_and(|k| d.find(&k, &e.text).is_some()))).collect() }
/// Which of these are words that come with the app, but are read in another way there.
pub fn misread(known: &Known, es: &[Entry]) -> Vec<bool> {
    let rd = std::cell::LazyCell::new(|| known.zh.iter().chain(&known.hant).map(Reader::new).collect::<Vec<_>>());
    shipped(known, es).into_iter().zip(es).map(|(s, e)| !s && e.kind == Kind::Zh && e.text.encode_utf16().count() == e.text.chars().count() && { let t: Vec<u16> = e.text.encode_utf16().collect(); rd.iter().any(|r| r.word(&t).is_some()) }).collect()
}
/// Has the engine learn words as if they had been used this often, the next time it looks.
pub fn teach(dir: &Path, es: &[Entry]) -> io::Result<()> { let at = books(dir); fs::create_dir_all(&at)?; queue(&at, es) }
pub fn lines(s: &str) -> Vec<Entry> { parse(s).collect() }
/// Make the indexes that are missing or old, so that the keyboard does not have to.
pub fn prepare(dir: &Path, known: &Known) { for d in known.zh.iter().chain(&known.hant) { index::chinese(dir, d); } if let Some(d) = &known.ja { index::japanese(dir, d); } index::Letters::load(dir); index::japan(dir); }
/// Books in the order they came.
fn list(dir: &Path) -> Vec<PathBuf> { let mut v: Vec<PathBuf> = fs::read_dir(books(dir)).into_iter().flatten().flatten().map(|e| e.path()).filter(|p| p.extension().is_some_and(|e| e == "book")).collect(); v.sort(); v }

/// Used words wait in a file until the engine takes them in: it may be typing right now, and only it writes what it learned.
fn queue(at: &Path, es: &[Entry]) -> io::Result<()> { for (k, name) in Kind::ALL.map(|k| (k, k.tag())).into_iter().chain([(Kind::Zh, HANT)]) { let v: Vec<&Entry> = es.iter().filter(|e| e.kind == k).collect(); if v.is_empty() { continue; } let mut f = fs::File::options().create(true).append(true).open(at.join(format!("{name}.used")))?; f.write_all(v.iter().map(|e| format!("{}\t{}\t{}\t{}\n", k.tag(), e.key, e.text, e.weight)).collect::<String>().as_bytes())?; } Ok(()) }
pub fn take_queue(dir: &Path, k: Kind) -> Vec<Entry> { take(dir, k.tag()) }
/// The Chinese ones once more, for the traditional dictionary, which may be loaded much later or never.
pub fn take_hant(dir: &Path) -> Vec<Entry> { take(dir, HANT) }
const HANT: &str = "hant";
fn take(dir: &Path, name: &str) -> Vec<Entry> { let p = books(dir).join(format!("{name}.used")); let Ok(s) = fs::read_to_string(&p) else { return vec![] }; let _ = fs::remove_file(p); parse(&s).collect() }
/// Key units the way the engine's own table has them.
pub fn units(k: Kind, key: &str) -> Option<Vec<u16>> { match k { Kind::Zh => zh_key(key), Kind::Ja => Some(crate::ja::key_units(&key.chars().collect::<Vec<_>>())), Kind::Raw => Some(key.encode_utf16().collect()), Kind::Jp => None } }
