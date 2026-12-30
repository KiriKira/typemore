//! Which sounds this person mixes up: z and zh, n and l, an and ang. Only what was typed is compared with the reading of what was chosen in the end, and all
//! that is kept of it are counts, for each pair in the order of `pinyin::fuzzy`.
use crate::pinyin::{id, Pinyin, SYL};
use std::sync::OnceLock;

pub const PAIRS: usize = 9;
const INITIAL: [(&str, &str); 6] = [("zh", "z"), ("ch", "c"), ("sh", "s"), ("n", "l"), ("f", "h"), ("r", "l")];
const FINAL: [(&str, &str); 3] = [("ang", "an"), ("eng", "en"), ("ing", "in")];
const NONE: u16 = u16::MAX;
/// What was typed and deleted again before something was chosen: no more tries than this are looked at, nor longer sentences.
const TRIES: usize = 4; const LONGEST: usize = 12;

/// Of every syllable, the one it becomes with the other sound of each pair, if there is one.
fn others() -> &'static [[u16; PAIRS]] {
    static T: OnceLock<Vec<[u16; PAIRS]>> = OnceLock::new();
    T.get_or_init(|| SYL.iter().map(|s| std::array::from_fn(|p| if p < 6 { let (a, b) = INITIAL[p]; s.strip_prefix(a).map(|r| format!("{b}{r}")).or_else(|| s.strip_prefix(b).map(|r| format!("{a}{r}"))) } else { let (a, b) = FINAL[p - 6]; s.strip_suffix(a).map(|r| format!("{r}{b}")).or_else(|| s.strip_suffix(b).map(|r| format!("{r}{a}"))) }.and_then(|s| id(&s)).unwrap_or(NONE))).collect())
}

/// How often each pair mattered in what was chosen, and how often the wrong one of the two was typed first; and how many syllables there were in all.
#[derive(Default, Clone, Copy, Debug, PartialEq)]
pub struct Counts { pub seen: [u32; PAIRS], pub mixed: [u32; PAIRS], pub syllables: u32 }
#[derive(Default)]
pub struct Sounds { pub counts: Counts, tries: Vec<Vec<u8>>, /** What was chosen last had been typed like this. */ last: Vec<u8>, typing: bool }

impl Sounds {
    pub fn typed(&mut self) { self.typing = true; }
    /// Something is about to be deleted from `keys`.
    pub fn deleted(&mut self, keys: impl FnOnce() -> Vec<u8>) { if std::mem::take(&mut self.typing) { self.tried(keys()); } }
    fn tried(&mut self, k: Vec<u8>) { if !k.is_empty() { if self.tries.len() == TRIES { self.tries.remove(0); } self.tries.push(k); } }
    /// What had been chosen was deleted at once.
    pub fn erased(&mut self) { let k = std::mem::take(&mut self.last); self.tried(k); }
    /// Something else was written, or the cursor went elsewhere.
    pub fn drop(&mut self) { self.tries.clear(); self.last.clear(); self.typing = false; }
    /// `parts`: what was typed, piece by piece, and how what was chosen for it is read; nothing where that is not known.
    pub fn chosen(&mut self, py: &Pinyin, parts: Vec<(Vec<u8>, Vec<u16>)>, count: bool) {
        let tries = std::mem::take(&mut self.tries); self.typing = false; self.last = parts.iter().flat_map(|p| p.0.iter().copied()).collect();
        if !count || parts.iter().any(|p| p.1.is_empty()) { return; }
        let key: Vec<u16> = parts.iter().flat_map(|p| p.1.iter().copied()).collect(); let c = &mut self.counts; c.syllables += key.len() as u32; let mut mixed = 0u16;
        for (typed, key) in &parts {
            let Some(m) = read(py, typed, key, false) else { continue }; mixed |= m;
            for &s in key { for (p, &o) in others()[s as usize].iter().enumerate() { c.seen[p] += (o != NONE) as u32; } }
        }
        for t in &tries { mixed |= read(py, t, &key, true).unwrap_or(0); }
        for p in 0..PAIRS { c.mixed[p] += (mixed >> p & 1) as u32; }
    }
}
/// The pairs of which `typed` has the other sound, as bits, if it can be read as `key` that way at all. `open`: it may stop anywhere.
fn read(py: &Pinyin, typed: &[u8], key: &[u16], open: bool) -> Option<u16> {
    let t: Vec<u8> = typed.iter().copied().filter(|&c| c != b'\'').collect(); if t.is_empty() || key.len() > LONGEST { return None; }
    fn go(py: &Pinyin, t: &[u8], key: &[u16], open: bool) -> Option<u16> {
        if t.is_empty() { return (open || key.is_empty()).then_some(0); } let (&s, rest) = key.split_first()?;
        if let Some(n) = py.begins(t, s, open) { if let Some(m) = go(py, &t[n..], rest, open) { return Some(m); } }
        // Of a single letter nobody knows whether it was a sound or a slip.
        others()[s as usize].iter().enumerate().filter(|x| *x.1 != NONE).find_map(|(p, &o)| { let n = py.begins(t, o, open).filter(|&n| n > 1)?; go(py, &t[n..], rest, open).map(|m| m | 1 << p) })
    }
    go(py, &t, key, open)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::pinyin::Scheme;
    fn key(s: &str) -> Vec<u16> { s.split(' ').map(|s| id(s).unwrap()).collect() }
    #[test] fn sounds_are_told_apart() {
        let full = Pinyin::new(Scheme::Full, 0); let r = |t: &str, k: &str, open: bool| read(&full, t.as_bytes(), &key(k), open);
        assert_eq!(r("zongguo", "zhong guo", false), Some(1)); assert_eq!(r("zhongguo", "zhong guo", false), Some(0)); assert_eq!(r("lihao", "ni hao", false), Some(8)); assert_eq!(r("xian'gan", "xiang gan", false), Some(64)); assert_eq!(r("fangan", "fang an", false), Some(0)); assert_eq!(r("lue", "lve", false), Some(0));
        assert_eq!(r("nh", "ni hao", false), None, "initials only"); assert_eq!(r("zongg", "zhong guo", false), None); assert_eq!(r("zongg", "zhong guo", true), Some(1)); assert_eq!(r("zh", "zhong guo", true), Some(0)); assert_eq!(r("l", "ni hao", true), None); assert_eq!(r("liang", "ni", true), None, "something else"); assert_eq!(r("sishi", "shi shi", true), Some(4));
        let nine = Pinyin::new(Scheme::T9, 0); assert_eq!(read(&nine, b"96644", &key("zhong"), true), None); assert_eq!(read(&nine, b"9664486", &key("zhong guo"), false), Some(1)); assert_eq!(read(&nine, b"9664486", &key("zong guo"), false), Some(0)); assert_eq!(read(&nine, b"54426", &key("ni hao"), false), Some(8));
        let two = Pinyin::new(Scheme::Flypy, 0); assert_eq!(read(&two, b"zsgo", &key("zhong guo"), false), Some(1)); assert_eq!(read(&two, b"vsgo", &key("zhong guo"), false), Some(0)); assert_eq!(read(&two, b"zsg", &key("zhong guo"), true), Some(1));
    }
    #[test] fn counted_once() {
        let py = Pinyin::new(Scheme::Full, 0); let mut s = Sounds::default(); let part = |t: &str, k: &str| vec![(t.as_bytes().to_vec(), key(k))];
        // Typed, deleted letter by letter, and typed right.
        s.typed(); s.deleted(|| b"lihao".to_vec()); s.deleted(|| unreachable!()); s.typed(); s.chosen(&py, part("nihao", "ni hao"), true); assert_eq!((s.counts.mixed[3], s.counts.seen[3], s.counts.syllables), (1, 1, 2));
        // Written, deleted, and written right.
        s.chosen(&py, part("zongguo", "zong guo"), true); s.erased(); s.erased(); s.chosen(&py, part("zhongguo", "zhong guo"), true); assert_eq!(s.counts.mixed[0], 1);
        // Nothing to do with each other, something in between, or not to be counted.
        s.typed(); s.deleted(|| b"liang".to_vec()); s.chosen(&py, part("women", "wo men"), true); s.deleted(|| b"lihao".to_vec()); s.typed(); s.deleted(|| b"lihao".to_vec()); s.drop(); s.chosen(&py, part("nihao", "ni hao"), true); let was = s.counts; s.typed(); s.deleted(|| b"lihao".to_vec()); s.chosen(&py, part("nihao", "ni hao"), false); assert_eq!(s.counts, was); assert_eq!(was.mixed.iter().sum::<u32>(), 2);
    }
}
