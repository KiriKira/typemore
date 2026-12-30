//! Typemore input engine: mmap-backed dictionaries, incremental lattice decoding,
//! on-device learning. No allocation-heavy work happens per keystroke.
pub mod bin;
pub mod book;
pub mod pinyin;
pub mod sounds;
pub mod zhuyin;
pub mod user;
pub mod zh;
pub mod zhdict;
pub mod ja;
pub mod japan;
pub mod jadict;
pub mod romaji;
pub mod en;
pub mod session;
pub mod store;
pub mod glide;
