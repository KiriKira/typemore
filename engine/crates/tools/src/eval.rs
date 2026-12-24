//! Accuracy and latency on held-out text: `text \t pin yin` per line.
use typemore_core::{bin::Container, pinyin::Scheme, user::User, zh::Zh, zhdict::ZhDict};
use std::{fs, hash::{Hash, Hasher}, path::Path, sync::Arc, time::Instant};

fn scheme(s: &str) -> Scheme { match s { "t9" => Scheme::T9, "flypy" => Scheme::Flypy, "zrm" => Scheme::Zrm, "mspy" => Scheme::Mspy, "sogou" => Scheme::Sogou, _ => Scheme::Full } }
pub fn zh(bin: &str, test: &str, scheme: &str) {
    let mut d = ZhDict::open(Path::new(bin)).unwrap(); if let Ok(p) = Container::open(&Path::new(bin).with_file_name("moe.bin")) { let _ = d.set_pack(p); }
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
        let keys: Vec<u8> = if scheme == "abbr" { py.split(' ').map(|s| s.as_bytes()[0]).collect() } else if sc.is_double() { py.split(' ').flat_map(|y| pin.double_keys(y).unwrap_or_else(|| { unspelled.insert(y.to_string()); [b'a', b'a'] })).collect() } else { py.bytes().filter(|c| *c != b' ').map(|c| if sc == Scheme::T9 { t9(c) } else { c }).collect() };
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
/// English words and Japanese names may turn up within sentences, as they do on the phone.
fn english(z: &mut Zh, bin: &str) { if let Ok(d) = Container::open(&Path::new(bin).with_file_name("en.bin")).and_then(typemore_core::en::EnDict::new) { z.set_english(Some(&Arc::new(d))); } if let Ok(j) = typemore_core::japan::Japan::open(&Path::new(bin).with_file_name("jp.bin")) { z.japan = Some(Arc::new(j)); } }
/// What it takes to get `text` out of the candidates, always choosing the one that gets furthest: every choice counts 1, and
/// every candidate in front of it, which has to be read first, a tenth.
fn effort(z: &mut Zh, text: &str) -> f64 {
    let (mut left, mut sum) = (text, 0.0);
    while !left.is_empty() {
        let Some((i, l)) = (0..z.count().min(200)).filter_map(|i| z.text(i).filter(|t| left.starts_with(t.as_str())).map(|t| (i, t.len()))).max_by_key(|x| (x.1, std::cmp::Reverse(x.0))) else { sum += 5.0; break };
        sum += 1.0 + 0.1 * i as f64; left = &left[l..]; z.select(i); if !z.is_composing() { break; }
    }
    z.committed_other(); sum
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

/// Synthetic strokes: jittered key centres, rounded corners, hand tremor. `sigma` in key widths.
pub fn glide(dir: &str, test: &str, sigma: f32) {
    use typemore_core::{glide::qwerty, session::{Lang, Session}};
    let mut s = Session::new(Path::new("/nonexistent")); s.load(Lang::Zh, Container::open(&Path::new(dir).join("zh.bin")).unwrap()).unwrap(); s.load(Lang::En, Container::open(&Path::new(dir).join("en.bin")).unwrap()).unwrap(); s.set_learning(false); s.set_predict(false);
    let keys = qwerty(); let mut r = 88172645463325252u64; let mut un = move || { r ^= r << 13; r ^= r >> 7; r ^= r << 17; (r % 1_000_003) as f32 / 1_000_003.0 }; let mut g = move || { let (a, b) = (un().max(1e-6), un()); (-2.0 * a.ln()).sqrt() * (6.2831853 * b).cos() };
    let mut stroke = |w: &str| { let mut c: Vec<(f32, f32)> = vec![]; for b in w.bytes() { let k = keys[(b - b'a') as usize]; if c.last().is_some() && w.as_bytes()[c.len() - 1] == b { let l = *c.last().unwrap(); c.push(l); continue; } c.push((k.0 + g() * sigma, k.1 + g() * sigma * 0.8)); }
        let mut p = vec![]; for i in 0..c.len().max(2) - 1 { let q = |k: isize| c[k.clamp(0, c.len() as isize - 1) as usize]; let i = i as isize; for t in 0..12 { let t = t as f32 / 12.0; let (a, b, d) = (q(i), q(i + 1), 0); let _ = d; p.push((a.0 + (b.0 - a.0) * t, a.1 + (b.1 - a.1) * t)); } } p.push(*c.last().unwrap());
        for _ in 0..3 { let o = p.clone(); for i in 1..p.len() - 1 { p[i] = ((o[i - 1].0 + o[i].0 * 2.0 + o[i + 1].0) / 4.0, (o[i - 1].1 + o[i].1 * 2.0 + o[i + 1].1) / 4.0); } } for x in &mut p { x.0 += g() * 0.02; x.1 += g() * 0.02; } p };
    let mut lat = vec![]; let en = "the you that this what have with know your just like want think about there really people because going something never would could should right where little thing before those again always maybe better morning tomorrow happy friend together birthday beautiful question problem keyboard language translate weather dinner train station phone message".split(' ').collect::<Vec<_>>();
    s.set_lang(Lang::En); let (mut a, mut b) = (0, 0); let reps = 8; for _ in 0..reps { for w in &en { let p = stroke(w); let t = Instant::now(); s.committed_other(); s.glide(&p, false); lat.push(t.elapsed().as_micros()); a += (s.text(0).as_deref() == Some(w)) as usize; b += (0..4).any(|i| s.text(i).as_deref() == Some(w)) as usize; } } let n = en.len() * reps;
    println!("en words  sigma {sigma}  top1 {:.1}%  top4 {:.1}%", 100.0 * a as f64 / n as f64, 100.0 * b as f64 / n as f64);
    s.set_lang(Lang::Zh); let (mut n, mut a, mut b, mut sn, mut so) = (0, 0, 0, 0, 0); let z = "你好 我们 今天 明天 喜欢 知道 什么 怎么 可以 现在 时候 朋友 谢谢 晚上 早上 吃饭 回家 电车 车站 便利店 不好意思 没关系 为什么 东京 日本 中国 学校 公司 下班 地铁 天气 下雨 手机 翻译 输入法 秋叶原 一起 周末 动漫 游戏".split(' ').collect::<Vec<_>>();
    let py: std::collections::HashMap<String, String> = fs::read_to_string(test).unwrap().lines().filter_map(|l| l.split_once('\t')).map(|(a, b)| (a.into(), b.into())).collect();
    for _ in 0..reps { for w in &z { let Some(k) = py.get(*w) else { continue }; let p = stroke(&k.replace(' ', "")); let t = Instant::now(); s.reset(); s.glide(&p, false); lat.push(t.elapsed().as_micros()); n += 1; a += (s.text(0).as_deref() == Some(w)) as usize; b += (0..6).any(|i| s.text(i).as_deref() == Some(w)) as usize; } }
    println!("zh words  sigma {sigma}  top1 {:.1}%  top6 {:.1}%  (n={n})", 100.0 * a as f64 / n.max(1) as f64, 100.0 * b as f64 / n.max(1) as f64);
    for sent in [["今天", "天气", "怎么样"], ["我们", "一起", "回家"], ["明天", "晚上", "吃饭"], ["现在", "可以", "下班"], ["为什么", "喜欢", "日本"]] { for _ in 0..20 { s.reset(); let mut ok = true; for w in sent { let Some(k) = py.get(w) else { ok = false; break }; let p = stroke(&k.replace(' ', "")); s.glide(&p, false); s.end_glide(); } if ok { sn += 1; so += (s.text(0).unwrap_or_default() == sent.concat()) as usize; } } }
    let el = lat[..en.len() * reps].to_vec(); let mut el = el; el.sort_unstable(); println!("en stroke p50 {}us p99 {}us", el[el.len() / 2], el[el.len() * 99 / 100]); lat.drain(..en.len() * reps);
    lat.sort_unstable(); println!("zh 3-word sentences exact {:.1}% (n={sn})   per stroke p50 {}us p99 {}us", 100.0 * so as f64 / sn.max(1) as f64, lat[lat.len() / 2], lat[lat.len() * 99 / 100]);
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
