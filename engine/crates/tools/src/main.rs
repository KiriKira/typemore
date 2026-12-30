mod lm;
mod ngram;
mod classes;
mod build_lm;
mod build_en;
mod build_ja;
mod build_zh;
mod build_jp;
mod clean;
mod eval;
mod real;
fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let r: Vec<&str> = a.iter().map(|s| s.as_str()).collect();
    match r.as_slice() {
        ["lm", lex, t2s, out, corpora @ ..] => lm::train(lex, t2s, out, corpora),
        ["count-zh", bin, t2s, out, avoid, files @ ..] => ngram::count(bin, t2s, out, avoid, files),
        ["lm-zh", bin, counts, out, corpora @ ..] => build_lm::build(bin, counts, out, corpora),
        ["build-zh", lex, counts, bigrams, emoji, out, pack] => build_zh::build(lex, counts, bigrams, emoji, out, Some(pack), None),
        ["build-hant", lex, counts, bigrams, emoji, fold, out] => build_zh::build(lex, counts, bigrams, emoji, out, None, Some(fold)),
        ["clean-hant", bin, list, out] => clean::hant(bin, list, out),
        ["build-jp", tsv, zh, out] => build_jp::build(tsv, zh, out),
        ["build-ja", dir, out] => build_ja::build(dir, out),
        ["show-ja", bin, inputs @ ..] => eval::show_ja(bin, inputs),
        ["build-en", aosp, corpus, out, extra @ ..] => build_en::build(aosp, corpus, extra, out),
        ["show-en", bin, inputs @ ..] => eval::show_en(bin, inputs),
        ["eval-glide", dir, test, hand] => eval::glide(dir, test, hand),
        ["eval-real", dir, test] => real::english(dir, test),
        ["eval-real-zh", dir, test] => real::chinese(dir, test),
        ["read-real-zh", dir, test] => real::readings(dir, test),
        ["draw", test, hand] => eval::draw(test, hand),
        ["letters", test] => real::letters(test),
        ["eval-zh", bin, test, scheme] => eval::zh(bin, test, scheme),
        ["eval-learn", bin, test, scheme, max] => eval::learn(bin, test, scheme, max.parse().unwrap()),
        ["eval-tap", bin, test, sigma, tol] => eval::tap(bin, test, sigma.parse().unwrap(), tol.parse().unwrap()),
        ["eval-tap-en", dir, test, sigma, base] => eval::tap_en(dir, test, sigma.parse().unwrap(), base.parse().unwrap()),
        ["eval-pieces", bin, test, max] => eval::pieces(bin, test, max.parse().unwrap()),
        ["show-after", bin, inputs @ ..] => eval::show_after(bin, inputs),
        ["import", dicts, files @ ..] => eval::import(dicts, files),
        ["show-zh", bin, inputs @ ..] => eval::show(bin, inputs),
        _ => { eprintln!("usage: typemore-tools lm LEX T2S OUT_PREFIX file:weight...\n       typemore-tools build-zh LEX COUNTS BIGRAMS EMOJI OUT PACK_OUT\n       typemore-tools count-zh ZH.BIN T2S OUT AVOID FILE[:d]...\n       typemore-tools lm-zh ZH.BIN COUNTS OUT NAME:WEIGHT...\n       typemore-tools build-hant LEX COUNTS BIGRAMS EMOJI FOLD OUT\n       typemore-tools clean-hant BIN LIST OUT"); std::process::exit(2) }
    }
}
