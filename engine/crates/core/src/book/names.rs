//! Words as they are written in Japan, each with what it is called in Chinese and how it is typed in Latin letters. They lead to the Japanese
//! while Chinese is typed, just like those that come with the app, see `japan`.
//!
//! In a book, the key of such an entry is `鱼韵(yu yun)|~名取(ming qu)/natori|~sakana`, and its text has all ways of writing it, `|` in between.
//! `~`: comes after the Chinese; `!`, only for Latin letters: before it, although it is common pinyin.
use super::{hiragana, spell, syllables, text::{is_han, is_kana}, Entry, Kind, Known, Reader};
use crate::{japan::{canon, romaji, Japan}, pinyin, zhdict::ZhDict};
use std::{cell::OnceCell, collections::HashSet};

/// What a file begins with that has them: ways of writing, Chinese names, Latin letters, with tabs in between.
pub(super) const HEAD: &str = "# Typemore Japanese";
pub(super) const TITLE: &str = "# title:";
/// A Chinese word this common keeps its place when something Japanese is spelled the same. The same number as in the tool that makes the app's own list.
const COMMON: f32 = 13.0;
const MAX_FORMS: usize = 8; const MAX_SAID: usize = 20;

/// The pinyin of common words, in the spelling of `canon`.
fn common(d: &ZhDict) -> HashSet<String> { (0..d.words() as u32).filter(|&w| d.cost(w) < COMMON && d.text(w).len() > 1).map(|w| canon(&spell(&d.key_of(w)).replace(' ', ""))).collect() }
fn sound(k: &str) -> String { if k.is_ascii() { canon(k) } else { romaji(k) } }
fn split(s: &str) -> impl Iterator<Item = &str> { s.split(['|', '｜']).map(str::trim).filter(|x| !x.is_empty()) }

pub(super) struct Names<'a> { known: &'a Known, rd: Option<&'a Reader<'a>>, common: OnceCell<HashSet<String>> }
impl<'a> Names<'a> {
    pub fn new(known: &'a Known, rd: Option<&'a Reader<'a>>) -> Self { Self { known, rd, common: OnceCell::new() } }
    /// One of the Chinese names: whether it has another use as well, in simplified characters, and how it is read.
    fn said(&self, s: &str) -> Option<String> {
        if s.starts_with('-') { return None; } let second = s.starts_with('~'); let s = s.trim_start_matches(['~', '!']);
        let (w, code) = s.split_once(['(', '（']).map_or((s, ""), |(w, c)| (w.trim(), c.trim_end_matches([')', '）'])));
        let w = self.known.hant.as_ref().map_or(w.into(), |d| d.folded(w)); let n = w.chars().count(); if !(2..=MAX_SAID).contains(&n) || !w.chars().all(is_han) { return None; }
        let t: Vec<u16> = w.chars().map(|c| u16::try_from(c as u32).ok()).collect::<Option<_>>()?; let syl = syllables(code);
        let key = if code.is_empty() { spell(&self.rd?.read(&t)?) } else if syl.len() == n && syl.iter().all(|s| pinyin::id(s).is_some()) { syl.join(" ") } else { spell(&self.rd?.spelled(&t, &syl.concat())?) };
        Some(format!("{}{w}({key})", if second { "~" } else { "" }))
    }
    /// None if there is no way to type it.
    pub fn entry(&self, forms: &str, zh: &str, latin: &str) -> Option<Entry> {
        let mut f: Vec<&str> = vec![]; for x in split(forms) { if x.chars().count() <= super::MAX_TEXT && !x.chars().any(char::is_control) && !f.contains(&x) && f.len() < MAX_FORMS { f.push(x); } } if f.is_empty() { return None; }
        let mut said: Vec<String> = vec![]; for s in split(zh).filter_map(|s| self.said(s)) { let bare = |s: &str| s.trim_start_matches('~').to_string(); if !said.iter().any(|x| bare(x) == bare(&s)) { said.push(s); } }
        // Kana and Latin letters say themselves how they are typed.
        let own = f.iter().filter_map(|x| {
            if x.chars().all(|c| is_kana(c) || c == '・') { return Some(hiragana(&x.replace('・', ""))); }
            if x.is_ascii() && !x.bytes().any(|b| b.is_ascii_digit()) { return Some(super::index::letters(x)); } None });
        let mut keys: Vec<(String, String, u8)> = vec![];
        for k in split(latin).map(str::to_string).chain(own) {
            let how = match k.as_bytes()[..] { [b'!', ..] => 2, [b'~', ..] => 1, _ => 0 }; let k: String = k.trim_start_matches(['~', '!']).chars().filter(|c| !matches!(c, ' ' | '-' | '\'' | '.')).flat_map(char::to_lowercase).collect();
            if !k.chars().all(|c| c.is_ascii_lowercase()) && !k.chars().all(is_kana) { continue; } let s = sound(&k); if s.len() < 3 && k.len() < 3 || s.len() < 2 || k.len() > 60 { continue; }
            match keys.iter_mut().find(|x| x.1 == s) { Some(x) => x.2 = x.2.max(how), None => keys.push((k, s, how)) }
        }
        if said.is_empty() && keys.is_empty() { return None; }
        for k in keys.iter_mut().filter(|k| k.2 == 0) { if self.known.zh.as_ref().is_some_and(|d| self.common.get_or_init(|| common(d)).contains(&k.1)) { k.2 = 1; } }
        let keys: Vec<String> = keys.into_iter().map(|(k, _, how)| format!("{}{k}", ["", "~", "!"][how as usize])).collect();
        Some(Entry { kind: Kind::Jp, key: format!("{}/{}", said.join("|"), keys.join("|")), text: f.join("|"), weight: 0.0 })
    }
}

/// The two halves of a key.
pub(super) fn halves(key: &str) -> (&str, &str) { key.split_once('/').unwrap_or((key, "")) }
/// The Chinese names of a key, how each is read, and whether it comes after the Chinese.
pub(super) fn chinese(key: &str) -> impl Iterator<Item = (&str, &str, bool)> { halves(key).0.split('|').filter_map(|s| { let (w, k) = s.trim_start_matches('~').strip_suffix(')')?.split_once('(')?; Some((w, k, s.starts_with('~'))) }) }
fn latin(key: &str) -> impl Iterator<Item = &str> { halves(key).1.split('|').filter(|k| !k.is_empty()) }
/// All of it leads to the same word already.
pub(super) fn has(j: &Japan, e: &Entry) -> bool {
    let Some(form) = e.text.split('|').next() else { return false }; let there = |x: (u32, bool)| j.forms(x.0).any(|f| f == form);
    chinese(&e.key).all(|(w, ..)| j.chinese(&w.encode_utf16().collect::<Vec<_>>()).any(there)) && latin(&e.key).all(|k| j.latin(&sound(k.trim_start_matches(['~', '!']))).any(there))
}
pub(super) fn built(e: &Entry) -> crate::japan::build::Entry {
    crate::japan::build::Entry { forms: e.text.split('|').map(Into::into).collect(), rank: e.weight.clamp(0.0, 2.0) as u8, zh: chinese(&e.key).map(|(w, _, second)| (w.into(), second)).collect(), keys: latin(&e.key).map(|k| k.trim_start_matches('!').into()).collect() }
}
/// A line of a file that begins with `HEAD`.
pub(super) fn line(e: &Entry) -> String { let (zh, latin) = halves(&e.key); format!("{}\t{zh}\t{latin}\n", e.text) }
