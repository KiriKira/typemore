//! Learned words on disk. The file before the current one is kept, so that a damaged one costs a few minutes of learning and
//! not all of it, and writing happens on a thread of its own, so that keys never wait for the disk.
use crate::user::{User, NONE};
use std::{fs, io::{self, Write}, path::{Path, PathBuf}, sync::{mpsc::{channel, Sender}, Arc, Mutex}, thread::JoinHandle};

fn beside(p: &Path, what: &str) -> PathBuf { let mut n = p.as_os_str().to_owned(); n.push(what); n.into() }
fn aside(p: &Path) -> PathBuf { beside(p, ".bak") }
/// The file, or its backup if that is all there is.
pub fn current(p: &Path) -> PathBuf { if p.exists() { p.into() } else { aside(p) } }

/// Put `b` in place of the file `p`, which becomes the backup. At every moment one of the two is whole.
pub fn replace(p: &Path, b: &[u8]) -> io::Result<()> {
    let tmp = beside(p, ".tmp"); { let mut f = fs::File::create(&tmp)?; f.write_all(b)?; f.sync_data()?; }
    match fs::rename(p, aside(p)) { Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e), _ => {} }
    fs::rename(&tmp, p)
}
/// A damaged file must never stop the keyboard: set it aside, and go on from the backup or, without one, from nothing.
pub fn load(p: &Path, id: u32, resolve: impl Fn(&[u16], &str) -> u32) -> User {
    match User::load(p, id, &resolve) {
        Ok(u) => return u,
        Err(e) if e.kind() == io::ErrorKind::InvalidData => { let _ = fs::rename(p, beside(p, ".damaged")); }
        Err(_) => {}
    }
    User::load(&aside(p), id, &resolve).map_or_else(|_| User::default(), |mut u| { u.touch(); u })
}
/// The same, only looking.
pub fn peek(p: &Path) -> User { User::load(p, 0, |_, _| NONE).or_else(|_| User::load(&aside(p), 0, |_, _| NONE)).unwrap_or_default() }
/// Changes a file that nobody else has open. Which dictionary its words belong to stays as it was.
pub fn edit(p: &Path, f: impl FnOnce(&mut User)) -> io::Result<()> {
    let at = [p.to_path_buf(), aside(p)].into_iter().find(|p| User::load(p, 0, |_, _| NONE).is_ok()); let Some(at) = at else { return Ok(()) };
    let id = fs::read(&at)?.get(8..12).map_or(0, |b| u32::from_le_bytes(b.try_into().unwrap())); let mut u = User::load(&at, id, |_, _| NONE)?; f(&mut u);
    if u.is_dirty() { let mut b = u.image(id); User::seal(&mut b); replace(p, &b)?; } Ok(())
}
/// Nothing learned stays behind, in no file; the last two are from earlier versions.
pub fn erase(p: &Path) { for f in [p.to_path_buf(), aside(p), beside(p, ".damaged"), beside(p, ".tmp"), p.with_extension("damaged"), p.with_extension("tmp")] { let _ = fs::remove_file(f); } }

type Failed = Arc<Mutex<Vec<(usize, io::Error)>>>;
enum Job { Write(usize, PathBuf, Vec<u8>, bool), Done(Sender<()>) }
fn run(j: Job, failed: &Failed) {
    match j {
        Job::Write(n, p, mut b, seal) => { if seal { User::seal(&mut b); } let r = replace(&p, &b); let mut f = failed.lock().unwrap(); f.retain(|x| x.0 != n); if let Err(e) = r { f.push((n, e)); } }
        Job::Done(tx) => { let _ = tx.send(()); }
    }
}
/// Writes files one after the other, in the order they came in.
#[derive(Default)]
pub struct Store { thread: Option<(Sender<Job>, JoinHandle<()>)>, failed: Failed }
impl Store {
    fn send(&mut self, j: Job) {
        if self.thread.is_none() { let (tx, rx) = channel::<Job>(); let f = self.failed.clone(); self.thread = std::thread::Builder::new().name("learned".into()).spawn(move || for j in rx { run(j, &f) }).ok().map(|t| (tx, t)); }
        // Without a thread it takes a little longer, that is all.
        match &self.thread { Some((tx, _)) => if let Err(e) = tx.send(j) { run(e.0, &self.failed) }, None => run(j, &self.failed) }
    }
    /// File number `n` is to contain `b`, soon. `seal`: with the checksum that `User` wants.
    pub fn write(&mut self, n: usize, p: PathBuf, b: Vec<u8>, seal: bool) { self.send(Job::Write(n, p, b, seal)); }
    /// Waits until everything is on disk or has failed.
    pub fn wait(&mut self) { if self.thread.is_some() { let (tx, rx) = channel(); self.send(Job::Done(tx)); let _ = rx.recv(); } }
    /// Files that could not be written, each told once.
    pub fn failed(&mut self) -> Vec<(usize, io::Error)> { std::mem::take(&mut *self.failed.lock().unwrap()) }
}
impl Drop for Store { fn drop(&mut self) { if let Some((tx, t)) = self.thread.take() { drop(tx); let _ = t.join(); } } }

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn backup() {
        let dir = std::env::temp_dir().join(format!("typemore-store-{}", std::process::id())); let _ = fs::remove_dir_all(&dir); fs::create_dir_all(&dir).unwrap(); let p = dir.join("zh.user"); let get = || load(&p, 1, |_, _| NONE);
        let mut st = Store::default(); let mut u = User::default(); assert!(get().is_empty());
        for w in ["a", "b", "c"] { u.observe(NONE, &[1], w, NONE, 1.0); st.write(0, p.clone(), u.image(1), true); assert!(!u.is_dirty()); } st.wait(); assert!(st.failed().is_empty()); assert_eq!(get().len(), 3);
        // Damaged: one save is lost, and the good file is written again without touching the backup.
        let mut b = fs::read(&p).unwrap(); b[20] ^= 1; fs::write(&p, &b).unwrap(); let mut v = get(); assert_eq!(v.len(), 2); assert!(v.is_dirty()); assert!(beside(&p, ".damaged").exists());
        st.write(0, p.clone(), v.image(1), true); st.wait(); assert_eq!(get().len(), 2); assert_eq!(User::load(&aside(&p), 1, |_, _| NONE).unwrap().len(), 2);
        // Interrupted between the two renames.
        fs::remove_file(&p).unwrap(); assert_eq!(get().len(), 2);
        fs::write(&p, b"").unwrap(); fs::write(aside(&p), b"rubbish").unwrap(); assert!(get().is_empty());
        erase(&p); assert_eq!(fs::read_dir(&dir).unwrap().count(), 0);
        st.write(2, dir.join("no/such/x.user"), u.image(1), true); st.wait(); assert_eq!(st.failed().iter().map(|x| x.0).collect::<Vec<_>>(), [2]); assert!(st.failed().is_empty());
        st.write(0, p.clone(), u.image(1), true); drop(st); assert_eq!(get().len(), 3, "written before we go"); fs::remove_dir_all(dir).unwrap();
    }
}
