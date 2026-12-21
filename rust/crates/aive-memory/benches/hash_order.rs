//! Hot paths that once emulated `java.util.HashMap` iteration order: the hashing embedder and the category clerk's
//! `classify`. Std-only (`harness = false`); `cargo bench -p aive-memory --bench hash_order` prints the median ns per call.

use aive_memory::consolidate::synthesis::CategoryLexicon;
use aive_memory::recall::embedder::BuiltInTextEmbedder;
use std::hint::black_box;
use std::time::Instant;

const WORDS: [&str; 24] = [
    "memory",
    "recall",
    "bank",
    "embedder",
    "parseConfig",
    "snake_case_name",
    "workflow",
    "test",
    "build",
    "deploy",
    "security",
    "token",
    "review",
    "the",
    "and",
    "refactor",
    "documentation",
    "readme",
    "latency",
    "cache",
    "index",
    "vector",
    "clerk",
    "category",
];

fn text(words: usize, seed: usize) -> String {
    (0..words)
        .map(|i| WORDS[(i * 7 + seed * 13 + i / 5) % WORDS.len()])
        .collect::<Vec<_>>()
        .join(" ")
}

fn median_ns(rounds: usize, mut f: impl FnMut()) -> f64 {
    let mut samples: Vec<f64> = (0..rounds)
        .map(|_| {
            let t = Instant::now();
            f();
            t.elapsed().as_nanos() as f64
        })
        .collect();
    samples.sort_by(|a, b| a.total_cmp(b));
    samples[samples.len() / 2]
}

fn main() {
    let embedder = BuiltInTextEmbedder::new(256);
    let lexicon = CategoryLexicon::new(None);
    for words in [12usize, 120] {
        let texts: Vec<String> = (0..20).map(|s| text(words, s)).collect();
        let ns = median_ns(101, || {
            for t in &texts {
                black_box(embedder.embed_one(black_box(t)));
            }
        }) / texts.len() as f64;
        println!("embed_one   {words:>4} words: {ns:>10.0} ns/op (median)");
        let ns = median_ns(101, || {
            for t in &texts {
                black_box(lexicon.classify(black_box(t)));
            }
        }) / texts.len() as f64;
        println!("classify    {words:>4} words: {ns:>10.0} ns/op (median)");
    }
}
