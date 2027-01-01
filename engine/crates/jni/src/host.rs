//! The session, and what it takes to start over when it breaks. A mistake in the engine must not take the keyboard down:
//! what was typed becomes text as it is, and a new session goes on from what was last saved.
use typemore_core::{bin::Container, pinyin::Scheme, session::{Lang, Session}};
use std::{fs, io::Write, panic::{catch_unwind, AssertUnwindSafe}, path::{Path, PathBuf}, sync::Once};

/// Where in the source it broke, one line each time, the newest last. Never what was typed.
const LOG: &str = "engine-errors.txt"; const LOG_MOST: usize = 4096;

/// How the session was set up, to do it again.
#[derive(Clone, Copy)] pub struct Config { pub scheme: i32, pub hant: i32, pub fuzzy: i32, pub flags: i32, pub tz: i32 }
pub struct Host { s: Session, dir: PathBuf, loaded: Vec<(i32, PathBuf)>, config: Option<Config>, lang: Option<Lang>, pub near: Vec<(u8, f32)>, pub buf: *mut u16, pub cap: usize }

pub fn load(s: &mut Session, lang: i32, p: &Path) -> bool { Container::open(p).and_then(|c| if lang == 16 { s.add_pack(c); Ok(()) } else if lang == 17 { s.add_japan(c) } else { s.load(Lang::from_u8(lang as u8), c) }).is_ok() }
fn configure(s: &mut Session, c: Config) {
    let on = |b: i32| c.flags & b != 0;
    s.configure(Scheme::from_u8(c.scheme as u8), Scheme::from_u8(c.hant as u8), c.fuzzy as u32, on(1)); for z in s.chinese() { z.emoji = on(2); z.japanese = (c.flags >> 6 & 3) as u8; }
    s.mix_english = on(4); s.set_learning(on(8)); s.set_predict(on(16)); if let Some(e) = &mut s.en { e.autocorrect = on(32); e.set_address(on(1 << 8)); } s.tz_minutes = c.tz;
}
/// Runs `f`; None if it broke.
pub fn guarded<T>(f: impl FnOnce() -> T) -> Option<T> { catch_unwind(AssertUnwindSafe(f)).ok() }
/// Has every break noted in a file in `dir`, by its place in the source: messages may quote the text.
fn note_breaks(dir: &Path) {
    static ONCE: Once = Once::new(); let p = dir.join(LOG);
    ONCE.call_once(|| std::panic::set_hook(Box::new(move |i| { let Some(l) = i.location() else { return };
        if fs::metadata(&p).is_ok_and(|m| m.len() > LOG_MOST as u64) { if let Ok(s) = fs::read_to_string(&p) { let v: Vec<&str> = s.lines().collect(); let _ = fs::write(&p, v[v.len() / 2..].join("\n") + "\n"); } }
        if let Ok(mut f) = fs::File::options().create(true).append(true).open(&p) { let _ = writeln!(f, "{}:{}:{}", l.file(), l.line(), l.column()); } })));
}

impl Host {
    pub fn new(dir: PathBuf, buf: *mut u16, cap: usize) -> Self { note_breaks(&dir); Self { s: Session::new(&dir), dir, loaded: vec![], config: None, lang: None, near: vec![], buf, cap } }
    pub fn load(&mut self, lang: i32, p: PathBuf) -> bool { let ok = self.run(false, |s| load(s, lang, &p)); if ok { self.loaded.retain(|x| x.0 != lang); self.loaded.push((lang, p)); } ok }
    pub fn configure(&mut self, c: Config) { self.config = Some(c); self.run((), |s| configure(s, c)); }
    pub fn set_lang(&mut self, l: Lang) { self.lang = Some(l); self.run((), |s| s.set_lang(l)); }
    /// The answer of the session, or `broken` if it could not give one and there is a new session now.
    pub fn run<T>(&mut self, broken: T, f: impl FnOnce(&mut Session) -> T) -> T { let s = &mut self.s; match guarded(|| f(s)) { Some(r) => r, None => { self.start_over(); broken } } }
    fn start_over(&mut self) {
        let s = &self.s; let left = guarded(|| s.pending().to_string()).unwrap_or_default() + &guarded(|| s.unfinished()).unwrap_or_default(); let (keys, firsts, high, habit) = (s.keys, s.firsts, s.high, s.habit);
        // The old one goes first: it may still be writing down what the new one is about to read.
        let old = std::mem::replace(&mut self.s, Session::new(&self.dir)); let _ = guarded(|| drop(old)); let (dir, loaded, config, lang) = (&self.dir, &self.loaded, self.config, self.lang);
        // If not even that works, letters go into the text as they are typed, which is what a session without dictionaries does.
        if let Some(s) = guarded(|| { let mut s = Session::new(dir); for (l, p) in loaded { load(&mut s, *l, p); } if let Some(c) = config { configure(&mut s, c); } if let Some(l) = lang { s.set_lang(l); } s }) { self.s = s; }
        self.s.keys = keys; self.s.firsts = firsts; self.s.high = high; self.s.habit = habit; self.s.put(&left);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn text(h: &mut Host) -> (bool, String) { let mut b = vec![0u16; 4096]; h.run(0, |s| s.write(0, 5, &mut b)); (b[0] & 1 != 0, String::from_utf16_lossy(&b[3..3 + b[2] as usize])) }
    fn first(h: &mut Host) -> String { h.run(None, |s| s.text(0)).unwrap_or_default() }
    #[test] fn goes_on_after_a_break() {
        let dir = std::env::temp_dir().join(format!("typemore-host-{}", std::process::id())); let _ = fs::remove_dir_all(&dir); fs::create_dir_all(&dir).unwrap(); let mut h = Host::new(dir.clone(), std::ptr::null_mut(), 0);
        // Without any dictionary keys are not taken, before and after.
        assert!(!h.run(true, |s| s.key('a', &[]))); h.run((), |_| panic!("我的密码")); assert!(!h.run(true, |s| s.key('a', &[])));
        let log = fs::read_to_string(dir.join(LOG)).unwrap(); assert!(log.contains("host.rs:") && !log.contains("密码"), "{log}");
        for _ in 0..400 { h.run((), |_| panic!()); } assert!(fs::metadata(dir.join(LOG)).unwrap().len() < 2 * LOG_MOST as u64);
        let Some(d) = std::env::var_os("TYPEMORE_DICT").map(PathBuf::from) else { return };
        for (l, n) in [(16, "moe"), (17, "jp"), (0, "zh"), (1, "en"), (2, "ja"), (3, "hant")] { assert!(h.load(l, d.join(format!("{n}.bin")))); } assert!(!h.load(0, d.join("none.bin")));
        h.configure(Config { scheme: 0, hant: 6, fuzzy: 0, flags: 1 | 2 | 4 | 8 | 16 | 32 | 1 << 6, tz: 540 }); h.set_lang(Lang::Zh); let ty = |h: &mut Host, t: &str| for c in t.chars() { assert!(h.run(true, |s| s.key(c, &[]))); };
        // What was learned and saved is still there, and so are the settings.
        ty(&mut h, "shishi"); let other = h.run(None, |s| s.text(3)).unwrap(); h.run(false, |s| s.select(3)); text(&mut h); h.run((), |s| s.save().unwrap()); ty(&mut h, "shishi"); assert_eq!(first(&mut h), other); h.run((), |s| s.reset());
        // What was typed is not lost: text that was chosen stays, letters become text.
        ty(&mut h, "jintianwanshang"); assert!(h.run(false, |s| s.keep(0, 2))); assert!(!h.run(false, |_| panic!())); assert_eq!(text(&mut h), (false, "今天wanshang".into())); assert_eq!(text(&mut h), (false, "".into()));
        ty(&mut h, "shishi"); assert_eq!(first(&mut h), other); assert_eq!(h.run(0, |s| s.tz_minutes), 540);
        for (l, t) in [(Lang::En, "hello"), (Lang::Ja, "toukyou"), (Lang::Hant, "ㄊㄞˊㄨㄢ")] { h.set_lang(l); text(&mut h); ty(&mut h, t); h.run((), |_| panic!()); let (on, left) = text(&mut h); assert!(!on && !left.is_empty()); assert_eq!(h.run(Lang::Zh, |s| s.lang()), l); }
        fs::remove_dir_all(dir).unwrap();
    }
}
