//! Container shared by every dictionary: a small header, then typed sections.
//! Files are used straight from an mmap (on Android: straight out of the APK), so nothing is
//! ever parsed or copied at start-up. Little-endian only, like every Android ABI.
use std::{fs::File, io, io::Write, marker::PhantomData, ops::Deref, path::Path, sync::Arc};

const MAGIC: u32 = 0x4b_44_4d_54; // "TMDK"
const VERSION: u32 = 1;

/// Plain-old-data that may be viewed in place.
/// # Safety
/// Implementors must accept any bit pattern and need at most 4-byte alignment.
pub unsafe trait Pod: Copy + 'static {}
unsafe impl Pod for u8 {}
unsafe impl Pod for i8 {}
unsafe impl Pod for u16 {}
unsafe impl Pod for i16 {}
unsafe impl Pod for u32 {}

pub enum Backing { Map(memmap2::Mmap, usize, usize), Mem(Vec<u32>, usize) }
impl Backing {
    fn bytes(&self) -> &[u8] {
        match self {
            Backing::Map(m, off, len) => &m[*off..*off + *len],
            // SAFETY: a u32 buffer is always valid to view as bytes.
            Backing::Mem(v, len) => unsafe { std::slice::from_raw_parts(v.as_ptr() as *const u8, *len) },
        }
    }
}

/// A typed view that keeps the mapping alive.
pub struct Sec<T: Pod> { ptr: *const T, len: usize, _own: Arc<Backing>, _p: PhantomData<T> }
// SAFETY: the data is immutable for the lifetime of the mapping.
unsafe impl<T: Pod> Send for Sec<T> {}
unsafe impl<T: Pod> Sync for Sec<T> {}
impl<T: Pod> Deref for Sec<T> {
    type Target = [T];
    #[inline(always)]
    fn deref(&self) -> &[T] { unsafe { std::slice::from_raw_parts(self.ptr, self.len) } }
}

pub struct Container { own: Arc<Backing>, dir: Vec<(u32, usize, usize)> }

fn bad(m: &str) -> io::Error { io::Error::new(io::ErrorKind::InvalidData, m.to_string()) }

impl Container {
    pub fn open(path: &Path) -> io::Result<Self> {
        let f = File::open(path)?;
        let len = f.metadata()?.len() as usize;
        Self::map(&f, 0, len)
    }
    /// `offset` need not be page aligned (APK assets are only 4-byte aligned).
    pub fn map(f: &File, offset: u64, len: usize) -> io::Result<Self> {
        const PAGE: u64 = 16384; // valid for both 4K and 16K kernels
        let base = offset / PAGE * PAGE;
        let delta = (offset - base) as usize;
        // SAFETY: the APK / dictionary file is immutable while installed.
        let m = unsafe { memmap2::MmapOptions::new().offset(base).len(len + delta).map(f)? };
        if (m.as_ptr() as usize + delta) % 4 != 0 { return Err(bad("unaligned asset")); }
        Self::parse(Arc::new(Backing::Map(m, delta, len)))
    }
    pub fn from_bytes(b: &[u8]) -> io::Result<Self> {
        let mut v = vec![0u32; b.len().div_ceil(4)];
        // SAFETY: destination is at least b.len() bytes long.
        unsafe { std::ptr::copy_nonoverlapping(b.as_ptr(), v.as_mut_ptr() as *mut u8, b.len()) };
        Self::parse(Arc::new(Backing::Mem(v, b.len())))
    }
    fn parse(own: Arc<Backing>) -> io::Result<Self> {
        let b = own.bytes();
        let u = |i: usize| b.get(i * 4..i * 4 + 4).map(|x| u32::from_le_bytes(x.try_into().unwrap()));
        if u(0) != Some(MAGIC) || u(1) != Some(VERSION) { return Err(bad("not a Typemore dictionary")); }
        let n = u(2).ok_or_else(|| bad("truncated"))? as usize;
        if n > 256 { return Err(bad("corrupt header")); }
        let mut dir = Vec::with_capacity(n);
        for i in 0..n {
            let (t, o, l) = (u(3 + i * 3), u(4 + i * 3), u(5 + i * 3));
            let (Some(t), Some(o), Some(l)) = (t, o, l) else { return Err(bad("truncated")) };
            let (o, l) = (o as usize * 4, l as usize);
            if o.checked_add(l).is_none_or(|e| e > b.len()) { return Err(bad("section out of range")); }
            dir.push((t, o, l));
        }
        Ok(Self { own, dir })
    }
    pub fn sec<T: Pod>(&self, tag: &[u8; 4]) -> io::Result<Sec<T>> {
        let t = u32::from_le_bytes(*tag);
        let &(_, o, l) = self.dir.iter().find(|d| d.0 == t).ok_or_else(|| bad("missing section"))?;
        let ptr = self.own.bytes()[o..].as_ptr() as *const T;
        Ok(Sec { ptr, len: l / std::mem::size_of::<T>(), _own: self.own.clone(), _p: PhantomData })
    }
    /// Ask the kernel to read ahead the given sections, off the UI thread.
    #[cfg(unix)]
    /// Unmap the pages without forgetting them: they stay in the system's page cache, where they cost this process
    /// nothing and can be dropped under memory pressure. The next access maps them again, without reading the disk.
    pub fn release(&self) {
        // SAFETY: a file mapping that is never written; dropped pages come back with the same contents.
        #[cfg(unix)] if let Backing::Map(m, ..) = &*self.own { let _ = unsafe { m.unchecked_advise(memmap2::UncheckedAdvice::DontNeed) }; }
    }
    pub fn prefetch(&self, tags: &[&[u8; 4]]) {
        if let Backing::Map(m, delta, _) = &*self.own {
            for t in tags {
                let t = u32::from_le_bytes(**t);
                if let Some(&(_, o, l)) = self.dir.iter().find(|d| d.0 == t) {
                    let _ = m.advise_range(memmap2::Advice::WillNeed, delta + o, l);
                }
            }
        }
    }
}

#[derive(Default)]
pub struct Writer { secs: Vec<(u32, Vec<u8>)> }
impl Writer {
    pub fn add<T: Pod>(&mut self, tag: &[u8; 4], data: &[T]) {
        // SAFETY: Pod slices are valid byte sequences.
        let b = unsafe { std::slice::from_raw_parts(data.as_ptr() as *const u8, std::mem::size_of_val(data)) };
        self.secs.push((u32::from_le_bytes(*tag), b.to_vec()));
    }
    /// A number for what is in it so far. Learned words keep the places of theirs as long as it is the same, so two dictionaries must not share one only because they have as many words.
    pub fn id(&self) -> u32 { let h = self.secs.iter().flat_map(|(t, d)| t.to_le_bytes().into_iter().chain(d.iter().copied())).fold(0xcbf29ce484222325u64, |h, c| (h ^ c as u64).wrapping_mul(0x100000001b3)); (h ^ h >> 32) as u32 }
    pub fn to_bytes(&self) -> Vec<u8> {
        let mut head = vec![MAGIC, VERSION, self.secs.len() as u32];
        let mut off = (3 + self.secs.len() * 3).div_ceil(16) * 16;
        for (t, d) in &self.secs { head.extend([*t, off as u32, d.len() as u32]); off += d.len().div_ceil(64) * 16; }
        let mut out: Vec<u8> = head.iter().flat_map(|x| x.to_le_bytes()).collect();
        for (_, d) in &self.secs { out.resize(out.len().div_ceil(64) * 64, 0); out.extend_from_slice(d); }
        out.resize(out.len().div_ceil(64) * 64, 0);
        out
    }
    pub fn write(&self, path: &Path) -> io::Result<()> {
        for (t, d) in &self.secs { eprintln!("  {}  {:>9.2} MB", String::from_utf8_lossy(&t.to_le_bytes()), d.len() as f64 / 1e6); }
        let b = self.to_bytes();
        eprintln!("  total {:.2} MB", b.len() as f64 / 1e6);
        File::create(path)?.write_all(&b)
    }
}

/// Monotone u32 sequence: one absolute u32 per 16 entries + u16 deltas (2.25 bytes/entry, 2 loads).
pub struct Mono { base: Sec<u32>, delta: Sec<u16> }
impl Mono {
    pub fn load(c: &Container, b: &[u8; 4], d: &[u8; 4]) -> io::Result<Self> { Ok(Self { base: c.sec(b)?, delta: c.sec(d)? }) }
    #[inline(always)]
    pub fn get(&self, i: usize) -> u32 { self.base[i >> 4] + self.delta[i] as u32 }
    #[inline(always)]
    pub fn range(&self, i: usize) -> std::ops::Range<usize> { self.get(i) as usize..self.get(i + 1) as usize }
    pub fn len(&self) -> usize { self.delta.len() }
    pub fn is_empty(&self) -> bool { self.len() == 0 }
    pub fn encode(v: &[u32]) -> (Vec<u32>, Vec<u16>) {
        let base: Vec<u32> = v.iter().step_by(16).copied().collect();
        let delta = v.iter().enumerate().map(|(i, &x)| u16::try_from(x - base[i / 16]).expect("Mono block overflow")).collect();
        (base, delta)
    }
}

/// Bit set with rank, for "sparse array" lookups.
pub struct Ranked { bits: Sec<u32>, rank: Sec<u32> }
impl Ranked {
    pub fn load(c: &Container, b: &[u8; 4], r: &[u8; 4]) -> io::Result<Self> { Ok(Self { bits: c.sec(b)?, rank: c.sec(r)? }) }
    #[inline(always)]
    pub fn get(&self, i: usize) -> Option<usize> {
        let w = *self.bits.get(i >> 5)?;
        if w >> (i & 31) & 1 == 0 { return None; }
        Some(self.rank[i >> 5] as usize + (w & ((1u32 << (i & 31)) - 1)).count_ones() as usize)
    }
    pub fn encode(n: usize, set: impl Iterator<Item = usize>) -> (Vec<u32>, Vec<u32>) {
        let mut bits = vec![0u32; n.div_ceil(32)];
        for i in set { bits[i >> 5] |= 1 << (i & 31); }
        let mut acc = 0;
        let rank = bits.iter().map(|w| { let r = acc; acc += w.count_ones(); r }).collect();
        (bits, rank)
    }
}
