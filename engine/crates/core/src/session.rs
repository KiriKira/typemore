//! One object the host talks to: routes keys to the active language, mixes English and dates into
//! Chinese candidates, and serialises results into a flat UTF-16 buffer (no per-candidate objects).
use crate::{bin::Container, book::{self, index::{self, Letters}, Entry, Kind}, en::{En, EnDict}, ja::Ja, jadict::JaDict, japan::{Japan, Taste}, pinyin::Scheme, store::{self, Store}, user::{User, NONE}, zh::Zh, zhuyin, zhdict::ZhDict};
use std::{collections::HashSet, io, path::{Path, PathBuf}, sync::Arc, time::{SystemTime, UNIX_EPOCH}};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Lang { Zh, En, Ja, /** Chinese again, with words written in traditional characters. */ Hant }
impl Lang { pub fn from_u8(v: u8) -> Self { match v { 1 => Self::En, 2 => Self::Ja, 3 => Self::Hant, _ => Self::Zh } } }

/// Where the words learned are kept: Chinese, English, Japanese, traditional Chinese.
const FILES: [&str; 4] = ["zh.user", "en.user", "ja.user", "hant.user"];
/// Which names are wanted the Japanese way, in either Chinese.
const TASTE: [&str; 2] = ["zh.jp", "hant.jp"];

pub struct Session {
    /// The Chinese that is typed now, or was last. The other one, if it was ever used, waits in `spare`; `hant` says which is which.
    pub zh: Option<Zh>, spare: Option<Zh>, hant: bool, pub en: Option<En>, pub ja: Option<Ja>, lang: Lang, dir: PathBuf,
    pub tz_minutes: i32, pub mix_english: bool, commit: String, now: Option<i64>, pack: Option<Container>, japan: Option<Arc<Japan>>, letters: Option<Arc<Letters>>, /** Shortcuts for something in simplified characters, which are not offered among traditional ones. */ unfit: HashSet<String>, pub keys: crate::glide::Keys, /** How much higher than wide a key is, 0 if nobody said. */ pub high: f32, /** How the letters of strokes lie around them. */ pub habit: crate::glide::Habit, /** How the hand moves that draws them. */ pub manner: crate::glide::Manner, /** What was seen of them in strokes since the host last took it: letter, right, down, and the rest. See `glide::trace`. */ pub traced: (Vec<(u8, f32, f32)>, crate::glide::Moves), store: Store,
    /// Tell the host what the characters may be read as, one after the other; only looked up while somebody is looking at it.
    pub firsts: bool,
}

fn civil(days: i64) -> (i64, u32, u32) { let z = days + 719468; let era = z.div_euclid(146097); let doe = z.rem_euclid(146097); let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365; let doy = doe - (365 * yoe + yoe / 4 - yoe / 100); let mp = (5 * doy + 2) / 153; let m = if mp < 10 { mp + 3 } else { mp - 9 }; (yoe + era * 400 + (m <= 2) as i64, m as u32, (doy - (153 * mp + 2) / 5 + 1) as u32) }

impl Session {
    pub fn new(dir: &Path) -> Self { Self { zh: None, spare: None, hant: false, en: None, ja: None, lang: Lang::Zh, dir: dir.to_path_buf(), tz_minutes: 0, mix_english: true, commit: String::new(), now: None, pack: None, japan: None, letters: None, unfit: HashSet::new(), keys: crate::glide::qwerty(), high: 0.0, habit: Default::default(), manner: Default::default(), traced: Default::default(), store: Store::default(), firsts: false } }
    fn path(&self, n: &str) -> PathBuf { self.dir.join(n) }
    /// Extra Chinese words from a file of their own. Takes effect when Chinese is loaded, so call it first.
    pub fn add_pack(&mut self, c: Container) { self.pack = Some(c); }
    /// Names as they are written in Japan, offered while typing Chinese. Without them everything else still works.
    pub fn add_japan(&mut self, c: Container) -> io::Result<()> { let mut j = Japan::new(c)?; j.set_book(index::japan(&self.dir)); let j = Arc::new(j); for z in self.chinese() { z.clear(); z.japan = Some(j.clone()); } self.japan = Some(j); Ok(()) }
    /// Every Chinese there is.
    pub fn chinese(&mut self) -> impl Iterator<Item = &mut Zh> { self.zh.iter_mut().chain(self.spare.iter_mut()) }
    /// How the simplified and the traditional one are typed. Those who write the latter may do so in zhuyin.
    pub fn configure(&mut self, scheme: Scheme, hant: Scheme, fuzzy: u32, typos: bool) { for (z, s) in self.both().into_iter().zip([scheme, hant]) { if let Some(z) = z { z.configure(s, fuzzy, typos); } } }
    pub fn chinese_of(&self, l: Lang) -> Option<&Zh> { if self.hant == (l == Lang::Hant) { self.zh.as_ref() } else { self.spare.as_ref() } }
    /// The simplified and the traditional one.
    fn both(&mut self) -> [&mut Option<Zh>; 2] { if self.hant { [&mut self.spare, &mut self.zh] } else { [&mut self.zh, &mut self.spare] } }
    pub fn load(&mut self, lang: Lang, c: Container) -> io::Result<()> {
        match lang {
            Lang::Zh | Lang::Hant => { let n = (lang == Lang::Hant) as usize; let mut d = ZhDict::new(c)?; if let Some(p) = self.pack.take_if(|_| n == 0) { let _ = d.set_pack(p); } let b = index::chinese(&self.dir, &d); d.set_book(b); let d = Arc::new(d); let mut u = store::load(&self.path(FILES[n * 3]), d.build_id(), |k, t| d.find(k, t).unwrap_or(NONE)); if n == 1 { let simplified = d.simplified(); u.retain(|t| !simplified(t)); } let mut z = Zh::new(d, u); z.japan = self.japan.clone(); z.taste = Taste::load(&store::current(&self.path(TASTE[n]))); *self.both()[n] = Some(z); }
            Lang::En => { let d = Arc::new(EnDict::new(c)?); let u = store::load(&self.path(FILES[1]), d.build_id(), |_, t| d.find(t).unwrap_or(NONE)); self.en = Some(En::new(d, u)); }
            Lang::Ja => { let mut d = JaDict::new(c)?; let b = index::japanese(&self.dir, &d); d.set_book(b); let d = Arc::new(d); let u = store::load(&self.path(FILES[2]), d.build_id(), |k, t| { let k: Vec<char> = k.iter().map(|&x| crate::ja::unit_char(x)).collect(); d.find(&k, t).unwrap_or(NONE) }); self.ja = Some(Ja::new(d, u)); }
        }
        if self.letters.is_none() { self.letters = Letters::load(&self.dir).map(Arc::new); }
        self.take_in(); Ok(())
    }
    /// Give words their place that were imported since: those with a count among the learned ones, where they wait for their language to be loaded.
    fn take_in(&mut self) {
        // Japanese has some of the simplified characters as well, along with others that give it away.
        self.unfit = match (self.chinese_of(Lang::Hant), &self.letters) { (Some(z), Some(l)) => { let d = z.dict(); let simplified = d.simplified(); l.texts().filter(|t| !t.is_ascii() && !t.chars().any(|c| ('ぁ'..='ヿ').contains(&c)) && d.folded(t) == *t && simplified(t)).map(String::from).collect() } _ => HashSet::new() };
        let dir = self.dir.clone(); let lifted = book::lifted(&dir); let of = |k: Kind| lifted.iter().filter(|e| e.kind == k).cloned().collect::<Vec<_>>();
        for (n, z) in self.both().into_iter().enumerate() {
            let Some(z) = z else { continue }; let d = z.dict().clone(); let writes = d.writes(); let q = if n == 0 { book::take_queue(&dir, Kind::Zh) } else { book::take_hant(&dir) };
            let own = |q: Vec<Entry>| -> Vec<_> { q.into_iter().filter(|e| writes(&e.text)).filter_map(|e| { let k = book::units(Kind::Zh, &e.key)?; let id = d.find(&k, &e.text).unwrap_or(NONE); Some((k, e.text, id, e.weight)) }).collect() };
            if !q.is_empty() { z.user.merge(own(q)); } z.user.lift(own(of(Kind::Zh)));
        }
        if let Some(j) = &mut self.ja {
            let d = j.dict().clone(); let q = book::take_queue(&dir, Kind::Ja); let own = |q: Vec<Entry>| -> Vec<_> { q.into_iter().filter_map(|e| { let id = d.find(&e.key.chars().collect::<Vec<_>>(), &e.text).unwrap_or(NONE); Some((book::units(Kind::Ja, &e.key)?, e.text, id, e.weight)) }).collect() };
            if !q.is_empty() { j.user.merge(own(q)); } j.user.lift(own(of(Kind::Ja)));
        }
        if let Some(n) = &mut self.en {
            n.book = self.letters.clone(); let d = n.dict().clone(); let q = book::take_queue(&dir, Kind::Raw); let own = |q: Vec<Entry>| -> Vec<_> { q.into_iter().filter_map(|e| { let id = d.find(&e.text).unwrap_or(NONE); Some((book::units(Kind::Raw, &e.text.to_lowercase())?, e.text, id, e.weight)) }).collect() };
            if !q.is_empty() { n.user.merge(own(q)); } n.user.lift(own(of(Kind::Raw)));
        }
    }
    /// Files were imported or deleted.
    pub fn books_changed(&mut self) {
        self.reset(); let dir = self.dir.clone(); if let Some(e) = &mut self.en { e.committed_other(); } for z in self.chinese() { z.set_book(|d| index::chinese(&dir, d)); } if let Some(j) = &mut self.ja { j.set_book(|d| index::japanese(&dir, d)); }
        if let Some(mut j) = self.japan.take() { for z in self.chinese() { z.japan = None; } if let Some(j) = Arc::get_mut(&mut j) { j.set_book(index::japan(&dir)); } for z in self.chinese() { z.japan = Some(j.clone()); } self.japan = Some(j); }
        self.letters = Letters::load(&dir).map(Arc::new); self.take_in(); self.reset();
    }
    pub fn loaded(&self, l: Lang) -> bool { match l { Lang::En => self.en.is_some(), Lang::Ja => self.ja.is_some(), _ => self.chinese_of(l).is_some() } }
    /// Everything learned, with the id of the dictionary it refers to, in the order of `FILES`.
    fn learned(&mut self) -> [Option<(&mut User, u32)>; 4] {
        let [zh, hant] = if self.hant { [&mut self.spare, &mut self.zh] } else { [&mut self.zh, &mut self.spare] }.map(|z| z.as_mut().map(|z| { let id = z.dict().build_id(); (&mut z.user, id) }));
        [zh, self.en.as_mut().map(|z| { let id = z.dict().build_id(); (&mut z.user, id) }), self.ja.as_mut().map(|z| { let id = z.dict().build_id(); (&mut z.user, id) }), hant]
    }
    /// What could not be written is still to be saved.
    fn retry(&mut self) -> io::Result<()> { let mut r = Ok(()); for (n, e) in self.store.failed() { if n >= FILES.len() { if let Some(z) = self.both()[n - FILES.len()] { z.taste.touch(); } } else if let Some((u, _)) = &mut self.learned()[n] { u.touch(); } r = Err(e); } r }
    /// Have everything new written while typing goes on.
    pub fn save_soon(&mut self) {
        let _ = self.retry(); let p = FILES.map(|n| self.path(n)); let b = self.learned().map(|u| u.filter(|u| u.0.is_dirty()).map(|(u, id)| u.image(id)));
        for (n, (p, b)) in p.into_iter().zip(b).enumerate() { if let Some(b) = b { self.store.write(n, p, b, true); } }
        let p = TASTE.map(|n| self.path(n)); let b = self.both().map(|z| z.as_mut().filter(|z| z.taste.is_dirty()).map(|z| z.taste.image()));
        for (n, (p, b)) in p.into_iter().zip(b).enumerate() { if let Some(b) = b { self.store.write(FILES.len() + n, p, b, false); } }
    }
    /// Everything is on disk once this returns.
    pub fn save(&mut self) -> io::Result<()> { self.save_soon(); self.store.wait(); self.retry() }
    pub fn clear_learned(&mut self) { self.store.wait(); for n in FILES.into_iter().chain(TASTE) { store::erase(&self.path(n)); } for k in Kind::ALL { book::take_queue(&self.dir, k); } book::take_hant(&self.dir); for z in self.chinese() { z.clear(); z.user.clear(); z.taste.clear(); z.forget_context(); } if let Some(e) = &mut self.en { e.committed_other(); e.user.clear(); } if let Some(j) = &mut self.ja { j.clear(); j.user.clear(); j.forget_context(); } self.take_in(); }
    pub fn set_learning(&mut self, on: bool) { for z in self.chinese() { z.learn = on; } if let Some(z) = &mut self.en { z.learn = on; } if let Some(z) = &mut self.ja { z.learn = on; } }
    pub fn set_predict(&mut self, on: bool) { for z in self.chinese() { z.predict = on; } if let Some(z) = &mut self.en { z.predict = on; } if let Some(z) = &mut self.ja { z.predict = on; } }
    pub fn lang(&self) -> Lang { if self.lang == Lang::Zh && self.hant { Lang::Hant } else { self.lang } }
    /// Everywhere else `self.lang` is `Zh` for either Chinese.
    pub fn set_lang(&mut self, l: Lang) {
        self.reset(); let hant = l == Lang::Hant; self.lang = if hant { Lang::Zh } else { l };
        if self.lang == Lang::Zh && hant != self.hant { std::mem::swap(&mut self.zh, &mut self.spare); self.hant = hant; }
    }

    pub fn is_composing(&self) -> bool { match self.lang { Lang::Zh | Lang::Hant => self.zh.as_ref().is_some_and(Zh::is_composing), Lang::En => self.en.as_ref().is_some_and(En::is_composing), Lang::Ja => self.ja.as_ref().is_some_and(Ja::is_composing) } }

    /// The keyboard was hidden: stop occupying memory, keep everything learned.
    pub fn release(&mut self) { for z in self.chinese() { z.rest(); z.dict().release(); } if let Some(j) = &self.japan { j.release(); } if let Some(e) = &mut self.en { e.rest(); e.dict().release(); } if let Some(j) = &self.ja { j.dict().release(); } }
    /// Returns false when the key is not something the engine composes with.
    pub fn key(&mut self, c: char, near: &[(u8, f32)]) -> bool {
        match self.lang {
            Lang::Zh | Lang::Hant => { let Some(z) = &mut self.zh else { return false };
                if z.scheme() == Scheme::Zhuyin && c != '\'' {
                    let Some(b) = zhuyin::byte(c) else { return false };
                    // A tone belongs to a syllable; a second one takes the place of the first.
                    if zhuyin::is_tone(b) { match z.before() { None => return true, Some(l) if zhuyin::is_tone(l) => { z.backspace(); } _ => {} } }
                    z.push(b, near); return true;
                }
                let ok = c.is_ascii_lowercase() || (c == '\'' && z.is_composing()) || (c == ';' && z.is_composing() && matches!(z.scheme(), Scheme::Mspy | Scheme::Sogou)) || (z.scheme() == Scheme::T9 && ('2'..='9').contains(&c));
                if !ok { return false; } z.set_english(self.en.as_ref().filter(|_| self.mix_english).map(|e| e.dict())); z.push(c as u8, near); self.mix(); true }
            Lang::En => { let Some(e) = &mut self.en else { return false }; if !(e.address() || c.is_alphabetic() || (c == '\'' && e.is_composing())) { return false; } e.push(c, near) }
            Lang::Ja => { let Some(j) = &mut self.ja else { return false }; let ok = c.is_ascii_lowercase() || ('ぁ'..='ー').contains(&c) || (j.is_composing() && (c == '-' || c == '\'' || c.is_ascii_digit())); if !ok { return false; } j.push(c); self.dates_ja(); true }
        }
    }
    /// Path in key units (1.0 = one key wide / one row high), same space as `keys`.
    pub fn glide(&mut self, path: &[(f32, f32)], caps: bool) -> bool { self.glide_timed(path, &[], caps) }
    /// `ms`: when each point was reached.
    pub fn glide_timed(&mut self, path: &[(f32, f32)], ms: &[f32], caps: bool) -> bool { let (k, high, manner) = (self.habit.applied(&self.keys), self.high, self.habit.manner(&self.manner)); match self.lang { Lang::Zh | Lang::Hant => self.zh.as_mut().is_some_and(|z| { z.set_hand(high, manner, ms); z.glide(path, &k) }), Lang::En => self.en.as_mut().is_some_and(|e| { e.set_hand(high, manner, ms); e.glide(path, &k, caps) }), Lang::Ja => false } }
    /// Finger lifted: the next stroke is a new word.
    pub fn end_glide(&mut self) { if let Some(z) = &mut self.zh { z.end_glide(); } }
    fn mix(&mut self) {
        // Whoever says how a character is read means pinyin.
        if self.zh.as_ref().is_some_and(|z| !z.told().is_empty()) { return; }
        let english = self.mix_words(); let Some(z) = &mut self.zh else { return };
        if z.japanese == 0 || !z.scheme().is_latin() || z.count() == 0 { return; } let (strain, cost, named) = (z.strain(), z.best_cost(), z.leads_with_name()); let forced = strain >= 3.4;
        let liked = z.liked_english(z.input()).is_some_and(|x| x.1 > 0); if self.japan.is_some() && !named && (forced || cost >= 20.0) { z.guess_names(1 + liked as usize); }
        // Anything else in romaji, 食べたい for tabetai: when pinyin makes little sense of it, the Japanese engine is asked.
        let s = String::from_utf8_lossy(z.input()).into_owned(); if s.len() < 4 + z.scheme().is_double() as usize || s.contains('\'') || !forced && cost < 13.0 { return; }
        let Some((v, c)) = self.ja.as_mut().and_then(|j| j.hear(&s)) else { return };
        // 我在渋谷 would be some kind of Japanese as well.
        let c = c + if !named && z.has_name() { 3.0 } else { 0.0 }; if c > 20.0 && named { return; }
        let mut at = if c + if forced { 1.0 } else { 5.0 } < cost && !named { 0 } else if c < cost + if forced { 5.0 } else { -1.0 } { 1 } else { return };
        // A common English word is more likely meant than が目 for game.
        if let Some(i) = english.and_then(|e| (0..z.count().min(8)).find(|&i| z.text(i).as_deref() == Some(&e))) { at = at.max(i + 1); }
        // Where pinyin does make sense of it, 会員 for caiyin would be taken for simplified Chinese.
        let (d, clean) = (z.dict().clone(), z.is_pinyin()); for t in v.into_iter().filter(|t| !clean || !d.looks_simplified(t)).take(if at == 0 { 3 } else { 1 }) { if let Some(i) = z.insert_ja(at, t) { at = i + 1; } }
    }
    /// @return the common English word that this is, if any
    fn mix_words(&mut self) -> Option<String> {
        let z = self.zh.as_mut()?; if !z.scheme().is_latin() { return None; }
        let s: String = z.input().iter().map(|&c| c as char).collect();
        if let Some(v) = Self::date_words(&s, self.now.unwrap_or_else(|| SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64)) + self.tz_minutes as i64 * 60, false) { for (i, t) in v.into_iter().enumerate() { z.insert_extra(3 + i, if self.hant { t.replace('点', "點") } else { t }); } }
        let mut own = 0;
        if let Some(l) = self.letters.as_ref().filter(|_| s.len() >= 2 && !s.contains('\'')) {
            // Somebody who has a shortcut for this wants it now; an imported English word waits its turn like the others.
            let forced = z.strain() >= 3.4; for (t, _) in l.exact(&s).filter(|x| !self.hant || !self.unfit.contains(x.0)).take(4) { if t.is_ascii() { if self.mix_english { z.insert_extra(if forced { 1 } else { 3 } + own, t.into()); } } else { z.insert_extra(!forced as usize + own, t.into()); own += 1; } }
        }
        let e = self.en.as_ref()?; if !self.mix_english || s.len() < 2 || s.contains('\'') || z.scheme() != Scheme::Full && s.len() < 3 { return None; } let mut common = None;
        let strain = z.strain(); let forced = strain >= 3.4; let mut at = own + if forced { 1 } else { 3 };
        let named = z.leads_with_name();
        // A clean syllable is pinyin unless the English word is really common.
        for (t, cost, exact) in e.dict().prefix(&s, if forced { 3 } else { 1 }) {
            if z.user.is_blocked(&t) { continue; }
            if exact { if !forced && cost > if strain < 0.1 { 11.0 } else { 17.0 } { continue; } let clearly = strain >= 7.0 || (forced && cost < 11.0 && s.len() >= 4 && !(named && t.starts_with(|c: char| c.is_uppercase()))); if cost < 11.0 && s.len() >= 4 { common = Some(t.clone()); } z.insert_extra(if clearly { 0 } else { at }, t); at += 1; }
            else if forced && s.len() >= 3 && cost < 16.0 { z.insert_extra(at, t); at += 1; }
        }
        // Chosen once it comes second, chosen again it comes first, until something behind it is chosen.
        match z.liked_english(s.as_bytes()).map(|(t, n)| (t.to_string(), n)) { Some((t, n)) if n > 0 && !e.user.is_blocked(&t) => { z.lead_english((n < 2) as usize, t.clone()); return Some(t); } Some((_, n)) if n < 0 => z.hold_english(), _ => {} }
        common
    }
    fn dates_ja(&mut self) { let Some(j) = &mut self.ja else { return }; let r = j.reading(); let now = self.now.unwrap_or_else(|| SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64)) + self.tz_minutes as i64 * 60; if let Some(v) = Self::date_words(&r, now, true) { for (i, t) in v.into_iter().enumerate() { j.insert_extra(2 + i, t); } } }
    fn date_words(s: &str, local: i64, ja: bool) -> Option<Vec<String>> {
        let day = match s { "riqi" | "jintian" | "きょう" | "ひづけ" => 0, "mingtian" | "あした" | "あす" => 1, "houtian" | "あさって" => 2, "zuotian" | "きのう" => -1, "xingqi" | "xingqiji" => 10, "shijian" | "xianzai" | "いま" | "じこく" => 20, _ => return None };
        let days = local.div_euclid(86400); let sec = local.rem_euclid(86400); let (h, m) = (sec / 3600, sec % 3600 / 60);
        if day == 20 { return Some(if ja { vec![format!("{h}時{m}分"), format!("{h:02}:{m:02}")] } else { vec![format!("{h:02}:{m:02}"), format!("{h}点{m}分")] }); }
        let d = days + if day == 10 { 0 } else { day }; let w = (d + 4).rem_euclid(7) as usize;
        if day == 10 { return Some(vec![format!("星期{}", ["日", "一", "二", "三", "四", "五", "六"][w])]); }
        let (y, mo, da) = civil(d); let mut v = vec![format!("{mo}月{da}日"), format!("{y}-{mo:02}-{da:02}")]; if ja { v[1] = format!("{y}/{mo:02}/{da:02}"); v.push(format!("{mo}月{da}日({})", ["日", "月", "火", "水", "木", "金", "土"][w])); } else { v.insert(1, format!("{y}年{mo}月{da}日")); } Some(v)
    }

    pub fn backspace(&mut self) -> bool { let r = match self.lang { Lang::Zh | Lang::Hant => self.zh.as_mut().is_some_and(|z| z.is_composing() && z.backspace()), Lang::En => self.en.as_mut().is_some_and(|z| z.backspace()), Lang::Ja => self.ja.as_mut().is_some_and(|z| z.is_composing() && z.backspace()) }; if r { match self.lang { Lang::Zh | Lang::Hant => self.mix(), Lang::Ja => self.dates_ja(), _ => {} } } r }
    /// The user picked number `i` of the syllables beside the candidates.
    pub fn syllable(&mut self, i: usize) -> bool {
        let Some(z) = &mut self.zh else { return false };
        if z.scheme() != Scheme::T9 { let ok = z.pick_syllable(i); self.mix(); return ok; }
        z.pick_head(i)
    }
    /// The user pointed at number `i` of what is being composed, or behind it all: that is where keys go from now on.
    pub fn point(&mut self, i: usize) -> bool { if self.lang != Lang::Zh { return false; } let Some(z) = &mut self.zh else { return false }; if z.point(i) { self.mix(); } true }
    pub fn modify(&mut self) -> bool { self.lang == Lang::Ja && self.ja.as_mut().is_some_and(Ja::modify_last) }
    pub fn select(&mut self, i: usize) -> bool {
        let heard = if self.lang == Lang::Zh { self.zh.as_ref().and_then(|z| z.heard(i)) } else { None };
        let t = match self.lang { Lang::Zh | Lang::Hant => self.zh.as_mut().and_then(|z| z.select(i)).map(|c| c.text), Lang::En => self.en.as_mut().and_then(|z| z.select(i)), Lang::Ja => self.ja.as_mut().and_then(|z| z.select(i)) };
        if self.lang == Lang::Zh { if let Some(j) = &mut self.ja { match heard { Some(t) => j.heard_right(&t), None if t.is_some() => j.forget_heard(), None => {} } } }
        if t.is_some() { self.trace(); }
        match t { Some(t) => { self.commit.push_str(&t); true } None => { if self.lang == Lang::Zh { self.mix(); } false } }
    }
    /// What candidate `i` can be divided into, for `keep`.
    pub fn pieces(&self, i: usize) -> Vec<String> { match &self.zh { Some(z) if self.lang == Lang::Zh => z.pieces(i).into_iter().map(|p| p.0).collect(), _ => vec![] } }
    /// The first `n` pieces of candidate `i` are right; what was typed for the others gets candidates of its own.
    pub fn keep(&mut self, i: usize, n: usize) -> bool { let ok = self.lang == Lang::Zh && self.zh.as_mut().is_some_and(|z| z.keep(i, n)); if ok { self.mix(); } ok }
    /// What was typed and is not in the text yet, letters as letters. Looks at as little as it can: something may be broken.
    pub fn unfinished(&self) -> String { match self.lang { Lang::Zh | Lang::Hant => self.zh.as_ref().map(Zh::raw), Lang::En => self.en.as_ref().map(|e| e.typed().to_string()), Lang::Ja => self.ja.as_ref().map(Ja::preedit) }.unwrap_or_default() }
    /// Goes into the text with the next result, whatever was typed.
    pub fn put(&mut self, t: &str) { self.commit.push_str(t); }
    /// What was committed and has not been handed over.
    pub fn pending(&self) -> &str { &self.commit }
    /// The strokes behind what was just committed show where this hand draws its letters.
    fn trace(&mut self) {
        let v = match self.lang { Lang::Zh | Lang::Hant => self.zh.as_mut().map(|z| std::mem::take(&mut z.sure)).unwrap_or_default(), Lang::En => self.en.as_mut().and_then(|e| e.sure.take()).into_iter().collect(), Lang::Ja => vec![] }; if v.is_empty() { return; }
        // Nobody may be there to take them.
        if self.traced.0.len() > 512 { self.traced = Default::default(); } let k = self.habit.applied(&self.keys); for (w, p) in v { let (v, m) = crate::glide::trace(&p.path, &p.ms, &w, &k, &self.keys, self.high, &self.manner); self.traced.0.extend(v); for (a, b) in self.traced.1.iter_mut().zip(m) { *a += b; } }
    }
    /// Commit exactly what was typed.
    pub fn commit_raw(&mut self) -> bool {
        if !self.is_composing() { return false; }
        match self.lang {
            Lang::Zh | Lang::Hant => { let z = self.zh.as_mut().unwrap(); let r = z.raw(); self.commit.push_str(&r); z.committed_other(); }
            Lang::En => { let e = self.en.as_mut().unwrap(); let t = e.typed().to_string(); self.commit.push_str(&t); e.commit_word(&t, 1.0); self.trace(); }
            Lang::Ja => { let j = self.ja.as_mut().unwrap(); let r = j.raw(); self.commit.push_str(&r); j.committed_other(); }
        }
        true
    }
    pub fn reset(&mut self) { if let Some(z) = &mut self.zh { z.clear(); z.committed_other(); } if let Some(z) = &mut self.en { z.committed_other(); } if let Some(z) = &mut self.ja { z.clear(); z.committed_other(); } }
    /// Punctuation, emoji, pasted text...: context is gone, nothing is composing.
    pub fn committed_other(&mut self) { match self.lang { Lang::Zh | Lang::Hant => { if let Some(z) = &mut self.zh { z.committed_other(); } } Lang::En => { if let Some(z) = &mut self.en { z.committed_other(); } } Lang::Ja => { if let Some(z) = &mut self.ja { z.committed_other(); } } } }
    /// `n` characters in front of the cursor were deleted by hand, spaces not counted. Those that were only just written take back what was learned from them.
    pub fn erased(&mut self, n: usize) { match self.lang { Lang::Zh | Lang::Hant => { if let Some(z) = &mut self.zh { z.erased(n); } } Lang::Ja => { if let Some(z) = &mut self.ja { z.erased(n); } } Lang::En => self.committed_other() } }
    /// What stands before the cursor when that is not simply what was committed last: the previous word in English, any text in Chinese.
    pub fn set_context(&mut self, before: Option<&str>) { match self.lang { Lang::En => { if let Some(e) = &mut self.en { e.set_context(before); } } Lang::Zh | Lang::Hant => { if let Some(z) = &mut self.zh { z.set_context(before.unwrap_or("")); } } Lang::Ja => {} } }
    pub fn forget(&mut self, i: usize) { match self.lang { Lang::Zh | Lang::Hant => { if let Some(z) = &mut self.zh { z.forget(i); } } Lang::En => { if let Some(z) = &mut self.en { z.forget(i); } } Lang::Ja => { if let Some(z) = &mut self.ja { z.forget(i); } } } }
    pub fn count(&self) -> usize { match self.lang { Lang::Zh | Lang::Hant => self.zh.as_ref().map_or(0, Zh::count), Lang::En => self.en.as_ref().map_or(0, En::count), Lang::Ja => self.ja.as_ref().map_or(0, Ja::count) } }
    pub fn text(&self, i: usize) -> Option<String> { match self.lang { Lang::Zh | Lang::Hant => self.zh.as_ref()?.text(i), Lang::En => self.en.as_ref()?.text(i).map(str::to_string), Lang::Ja => self.ja.as_ref()?.text(i) } }
    pub fn preedit(&self) -> String { match self.lang { Lang::Zh | Lang::Hant => self.zh.as_ref().map_or(String::new(), Zh::preedit), Lang::En => self.en.as_ref().map_or(String::new(), |e| e.typed().to_string()), Lang::Ja => self.ja.as_ref().map_or(String::new(), Ja::preedit) } }
    pub fn will_fix(&self) -> bool { self.lang == Lang::En && self.en.as_ref().is_some_and(En::will_fix) }

    /// flags | total | commit | preedit | side list | pieces of the composition | page of candidates. Strings are length-prefixed.
    /// Returns the number of u16 written.
    pub fn write(&mut self, from: usize, max: usize, out: &mut [u16]) -> usize {
        let total = self.count(); let n = total.saturating_sub(from).min(max);
        let mut w = Out { o: out, p: 0 };
        w.u(self.is_composing() as u16 | (self.will_fix() as u16) << 1); w.u(total.min(65535) as u16);
        let c = std::mem::take(&mut self.commit); w.s(&c); w.s(&self.preedit());
        // Each syllable comes with a 1 if it was picked. Those are in front, and behind them is what the next one may be.
        let (side, picked): (Vec<&str>, usize) = match &self.zh { Some(z) if self.lang == Lang::Zh => if z.scheme() == Scheme::T9 { (z.head_syllables().into_iter().map(|x| x.0).collect(), 0) } else if self.firsts { (z.told().iter().copied().chain(z.next_syllables()).map(|x| z.spelled(x.0)).collect(), z.told().len()) } else { (vec![], 0) }, _ => (vec![], 0) };
        w.u(side.len() as u16); for (i, t) in side.iter().enumerate() { w.u((i < picked) as u16); w.s(t); }
        // Each piece comes with a 1 if it was chosen. In front of them: how many stand before the place where keys go, times two, one more if the last of those is typed anew; 65535 behind them all.
        let (line, place) = match &self.zh { Some(z) if self.lang == Lang::Zh => { let v = z.line(); let p = z.place(&v); (v, p) } _ => (vec![], None) };
        w.u(place.map_or(65535, |(n, fresh)| (n as u16) << 1 | fresh as u16)); w.u(line.len() as u16); for p in &line { w.u(p.fixed.is_some() as u16); w.s(&p.text); }
        let at = w.p; w.u(0); let mut k = 0u16;
        for i in from..from + n { let Some(t) = self.text(i) else { break }; if !w.s(&t) { break; } k += 1; }
        w.o[at] = k; w.p
    }
    #[doc(hidden)] pub fn set_now(&mut self, t: i64) { self.now = Some(t); }
}
struct Out<'a> { o: &'a mut [u16], p: usize }
impl Out<'_> {
    fn u(&mut self, v: u16) { if self.p < self.o.len() { self.o[self.p] = v; self.p += 1; } }
    fn s(&mut self, s: &str) -> bool { let l = s.encode_utf16().count(); if self.p + 1 + l > self.o.len() { return false; } self.u(l as u16); for c in s.encode_utf16() { self.o[self.p] = c; self.p += 1; } true }
}
