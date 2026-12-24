//! Cell dictionaries of Sogou, QQ and Baidu, and the two files Microsoft Pinyin writes. None of them is documented; the
//! layouts are the ones the open-source converters have worked out, checked against real files.
//! Everything read here comes from strangers, so nothing may index without a check.
use super::{Row, Source};

pub(super) struct Rd<'a> { b: &'a [u8], p: usize }
impl<'a> Rd<'a> {
    pub fn at(b: &'a [u8], p: usize) -> Self { Self { b, p } }
    fn take(&mut self, n: usize) -> Option<&'a [u8]> { let s = self.b.get(self.p..self.p.checked_add(n)?)?; self.p += n; Some(s) }
    fn u8(&mut self) -> Option<u8> { Some(self.take(1)?[0]) }
    fn u16(&mut self) -> Option<usize> { self.take(2).map(|x| u16::from_le_bytes([x[0], x[1]]) as usize) }
    pub fn u32(&mut self) -> Option<usize> { self.take(4).map(|x| u32::from_le_bytes(x.try_into().unwrap()) as usize) }
    /// `n` bytes of UTF-16.
    fn text(&mut self, n: usize) -> Option<String> { self.take(n).map(utf16) }
}
pub(super) fn utf16(b: &[u8]) -> String { let u: Vec<u16> = b.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).take_while(|&c| c != 0).collect(); String::from_utf16_lossy(&u) }

pub(super) fn read(b: &[u8]) -> Option<Source> {
    if b.len() > 0x1544 && b[..4] == [0x40, 0x15, 0, 0] && b[6..8] == *b"S\x01" { return scel(b); }
    if b.starts_with(b"biptbdsw") { return Some(bdict(b)); }
    if b.starts_with(b"mschxudp") { return Some(phrases(b)); }
    if b.starts_with(&[0x55, 0xAA, 0x88, 0x81]) { return Some(self_study(b)); }
    if b.len() > 0x40 { if let Some(s) = qpyd(b) { return Some(s); } }
    None
}

/// Sogou .scel; QQ's .qcel is the same thing.
fn scel(b: &[u8]) -> Option<Source> {
    let mut r = Rd::at(b, 0x1540); let n = r.u32()?; let mut py: Vec<(usize, String)> = Vec::with_capacity(n.min(1000));
    for _ in 0..n.min(1000) { let (i, l) = (r.u16()?, r.u16()?); py.push((i, r.text(l)?)); }
    let mut rows = vec![];
    while let (Some(same), Some(l)) = (r.u16(), r.u16()) {
        // What follows the words is a list of deleted ones ("DELTBL"), which cannot be mistaken for a word.
        if same == 0 || l == 0 || l > 256 || l % 2 != 0 || same > 4096 { break; }
        let Some(k) = r.take(l) else { break };
        let code: Vec<&str> = k.chunks_exact(2).map(|c| { let i = u16::from_le_bytes([c[0], c[1]]) as usize; if py.get(i).is_some_and(|x| x.0 == i) { &*py[i].1 } else { const L: &str = "abcdefghijklmnopqrstuvwxyz"; i.checked_sub(py.len()).and_then(|i| L.get(i..i + 1)).unwrap_or("?") } }).collect();
        let code = code.join(" "); let mut ok = true;
        for _ in 0..same { let Some(w) = r.u16().and_then(|n| r.text(n)) else { ok = false; break }; let Some(x) = r.u16().and_then(|n| r.take(n)) else { ok = false; break };
            let weight = if x.len() >= 2 { u16::from_le_bytes([x[0], x[1]]) as f32 } else { 0.0 }; rows.push(Row { text: w, code: code.clone(), weight, ..Row::default() }); }
        if !ok { break; }
    }
    let t = utf16(&b[0x130..0x338]); Some(Source { format: "搜狗细胞词库", title: (!t.is_empty()).then_some(t), rows, ..Source::default() })
}

/// Baidu .bdict, and .bcd from phones.
fn bdict(b: &[u8]) -> Source {
    const S: [&str; 24] = ["c", "d", "b", "f", "g", "h", "ch", "j", "k", "l", "m", "n", "", "p", "q", "r", "s", "t", "sh", "zh", "w", "x", "y", "z"];
    const Y: [&str; 33] = ["uang", "iang", "iong", "ang", "eng", "ian", "iao", "ing", "ong", "uai", "uan", "ai", "an", "ao", "ei", "en", "er", "ua", "ie", "in", "iu", "ou", "ia", "ue", "ui", "un", "uo", "a", "e", "i", "o", "u", "v"];
    let mut r = Rd::at(b, 0x350); let mut rows = vec![];
    let mut one = |r: &mut Rd| -> Option<()> {
        let mut n = r.u16()?; let weight = r.u16()? as f32; let mut mixed = false; let mut words = 0;
        if n == 0 { n = r.u16()?; words = r.u16()?; mixed = true; if n == 0 || words == 0 { return None; } } else if n > 64 { return None; } else if b.get(r.p..r.p + 2)? == [0, 0] { r.u16()?; words = r.u16()?; mixed = true; }
        if mixed { if n > 256 || words > 256 { return None; } let code = r.text(n * 2)?; let text = r.text(words * 2)?; rows.push(Row { text, code, weight, ..Row::default() }); return Some(()); }
        let first = b[r.p]; if first as usize >= S.len() && first != 0xFF { let t = String::from_utf8_lossy(r.take(n)?).into_owned(); rows.push(Row { text: t, weight, ..Row::default() }); return Some(()); }
        let mut code = String::new();
        for _ in 0..n { let (s, y) = (r.u8()?, r.u8()?); if !code.is_empty() { code.push(' '); } if s == 0xFF { code.push(y as char); } else { code.push_str(S.get(s as usize)?); code.push_str(Y.get(y as usize)?); } }
        let text = r.text(n * 2)?; rows.push(Row { text, code, weight, ..Row::default() }); Some(())
    };
    while one(&mut r).is_some() {}
    let t = b.get(0x90..0xD0).map(utf16).unwrap_or_default(); Source { format: "百度分类词库", title: (!t.is_empty()).then_some(t), rows, ..Source::default() }
}

/// QQ Pinyin .qpyd: an index of ten bytes a word, then the words, all of it deflated.
fn qpyd(b: &[u8]) -> Option<Source> {
    let at = Rd::at(b, 0x38).u32()?; let z = b.get(at..)?; if z.len() < 8 || z[0] != 0x78 { return None; }
    let d = miniz_oxide::inflate::decompress_to_vec_zlib_with_limit(z, super::MAX_FILE).ok()?;
    let first = Rd::at(&d, 6).u32()?; let mut rows = vec![];
    for i in (0..first).step_by(10) {
        let Some(e) = d.get(i..i + 10) else { break }; let (k, w) = (e[0] as usize, e[1] as usize); let o = u32::from_le_bytes(e[6..10].try_into().unwrap()) as usize;
        let (Some(c), Some(t)) = (d.get(o..o.saturating_add(k)), d.get(o.saturating_add(k)..o.saturating_add(k + w))) else { continue };
        rows.push(Row { text: utf16(t), code: String::from_utf8_lossy(c).into_owned(), ..Row::default() });
    }
    // The header has a readable part with the name in it.
    let name = b.get(0x60..at).map(utf16_all).and_then(|s| s.split("Name:").nth(1).and_then(|s| s.split(['\r', '\n']).next().map(|s| s.trim().to_string()))).filter(|s| !s.is_empty());
    (!rows.is_empty()).then_some(Source { format: "QQ 拼音分类词库", title: name, rows, ..Source::default() })
}
fn utf16_all(b: &[u8]) -> String { let u: Vec<u16> = b.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect(); String::from_utf16_lossy(&u) }

/// User-defined phrases exported from Windows 10 and 11.
fn phrases(b: &[u8]) -> Source {
    let mut rows = vec![]; let mut r = Rd::at(b, 0x10);
    if let (Some(index), Some(start), Some(end), Some(n)) = (r.u32(), r.u32(), r.u32(), r.u32()) {
        let off: Vec<usize> = (0..n.min(b.len() / 4)).map_while(|i| Rd::at(b, index.checked_add(i * 4)?).u32()).collect();
        for (i, &o) in off.iter().enumerate() {
            let e = off.get(i + 1).copied().unwrap_or(end.saturating_sub(start)); let Some(rec) = b.get(start.saturating_add(o)..start.saturating_add(e)) else { continue };
            if rec.len() < 20 || rec[..4] != [0x10, 0, 0x10, 0] { continue; } let w = u16::from_le_bytes([rec[4], rec[5]]) as usize;
            let (Some(code), Some(text)) = (rec.get(16..w), rec.get(w..)) else { continue }; rows.push(Row { text: utf16(text), code: utf16(code), short: true, ..Row::default() });
        }
    }
    Source { format: "微软自定义短语", rows, ..Source::default() }
}

/// What Microsoft Pinyin has learned (ChsPinyinUDL.dat). It has the readings as numbers of its own, so they are worked out anew.
fn self_study(b: &[u8]) -> Source {
    let n = Rd::at(b, 12).u32().unwrap_or(0).min(b.len() / 60);
    let rows = (0..n).filter_map(|i| { let o = 0x2400 + i * 60; let l = *b.get(o + 10)? as usize; if l == 0 || l > 12 { return None; } Some(Row { text: utf16(b.get(o + 12..o + 12 + l * 2)?), uses: 1.0, ..Row::default() }) }).collect();
    Source { format: "微软拼音自学习词库", rows, ..Source::default() }
}
