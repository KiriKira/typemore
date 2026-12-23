//! Romaji -> hiragana, one key at a time. Table follows the usual Hepburn/Kunrei mix used by IMEs.
const T: &[(&str, &str)] = &[
("a","あ"),("i","い"),("u","う"),("e","え"),("o","お"),("yi","い"),("wu","う"),("whu","う"),
("ka","か"),("ki","き"),("ku","く"),("ke","け"),("ko","こ"),("ca","か"),("cu","く"),("co","こ"),("ci","し"),("ce","せ"),
("ga","が"),("gi","ぎ"),("gu","ぐ"),("ge","げ"),("go","ご"),("sa","さ"),("si","し"),("shi","し"),("su","す"),("se","せ"),("so","そ"),
("za","ざ"),("zi","じ"),("ji","じ"),("zu","ず"),("ze","ぜ"),("zo","ぞ"),("ta","た"),("ti","ち"),("chi","ち"),("tu","つ"),("tsu","つ"),("te","て"),("to","と"),
("da","だ"),("di","ぢ"),("du","づ"),("de","で"),("do","ど"),("na","な"),("ni","に"),("nu","ぬ"),("ne","ね"),("no","の"),
("ha","は"),("hi","ひ"),("hu","ふ"),("fu","ふ"),("he","へ"),("ho","ほ"),("ba","ば"),("bi","び"),("bu","ぶ"),("be","べ"),("bo","ぼ"),
("pa","ぱ"),("pi","ぴ"),("pu","ぷ"),("pe","ぺ"),("po","ぽ"),("ma","ま"),("mi","み"),("mu","む"),("me","め"),("mo","も"),
("ya","や"),("yu","ゆ"),("yo","よ"),("ra","ら"),("ri","り"),("ru","る"),("re","れ"),("ro","ろ"),("wa","わ"),("wo","を"),("wi","うぃ"),("we","うぇ"),("nn","ん"),("xn","ん"),("n'","ん"),
("kya","きゃ"),("kyi","きぃ"),("kyu","きゅ"),("kye","きぇ"),("kyo","きょ"),("gya","ぎゃ"),("gyi","ぎぃ"),("gyu","ぎゅ"),("gye","ぎぇ"),("gyo","ぎょ"),
("sya","しゃ"),("syi","しぃ"),("syu","しゅ"),("sye","しぇ"),("syo","しょ"),("sha","しゃ"),("shu","しゅ"),("she","しぇ"),("sho","しょ"),
("zya","じゃ"),("zyi","じぃ"),("zyu","じゅ"),("zye","じぇ"),("zyo","じょ"),("ja","じゃ"),("ju","じゅ"),("je","じぇ"),("jo","じょ"),("jya","じゃ"),("jyi","じぃ"),("jyu","じゅ"),("jye","じぇ"),("jyo","じょ"),
("tya","ちゃ"),("tyi","ちぃ"),("tyu","ちゅ"),("tye","ちぇ"),("tyo","ちょ"),("cha","ちゃ"),("chu","ちゅ"),("che","ちぇ"),("cho","ちょ"),("cya","ちゃ"),("cyu","ちゅ"),("cye","ちぇ"),("cyo","ちょ"),
("dya","ぢゃ"),("dyi","ぢぃ"),("dyu","ぢゅ"),("dye","ぢぇ"),("dyo","ぢょ"),("tsa","つぁ"),("tsi","つぃ"),("tse","つぇ"),("tso","つぉ"),("tha","てゃ"),("thi","てぃ"),("t'i","てぃ"),("thu","てゅ"),("the","てぇ"),("tho","てょ"),
("dha","でゃ"),("dhi","でぃ"),("d'i","でぃ"),("dhu","でゅ"),("dhe","でぇ"),("dho","でょ"),("twu","とぅ"),("t'u","とぅ"),("dwu","どぅ"),("d'u","どぅ"),
("nya","にゃ"),("nyi","にぃ"),("nyu","にゅ"),("nye","にぇ"),("nyo","にょ"),("hya","ひゃ"),("hyi","ひぃ"),("hyu","ひゅ"),("hye","ひぇ"),("hyo","ひょ"),
("fa","ふぁ"),("fi","ふぃ"),("fe","ふぇ"),("fo","ふぉ"),("fya","ふゃ"),("fyu","ふゅ"),("fyo","ふょ"),("bya","びゃ"),("byi","びぃ"),("byu","びゅ"),("bye","びぇ"),("byo","びょ"),
("pya","ぴゃ"),("pyi","ぴぃ"),("pyu","ぴゅ"),("pye","ぴぇ"),("pyo","ぴょ"),("mya","みゃ"),("myi","みぃ"),("myu","みゅ"),("mye","みぇ"),("myo","みょ"),("rya","りゃ"),("ryi","りぃ"),("ryu","りゅ"),("rye","りぇ"),("ryo","りょ"),
("va","ゔぁ"),("vi","ゔぃ"),("vu","ゔ"),("ve","ゔぇ"),("vo","ゔぉ"),("vyu","ゔゅ"),("qa","くぁ"),("qi","くぃ"),("qu","く"),("qe","くぇ"),("qo","くぉ"),("kwa","くぁ"),("gwa","ぐぁ"),("wha","うぁ"),("whi","うぃ"),("whe","うぇ"),("who","うぉ"),
("xa","ぁ"),("xi","ぃ"),("xu","ぅ"),("xe","ぇ"),("xo","ぉ"),("la","ぁ"),("li","ぃ"),("lu","ぅ"),("le","ぇ"),("lo","ぉ"),("xya","ゃ"),("xyu","ゅ"),("xyo","ょ"),("lya","ゃ"),("lyu","ゅ"),("lyo","ょ"),
("xtu","っ"),("xtsu","っ"),("ltu","っ"),("ltsu","っ"),("xwa","ゎ"),("lwa","ゎ"),("xka","ヵ"),("xke","ヶ"),("-","ー"),
];

/// `alt[i]` is a second reading of `kana[i]`: "konnichiha" is こんいちは by the usual "nn" = ん rule, but
/// people also mean こんにちは. The lattice tries both and keeps whichever makes sense.
#[derive(Default, Clone)]
pub struct Composer { pub kana: Vec<char>, pub alt: Vec<char>, pub pending: String, after_nn: bool }

fn lookup(s: &str) -> Option<&'static str> { T.iter().find(|t| t.0 == s).map(|t| t.1) }
fn is_prefix(s: &str) -> bool { T.iter().any(|t| t.0.len() > s.len() && t.0.starts_with(s)) }

impl Composer {
    pub fn clear(&mut self) { self.kana.clear(); self.alt.clear(); self.pending.clear(); self.after_nn = false; }
    fn emit(&mut self, c: char) {
        let alt = if self.after_nn { match c { 'あ' => 'な', 'い' => 'に', 'う' => 'ぬ', 'え' => 'ね', 'お' => 'の', _ => '\0' } } else { '\0' };
        self.after_nn = false; self.kana.push(c); self.alt.push(alt);
    }
    pub fn set_last(&mut self, c: char) { if let Some(k) = self.kana.last_mut() { *k = c; *self.alt.last_mut().unwrap() = '\0'; } }
    /// Drop the first `n` kana (they were converted and settled).
    pub fn drain(&mut self, n: usize) -> Vec<char> { self.alt.drain(..n); self.kana.drain(..n).collect() }
    pub fn prepend(&mut self, k: &[char]) { self.kana.splice(0..0, k.iter().copied()); self.alt.splice(0..0, k.iter().map(|_| '\0')); }
    pub fn is_empty(&self) -> bool { self.kana.is_empty() && self.pending.is_empty() }
    pub fn key(&mut self, c: char) {
        if !c.is_ascii() { self.flush(); self.emit(c); return; }
        self.pending.push(c.to_ascii_lowercase());
        loop {
            if self.pending.is_empty() { return; }
            if let Some(k) = lookup(&self.pending) { let nn = self.pending == "nn"; for x in k.chars() { self.emit(x); } self.after_nn = nn; self.pending.clear(); return; }
            if is_prefix(&self.pending) { return; }
            let b = self.pending.as_bytes();
            if b[0] == b'n' && b.len() > 1 { self.emit('ん'); }
            else if b.len() > 1 && (b[0] == b[1] || (b[0] == b't' && b[1] == b'c')) && b[0].is_ascii_lowercase() { self.emit('っ'); }
            else { let c = b[0] as char; self.emit(c); }
            self.pending.remove(0);
        }
    }
    /// Decide what a dangling "n" means once input is over.
    pub fn flush(&mut self) { let p = std::mem::take(&mut self.pending); if p == "n" { self.emit('ん'); } else { for c in p.chars() { self.emit(c); } } }
    pub fn backspace(&mut self) -> bool { self.after_nn = false; if self.pending.pop().is_some() { return true; } self.alt.pop(); self.kana.pop().is_some() }
    pub fn display(&self) -> String { self.kana.iter().chain(self.pending.chars().collect::<Vec<_>>().iter()).collect() }
    /// Kana that could come next given the pending consonants.
    pub fn next_kana(&self) -> Vec<char> { if self.pending.is_empty() { return vec![]; } let mut v: Vec<char> = T.iter().filter(|t| t.0.starts_with(&self.pending)).filter_map(|t| t.1.chars().next()).collect(); v.sort_unstable(); v.dedup(); v }
}

/// The ゛゜小 key: cycles the last kana through its variants.
pub fn modify(c: char) -> char {
    const CYC: &[&str] = &["かが","きぎ","くぐ","けげ","こご","さざ","しじ","すず","せぜ","そぞ","ただ","ちぢ","つっづ","てで","とど","はばぱ","ひびぴ","ふぶぷ","へべぺ","ほぼぽ","あぁ","いぃ","うぅゔ","えぇ","おぉ","やゃ","ゆゅ","よょ","わゎ"];
    for s in CYC { let v: Vec<char> = s.chars().collect(); if let Some(i) = v.iter().position(|&x| x == c) { return v[(i + 1) % v.len()]; } }
    c
}
pub fn to_katakana(s: &str) -> String { s.chars().map(|c| if ('ぁ'..='ゖ').contains(&c) { char::from_u32(c as u32 + 0x60).unwrap() } else { c }).collect() }

#[cfg(test)]
mod tests {
    use super::*;
    fn c(s: &str) -> String { let mut k = Composer::default(); for x in s.chars() { k.key(x); } k.display() }
    #[test] fn words() {
        for (r, k) in [("konnichiha", "こんいちは"), ("konnnichiha", "こんにちは"), ("gakkou", "がっこう"), ("shinjuku", "しんじゅく"), ("matcha", "まっちゃ"), ("kon'ya", "こんや"), ("paathi-", "ぱあてぃー"), ("honn", "ほん"), ("ky", "ky"), ("kinnyuu", "きんゆう"), ("tennki", "てんき")] { assert_eq!(c(r), k, "{r}"); }
    }
    #[test] fn nn_alt() { let mut k = Composer::default(); for x in "konnichiha".chars() { k.key(x); } assert_eq!(k.alt[2], 'に'); }
    #[test] fn flush_n() { let mut k = Composer::default(); for x in "hon".chars() { k.key(x); } assert_eq!(k.display(), "ほn"); k.flush(); assert_eq!(k.display(), "ほん"); }
    #[test] fn dakuten() { assert_eq!(modify('は'), 'ば'); assert_eq!(modify('ば'), 'ぱ'); assert_eq!(modify('ぱ'), 'は'); assert_eq!(modify('つ'), 'っ'); }
}
