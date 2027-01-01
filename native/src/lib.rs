//! Thin JNI layer. Every call happens on the host's single engine thread; results go through one
//! shared direct buffer.
use ayano::{book, host::{guarded, Config, Dict, Host}, pinyin::Scheme, session::Lang};
use jni::{objects::{JByteBuffer, JClass, JFloatArray, JIntArray, JString}, sys::{jboolean, jfloat, jint, jlong}, JNIEnv};
use std::{fs::File, io::Read, os::unix::fs::FileExt, path::{Path, PathBuf}};

/// The engine, and what goes back and forth with it.
struct Bridge { host: Host, near: Vec<(u8, f32)>, buf: *mut u16, cap: usize }
/// # Safety: `h` comes from `create` and is used by one thread only.
unsafe fn bridge<'a>(h: jlong) -> &'a mut Bridge { &mut *(h as *mut Bridge) }
/// # Safety: as above.
unsafe fn host<'a>(h: jlong) -> &'a mut Host { &mut bridge(h).host }

#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_create(mut env: JNIEnv, _: JClass, dir: JString, buf: JByteBuffer) -> jlong {
    let Ok(d) = env.get_string(&dir) else { return 0 }; let d: String = d.into();
    let (Ok(p), Ok(n)) = (env.get_direct_buffer_address(&buf), env.get_direct_buffer_capacity(&buf)) else { return 0 };
    guarded(|| Box::into_raw(Box::new(Bridge { host: Host::new(PathBuf::from(d)), near: vec![], buf: p as *mut u16, cap: n / 2 })) as jlong).unwrap_or(0)
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_unpack(mut env: JNIEnv, _: JClass, xz: JByteBuffer, path: JString, at: jlong) -> jlong {
    let (Ok(p), Ok(n)) = (env.get_direct_buffer_address(&xz), env.get_direct_buffer_capacity(&xz)) else { return -1 };
    let Ok(path) = env.get_string(&path) else { return -1 }; let path: String = path.into();
    // SAFETY: the caller holds on to the buffer, a mapping of an immutable asset, until this returns.
    guarded(|| unpack(unsafe { std::slice::from_raw_parts(p, n) }, Path::new(&path), at as u64)).and_then(Result::ok).map_or(-1, |n| n as jlong)
}
fn unpack(xz: &[u8], path: &Path, at: u64) -> std::io::Result<u64> {
    let f = File::options().write(true).open(path)?; let mut r = lzma_rust2::XzReader::new(xz, false); let mut b = vec![0u8; 1 << 18]; let mut n = 0u64;
    loop { let k = r.read(&mut b)?; if k == 0 { return Ok(n); } f.write_all_at(&b[..k], at + n)?; n += k as u64; }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_load(mut env: JNIEnv, _: JClass, h: jlong, lang: jint, path: JString) -> jboolean {
    let h = unsafe { host(h) }; let Ok(p) = env.get_string(&path) else { return 0 }; let p: String = p.into();
    Dict::of(lang).is_some_and(|d| h.load(d, PathBuf::from(p))) as jboolean
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_prefetch(_: JNIEnv, _: JClass, h: jlong, lang: jint) {
    unsafe { host(h) }.run((), |s| s.prefetch(Lang::from_u8(lang as u8)));
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_config(_: JNIEnv, _: JClass, h: jlong, scheme: jint, hant: jint, fuzzy: jint, flags: jint, tz: jint) {
    let on = |b: i32| flags & b != 0;
    unsafe { host(h) }.configure(Config { scheme: Scheme::from_u8(scheme as u8), hant: Scheme::from_u8(hant as u8), fuzzy: fuzzy as u32, typos: on(1), emoji: on(2), mix_english: on(4), learn: on(8), predict: on(16), autocorrect: on(32), japanese: (flags >> 6 & 3) as u8, tz_minutes: tz });
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_lang(_: JNIEnv, _: JClass, h: jlong, lang: jint) { unsafe { host(h) }.set_lang(Lang::from_u8(lang as u8)); }

/// `near` packs up to four neighbouring keys: 8 bits letter + 8 bits cost (1/8 nat) each. Zhuyin has 0x80 for ㄅ and so on.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_key(_: JNIEnv, _: JClass, h: jlong, c: jint, near: jlong) -> jboolean {
    let h = unsafe { bridge(h) }; let Some(c) = char::from_u32(c as u32) else { return 0 };
    h.near.clear(); for i in 0..4 { let v = (near >> (i * 16)) as u16; if v != 0 { h.near.push((v as u8, (v >> 8) as f32 / 8.0)); } }
    // A key that broke something is among what goes into the text instead, and need not go there again.
    let near = std::mem::take(&mut h.near); let r = h.host.run(true, |s| s.key(c, &near)); h.near = near; r as jboolean
}
/// Centres of a..z in key units, and how much higher than wide such a unit is.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_keys(env: JNIEnv, _: JClass, h: jlong, xy: JFloatArray, high: jfloat) {
    let mut b = [0f32; 52]; if env.get_float_array_region(&xy, 0, &mut b).is_ok() { unsafe { host(h) }.run((), |s| { s.high = high; for i in 0..26 { s.keys[i] = (b[i * 2], b[i * 2 + 1]); } }); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_glide(env: JNIEnv, _: JClass, h: jlong, xy: JFloatArray, ms: JIntArray, n: jint, caps: jboolean) -> jboolean {
    let mut b = vec![0f32; (n.max(0) as usize).min(4096) * 2]; if env.get_float_array_region(&xy, 0, &mut b).is_err() { return 0; }
    let p: Vec<(f32, f32)> = b.chunks_exact(2).map(|c| (c[0], c[1])).collect(); let mut t = vec![0; p.len()]; if ms.is_null() || env.get_int_array_region(&ms, 0, &mut t).is_err() { t.clear(); } let t: Vec<f32> = t.into_iter().map(|t| t as f32).collect(); unsafe { host(h) }.run(true, |s| s.glide_timed(&p, &t, caps != 0)) as jboolean
}
/// How the user slides, a to z: twice as many mean distances from the middle of the key, right and down in key units, then how often each was seen, then the numbers of `glide::Moves`.
/// After that, as often as wanted: whose strokes to borrow (0 the same hand, 1 the other one, 2 nobody knows), and what is known of these in the same way. See `Habit::borrow`.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_habit(env: JNIEnv, _: JClass, h: jlong, v: JFloatArray) {
    use ayano::glide::{From, Habit, LENT, MOVES}; const ONE: usize = 78 + MOVES; let n = env.get_array_length(&v).unwrap_or(0).max(0) as usize; if n < ONE { return; } let mut b = vec![0f32; n]; if env.get_float_array_region(&v, 0, &mut b).is_err() { return; }
    let read = |b: &[f32]| { let mut k = Habit::default(); for i in 0..26 { k.mean[i] = (b[i * 2], b[i * 2 + 1]); k.seen[i] = b[52 + i].max(0.0); } if b[78..].iter().all(|x| x.is_finite()) && b[78..85].iter().all(|x| *x >= 0.0) { k.moves.copy_from_slice(&b[78..]); } k };
    let mut k = read(&b[..ONE]); let others = b[ONE..].chunks_exact(ONE + 1); let most = LENT / others.len().max(1) as f32; for o in others { k.borrow(&read(&o[1..]), match o[0] as i32 { 0 => From::Same, 1 => From::Other, _ => From::Any }, most); } unsafe { host(h) }.run((), |s| s.habit = k);
}
/// What strokes showed of that since the last call, once their words were chosen: the numbers of `glide::Moves`, then letter (0 for a), right, down, and so on. Null if there is nothing.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_traced<'a>(env: JNIEnv<'a>, _: JClass, h: jlong) -> JFloatArray<'a> {
    let (v, m) = unsafe { host(h) }.run(Default::default(), |s| std::mem::take(&mut s.traced)); let none = JFloatArray::default(); if v.is_empty() { return none; } let v: Vec<f32> = m.into_iter().chain(v.into_iter().flat_map(|(l, x, y)| [l as f32, x, y])).collect();
    match env.new_float_array(v.len() as i32) { Ok(a) if env.set_float_array_region(&a, 0, &v).is_ok() => a, _ => none }
}
/// How often each pair of `sounds` mattered in what was chosen since the last call, how often the wrong one was typed first, and how many syllables there were. Null if there is nothing.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_sounds<'a>(env: JNIEnv<'a>, _: JClass, h: jlong) -> JIntArray<'a> {
    let mut v = [0i32; 2 * ayano::sounds::PAIRS + 1]; let n = v.len() - 1; for c in unsafe { host(h) }.run(vec![], |s| s.chinese().map(|z| std::mem::take(&mut z.sounds.counts)).collect()) { for (a, b) in v.iter_mut().zip(c.seen.into_iter().chain(c.mixed).chain([c.syllables])) { *a += b as i32; } }
    let none = JIntArray::default(); if v[n] == 0 { return none; } match env.new_int_array(v.len() as i32) { Ok(a) if env.set_int_array_region(&a, 0, &v).is_ok() => a, _ => none }
}
/// 0 backspace, 1 select, 2 raw commit, 3 reset, 4 other text went in, 5 forget, 6 kana modifier, 7 clear learned, 8 save now, 9 this one of the syllables on offer is meant, 10 stroke ended, 11 rest, 12 word lists were imported or deleted, 13 list what the syllables may be: 1 on, 0 off, 14 characters deleted by hand, 15 save in the background, 16 type at this syllable, 17 of the candidate in the upper bits keep as many pieces as the lower eight say
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_op(_: JNIEnv, _: JClass, h: jlong, op: jint, a: jint) -> jboolean {
    let i = a.max(0) as usize;
    unsafe { host(h) }.run(false, |s| match op {
        0 => s.backspace(), 1 => s.select(i), 2 => s.commit_raw(), 3 => { s.reset(); true } 4 => { s.committed_other(); true } 5 => { s.forget(i); true }
        6 => s.modify(), 7 => { s.clear_learned(); s.save().is_ok() } 8 => s.save().is_ok(),
        9 => s.syllable(i),
        10 => { s.end_glide(); true } 11 => { s.release(); true } 12 => { s.books_changed(); true } 13 => { s.firsts = a != 0; true } 14 => { s.erased(i); true } 15 => { s.save_soon(); true } 16 => s.point(i), 17 => s.keep(i >> 8, i & 255),
        _ => false,
    }) as jboolean
}
/// What the candidate can be divided into, one a line; nothing if it cannot.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_pieces<'a>(env: JNIEnv<'a>, _: JClass, h: jlong, i: jint) -> JString<'a> {
    env.new_string(unsafe { host(h) }.run(vec![], |s| s.pieces(i.max(0) as usize)).join("\n")).unwrap_or_default()
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_result(_: JNIEnv, _: JClass, h: jlong, from: jint, max: jint) -> jint {
    let Bridge { host: h, buf, cap, .. } = unsafe { bridge(h) }; let out = unsafe { std::slice::from_raw_parts_mut(*buf, *cap) };
    let (from, max) = (from.max(0) as usize, max.max(0) as usize); match h.run(0, |s| s.write(from, max, out)) { 0 => h.run(0, |s| s.write(from, max, out)) as jint, n => n as jint }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_context(mut env: JNIEnv, _: JClass, h: jlong, word: JString) {
    let h = unsafe { host(h) };
    if word.is_null() { h.run((), |s| s.set_context(None)); } else if let Ok(w) = env.get_string(&word) { let w: String = w.into(); h.run((), |s| s.set_context(Some(&w))); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_reverted(mut env: JNIEnv, _: JClass, h: jlong, word: JString) {
    if let Ok(w) = env.get_string(&word) { let w: String = w.into(); unsafe { host(h) }.run((), |s| if let Some(e) = &mut s.en { e.unlearn_fix(&w); }); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_destroy(_: JNIEnv, _: JClass, h: jlong) { if h != 0 { let h = unsafe { Box::from_raw(h as *mut Bridge) }; guarded(|| drop(h)); } }

// Word lists: these touch only files and may run on any thread.

fn known(dicts: &str) -> book::Known { let p: Vec<&Path> = dicts.split('\n').map(Path::new).collect(); p.try_into().map_or_else(|_| book::Known::default(), book::Known::at) }
fn fields(r: &book::Report) -> String { format!("{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}", r.id, r.format, r.title, r.zh, r.ja, r.raw, r.known, r.learned, r.bad, r.cut as u8, r.jp) }
/// `dicts`: paths of zh, moe, ja, en and hant, one a line. Returns the fields of a report, or `!` and why not.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_importBook<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, dicts: JString, file: JString, name: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, dicts, file, name) = (get(&dir), get(&dicts), get(&file), get(&name)); use book::Refused::*;
    let r = match std::fs::metadata(&file) { Err(_) => Err(Io), Ok(m) if m.len() > book::MAX_FILE as u64 => Err(TooBig), Ok(_) => std::fs::read(&file).map_err(|_| Io).and_then(|b| guarded(|| book::import(Path::new(&dir), &known(&dicts), &b, &name)).unwrap_or(Err(Unknown))) };
    env.new_string(match r { Ok(r) => fields(&r), Err(TooBig) => "!big".into(), Err(Unknown) => "!unknown".into(), Err(Empty) => "!empty".into(), Err(Io) => "!io".into(), Err(Refers(v)) => format!("!refers\t{}", v.join("\t")) }).unwrap_or_default()
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_prepareBooks(mut env: JNIEnv, _: JClass, dir: JString, dicts: JString) {
    if let (Ok(d), Ok(k)) = (env.get_string(&dir).map(String::from), env.get_string(&dicts).map(String::from)) { guarded(|| book::prepare(Path::new(&d), &known(&k))); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_books<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString) -> JString<'a> {
    let d = env.get_string(&dir).map(String::from).unwrap_or_default(); env.new_string(guarded(|| book::shelf(Path::new(&d)).iter().map(fields).collect::<Vec<_>>().join("\n")).unwrap_or_default()).unwrap_or_default()
}
/// What was learned and fits `query`, at most `max` words, the most used first: kind, reading, word and how often, one a line. The words that are never suggested come first, with `!` in front.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_learned<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, query: JString, max: jint) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, query) = (get(&dir), get(&query));
    let s = guarded(|| { let (words, never) = book::learned::find(Path::new(&dir), &query, max.max(0) as usize); never.iter().map(|(k, t)| format!("!{}\t\t{t}\t0\n", k.tag())).chain(words.iter().map(|e| format!("{}\t{}\t{}\t{:.2}\n", e.kind.tag(), e.key, e.text, e.weight))).collect::<String>() }).unwrap_or_default(); env.new_string(s).unwrap_or_default()
}
/// `how`: 0 forgets how `words`, one a line, were used, 1 does and never suggests them again, 2 suggests them again. Nobody may have the files open.
/// Returns what `teach` needs to bring back the first two, or `!` if it did not work.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_relearn<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, kind: JString, words: JString, how: jint) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, kind, words) = (get(&dir), get(&kind), get(&words)); use book::learned::Change::*; let dir = Path::new(&dir); let v: Vec<&str> = words.lines().collect();
    let r = match (book::Kind::of(&kind), [Forget, Never, Again].get(how as usize)) { (Some(k), Some(&c)) => guarded(|| { let was = if c == Again { vec![] } else { book::learned::of(dir, k, &v) }; book::learned::change(dir, k, &v, c).ok().map(|_| was) }).flatten(), _ => None };
    env.new_string(r.map_or("!".into(), |v| v.iter().map(|e| format!("{}\t{}\t{}\t{}", e.kind.tag(), e.key, e.text, e.weight)).collect::<Vec<_>>().join("\n"))).unwrap_or_default()
}
/// `rows`: word and reading, one a line. The same lines come back the way `makeBook` wants them, empty for what nobody could type.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_checkWords<'a>(mut env: JNIEnv<'a>, _: JClass, dicts: JString, rows: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dicts, rows) = (get(&dicts), get(&rows)); let v: Vec<(&str, &str)> = rows.lines().map(|l| l.split_once('\t').unwrap_or((l, ""))).collect();
    let checked = guarded(|| book::check(&known(&dicts), &v)).unwrap_or_else(|| vec![None; v.len()]);
    env.new_string(checked.iter().map(|e| e.as_ref().map_or(String::new(), |e| format!("{}\t{}\t{}\t0", e.kind.tag(), e.key, e.text))).collect::<Vec<_>>().join("\n")).unwrap_or_default()
}
/// The same for something Japanese that Chinese names or Latin letters lead to: how it is written, those names, those letters, one a line, with `|` in between.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_checkNames<'a>(mut env: JNIEnv<'a>, _: JClass, dicts: JString, rows: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dicts, rows) = (get(&dicts), get(&rows)); let v: Vec<[&str; 3]> = rows.lines().map(|l| { let mut f = l.split('\t'); [(); 3].map(|_| f.next().unwrap_or("")) }).collect();
    let checked = guarded(|| book::check_names(&known(&dicts), &v)).unwrap_or_else(|| vec![None; v.len()]);
    env.new_string(checked.iter().map(|e| e.as_ref().map_or(String::new(), |e| format!("{}\t{}\t{}\t0", e.kind.tag(), e.key, e.text))).collect::<Vec<_>>().join("\n")).unwrap_or_default()
}
/// `words` as they come from `checkWords`, `checkNames` and `learned`. Returns the id of the book, or nothing.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_makeBook<'a>(mut env: JNIEnv<'a>, _: JClass, dir: JString, dicts: JString, format: JString, title: JString, words: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, dicts, format, title, words) = (get(&dir), get(&dicts), get(&format), get(&title), get(&words));
    env.new_string(guarded(|| book::make(Path::new(&dir), &known(&dicts), &format, &title, &book::lines(&words))).and_then(Result::ok).unwrap_or_default()).unwrap_or_default()
}
/// For every one of `words` a 1 if it comes with the app, a 2 if it does with another reading, otherwise a 0.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_shipped<'a>(mut env: JNIEnv<'a>, _: JClass, dicts: JString, words: JString) -> JString<'a> {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dicts, words) = (get(&dicts), get(&words));
    env.new_string(guarded(|| { let (k, es) = (known(&dicts), book::lines(&words)); book::shipped(&k, &es).into_iter().zip(book::misread(&k, &es)).map(|(s, m)| if s { '1' } else if m { '2' } else { '0' }).collect::<String>() }).unwrap_or_default()).unwrap_or_default()
}
/// `words` with how often they are to count as used. The engine takes them in the next time it opens or hears of new books.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_teach(mut env: JNIEnv, _: JClass, dir: JString, words: JString) -> jboolean {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, words) = (get(&dir), get(&words)); guarded(|| book::teach(Path::new(&dir), &book::lines(&words)).is_ok()).unwrap_or(false) as jboolean
}
/// Returns the number of words written, or -1.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_exportBook(mut env: JNIEnv, _: JClass, dir: JString, from: JString, format: jint, file: JString) -> jint {
    let mut get = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default(); let (dir, from, file) = (get(&dir), get(&from), get(&file)); let Some(&f) = book::Format::ALL.get(format as usize) else { return -1 };
    guarded(|| book::export(Path::new(&dir), &from, f)).and_then(Result::ok).and_then(|(b, n)| std::fs::write(file, b).ok().map(|_| n as jint)).unwrap_or(-1)
}
