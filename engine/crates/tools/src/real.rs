//! Strokes of real people, see docs/glide.md. A line is: who, word, how much higher than wide the keys are, and further on, last, the points as `ms,x,y;…` in key widths and rows.
use std::{fs, path::Path, sync::Arc, time::Instant};
use typemore_core::{bin::Container, en::EnDict, glide::{places, qwerty, trace, Glider, Habit, Manner}};

pub struct Real<'a> { /** Which line of the file. */ pub line: usize, pub who: &'a str, pub word: &'a str, pub high: f32, pub ms: Vec<f32>, pub path: Vec<(f32, f32)> }
pub fn read(file: &str) -> Vec<Real<'_>> {
    file.lines().enumerate().filter_map(|(line, l)| { let v: Vec<&str> = l.split('\t').collect(); let (mut ms, mut path) = (vec![], vec![]);
        for p in v.last()?.split(';') { let mut n = p.split(',').map_while(|x| x.parse::<f32>().ok()); let (t, x, y) = (n.next()?, n.next()?, n.next()?);
            // The keyboard leaves out points that hardly moved.
            if path.last().is_some_and(|o: &(f32, f32)| (o.0 - x).hypot(o.1 - y) < 0.04) { continue; } ms.push(t); path.push((x, y)); }
        (path.len() > 1).then(|| Real { line, who: v[0], word: v[1], high: v[2].parse().unwrap(), ms, path }) }).collect()
}
/// P: side=.2,cut=.3 and so on, see `Manner`.
pub fn manner() -> Manner { let mut m = Manner::default(); for p in std::env::var("P").unwrap_or_default().split(',').filter(|p| !p.is_empty()) { let (k, v) = p.split_once('=').unwrap(); let v: f32 = v.parse().unwrap(); *(match k { "side" => &mut m.side, "cut" => &mut m.cut, "start" => &mut m.start, "end" => &mut m.end, "too" => &mut m.too, "over" => &mut m.over, "lift" => &mut m.lift, "off" => &mut m.off, "back" => &mut m.back, "lean" => &mut m.lean, "soft" => &mut m.soft, _ => panic!("{k}?") }) = v; } m }
/// English words as people drew them. LEARN: what somebody drew before helps with what comes after. SHOW: what went wrong.
pub fn english(dir: &str, test: &str) {
    let file = fs::read_to_string(test).unwrap(); let all = read(&file); let d = Arc::new(EnDict::new(Container::open(&Path::new(dir).join("en.bin")).unwrap()).unwrap()); let (learn, show, m) = (std::env::var("LEARN").is_ok(), std::env::var("SHOW").is_ok(), manner());
    let mut cuts = vec![0]; for i in 1..4 { let mut c = all.len() * i / 4; while c > 0 && c < all.len() && all[c].who == all[c - 1].who { c += 1; } cuts.push(c); } cuts.push(all.len());
    let res: Vec<(usize, bool, bool, u32, f32)> = std::thread::scope(|s| cuts.windows(2).map(|w| { let (v, d) = (&all[w[0]..w[1]], d.clone()); s.spawn(move || {
        let mut g = Glider::default(); g.manner = m; let keys = qwerty(); let mut habit = Habit::default(); let mut who = ""; let mut out = vec![];
        for r in v { if r.who != who { who = r.who; habit = Habit::default(); } let Some(want) = d.find(r.word) else { continue }; let want = d.text(want).replace('\'', "").to_ascii_lowercase(); if want != r.word { continue; } let k = if learn { habit.applied(&keys) } else { keys };
            g.high = r.high; let t = Instant::now(); let hits = g.decode(&*d, &r.path, &k, 12); let t = t.elapsed().as_nanos() as u32;
            let at = hits.iter().position(|h| d.text(h.ids[0]).replace('\'', "").to_ascii_lowercase() == r.word); if show && at != Some(0) { println!("{}\t{}\t{:?}", r.word, hits.first().map_or("", |h| d.text(h.ids[0])), at); }
            out.push((r.word.len(), at == Some(0), at.is_some_and(|a| a < 4), t, unsure(&hits, at))); if learn { habit.learn(&trace(&r.path, r.word.as_bytes(), &k, &keys, r.high, &m)); } }
        out }) }).collect::<Vec<_>>().into_iter().flat_map(|h| h.join().unwrap()).collect());
    let pc = |f: &dyn Fn(&&(usize, bool, bool, u32, f32)) -> bool, g: &dyn Fn(&&(usize, bool, bool, u32, f32)) -> bool| 100.0 * res.iter().filter(f).filter(g).count() as f64 / res.iter().filter(f).count().max(1) as f64; let mut t: Vec<u32> = res.iter().map(|r| r.3).collect(); t.sort_unstable();
    println!("nll {:.4}  strokes {}  first {:.2}%  top4 {:.2}%   letters 2-3 {:.1}%  4-5 {:.1}%  6-8 {:.1}%  9+ {:.1}%   p50 {}us p99 {}us", res.iter().map(|r| r.4 as f64).sum::<f64>() / res.len() as f64, res.len(), pc(&|_| true, &|r| r.1), pc(&|_| true, &|r| r.2), pc(&|r| r.0 < 4, &|r| r.1), pc(&|r| r.0 == 4 || r.0 == 5, &|r| r.1), pc(&|r| (6..9).contains(&r.0), &|r| r.1), pc(&|r| r.0 > 8, &|r| r.1), t[t.len() / 2] / 1000, t[t.len() * 99 / 100] / 1000);
}
/// Where people drew each letter: who, line of the file from 0, word, which letter, the letter, how many letters, how much higher than wide, right and down of the middle in key widths, how far along the stroke, ms.
pub fn letters(test: &str) {
    let file = fs::read_to_string(test).unwrap(); let (keys, m) = (qwerty(), manner()); let mut out = String::new(); use std::fmt::Write;
    for r in &read(&file) { let n = r.line; let at = places(&r.path, r.word.as_bytes(), &keys, r.high, &m); let mut long = 0.0; let mut along = vec![0.0]; for w in r.path.windows(2) { long += (w[1].0 - w[0].0).hypot((w[1].1 - w[0].1) * r.high); along.push(long); }
        for (i, (l, p, s)) in at.iter().enumerate() { let j = along.partition_point(|a| a < s).clamp(1, along.len() - 1); let f = ((s - along[j - 1]) / (along[j] - along[j - 1]).max(1e-6)).clamp(0.0, 1.0); let t = r.ms[j - 1] + (r.ms[j] - r.ms[j - 1]) * f; let k = keys[*l as usize];
            writeln!(out, "{}\t{n}\t{}\t{i}\t{}\t{}\t{:.3}\t{:.3}\t{:.3}\t{:.3}\t{t:.0}\t{long:.2}\t{:.0}", r.who, r.word, (b'a' + l) as char, at.len(), r.high, p.0 - k.0, p.1 - k.1 * r.high, s, r.ms.last().unwrap()).unwrap(); } }
    print!("{out}");
}
/// Chinese sentences from strokes put together of pieces of real ones, see `data/scripts/real_glide.py`: who, words, how much higher than wide, their pinyin, the strokes.
pub fn chinese(dir: &str, test: &str) {
    use typemore_core::session::{Lang, Session}; let file = fs::read_to_string(test).unwrap(); let lines: Vec<&str> = file.lines().collect(); let (m, show) = (manner(), std::env::var("SHOW").is_ok());
    let res: Vec<([usize; 5], Vec<u32>)> = std::thread::scope(|s| lines.chunks(lines.len().div_ceil(4)).map(|v| s.spawn(move || {
        let open = |n: &str| Container::open(&Path::new(dir).join(n)).unwrap(); let mut s = Session::new(Path::new("/nonexistent")); s.add_pack(open("moe.bin")); s.load(Lang::Zh, open("zh.bin")).unwrap(); s.set_learning(false); s.set_predict(false); s.manner = m; let (mut n, mut t) = ([0; 5], vec![]);
        for l in v { let c: Vec<&str> = l.split('\t').collect(); s.high = c[2].parse().unwrap(); let strokes: Vec<Vec<(f32, f32)>> = c[4].split('|').map(|p| p.split(';').map(|q| { let mut q = q.split(',').skip(1).map(|x| x.parse().unwrap()); (q.next().unwrap(), q.next().unwrap()) }).collect()).collect();
            for (p, py) in strokes.iter().zip(c[3].split('|')) { s.reset(); s.committed_other(); s.glide(p, false); s.end_glide(); let got = s.zh.as_ref().map(|z| String::from_utf8_lossy(z.input()).trim_end_matches('\'').to_string()).unwrap_or_default(); n[0] += 1; n[1] += (got == py.replace(' ', "'")) as usize; }
            s.reset(); s.committed_other(); for p in &strokes { let a = Instant::now(); s.glide(p, false); t.push(a.elapsed().as_nanos() as u32); s.end_glide(); } let (got, want) = (s.text(0).unwrap_or_default(), c[1].replace(' ', "")); n[2] += 1; n[3] += (got == want) as usize; n[4] += want.chars().zip(got.chars()).filter(|(a, b)| a != b).count(); if show && got != want { println!("{want}\t{got}"); } }
        (n, t) })).collect::<Vec<_>>().into_iter().map(|h| h.join().unwrap()).collect());
    let n: [usize; 5] = std::array::from_fn(|i| res.iter().map(|r| r.0[i]).sum()); let mut t: Vec<u32> = res.into_iter().flat_map(|r| r.1).collect(); t.sort_unstable(); let pc = |a: usize, b: usize| 100.0 * a as f64 / b.max(1) as f64;
    println!("strokes {}  pinyin {:.2}%  sentences {} right {:.2}%   p50 {}us p99 {}us", n[0], pc(n[1], n[0]), n[2], pc(n[3], n[2]), t[t.len() / 2] / 1000, t[t.len() * 99 / 100] / 1000);
}
/// How unlikely the right one is taken to be among all that were found, as minus its logarithm.
fn unsure(hits: &[typemore_core::glide::Hit], at: Option<usize>) -> f32 { let low = hits.first().map_or(0.0, |h| h.score()); let sum: f32 = hits.iter().map(|h| (low - h.score()).exp()).sum(); at.map_or(10.0, |a| (hits[a].score() - low + sum.ln()).min(10.0)) }
/// The same strokes one by one, and only what they are read as.
pub fn readings(dir: &str, test: &str) {
    use typemore_core::{pinyin::SYL, zhdict::ZhDict}; let file = fs::read_to_string(test).unwrap(); let lines: Vec<&str> = file.lines().collect(); let m = manner(); let d = ZhDict::new(Container::open(&Path::new(dir).join("zh.bin")).unwrap()).unwrap();
    let res: Vec<(usize, usize, usize, f32)> = std::thread::scope(|s| lines.chunks(lines.len().div_ceil(4)).map(|v| { let d = &d; s.spawn(move || { let mut g = Glider::default(); g.manner = m; let mut n = (0, 0, 0, 0.0);
        for l in v { let c: Vec<&str> = l.split('\t').collect(); g.high = c[2].parse().unwrap(); for (p, py) in c[4].split('|').zip(c[3].split('|')) { let p: Vec<(f32, f32)> = p.split(';').map(|q| { let mut q = q.split(',').skip(1).map(|x| x.parse().unwrap()); (q.next().unwrap(), q.next().unwrap()) }).collect();
            let hits = d.glide(&mut g, &p, &qwerty(), 12); let at = hits.iter().position(|h| h.key.iter().map(|&s| SYL[s as usize]).eq(py.split(' '))); n.0 += 1; n.1 += (at == Some(0)) as usize; n.2 += at.is_some_and(|a| a < 6) as usize; n.3 += unsure(&hits, at); } } n }) }).collect::<Vec<_>>().into_iter().map(|h| h.join().unwrap()).collect());
    let n = res.iter().fold((0, 0, 0, 0.0), |a, b| (a.0 + b.0, a.1 + b.1, a.2 + b.2, a.3 + b.3)); println!("nll {:.4}  strokes {}  first {:.2}%  top6 {:.2}%", n.3 / n.0 as f32, n.0, 100.0 * n.1 as f32 / n.0 as f32, 100.0 * n.2 as f32 / n.0 as f32);
}
