//! Thin JNI layer. Every call happens on the host's single engine thread; results go through one
//! shared direct buffer.
use typemore_core::{bin::Container, pinyin::Scheme, session::{Lang, Session}};
use jni::{objects::{JByteBuffer, JClass, JFloatArray, JString}, sys::{jboolean, jint, jlong}, JNIEnv};
use std::{fs::File, io::Read, os::unix::fs::FileExt, path::{Path, PathBuf}};

struct Host { s: Session, buf: *mut u16, cap: usize, near: Vec<(u8, f32)> }

/// # Safety: `h` comes from `create` and is used by one thread only.
unsafe fn host<'a>(h: jlong) -> &'a mut Host { &mut *(h as *mut Host) }

#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_create(mut env: JNIEnv, _: JClass, dir: JString, buf: JByteBuffer) -> jlong {
    let Ok(d) = env.get_string(&dir) else { return 0 }; let d: String = d.into();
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
    Container::open(Path::new(&p)).and_then(|c| if lang == 3 { h.s.add_pack(c); Ok(()) } else { h.s.load(Lang::from_u8(lang as u8), c) }).is_ok() as jboolean
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_prefetch(_: JNIEnv, _: JClass, h: jlong, lang: jint) {
    let s = unsafe { &host(h).s };
    match Lang::from_u8(lang as u8) { Lang::Zh => if let Some(z) = &s.zh { z.dict().prefetch() }, Lang::En => if let Some(z) = &s.en { z.dict().prefetch() }, Lang::Ja => if let Some(z) = &s.ja { z.dict().prefetch() } }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_config(_: JNIEnv, _: JClass, h: jlong, scheme: jint, fuzzy: jint, flags: jint, tz: jint) {
    let s = unsafe { &mut host(h).s }; let on = |b: i32| flags & b != 0;
    if let Some(z) = &mut s.zh { z.configure(Scheme::from_u8(scheme as u8), fuzzy as u32, on(1)); z.emoji = on(2); }
    s.mix_english = on(4); s.set_learning(on(8)); s.set_predict(on(16)); if let Some(e) = &mut s.en { e.autocorrect = on(32); } s.tz_minutes = tz;
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_lang(_: JNIEnv, _: JClass, h: jlong, lang: jint) { unsafe { host(h) }.s.set_lang(Lang::from_u8(lang as u8)); }

/// `near` packs up to four neighbouring keys: 8 bits letter + 8 bits cost (1/8 nat) each.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_key(_: JNIEnv, _: JClass, h: jlong, c: jint, near: jlong) -> jboolean {
    let h = unsafe { host(h) }; let Some(c) = char::from_u32(c as u32) else { return 0 };
    h.near.clear(); for i in 0..4 { let v = (near >> (i * 16)) as u16; if v != 0 { h.near.push((v as u8, (v >> 8) as f32 / 8.0)); } }
    h.s.key(c, &h.near) as jboolean
}
/// Centres of a..z in key units.
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_keys(env: JNIEnv, _: JClass, h: jlong, xy: JFloatArray) {
    let mut b = [0f32; 52]; if env.get_float_array_region(&xy, 0, &mut b).is_ok() { let k = unsafe { &mut host(h).s.keys }; for i in 0..26 { k[i] = (b[i * 2], b[i * 2 + 1]); } }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_glide(env: JNIEnv, _: JClass, h: jlong, xy: JFloatArray, n: jint, caps: jboolean) -> jboolean {
    let mut b = vec![0f32; (n.max(0) as usize).min(4096) * 2]; if env.get_float_array_region(&xy, 0, &mut b).is_err() { return 0; }
    let p: Vec<(f32, f32)> = b.chunks_exact(2).map(|c| (c[0], c[1])).collect(); unsafe { host(h) }.s.glide(&p, caps != 0) as jboolean
}
/// 0 backspace, 1 select, 2 raw commit, 3 reset, 4 other text went in, 5 forget, 6 kana modifier, 7 clear learned, 8 save, 9 nine-key syllable, 10 stroke ended
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_op(_: JNIEnv, _: JClass, h: jlong, op: jint, a: jint) -> jboolean {
    let s = unsafe { &mut host(h).s }; let i = a.max(0) as usize;
    (match op {
        0 => s.backspace(), 1 => s.select(i), 2 => s.commit_raw(), 3 => { s.reset(); true } 4 => { s.committed_other(); true } 5 => { s.forget(i); true }
        6 => s.modify(), 7 => { s.clear_learned(); s.save().is_ok() } 8 => s.save().is_ok(),
        9 => match &mut s.zh { Some(z) => match z.head_syllables().get(i).copied() { Some((t, n)) => { let mut v = t.as_bytes().to_vec(); v.push(b'\''); z.replace_head(n, &v); true } None => false }, None => false },
        10 => { s.end_glide(); true } 11 => { s.release(); true }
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
    let s = unsafe { &mut host(h).s }; let Some(e) = &mut s.en else { return };
    if word.is_null() { e.set_context(None); } else if let Ok(w) = env.get_string(&word) { let w: String = w.into(); e.set_context(Some(&w)); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_reverted(mut env: JNIEnv, _: JClass, h: jlong, word: JString) {
    if let (Some(e), Ok(w)) = (&mut unsafe { host(h) }.s.en, env.get_string(&word)) { let w: String = w.into(); e.unlearn_fix(&w); }
}
#[no_mangle]
pub extern "system" fn Java_dev_typemore_ime_engine_Native_destroy(_: JNIEnv, _: JClass, h: jlong) { if h != 0 { drop(unsafe { Box::from_raw(h as *mut Host) }); } }
