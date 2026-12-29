//! Thin JNI layer. Every call happens on the host's single engine thread; results go through one
//! shared direct buffer.
use typemore_core::{bin::Container, book, pinyin::Scheme, session::{Lang, Session}};
use jni::{objects::{JByteBuffer, JClass, JFloatArray, JString}, sys::{jboolean, jfloat, jint, jlong}, JNIEnv};
use std::{fs::File, io::{Read, Write}, os::unix::fs::FileExt, path::{Path, PathBuf}};

/// Where in the source the engine broke goes into a file in `dir`, one line each time, for the report of the crash (Crash.kt).
/// Only the place: the message may quote what was typed.
fn note_breaks(dir: PathBuf) {
    static ONCE: std::sync::Once = std::sync::Once::new(); let p = dir.join("engine-errors.txt");
    ONCE.call_once(|| std::panic::set_hook(Box::new(move |i| { let Some(l) = i.location() else { return };
        if std::fs::metadata(&p).is_ok_and(|m| m.len() > 4096) { let _ = std::fs::remove_file(&p); }
        if let Ok(mut f) = File::options().create(true).append(true).open(&p) { let _ = writeln!(f, "{}:{}:{}", l.file(), l.line(), l.column()); } })));
}

struct Host { s: Session, buf: *mut u16, cap: usize, near: Vec<(u8, f32)> }

/// # Safety: `h` comes from `create` and is used by one thread only.
unsafe fn host<'a>(h: jlong) -> &'a mut Host { &mut *(h as *mut Host) }

#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_create(mut env: JNIEnv, _: JClass, dir: JString, buf: JByteBuffer) -> jlong {
    let Ok(d) = env.get_string(&dir) else { return 0 }; let d: String = d.into(); note_breaks(PathBuf::from(&d));
    let (Ok(p), Ok(n)) = (env.get_direct_buffer_address(&buf), env.get_direct_buffer_capacity(&buf)) else { return 0 };
    Box::into_raw(Box::new(Host { s: Session::new(&PathBuf::from(d)), buf: p as *mut u16, cap: n / 2, near: Vec::new() })) as jlong
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_unpack(mut env: JNIEnv, _: JClass, xz: JByteBuffer, path: JString, at: jlong) -> jlong {
    let (Ok(p), Ok(n)) = (env.get_direct_buffer_address(&xz), env.get_direct_buffer_capacity(&xz)) else { return -1 };
    let Ok(path) = env.get_string(&path) else { return -1 }; let path: String = path.into();
    // SAFETY: the caller holds on to the buffer, a mapping of an immutable asset, until this returns.
    unpack(unsafe { std::slice::from_raw_parts(p, n) }, Path::new(&path), at as u64).map_or(-1, |n| n as jlong)
}
fn unpack(xz: &[u8], path: &Path, at: u64) -> std::io::Result<u64> {
    let f = File::options().write(true).open(path)?; let mut r = lzma_rust2::XzReader::new(xz, false); let mut b = vec![0u8; 1 << 18]; let mut n = 0u64;
    loop { let k = r.read(&mut b)?; if k == 0 { return Ok(n); } f.write_all_at(&b[..k], at + n)?; n += k as u64; }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_load(mut env: JNIEnv, _: JClass, h: jlong, lang: jint, path: JString) -> jboolean {
    let h = unsafe { host(h) }; let Ok(p) = env.get_string(&path) else { return 0 }; let p: String = p.into();
    Container::open(Path::new(&p)).and_then(|c| if lang == 16 { h.s.add_pack(c); Ok(()) } else if lang == 17 { h.s.add_japan(c) } else { h.s.load(Lang::from_u8(lang as u8), c) }).is_ok() as jboolean
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_prefetch(_: JNIEnv, _: JClass, h: jlong, lang: jint) {
    let s = unsafe { &host(h).s };
    match Lang::from_u8(lang as u8) { l @ (Lang::Zh | Lang::Hant) => if let Some(z) = s.chinese_of(l) { z.dict().prefetch() }, Lang::En => if let Some(z) = &s.en { z.dict().prefetch() }, Lang::Ja => if let Some(z) = &s.ja { z.dict().prefetch() } }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_config(_: JNIEnv, _: JClass, h: jlong, scheme: jint, hant: jint, fuzzy: jint, flags: jint, tz: jint) {
    let s = unsafe { &mut host(h).s }; let on = |b: i32| flags & b != 0;
    s.configure(Scheme::from_u8(scheme as u8), Scheme::from_u8(hant as u8), fuzzy as u32, on(1)); for z in s.chinese() { z.emoji = on(2); z.japanese = (flags >> 6 & 3) as u8; }
    s.mix_english = on(4); s.set_learning(on(8)); s.set_predict(on(16)); if let Some(e) = &mut s.en { e.autocorrect = on(32); } s.tz_minutes = tz;
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_lang(_: JNIEnv, _: JClass, h: jlong, lang: jint) { unsafe { host(h) }.s.set_lang(Lang::from_u8(lang as u8)); }

/// `near` packs up to four neighbouring keys: 8 bits letter + 8 bits cost (1/8 nat) each. Zhuyin has 0x80 for ㄅ and so on.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_key(_: JNIEnv, _: JClass, h: jlong, c: jint, near: jlong) -> jboolean {
    let h = unsafe { host(h) }; let Some(c) = char::from_u32(c as u32) else { return 0 };
    h.near.clear(); for i in 0..4 { let v = (near >> (i * 16)) as u16; if v != 0 { h.near.push((v as u8, (v >> 8) as f32 / 8.0)); } }
    h.s.key(c, &h.near) as jboolean
}
/// Centres of a..z in key units, and how much higher than wide such a unit is.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_keys(env: JNIEnv, _: JClass, h: jlong, xy: JFloatArray, high: jfloat) {
    let mut b = [0f32; 52]; if env.get_float_array_region(&xy, 0, &mut b).is_ok() { let s = unsafe { &mut host(h).s }; s.high = high; let k = &mut s.keys; for i in 0..26 { k[i] = (b[i * 2], b[i * 2 + 1]); } }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_glide(env: JNIEnv, _: JClass, h: jlong, xy: JFloatArray, n: jint, caps: jboolean) -> jboolean {
    let mut b = vec![0f32; (n.max(0) as usize).min(4096) * 2]; if env.get_float_array_region(&xy, 0, &mut b).is_err() { return 0; }
    let p: Vec<(f32, f32)> = b.chunks_exact(2).map(|c| (c[0], c[1])).collect(); unsafe { host(h) }.s.glide(&p, caps != 0) as jboolean
}
/// How the user slides, a to z: twice as many mean distances from the middle of the key, right and down in key units, then how often each was seen.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_habit(env: JNIEnv, _: JClass, h: jlong, v: JFloatArray) {
    let mut b = [0f32; 78]; if env.get_float_array_region(&v, 0, &mut b).is_ok() { let k = unsafe { &mut host(h).s.habit }; for i in 0..26 { k.mean[i] = (b[i * 2], b[i * 2 + 1]); k.seen[i] = b[52 + i] as u32; } }
}
/// What strokes showed of that since the last call, once their words were chosen: letter (0 for a), right, down, and so on. Null if there is nothing.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_traced<'a>(env: JNIEnv<'a>, _: JClass, h: jlong) -> JFloatArray<'a> {
    let v: Vec<f32> = std::mem::take(&mut unsafe { host(h) }.s.traced).into_iter().flat_map(|(l, x, y)| [l as f32, x, y]).collect(); let none = JFloatArray::default(); if v.is_empty() { return none; }
    match env.new_float_array(v.len() as i32) { Ok(a) if env.set_float_array_region(&a, 0, &v).is_ok() => a, _ => none }
}
/// 0 backspace, 1 select, 2 raw commit, 3 reset, 4 other text went in, 5 forget, 6 kana modifier, 7 clear learned, 8 save now, 9 this one of the syllables on offer is meant, 10 stroke ended, 11 rest, 12 word lists were imported or deleted, 13 list what the syllables may be: 1 on, 0 off, 14 characters deleted by hand, 15 save in the background, 16 type at this syllable
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_op(_: JNIEnv, _: JClass, h: jlong, op: jint, a: jint) -> jboolean {
    let s = unsafe { &mut host(h).s }; let i = a.max(0) as usize;
    (match op {
        0 => s.backspace(), 1 => s.select(i), 2 => s.commit_raw(), 3 => { s.reset(); true } 4 => { s.committed_other(); true } 5 => { s.forget(i); true }
        6 => s.modify(), 7 => { s.clear_learned(); s.save().is_ok() } 8 => s.save().is_ok(),
        9 => s.syllable(i),
        10 => { s.end_glide(); true } 11 => { s.release(); true } 12 => { s.books_changed(); true } 13 => { s.firsts = a != 0; true } 14 => { s.erased(i); true } 15 => { s.save_soon(); true } 16 => s.point(i),
        _ => false,
    }) as jboolean
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_result(_: JNIEnv, _: JClass, h: jlong, from: jint, max: jint) -> jint {
    let h = unsafe { host(h) }; let out = unsafe { std::slice::from_raw_parts_mut(h.buf, h.cap) };
    h.s.write(from.max(0) as usize, max.max(0) as usize, out) as jint
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_context(mut env: JNIEnv, _: JClass, h: jlong, word: JString) {
    let s = unsafe { &mut host(h).s };
    if word.is_null() { s.set_context(None); } else if let Ok(w) = env.get_string(&word) { let w: String = w.into(); s.set_context(Some(&w)); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_reverted(mut env: JNIEnv, _: JClass, h: jlong, word: JString) {
    if let (Some(e), Ok(w)) = (&mut unsafe { host(h) }.s.en, env.get_string(&word)) { let w: String = w.into(); e.unlearn_fix(&w); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_destroy(_: JNIEnv, _: JClass, h: jlong) { if h != 0 { drop(unsafe { Box::from_raw(h as *mut Host) }); } }

// Word lists: these touch only files and may run on any thread.

fn known(dicts: &str) -> book::Known { let p: Vec<&Path> = dicts.split('\n').map(Path::new).collect(); p.try_into().map_or_else(|_| book::Known::default(), book::Known::at) }
fn fields(r: &book::Report) -> String { format!("{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}", r.id, r.format, r.title, r.zh, r.ja, r.raw, r.known, r.learned, r.bad, r.cut as u8) }
/// `dicts`: paths of zh, moe, ja, en and hant, one a line. Returns the fields of a report, or `!` and why not.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_importBook<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, dicts: JString, file: JString, name: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, dicts, file, name) = (get(&dir), get(&dicts), get(&file), get(&name)); use book::Refused::*;
    let r = match std::fs::metadata(&file) { Err(_) => Err(Io), Ok(m) if m.len() > book::MAX_FILE as u64 => Err(TooBig), Ok(_) => std::fs::read(&file).map_err(|_| Io).and_then(|b| book::import(Path::new(&dir), &known(&dicts), &b, &name)) };
    env.new_string(match r { Ok(r) => fields(&r), Err(TooBig) => "!big".into(), Err(Unknown) => "!unknown".into(), Err(Empty) => "!empty".into(), Err(Io) => "!io".into(), Err(Refers(v)) => format!("!refers\t{}", v.join("\t")) }).unwrap_or_default()
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_prepareBooks(mut env: JNIEnv, _: JClass, dir: JString, dicts: JString) {
    if let (Ok(d), Ok(k)) = (env.get_string(&dir).map(String::from), env.get_string(&dicts).map(String::from)) { book::prepare(Path::new(&d), &known(&k)); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_books<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString) -> JString<'a> {
    let d = env.get_string(&dir).map(String::from).unwrap_or_default(); env.new_string(book::shelf(Path::new(&d)).iter().map(fields).collect::<Vec<_>>().join("\n")).unwrap_or_default()
}
/// What was learned and fits `query`, at most `max` words, the most used first: kind, reading, word and how often, one a line. The words that are never suggested come first, with `!` in front.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_learned<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, query: JString, max: jint) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, query) = (get(&dir), get(&query)); let (words, never) = book::learned::find(Path::new(&dir), &query, max.max(0) as usize);
    let s: String = never.iter().map(|(k, t)| format!("!{}\t\t{t}\t0\n", k.tag())).chain(words.iter().map(|e| format!("{}\t{}\t{}\t{:.2}\n", e.kind.tag(), e.key, e.text, e.weight))).collect(); env.new_string(s).unwrap_or_default()
}
/// `how`: 0 forgets how `words`, one a line, were used, 1 does and never suggests them again, 2 suggests them again. Nobody may have the files open.
/// Returns what `teach` needs to bring back the first two, or `!` if it did not work.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_relearn<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, kind: JString, words: JString, how: jint) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, kind, words) = (get(&dir), get(&kind), get(&words)); use book::learned::Change::*; let dir = Path::new(&dir); let v: Vec<&str> = words.lines().collect();
    let r = match (book::Kind::of(&kind), [Forget, Never, Again].get(how as usize)) { (Some(k), Some(&c)) => { let was = if c == Again { vec![] } else { book::learned::of(dir, k, &v) }; book::learned::change(dir, k, &v, c).ok().map(|_| was) } _ => None };
    env.new_string(r.map_or("!".into(), |v| v.iter().map(|e| format!("{}\t{}\t{}\t{}", e.kind.tag(), e.key, e.text, e.weight)).collect::<Vec<_>>().join("\n"))).unwrap_or_default()
}
/// `rows`: word and reading, one a line. The same lines come back the way `makeBook` wants them, empty for what nobody could type.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_checkWords<'a>(mut env: JNIEnv<'a>, _: JClass, dicts: JString, rows: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dicts, rows) = (get(&dicts), get(&rows)); let v: Vec<(&str, &str)> = rows.lines().map(|l| l.split_once('\t').unwrap_or((l, ""))).collect();
    env.new_string(book::check(&known(&dicts), &v).iter().map(|e| e.as_ref().map_or(String::new(), |e| format!("{}\t{}\t{}\t0", e.kind.tag(), e.key, e.text))).collect::<Vec<_>>().join("\n")).unwrap_or_default()
}
/// `words` as they come from `checkWords` and `learned`. Returns the id of the book, or nothing.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_makeBook<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, dicts: JString, format: JString, title: JString, words: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, dicts, format, title, words) = (get(&dir), get(&dicts), get(&format), get(&title), get(&words));
    env.new_string(book::make(Path::new(&dir), &known(&dicts), &format, &title, &book::lines(&words)).unwrap_or_default()).unwrap_or_default()
}
/// For every one of `words` a 1 if it comes with the app, a 2 if it does with another reading, otherwise a 0.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_shipped<'a>(mut env: JNIEnv<'a>, _: JClass, dicts: JString, words: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dicts, words) = (get(&dicts), get(&words)); let (k, es) = (known(&dicts), book::lines(&words));
    env.new_string(book::shipped(&k, &es).into_iter().zip(book::misread(&k, &es)).map(|(s, m)| if s { '1' } else if m { '2' } else { '0' }).collect::<String>()).unwrap_or_default()
}
/// `words` with how often they are to count as used. The engine takes them in the next time it opens or hears of new books.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_teach(mut env: JNIEnv, _: JClass, dir: JString, words: JString) -> jboolean {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, words) = (get(&dir), get(&words)); book::teach(Path::new(&dir), &book::lines(&words)).is_ok() as jboolean
}
/// Returns the number of words written, or -1.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_exportBook(mut env: JNIEnv, _: JClass, dir: JString, from: JString, format: jint, file: JString) -> jint {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, from, file) = (get(&dir), get(&from), get(&file)); let Some(&f) = book::Format::ALL.get(format as usize) else { return -1 };
    book::export(Path::new(&dir), &from, f).and_then(|(b, n)| std::fs::write(file, b).map(|_| n as jint)).unwrap_or(-1)
}

#[cfg(test)]
mod tests {
    #[test] fn a_break_leaves_its_place_and_nothing_typed() {
        let dir = std::env::temp_dir().join(format!("typemore-breaks-{}", std::process::id())); let _ = std::fs::remove_dir_all(&dir); std::fs::create_dir_all(&dir).unwrap(); super::note_breaks(dir.clone());
        for _ in 0..300 { let _ = std::panic::catch_unwind(|| panic!("我的密码")); } let s = std::fs::read_to_string(dir.join("engine-errors.txt")).unwrap(); std::fs::remove_dir_all(dir).unwrap();
        assert!(s.lines().all(|l| l.contains("lib.rs:")) && s.len() < 5000, "{s}");
    }
}
