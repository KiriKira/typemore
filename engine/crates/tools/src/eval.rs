//! Accuracy and latency on held-out text: `text \t pin yin` per line.
use typemore_core::{bin::Container, pinyin::Scheme, user::User, zh::Zh, zhdict::ZhDict, zhuyin};
use std::{fs, hash::{Hash, Hasher}, path::Path, sync::Arc, time::Instant};

fn scheme(s: &str) -> Scheme { match s { "t9" => Scheme::T9, "flypy" => Scheme::Flypy, "zrm" => Scheme::Zrm, "mspy" => Scheme::Mspy, "sogou" => Scheme::Sogou, "zhuyin" | "tones" => Scheme::Zhuyin, _ => Scheme::Full } }
pub fn zh(bin: &str, test: &str, scheme: &str) {
    let mut d = ZhDict::open(Path::new(bin)).unwrap();
    // A folder that `import` filled.
    if let Ok(b) = std::env::var("BOOKS") { let b = typemore_core::book::index::chinese(Path::new(&b), &d); d.set_book(b); } let d = Arc::new(d);
    let mut z = Zh::new(d, User::default()); z.learn = false; z.predict = false; z.emoji = false; if std::env::var("PLAIN").is_err() { english(&mut z, bin); }
    let sc = self::scheme(scheme); let pin = typemore_core::pinyin::Pinyin::new(sc, 0); let mut unspelled = std::collections::BTreeSet::new();
    z.configure(sc, 0, true);
    let t9 = |c: u8| b"22233344455566677778889999"[(c - b'a') as usize];
    // SLIP=wrong|swap|drop|extra: one such mistake somewhere in every sentence, with no word of where the finger was.
    let slip = std::env::var("SLIP").unwrap_or_default(); let mut r = 88172645463325252u64; let mut rnd = |n: usize| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) as usize % n };
    let show = std::env::var("SHOW").is_ok();
    // SUM=1: a checksum of every candidate after every key. A change that is only meant to be faster leaves it as it is.
    let mut sum = std::env::var("SUM").is_ok().then(std::hash::DefaultHasher::new);
    let (mut n, mut ok, mut top3, mut top5, mut ch, mut chok) = (0, 0, 0, 0, 0, 0); let mut effort = 0.0; let mut lat: Vec<u32> = vec![];
    // USED=sentences: they were written before with full pinyin, the way `effort` picks, so that the words in them are known.
    if let Ok(f) = std::env::var("USED") { z.configure(Scheme::Full, 0, true); z.learn = true; for l in fs::read_to_string(f).unwrap().lines() { let (text, py) = l.split_once('\t').unwrap(); z.committed_other(); for k in py.bytes().filter(|c| *c != b' ') { z.push(k, &[]); } self::effort(&mut z, text); } z.learn = false; z.configure(sc, 0, true); println!("  words known: {}", z.user.len()); }
    for l in fs::read_to_string(test).unwrap().lines() {
        let (text, py) = l.split_once('\t').unwrap();
        let keys: Vec<u8> = if sc == Scheme::Zhuyin { py.split(' ').flat_map(|y| typemore_core::pinyin::id(y).map_or(vec![], |i| zhuyin::NAMES[i as usize].chars().chain((scheme == "tones").then_some('ˋ')).filter_map(zhuyin::byte).collect())).collect() } else if scheme == "abbr" { py.split(' ').map(|s| s.as_bytes()[0]).collect() } else if sc.is_double() { py.split(' ').flat_map(|y| pin.double_keys(y).unwrap_or_else(|| { unspelled.insert(y.to_string()); [b'a', b'a'] })).collect() } else { py.bytes().filter(|c| *c != b' ').map(|c| if sc == Scheme::T9 { t9(c) } else { c }).collect() };
        z.committed_other(); let keys = if slip.is_empty() { keys } else { slipped(keys, &slip, &mut rnd) };
        for k in keys { let t = Instant::now(); z.push(k, &[]); lat.push(t.elapsed().as_nanos() as u32); if let Some(h) = &mut sum { (0..z.count()).for_each(|i| z.text(i).hash(h)); } }
        let got = z.text(0).unwrap_or_default(); n += 1;
        if got == text { ok += 1; } else if show { println!("{text}\t{got}"); }
        if (0..3).any(|i| z.text(i).as_deref() == Some(text)) { top3 += 1; } if (0..5).any(|i| z.text(i).as_deref() == Some(text)) { top5 += 1; } if slip.is_empty() { effort += self::effort(&mut z, text); }
        ch += text.chars().count(); chok += text.chars().zip(got.chars()).filter(|(a, b)| a == b).count();
    }
    lat.sort_unstable(); let p = |q: f64| lat[((lat.len() - 1) as f64 * q) as usize] as f64 / 1000.0;
    println!("{scheme:>6}  sentences {n}  exact {:.1}%  top3 {:.1}%  top5 {:.1}%  char {:.2}%  effort {:.3}   per key: p50 {:.0}us p95 {:.0}us p99 {:.0}us max {:.0}us", 100.0 * ok as f64 / n as f64, 100.0 * top3 as f64 / n as f64, 100.0 * top5 as f64 / n as f64, 100.0 * chok as f64 / ch as f64, effort / n as f64, p(0.5), p(0.95), p(0.99), p(1.0));
    if let Some(h) = sum { println!("  checksum {:016x}", h.finish()); }
    if !unspelled.is_empty() { println!("  no keys for {unspelled:?}"); }
    #[cfg(feature = "prof")] prof();
}
/// The same sentences written one after the other by somebody whose choices are learned, each in pieces of 1 to `max` characters or, with 0, at once: how much comes out right on its own, next to what would without learning.
/// Then what one more choice does to somebody who has written all that: of two words that sound the same the second is chosen once, and typed again it should come first.
pub fn learn(bin: &str, test: &str, scheme: &str, max: usize) {
    let d = Arc::new(ZhDict::open(Path::new(bin)).unwrap()); let sc = self::scheme(scheme); let pin = typemore_core::pinyin::Pinyin::new(sc, 0); let show = std::env::var("SHOW").is_ok();
    let keys = |py: &[&str]| -> Vec<u8> { if sc.is_double() { py.iter().flat_map(|y| pin.double_keys(y).unwrap_or([b'a', b'a'])).collect() } else { py.concat().bytes().map(|c| if sc == Scheme::T9 { b"22233344455566677778889999"[(c - b'a') as usize] } else { c }).collect() } };
    let new = || { let mut z = Zh::new(d.clone(), User::default()); z.predict = false; z.emoji = false; english(&mut z, bin); z.configure(sc, 0, true); z }; let (mut z, mut plain) = (new(), new()); plain.learn = false;
    let mut r = 88172645463325252u64; let mut rnd = |n: usize| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) as usize % n }; let (mut n, mut ok, mut top5, mut without, mut effort) = (0, 0, 0, 0, 0.0);
    for l in fs::read_to_string(test).unwrap().lines() {
        let (text, py) = l.split_once('\t').unwrap(); let (t, py): (Vec<char>, Vec<&str>) = (text.chars().collect(), py.split(' ').collect()); if t.len() != py.len() { continue; } z.committed_other(); plain.committed_other(); let mut i = 0;
        while i < t.len() {
            let k = if max == 0 { t.len() } else { (1 + rnd(max)).min(t.len() - i) }; let want: String = t[i..i + k].iter().collect(); for c in keys(&py[i..i + k]) { z.push(c, &[]); plain.push(c, &[]); } i += k; let is = |z: &Zh, i: usize| z.text(i).as_ref() == Some(&want);
            n += 1; ok += is(&z, 0) as usize; top5 += (0..5).any(|i| is(&z, i)) as usize; without += is(&plain, 0) as usize; if show && !is(&z, 0) && is(&plain, 0) { println!("{want}\t{}", z.text(0).unwrap_or_default()); } effort += choose(&mut z, &want); choose(&mut plain, &want);
        }
    }
    let mut pairs: Vec<(f32, u32)> = d.children(0).flat_map(|a| d.children(a)).filter(|&b| d.node_words(b).len() > 1).map(|b| (d.cost(d.node_words(b).start), b)).collect(); pairs.sort_by(|a, b| a.0.total_cmp(&b.0));
    let (mut all, mut once) = (0, 0);
    for (_, b) in pairs.into_iter().take(1500).step_by(5) {
        let syl = d.node_key(b); let k = keys(&syl.iter().map(|&s| typemore_core::zh::syllable(s)).collect::<Vec<_>>()); let ty = |z: &mut Zh| { z.forget_context(); for &c in &k { z.push(c, &[]); } }; ty(&mut z);
        let Some((i, t)) = (1..6).filter_map(|i| Some((i, z.text(i)?))).find(|(i, t)| z.is_whole(*i) && t.chars().count() == 2 && d.find(&syl, t).is_some()) else { z.clear(); continue }; z.select(i); ty(&mut z); all += 1;
        if z.text(0).as_ref() == Some(&t) { once += 1; } else if show { println!("{t} once\t{}", z.text(0).unwrap_or_default()); } z.clear(); z.erased(2);
    }
    let of = |a: usize, b: usize| 100.0 * a as f64 / b.max(1) as f64;
    println!("{scheme:>6}  pieces {n}  learning {:.1}%  top5 {:.1}%  without {:.1}%  effort {:.3}  words {}   chosen once and first {:.1}% of {all}", of(ok, n), of(top5, n), of(without, n), effort / n as f64, z.user.len(), of(once, all));
}
/// English words and Japanese names may turn up within sentences, as they do on the phone.
fn english(z: &mut Zh, bin: &str) { if let Ok(d) = Container::open(&Path::new(bin).with_file_name("en.bin")).and_then(typemore_core::en::EnDict::new) { z.set_english(Some(&Arc::new(d))); } if let Ok(j) = typemore_core::japan::Japan::open(&Path::new(bin).with_file_name("jp.bin")) { z.japan = Some(Arc::new(j)); } }
/// What it takes to get `text` out of the candidates, always choosing the one that gets furthest: every choice counts 1, and
/// every candidate in front of it, which has to be read first, a tenth.
fn effort(z: &mut Zh, text: &str) -> f64 { let sum = choose(z, text); z.committed_other(); sum }
fn choose(z: &mut Zh, text: &str) -> f64 {
    let (mut left, mut sum) = (text, 0.0);
    while !left.is_empty() {
        let Some((i, l)) = (0..z.count().min(200)).filter_map(|i| z.text(i).filter(|t| left.starts_with(t.as_str())).map(|t| (i, t.len()))).max_by_key(|x| (x.1, std::cmp::Reverse(x.0))) else { sum += 5.0; break };
        sum += 1.0 + 0.1 * i as f64; left = &left[l..]; z.select(i); if !z.is_composing() { break; }
    }
    if z.is_composing() { z.committed_other(); } sum
}
fn slipped(mut k: Vec<u8>, how: &str, rnd: &mut impl FnMut(usize) -> usize) -> Vec<u8> {
    const ADJ: [&str; 26] = ["qwsz", "vghn", "xdfv", "serfcx", "wsdr", "drtgvc", "ftyhbv", "gyujnb", "ujko", "huikmn", "jiolm", "kop", "njk", "bhjm", "iklp", "ol", "wa", "edft", "awedxz", "rfgy", "yhji", "cfgb", "qase", "zsdc", "tghu", "asx"];
    let i = rnd(k.len()); let near = |c: u8, r: usize| if c.is_ascii_lowercase() { let a = ADJ[(c - b'a') as usize].as_bytes(); a[r % a.len()] } else { c };
    match how { "wrong" => k[i] = near(k[i], rnd(64)), "swap" => if i + 1 < k.len() { k.swap(i, i + 1) }, "drop" => { k.remove(i); } "extra" => { let c = if rnd(2) == 0 { k[i] } else { near(k[i], rnd(64)) }; k.insert(i, c); } _ => panic!("no such slip") }
    k
}
#[cfg(feature = "prof")] pub fn prof() { let p = unsafe { typemore_core::zh::PROF }; println!("  lattice {}us  collect {}us  cands {}  states {}", p.0 / p.4 / 1000, p.1 / p.4 / 1000, p.2 / p.4, p.3 / p.4); }
/// Interactive-ish: print candidates for each input.
pub fn show(bin: &str, inputs: &[&str]) {
    let d = Arc::new(ZhDict::open(Path::new(bin)).unwrap());
    let mut z = Zh::new(d, User::default()); english(&mut z, bin);
    for i in inputs {
        z.committed_other(); if i.bytes().next().is_some_and(|c| c.is_ascii_digit()) { z.configure(Scheme::T9, 0, true) } else if z.scheme() == Scheme::T9 { z.configure(Scheme::Full, 0, true) }
        for c in i.bytes() { z.push(c, &[]); }
        println!("{i} [{}] ({}) {}", z.preedit(), z.count(), (0..12).filter_map(|k| z.text(k)).collect::<Vec<_>>().join(" "));
    }
}

/// The same sentences committed a few characters at a time, wherever the pauses happen to fall, also inside a word.
pub fn pieces(bin: &str, test: &str, max: usize) {
    let d = Arc::new(ZhDict::open(Path::new(bin)).unwrap()); let mut z = Zh::new(d, User::default()); z.learn = false; z.emoji = false; z.configure(Scheme::Full, 0, true);
    let mut r = 88172645463325252u64; let mut rnd = |n: usize| { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r >> 11) as usize % n }; let show = std::env::var("SHOW").is_ok();
    let (mut n, mut first, mut five, mut told) = (0, 0, 0, 0); let (mut lat, mut sel) = (vec![], vec![]);
    for l in fs::read_to_string(test).unwrap().lines() {
        let (text, py) = l.split_once('\t').unwrap(); let (t, p): (Vec<char>, Vec<&str>) = (text.chars().collect(), py.split(' ').collect()); if t.len() != p.len() { continue; }
        z.committed_other(); let mut i = 0;
        // 0: between words only. The engine splits the sentence itself.
        let mut cuts = if max == 0 { for c in p.concat().bytes() { z.push(c, &[]); } if z.text(0).as_deref() != Some(text) { continue; } let mut w = z.word_lengths(); w.reverse(); z.committed_other(); w } else { vec![] };
        while i < t.len() {
            let k = if max == 0 { cuts.pop().unwrap() } else { (1 + rnd(max)).min(t.len() - i) }; let want: String = t[i..i + k].iter().collect(); if i > 0 { told += (0..5).any(|c| z.text(c).is_some_and(|x| t[i..].iter().collect::<String>().starts_with(&x))) as usize; }
            for c in p[i..i + k].concat().bytes() { let s = Instant::now(); z.push(c, &[]); lat.push(s.elapsed().as_nanos() as u32); }
            if i > 0 { n += 1; let at = (0..z.count().min(60)).find(|&c| z.text(c).as_deref() == Some(&want)); first += (at == Some(0)) as usize; five += at.is_some_and(|a| a < 5) as usize; if show && at != Some(0) { println!("{}|{want}\t{}", t[..i].iter().collect::<String>(), z.text(0).unwrap_or_default()); } }
            // Get the right text in, whatever it takes.
            let mut left = &t[i..i + k];
            while !left.is_empty() { let s: String = left.iter().collect(); let Some(c) = (0..z.count()).filter_map(|c| z.text(c).filter(|x| s.starts_with(x)).map(|x| (c, x.chars().count()))).max_by_key(|x| (x.1, std::cmp::Reverse(x.0))) else { z.committed_other(); break }; let s = Instant::now(); z.select(c.0); sel.push(s.elapsed().as_nanos() as u32); left = &left[c.1..]; }
            i += k;
        }
    }
    lat.sort_unstable(); sel.sort_unstable(); let p = |v: &[u32], q: f64| v[((v.len() - 1) as f64 * q) as usize] as f64 / 1000.0;
    println!("pieces of 1..{max}: {n}  first {:.2}%  top5 {:.2}%  suggested {:.2}%   key p50 {:.0}us p99 {:.0}us   commit p50 {:.0}us p99 {:.0}us max {:.0}us", 100.0 * first as f64 / n as f64, 100.0 * five as f64 / n as f64, 100.0 * told as f64 / n as f64, p(&lat, 0.5), p(&lat, 0.99), p(&sel, 0.5), p(&sel, 0.99), p(&sel, 1.0));
}
/// `行李:xiang`: what is suggested after the text, and the candidates for the letters.
pub fn show_after(bin: &str, inputs: &[&str]) {
    let d = Arc::new(ZhDict::open(Path::new(bin)).unwrap()); let mut z = Zh::new(d, User::default());
    for i in inputs { let (a, b) = i.split_once(':').unwrap(); z.clear(); z.set_context(a); for c in b.bytes() { z.push(c, &[]); } println!("{i}  {}", (0..10).filter_map(|k| z.text(k)).collect::<Vec<_>>().join(" ")); }
}

pub fn show_ja(bin: &str, inputs: &[&str]) {
    use typemore_core::{ja::Ja, jadict::JaDict};
    let d = Arc::new(JaDict::new(Container::open(Path::new(bin)).unwrap()).unwrap()); let mut j = Ja::new(d, User::default()); let mut worst = 0;
    for i in inputs {
        j.committed_other(); let mut us = vec![]; for c in i.chars() { let t = Instant::now(); j.push(c); us.push(t.elapsed().as_micros()); }
        worst = worst.max(*us.iter().max().unwrap()); println!("{i} [{}] ({}) {}", j.preedit(), j.count(), (0..12).filter_map(|k| j.text(k)).collect::<Vec<_>>().join(" "));
    }
    println!("slowest key {worst}us");
}

pub fn show_en(bin: &str, inputs: &[&str]) {
    use typemore_core::en::{En, EnDict};
    let d = Arc::new(EnDict::new(Container::open(Path::new(bin)).unwrap()).unwrap()); let mut e = En::new(d, User::default()); let mut worst = 0; e.learn = false;
    const ADJ: [&str; 26] = ["qwsz", "vghn", "xdfv", "serfcx", "wsdr", "drtgvc", "ftyhbv", "gyujnb", "ujko", "huikmn", "jiolm", "kop", "njk", "bhjm", "iklp", "ol", "wa", "edft", "awedxz", "rfgy", "yhji", "cfgb", "qase", "zsdc", "tghu", "asx"];
    for i in inputs { e.committed_other(); for w in i.split(' ') { for c in w.chars() { let near: Vec<(u8, f32)> = if c.is_ascii_lowercase() { ADJ[(c as u8 - b'a') as usize].bytes().map(|b| (b, 3.5)).collect() } else { vec![] }; let t = Instant::now(); e.push(c, &near); worst = worst.max(t.elapsed().as_micros()); }
        println!("{w} fix={} {}", e.will_fix(), e.cands().iter().take(8).map(|c| c.text.as_str()).collect::<Vec<_>>().join(" ")); let t = e.text(0).unwrap_or(w).to_string(); e.commit_word(&t, 1.0); println!("   next: {}", e.cands().iter().map(|c| c.text.as_str()).collect::<Vec<_>>().join(" ")); } }
    println!("slowest key {worst}us");
}

/// How somebody slides. `sigma`: how far from the middle of its key a letter is aimed at, in key widths; `hurry`: how much of a movement
/// is still going on when the next one begins, which is what rounds and cuts corners.
struct Hand { sigma: f32, hurry: f32, /** And how much further off it lands in the direction it moves in, for a way of one key width; more for longer ones. */ along: f32, /** Straight lines with rounded corners instead: strokes of quite another make, to see that nothing was tailored to one kind. */ ruler: bool }
/// xorshift, so that every run draws the same strokes.
struct Dice(u64);
impl Dice {
    fn unit(&mut self) -> f32 { let r = &mut self.0; *r ^= *r << 13; *r ^= *r >> 7; *r ^= *r << 17; (*r % 1_000_003) as f32 / 1_000_003.0 }
    fn normal(&mut self) -> f32 { let (a, b) = (self.unit().max(1e-6), self.unit()); (-2.0 * a.ln()).sqrt() * (std::f32::consts::TAU * b).cos() }
}
/// A synthetic stroke the way hands make them: one minimum-jerk movement per letter, timed by distance (Fitts), each beginning before the
/// last has ended, a little bent, with the aim off by some amount for the whole stroke and by more for every letter. The recogniser knows none of this.
fn stroke(word: &str, keys: &typemore_core::glide::Keys, high: f32, hand: &Hand, r: &mut Dice) -> Vec<(f32, f32)> {
    let mut to: Vec<(f32, f32)> = vec![]; let mut from: Vec<(f32, f32)> = vec![]; let (bx, by) = (r.normal() * hand.sigma * 0.4, r.normal() * hand.sigma * 0.4 / high); let mut last = 0;
    for c in word.bytes() { if c == last { continue; } last = c; let k = keys[(c - b'a') as usize]; let s = hand.sigma * if to.is_empty() { 0.8 } else { 0.95 }; to.push((k.0 + bx + r.normal() * s, k.1 + by + r.normal() * s / high)); from.push(k); }
    for i in 1..to.len() { let d = (from[i].0 - from[i - 1].0, (from[i].1 - from[i - 1].1) * high); let l = d.0.hypot(d.1).max(0.1); let e = hand.along * (l.sqrt() * r.normal() * if i + 1 == to.len() { 1.1 } else { 1.0 } + if i + 1 == to.len() { 0.5 } else { 0.0 }); to[i].0 += d.0 / l * e; to[i].1 += d.1 / l * e / high; }
    if hand.ruler {
        let mut p: Vec<(f32, f32)> = vec![]; for w in to.windows(2) { let d = (w[1].0 - w[0].0, w[1].1 - w[0].1); let k = (d.0.hypot(d.1) / 0.1).ceil().max(1.0); for i in 0..k as usize { let t = i as f32 / k; p.push((w[0].0 + d.0 * t, w[0].1 + d.1 * t)); } } p.push(to[to.len() - 1]);
        let round = (hand.hurry * 10.0) as usize; return (0..p.len()).map(|i| { let r = round.min(i).min(p.len() - 1 - i); let w = &p[i - r..=i + r]; let n = w.len() as f32; (w.iter().map(|q| q.0).sum::<f32>() / n, w.iter().map(|q| q.1).sum::<f32>() / n) }).collect();
    }
    let hurry = (hand.hurry * (1.0 + 0.3 * r.normal())).clamp(0.0, 0.8); let bent = r.normal() * 0.05; let mut moves: Vec<(f32, f32, (f32, f32), f32)> = vec![]; let mut at = 0.0f32;
    for w in to.windows(2) { let d = (w[1].0 - w[0].0, w[1].1 - w[0].1); let l = d.0.hypot(d.1 * high); let t = (0.06 + 0.07 * (1.0 + l).log2()) * (0.15 * r.normal()).exp(); let from = match moves.last() { Some(m) => at - hurry * t.min(m.1), None => 0.0 }; moves.push((from, t, d, bent + r.normal() * 0.03)); at = from + t; }
    // OVER: goes past every letter by about so much, in key widths, and comes back while it is already on the way to the next. After the last one it often just lifts.
    let over: f32 = std::env::var("OVER").ok().and_then(|v| v.parse().ok()).unwrap_or(0.0); let mut back = vec![]; let last = moves.len();
    if over > 0.0 { for (i, m) in moves.iter_mut().enumerate() { let l = m.2.0.hypot(m.2.1 * high).max(0.1); let o = (over * (l / 3.0).clamp(0.4, 1.8).sqrt() * (0.4 * r.normal()).exp() / l).min(0.6); let d = m.2; m.2 = (d.0 * (1.0 + o), d.1 * (1.0 + o)); if i + 1 < last || r.unit() < 0.4 { back.push((m.0 + m.1 * 0.8, 0.12, (-d.0 * o, -d.1 * o), 0.0)); if i + 1 == last { at = at.max(m.0 + m.1 * 0.8 + 0.1); } } } moves.extend(back); }
    let end = at - r.unit() * 0.02; let mut out: Vec<(f32, f32)> = vec![]; let mut shake = (0.0f32, 0.0f32); let n = (end * 120.0).max(2.0) as usize;
    for i in 0..=n {
        let t = end * i as f32 / n as f32; let mut p = to[0]; shake = (shake.0 * 0.8 + r.normal() * 0.012, shake.1 * 0.8 + r.normal() * 0.012);
        for &(from, long, d, b) in &moves { let u = ((t - from) / long).clamp(0.0, 1.0); let s = u * u * u * (10.0 - 15.0 * u + 6.0 * u * u); let side = b * (std::f32::consts::PI * s).sin(); p.0 += d.0 * s - d.1 * high * side; p.1 += d.1 * s + d.0 / high * side; }
        let p = (p.0 + shake.0, p.1 + shake.1);
        // The keyboard leaves out points that hardly moved.
        if i < n && out.last().is_some_and(|o| (o.0 - p.0).hypot(o.1 - p.1) < 0.04) { continue; } out.push(p);
    }
    out
}
/// The same strokes for the words of a file of real ones, in the same form, to compare the two (see `real::letters`).
pub fn draw(test: &str, hand: &str) {
    let keys = typemore_core::glide::qwerty(); let mut r = Dice(88172645463325252); let h = named(hand);
    for l in fs::read_to_string(test).unwrap().lines() { let v: Vec<&str> = l.split('\t').collect(); let high: f32 = v[2].parse().unwrap(); let p = stroke(v[1], &keys, high, &h, &mut r); println!("{}\t{}\t{}\t{}", v[0], v[1], v[2], p.iter().enumerate().map(|(i, p)| format!("{},{:.3},{:.3}", i * 8, p.0, p.1)).collect::<Vec<_>>().join(";")); }
}
fn named(hand: &str) -> Hand {
    let v = |s, h, a| Hand { sigma: s, hurry: h, along: a, ruler: false };
    match hand { "careful" => v(0.2, 0.1, 0.13), "normal" => v(0.29, 0.15, 0.19), "hasty" => v(0.38, 0.2, 0.25), "ruler" => Hand { sigma: 0.23, hurry: 0.6, along: 0.0, ruler: true }, x => { let n: Vec<f32> = x.split(',').map(|x| x.parse().unwrap()).collect(); v(n[0], n[1], n.get(2).copied().unwrap_or(0.0)) } }
}
/// Synthetic strokes for what `data/scripts/glide_eval.py` wrote. HAND: careful, normal, hasty, ruler, or two numbers, see `Hand`.
/// HIGH: how much higher than wide the keys are.
/// LIMIT: how many lines, SKIP: how many to leave out first, SEED: other strokes for the same words, SHOW: what went wrong.
pub fn glide(dir: &str, test: &str, hand: &str) {
    use typemore_core::{glide::qwerty, session::{Lang, Session}}; let env = |k: &str, d: usize| std::env::var(k).ok().and_then(|v| v.parse().ok()).unwrap_or(d);
    let h = named(hand);
    let mut s = Session::new(Path::new("/nonexistent")); let open = |n: &str| Container::open(&Path::new(dir).join(n)).unwrap(); let show = std::env::var("SHOW").is_ok(); let keys = qwerty(); let mut r = Dice(88172645463325252 ^ (env("SEED", 0) as u64) << 20);
    let high = std::env::var("HIGH").ok().and_then(|v| v.parse().ok()).unwrap_or(1.3);
    let file = fs::read_to_string(test).unwrap(); let lines: Vec<&str> = file.lines().skip(env("SKIP", 0)).take(env("LIMIT", usize::MAX)).collect(); let zh = lines[0].contains('\t');
    if zh { s.add_pack(open("moe.bin")); s.load(Lang::Zh, open("zh.bin")).unwrap(); } else { s.load(Lang::En, open("en.bin")).unwrap(); s.set_lang(Lang::En); } s.set_learning(false); s.set_predict(false);
    // MIX: every other word is typed, not drawn.
    let mix = std::env::var("MIX").is_ok();
    // HABIT: this hand aims beside every key, by so much for all of them and as much again for each on its own. SHORT: and by so much of the way short of those far from the middle. WARM: how many lines from the end of the file it was watched writing before.
    let habit: f32 = std::env::var("HABIT").ok().and_then(|v| v.parse().ok()).unwrap_or(0.0); let mut own = Dice(0x9E3779B97F4A7C15 ^ (env("SEED", 0) as u64) << 20); let all = (own.normal() * habit, own.normal() * habit / high); let short: f32 = std::env::var("SHORT").ok().and_then(|v| v.parse().ok()).unwrap_or(0.0); let aimed = keys.map(|k| (k.0 + all.0 + own.normal() * habit - (k.0 - 5.0) * short, k.1 + all.1 + own.normal() * habit / high));
    for l in file.lines().rev().take(env("WARM", 0)) { for p in l.split_once('\t').map_or(l, |x| x.1).split('|') { let w = p.replace(' ', ""); let k = s.habit.applied(&keys); let t = typemore_core::glide::trace(&stroke(&w, &aimed, high, &h, &mut r), &[], w.as_bytes(), &k, &keys, high, &s.manner); s.habit.learn(&t); } }
    // P: side=.2,cut=.3 and so on, see `Manner`.
    s.manner = crate::real::manner();
    s.high = high; let (mut lat, mut long, mut n, mut read, mut first, mut four, mut whole, mut sentences, mut chars, mut right) = (vec![], vec![], 0, 0, 0, 0, 0, 0, 0, 0);
    for l in &lines {
        let (text, py) = l.split_once('\t').unwrap_or((l, l)); let mut strokes = vec![];
        for (w, p) in text.split(' ').zip(py.split('|')) {
            let p = stroke(&p.replace(' ', ""), &aimed, high, &h, &mut r); if zh { s.reset(); } s.committed_other(); let t = Instant::now(); s.glide(&p, false); lat.push(t.elapsed().as_nanos() as u32); s.end_glide(); n += 1;
            let is = |i: usize| s.text(i).is_some_and(|t| t.eq_ignore_ascii_case(w)); let good = is(0); first += good as usize; four += (0..4).any(is) as usize; strokes.push(p);
            if zh { let want = py.split('|').nth(strokes.len() - 1).unwrap().replace(' ', "'"); let got = s.zh.as_ref().map(|z| String::from_utf8_lossy(z.input()).trim_end_matches('\'').to_string()).unwrap_or_default(); read += (got == want) as usize; if show && got != want { println!("{w}\t{want}\t{got}\t{}", s.text(0).unwrap_or_default()); } } else if show && !good { println!("{w}\t{}", s.text(0).unwrap_or_default()); }
        }
        if zh { s.reset(); s.committed_other(); for (i, (p, w)) in strokes.iter().zip(py.split('|')).enumerate() { if mix && i % 2 == 1 { for c in w.bytes().filter(|c| *c != b' ') { let t = Instant::now(); s.key(c as char, &[]); long.push(t.elapsed().as_nanos() as u32); } continue; } let t = Instant::now(); s.glide(p, false); long.push(t.elapsed().as_nanos() as u32); s.end_glide(); } sentences += 1; let (got, text) = (s.text(0).unwrap_or_default(), text.replace(' ', "")); whole += (got == text) as usize; chars += text.chars().count(); right += text.chars().zip(got.chars()).filter(|(a, b)| a == b).count(); if show && got != text { println!("= {text}\t{got}"); } }
    }
    lat.sort_unstable(); long.sort_unstable(); let pc = |a: usize, b: usize| 100.0 * a as f64 / b.max(1) as f64; let q = |q: usize| lat[(lat.len() - 1) * q / 100] as f64 / 1000.0;
    if zh { let q = |q: usize| long[(long.len() - 1) * q / 100] as f64 / 1000.0; println!("{hand:>9}  one stroke after the other: sentences {:.1}%  characters {:.1}%   per stroke: p50 {:.0}us p95 {:.0}us p99 {:.0}us max {:.0}us", pc(whole, sentences), pc(right, chars), q(50), q(95), q(99), q(100)); }
    println!("{hand:>9}  strokes {n}{}  first {:.1}%  top4 {:.1}%   per stroke: p50 {:.0}us p95 {:.0}us p99 {:.0}us max {:.0}us", if zh { format!("  pinyin {:.1}%", pc(read, n)) } else { String::new() }, pc(first, n), pc(four, n), q(50), q(95), q(99), q(100));
}
/// Sloppy tapping: every tap lands at a random distance from its key. `tol` is the assumed spread the keyboard
/// uses to weigh neighbours (0 = only the key that was hit counts). SIGMA is in key widths.
pub fn tap(bin: &str, test: &str, sigma: f32, tol: f32) {
    use typemore_core::glide::qwerty; let d = Arc::new(ZhDict::open(Path::new(bin)).unwrap()); let mut z = Zh::new(d, User::default()); z.learn = false; z.predict = false; z.emoji = false; let sc = scheme(&std::env::var("SCHEME").unwrap_or_default()); z.configure(sc, 0, true); let pin = typemore_core::pinyin::Pinyin::new(sc, 0);
    let walk = std::env::var("WALK").is_ok(); let (lim, cap) = if walk { (7.0, 4) } else { (5.0, 2) }; let base: f32 = std::env::var("BASE").ok().and_then(|v| v.parse().ok()).unwrap_or(0.3); let keys = qwerty(); let mut r = 88172645463325252u64; let mut un = move || { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r % 1_000_003) as f32 / 1_000_003.0 }; let mut g = move || { let (a, b) = (un().max(1e-6), un()); (-2.0 * a.ln()).sqrt() * (6.2831853 * b).cos() };
    let (mut n, mut ok, mut ch, mut chok, mut taps, mut miss) = (0, 0, 0, 0, 0, 0); let mut lat: Vec<u32> = vec![];
    for l in fs::read_to_string(test).unwrap().lines() {
        let (text, py) = l.split_once('\t').unwrap(); z.committed_other();
        let typed: Vec<u8> = if sc.is_double() { py.split(' ').flat_map(|y| pin.double_keys(y).unwrap_or([b'a'; 2])).collect() } else { py.bytes().filter(|c| *c != b' ').collect() }; if !typed.iter().all(u8::is_ascii_lowercase) { continue; }
        for c in typed {
            let k = keys[(c - b'a') as usize]; let (x, y) = (k.0 + g() * sigma, k.1 + g() * sigma * 0.76); let dist = |i: usize| { let q = keys[i]; (q.0 - x) * (q.0 - x) + (q.1 - y) * (q.1 - y) };
            let mut o: Vec<usize> = (0..26).collect(); o.sort_by(|a, b| dist(*a).total_cmp(&dist(*b))); let hit = o[0]; taps += 1; miss += (hit as u8 + b'a' != c) as usize;
            let near: Vec<(u8, f32)> = if tol > 0.0 { o[1..5].iter().map(|&i| (i as u8 + b'a', (base + (dist(i) - dist(hit)) / (2.0 * tol * tol)).clamp(0.25, 31.0))).filter(|n| n.1 < lim).take(cap).collect() } else { vec![] };
            let t = Instant::now(); z.push(hit as u8 + b'a', &near); lat.push(t.elapsed().as_nanos() as u32);
        }
        let got = z.text(0).unwrap_or_default(); n += 1; ok += (got == text) as usize; ch += text.chars().count(); chok += text.chars().zip(got.chars()).filter(|(a, b)| a == b).count();
    }
    lat.sort_unstable(); let p = |q: f64| lat[((lat.len() - 1) as f64 * q) as usize] as f64 / 1000.0;
    println!("sigma {sigma} tol {tol}: wrong key {:.1}%  exact {:.1}%  char {:.1}%  p50 {:.0}us p99 {:.0}us", 100.0 * miss as f64 / taps as f64, 100.0 * ok as f64 / n as f64, 100.0 * chok as f64 / ch as f64, p(0.5), p(0.99));
}
/// English words typed with sloppy taps, then space: how often does the right word come out, and how often is a correctly typed word spoiled?
pub fn tap_en(dir: &str, test: &str, sigma: f32, base: f32) {
    use typemore_core::{glide::qwerty, session::{Lang, Session}}; let mut s = Session::new(Path::new("/nonexistent")); s.load(Lang::En, Container::open(&Path::new(dir).join("en.bin")).unwrap()).unwrap(); s.set_learning(false); s.set_lang(Lang::En);
    let keys = qwerty(); let mut r = 88172645463325252u64; let mut un = move || { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r % 1_000_003) as f32 / 1_000_003.0 }; let mut g = move || { let (a, b) = (un().max(1e-6), un()); (-2.0 * a.ln()).sqrt() * (6.2831853 * b).cos() };
    let (mut n, mut raw, mut ok, mut spoiled) = (0, 0, 0, 0); let mut lat: Vec<u32> = vec![]; let show = std::env::var("SHOW").is_ok();
    for l in fs::read_to_string(test).unwrap().lines() {
        s.committed_other();
        for w in l.split(|c: char| !(c.is_ascii_alphabetic() || c == '\'')).filter(|w| !w.is_empty() && !w.contains('\'')) {
            let mut typed = String::new();
            for c in w.to_lowercase().bytes() {
                let k = keys[(c - b'a') as usize]; let (x, y) = (k.0 + g() * sigma, k.1 + g() * sigma * 0.76); let dist = |i: usize| { let q = keys[i]; (q.0 - x) * (q.0 - x) + (q.1 - y) * (q.1 - y) }; let mut o: Vec<usize> = (0..26).collect(); o.sort_by(|a, b| dist(*a).total_cmp(&dist(*b))); let hit = o[0];
                let near: Vec<(u8, f32)> = o[1..5].iter().map(|&i| (i as u8 + b'a', (base + (dist(i) - dist(hit)) / (2.0 * 0.38 * 0.38)).clamp(0.25, 31.0))).collect(); typed.push((hit as u8 + b'a') as char); let t = Instant::now(); s.key((hit as u8 + b'a') as char, &near); lat.push(t.elapsed().as_nanos() as u32);
            }
            let got = if s.will_fix() { s.text(0).unwrap_or_default().to_string() } else { typed.clone() }; let good = got.eq_ignore_ascii_case(w); let clean = typed.eq_ignore_ascii_case(w); n += 1; ok += good as usize; raw += clean as usize; spoiled += (clean && !good) as usize; if show && !good { println!("{w}\t{typed}\t{got}"); }
            let i = (0..12).find(|&i| s.text(i).is_some_and(|t| t.eq_ignore_ascii_case(w))); match i { Some(i) => { s.select(i); } None => { s.reset(); s.committed_other(); } }
        }
    }
    lat.sort_unstable(); println!("sigma {sigma} base {base}: words {n}  typed right {:.1}%  after space {:.1}%  spoiled {:.2}%  p50 {}us p99 {}us", 100.0 * raw as f64 / n as f64, 100.0 * ok as f64 / n as f64, 100.0 * spoiled as f64 / n as f64, lat[lat.len() / 2] / 1000, lat[lat.len() * 99 / 100] / 1000);
}

/// What the app would make of word lists. Everything goes to a folder of its own in the temporary directory, whose name is printed.
pub fn import(dicts: &str, files: &[&str]) {
    use typemore_core::book; let dir = std::env::temp_dir().join(format!("typemore-books-{}", std::process::id())); let known = book::Known::open(std::path::Path::new(dicts)); println!("{}", dir.display());
    for f in files { let b = std::fs::read(f).unwrap(); let t = std::time::Instant::now(); let r = book::import(&dir, &known, &b, f); println!("{f}\n  {r:?}  {:?}", t.elapsed());
        if let Ok(r) = r { if !r.id.is_empty() { let v = book::open(&book::books(&dir).join(format!("{}.book", r.id))).unwrap(); for e in v.iter().step_by((v.len() / 6).max(1)).take(7) { println!("    {:?} {} = {} ({})", e.kind, e.key, e.text, e.weight); } } } }
    let t = std::time::Instant::now(); if let Some(z) = &known.zh { let x = book::index::chinese(&dir, z); println!("chinese index: {:?} words, {:?}", x.map(|x| x.words()), t.elapsed()); }
}
