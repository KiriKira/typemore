//! Chinese decoder. A column per typed key holds the partial words (trie states) and the best
//! sentences (hypotheses) ending there; typing one key computes one column, deleting one pops it.
use crate::{en::EnDict, glide::{Drawn, Glider}, japan::{self, Japan, Taste}, pinyin::{NEAR, NEAR_MAX, Edge, Kind, Pinyin, Scheme, SYL}, sounds::Sounds, user::{Fx, FxMap, User, NONE}, zhuyin, zhdict::{search_lm, ZhDict, LM_BOS, LM_NONE, NO_CLASS, Lw, RowAt, MAX_SYL, EXTRA, CLASS_LEAST, CLASS_STEP}};
use std::{cmp::Reverse, collections::BinaryHeap, hash::Hasher, sync::Arc};

const BEAM: usize = 10;
const WORDS_PER_STATE: usize = 32;
const MAX_STATES: usize = 200;
/// Keys that are read together. Before there are more, the front is settled, but for the last `KEEP_OPEN` keys: what comes next hardly ever changes anything further back.
const MAX_INPUT: usize = 96; const KEEP_OPEN: usize = 40;
/// Room for one more stroke.
const STROKE: usize = 32;
/// Keys there can be in all, some 350 characters without a pause. Pointing at the front opens everything behind it again, and then they are all read anew with every key.
const MAX_ALL: usize = 1024;
/// How often a word counts as used at most when it is chosen once, and how much likelier than what stood in front of it that is to make it.
const MOST_USES: f32 = 40.0; const AHEAD: f32 = 1.3;
/// A pair seen in training may beat its unigram estimate by this much before we stop looking.
const MARGIN: f32 = 5.0;
/// Partial words whose optimistic score trails the best one by more than this are dropped at birth.
const STATE_CUT: f32 = 13.0;
const STATE_CUT_T9: f32 = 9.5;
const C_ABBR_START: f32 = 4.5;
/// A key that nothing can be made of is passed over.
const C_SKIP: f32 = 12.0;
/// A reading of double pinyin as forced as this one makes us look for missing keys.
const LOST: f32 = 8.0;
const MAX_GROUP: usize = 420;
const MAX_CANDS: usize = 1600;
/// How many other readings of the whole input are offered behind the best one, and how much less likely they may be.
const RIVALS: usize = 4; const RIVAL_REACH: f32 = 5.0;
/// A text that can be cut into words in several likely ways is likelier than the best of them says: the costs of all are added up as if they were this many times smaller. See `Zh::soften`.
const HEAT: f32 = 3.0;
/// How much of what a pair of words gains is also believed of two with another word in between, and how much of that at most.
const SKIP: f32 = 0.2; const SKIP_MOST: f32 = 8.0;
/// What every syllable not typed yet costs a word the user has used before, and how many of them are looked at.
const C_OWN_MORE: f32 = 0.5; const OWN_LOOK: usize = 256;
/// Syllables to choose from for one character.
const NEXT: usize = 24;
const USER_BIT: u32 = 1 << 31;
/// Set in the ids of English words within a sentence, which come from the English dictionary.
const LATIN: u32 = 1 << 28;
/// What it costs to go over to English for a word, less a little for every letter that makes a coincidence less likely; more if
/// its letters are good pinyin too, or if it comes after initials, which look like all kinds of things. `data/curated/mixed_eval.tsv`
/// says what these are good for, any other sentences what they spoil.
const C_LATIN: f32 = 2.0; const C_LATIN_LETTER: f32 = 0.5; const C_LATIN_PINYIN: f32 = 4.0; const C_LATIN_INITIALS: f32 = 8.0;
/// How much less for a word that was chosen lately, for every time after the first; see `Taste`.
const C_LATIN_LIKED: f32 = 2.0;
/// Rare and very short words are not looked for, still less if they are nothing but initials.
const LATIN_MOST: f32 = 16.0; const LATIN_MOST_INITIALS: f32 = 14.0; const LATIN_LEAST: usize = 3;
/// Words that come from `Japan`: the entry, and in the last two bits which way of writing it.
const ABROAD: u32 = USER_BIT | 1 << 30;
#[inline] fn abroad(w: u32) -> Option<(u32, usize)> { (w != NONE && w & ABROAD == ABROAD).then_some(((w & !ABROAD) >> 2, (w & 3) as usize)) }
/// What a name typed in romaji costs, by how well known it is; more when there is a common Chinese word for the same letters.
const C_NAME: [f32; 3] = [6.3, 8.8, 11.5]; const C_NAME_SECOND: f32 = 5.0;
/// So many candidates are looked at for something to write the Japanese way.
const LOOK: usize = 48;
/// Cache-model weights: static / user word / user pair.
const W_S: f32 = 0.72; const W_U: f32 = 0.10; const W_B: f32 = 0.18;
/// How much of the probability goes to finishing a longer word that the last commit was the beginning of (行李, then 箱);
/// after a single character more, because a pause there is mostly one inside a word.
const W_F: f32 = 0.30; const W_F1: f32 = 1.0;
/// Static cost given to phrases only the user knows.
const C_USER_ONLY: f32 = 17.0;

#[derive(Clone, Copy, Debug)]
struct State { node: u32, user: (u32, u32), parent: u32, start: u16, end: u16, syl: u16, depth: u8, cost: f32, /** What the likeliest word from here on costs. */ best: f32 }
impl State { /// How much had to be made up for this reading. Names in romaji have no syllables: something else may still have been meant.
    fn strain(&self) -> f32 { if self.depth == 0 { 3.4 } else { self.cost } } }
#[derive(Clone, Copy, Debug)]
struct Hyp { word: u32, uidx: u32, lm: u32, state: u32, prev: u32, score: f32, /** What follows `lm`, filled in once the hypothesis is kept. */ row: RowAt, /** What follows `lm` and the word before. */ tri: RowAt, /** Class of `lm` as the first of a pair, see `ZhDict::first_class`. */ g: u32 }
/// Compact per-column hypothesis view for the inner Viterbi bigram/trigram loop, sorted by `score`.
#[derive(Clone, Copy)]
struct LmHyp { score: f32, tri_bo: f32, r0: u32, r1: u32, t0: u32, t1: u32, h: u32 }
/// Where in those lists the hypotheses of one start column are.
#[derive(Clone, Copy, Default)]
struct Span { cls: (u32, u32), lm: (u32, u32), built: bool }
/// The best few hypotheses with different words, sorted.
struct Top { v: [Hyp; 16], n: usize, beam: usize }
impl Top {
    fn new(beam: usize) -> Self { Self { v: [Hyp { word: NONE, uidx: NONE, lm: LM_NONE, state: NONE, prev: NONE, score: f32::MAX, row: RowAt::default(), tri: RowAt::default(), g: NO_CLASS }; 16], n: 0, beam: beam.min(16) } }
    /// Nothing that scores this or more gets in.
    #[inline(always)] fn bar(&self) -> f32 { if self.n == self.beam { self.v[self.n - 1].score } else { f32::MAX } }
    #[inline]
    fn offer(&mut self, h: Hyp) {
        if h.score >= self.bar() { return; } let (v, mut n) = (&mut self.v, self.n);
        if let Some(p) = v[..n].iter().position(|t| t.word == h.word) { if v[p].score <= h.score { return; } v.copy_within(p + 1..n, p); n -= 1; }
        let at = v[..n].partition_point(|t| t.score <= h.score); if n < self.beam { n += 1; }
        v.copy_within(at..n - 1, at + 1); v[at] = h; self.n = n;
    }
}
#[derive(Clone, Copy, Default)]
struct Col { s0: u32, s1: u32, h0: u32, h1: u32, base: f32, arg: u32, l0: u32, l1: u32 }

#[derive(Clone, Copy, Debug, PartialEq)]
enum Ref { Sentence(u32), Rival(u32), Word { word: u32, state: u32 }, Predict(u32), Text(u32), Alt(u32), Ja(u32) }
#[derive(Clone, Copy, Debug)]
pub struct Cand { r: Ref, pub consumed: u16, pub cost: f32, /** Of the text; 0 when nobody has asked yet. */ hash: u64 }
impl Cand { fn new(r: Ref, consumed: u16, cost: f32) -> Self { Self { r, consumed, cost, hash: 0 } } }
/// The words that end at one column, as they came out for the states `of`.
#[derive(Default)]
struct Kept { of: (u32, u32), v: Vec<Cand> }

/// A piece of the composition that is settled.
#[derive(Clone, Debug)]
struct Fixed { text: String, input: Vec<u8>, slid: Vec<u16>, segs: Vec<Seg>, /** Uses the word lacked to come first when it was chosen, see [`Zh::lacks`]. */ lacks: f32, /** To make room, and not by the user. */ auto: bool }
#[derive(Clone, Debug)]
struct Seg { text: String, key: Vec<u16>, sid: u32, lm: u32, ja: bool }

/// A candidate written the Japanese way, and the Chinese one it stands for.
struct Ja { text: String, of: Option<Ref>, picks: Vec<Pick> }
/// What was looked up, what was offered for it, and where counting starts for it.
#[derive(Clone)]
struct Pick { key: String, form: String, from: i8 }

pub struct Commit { pub text: String }

/// One way to read all of the input, as far as strokes left it open: what it is then, where its syllables from strokes end, and what the shapes of the strokes and the whole cost.
#[derive(Clone, Default)]
struct Reading { input: Vec<u8>, slid: Vec<u16>, strokes: Vec<Stroke>, shape: f32, cost: f32 }
/// Which keys of the input came of a stroke, and the stroke.
#[derive(Clone)]
struct Stroke { from: u16, to: u16, path: Arc<Drawn> }
/// The likely ones, the one on screen first. Up to `typed` keys they are all the same.
#[derive(Clone, Default)]
struct Run { typed: usize, v: Vec<Reading> }
/// How many guesses there are for one stroke, how many readings of everything wait for the next one, and how much worse than the best they may be. A guess for that stroke is tried with one of them only if the two do not
/// look worse than the best pair by `PAIR`.
const GUESSES: usize = 14; const OPEN: usize = 6; const OPEN_REACH: f32 = 7.0; const PAIR: f32 = 6.0;

/// The keys next to the one that was hit, as many as are kept.
fn nearest(near: &[(u8, f32)]) -> [(u8, f32); NEAR] { let mut v = [(0u8, 0f32); NEAR]; for (o, n) in v.iter_mut().zip(near.iter().filter(|n| n.1 < NEAR_MAX)) { *o = *n; } v }
/// A place in the middle of the input that is typed at: the keys `from..at` are what is being written there. `fresh`: they were only pointed at so far, and the next key begins them anew.
#[derive(Clone, Copy, Debug)]
struct Edit { from: usize, at: usize, fresh: bool }
/// What is shown of the composition to point at: characters that were chosen, then the syllables of the input with the keys they cover.
pub struct Piece { pub text: String, /** Which of the chosen words it belongs to. */ pub fixed: Option<usize>, from: usize, to: usize }

/// What may complete the text in front of the cursor to a longer word.
#[derive(Default)]
struct Follow {
    /// The text this was made for, split where the user committed.
    said: Vec<Vec<u16>>,
    /// (last node, word, probability), sorted by node; `nodes` also has the ones on the way.
    words: Vec<(u32, u32, f32)>, nodes: FxMap<u32, ()>, of: FxMap<u32, f32>,
}
/// Other readings of all the input, best first, and what is needed to find them. Kept between keys so that nothing is allocated.
#[derive(Default)]
struct Rivals {
    /// Hypotheses of every reading one after the other, first word first; `ends[i]` is where reading `i` stops.
    path: Vec<u32>, ends: Vec<u32>, cost: Vec<f32>,
    /// Sentence endings under consideration, linked from the front of the text to its end: (hypothesis, the one after it).
    node: Vec<(u32, u32)>, heap: BinaryHeap<Reverse<(i32, i32, u32)>>, seen: Vec<u64>,
    /// For every hypothesis looked at, where in `ways` its predecessors are: (score of the text up to and with it, what it adds, predecessor).
    known: Vec<(u32, u32, u32)>, ways: Vec<(f32, f32, u32)>,
    /// Nothing that costs this or more was looked at.
    limit: f32,
    /// For `Zh::soften`: the text, for every place in it how many keys there are up to there (0: unknown, within a word) and whether a word may end there, and the words that do.
    text: Vec<u16>, at: Vec<(u16, bool)>, cuts: Vec<Cut>,
}
/// A hypothesis that is part of a text: how many characters there are up to its end and in front of it, and the cost of everything up to it.
#[derive(Clone, Copy)]
struct Cut { pos: u16, from: u16, h: u32, sum: f32 }
/// Costs added up as if they were `HEAT` times smaller, so that what costs a little more still counts.
#[derive(Clone, Copy)]
struct Soft { least: f32, sum: f32 }
impl Soft {
    const NONE: Self = Self { least: f32::MAX, sum: 0.0 };
    #[inline] fn add(&mut self, c: f32) { if self.least == f32::MAX { *self = Self { least: c, sum: 1.0 }; } else if c < self.least { *self = Self { least: c, sum: self.sum * ((c - self.least) / HEAT).exp() + 1.0 }; } else { self.sum += ((self.least - c) / HEAT).exp(); } }
    #[inline] fn cost(self) -> f32 { if self.sum <= 1.0 { self.least } else { self.least - HEAT * self.sum.ln() } }
}
impl Rivals {
    fn clear(&mut self) { self.path.clear(); self.ends.clear(); self.cost.clear(); self.node.clear(); self.heap.clear(); self.seen.clear(); self.known.clear(); self.ways.clear(); }
    fn get(&self, i: u32) -> &[u32] { let i = i as usize; &self.path[if i == 0 { 0 } else { self.ends[i - 1] as usize }..self.ends[i] as usize] }
}
/// A word in Latin letters, as opposed to a time, a face or an abbreviation for something else.
fn english(t: &str) -> bool { t.starts_with(|c: char| c.is_ascii_alphabetic()) && t.chars().all(|c| c.is_ascii_alphabetic() || c == '\'' || c == '-') }
/// Longest text that is looked at, in characters.
const SAID: usize = 8;

pub struct Zh {
    d: Arc<ZhDict>, pub user: User, py: Pinyin,
    input: Vec<u8>, near: Vec<[(u8, f32); NEAR]>, fixed: Vec<Fixed>,
    /// How many keys there were when they stopped making sense.
    lost_at: usize,
    /// The last key that was passed over.
    over: usize,
    /// What stood there before the stroke that is being drawn, and what else the input may have meant with it.
    drawn: Option<Reading>, glide_open: bool, alts: Vec<(Reading, String)>,
    /// How everything up to and with each finished stroke may be read, the last one on top; `now` is for the one being drawn. Later strokes tell which it was.
    runs: Vec<Run>, now: Run, before: Run, strokes: Vec<Stroke>,
    /// Strokes and the letters that the user took them to be, by choosing a candidate.
    pub sure: Vec<(Vec<u8>, Arc<Drawn>)>,
    pub sounds: Sounds,
    /** Where in the input every syllable that came of a stroke ends, its separator included. They are deleted whole. */ slid: Vec<u16>, glider: Glider,
    /// The syllables at the beginning that the user has picked by hand, each with the number of keys up to its end, and whether the input made no sense before that.
    told: Vec<(u16, u16)>, was_lost: bool,
    /// What there was to choose from, by how many were picked before. Taking a pick back brings back the same list; new keys make new ones.
    offers: Vec<(usize, Vec<(u16, u16)>)>,
    edit: Option<Edit>,
    st: Vec<State>, hy: Vec<Hyp>, cols: Vec<Col>, tail: Col,
    /// English words within sentences. `lat`: per column, where words began that may still go on, and how far down the trie they are.
    english: Option<Arc<EnDict>>, lat: Vec<(u16, u32)>,
    edges: Vec<Edge>, scratch: Vec<State>, order: Vec<u64>, cls_hy: Vec<(f32, u32, u32)>, lm_hy: Vec<LmHyp>, spans: Vec<Span>, group: Vec<Cand>,
    cands: Vec<Cand>, extra: Vec<String>, seen: FxMap<u64, ()>, rivals: Rivals, /** The sentence that goes first, if it is not the one with the best score. */ lead: Option<u32>,
    /// Words for the beginning of the input stay what they are while more is typed. By column, first for input that does not read cleanly, then for input that does.
    kept: [Vec<Kept>; 2],
    /// Words that have no Japanese way of writing, and whether they were all of the input.
    plain: FxMap<(u64, bool), ()>,
    /// Of the characters seen before the cursor: finding them takes a walk through the dictionary.
    readings: FxMap<u16, Vec<u16>>,
    ctx: (u32, u32), /** The language model's number of the word in front of `ctx`. */ led: u32, last_seg: Option<Seg>, manual: bool, said: Vec<Vec<u16>>, follow: Follow,
    pub emoji: bool, pub learn: bool, pub predict: bool,
    /// Names as they are written in Japan. `japanese`: 0 never, 1 in front when typed on their own, 2 in sentences too.
    pub japan: Option<Arc<Japan>>, pub japanese: u8, pub taste: Taste, ja: Vec<Ja>,
}

impl Zh {
    pub fn new(d: Arc<ZhDict>, user: User) -> Self {
        let mut z = Self { d, user, py: Pinyin::default(), input: vec![], near: vec![], lost_at: 0, over: 0, drawn: None, glide_open: false, alts: vec![], runs: vec![], now: Run::default(), before: Run::default(), strokes: vec![], sure: vec![], sounds: Sounds::default(), slid: vec![], glider: Glider::default(), told: vec![], was_lost: false, offers: vec![], fixed: vec![], edit: None, st: vec![], hy: vec![], cols: vec![], tail: Col::default(), english: None, lat: vec![], edges: vec![], scratch: vec![], order: vec![], cls_hy: vec![], lm_hy: vec![], spans: vec![], group: vec![], cands: vec![], extra: vec![], seen: Default::default(), rivals: Rivals::default(), lead: None, kept: Default::default(), plain: Default::default(), readings: Default::default(), ctx: (LM_BOS, NONE), led: LM_NONE, last_seg: None, manual: false, said: vec![], follow: Follow::default(), emoji: true, learn: true, predict: true, japan: None, japanese: 1, taste: Taste::default(), ja: vec![] };
        z.reset_lattice(); z
    }
    pub fn configure(&mut self, scheme: Scheme, fuzzy: u32, typos: bool) { self.py = Pinyin::new(scheme, fuzzy); self.py.correct_typos = typos; self.clear(); }
    pub fn scheme(&self) -> Scheme { self.py.scheme() }
    /// A syllable the way it is typed.
    pub fn spelled(&self, id: u16) -> &'static str { if self.scheme() == Scheme::Zhuyin { &zhuyin::NAMES[id as usize] } else { SYL[id as usize] } }
    /// Where English words within a sentence come from, if they are wanted. Between compositions only.
    pub fn set_english(&mut self, d: Option<&Arc<EnDict>>) { if self.is_composing() || match (d, &self.english) { (Some(a), Some(b)) => Arc::ptr_eq(a, b), (None, None) => true, _ => false } { return; } self.english = d.cloned(); }
    pub fn dict(&self) -> &Arc<ZhDict> { &self.d }
    /// Exchange the imported words. What was learned finds its words again by their text.
    pub fn set_book(&mut self, make: impl FnOnce(&ZhDict) -> Option<ZhDict>) {
        self.clear(); self.forget_context(); self.follow = Follow::default(); let d = Arc::get_mut(&mut self.d).expect("dictionary in use elsewhere"); d.set_book(None); let b = make(d); d.set_book(b);
        let d = self.d.clone(); self.user.relink(|k, t| d.find(k, t).unwrap_or(NONE));
    }

    // ---------------------------------------------------------------- lattice

    fn reset_lattice(&mut self) {
        self.py.lost = false; self.over = 0;
        self.lead = None; self.st.clear(); self.hy.clear(); self.cols.clear(); self.lat.clear(); self.plain.clear(); self.unkeep(0);
        let (lm, u) = self.fixed.last().and_then(|f| f.segs.last()).map_or(self.ctx, |s| (s.lm, self.user_idx(s)));
        let led = self.fixed.iter().flat_map(|f| &f.segs).fold((self.led, self.ctx.0), |v, s| (v.1, s.lm)).0;
        let h = Hyp { word: NONE, uidx: u, lm, state: NONE, prev: NONE, score: 0.0, row: self.d.row_at(lm), tri: self.d.after(self.d.pair(self.d.row_at(led), lm)), g: self.d.first_class(lm) }; self.hy.push(h);
        self.cols.push(Col { s0: 0, s1: 0, h0: 0, h1: 1, base: h.row.bo + h.tri.bo, arg: 0, ..Col::default() });
        self.tail = Col { h0: 1, h1: 1, ..Col::default() };
        self.look_back();
    }
    /// Bring `follow` in line with what stands before the text being typed.
    fn look_back(&mut self) {
        let mut said = self.said.clone(); for s in self.fixed.iter().flat_map(|f| &f.segs) { if s.key.is_empty() { said.clear(); } else { said.push(s.text.encode_utf16().collect()); } }
        let mut n = 0; let keep = said.iter().rev().take_while(|s| { n += s.len(); n <= SAID }).count(); said.drain(..said.len() - keep);
        if said == self.follow.said { return; }
        let d = self.d.clone(); let mut f = Follow { said, ..Follow::default() }; let mut text: Vec<u16> = vec![];
        for s in f.said.iter().rev() {
            text.splice(0..0, s.iter().copied()); for &c in s { self.readings.entry(c).or_insert_with(|| d.readings(c)); }
            let has_user = !self.user.is_empty() && {
                let mut rs = vec![self.user.root()];
                for (depth, &c) in text.iter().enumerate() {
                    let mut next = vec![];
                    for r in rs { for &syl in &self.readings[&c] { let u = self.user.step(r, depth, syl, syl + 1); if u.0 < u.1 { next.push(u); } } }
                    rs = next; if rs.is_empty() { break; }
                }
                !rs.is_empty()
            };
            let min_ratio = if has_user { 0.0 } else { 1e-4 / if text.len() > 1 { W_F } else { W_F1 } };
            let (own, longer) = d.longer_for(&text, &text.iter().map(|c| &self.readings[c]).collect::<Vec<_>>(), 7.0, min_ratio); if longer.is_empty() { continue; }
            // Shares of everything that begins like this, the beginning on its own included. Phrases in regular use count for more.
            let used = |w: u32| { let u = self.user.by_sid(w); if u == NONE { 0.0 } else { self.user.p_uni(u) * 0.3 } };
            let v: Vec<f32> = longer.iter().map(|x| (-x.2).exp() + used(x.1)).collect(); let all = v.iter().sum::<f32>() + if own == f32::MAX { 0.0 } else { (-own).exp() };
            for ((key, w, _), p) in longer.iter().zip(v) { let p = p / all * if text.len() > 1 { W_F } else { W_F1 }; if p > 2e-4 { let rest = &d.text(*w)[text.len()..];
                // What is left need not be a word itself: then its first part gets the credit.
                if let Some((r, path)) = (1..=key.len()).rev().find_map(|n| d.locate(&key[..n], &rest[..n])) { *f.of.entry(r).or_default() += p; let last = *path.last().unwrap(); if !f.words.iter().any(|x| x.1 == r) { f.words.push((last, r, 0.0)); } f.nodes.extend(path.into_iter().map(|n| (n, ()))); } } }
        }
        for x in &mut f.words { x.2 = f.of[&x.1]; } f.words.sort_unstable_by_key(|x| x.0); self.follow = f;
    }
    /// Words ending at `node` that finish what was said before, and how likely each is.
    #[inline]
    fn finishing(&self, s: &State) -> &[(u32, u32, f32)] {
        if s.start != 0 || s.node == NONE || self.follow.words.is_empty() { return &[]; }
        let v = &self.follow.words; let a = v.partition_point(|x| x.0 < s.node); let b = a + v[a..].partition_point(|x| x.0 == s.node); &v[a..b]
    }
    fn user_idx(&self, s: &Seg) -> u32 { self.user.find(&s.key, &s.text) }

    fn drop_tail(&mut self) { self.lead = None; let c = *self.cols.last().unwrap(); self.st.truncate(c.s1 as usize); self.hy.truncate(c.h1 as usize); self.lat.truncate(c.l1 as usize); self.unkeep(self.cols.len()); }
    /// Columns from `j` on are gone.
    fn unkeep(&mut self, j: usize) { for k in &mut self.kept { for x in k.iter_mut().skip(j) { x.of = (0, 0); } } }
    fn pop_col(&mut self) { self.cols.pop(); self.drop_tail(); }

    /// Add the next column. `spelled`: syllables are known to end at separators, so nothing in between matters.
    fn grow(&mut self, spelled: bool) {
        let j = self.cols.len(); let mut e = std::mem::take(&mut self.edges); e.clear();
        if !spelled || self.input[j - 1] == b'\'' {
            self.py.edges(&self.input, j, &mut e); self.py.near_edges(&self.input, &self.near, j, &mut e);
            if spelled { let inp = &self.input; e.retain(|e| e.kind == Kind::Exact && (e.start == 0 || inp[e.start as usize - 1] == b'\'')); }
        }
        // The touch knows better than the table how likely the key next to it is.
        if self.py.scheme().is_double() { e.sort_unstable_by(|a, b| (a.start, a.lo).cmp(&(b.start, b.lo)).then(a.cost.total_cmp(&b.cost))); e.dedup_by(|a, b| a.start == b.start && a.lo == b.lo); }
        self.settled(j, &mut e);
        let mut c = self.column(j, &e, BEAM); if !spelled { self.names(j, &mut c); } self.edges = e;
        // A column of a stroke has no English words, but `lat` is cut off where the last column says when others are taken back.
        c.l0 = self.lat.len() as u32; c.l1 = c.l0; self.cols.push(c);
        if !spelled { self.latin(j); if j < self.input.len() { self.initials(j); } if self.py.lost { self.pass_over(j); } }
    }
    /// How many keys the syllables take that were picked by hand.
    fn told_to(&self) -> usize { self.told.last().map_or(0, |t| t.1 as usize) }
    /// Where the next syllable begins if one ends at `j`.
    fn past(&self, j: usize) -> usize { j + self.input[j..].iter().take_while(|c| zhuyin::closes(**c)).count() }
    /// Leaves the first syllables no other reading than the ones that were picked.
    fn settled(&self, j: usize, e: &mut Vec<Edge>) {
        if self.told.is_empty() { return; } let to = self.told_to(); e.retain(|x| x.start as usize >= to); let mut a = 0;
        for &(syl, n) in &self.told { let n = n as usize; if j < n { break; } if self.input[n..j].iter().all(|&c| zhuyin::closes(c)) { e.push(Edge { start: a as u16, lo: syl, hi: syl + 1, cost: 0.0, kind: Kind::Exact }); } a = self.past(n); }
    }
    fn japan(&self) -> Option<Arc<Japan>> { if self.japanese > 0 { self.japan.clone() } else { None } }
    /// Romaji and brand names are words like any other: 我在shibuya吃饭.
    fn names(&mut self, j: usize, c: &mut Col) {
        let latin = self.py.scheme().is_latin(); let double = self.py.scheme().is_double(); let min = if double { 5 } else { 3 };
        let Some(jp) = self.japan().filter(|_| latin && j >= min) else { return };
        let mut key_buf = [0u8; 48];
        // Names of bands can be longer than anything else that is typed in one go: they only count on their own.
        let long = (21..=64).contains(&j).then(|| japan::canon(&String::from_utf8_lossy(&self.input[..j]))).filter(|k| jp.latin(k).next().is_some());
        for i in long.iter().map(|_| 0).chain(j.saturating_sub(20)..=j - min) {
            let p = self.cols[i]; if p.h0 >= p.h1 || i < self.told_to() || self.input[i..j].contains(&b'\'') { continue; }
            let key = match &long { Some(k) if i == 0 => k.as_bytes(), _ => japan::canon_stack(&self.input[i..j], &mut key_buf) };
            let mut hits = jp.latin_bytes(key).filter(|x| x.1 || i == 0).take(4).peekable();
            if hits.peek().is_none() { continue; }
            let key_str = std::str::from_utf8(key).unwrap();
            let typed = std::str::from_utf8(&self.input[i..j]).unwrap(); let mut best = f32::MAX;
            // Few write tiba for chiba, and it is 提拔 as well.
            let odd = ["ti", "tu", "si", "zi"].iter().any(|x| typed.contains(x));
            for (k, (e, leads)) in hits.enumerate() {
                let form = self.form(&jp, e, key_str); let liked = self.taste.get(key_str).map_or(0, |t| t.1) as f32;
                let cost = C_NAME[jp.rank(e).min(2) as usize] + if leads { 0.0 } else { C_NAME_SECOND } + match j - i { 0..=3 => 2.0, 4 => 1.0, _ => 0.0 } + if double { 3.0 } else { 0.0 } + if odd { 4.0 } else { 0.0 } + if i > 0 { 4.0 } else { 0.0 } - liked * 1.5 + k as f32 * 0.4;
                let state = self.st.len() as u32; self.st.push(State { node: NONE, user: (e, e), parent: NONE, start: i as u16, end: j as u16, syl: 0, depth: 0, cost, best: 6.0 });
                if cost < best { best = cost; self.hy.push(Hyp { word: ABROAD | e << 2 | form as u32, uidx: NONE, lm: LM_NONE, state, prev: p.arg, score: p.base + cost, row: RowAt::default(), tri: RowAt::default(), g: NO_CLASS }); if p.base + cost < c.base { c.base = p.base + cost; c.arg = self.hy.len() as u32 - 1; } }
            }
        }
        c.s1 = self.st.len() as u32; c.h1 = self.hy.len() as u32;
    }
    /// Which way of writing `e` is meant: the one chosen before, or the one that is read like this: ドン・キホーテ for donkihote, but 可愛い|かわいい stays in that order.
    fn form(&self, jp: &Japan, e: u32, key: &str) -> usize {
        let forms: Vec<String> = jp.forms(e).take(4).collect(); if forms.len() < 2 { return 0; }
        self.taste.get(key).and_then(|(f, _)| forms.iter().position(|x| x == f)).or_else(|| forms.iter().position(|x| japan::romaji(x) == key).filter(|&i| !forms[0].contains(|c| ('㐀'..='鿿').contains(&c)) || !forms[i].chars().all(|c| ('ぁ'..='ゖ').contains(&c) || c == 'ー'))).unwrap_or(0)
    }
    /// The last column gains the English words that end with the last key.
    fn latin(&mut self, j: usize) {
        if self.py.scheme() != Scheme::Full { return; } let Some(d) = self.english.clone() else { return };
        let (p, c) = (self.cols[j - 1], self.input[j - 1]); let l0 = self.lat.len(); self.cols[j].l0 = l0 as u32; self.cols[j].l1 = l0 as u32; if !c.is_ascii_lowercase() { return; }
        for k in p.l0..p.l1 { let (i, n) = self.lat[k as usize]; if let Some(n) = d.follow(n, c, LATIN_MOST) { self.lat.push((i, n)); } }
        if p.h0 < p.h1 && j > self.told_to() { if let Some(n) = d.follow(0, c, LATIN_MOST) { self.lat.push((j as u16 - 1, n)); } }
        self.cols[j].l1 = self.lat.len() as u32;
        for k in l0..self.lat.len() {
            let (i, n) = self.lat[k]; if j - (i as usize) < LATIN_LEAST { continue; } let Some((w, cost)) = d.word_at(n) else { continue };
            let t = &self.input[i as usize..j]; if cost > if t.iter().any(|c| b"aeiou".contains(c)) { LATIN_MOST } else { LATIN_MOST_INITIALS } { continue; }
            let from = self.cols[i as usize]; let before = self.hy[from.arg as usize]; let initials = before.word != NONE && self.st[before.state as usize].depth > 0 && self.st[before.state as usize].cost >= 3.4;
            // A word chosen before is likelier, but never at the expense of pinyin: whoever once wanted men still types 我们.
            let score = from.base + cost + C_LATIN - C_LATIN_LETTER * (t.len().min(8) - LATIN_LEAST) as f32 + if Pinyin::spells(t) { C_LATIN_PINYIN } else { -C_LATIN_LIKED * self.liked_english(t).map_or(0, |x| (x.1 - 1).max(0)) as f32 } + if initials { C_LATIN_INITIALS } else { 0.0 };
            let h = Hyp { word: w | LATIN, uidx: NONE, lm: LM_NONE, state: self.st.len() as u32, prev: from.arg, score, row: RowAt::default(), tri: RowAt::default(), g: NO_CLASS };
            let mut c = self.cols[j]; let mut at = self.hy.len() as u32;
            if (c.h1 - c.h0) as usize >= BEAM { let worst = (c.h0..c.h1).max_by(|&a, &b| self.hy[a as usize].score.total_cmp(&self.hy[b as usize].score)).unwrap(); if self.hy[worst as usize].score <= score { continue; } at = worst; self.hy[at as usize] = h; if at == c.arg { c.base = f32::MAX; } } else { self.hy.push(h); c.h1 += 1; }
            self.st.push(State { node: NONE, user: (NONE, NONE), parent: NONE, start: i, end: j as u16, syl: 0, depth: 0, cost: 0.0, best: 6.0 }); c.s1 += 1;
            if c.base == f32::MAX { for h in c.h0..c.h1 { let x = self.hy[h as usize]; let v = x.score + x.row.bo + x.tri.bo; if v < c.base { c.base = v; c.arg = h; } } } else if score < c.base { c.base = score; c.arg = at; }
            self.cols[j] = c;
        }
    }
    /// All of the input as one English word is not a sentence, and offered elsewhere.
    fn only_latin(&self, h: u32) -> bool { let h = &self.hy[h as usize]; h.word != NONE && h.word & (LATIN | USER_BIT) == LATIN && self.st[h.state as usize].start == 0 }
    /// The last column gains "bare initial" readings when something follows it.
    fn initials(&mut self, j: usize) {
        let mut e = std::mem::take(&mut self.edges); self.py.abbr_edges(&self.input, j, &mut e); let to = self.told_to(); e.retain(|x| x.start as usize >= to);
        // Reading a key as an initial beats passing it over.
        if self.over == j && !e.is_empty() { let c = Col { l0: self.cols[j].l0, l1: self.cols[j].l1, ..self.column(j, &e, BEAM / 2) }; if c.h0 < c.h1 { self.cols[j] = c; self.over = 0; } }
        else if !e.is_empty() { let old = self.cols[j]; let c = self.column(j, &e, BEAM / 2); self.cols[j] = Col { s0: old.s0, h0: old.h0, s1: c.s1, h1: c.h1, base: old.base.min(c.base), arg: if old.base <= c.base { old.arg } else { c.arg }, l0: old.l0, l1: old.l1 }; }
        self.edges = e;
    }
    /// Nothing ends at `j`: go on from the key before as if this one had not been typed.
    fn pass_over(&mut self, j: usize) {
        let old = self.cols[j]; if !(old.h0..old.h1).all(|h| self.only_latin(h)) || j < self.told_to() { return; } self.over = j; let p = self.cols[j - 1]; let (s0, h0) = (self.st.len() as u32, self.hy.len() as u32);
        for k in p.s0..p.s1.min(p.s0 + 64) { let s = self.st[k as usize]; self.st.push(State { end: j as u16, cost: s.cost + C_SKIP, ..s }); }
        for k in p.h0..p.h1 { let h = self.hy[k as usize]; self.hy.push(Hyp { score: h.score + C_SKIP, ..h }); }
        let new = Col { s0, h0, base: p.base + C_SKIP, arg: h0 + (p.arg - p.h0), ..old }; self.cols[j] = Col { s0: old.s0, s1: self.st.len() as u32, h0: old.h0, h1: self.hy.len() as u32, ..if old.h0 < old.h1 && old.base < new.base { old } else { new } };
    }
    fn sync(&mut self) {
        while self.cols.len() <= self.input.len() { self.grow(false); }
        let mut e = std::mem::take(&mut self.edges);
        self.py.tail_edges(&self.input, &mut e); let to = self.told_to(); e.retain(|x| x.start as usize >= to);
        self.tail = if e.is_empty() { let c = self.cols[self.input.len()]; Col { s0: c.s1, s1: c.s1, h0: c.h1, h1: c.h1, base: f32::MAX, ..Col::default() } } else { self.column(self.input.len(), &e, BEAM) };
        self.edges = e;
    }

    fn column(&mut self, j: usize, edges: &[Edge], beam: usize) -> Col {
        let d = self.d.clone(); let (s0, h0) = (self.st.len() as u32, self.hy.len() as u32);
        let mut new = std::mem::take(&mut self.scratch); new.clear(); let mut cut = f32::MAX;
        let root = State { node: 0, user: self.user.root(), parent: NONE, start: 0, end: 0, syl: 0, depth: 0, cost: 0.0, best: 0.0 };
        for e in edges {
            let i = e.start as usize; let c = self.cols[i];
            // Initials stand for whole words far more often than for a string of short ones.
            let cost = if i > 0 && e.kind == Kind::Abbr { C_ABBR_START } else { 0.0 };
            if c.h0 < c.h1 {
                self.extend(&d, &State { start: i as u16, cost, ..root }, NONE, e, j, &mut new, &mut cut);
                for node in d.roots() { self.extend(&d, &State { node, user: (0, 0), start: i as u16, cost, ..root }, NONE, e, j, &mut new, &mut cut); }
            }
            for k in c.s0..c.s1 { let s = self.st[k as usize]; if s.depth > 0 && (s.depth as usize) < MAX_SYL { self.extend(&d, &s, k, e, j, &mut new, &mut cut); } }
        }
        // Best first, so that the beam fills up with good sentences and the rest is cut off early.
        let key = |s: &State| self.cols[s.start as usize].base + s.cost + if s.start == 0 && s.node != NONE && self.follow.nodes.contains_key(&s.node) { s.best.min(4.0) } else { s.best };
        let max = if self.py.scheme() == Scheme::T9 { MAX_STATES / 2 } else { MAX_STATES };
        // Sorting numbers beats sorting states: the key in front, ordered as an integer, and the place behind.
        let mut order = std::mem::take(&mut self.order); order.clear(); order.extend(new.iter().enumerate().map(|(i, s)| { let k = key(s).to_bits() as i32; ((k ^ ((k >> 31) as u32 >> 1) as i32 ^ i32::MIN) as u32 as u64) << 32 | i as u64 }));
        if order.len() > max { order.select_nth_unstable(max); order.truncate(max); }
        order.sort_unstable(); self.st.extend(order.iter().map(|&x| new[x as u32 as usize])); self.scratch = new; self.order = order;
        let s1 = self.st.len() as u32;

        // Viterbi over last words. Pre-sort each referenced start column once so the inner loops can break early and skip duplicate classes / empty LM rows.
        let mut cls_hy = std::mem::take(&mut self.cls_hy); cls_hy.clear();
        let mut lm_hy = std::mem::take(&mut self.lm_hy); lm_hy.clear();
        // Where the views of a start column are; there can be more columns than `MAX_INPUT` once the front is open again.
        let mut spans = std::mem::take(&mut self.spans); spans.clear(); spans.resize(self.cols.len(), Span::default());
        let (tri, n_cls) = (d.tri_slice(), d.class_count() as u32);
        for si in s0..s1 {
            let i = self.st[si as usize].start as usize;
            if spans[i].built { continue; }
            spans[i].built = true;
            let c = self.cols[i];
            if n_cls > 0 {
                let a = cls_hy.len();
                for h in c.h0..c.h1 {
                    let hy = &self.hy[h as usize];
                    let g = if hy.g == NO_CLASS { n_cls } else { hy.g };
                    cls_hy.push((hy.score + hy.row.bo + hy.tri.bo, g, h));
                }
                cls_hy[a..].sort_unstable_by(|x, y| x.0.total_cmp(&y.0).then(x.2.cmp(&y.2)));
                let mut k = a;
                for idx in a..cls_hy.len() {
                    let entry = cls_hy[idx];
                    if !cls_hy[a..k].iter().any(|x| x.1 == entry.1) { cls_hy[k] = entry; k += 1; }
                }
                cls_hy.truncate(k);
                spans[i].cls = (a as u32, k as u32);
            }
            let la = lm_hy.len();
            for h in c.h0..c.h1 {
                let hy = &self.hy[h as usize];
                if hy.row.from < hy.row.to || hy.tri.from < hy.tri.to {
                    lm_hy.push(LmHyp { score: hy.score, tri_bo: hy.tri.bo, r0: hy.row.from, r1: hy.row.to, t0: hy.tri.from, t1: hy.tri.to, h });
                }
            }
            lm_hy[la..].sort_unstable_by(|x, y| x.score.total_cmp(&y.score).then(x.h.cmp(&y.h)));
            spans[i].lm = (la as u32, lm_hy.len() as u32);
        }
        let mut top = Top::new(beam);
        for si in s0..s1 {
            let s = self.st[si as usize]; let c = self.cols[s.start as usize]; let limit = top.bar() + MARGIN;
            if s.node != NONE && s.user.0 >= s.user.1 && c.base + s.cost + s.best > limit && self.finishing(&s).is_empty() { continue; }
            if s.node != NONE {
                let ws = d.node_words(s.node);
                let Span { cls: (ca, cb), lm: (la, lb), .. } = spans[s.start as usize];
                let cls_list = &cls_hy[ca as usize..cb as usize];
                let lm_list = &lm_hy[la as usize..lb as usize];
                for w in ws.clone().take(WORDS_PER_STATE) {
                    let uni = d.cost(w); let u = self.user.by_sid(w); let plain = c.base + uni;
                    if u == NONE && plain + s.cost > limit { break; }
                    let l = d.lw_with(w, uni); let bar = top.bar() - s.cost;
                    let (best, arg) = if u != NONE { self.best_before(&d, &c, l, u, bar) } else {
                        let (mut best, mut arg) = if l.class == NO_CLASS { (c.base + l.alone, c.arg) } else {
                            let floor = d.class_floor(l.class);
                            if c.base + l.alone + floor >= bar { (f32::INFINITY, c.arg) } else {
                                let row = d.class_row(l.class);
                                let mut cut = bar - l.alone; let mut arg = c.arg; let mut hit = false;
                                for &(hb, g, h) in cls_list {
                                    if hb + floor >= cut { break; }
                                    let x = hb + (row[g as usize] as f32 * CLASS_STEP - CLASS_LEAST);
                                    if x < cut { cut = x; arg = h; hit = true; }
                                }
                                if hit { (cut + l.alone, arg) } else { (f32::INFINITY, c.arg) }
                            }
                        };
                        if l.lm != LM_NONE {
                            let mut bar = bar.min(best) - l.share;
                            for e in lm_list {
                                if e.score >= bar { break; }
                                if e.t0 < e.t1 {
                                    if let Some(p) = search_lm(&tri[e.t0 as usize..e.t1 as usize], l.lm) {
                                        if e.score + p < bar { bar = e.score + p; best = bar + l.share; arg = e.h; }
                                        continue;
                                    }
                                }
                                if e.score + e.tri_bo < bar && e.r0 < e.r1 {
                                    if let Some(p) = d.find2(e.r0, e.r1, l.lm) {
                                        let v = e.score + (p + e.tri_bo);
                                        if v < bar { bar = v; best = bar + l.share; arg = e.h; }
                                    }
                                }
                            }
                        }
                        (best, arg)
                    };
                    top.offer(Hyp { word: w, uidx: u, lm: l.lm, state: si, prev: arg, score: best + s.cost, row: RowAt::default(), tri: RowAt::default(), g: NO_CLASS });
                }
            }
            for &(_, w, p) in self.finishing(&s) {
                let u = self.user.by_sid(w); let l = d.lw(w); let v = self.mixed(&d, &self.hy[0], l, u);
                top.offer(Hyp { word: w, uidx: u, lm: l.lm, state: si, prev: 0, score: more(v, p) + s.cost, row: RowAt::default(), tri: RowAt::default(), g: NO_CLASS });
            }
            for o in s.user.0..s.user.1 {
                let u = self.user.at(o); let uw = self.user.word(u);
                if uw.key.len() != s.depth as usize { break; }
                if uw.sid != NONE { if s.node != NONE && { let r = d.node_words(s.node); uw.sid >= r.start && uw.sid < r.end.min(r.start + WORDS_PER_STATE as u32) } { continue; } }
                let l = if uw.sid != NONE { d.lw(uw.sid) } else { Lw::only(C_USER_ONLY) };
                let (best, arg) = self.best_before(&d, &c, l, u, top.bar() - s.cost);
                top.offer(Hyp { word: if uw.sid != NONE { uw.sid } else { u | USER_BIT }, uidx: u, lm: l.lm, state: si, prev: arg, score: best + s.cost, row: RowAt::default(), tri: RowAt::default(), g: NO_CLASS });
            }
        }
        self.cls_hy = cls_hy; self.lm_hy = lm_hy; self.spans = spans;
        for h in &top.v[..top.n] { let tri = d.after(d.pair(self.hy[h.prev as usize].row, h.lm)); self.hy.push(Hyp { row: d.row_at(h.lm), tri, g: d.first_class(h.lm), ..*h }); }
        let (mut base, mut arg) = (f32::MAX, h0);
        for h in h0..self.hy.len() as u32 { let hy = &self.hy[h as usize]; let v = hy.score + hy.row.bo + hy.tri.bo; if v < base { base = v; arg = h; } }
        Col { s0, s1, h0, h1: self.hy.len() as u32, base, arg, ..Col::default() }
    }

    /// The best way to get to a word the user knows, as long as it costs less than `bar`: the cost, and what comes before.
    fn best_before(&self, d: &ZhDict, c: &Col, l: Lw, u: u32, bar: f32) -> (f32, u32) {
        let own = W_U * self.user.p_uni(u); let (mut best, mut arg) = (bar, NONE);
        // No link can make the word likelier than this, and most hypotheses are out of the race before anything is looked up.
        let most = W_S * (-if l.lm == LM_NONE { l.alone } else { l.share.min(l.alone + if l.class == NO_CLASS { 0.0 } else { d.class_floor(l.class).min(0.0) }) }).exp() + own; let least = [-most.ln(), -(most + W_B).ln()];
        for h in c.h0..c.h1 {
            let hy = &self.hy[h as usize]; if hy.score + least[(hy.uidx != NONE) as usize] >= best { continue; }
            let p = W_S * (-self.static_cost(d, hy, l)).exp() + own + W_B * self.user.p_bi(hy.uidx, u); let v = hy.score - p.max(1e-12).ln(); if v < best { best = v; arg = h; }
        }
        if arg == NONE { (f32::MAX, c.arg) } else { (best, arg) }
    }
    #[inline]
    fn mixed(&self, d: &ZhDict, h: &Hyp, l: Lw, u: u32) -> f32 {
        let st = self.static_cost(d, h, l);
        if u == NONE { return st; }
        let p = W_S * (-st).exp() + self.user_share(h, u);
        -p.max(1e-12).ln()
    }
    #[inline] fn static_cost(&self, d: &ZhDict, h: &Hyp, l: Lw) -> f32 {
        if l.lm != LM_NONE {
            if h.tri.from < h.tri.to { if let Some(p) = search_lm(&d.tri_slice()[h.tri.from as usize..h.tri.to as usize], l.lm) { return p + l.share; } }
            if h.row.from < h.row.to { if let Some(p) = d.find2(h.row.from, h.row.to, l.lm) { return h.tri.bo + (p + l.share); } }
        }
        h.tri.bo + (h.row.bo + l.alone + d.classes(h.g, l.class))
    }
    #[inline] fn user_share(&self, h: &Hyp, u: u32) -> f32 { W_U * self.user.p_uni(u) + W_B * self.user.p_bi(h.uidx, u) }

    #[inline]
    fn extend(&self, d: &ZhDict, s: &State, parent: u32, e: &Edge, j: usize, out: &mut Vec<State>, cut: &mut f32) {
        let head = self.cols[s.start as usize].base + s.cost + e.cost;
        // Optimistic score of a node; words the user knows always get through.
        let slack = if self.py.scheme() == Scheme::T9 { STATE_CUT_T9 } else { STATE_CUT };
        let pass = |best: f32, cut: &mut f32| { let k = head + best; if k > *cut + slack { return false; } if k < *cut { *cut = k; } true };
        let guided = s.start == 0 && !self.follow.nodes.is_empty(); let on_way = |node: u32| guided && self.follow.nodes.contains_key(&node);
        // No child is likelier than its parent, so most states can be dismissed as a whole.
        if s.user.0 >= s.user.1 && !guided && head + s.best > *cut + slack { return; }
        let base = State { parent, end: j as u16, depth: s.depth + 1, cost: s.cost + e.cost, best: 6.0, ..*s };
        if e.hi == e.lo + 1 {
            let node = if s.node != NONE { d.step(s.node, e.lo, e.hi).next().unwrap_or(NONE) } else { NONE };
            let user = self.user.step(s.user, s.depth as usize, e.lo, e.hi);
            let best = if node != NONE { d.node_best(node) } else { 6.0 };
            if user.0 < user.1 || (node != NONE && (pass(best, cut) || on_way(node))) { out.push(State { node, user, syl: e.lo, best, ..base }); }
            return;
        }
        if s.node != NONE && !(e.kind == Kind::Abbr && s.cost > 13.0 && self.py.scheme() == Scheme::T9) { for c in d.step(s.node, e.lo, e.hi) { let best = d.node_best(c); if !pass(best, cut) && !on_way(c) { continue; } out.push(State { node: c, user: (0, 0), syl: d.label(c), best, ..base }); } }
        let mut u = self.user.step(s.user, s.depth as usize, e.lo, e.hi);
        while u.0 < u.1 { let k = self.user.key_at(u.0, s.depth as usize).unwrap(); let r = self.user.step(u, s.depth as usize, k, k + 1); out.push(State { node: NONE, user: r, syl: k, ..base }); u.0 = r.1.max(u.0 + 1); }
    }

    // ---------------------------------------------------------------- editing

    pub fn is_composing(&self) -> bool { !self.input.is_empty() || !self.fixed.is_empty() }
    pub fn input(&self) -> &[u8] { &self.input }
    pub fn push(&mut self, c: u8, near: &[(u8, f32)]) -> bool {
        self.sounds.typed();
        if let Some(e) = self.edit { return self.push_at(e, c, near); }
        // A key that is ignored must not disturb the candidates on screen.
        if c == b'\'' && (self.input.is_empty() || self.input.last() == Some(&b'\'')) || self.keys() >= MAX_ALL { return false; }
        if self.input.len() >= MAX_INPUT && !self.make_room() { return false; }
        self.drawn = None; self.alts.clear(); self.offers.clear();
        self.near.resize(self.input.len(), [(0, 0.0); NEAR]);
        self.near.push(nearest(near));
        self.drop_tail();
        self.input.push(c);
        // The column before the new key gains "bare initial" readings now that something follows it.
        let j = self.cols.len() - 1; if j > 0 { self.initials(j); }
        self.refresh(); if !self.runs.is_empty() { self.judge(); } true
    }
    pub fn backspace(&mut self) -> bool {
        let (fixed, input, slid) = (&self.fixed, &self.input, !self.slid.is_empty() || self.drawn.is_some()); self.sounds.deleted(|| if slid { vec![] } else { fixed.iter().flat_map(|f| f.input.iter()).chain(input).copied().collect() });
        if let Some(e) = self.edit { if e.at > 0 { return self.backspace_at(e); } self.edit = None; }
        self.offers.clear();
        self.alts.clear(); let len = self.input.len(); if len == 0 { return self.unfix(); }
        // The key takes away a letter that was typed, a syllable of a finished stroke, or all of one that is still being drawn.
        if let Some(d) = self.drawn.take() { self.put_back(d); self.reset_lattice(); if self.input.is_empty() && !self.fixed.is_empty() { return self.unfix(); } self.refresh(); return true; }
        let mut n = if self.ends_slid() { self.input[..len - 1].iter().rposition(|&c| c == b'\'').map_or(0, |i| i + 1) } else { len - 1 };
        if n < len - 1 { self.slid.retain(|&e| e as usize <= n); if n > 0 && self.input[n - 1] == b'\'' && self.slid.last() != Some(&(n as u16)) { n -= 1; } }
        self.input.truncate(n); self.strokes.retain(|s| s.to as usize <= n);
        if self.told_to() > n { self.told.retain(|t| t.1 as usize <= n); self.reset_lattice(); }
        else if self.py.lost && n < self.lost_at { self.reset_lattice(); } else { for _ in n..len { self.pop_col(); } if self.cols.len() > 1 { self.pop_col(); } }
        if n == 0 && !self.fixed.is_empty() { return self.unfix(); }
        self.refresh(); true
    }
    /// The last thing in the input is a syllable of a stroke.
    fn ends_slid(&self) -> bool { self.slid.last().is_some_and(|&e| e as usize == self.input.len()) }
    /// The front of the input is settled the way it reads best by now, a word at least, so that typing can go on. What was typed for it is kept: it is open again
    /// once the user deletes back to it or points at it, and whoever wants the letters gets them. The columns are made anew with the next key.
    fn make_room(&mut self) -> bool {
        let most = self.input.len().saturating_sub(KEEP_OPEN); let (mut segs, mut end): (Vec<Seg>, usize) = (vec![], 0);
        // Keys that were passed over stay what they are.
        let plain = |segs: &mut Vec<Seg>, keys: &[u8]| { let text = letters(keys); if !text.is_empty() { segs.push(Seg { text, key: vec![], sid: NONE, lm: LM_NONE, ja: false }); } };
        for h in self.best().map_or(vec![], |b| self.chain(b)) {
            let h = self.hy[h as usize]; let s = self.st[h.state as usize]; let (from, to) = (s.start as usize, s.end as usize);
            if from > end { let at = from.min(most.max(end)); plain(&mut segs, &self.input[end..at]); end = at; if at < from { break; } }
            if to > most && end > 0 { break; } segs.push(self.seg(h.word, h.state)); end = to;
        }
        if end == 0 { plain(&mut segs, &self.input[..most]); end = most; } let gone = self.past(end); if gone == 0 || gone >= self.input.len() { return false; }
        // What the last strokes were is still open, as far as it makes no difference to the front.
        let front = self.input[..gone].to_vec(); let near = self.near.get(gone..).map_or(vec![], <[_]>::to_vec); let by = gone as u16;
        for r in &mut self.runs {
            r.v.retain(|x| x.input.len() > gone && x.input.starts_with(&front)); r.typed = if r.typed == usize::MAX { r.typed } else { r.typed.saturating_sub(gone) };
            for x in &mut r.v { x.input.drain(..gone); x.slid.retain(|&e| e > by); for e in &mut x.slid { *e -= by; } x.strokes.retain(|s| s.from >= by); for s in &mut x.strokes { s.from -= by; s.to -= by; } }
        }
        self.runs.retain(|r| !r.v.is_empty());
        self.drawn = None; self.alts.clear(); self.offers.clear(); let (input, slid) = self.use_up(end); self.near = near;
        self.fixed.push(Fixed { text: segs.iter().map(|s| s.text.as_str()).collect(), input, slid, segs, lacks: 0.0, auto: true }); self.reset_lattice(); true
    }
    fn unfix(&mut self) -> bool {
        let Some(f) = self.fixed.pop() else { return false }; self.edit = None; self.runs.clear(); self.strokes.clear(); self.sure.clear();
        let mut i = f.input; let n = i.len() as u16; i.append(&mut self.input); self.input = i; for e in &mut self.slid { *e += n; } self.slid.splice(0..0, f.slid); self.told.clear(); self.reset_lattice(); self.refresh(); true
    }

    // Typing in the middle. What stands around it keeps its bounds, and everything is read again after every key.

    /// The key in front of the place that is typed at.
    pub fn before(&self) -> Option<u8> { match self.edit { Some(e) => e.at.checked_sub(1).map(|i| self.input[i]), None => self.input.last().copied() } }
    /// The keys `a..b` become `by`.
    fn rewrite(&mut self, a: usize, b: usize, by: &[u8], near: &[(u8, f32)]) {
        self.near.resize(self.input.len(), [(0, 0.0); NEAR]); self.near.splice(a..b, by.iter().map(|_| nearest(near))); self.input.splice(a..b, by.iter().copied());
        // What is not the stroke's any more is deleted letter by letter.
        self.slid.retain(|&e| e as usize <= a || e as usize > b + 1); for e in &mut self.slid { if *e as usize > a { *e = *e + by.len() as u16 - (b - a) as u16; } }
        self.told.retain(|t| t.1 as usize <= a); self.offers.clear(); self.alts.clear(); self.runs.clear(); self.strokes.clear(); self.drawn = None;
    }
    /// Keeps what is written at `e` apart from what comes after it, reads everything again and stays there.
    fn go_on(&mut self, mut e: Edit) {
        let empty = e.at == 0 || self.input[e.at - 1] == b'\'';
        match self.input.get(e.at) { Some(b'\'') if empty || e.at + 1 == self.input.len() => self.rewrite(e.at, e.at + 1, &[], &[]), Some(&c) if !empty && c != b'\'' && !zhuyin::is_tone(self.input[e.at - 1]) => self.rewrite(e.at, e.at, b"'", &[]), _ => {} }
        if empty && e.at > 0 && e.at == self.input.len() { e.at -= 1; self.rewrite(e.at, e.at + 1, &[], &[]); }
        self.edit = Some(e).filter(|e| e.at < self.input.len()); self.reset_lattice(); self.refresh();
    }
    fn push_at(&mut self, mut e: Edit, c: u8, near: &[(u8, f32)]) -> bool {
        if self.keys() + 3 > MAX_ALL { return false; }
        if c == b'\'' {
            if self.before().is_none_or(|b| b == b'\'') { return false; }
            if e.at == self.input.len() { self.edit = None; return self.push(c, near); }
            if self.input[e.at] != b'\'' { self.rewrite(e.at, e.at, b"'", &[]); self.reset_lattice(); self.refresh(); }
            self.edit = Some(Edit { from: e.at + 1, at: e.at + 1, fresh: false }); return true;
        }
        if e.fresh && !zhuyin::is_tone(c) { self.rewrite(e.from, e.at, &[], &[]); e.at = e.from; } e.fresh = false;
        if e.from == e.at && e.at > 0 && !zhuyin::closes(self.input[e.at - 1]) { self.rewrite(e.at, e.at, b"'", &[]); e.from += 1; e.at += 1; }
        self.rewrite(e.at, e.at, &[c], near); e.at += 1; self.go_on(e); true
    }
    fn backspace_at(&mut self, e: Edit) -> bool {
        // Of what stands in front a letter goes at once, and not only the mark between them.
        let k = e.at - 1; let k = if k > 0 && self.input[k] == b'\'' { k - 1 } else { k }; self.rewrite(k, e.at, &[], &[]);
        if self.input.iter().all(|&c| c == b'\'') { self.input.clear(); self.edit = None; if !self.fixed.is_empty() { return self.unfix(); } self.refresh(); return true; }
        self.go_on(Edit { from: e.from.min(k), at: k, fresh: false }); true
    }
    /// One stroke at the place that is typed at. The best few guesses are read together with what stands around them.
    fn stroke_at(&mut self, mut e: Edit, path: &[(f32, f32)], keys: &crate::glide::Keys) -> bool {
        if !self.glide_open { self.glide_open = true; if !e.fresh && e.from < e.at { if e.at == self.input.len() || self.input[e.at] != b'\'' { self.rewrite(e.at, e.at, b"'", &[]); } e.at += 1; e.from = e.at; } }
        let d = self.d.clone(); let hits = d.glide(&mut self.glider, path, keys, 4); let mut best: Option<(f32, Vec<u8>)> = None;
        for h in hits {
            let p = h.key.iter().map(|&s| SYL[s as usize]).collect::<Vec<_>>().join("'").into_bytes(); if self.keys() - (e.at - e.from) + p.len() + 3 > MAX_ALL { continue; }
            self.write_at(&mut e, &p); let cost = h.shape + crate::glide::W_LM * self.best_final().map_or(99.0, |b| self.hy[b as usize].score); if best.as_ref().is_none_or(|b| cost < b.0) { best = Some((cost, p)); }
        }
        let Some((_, p)) = best else { self.edit = Some(e); self.reset_lattice(); self.refresh(); return false }; self.write_at(&mut e, &p); self.edit = Some(e); true
    }
    fn write_at(&mut self, e: &mut Edit, p: &[u8]) {
        self.rewrite(e.from, e.at, p, &[]); e.at = e.from + p.len(); e.fresh = false;
        if e.from > 0 && self.input[e.from - 1] != b'\'' { self.rewrite(e.from, e.from, b"'", &[]); e.from += 1; e.at += 1; } if self.input.get(e.at).is_some_and(|&c| c != b'\'') { self.rewrite(e.at, e.at, b"'", &[]); }
        self.reset_lattice(); self.refresh();
    }
    /// The user pointed at number `i` of the [`Zh::line`], or behind it all. A word that was chosen is open again, along with all after it. Returns true if that changed the candidates.
    pub fn point(&mut self, i: usize) -> bool {
        let v = self.line(); let mut open = false; let Some(p) = v.get(i) else { self.edit = None; return false }; let mut to = (p.from, p.to);
        if let Some(f) = p.fixed { while self.fixed.len() > f { self.unfix(); } open = true; match self.line().get(i) { Some(p) => to = (p.from, p.to), None => return true } }
        self.edit = if self.edit.is_some_and(|e| e.fresh && (e.from, e.at) == to) { None } else { Some(Edit { from: to.0, at: to.1, fresh: true }) }; open
    }
    /// How many of the [`Zh::line`] stand in front of the place that is typed at, and whether the last of them was only pointed at so far.
    pub fn place(&self, line: &[Piece]) -> Option<(usize, bool)> { self.edit.map(|e| (line.iter().take_while(|p| p.fixed.is_some() || p.from < e.at).count(), e.fresh)) }

    /// One stroke = the pinyin of a word. Called repeatedly while the finger moves; each call replaces the last.
    pub fn glide(&mut self, path: &[(f32, f32)], keys: &crate::glide::Keys) -> bool {
        if self.py.scheme() != Scheme::Full { return false; } if let Some(e) = self.edit { return self.stroke_at(e, path, keys); } self.offers.clear();
        // The first time around, find out what the strokes before this one left open.
        if !self.glide_open || self.drawn.is_none() { if self.keys() + STROKE > MAX_ALL { return false; } if self.input.len() + STROKE > MAX_INPUT { self.make_room(); } self.drawn = Some(self.reading()); self.before = self.open(); if !self.is_composing() { self.sure.clear(); } }
        self.glide_open = true; let d = self.d.clone(); let hits = d.glide(&mut self.glider, path, keys, GUESSES); self.alts.clear(); self.near.clear();
        let before = std::mem::take(&mut self.before); let mut tried: Vec<(Reading, String)> = vec![]; let mut best = f32::MAX; let mut plain = usize::MAX; let path = self.glider.drawn(path);
        for (i, r) in before.v.iter().enumerate() {
            // Every guess shares the columns before the stroke, and needs only the columns at its own syllable ends.
            self.turn_to(&r.input); plain = plain.min(self.cols.len()); let base = self.input.len();
            while self.cols.len() < base { let spelled = i > 0 && self.cols.len() > before.typed; self.grow(spelled); } if i == 0 { plain = self.cols.len(); }
            for h in &hits {
                let guess = r.cost + h.score(); if guess > best + PAIR { continue; } best = best.min(guess);
                let mut slid = r.slid.clone(); for &s in &h.key { self.input.extend(SYL[s as usize].as_bytes()); self.input.push(b'\''); slid.push(self.input.len() as u16); }
                if self.input.len() <= MAX_INPUT {
                    while self.cols.len() <= self.input.len() { self.grow(self.cols.len() > base); }
                    let c = self.cols[self.input.len()]; let b = (c.h0..c.h1).min_by(|&a, &b| self.hy[a as usize].score.total_cmp(&self.hy[b as usize].score));
                    if let Some(b) = b { let mut t = String::new(); for x in self.chain(b) { self.word_text(self.hy[x as usize].word, &mut t); } let shape = r.shape + h.shape; let mut strokes = r.strokes.clone(); strokes.push(Stroke { from: base as u16, to: self.input.len() as u16, path: path.clone() }); tried.push((Reading { input: self.input.clone(), slid, strokes, shape, cost: shape + crate::glide::W_LM * self.hy[b as usize].score }, t)); }
                    while self.cols.len() > base.max(1) { self.cols.pop(); } self.drop_tail();
                }
                self.input.truncate(base);
            }
        }
        self.before = before; tried.sort_by(|a, b| a.0.cost.total_cmp(&b.0.cost));
        // Nothing fits the stroke, or nothing connects to what was typed before it: leave everything as it was.
        if tried.is_empty() { if let Some(d) = self.drawn.take() { self.put_back(d); } self.reset_lattice(); self.refresh(); return false; }
        // The columns of the others know nothing but whole syllables.
        let first = tried[0].0.clone(); self.turn_to(&first.input); while self.cols.len() > plain.max(1) { self.cols.pop(); } self.drop_tail(); self.slid.clone_from(&first.slid); self.strokes.clone_from(&first.strokes); self.refresh();
        self.now.typed = self.before.typed; self.now.v.clear(); self.now.v.extend(tried.iter().map(|t| &t.0).take_while(|r| r.cost < first.cost + OPEN_REACH).take(OPEN).cloned());
        let mut seen = vec![tried.remove(0).1]; tried.retain(|t| { let new = !seen.contains(&t.1); if new { seen.push(t.1.clone()); } new }); tried.truncate(6);
        for (i, t) in tried.into_iter().enumerate() { self.alts.push(t); let c = Cand::new(Ref::Alt(i as u32), self.input.len() as u16, 0.0); let at = (1 + i * 2).min(self.cands.len()); self.cands.insert(at, c); }
        true
    }
    fn reading(&self) -> Reading { Reading { input: self.input.clone(), slid: self.slid.clone(), strokes: self.strokes.clone(), ..Reading::default() } }
    fn put_back(&mut self, r: Reading) { self.input = r.input; self.slid = r.slid; self.strokes = r.strokes; }
    /// Letters typed after strokes say what those were as well, and the reading that makes most of them all comes to stand there.
    fn judge(&mut self) {
        let end = self.slid.last().map_or(0, |&e| e as usize); let Some(run) = self.runs.last().filter(|r| r.v.len() > 1 && self.told.is_empty()) else { return }; let Some(at) = run.v.iter().position(|r| r.input == self.input[..end]) else { return };
        let run = run.clone(); let tail = self.input[end..].to_vec(); let near = self.near[end..].to_vec(); let whole = |z: &Self, r: &Reading| r.shape + crate::glide::W_LM * z.best_final().map_or(99.0, |b| z.hy[b as usize].score);
        let mut best = (whole(self, &run.v[at]), at); 
        let turn = |z: &mut Self, i: usize| { let r = &run.v[i]; let mut to = r.input.clone(); to.extend(&tail); z.near.clear(); z.near.resize(r.input.len(), [(0, 0.0); NEAR]); z.near.extend(&near); z.turn_to(&to); z.slid.clone_from(&r.slid); z.strokes.clone_from(&r.strokes); };
        for i in (0..run.v.len()).filter(|&i| i != at) { if run.v[i].input.len() + tail.len() > MAX_INPUT { continue; } turn(self, i); self.sync(); let c = whole(self, &run.v[i]); if c < best.0 { best = (c, i); } }
        turn(self, best.1); self.refresh();
    }
    /// What the input may be read as when the next stroke begins, each way ready to be gone on from.
    fn open(&mut self) -> Run {
        let end = self.slid.last().map_or(0, |&e| e as usize); let mut run = Run { typed: self.input.len(), v: vec![self.reading()] };
        // Strokes that were deleted again, or changed by hand, are not open any more.
        while let Some(r) = self.runs.last() { if r.v.iter().any(|r| r.input == self.input[..end]) { break; } self.runs.pop(); }
        if let Some(r) = self.runs.last().filter(|_| self.told.is_empty()) {
            let tail = &self.input[end..]; run = r.clone(); let i = run.v.iter().position(|r| r.input == self.input[..end]).unwrap(); run.v[..=i].rotate_right(1);
            // Letters typed behind it are the same whatever it was, but no whole syllables.
            if !tail.is_empty() { run.typed = usize::MAX; for r in &mut run.v { r.input.extend(tail); } }
        }
        for r in &mut run.v { if r.input.last().is_some_and(|&c| c != b'\'') { r.input.push(b'\''); } } run
    }
    /// The input becomes `to`. Columns for the part that stays the same are kept.
    fn turn_to(&mut self, to: &[u8]) {
        let same = self.input.iter().zip(to).take_while(|(a, b)| a == b).count(); while self.cols.len() > same.max(1) { self.cols.pop(); } self.drop_tail(); self.input.clear(); self.input.extend(to);
    }
    pub fn end_glide(&mut self) { self.glide_open = false; if self.drawn.take().is_some() { self.runs.push(std::mem::take(&mut self.now)); } }
    /// Give back memory that is only needed while strokes are drawn.
    pub fn rest(&mut self) { self.glider = Glider::default(); }
    /// How much higher than wide the keys are, see `glide::HIGH`.
    pub fn set_hand(&mut self, high: f32, manner: crate::glide::Manner, ms: &[f32]) { let g = &mut self.glider; g.high = high; g.manner = manner; g.ms.clear(); g.ms.extend(ms); }
    /// Nine-key: the user picked number `i` of `head_syllables`. Its letters take the place of the digits, and the next syllable is on offer.
    pub fn pick_head(&mut self, i: usize) -> bool {
        let Some(&(t, n)) = self.head_syllables().get(i) else { return false }; let p = self.digits(); let mut with = t.as_bytes().to_vec(); self.edit = None; if self.input.get(p + n) != Some(&b'\'') { with.push(b'\''); }
        self.input.splice(p..p + n, with); self.reset_lattice(); self.refresh(); true
    }
    pub fn clear(&mut self) { self.input.clear(); self.edit = None; self.slid.clear(); self.told.clear(); self.offers.clear(); self.near.clear(); self.drawn = None; self.runs.clear(); self.strokes.clear(); self.alts.clear(); self.fixed.clear(); self.manual = false; self.cands.clear(); self.extra.clear(); self.ja.clear(); self.reset_lattice(); }
    /// The cursor moved or the field changed: what we committed last is no longer the context.
    pub fn forget_context(&mut self) { self.ctx = (LM_BOS, NONE); self.led = LM_NONE; self.last_seg = None; self.said.clear(); if !self.is_composing() { self.clear(); } }
    /// The letters, except where the user has chosen something for them.
    pub fn raw(&self) -> String { let mut s: String = self.fixed.iter().map(|f| if f.auto { letters(&f.input) } else { f.text.clone() }).collect(); s.push_str(&letters(&self.input)); s }
    /// How many keys there are, settled or not.
    fn keys(&self) -> usize { self.fixed.iter().map(|f| f.input.len()).sum::<usize>() + self.input.len() }

    fn refresh(&mut self) {
        if self.input.is_empty() { self.cands.clear(); self.extra.clear(); self.ja.clear(); self.reset_lattice(); return; }
        #[cfg(feature = "prof")] let t = std::time::Instant::now();
        self.sync();
        if !self.py.lost && { let s = self.strain(); s >= 99.0 || s >= LOST && self.py.scheme().is_double() } { self.reset_lattice(); self.py.lost = true; self.lost_at = self.input.len(); self.sync(); }
        #[cfg(feature = "prof")] let u = std::time::Instant::now();
        self.collect();
        #[cfg(feature = "prof")] unsafe { PROF.0 += (u - t).as_nanos() as u64; PROF.1 += u.elapsed().as_nanos() as u64; PROF.2 += self.cands.len() as u64; PROF.3 += self.st.len() as u64; PROF.4 += 1; }
    }

    // ---------------------------------------------------------------- candidates

    /// What `h` adds to the score of a sentence when it comes after `p`.
    fn link(&self, d: &ZhDict, p: u32, h: u32) -> f32 {
        let (p, x) = (&self.hy[p as usize], &self.hy[h as usize]);
        let l = if x.word & (USER_BIT | LATIN) != 0 { Lw::only(C_USER_ONLY) } else { d.lw(x.word) };
        let v = self.mixed(d, p, l, x.uidx); if x.uidx == NONE { v.min(p.row.bo + p.tri.bo + l.alone + d.classes(p.g, l.class)) } else { v }
    }
    /// The columns keep only the best way to reach every word, so sentences that differ early on are not among the hypotheses
    /// at the end. Walk back from there, always along the most promising way: the score of a hypothesis is exactly what the
    /// part not walked yet will cost, so readings come out in order and nothing is looked at that could not be one of them.
    fn find_rivals(&mut self, best: u32, reach: f32, max: usize) {
        const UNIT: f32 = 1024.0;
        let mut v = std::mem::take(&mut self.rivals); v.clear(); let n = self.input.len(); let limit = self.whole(best) + reach; v.limit = limit + 3.0;
        let c = self.cols[n]; for h in (c.h0..c.h1).chain(self.tail.h0..self.tail.h1) { let x = &self.hy[h as usize]; let (all, end) = (self.whole(h), self.whole(h) - x.score); if x.word != NONE && all < limit && !self.only_latin(h) { v.node.push((h, NONE)); v.heap.push(Reverse(((all * UNIT) as i32, (end * UNIT) as i32, v.node.len() as u32 - 1))); } }
        v.seen.push(self.ref_hash(&Ref::Sentence(best))); let (mut budget, mut long) = (160, 0);
        while let Some(Reverse((f, g, at))) = v.heap.pop() {
            budget -= 1; if budget < 0 || long >= max { break; }
            let (h, next) = v.node[at as usize]; let x = &self.hy[h as usize]; let start = if x.word == NONE { 0 } else { self.st[x.state as usize].start as usize };
            if start == 0 {
                // The front of the text: a word that begins there, or nothing at all when the first keys were passed over.
                let from = v.path.len(); let mut k = if x.word == NONE { next } else { at }; while k != NONE { let (h, next) = v.node[k as usize]; v.path.push(h); k = next; }
                // The same text cut elsewhere is no news.
                let t = self.hash_of(&v.path[from..]); if v.path.len() == from || v.seen.contains(&t) { v.path.truncate(from); } else { long += (v.path.len() - from > 1) as usize; v.seen.push(t); v.ends.push(v.path.len() as u32); v.cost.push(f as f32 / UNIT); }
                continue;
            }
            let (a, b) = self.ways(&mut v, h);
            let g = g as f32 / UNIT;
            for k in a..b {
                let (f, to, q) = v.ways[k as usize]; if g + f >= limit { break; }
                v.node.push((q, at)); v.heap.push(Reverse((((g + f) * UNIT) as i32, ((g + to) * UNIT) as i32, v.node.len() as u32 - 1)));
            }
        }
        self.rivals = v;
    }

    /// The ways to get to `h`, best first, as a range of `Rivals::ways`. They are the same whatever follows, and most hypotheses come up again and again.
    fn ways(&self, v: &mut Rivals, h: u32) -> (u32, u32) {
        if let Some(k) = v.known.iter().find(|k| k.0 == h) { return (k.1, k.2); } let (d, x) = (&*self.d, &self.hy[h as usize]);
        // Whatever the score has besides the link to its own predecessor (keys passed over) stays the same with any other.
        let own = x.score - self.hy[x.prev as usize].score - self.link(d, x.prev, h); let c = self.cols[self.st[x.state as usize].start as usize]; let a = v.ways.len();
        for q in c.h0..c.h1 {
            let y = &self.hy[q as usize]; let to = if q == x.prev { x.score - y.score } else if own + y.score >= v.limit { continue } else { own + self.link(d, q, h) };
            if to + y.score < v.limit { v.ways.push((to + y.score, to, q)); }
        }
        v.ways[a..].sort_unstable_by(|a, b| a.0.total_cmp(&b.0)); let k = (h, a as u32, v.ways.len() as u32); v.known.push(k); (k.1, k.2)
    }
    /// How many characters the word `w` has at the end of `t`, 0 if it is not there.
    #[inline] fn ends_with(&self, t: &[u16], w: u32) -> usize {
        if w & (USER_BIT | LATIN) == 0 { let x = self.d.text(w); return if t.ends_with(x) { x.len() } else { 0 }; }
        if w == NONE { return 0; } let mut s = String::new(); self.word_text(w, &mut s); let n = s.encode_utf16().count(); if n <= t.len() && s.encode_utf16().eq(t[t.len() - n..].iter().copied()) { n } else { 0 }
    }
    /// What a text costs that `path` is the best way to cut into words, when the other ways among the hypotheses count as well. The model gives every
    /// text only the one way that suits it best, and errs where that hangs on a single lucky word; a text that is good cut this way and that is safer.
    /// Words that go together with one between them count too: the model does not look that far when it knows a pair.
    fn soften(&self, v: &mut Rivals, path: &[u32], cost: f32) -> f32 {
        let d = &*self.d; let mut skip = 0.0;
        for w in path.windows(3) { let (a, b) = (&self.hy[w[0] as usize], &self.hy[w[2] as usize]); if a.row.from < a.row.to && b.lm != LM_NONE { if let Some(p) = d.find2(a.row.from, a.row.to, b.lm) { let l = d.lw(b.word); skip += SKIP * (l.alone - p - l.share).clamp(0.0, SKIP_MOST); } } }
        let (mut t, mut at) = (std::mem::take(&mut v.text), std::mem::take(&mut v.at)); t.clear(); at.clear(); at.push((0, false)); v.cuts.clear();
        for &h in path {
            let x = &self.hy[h as usize]; let s = &self.st[x.state as usize]; at[t.len()].0 = s.start; if x.word & (USER_BIT | LATIN) == 0 { t.extend_from_slice(d.text(x.word)); } else { let mut w = String::new(); self.word_text(x.word, &mut w); t.extend(w.encode_utf16()); }
            // One syllable for every character, or nothing is known of what is within the word.
            let a = at.len(); at.resize(t.len() + 1, (0, false)); if t.len() + 1 - a == s.depth as usize { let (mut k, mut p) = (x.state, t.len()); while k != NONE { let s = &self.st[k as usize]; at[p].0 = s.end; k = s.parent; p -= 1; } } else { at[t.len()].0 = s.end; }
        }
        // From the end to the front: every hypothesis that fits, wherever one that fits begins.
        let end = t.len(); at[end] = (self.input.len() as u16, true); let mut words = 0;
        for pos in (1..=end).rev() {
            if !at[pos].1 { continue; } let c = self.cols[at[pos].0 as usize]; let more = if pos == end { self.tail.h0..self.tail.h1 } else { 0..0 };
            for h in (c.h0..c.h1).chain(more) {
                let x = &self.hy[h as usize]; if x.word == NONE { continue; } let s = &self.st[x.state as usize];
                // In the dictionary there is a character for every syllable, but not in what the user has taught us or in Latin letters: 𠮷 takes two units, and ヨルシカ may be typed as yelu.
                let own = x.word & (USER_BIT | LATIN) != 0; let k = if own { self.ends_with(&t[..pos], x.word) } else { s.depth as usize }; if k == 0 || k > pos || at[pos - k].0 != s.start { continue; }
                if !own && self.ends_with(&t[..pos], x.word) != k { continue; } at[pos - k].1 = true; v.cuts.push(Cut { pos: pos as u16, from: (pos - k) as u16, h, sum: f32::MAX }); words += 1;
            }
        }
        let c = self.cols[at[0].0 as usize]; for h in c.h0..c.h1 { if self.hy[h as usize].word == NONE { v.cuts.push(Cut { pos: 0, from: 0, h, sum: self.hy[h as usize].score }); } }
        v.text = t; v.at = at; if words <= path.len() { return cost - skip; }
        // They are in order of where they end, the last ones first.
        let mut all = Soft::NONE;
        for i in (0..words).rev() {
            let c = v.cuts[i]; let (a, b) = self.ways(v, c.h); let mut sum = Soft::NONE;
            for p in v.cuts[i + 1..].iter().filter(|p| p.pos == c.from && p.sum < f32::MAX) { if let Some(w) = v.ways[a as usize..b as usize].iter().find(|w| w.2 == p.h) { sum.add(p.sum + w.1); } }
            let s = sum.cost(); v.cuts[i].sum = s; if c.pos as usize == end && s < f32::MAX { all.add(s + d.stop(self.hy[c.h as usize].lm)); }
        }
        if all.least == f32::MAX { cost - skip } else { all.cost() - skip }
    }

    /// The score of a hypothesis if nothing comes after it.
    #[inline] fn whole(&self, h: u32) -> f32 { let x = &self.hy[h as usize]; x.score + self.d.stop(x.lm) }
    fn best_final(&self) -> Option<u32> {
        let c = self.cols[self.input.len()];
        (c.h0..c.h1).chain(self.tail.h0..self.tail.h1).filter(|&h| self.hy[h as usize].word != NONE).min_by(|&a, &b| self.only_latin(a).cmp(&self.only_latin(b)).then(self.whole(a).total_cmp(&self.whole(b))))
    }
    /// The sentence that goes first.
    fn best(&self) -> Option<u32> { self.lead.or_else(|| self.best_final()) }
    fn chain(&self, mut h: u32) -> Vec<u32> { let mut v = vec![]; while h != NONE && self.hy[h as usize].word != NONE { v.push(h); h = self.hy[h as usize].prev; } v.reverse(); v }
    fn word_text(&self, w: u32, out: &mut String) { if let Some((e, f)) = abroad(w) { if let Some(t) = self.japan.as_ref().and_then(|j| j.forms(e).nth(f)) { out.push_str(&t); } } else if w & USER_BIT != 0 { out.push_str(&self.user.word(w & !USER_BIT).text) } else if w & LATIN != 0 { out.push_str(self.english(w)) } else { self.d.push_text(w, out) } }

    fn collect(&mut self) {
        let n = self.input.len(); let mut cands = std::mem::take(&mut self.cands); cands.clear(); self.extra.clear(); self.ja.clear(); self.lead = None;
        let d = self.d.clone(); let ctx = self.hy[0];
        let t9 = self.py.scheme() == Scheme::T9; let cap = if t9 { 160 } else { MAX_GROUP };
        // `low` is the best plain cost seen in the group; words are sorted, so a hopeless tail is skipped whole.
        let push = |me: &Self, j: usize, si: u32, group: &mut Vec<Cand>, low: &mut f32| {
            let s = me.st[si as usize]; if s.start != 0 { return; }
            // A word that is all of the input is a sentence as well, and is weighed like one.
            let end = |lm: u32| if j == n { d.stop(lm) } else { 0.0 };
            if s.depth == 0 { let Some(jp) = me.japan.as_ref().filter(|_| s.user.0 != NONE) else { return }; let own = me.form(jp, s.user.0, &japan::canon(std::str::from_utf8(&me.input[..j]).unwrap()));
                for f in 0..jp.forms(s.user.0).count().min(4) { group.push(Cand::new(Ref::Word { word: ABROAD | s.user.0 << 2 | f as u32, state: si }, j as u16, ctx.row.bo + ctx.tri.bo + s.cost + if f == own { 0.0 } else { 0.6 + f as f32 * 0.1 })); } return; }
            if s.node != NONE { let reach = if s.depth == 1 && !t9 { 99.0 } else { 14.0 }; *low = low.min(s.best + s.cost); for w in d.node_words(s.node) {
                let uni = d.cost(w);
                if uni + s.cost > *low + reach { break; }
                let u = me.user.by_sid(w);
                let l = d.lw_with(w, uni); let c = me.mixed(&d, &ctx, l, u);
                group.push(Cand::new(Ref::Word { word: w, state: si }, j as u16, c + s.cost + end(l.lm)));
            } }
            for &(_, w, p) in me.finishing(&s) { let l = d.lw(w); group.push(Cand::new(Ref::Word { word: w, state: si }, j as u16, more(me.mixed(&d, &ctx, l, me.user.by_sid(w)), p) + s.cost + end(l.lm))); }
            for o in s.user.0..s.user.1 { let u = me.user.at(o); let uw = me.user.word(u); if uw.key.len() != s.depth as usize { break; } if uw.sid != NONE && uw.sid & EXTRA == 0 && s.node != NONE { continue; }
                let l = if uw.sid != NONE { d.lw(uw.sid) } else { Lw::only(C_USER_ONLY) };
                group.push(Cand::new(Ref::Word { word: if uw.sid != NONE { uw.sid } else { u | USER_BIT }, state: si }, j as u16, me.mixed(&d, &ctx, l, u) + s.cost + end(l.lm))); }
        };
        // When the input reads cleanly, corrected and abbreviated words are only noise further down.
        let best = self.best_final();
        let best_ch = best.map(|b| self.chain(b));
        let strain = match (best, &best_ch) {
            (Some(b), Some(ch)) if !self.only_latin(b) => {
                let (mut at, mut sum) = (0, 0.0); let skipped = |a: usize, b: usize| self.input[a.min(b)..b].iter().filter(|c| **c != b'\'').count() as f32 * C_SKIP;
                for &h in ch { let s = self.st[self.hy[h as usize].state as usize]; sum += s.strain() + skipped(at, s.start as usize); at = s.end as usize; }
                sum + skipped(at, self.input.len())
            }
            _ => 99.0,
        };
        let clean = strain < 3.4; let unsure = !clean && self.py.scheme().is_double(); let scost = |c: &Cand| match c.r { Ref::Word { state, .. } => self.st[state as usize].strain(), _ => 0.0 };
        let first = if unsure { best_ch.as_ref().map_or(0, |ch| self.st[self.hy[ch[0] as usize].state as usize].end as usize) } else { 0 };
        let mut group = std::mem::take(&mut self.group); let mut kept = std::mem::take(&mut self.kept[clean as usize]); if kept.len() < n { kept.resize_with(n, Kept::default); }
        for j in (1..=n).rev() {
            let of = (self.cols[j].s0, self.cols[j].s1); if j < n && !unsure && of.0 < of.1 && kept[j].of == of { cands.extend_from_slice(&kept[j].v); if cands.len() > MAX_CANDS { break; } continue; }
            group.clear(); let mut low = f32::MAX;
            if j == n { for si in self.tail.s0..self.tail.s1 { push(self, j, si, &mut group, &mut low); } }
            let c = self.cols[j]; for si in c.s0..c.s1 { push(self, j, si, &mut group, &mut low); }
            if j == n { self.complete(&d, &mut group); }
            // Double pinyin: a slip somewhere in the sentence is no reason to doubt its beginning.
            if unsure && j < n { group.retain(|c| scost(c) < 3.4 || c.consumed as usize == first && scost(c) <= strain); }
            if clean { let b = group.iter().filter(|c| scost(c) < 3.4).map(|c| c.cost).fold(f32::MAX, f32::min); group.retain(|c| scost(c) < 3.4 || (j == n && c.cost < if matches!(c.r, Ref::Word { word, .. } if abroad(word).is_some()) { b + 9.0 } else { b })); }
            if let Some(b) = group.iter().map(|c| c.cost).min_by(f32::total_cmp) { group.retain(|c| c.cost < b + 14.0 || (!t9 && scost(c) < 1.6)); }
            if group.len() > cap { group.select_nth_unstable_by(cap, |a, b| a.cost.total_cmp(&b.cost)); group.truncate(cap); }
            group.sort_unstable_by(|a, b| a.cost.total_cmp(&b.cost));
            if j < n && !unsure { for c in &mut group { c.hash = self.ref_hash(&c.r); } let k = &mut kept[j]; k.of = of; k.v.clone_from(&group); }
            cands.extend_from_slice(&group); if cands.len() > MAX_CANDS { break; }
        }
        self.group = group; self.kept[clean as usize] = kept;
        // Whole-sentence results first, then the runner-up when it is a close call.
        if let (Some(b), Some(ch)) = (best, best_ch) {
            let bs = self.whole(b);
            // The English word in front can be had without the rest.
            if ch.len() > 1 && self.hy[ch[0] as usize].word & (USER_BIT | LATIN) == LATIN { let h = self.hy[ch[0] as usize]; let end = self.st[h.state as usize].end; let at = cands.partition_point(|c| c.consumed > end); cands.insert(at, Cand::new(Ref::Word { word: h.word, state: h.state }, end, h.score)); }
            let (mut first, mut cost) = (b, bs);
            if ch.len() > 1 {
                self.find_rivals(b, RIVAL_REACH, RIVALS); let mut v = std::mem::take(&mut self.rivals); let mut all = vec![(bs, v.ends.len() as u32)]; all.extend(v.cost.iter().zip(0..).map(|(&c, i)| (c, i)));
                // With a slip somewhere in double pinyin, the texts are too far apart for the ways to cut them to tell anything.
                if !unsure { let mut p = vec![]; for x in &mut all { p.clear(); p.extend_from_slice(if x.1 as usize == v.ends.len() { &ch } else { v.get(x.1) }); x.0 = self.soften(&mut v, &p, x.0); } }
                v.path.extend_from_slice(&ch); v.ends.push(v.path.len() as u32); v.cost.push(bs); all.sort_by(|a, b| a.0.total_cmp(&b.0));
                // How a text can be cut says nothing about slips: what goes first takes no more of them than what the scores put there.
                let slips = |p: &[u32]| p.iter().map(|&h| self.st[self.hy[h as usize].state as usize].strain()).sum::<f32>(); let most = slips(&ch) + 0.1;
                let at = all.iter().position(|x| slips(v.get(x.1)) <= most).unwrap(); let (c, top) = all.remove(at); cost = c;
                if top as usize + 1 < v.ends.len() { let mut prev = 0; for &h in v.get(top) { let x = Hyp { prev, ..self.hy[h as usize] }; self.hy.push(x); prev = self.hy.len() as u32 - 1; } first = prev; self.lead = Some(first); }
                // Other sentences and the words that are all of the input are the same kind of thing: the likelier one goes first.
                let mut at = 0; let mut long = 0;
                for (cost, i) in all {
                    let r = match *v.get(i) { [h] => { let h = self.hy[h as usize]; Ref::Word { word: h.word, state: h.state } } _ if long == RIVALS => continue, _ => { long += 1; Ref::Rival(i) } };
                    while cands.get(at).is_some_and(|c| c.consumed as usize == n && c.cost < cost) { at += 1; }
                    cands.insert(at, Cand::new(r, n as u16, cost)); at += 1;
                }
                self.rivals = v;
            }
            let mut lead = vec![Cand::new(Ref::Sentence(first), n as u16, cost)]; let now = self.chain(first);
            // Loose characters are rarely what was meant when there is a word for it: 千叶, not 钱也.
            if clean && now.len() > 1 && now.iter().all(|&h| self.st[self.hy[h as usize].state as usize].depth == 1) {
                if let Some(w) = cands.iter().take_while(|c| c.consumed as usize == n).find(|c| c.cost < cost + 2.5 && matches!(c.r, Ref::Word { state, .. } if self.st[state as usize].strain() < 3.4)) { lead.insert(0, *w); }
            }
            // What was typed without a slip, up to where it stops making sense.
            if unsure || self.py.lost { let p = ch.iter().map(|&h| self.st[self.hy[h as usize].state as usize]).find(|s| s.strain() >= 3.4).map_or(0, |s| s.start as usize);
                let c = self.cols[p]; if p > 0 && c.h0 < c.h1 && self.chain(c.arg).len() > 1 { lead.push(Cand::new(Ref::Sentence(c.arg), p as u16, self.hy[c.arg as usize].score)); } }
            cands.splice(0..0, lead);
        }
        // Somebody may want 从 after all: it comes when everything else has been looked through, and is not learned.
        let last: Vec<String> = if self.d.is_hant() { cands.iter().filter(|c| c.consumed as usize == n).filter_map(|c| match c.r { Ref::Word { word, state } if word & (USER_BIT | LATIN) == 0 => { let s = &self.st[state as usize]; (s.strain() < 1.6 && self.d.depth_of(word) == s.depth as usize).then_some(word) } _ => None }).flat_map(|w| self.d.simplified_forms(w)).filter(|t| !self.user.is_blocked(t)).collect() } else { vec![] };
        // Dedupe by text; blocked words vanish here.
        let mut seen = std::mem::take(&mut self.seen); seen.clear();
        let mut buf = String::new(); let (blocking, hant) = (self.user.has_blocked(), self.d.is_hant()); let clean = hant && self.is_pinyin();
        self.cands = cands; let mut k = 0;
        for i in 0..self.cands.len() {
            let mut c = self.cands[i]; if c.hash == 0 { c.hash = self.ref_hash(&c.r); }
            if blocking && !matches!(c.r, Ref::Text(_)) { buf.clear(); self.ref_text(&c.r, &mut buf); if self.user.is_blocked(&buf) && buf.chars().count() > 1 && !(i < LOOK && self.goes_first(&buf)) { continue; } }
            // A name in romaji is not to bring 寿司 into what is good pinyin.
            if clean && self.is_abroad(&c.r) { buf.clear(); self.ref_text(&c.r, &mut buf); if self.d.looks_simplified(&buf) { continue; } }
            // The characters of a word are not to add up to its simplified form. The word itself is among the candidates.
            if hant && matches!(c.r, Ref::Sentence(_) | Ref::Rival(_)) && { buf.clear(); self.ref_text(&c.r, &mut buf); self.d.doubtful(&buf) } { let h = match c.r { Ref::Sentence(h) => self.chain(h), Ref::Rival(i) => self.rivals.get(i).to_vec(), _ => vec![] }; if h.len() > 1 && self.d.miswritten(&h.iter().map(|&x| { let h = &self.hy[x as usize]; let s = self.seg(h.word, h.state); (s.key, s.text) }).collect::<Vec<_>>()) { continue; } }
            if seen.insert(c.hash, ()).is_none() { self.cands[k] = c; k += 1; }
        }
        self.seen = seen;
        self.cands.truncate(k);
        if self.emoji { self.add_emoji(); }
        self.add_japanese();
        for t in last { if !self.extra.contains(&t) { self.extra.push(t); self.cands.push(Cand::new(Ref::Text(self.extra.len() as u32 - 1), n as u16, 0.0)); } }
    }

    /// Something in it was typed as the romaji of a Japanese name.
    fn is_abroad(&self, r: &Ref) -> bool { let word = |h: u32| abroad(self.hy[h as usize].word).is_some(); match *r { Ref::Sentence(h) => self.chain(h).into_iter().any(word), Ref::Rival(i) => self.rivals.get(i).iter().any(|&h| word(h)), Ref::Word { word, .. } => abroad(word).is_some(), _ => false } }
    fn goes_first(&self, t: &str) -> bool { self.japan().is_some_and(|j| j.chinese(&self.d.folded(t).encode_utf16().collect::<Vec<_>>()).any(|x| x.1)) }
    /// The Japanese for a Chinese name, the likeliest way of writing it first, and how much it is wanted: 1 and more, before the Chinese.
    fn abroad_for(&self, jp: &Japan, t: &str) -> Option<(Vec<Pick>, i8)> {
        let own = t; let t = &*self.d.folded(t); let hits: Vec<(u32, bool)> = jp.chinese(&t.encode_utf16().collect::<Vec<_>>()).collect();
        if hits.is_empty() {
            let (zh, ja) = japan::ENDINGS.iter().find(|e| t.ends_with(e.0) && t.chars().count() >= e.0.chars().count() + 2)?; let base = &t[..t.len() - zh.len()];
            let v: Vec<u16> = base.encode_utf16().collect(); jp.chinese(&v).next()?; let (mut p, l) = self.abroad_for(jp, base)?; for x in &mut p { x.form.push_str(ja); } p.retain(|x| !self.d.looks_simplified(&x.form)); return (!p.is_empty()).then_some((p, l));
        }
        let from = if hits.iter().any(|h| h.1) { 2 } else { 0 }; let (liked, level) = self.taste.get(t).map_or(("", from), |(f, n)| (f, n));
        let mut v: Vec<String> = vec![]; for (e, _) in hits { for (i, f) in jp.forms(e).enumerate() { if i < 3 && !v.contains(&f) && f != own { v.push(f); } } }
        if let Some(i) = v.iter().position(|f| f == liked) { let f = v.remove(i); v.insert(0, f); }
        v.retain(|f| !self.user.is_blocked(f));
        // Without 早稲田大学, 早稲田 is no reason to go before 早稻田大學.
        if self.d.looks_simplified(v.first()?) { return None; } v.retain(|f| !self.d.looks_simplified(f)); if v.is_empty() { return None; }
        Some((v.into_iter().map(|form| Pick { key: t.into(), form, from }).collect(), level))
    }
    /// Another reading of the whole input may be a name, put together from words: 可惜 and 夜. Nothing within it is looked for, there are too many of these.
    fn rival_in_japanese(&self, jp: &Japan, r: &Ref) -> Option<(Vec<(String, Vec<Pick>)>, bool)> {
        let mut t = String::new(); self.ref_text(r, &mut t); let mut buf = [0u16; 24]; let mut n = 0; for u in self.d.folded(&t).encode_utf16() { *buf.get_mut(n)? = u; n += 1; }
        if n < 2 || !jp.has_chinese(&buf[..n]) { return None; } let (p, level) = self.abroad_for(jp, &t)?; Some((p.into_iter().map(|p| (p.form.clone(), vec![p])).collect(), level > 0))
    }
    /// `r` with everything in it that has a Japanese way of writing: the ways to write it, and whether that goes first.
    fn in_japanese(&self, jp: &Japan, r: &Ref, whole: bool) -> Option<(Vec<(String, Vec<Pick>)>, bool)> {
        // Fast zero-allocation rejection for ordinary simplified Chinese candidates that have no match in `jp`.
        if !self.d.is_hant() {
            let after_ja = || match self.fixed.last() { Some(f) => f.segs.last().is_some_and(|s| s.ja), None => self.last_seg.as_ref().is_some_and(|s| s.ja) };
            match *r {
                Ref::Word { word, .. } | Ref::Predict(word) if word & (USER_BIT | LATIN) == 0 && abroad(word).is_none() => {
                    let u16s = self.d.text(word);
                    if !jp.has_chinese_or_ending(u16s) && !(japan::is_ending(u16s) && after_ja()) { return None; }
                }
                Ref::Sentence(h) => {
                    let mut wbuf = [0u32; 32]; let mut wn = 0usize; let mut cur = h; let mut fast = true;
                    while cur != NONE && self.hy[cur as usize].word != NONE {
                        let w = self.hy[cur as usize].word;
                        if wn == 32 || w & (USER_BIT | LATIN) != 0 || abroad(w).is_some() { fast = false; break; }
                        wbuf[wn] = w; wn += 1; cur = self.hy[cur as usize].prev;
                    }
                    if fast && wn > 0 {
                        wbuf[..wn].reverse();
                        let mut ubuf = [0u16; 96]; let mut offs = [0usize; 33]; let mut pos = 0usize;
                        for (idx, &w) in wbuf[..wn].iter().enumerate() {
                            let t = self.d.text(w);
                            if pos + t.len() > 96 { fast = false; break; }
                            ubuf[pos..pos + t.len()].copy_from_slice(t);
                            pos += t.len(); offs[idx + 1] = pos;
                        }
                        if fast && !jp.has_chinese_or_ending(&ubuf[..pos]) {
                            if wn == 1 { if !(japan::is_ending(&ubuf[..pos]) && after_ja()) { return None; } }
                            else if !(0..wn).any(|i| (i + 1..=wn.min(i + 4)).any(|k| jp.has_chinese_or_ending(&ubuf[offs[i]..offs[k]]))) { return None; }
                        }
                    }
                }
                _ => {}
            }
        }
        let words: Vec<u32> = match *r { Ref::Sentence(h) => self.chain(h).into_iter().map(|x| self.hy[x as usize].word).collect(), Ref::Word { word, .. } | Ref::Predict(word) => vec![word], _ => return None };
        let texts: Vec<String> = words.iter().map(|&w| { let mut t = String::new(); self.word_text(w, &mut t); t }).collect();
        let mut after = match self.fixed.last() { Some(f) => f.segs.last().is_some_and(|s| s.ja), None => self.last_seg.as_ref().is_some_and(|s| s.ja) };
        let ending = |t: &str| { let t = self.d.folded(t); japan::ENDINGS.iter().find(|e| e.0 == t).map(|e| e.1) };
        if !words.iter().any(|&w| abroad(w).is_some()) {
            if let Some(e) = ending(&texts[0]).filter(|e| after && words.len() == 1 && *e != texts[0]) { return Some((vec![(e.into(), vec![])], true)); }
            let t = texts.concat(); if t.chars().count() < 2 { return None; }
            if let Some((p, level)) = self.abroad_for(jp, &t) { return (whole || level > 0).then(|| (p.into_iter().map(|p| (p.form.clone(), vec![p])).collect(), level > 0)); }
        }
        if words.len() < 2 { return None; }
        // Where the Chinese has been preferred, the Japanese can still be had, behind it.
        let most = if self.japanese > 1 { 1 } else { 2 }; let mut passed = false;
        for floor in [most, i8::MIN] {
            let (mut out, mut picks, mut pure, mut least, mut i) = (String::new(), vec![], true, 3, 0); after = false; let mut changed = false;
            while i < words.len() {
                if abroad(words[i]).is_some() { out.push_str(&texts[i]); after = true; i += 1; continue; }
                let hit = (i + 1..=words.len().min(i + 4)).rev().find_map(|k| { if words[i..k].iter().any(|&w| abroad(w).is_some()) { return None; } let t = texts[i..k].concat(); if t.chars().count() < 2 { return None; } let (p, l) = self.abroad_for(jp, &t)?; let p = p.into_iter().next().unwrap(); if l < floor || l < most && p.from < 2 { passed |= p.from >= 2; return None; } Some((k, p, l)) });
                if let Some((k, p, l)) = hit { out.push_str(&p.form); picks.push(p); least = least.min(l); after = true; changed = true; i = k; }
                else if let Some(e) = ending(&texts[i]).filter(|_| after) { out.push_str(e); changed |= e != texts[i]; i += 1; }
                else { out.push_str(&texts[i]); pure = false; after = false; i += 1; }
            }
            if changed { return Some((vec![(out, picks)], least >= most && (pure || self.japanese > 1 || least >= 3))); }
            if !passed { break; }
        }
        None
    }
    /// 唐吉诃德 is ドンキ to somebody in Japan, and 涩谷 is 渋谷: they come first, with the Chinese right behind.
    /// Among traditional characters 横浜 or 台東大学 would look as if the keyboard had slipped into simplified ones: only the Chinese is offered.
    fn add_japanese(&mut self) {
        let Some(jp) = self.japan() else { return }; let n = self.input.len(); let cands = std::mem::take(&mut self.cands); let mut out: Vec<Cand> = Vec::with_capacity(cands.len() + 8);
        let mut again = false; let mut sentences = 0;
        for (i, &c) in cands.iter().enumerate() {
            if i >= LOOK { out.extend_from_slice(&cands[i..]); break; }
            let whole = c.consumed as usize >= n; let long = matches!(c.r, Ref::Sentence(h) if self.hy[self.hy[h as usize].prev as usize].word != NONE); if long { sentences += 1; }
            let word = matches!(c.r, Ref::Word { .. });
            let found = if long && sentences > 1 || matches!(c.r, Ref::Rival(_)) { self.rival_in_japanese(&jp, &c.r).filter(|f| !self.d.looks_simplified(&f.0[0].0)) } else if word && self.plain.contains_key(&(c.hash, whole)) { None } else { self.in_japanese(&jp, &c.r, whole).filter(|f| !self.d.looks_simplified(&f.0[0].0)) }; if word && found.is_none() { self.plain.insert((c.hash, whole), ()); }
            let gone = self.user.has_blocked() && { let mut t = String::new(); self.ref_text(&c.r, &mut t); self.user.is_blocked(&t) && t.chars().count() > 1 };
            let Some((forms, first)) = found else { if !gone { out.push(c); } continue };
            let at = out.len(); if !gone { out.push(c); }
            for (k, (text, picks)) in forms.into_iter().take(match (whole, first) { (true, true) => 3, _ => 1 }).enumerate() {
                if self.ja.iter().any(|j| j.text == text) || self.user.is_blocked(&text) { continue; }
                self.ja.push(Ja { text, of: Some(c.r), picks }); let r = Ref::Ja(self.ja.len() as u32 - 1); again |= self.seen.contains_key(&self.ref_hash(&r));
                let new = Cand::new(r, c.consumed, c.cost); if first && k < 2 { out.insert(at + k.min(out.len() - at), new); } else { out.push(new); }
            }
        }
        if again { let own: Vec<u64> = (0..self.ja.len() as u32).map(|i| self.ref_hash(&Ref::Ja(i))).collect(); out.retain(|c| matches!(c.r, Ref::Ja(_)) || !own.contains(&self.ref_hash(&c.r))); }
        self.cands = out;
    }
    /// Names that begin with what was typed, for when it is not pinyin anyway: donk.
    pub fn guess_names(&mut self, at: usize) {
        let Some(jp) = self.japan() else { return }; if self.input.len() < 4 || self.input.contains(&b'\'') || !self.fixed.is_empty() && self.input.len() < 5 { return; }
        let clean = self.d.is_hant() && self.is_pinyin(); let key = japan::canon(std::str::from_utf8(&self.input).unwrap()); if key.len() < 3 || jp.latin(&key).next().is_some() { return; }
        for (i, e) in jp.begins(&key, if key.len() > 5 { 2 } else { 1 }).into_iter().filter(|&e| jp.rank(e) == 0 || jp.rank(e) == 1 && key.len() > 4).enumerate() {
            let Some(text) = jp.forms(e).find(|f| japan::romaji(f).starts_with(&key)).or_else(|| jp.forms(e).next()) else { continue }; if self.user.is_blocked(&text) || clean && self.d.looks_simplified(&text) || self.ja.iter().any(|j| j.text == text) { continue; }
            self.ja.push(Ja { text, of: None, picks: vec![] }); self.cands.insert((at + i).min(self.cands.len()), Cand::new(Ref::Ja(self.ja.len() as u32 - 1), self.input.len() as u16, 0.0));
        }
    }
    /// What the Japanese engine makes of the input. Returns where it stands then.
    pub fn insert_ja(&mut self, at: usize, text: String) -> Option<usize> {
        if self.user.is_blocked(&text) { return None; } let at = at.min(self.cands.len());
        if let Some(i) = (0..self.cands.len().min(12)).find(|&i| self.text(i).as_deref() == Some(&text)) { if i <= at { return Some(i.max(at.saturating_sub(1))); } let c = self.cands.remove(i); self.cands.insert(at, c); return Some(at); }
        self.ja.push(Ja { text, of: None, picks: vec![] }); self.cands.insert(at, Cand::new(Ref::Ja(self.ja.len() as u32 - 1), self.input.len() as u16, 0.0)); Some(at)
    }
    /// The best reading has a name in romaji or an English word somewhere: 我去donki.
    pub fn has_name(&self) -> bool { self.best().is_some_and(|b| self.chain(b).iter().any(|&x| self.st[self.hy[x as usize].state as usize].depth == 0)) }
    /// The text of candidate `i` if it is one of those.
    pub fn heard(&self, i: usize) -> Option<String> { match self.cands.get(i)?.r { Ref::Ja(k) if self.ja[k as usize].of.is_none() => Some(self.ja[k as usize].text.clone()), _ => None } }
    /// How unlikely the best reading of everything typed is.
    pub fn best_cost(&self) -> f32 { self.best_final().map_or(99.0, |b| self.hy[b as usize].score) }
    /// The first candidate is a name typed in romaji.
    pub fn leads_with_name(&self) -> bool { self.cands.first().is_some_and(|c| match c.r { Ref::Word { word, .. } => abroad(word).is_some(), Ref::Sentence(h) => { let v = self.chain(h); v.len() == 1 && abroad(self.hy[v[0] as usize].word).is_some() } _ => false }) }

    /// "zhonghuaren" -> 中华人民共和国
    fn complete(&self, d: &ZhDict, group: &mut Vec<Cand>) {
        let n = self.input.len(); let c = self.cols[n]; let mut found: Vec<Cand> = vec![]; let mut own: Vec<Cand> = vec![];
        for si in (self.tail.s0..self.tail.s1).chain(c.s0..c.s1) {
            let s = self.st[si as usize]; if s.start != 0 || s.depth < 2 || s.cost > 6.0 { continue; }
            // Words in use come up for what they were used, though typed in part; behind those that end here, which come first in the range.
            for o in (s.user.0..s.user.1).take(OWN_LOOK) {
                let u = self.user.at(o); let w = self.user.word(u); let more = w.key.len() - s.depth as usize; if more == 0 { continue; } let more = more as f32;
                let used = self.user_share(&self.hy[0], u) * (-C_OWN_MORE * (1.0 + more)).exp(); if used < 1e-6 { continue; }
                let st = if w.sid != NONE { self.static_cost(d, &self.hy[0], d.lw(w.sid)) } else { C_USER_ONLY };
                own.push(Cand::new(Ref::Word { word: if w.sid != NONE { w.sid } else { u | USER_BIT }, state: si }, n as u16, s.cost - (W_S * (-st - 3.0 - more).exp() + used).ln()));
            }
            if s.node == NONE { continue; }
            // The most promising branch first: nothing below a node costs less than `node_best`, so the first one that is too much ends it.
            let most = |f: &[Cand]| f.get(2).map_or(19.0, |c| c.cost); let mut heap = BinaryHeap::new(); let mut budget = 200;
            let open = |heap: &mut BinaryHeap<_>, node: u32, extra: u8, lim: f32| for ch in d.children(node) { let v = d.node_best(ch) + s.cost + 4.0 + extra as f32; if v < lim { heap.push((Reverse((v * 64.0) as u32), ch, extra)); } }; open(&mut heap, s.node, 0, most(&found));
            while let Some((Reverse(v), ch, extra)) = heap.pop() {
                if v as f32 / 64.0 >= most(&found) || budget == 0 { break; } budget -= 1;
                if let Some(w) = d.node_words(ch).next() { let v = d.cost(w) + s.cost + 4.0 + extra as f32; if v < most(&found) { found.push(Cand::new(Ref::Word { word: w, state: si }, n as u16, v)); found.sort_by(|a, b| a.cost.total_cmp(&b.cost)); found.truncate(3); } }
                if extra < 4 { open(&mut heap, ch, extra + 1, most(&found)); }
            }
        }
        own.sort_unstable_by(|a, b| a.cost.total_cmp(&b.cost)); own.truncate(3); group.extend(own); group.extend(found);
    }

    fn add_emoji(&mut self) {
        let mut out: Vec<String> = vec![];
        for c in self.cands.iter().take(4) {
            if c.consumed as usize != self.input.len() { break; }
            let w = match c.r { Ref::Word { word, .. } => word, Ref::Sentence(h) if self.hy[self.hy[h as usize].prev as usize].word == NONE => self.hy[h as usize].word, _ => continue };
            if w & (USER_BIT | LATIN) == 0 { out.extend(self.d.emoji(w)); }
        }
        out.dedup(); out.truncate(3);
        let at = self.cands.len().min(4);
        for (i, e) in out.into_iter().enumerate() { self.extra.push(e); let id = self.extra.len() as u32 - 1; self.cands.insert((at + i).min(self.cands.len()), Cand::new(Ref::Text(id), self.input.len() as u16, 0.0)); }
    }

    fn ref_text(&self, r: &Ref, out: &mut String) {
        match *r {
            Ref::Sentence(h) => for x in self.chain(h) { self.word_text(self.hy[x as usize].word, out) },
            Ref::Rival(i) => for &x in self.rivals.get(i) { self.word_text(self.hy[x as usize].word, out) },
            Ref::Word { word, .. } | Ref::Predict(word) => self.word_text(word, out),
            Ref::Text(i) => out.push_str(&self.extra[i as usize]), Ref::Alt(i) => out.push_str(&self.alts[i as usize].1), Ref::Ja(i) => out.push_str(&self.ja[i as usize].text),
        }
    }
    fn english(&self, w: u32) -> &str { self.english.as_ref().map_or("", |d| d.text(w & !LATIN)) }
    fn hash_word(&self, w: u32, h: &mut Fx) { if abroad(w).is_some() { let mut t = String::new(); self.word_text(w, &mut t); for u in t.encode_utf16() { h.write_u32(u as u32); } } else if w & (USER_BIT | LATIN) != 0 { for u in if w & USER_BIT != 0 { &*self.user.word(w & !USER_BIT).text } else { self.english(w) }.encode_utf16() { h.write_u32(u as u32); } } else { for &u in self.d.text(w) { h.write_u32(u as u32); } } }
    fn hash_of(&self, path: &[u32]) -> u64 { let mut h = Fx::default(); for &x in path { self.hash_word(self.hy[x as usize].word, &mut h); } h.finish() }
    /// Same text, same hash; never builds a string for the common case.
    fn ref_hash(&self, r: &Ref) -> u64 {
        let mut h = Fx::default(); let mut text = |s: &str| for u in s.encode_utf16() { h.write_u32(u as u32) };
        match *r { Ref::Sentence(x) => return self.hash_of(&self.chain(x)), Ref::Rival(i) => return self.hash_of(self.rivals.get(i)), Ref::Text(i) => text(&self.extra[i as usize]), Ref::Alt(i) => text(&self.alts[i as usize].1), Ref::Ja(i) => text(&self.ja[i as usize].text), Ref::Word { word: w, .. } | Ref::Predict(w) => self.hash_word(w, &mut h) }
        h.finish()
    }
    /// Lengths of the words in the best reading. For tools.
    #[doc(hidden)] pub fn word_lengths(&self) -> Vec<usize> { let mut b = String::new(); self.best().map_or(vec![], |h| self.chain(h).into_iter().map(|x| { b.clear(); self.word_text(self.hy[x as usize].word, &mut b); b.chars().count() }).collect()) }
    pub fn count(&self) -> usize { self.cands.len() }
    pub fn text(&self, i: usize) -> Option<String> { let mut s = String::new(); self.ref_text(&self.cands.get(i)?.r, &mut s); Some(s) }
    #[doc(hidden)] pub fn cost(&self, i: usize) -> f32 { self.cands[i].cost }
    pub fn is_whole(&self, i: usize) -> bool { self.cands.get(i).is_some_and(|c| c.consumed as usize >= self.input.len()) }
    /// Insert a candidate produced elsewhere (e.g. an English word) that consumes all input.
    pub fn insert_extra(&mut self, at: usize, text: String) {
        if (0..self.cands.len().min(12)).any(|i| self.text(i).as_deref() == Some(&text)) { return; }
        self.extra.push(text); let c = Cand::new(Ref::Text(self.extra.len() as u32 - 1), self.input.len() as u16, 0.0);
        self.cands.insert(at.min(self.cands.len()), c);
    }
    /// What was typed makes sense as pinyin, whatever else it may be.
    pub fn is_pinyin(&self) -> bool { self.strain() < 3.4 || self.scheme() == Scheme::Full && Pinyin::spells(&self.input) }
    /// How forced the best reading is: 0 = clean pinyin, large = corrections and abbreviations.
    pub fn strain(&self) -> f32 {
        let Some(b) = self.best().filter(|&b| !self.only_latin(b)) else { return 99.0 };
        let (mut at, mut sum) = (0, 0.0); let skipped = |a: usize, b: usize| self.input[a.min(b)..b].iter().filter(|c| **c != b'\'').count() as f32 * C_SKIP;
        for h in self.chain(b) { let s = self.st[self.hy[h as usize].state as usize]; sum += s.strain() + skipped(at, s.start as usize); at = s.end as usize; }
        sum + skipped(at, self.input.len())
    }

    fn state_syls(&self, si: u32) -> Vec<(u16, u16, u16)> {
        let mut v = vec![]; let mut k = si;
        while k != NONE { let s = self.st[k as usize]; let from = if s.parent == NONE { s.start } else { self.st[s.parent as usize].end }; v.push((s.syl, from, s.end)); k = s.parent; }
        v.reverse(); v
    }
    /// What to show inline: settled text, then the reading split into syllables.
    pub fn preedit(&self) -> String {
        let mut s: String = self.fixed.iter().map(|f| f.text.as_str()).collect(); let zhuyin = self.py.scheme() == Scheme::Zhuyin; let v = self.spans();
        for (i, (t, a, _, read)) in v.iter().enumerate() {
            // A tone separates two syllables by itself.
            if i > 0 && *read { if !zhuyin { s.push('\''); } else if !zhuyin::is_tone(self.input[a - 1]) { s.push(' '); } }
            s.push_str(t);
        }
        if self.input.last() == Some(&b'\'') && !self.ends_slid() && !v.is_empty() { s.push('\''); }
        s
    }
    /// The best reading, syllable by syllable: what it looks like, the keys it covers, and whether it was read at all or is what remains.
    fn spans(&self) -> Vec<(String, usize, usize, bool)> {
        let plain = |raw: &[u8]| raw.iter().filter(|c| **c != b'\'').map(|&c| zhuyin::show(c)).collect::<String>(); let mut v = vec![]; let n = self.input.len(); if n == 0 { return v; }
        let t9 = self.py.scheme() == Scheme::T9; let mut at = 0;
        for h in self.best().map_or(vec![], |b| self.chain(b)) { for (syl, a, e) in self.state_syls(self.hy[h as usize].state) {
            // Keys that were passed over stay visible, in front of what comes next.
            let raw = &self.input[at.min(a as usize)..e as usize]; let t = if t9 { self.py.shown(syl, raw.iter().filter(|c| **c != b'\'').count()).to_string() } else { plain(raw) }; v.push((t, at, e as usize, true)); at = e as usize;
        } }
        if self.input[at..].iter().any(|&c| c != b'\'') { v.push((plain(&self.input[at..]), at, n, false)); }
        v
    }
    pub fn line(&self) -> Vec<Piece> {
        let mut v = vec![];
        for (i, f) in self.fixed.iter().enumerate() {
            // One for every syllable, if there are as many.
            let n: usize = f.segs.iter().map(|s| s.key.len()).sum(); let mut one = |text: String| v.push(Piece { text, fixed: Some(i), from: 0, to: 0 });
            if f.segs.iter().all(|s| !s.key.is_empty() && !s.ja) && f.text.chars().count() == n { for c in f.text.chars() { one(c.into()); } } else { one(f.text.clone()); }
        }
        for (text, a, b, _) in self.spans() { let to = b + self.input[b..].iter().take_while(|c| zhuyin::is_tone(**c)).count(); let from = a + self.input[a..b].iter().take_while(|c| zhuyin::closes(**c)).count(); let to = to - self.input[from..to].iter().rev().take_while(|c| **c == b'\'').count(); v.push(Piece { text, fixed: None, from, to }); }
        v
    }
    /// The first syllable on the way to state `k` that begins at key `p` or, where keys were passed over, behind it; and where it begins.
    fn syllable_from(&self, mut k: u32, p: usize) -> Option<(u32, usize)> {
        let mut found = None;
        while k != NONE { let s = &self.st[k as usize]; if s.depth == 0 { break; } let from = if s.parent == NONE { s.start } else { self.st[s.parent as usize].end } as usize; if from < p { break; } found = Some((k, from)); k = s.parent; }
        found
    }
    /// Where the first syllable with digits begins: in front of it stand those that were picked, each with a separator behind it. Letters that were chosen one by one belong to it.
    fn digits(&self) -> usize { let n = self.input.len(); self.input.iter().position(u8::is_ascii_digit).map_or(n, |d| self.input[..d].iter().rposition(|&c| c == b'\'').map_or(0, |q| q + 1)) }
    /// Nine-key side bar: possible spellings of the first syllable that is still digits, with how many keys each covers.
    pub fn head_syllables(&self) -> Vec<(&'static str, usize)> {
        let p = self.digits(); let n = self.input.len(); if self.py.scheme() != Scheme::T9 || p == n { return vec![]; }
        let mut v: Vec<(usize, f32, &'static str)> = vec![];
        let mut add = |k: u32, len: usize| { let s = &self.st[k as usize]; if s.node == NONE || self.syllable_from(k, p) != Some((k, p)) { return; } let t = self.py.shown(s.syl, len); let c = self.cols[s.start as usize].base - self.cols[p].base + self.d.node_best(s.node); match v.iter_mut().find(|x| x.2 == t) { Some(x) => x.1 = x.1.min(c), None => v.push((len, c, t)) } };
        for k in self.tail.s0..self.tail.s1 { add(k, n - p); }
        for j in p + 1..=n.min(p + 6) { let c = self.cols[j]; for k in c.s0..c.s1 { add(k, j - p); } }
        v.sort_by(|a, b| b.0.cmp(&a.0).then(a.1.total_cmp(&b.1))); v.truncate(24);
        v.into_iter().map(|(l, _, t)| (t, l)).collect()
    }

    /// The syllables that were picked by hand, from the first one on.
    pub fn told(&self) -> &[(u16, u16)] { &self.told }
    /// What the first syllable that was not picked yet may be, the likeliest first, and up to which key it goes.
    pub fn next_syllables(&self) -> Vec<(u16, u16)> {
        if let Some((_, v)) = self.offers.iter().find(|x| x.0 == self.told.len()) { return v.clone(); }
        let n = self.input.len(); let p = self.past(self.told_to()); if p == n || self.py.scheme() == Scheme::T9 { return vec![]; }
        let mut v: Vec<(u16, u16)> = vec![]; let mut add = |s: &State| if v.len() < NEXT && !v.iter().any(|x| x.0 == s.syl) { v.push((s.syl, Pinyin::trim(&self.input, s.end as usize) as u16)); };
        // In the order in which candidates use them; then what no candidate has there because it takes a slip or a fuzzy sound to get to it.
        for c in self.cands.iter().take(200) {
            let r = match c.r { Ref::Ja(k) => match self.ja[k as usize].of { Some(r) => r, None => continue }, r => r };
            // The word that covers it decides; an English one has no syllables, and those behind it are other characters.
            let within = |v: &[u32]| v.iter().map(|&h| self.hy[h as usize].state).find(|&k| self.st[k as usize].end as usize > p).and_then(|k| self.syllable_from(k, p));
            if let Some((k, _)) = match r { Ref::Word { state, .. } => self.syllable_from(state, p), Ref::Sentence(h) => within(&self.chain(h)), Ref::Rival(i) => within(self.rivals.get(i)), _ => None } { add(&self.st[k as usize]); }
        }
        let mut more: Vec<(f32, u32)> = vec![];
        for c in self.cols[p + 1..=n.min(p + 8)].iter().chain([&self.tail]) { for k in c.s0..c.s1 { let s = &self.st[k as usize]; if s.node != NONE && self.syllable_from(k, p) == Some((k, p)) { more.push((self.cols[s.start as usize].base - self.cols[p].base + s.cost * 2.0 + self.d.node_best(s.node), k)); } } }
        more.sort_unstable_by(|a, b| a.0.total_cmp(&b.0)); for (_, k) in more { add(&self.st[k as usize]); }
        v
    }
    /// Number `i` of the picked syllables and, behind them, those on offer. One on offer is how the next character is read and no other way; a picked one is open again, along with all after it.
    pub fn pick_syllable(&mut self, i: usize) -> bool {
        let n = self.told.len();
        if i < n { self.told.truncate(i); self.offers.retain(|x| x.0 <= i); }
        else { let v = self.next_syllables(); let Some(&x) = v.get(i - n) else { return false }; if n == 0 { self.was_lost = self.py.lost; } self.offers.retain(|x| x.0 < n); self.offers.push((n, v)); self.told.push(x); }
        self.edit = None; self.alts.clear(); self.runs.clear(); self.reset_lattice(); self.py.lost = self.told.is_empty() && self.was_lost; self.refresh(); true
    }

    // ---------------------------------------------------------------- committing

    fn seg(&self, word: u32, state: u32) -> Seg {
        let mut text = String::new(); self.word_text(word, &mut text); if abroad(word).is_some() { return Seg { text, key: vec![], sid: NONE, lm: LM_NONE, ja: true }; }
        if word & USER_BIT != 0 { return Seg { text, key: self.user.word(word & !USER_BIT).key.to_vec(), sid: NONE, lm: LM_NONE, ja: false }; }
        if word & LATIN != 0 { return Seg { text, key: vec![], sid: NONE, lm: LM_NONE, ja: false }; }
        let mut key: Vec<u16> = self.state_syls(state).iter().map(|x| x.0).collect();
        let want = self.d.depth_of(word);
        if key.len() < want { let u = self.user.by_sid(word); if u != NONE { return Seg { text, key: self.user.word(u).key.to_vec(), sid: word, lm: self.d.lm_of(word).0, ja: false }; } }
        if key.len() < want { key = self.key_below(self.st[state as usize].node, word, key, want); }
        Seg { text, key, sid: word, lm: self.d.lm_of(word).0, ja: false }
    }
    fn key_below(&self, node: u32, word: u32, key: Vec<u16>, want: usize) -> Vec<u16> {
        let mut stack = vec![(node, key)];
        while let Some((n, k)) = stack.pop() {
            if k.len() == want { if self.d.node_words(n).contains(&word) { return k; } continue; }
            for c in self.d.children(n) { let mut k = k.clone(); k.push(self.d.label(c)); stack.push((c, k)); }
        }
        vec![]
    }

    /// Choose candidate `i`. Returns the text to commit once all input is used up.
    pub fn select(&mut self, i: usize) -> Option<Commit> {
        let mut c = *self.cands.get(i)?; self.edit = None; self.offers.clear(); let place = |z: &Self, at: usize| z.cands[..at].iter().filter(|x| !matches!(x.r, Ref::Ja(_))).count(); let mut guess = None;
        // Another guess for a stroke is looked at anew, just as it was tried. The place among the old candidates means nothing among those that come of that.
        if let Ref::Alt(a) = c.r { guess = Some(place(self, i)); let (t, shown) = self.alts[a as usize].clone(); self.put_back(t); self.alts.clear(); self.reset_lattice(); self.refresh(); c = *self.cands.get((0..self.cands.len()).find(|&i| self.text(i).as_ref() == Some(&shown)).unwrap_or(0))?; }
        self.drawn = None; self.runs.clear(); self.alts.clear(); { let i = if guess.is_some() { 0 } else { i }; self.note_taste(i, &c); self.note_english(i, &c); }
        // The place among the Chinese ones is what says how good the guess was.
        let i = guess.unwrap_or_else(|| place(self, match c.r { Ref::Ja(k) => self.cands.iter().position(|x| Some(x.r) == self.ja[k as usize].of).unwrap_or(i), _ => i }));
        let written = match c.r { Ref::Ja(k) => { let j = &self.ja[k as usize]; let t = j.text.clone(); match j.of { Some(r) => c.r = r, None => { self.extra.push(t.clone()); c.r = Ref::Text(self.extra.len() as u32 - 1); } } Some(t) } _ => None };
        if let Ref::Predict(w) = c.r { let mut s = self.predicted_seg(w); s.ja = written.is_some(); let t = written.unwrap_or_else(|| s.text.clone()); let n = t.chars().count(); self.finish(vec![s], vec![(n, 0.0)], i); return Some(Commit { text: t }); }
        let mut segs: Vec<Seg> = match c.r {
            Ref::Sentence(h) => self.chain(h).into_iter().map(|h| { let h = self.hy[h as usize]; self.seg(h.word, h.state) }).collect(),
            Ref::Rival(i) => self.rivals.get(i).iter().map(|&h| { let h = self.hy[h as usize]; self.seg(h.word, h.state) }).collect(),
            Ref::Word { word, state } => vec![self.seg(word, state)],
            Ref::Text(t) => vec![Seg { text: self.extra[t as usize].clone(), key: vec![], sid: NONE, lm: LM_NONE, ja: false }],
            Ref::Predict(_) | Ref::Alt(_) | Ref::Ja(_) => return None,
        };
        if written.is_some() { for s in &mut segs { s.ja = true; } }
        if i > 0 { self.manual = true; } let lacks = if written.is_none() { self.lacks(&c) } else { 0.0 };
        let (used, slid) = self.use_up(c.consumed as usize);
        self.fixed.push(Fixed { text: written.unwrap_or_else(|| segs.iter().map(|s| s.text.as_str()).collect()), input: used, slid, segs, lacks, auto: false });
        if !self.input.is_empty() { self.reset_lattice(); self.refresh(); return None; }
        let text = self.fixed.iter().map(|f| f.text.as_str()).collect();
        // Strokes are not spelled, and what is written in Japan is not read like this.
        let parts = self.fixed.iter().map(|f| (f.input.clone(), if !f.slid.is_empty() || f.segs.iter().any(|s| s.ja || s.key.is_empty()) { vec![] } else { f.segs.iter().flat_map(|s| s.key.iter().copied()).collect() })).collect(); self.sounds.chosen(&self.py, parts, self.learn);
        let sizes = self.fixed.iter().flat_map(|f| sizes(f).into_iter().map(|n| (n, f.lacks))).collect(); let segs = std::mem::take(&mut self.fixed).into_iter().flat_map(|f| f.segs).collect();
        self.finish(segs, sizes, i);
        Some(Commit { text })
    }

    /// How many more uses the chosen word needs to come before the best of what stood in front of it. With thousands of words written, a use or two would not be seen.
    /// Only a word that was all of the input was looked for as such: within a sentence it says more about that sentence. And a single character is no better than 的 or 在 everywhere for having been right once.
    fn lacks(&self, c: &Cand) -> f32 {
        let Ref::Word { word, state } = c.r else { return 0.0 }; if !self.fixed.is_empty() || (c.consumed as usize) < self.input.len() || abroad(word).is_some() || word & (USER_BIT | LATIN) == LATIN { return 0.0; }
        let s = self.st[state as usize]; let (u, len) = if word & USER_BIT != 0 { let u = word & !USER_BIT; (u, self.user.word(u).key.len()) } else { (self.user.by_sid(word), self.d.depth_of(word)) };
        // 怎么样 is not to come before 怎么 because it was chosen for zenme.
        if len < 2 || s.depth as usize != len { return 0.0; }
        let best = self.cands.iter().take_while(|x| x.r != c.r).filter(|x| x.consumed == c.consumed && matches!(x.r, Ref::Word { .. } | Ref::Sentence(_) | Ref::Rival(_))).map(|x| x.cost).fold(f32::MAX, f32::min);
        // What it costs to end there is in both, but being used does not change it.
        let end = if word & USER_BIT != 0 { 0.0 } else { self.d.stop(self.d.lm_of(word).0) };
        if best > c.cost { return 0.0; } self.user.uses_for(u, ((s.cost + end - best).exp() * AHEAD - (s.cost + end - c.cost).exp()) / W_U)
    }

    /// Takes the first `n` keys away, with the separators behind them, and returns them with the ends of what was slid. What was picked by hand for the rest still holds.
    fn use_up(&mut self, n: usize) -> (Vec<u8>, Vec<u16>) {
        // Words are what the user looks at: strokes that ended in the middle of what was chosen are not known to be right.
        let to = self.past(n) as u16; for s in std::mem::take(&mut self.strokes) { if s.to <= to { self.sure.push((self.input[s.from as usize..s.to as usize].to_vec(), s.path)); } else if s.from >= to { self.strokes.push(Stroke { from: s.from - to, to: s.to - to, ..s }); } }
        let mut used: Vec<u8> = self.input.drain(..n).collect(); self.near.clear(); let gone = n + self.past(0); used.extend(self.input.drain(..gone - n).filter(|&c| zhuyin::is_tone(c)));
        let mut slid = std::mem::take(&mut self.slid); self.slid = slid.iter().filter(|&&e| e as usize > gone).map(|e| e - gone as u16).collect(); slid.retain(|&e| e as usize <= gone); if slid.last().is_some_and(|&e| e as usize == used.len() + 1) { used.push(b'\''); }
        self.told.retain(|t| t.1 as usize > gone); for t in &mut self.told { t.1 -= gone as u16; } self.was_lost = false; (used, slid)
    }

    /// What candidate `i` is made of, as far as it can be kept in part: mostly characters, but English words and names stay whole.
    /// Each comes with the number of keys up to its end. Empty when there is nothing to divide.
    pub fn pieces(&self, i: usize) -> Vec<(String, usize)> {
        let mut v = vec![]; let Some(c) = self.cands.get(i) else { return v }; let Some(path) = self.words_of(&c.r) else { return v };
        for (w, si) in path {
            let mut t = String::new(); self.word_text(w, &mut t); let y = self.state_syls(si);
            // A word that is typed only in part has more characters than syllables: what is missing goes with the last.
            if Self::parts(w, &t, y.len()) == 1 { v.push((t, self.st[si as usize].end as usize)); continue; }
            let mut ch = t.chars(); for (k, s) in y.iter().enumerate() { v.push((if k + 1 < y.len() { ch.next().unwrap().into() } else { ch.as_str().into() }, s.2 as usize)); }
        }
        if v.len() < 2 { v.clear(); } v
    }
    /// How many pieces the word `w`, which is `t` and was typed in `syls` syllables, is divided into: one for each of these, but English, names and what has fewer characters than that stay whole.
    fn parts(w: u32, t: &str, syls: usize) -> usize { if syls < 2 || abroad(w).is_some() || w & (USER_BIT | LATIN) == LATIN || t.chars().count() < syls { 1 } else { syls } }
    /// The words of a candidate and the states they end in, unless it is not made of any.
    fn words_of(&self, r: &Ref) -> Option<Vec<(u32, u32)>> {
        let of = |&h: &u32| { let h = &self.hy[h as usize]; (h.word, h.state) };
        Some(match *r { Ref::Sentence(h) => self.chain(h).iter().map(of).collect(), Ref::Rival(i) => self.rivals.get(i).iter().map(of).collect(), Ref::Word { word, state } => vec![(word, state)], _ => return None })
    }
    /// The first `n` of the `pieces` of candidate `i` are right: they stay, and the keys behind them are open again.
    pub fn keep(&mut self, i: usize, n: usize) -> bool {
        let all = self.pieces(i); if n == 0 || n >= all.len() { return false; } let end = all[n - 1].1; let path = self.words_of(&self.cands[i].r).unwrap();
        let (mut segs, mut left): (Vec<Seg>, usize) = (vec![], n);
        for (w, si) in path {
            if left == 0 { break; } let s = self.seg(w, si); let k = Self::parts(w, &s.text, self.state_syls(si).len()); if left >= k { left -= k; segs.push(s); continue; }
            // Part of a word is a word itself, or as many as it has characters.
            let text: String = s.text.chars().take(left).collect(); let mut part = |text: String, key: &[u16]| { let sid = if key.is_empty() { None } else { self.d.find(key, &text) }; if sid.is_some() || key.len() < 2 { segs.push(Seg { text, key: key.to_vec(), sid: sid.unwrap_or(NONE), lm: sid.map_or(LM_NONE, |w| self.d.lm_of(w).0), ja: false }); true } else { false } };
            let key = &s.key[..left.min(s.key.len())]; if key.len() < left || !part(text.clone(), key) { for (k, c) in text.chars().enumerate() { part(c.into(), key.get(k..k + 1).unwrap_or(&[])); } } left = 0;
        }
        self.edit = None; self.drawn = None; self.runs.clear(); self.alts.clear(); self.manual = true; self.offers.clear(); let (used, slid) = self.use_up(end);
        self.fixed.push(Fixed { text: segs.iter().map(|s| s.text.as_str()).collect(), input: used, slid, segs, lacks: 0.0, auto: false }); self.reset_lattice(); self.refresh(); true
    }

    /// The Japanese was wanted, or it stood in front of the Chinese and was not.
    fn note_taste(&mut self, i: usize, c: &Cand) {
        if !self.learn || self.japan.is_none() { return; }
        let typed = |s: &State| japan::canon(&String::from_utf8_lossy(&self.input[s.start as usize..s.end as usize]));
        let mut yes: Vec<Pick> = vec![]; let mut no: Vec<Pick> = vec![];
        if let Ref::Ja(k) = c.r { yes = self.ja[k as usize].picks.clone(); }
        let r = match c.r { Ref::Ja(k) => self.ja[k as usize].of, r => Some(r) };
        let mut own = |word: u32, state: u32| if abroad(word).is_some() { let mut form = String::new(); self.word_text(word, &mut form); yes.push(Pick { key: typed(&self.st[state as usize]), form, from: 0 }); true } else { false };
        let named = match r { Some(Ref::Word { word, state }) => own(word, state), Some(Ref::Sentence(h)) => { let mut any = false; for x in self.chain(h) { let h = self.hy[x as usize]; any |= own(h.word, h.state); } any } Some(Ref::Rival(i)) => { let mut any = false; for &x in self.rivals.get(i) { let h = self.hy[x as usize]; any |= own(h.word, h.state); } any } _ => false };
        for a in &self.cands[..i] { match a.r {
            Ref::Ja(k) if self.ja[k as usize].of == Some(c.r) => { no = self.ja[k as usize].picks.clone(); }
            Ref::Word { word, state } if !named && a.consumed == c.consumed && abroad(word).is_some() => no.push(Pick { key: typed(&self.st[state as usize]), form: String::new(), from: 0 }),
            Ref::Sentence(h) if !named && a.consumed == c.consumed => if let [x] = self.chain(h)[..] { let h = self.hy[x as usize]; if abroad(h.word).is_some() { no.push(Pick { key: typed(&self.st[h.state as usize]), form: String::new(), from: 0 }); } },
            _ => {}
        } }
        // 堂吉诃德 and 唐吉诃德 both lead to ドンキ, which is only there once: whichever is chosen, it was preferred to that.
        if let (true, false, Some(jp)) = (no.is_empty(), named || matches!(c.r, Ref::Ja(_)), self.japan()) { let mut t = String::new(); self.ref_text(&c.r, &mut t);
            if let Some((p, _)) = self.abroad_for(&jp, &t).filter(|x| x.1 > 0) { no.extend(p.into_iter().find(|p| self.cands[..i].iter().any(|a| a.consumed == c.consumed && matches!(a.r, Ref::Ja(k) if self.ja[k as usize].text == p.form)))); } }
        // KFC and not ケンタッキー for the very same letters in a sentence.
        let path = |r: &Ref| match *r { Ref::Sentence(h) => self.chain(h), Ref::Rival(i) => self.rivals.get(i).to_vec(), _ => vec![] };
        for x in r.iter().flat_map(&path) { let h = self.hy[x as usize]; if h.word & (USER_BIT | LATIN) != LATIN { continue; } let s = self.st[h.state as usize];
            if self.cands[..i].iter().flat_map(|a| path(&a.r)).any(|y| { let o = self.hy[y as usize]; let t = self.st[o.state as usize]; abroad(o.word).is_some() && (t.start, t.end) == (s.start, s.end) }) { no.push(Pick { key: typed(&s), form: String::new(), from: 0 }); } }
        no.dedup_by(|a, b| a.key == b.key);
        for p in yes { self.taste.choose(&p.key, Some(&p.form), p.from); } for p in no { self.taste.choose(&p.key, None, p.from); }
    }

    /// English was wanted for these letters, or it stood in front of what was.
    fn note_english(&mut self, i: usize, c: &Cand) {
        if !self.learn || !self.py.scheme().is_latin() { return; }
        let text = |r: &Ref| match *r { Ref::Text(t) => Some(&self.extra[t as usize]).filter(|t| english(t)), _ => None };
        let path = match c.r { Ref::Sentence(h) => self.chain(h), Ref::Rival(i) => self.rivals.get(i).to_vec(), _ => vec![] };
        let yes: Vec<(Vec<u8>, String)> = match text(&c.r) { Some(t) => vec![(self.input.clone(), t.clone())], None => path.into_iter().map(|h| self.hy[h as usize]).filter(|h| h.word & (USER_BIT | LATIN) == LATIN && h.word != NONE).map(|h| { let s = self.st[h.state as usize]; (self.input[s.start as usize..s.end as usize].to_vec(), self.english(h.word).to_string()) }).collect() };
        // Only what stands in front because of that, or before everything else, was turned down.
        let liked = self.liked_english(&self.input).filter(|x| x.1 > 0).map(|x| x.0);
        let no = yes.is_empty() && self.cands[..i].iter().enumerate().any(|(k, a)| text(&a.r).is_some_and(|t| k == 0 || liked == Some(t)));
        for (k, t) in yes { self.taste.choose_english(&k, Some(&t)); } if no { self.taste.choose_english(&self.input, None); }
    }
    /// The English word that was chosen for the letters `k` and how often, less than 0 if something else was. One that is never to be suggested again counts as not chosen.
    pub fn liked_english(&self, k: &[u8]) -> Option<(&str, i8)> { self.taste.english(k).filter(|x| x.1 <= 0 || !self.user.is_blocked(x.0)) }
    /// The English word that was chosen for these letters before goes to place `at`, wherever it is now.
    pub fn lead_english(&mut self, at: usize, t: String) {
        let at = at.min(self.cands.len()); let old = (0..self.cands.len().min(LOOK)).find(|&i| self.text(i).as_deref() == Some(&t));
        match old { Some(i) if i <= at => {} Some(i) => self.cands[at..=i].rotate_right(1), None => { self.extra.push(t); self.cands.insert(at, Cand::new(Ref::Text(self.extra.len() as u32 - 1), self.input.len() as u16, 0.0)); } }
    }

    /// The English word in front was turned down for these letters: it lets something else go first.
    pub fn hold_english(&mut self) { if self.cands.len() > 1 && matches!(self.cands[0].r, Ref::Text(t) if english(&self.extra[t as usize])) { self.cands.swap(0, 1); } }

    /// `sizes`: how many characters each of `segs` takes up in the text, and how many uses it lacked to come first.
    fn finish(&mut self, segs: Vec<Seg>, sizes: Vec<(usize, f32)>, picked: usize) {
        let pieces = segs.len(); let led = if pieces > 1 { segs[pieces - 2].lm } else { self.ctx.0 };
        if !self.learn { for &(n, _) in &sizes { self.user.say(n); } }
        if self.learn {
            let mut prev = self.ctx.1;
            for (s, &(n, lacks)) in segs.iter().zip(&sizes) {
                self.user.say(n);
                if s.key.is_empty() { prev = NONE; continue; }
                // Going past the first candidate is a correction: weigh it so it leads next time.
                let w = if picked > 0 && pieces <= 2 { 4.0 } else { 1.0f32 }.max(lacks.min(MOST_USES));
                prev = self.user.observe(prev, &s.key, &s.text, s.sid, w);
            }
            let syl: usize = segs.iter().map(|s| s.key.len()).sum();
            if pieces >= 2 && syl <= 8 && self.manual && segs.iter().all(|s| !s.key.is_empty() && !s.ja) { self.learn_phrase(&segs); }
            if let (1, Some(l)) = (pieces, self.last_seg.take()) {
                let s = &segs[0];
                if !s.key.is_empty() && !l.ja && !s.ja && l.key.len() + s.key.len() <= 4 && (l.key.len() == 1 || s.key.len() == 1) {
                    let (a, b) = (self.user_idx(&l), self.user_idx(s));
                    if a != NONE && b != NONE && self.user.nexts(a).iter().any(|x| x.0 == b && x.1 >= 1.9) { self.learn_phrase(&[l, s.clone()]); }
                }
            }
            self.led = led; self.ctx = segs.last().map_or((LM_BOS, NONE), |s| (s.lm, self.user_idx(s)));
        } else { self.led = led; self.ctx = segs.last().map_or((LM_BOS, NONE), |s| (s.lm, NONE)); }
        self.last_seg = segs.last().cloned();
        for s in &segs { if s.key.is_empty() { self.said.clear(); } else { self.said.push(s.text.encode_utf16().collect()); } } let k = self.said.len().saturating_sub(SAID); self.said.drain(..k);
        if self.user.needs_compaction() { self.user.compact(); self.ctx.1 = self.last_seg.as_ref().map_or(NONE, |s| self.user_idx(s)); }
        self.clear(); if self.predict { self.predictions(); }
    }
    fn learn_phrase(&mut self, segs: &[Seg]) {
        let key: Vec<u16> = segs.iter().flat_map(|s| s.key.iter().copied()).collect(); let text: String = segs.iter().map(|s| s.text.as_str()).collect();
        let sid = self.d.find(&key, &text).unwrap_or(NONE); self.user.observe(NONE, &key, &text, sid, 2.0);
    }
    /// Punctuation or other text went in: sentence start for the model.
    pub fn committed_other(&mut self) { self.sounds.drop(); self.user.settle(); self.ctx = (LM_BOS, NONE); self.led = LM_NONE; self.last_seg = None; self.said.clear(); self.clear(); }
    /// The user deleted `n` characters in front of the cursor, right after what was committed last.
    pub fn erased(&mut self, n: usize) { self.sounds.erased(); self.user.unsay(n); self.ctx = (LM_BOS, NONE); self.led = LM_NONE; self.last_seg = None; self.said.clear(); self.clear(); }
    /// The cursor came to stand after `before`, which this engine may never have seen: go on from the word it ends with.
    pub fn set_context(&mut self, before: &str) {
        if self.is_composing() { return; } self.forget_context();
        let t: Vec<u16> = before.encode_utf16().collect(); let n = t.iter().rev().take(5).take_while(|c| (0x3400..0xa000).contains(*c)).count();
        let t = &t[t.len() - n..];
        // Letters, kana and digits cut the text, as they do where the words were counted: 岁 and 个 are likely after a number, and nowhere less than where a sentence begins.
        if let Some(c) = before.chars().next_back().filter(|c| n == 0 && c.is_alphanumeric()) { self.led = LM_NONE; self.ctx = (if c.is_numeric() { self.d.digit() } else { LM_NONE }, NONE); self.reset_lattice(); return; }
        let Some((w, k)) = (0..n).find_map(|k| Some((self.d.word_for(&t[k..])?, k))) else { return };
        // The beginning of a word need not be one: 新干 is only ever followed by 线.
        let read: Vec<Vec<u16>> = t.iter().map(|&c| self.d.readings(c)).collect(); let from = (0..k).find(|&i| self.d.has_longer(&t[i..], &read[i..].iter().collect::<Vec<_>>(), 0.0));
        self.led = (0..k).find_map(|i| self.d.word_for(&t[i..k])).map_or(LM_NONE, |w| self.d.lm_of(w).0);
        let s = self.predicted_seg(w); self.ctx = (s.lm, self.user_idx(&s)); self.said = from.map(|i| t[i..k].to_vec()).into_iter().chain([t[k..].to_vec()]).collect(); self.reset_lattice();
    }
    /// Remove a candidate for good.
    pub fn forget(&mut self, i: usize) { if let Some(t) = self.text(i) { self.user.forget(&t); self.taste.drop_english(&t); self.ctx.1 = NONE; self.last_seg = None; let inp = std::mem::take(&mut self.input); self.edit = None; if self.fixed.is_empty() { let slid = std::mem::take(&mut self.slid); self.clear(); self.slid = slid; self.input = inp; self.refresh(); } else { self.input = inp; self.reset_lattice(); self.refresh(); } } }

    fn predictions(&mut self) {
        let (lm, u) = self.ctx; let mut v: Vec<(f32, u32)> = vec![];
        if u != NONE { for (w, c) in self.user.nexts(u).into_iter().take(8) { let sid = self.user.word(w).sid; v.push((-3.0 - c.ln_1p(), if sid != NONE { sid } else { w | USER_BIT })); } }
        if lm != LM_BOS && lm != LM_NONE && lm != self.d.digit() {
            let r = self.d.row(lm); let mut top: Vec<(u32, u32)> = r.e.iter().map(|&e| (e & 0xfff, e >> 12)).collect();
            let k = 24.min(top.len()); if k > 0 { top.select_nth_unstable(k - 1); top.truncate(k); }
            v.extend(top.into_iter().filter(|t| t.1 != LM_BOS).map(|(c, l)| (c as f32 * crate::zhdict::BI_STEP, self.d.word_of_lm(l))));
        }
        for &(_, w, p) in &self.follow.words { if p > 0.004 { match v.iter_mut().find(|x| x.1 == w) { Some(x) => x.0 = more(x.0, p), None => v.push((-p.ln(), w)) } } }
        v.sort_by(|a, b| a.0.total_cmp(&b.0));
        let mut seen = std::collections::HashSet::new();
        for (c, w) in v { if self.cands.len() >= 20 || !seen.insert(w) || self.user.has_blocked() && { let mut t = String::new(); self.word_text(w, &mut t); self.user.is_blocked(&t) } { continue; } self.cands.push(Cand::new(Ref::Predict(w), 0, c)); }
        self.ja.clear(); self.seen.clear(); self.add_japanese();
    }
    fn predicted_seg(&self, w: u32) -> Seg {
        let mut text = String::new(); self.word_text(w, &mut text);
        if w & USER_BIT != 0 { return Seg { text, key: self.user.word(w & !USER_BIT).key.to_vec(), sid: NONE, lm: LM_NONE, ja: false }; }
        let key = { let u = self.user.by_sid(w); if u != NONE { self.user.word(u).key.to_vec() } else { self.d.key_of(w) } };
        Seg { text, key, sid: w, lm: self.d.lm_of(w).0, ja: false }
    }
}

/// Cost of an event with another way to happen, of probability `p`.
#[inline] fn more(cost: f32, p: f32) -> f32 { -((-cost).exp() + p).ln() }

/// What was typed, without the marks between syllables.
fn letters(keys: &[u8]) -> String { keys.iter().filter(|c| **c != b'\'').map(|&c| zhuyin::show(c)).collect() }

/// How many characters every word of `f` takes up in its text. Where that says something else than the words, because it is written
/// the Japanese way, everything between those that are still there counts for the last of them.
fn sizes(f: &Fixed) -> Vec<usize> {
    let mut v = vec![0; f.segs.len()]; let mut t = f.text.as_str(); let (mut a, mut b) = (0, v.len());
    while a < b { let Some(r) = t.strip_prefix(f.segs[a].text.as_str()) else { break }; v[a] = f.segs[a].text.chars().count(); t = r; a += 1; }
    while a < b { let Some(r) = t.strip_suffix(f.segs[b - 1].text.as_str()) else { break }; b -= 1; v[b] = f.segs[b].text.chars().count(); t = r; }
    if a < b { v[b - 1] = t.chars().count(); } v
}

pub fn syllable(id: u16) -> &'static str { SYL[id as usize] }

#[cfg(feature = "prof")] pub static mut PROF: (u64, u64, u64, u64, u64) = (0, 0, 0, 0, 0);
