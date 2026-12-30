//! Looking through what the engine has learned, and changing single words of it. All of this works on the files, as they were last saved.
use super::{write, Entry, Kind};
use crate::store;
use std::{collections::HashSet, io, path::Path};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Change { /** As if it had never been typed. */ Forget, /** And never suggest it again. */ Never, /** Suggest it after all. */ Again }

fn files(k: Kind) -> &'static [&'static str] { match k { Kind::Zh => &["zh.user", "hant.user"], Kind::Ja => &["ja.user"], Kind::Raw => &["en.user"], Kind::Jp => &[] } }
fn plain(s: &str) -> String { s.chars().filter(|c| !c.is_whitespace() && *c != '\'').flat_map(char::to_lowercase).collect() }

/// Words whose reading begins with `query` or that contain it, the most used first; and those that are never suggested. An empty query fits all.
pub fn find(dir: &Path, query: &str, max: usize) -> (Vec<Entry>, Vec<(Kind, String)>) {
    let q = plain(query); let fits = |key: &str, text: &str| q.is_empty() || plain(key).starts_with(&q) || plain(text).contains(&q);
    // Once per word: with several readings, the one used most stands for it.
    let mut seen = HashSet::new(); let mut v = write::learned(dir, false); v.sort_by(|a, b| b.weight.total_cmp(&a.weight).then_with(|| a.text.cmp(&b.text))); v.retain(|e| fits(&e.key, &e.text) && seen.insert((e.kind, e.text.clone()))); v.truncate(max);
    let mut never: Vec<(Kind, String)> = Kind::ALL.into_iter().flat_map(|k| files(k).iter().flat_map(move |f| store::peek(&dir.join(f)).blocked().map(|t| (k, t.to_string())).collect::<Vec<_>>())).filter(|(_, t)| fits("", t) && !t.chars().any(char::is_control)).collect(); never.sort(); never.dedup(); (v, never)
}
/// What is known about these words, with every reading: enough to `teach` them again.
pub fn of(dir: &Path, k: Kind, words: &[&str]) -> Vec<Entry> { let all: HashSet<&str> = words.iter().copied().collect(); let mut v = write::learned(dir, false); v.retain(|e| e.kind == k && all.contains(e.text.as_str())); v }
pub fn change(dir: &Path, k: Kind, words: &[&str], c: Change) -> io::Result<()> {
    let all: HashSet<&str> = words.iter().copied().collect();
    for f in files(k) { store::edit(&dir.join(f), |u| match c { Change::Forget => u.retain(|t| !all.contains(t)), Change::Never => for w in words { u.forget(w) }, Change::Again => for w in words { u.unblock(w) } })?; } Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{pinyin::id, user::{User, NONE}};
    #[test] fn look_and_change() {
        let dir = std::env::temp_dir().join(format!("typemore-learned-{}", std::process::id())); let _ = std::fs::remove_dir_all(&dir); std::fs::create_dir_all(&dir).unwrap();
        let k = |s: &str| s.split(' ').map(|s| id(s).unwrap()).collect::<Vec<_>>(); let mut u = User::default(); let mut a = NONE; for (key, t, n) in [("ni hao", "你好", 3), ("nin hao", "您好", 1), ("ni", "你", 5), ("hao de", "好的", 2)] { for _ in 0..n { a = u.observe(a, &k(key), t, 7, 1.0); } }
        let save = |u: &mut User, f: &str| { let mut b = u.image(42); User::seal(&mut b); store::replace(&dir.join(f), &b).unwrap(); }; save(&mut u, "zh.user");
        let mut e = User::default(); e.observe(NONE, &[104, 105], "Hi", NONE, 1.0); save(&mut e, "en.user");
        let all = |q: &str| find(&dir, q, 9).0.into_iter().map(|e| e.text).collect::<Vec<_>>(); let never = || find(&dir, "", 9).1.into_iter().map(|e| e.1).collect::<Vec<_>>();
        assert_eq!(all("").len(), 4, "characters on their own are not words"); assert_eq!(all("")[0], "你好"); assert_eq!(all("ni h"), ["你好"]); assert_eq!(all("NI").len(), 2); assert_eq!(all("好的"), ["好的"]); assert_eq!(all("h"), ["好的", "Hi"]); assert_eq!(find(&dir, "", 1).0.len(), 1);
        assert_eq!(of(&dir, Kind::Zh, &["你好", "没有"]).iter().map(|e| (e.key.as_str(), e.weight.round() as u32)).collect::<Vec<_>>(), [("ni hao", 3)]);
        change(&dir, Kind::Zh, &["你好"], Change::Forget).unwrap(); assert_eq!(all("你"), Vec::<String>::new()); assert!(never().is_empty());
        change(&dir, Kind::Zh, &["好的"], Change::Never).unwrap(); assert_eq!(all("好的").len(), 0); assert_eq!(never(), ["好的"]); change(&dir, Kind::Zh, &["好的"], Change::Again).unwrap(); assert!(never().is_empty());
        let v = User::load(&dir.join("zh.user"), 42, |_, _| panic!("the words belong to the same dictionary as before")).unwrap(); assert_eq!(v.len(), 2); assert_eq!(all("hi"), ["Hi"]);
        std::fs::remove_dir_all(dir).unwrap();
    }
}
