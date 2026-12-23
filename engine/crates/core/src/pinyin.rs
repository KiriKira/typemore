//! Turns raw key input into syllable edges. Full pinyin, double pinyin and nine-key all emit the
//! same `Edge`s, so the decoder does not know which keyboard is in use.
include!("syllables.rs");

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
#[repr(u8)]
pub enum Scheme { #[default] Full = 0, Flypy = 1, Zrm = 2, Mspy = 3, Sogou = 4, T9 = 5 }
impl Scheme {
    pub fn from_u8(v: u8) -> Self { [Self::Full, Self::Flypy, Self::Zrm, Self::Mspy, Self::Sogou, Self::T9][(v as usize).min(5)] }
    pub fn is_double(self) -> bool { matches!(self, Self::Flypy | Self::Zrm | Self::Mspy | Self::Sogou) }
}

pub mod fuzzy {
    pub const ZH: u32 = 1; pub const CH: u32 = 2; pub const SH: u32 = 4; pub const NL: u32 = 8;
    pub const FH: u32 = 16; pub const RL: u32 = 32; pub const ANG: u32 = 64; pub const ENG: u32 = 128; pub const ING: u32 = 256;
}

/// Neighbouring keys remembered per touch, the dearest one still considered, and the budget for two slips in a syllable.
pub const NEAR: usize = 4; pub const NEAR_MAX: f32 = 7.0; const NEAR_PAIR: f32 = 7.0;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind { Exact, Fuzzy, Abbr, Tail, Typo }

#[derive(Clone, Copy, Debug)]
pub struct Edge { pub start: u16, pub lo: u16, pub hi: u16, pub cost: f32, pub kind: Kind }

pub const C_FUZZY: f32 = 1.5;
pub const C_ABBR: f32 = 4.0;
pub const C_TAIL: f32 = 1.0;
pub const C_TAIL_MORE: f32 = 3.5;
const MAX_LEN: usize = 6;

/// 5 bits per letter, left aligned: numeric order == byte order, prefixes == numeric ranges.
#[inline]
fn pack(s: &[u8]) -> u32 { let mut k = 0; for i in 0..MAX_LEN { k = k << 5 | s.get(i).map_or(0, |c| (c & 31) as u32); } k }

pub fn id(s: &str) -> Option<u16> { SYL.binary_search(&s).ok().map(|i| i as u16) }
/// Id range of every syllable starting with `p`.
pub fn prefix(p: &str) -> (u16, u16) {
    let lo = SYL.partition_point(|s| *s < p);
    let hi = lo + SYL[lo..].partition_point(|s| s.starts_with(p));
    (lo as u16, hi as u16)
}

const NEIGHBOR: [&str; 26] = ["qwsz", "vghn", "xdfv", "serfcx", "wsdr", "drtgvc", "ftyhbv", "gyujnb", "ujko", "huikmn", "jiolm", "kop",
    "njk", "bhjm", "iklp", "ol", "wa", "edft", "awedxz", "rfgy", "yhji", "cfgb", "qase", "zsdc", "tghu", "asx"];
const T9_KEY: &[u8; 26] = b"22233344455566677778889999";

pub struct Pinyin {
    keys: Vec<u32>,
    scheme: Scheme,
    fuzzy: Vec<Vec<u16>>,
    typo: Vec<(u32, u16, f32)>,
    double: Vec<([u8; 2], u16)>,
    t9: Vec<(u32, u16)>,
    t9_prefix: Vec<(u32, u16, u16)>,
    pub correct_typos: bool,
}

impl Default for Pinyin { fn default() -> Self { Self::new(Scheme::Full, 0) } }

impl Pinyin {
    pub fn new(scheme: Scheme, fuzzy_flags: u32) -> Self {
        let mut p = Self { keys: SYL.iter().map(|s| pack(s.as_bytes())).collect(), scheme, fuzzy: vec![], typo: vec![], double: vec![], t9: vec![], t9_prefix: vec![], correct_typos: true };
        if fuzzy_flags != 0 { p.build_fuzzy(fuzzy_flags); }
        match scheme { Scheme::Full => p.build_typos(), Scheme::T9 => p.build_t9(), _ => p.build_double(scheme) }
        p
    }
    pub fn scheme(&self) -> Scheme { self.scheme }

    fn build_fuzzy(&mut self, f: u32) {
        use fuzzy::*;
        let ini: &[(u32, &str, &str)] = &[(ZH, "zh", "z"), (CH, "ch", "c"), (SH, "sh", "s"), (NL, "n", "l"), (FH, "f", "h"), (RL, "r", "l")];
        let fin: &[(u32, &str, &str)] = &[(ANG, "ang", "an"), (ENG, "eng", "en"), (ING, "ing", "in")];
        self.fuzzy = SYL.iter().enumerate().map(|(me, s)| {
            let mut forms = vec![s.to_string()];
            for &(flag, a, b) in ini {
                if f & flag == 0 { continue; }
                for x in forms.clone() {
                    if let Some(r) = x.strip_prefix(a) { forms.push(format!("{b}{r}")); }
                    else if let Some(r) = x.strip_prefix(b) { forms.push(format!("{a}{r}")); }
                }
            }
            for &(flag, a, b) in fin {
                if f & flag == 0 { continue; }
                for x in forms.clone() {
                    if let Some(r) = x.strip_suffix(a) { forms.push(format!("{r}{b}")); }
                    else if let Some(r) = x.strip_suffix(b) { forms.push(format!("{r}{a}")); }
                }
            }
            let mut v: Vec<u16> = forms.iter().filter_map(|x| id(x)).filter(|&i| i as usize != me).collect();
            v.sort_unstable(); v.dedup(); v
        }).collect();
    }

    /// One slip per syllable: swapped letters, neighbouring key, doubled or dropped letter.
    fn build_typos(&mut self) {
        let mut t: Vec<(u32, u16, f32)> = Vec::with_capacity(20000);
        for (i, s) in SYL.iter().enumerate() {
            let (b, i) = (s.as_bytes(), i as u16);
            let mut put = |v: &[u8], c: f32| if v.len() <= MAX_LEN { t.push((pack(v), i, c)) };
            for k in 0..b.len() {
                if k + 1 < b.len() && b[k] != b[k + 1] { let mut v = b.to_vec(); v.swap(k, k + 1); put(&v, 3.5); }
                if b.len() >= 2 {
                    for &n in NEIGHBOR[(b[k] - b'a') as usize].as_bytes() { let mut v = b.to_vec(); v[k] = n; put(&v, 5.5); }
                    let mut v = b.to_vec(); v.insert(k, b[k]); put(&v, 4.5);
                }
                if b.len() >= 4 && k > 0 { let mut v = b.to_vec(); v.remove(k); put(&v, 5.5); }
            }
        }
        t.retain(|e| self.keys.binary_search(&e.0).is_err());
        t.sort_unstable_by(|a, b| (a.0, a.1).cmp(&(b.0, b.1)).then(a.2.total_cmp(&b.2)));
        t.dedup_by(|a, b| a.0 == b.0 && a.1 == b.1);
        t.shrink_to_fit();
        self.typo = t;
    }

    fn build_t9(&mut self) {
        let digits = |s: &str| -> Vec<u8> { s.bytes().map(|c| T9_KEY[(c - b'a') as usize]).collect() };
        self.t9 = SYL.iter().enumerate().map(|(i, s)| (pack(&digits(s)), i as u16)).collect();
        self.t9.sort_unstable();
        let mut seen = std::collections::BTreeSet::new();
        for s in SYL.iter() { for l in 1..=s.len() { if seen.insert(&s[..l]) { let (lo, hi) = prefix(&s[..l]); self.t9_prefix.push((pack(&digits(&s[..l])), lo, hi)); } } }
        self.t9_prefix.sort_unstable();
    }

    /// The two keys that spell a syllable in this double-pinyin scheme.
    pub fn double_keys(&self, syl: &str) -> Option<[u8; 2]> { let id = SYL.iter().position(|s| *s == syl)? as u16; self.double.iter().find(|e| e.1 == id).map(|e| e.0) }
    fn build_double(&mut self, sc: Scheme) {
        const FLYPY: &[(&str, &str)] = &[("iu", "q"), ("ei", "w"), ("uan", "r"), ("ue", "t"), ("ve", "t"), ("un", "y"), ("uo", "o"), ("ie", "p"), ("ong", "s"), ("iong", "s"), ("ing", "k"), ("uai", "k"), ("ai", "d"), ("en", "f"), ("eng", "g"), ("iang", "l"), ("uang", "l"), ("ang", "h"), ("ian", "m"), ("an", "j"), ("ou", "z"), ("ia", "x"), ("ua", "x"), ("iao", "n"), ("ao", "c"), ("ui", "v"), ("in", "b")];
        const ZRM: &[(&str, &str)] = &[("iu", "q"), ("ia", "w"), ("ua", "w"), ("uan", "r"), ("ue", "t"), ("ve", "t"), ("ing", "y"), ("uai", "y"), ("uo", "o"), ("un", "p"), ("ong", "s"), ("iong", "s"), ("iang", "d"), ("uang", "d"), ("en", "f"), ("eng", "g"), ("ang", "h"), ("ian", "m"), ("an", "j"), ("iao", "c"), ("ao", "k"), ("ai", "l"), ("ei", "z"), ("ie", "x"), ("ui", "v"), ("ou", "b"), ("in", "n")];
        const MS: &[(&str, &str)] = &[("iu", "q"), ("ia", "w"), ("ua", "w"), ("er", "r"), ("uan", "r"), ("ue", "t"), ("ve", "t"), ("v", "y"), ("uai", "y"), ("uo", "o"), ("un", "p"), ("ong", "s"), ("iong", "s"), ("iang", "d"), ("uang", "d"), ("en", "f"), ("eng", "g"), ("ang", "h"), ("ian", "m"), ("an", "j"), ("iao", "c"), ("ao", "k"), ("ai", "l"), ("ei", "z"), ("ie", "x"), ("ui", "v"), ("ou", "b"), ("in", "n"), ("ing", ";")];
        let map = match sc { Scheme::Flypy => FLYPY, Scheme::Zrm => ZRM, _ => MS };
        let ms = matches!(sc, Scheme::Mspy | Scheme::Sogou);
        let fin = |f: &str| -> Option<u8> { map.iter().find(|m| m.0 == f).map(|m| m.1.as_bytes()[0]).or(if f.len() == 1 { Some(f.as_bytes()[0]) } else { None }) };
        let mut out = vec![];
        for (i, s) in SYL.iter().enumerate() {
            let i = i as u16;
            if matches!(s.as_bytes()[0], b'a' | b'o' | b'e') {
                let first = s.as_bytes()[0];
                if s.len() == 1 { out.push(([first, first], i)); }
                if s.len() == 2 && !ms { out.push(([first, s.as_bytes()[1]], i)); }
                if let Some(k) = fin(s) { if s.len() > 1 { out.push(([first, k], i)); } if ms { out.push(([b'o', k], i)); } }
                continue;
            }
            let (ini, rest) = match &s[..s.len().min(2)] { "zh" => (b'v', &s[2..]), "ch" => (b'i', &s[2..]), "sh" => (b'u', &s[2..]), _ => (s.as_bytes()[0], &s[1..]) };
            if let Some(k) = fin(rest) { out.push(([ini, k], i)); }
            if rest == "u" && matches!(ini, b'j' | b'q' | b'x' | b'y') { out.push(([ini, b'v'], i)); }
            if sc == Scheme::Mspy && (rest == "ue" || rest == "ve") { out.push(([ini, b'v'], i)); }
            if ms && rest == "v" { out.push(([ini, b'v'], i)); }
        }
        out.sort_unstable(); out.dedup();
        self.double = out;
    }

    #[inline]
    fn exact(&self, s: &[u8]) -> Option<u16> {
        if s.len() > MAX_LEN { return None; }
        if let Ok(i) = self.keys.binary_search(&pack(s)) { return Some(i as u16); }
        match s { b"lue" => id("lve"), b"nue" => id("nve"), b"jv" => id("ju"), b"qv" => id("qu"), b"xv" => id("xu"), b"yv" => id("yu"), _ => None }
    }
    #[inline]
    fn range(&self, s: &[u8]) -> (u16, u16) {
        let k = pack(s); let span = 1u32 << (5 * (MAX_LEN - s.len()));
        (self.keys.partition_point(|&x| x < k) as u16, self.keys.partition_point(|&x| x < k + span) as u16)
    }

    /// Edges ending at `j` that stay valid when more keys follow.
    pub fn edges(&self, input: &[u8], j: usize, out: &mut Vec<Edge>) {
        out.clear();
        let end = Self::trim(input, j);
        for i in (0..end).rev().take(MAX_LEN) {
            let s = &input[i..end];
            if s[0] == b'\'' { break; }
            if self.scheme.is_double() {
                if s.len() == 2 { let k = [s[0], s[1]]; let a = self.double.partition_point(|e| e.0 < k); for e in self.double[a..].iter().take_while(|e| e.0 == k) { self.push(i, e.1, out); } }
                continue;
            }
            if s[0].is_ascii_digit() {
                if !s.iter().all(u8::is_ascii_digit) { continue; }
                let k = pack(s); let a = self.t9.partition_point(|e| e.0 < k);
                for e in self.t9[a..].iter().take_while(|e| e.0 == k) { self.push(i, e.1, out); }
                continue;
            }
            if !s.iter().all(u8::is_ascii_lowercase) { continue; }
            if let Some(id) = self.exact(s) { self.push(i, id, out); }
            else if self.correct_typos && self.scheme == Scheme::Full && s.len() >= 2 && s.iter().any(|c| matches!(c, b'a' | b'e' | b'i' | b'o' | b'u' | b'v')) {
                let k = pack(s); let a = self.typo.partition_point(|e| e.0 < k);
                for e in self.typo[a..].iter().take_while(|e| e.0 == k) { out.push(Edge { start: i as u16, lo: e.1, hi: e.1 + 1, cost: e.2, kind: Kind::Typo }); }
            }
        }
    }
    /// Bare initials ending at `j`; only meaningful once another key follows.
    pub fn abbr_edges(&self, input: &[u8], j: usize, out: &mut Vec<Edge>) {
        out.clear();
        if self.scheme.is_double() || j == 0 || j >= input.len() { return; }
        let end = Self::trim(input, j);
        for i in (0..end).rev().take(2) {
            let s = &input[i..end];
            if s[0].is_ascii_digit() { if s.len() == 1 { self.t9_ranges(s, i, C_ABBR, Kind::Abbr, out); } continue; }
            let initial = (s.len() == 1 && s[0].is_ascii_lowercase() && !matches!(s[0], b'a' | b'e' | b'i' | b'o' | b'u' | b'v')) || matches!(s, b"zh" | b"ch" | b"sh");
            // "zh" is usually one initial, but in "zhrm" (zhong hua ren min) it is two.
            let split_h = s.len() == 1 && input[j] == b'h' && matches!(s[0], b'z' | b'c' | b's') && !matches!(input.get(j + 1), Some(b'a' | b'e' | b'i' | b'o' | b'u'));
            if initial && (split_h || !self.absorbs(s, input[j])) { let (lo, hi) = self.range(s); if lo < hi { out.push(Edge { start: i as u16, lo, hi, cost: C_ABBR + if split_h { 0.6 } else { 0.0 }, kind: Kind::Abbr }); } }
        }
    }
    /// Readings where one touch landed on the wrong side of a key border. `near[k]` lists likely keys for position k.
    pub fn near_edges(&self, input: &[u8], near: &[[(u8, f32); NEAR]], j: usize, out: &mut Vec<Edge>) {
        if self.scheme != Scheme::Full || near.len() < j { return; }
        for i in (0..j).rev().take(MAX_LEN) {
            if !input[i].is_ascii_lowercase() { break; }
            let l = j - i; let mut b = [0u8; MAX_LEN]; b[..l].copy_from_slice(&input[i..j]);
            for k in 0..l {
                for &(c, cost) in &near[i + k] {
                    if c == 0 { break; } b[k] = c;
                    if let Some(id) = self.exact(&b[..l]) { out.push(Edge { start: i as u16, lo: id, hi: id + 1, cost, kind: Kind::Typo }); }
                    // Two slips in one syllable happen when walking; only cheap pairs are worth the search.
                    for m in k + 1..l { for &(c2, cost2) in &near[i + m] { if c2 == 0 || cost + cost2 > NEAR_PAIR { break; } b[m] = c2; if let Some(id) = self.exact(&b[..l]) { out.push(Edge { start: i as u16, lo: id, hi: id + 1, cost: cost + cost2, kind: Kind::Typo }); } } b[m] = input[i + m]; }
                }
                b[k] = input[i + k];
            }
        }
    }
    /// "ha": the vowel obviously belongs to the initial, so "h" alone is not an abbreviation there.
    fn absorbs(&self, s: &[u8], next: u8) -> bool {
        if !next.is_ascii_lowercase() { return false; }
        if s.len() == 1 && matches!(s[0], b'z' | b'c' | b's') && next == b'h' { return true; }
        if !matches!(next, b'a' | b'e' | b'i' | b'o' | b'u' | b'v') { return false; }
        let mut v = [0u8; 3]; v[..s.len()].copy_from_slice(s); v[s.len()] = next;
        let (lo, hi) = self.range(&v[..=s.len()]); lo < hi
    }
    fn t9_ranges(&self, s: &[u8], i: usize, cost: f32, kind: Kind, out: &mut Vec<Edge>) {
        if s.len() > MAX_LEN { return; }
        let k = pack(s); let a = self.t9_prefix.partition_point(|e| e.0 < k);
        for e in self.t9_prefix[a..].iter().take_while(|e| e.0 == k) { out.push(Edge { start: i as u16, lo: e.1, hi: e.2, cost, kind }); }
    }
    #[inline]
    fn push(&self, i: usize, id: u16, out: &mut Vec<Edge>) {
        out.push(Edge { start: i as u16, lo: id, hi: id + 1, cost: 0.0, kind: Kind::Exact });
        if let Some(f) = self.fuzzy.get(id as usize) { for &v in f { out.push(Edge { start: i as u16, lo: v, hi: v + 1, cost: C_FUZZY, kind: Kind::Fuzzy }); } }
    }
    fn trim(input: &[u8], j: usize) -> usize { let mut e = j; while e > 0 && input[e - 1] == b'\'' { e -= 1; } e }

    /// Extra edges for the unfinished syllable at the very end of the input.
    pub fn tail_edges(&self, input: &[u8], out: &mut Vec<Edge>) {
        out.clear();
        let n = input.len();
        if n == 0 || input[n - 1] == b'\'' {
            // "n'h'" : the last initial is closed explicitly.
            let e = Self::trim(input, n);
            if e > 0 && e < n && !self.scheme.is_double() {
                let s = &input[e - 1..e];
                if s[0].is_ascii_digit() { self.t9_ranges(s, e - 1, C_TAIL, Kind::Tail, out); }
                else if e == 1 || input[e - 2] == b'\'' { let (lo, hi) = self.range(s); if lo < hi { out.push(Edge { start: e as u16 - 1, lo, hi, cost: C_TAIL, kind: Kind::Tail }); } }
            }
            return;
        }
        for i in (0..n).rev().take(MAX_LEN) {
            let s = &input[i..n];
            if s[0] == b'\'' { break; }
            if self.scheme.is_double() {
                if s.len() == 1 {
                    let (lo, hi) = match s[0] { b'v' => prefix("zh"), b'i' => prefix("ch"), b'u' => prefix("sh"), c => { let b = [c]; self.range(&b) } };
                    if lo < hi { out.push(Edge { start: i as u16, lo, hi, cost: C_TAIL, kind: Kind::Tail }); }
                }
                continue;
            }
            if s[0].is_ascii_digit() { if s.iter().all(u8::is_ascii_digit) { self.t9_ranges(s, i, C_TAIL + 0.5, Kind::Tail, out); } continue; }
            if !s.iter().all(u8::is_ascii_lowercase) { continue; }
            let (lo, hi) = self.range(s);
            match self.exact(s) {
                Some(id) if lo < hi && id == lo => if id + 1 < hi { out.push(Edge { start: i as u16, lo: id + 1, hi, cost: C_TAIL_MORE, kind: Kind::Tail }) },
                _ => if lo < hi { out.push(Edge { start: i as u16, lo, hi, cost: C_TAIL, kind: Kind::Tail }) },
            }
        }
    }

    /// Letters to show for `syl` when only `n` keys of it were typed.
    pub fn shown(&self, syl: u16, n: usize) -> &'static str {
        let s = SYL[syl as usize];
        if self.scheme.is_double() { if n >= 2 { s } else if matches!(&s[..s.len().min(2)], "zh" | "ch" | "sh") { &s[..2] } else { &s[..1] } } else { &s[..n.min(s.len())] }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn best(p: &Pinyin, s: &str) -> Vec<(usize, &'static str)> { let mut v = vec![]; p.edges(s.as_bytes(), s.len(), &mut v); v.iter().filter(|e| e.kind == Kind::Exact).map(|e| (e.start as usize, SYL[e.lo as usize])).collect() }
    #[test] fn sorted() { assert!(SYL.windows(2).all(|w| w[0] < w[1])); let k: Vec<u32> = SYL.iter().map(|s| pack(s.as_bytes())).collect(); assert!(k.windows(2).all(|w| w[0] < w[1])); }
    #[test] fn full() { let p = Pinyin::default(); assert_eq!(best(&p, "xian"), vec![(2, "an"), (0, "xian")]); assert_eq!(best(&p, "xi'an"), vec![(3, "an")]); assert_eq!(best(&p, "lue"), vec![(2, "e"), (0, "lve")]); }
    #[test] fn double() {
        for (sc, k, want) in [(Scheme::Flypy, "vs", "zhong"), (Scheme::Flypy, "ah", "ang"), (Scheme::Flypy, "gk", "guai"), (Scheme::Zrm, "vs", "zhong"), (Scheme::Zrm, "bn", "bin"), (Scheme::Mspy, "x;", "xing"), (Scheme::Mspy, "or", "er"), (Scheme::Sogou, "ly", "lv"), (Scheme::Flypy, "ul", "shuang")] {
            assert_eq!(best(&Pinyin::new(sc, 0), k), vec![(0, want)], "{sc:?} {k}");
        }
    }
    #[test] fn t9() { let p = Pinyin::new(Scheme::T9, 0); let b = best(&p, "64"); assert!(b.contains(&(0, "ni")) && b.contains(&(0, "mi"))); }
    #[test] fn typo() { let p = Pinyin::default(); let mut v = vec![]; p.edges(b"zhogn", 5, &mut v); assert!(v.iter().any(|e| e.kind == Kind::Typo && SYL[e.lo as usize] == "zhong")); }
    #[test] fn fuzz() { let p = Pinyin::new(Scheme::Full, fuzzy::SH | fuzzy::ENG); let mut v = vec![]; p.edges(b"sen", 3, &mut v); let f: Vec<_> = v.iter().filter(|e| e.kind == Kind::Fuzzy && e.start == 0).map(|e| SYL[e.lo as usize]).collect(); assert_eq!(f, vec!["seng", "shen", "sheng"]); }
}
