//! The hashing embedder and MinHash, timed: `cargo bench -p aive-memory --bench utf8_hash`. Reports the median over
//! timed batches, as ns per call and as input throughput. The corpus mixes ASCII prose, identifiers, accents and CJK.

use aive_memory::consolidate::minhash;
use aive_memory::recall::embedder::BuiltInTextEmbedder;
use std::hint::black_box;
use std::time::Instant;

fn corpus() -> Vec<String> {
    let base = [
        "The sync worker retries failed uploads with exponential backoff and jitter",
        "SQLWorkflowPersistence store_path resolves relative to the project root",
        "Der schnelle braune Fuchs springt über den faulen Hund, naïve café résumé",
        "記憶の銀行は各実行ごとに作られ、プロジェクトのバンクに統合される",
        "unrelated note about compose gradle sqlite oauth release candidates",
        "Embeddings of running, runs and ran meet at one stem; stopped and stopping too",
    ];
    (0..120)
        .map(|i| {
            format!(
                "{} #{i} {}",
                base[i % base.len()],
                base[(i * 7 + 3) % base.len()]
            )
        })
        .collect()
}

fn median(mut samples: Vec<f64>) -> f64 {
    samples.sort_by(|a, b| a.total_cmp(b));
    samples[samples.len() / 2]
}

fn bench(name: &str, bytes: usize, mut run: impl FnMut()) {
    run();
    let mut samples = Vec::new();
    for _ in 0..15 {
        let start = Instant::now();
        for _ in 0..5 {
            run();
        }
        samples.push(start.elapsed().as_nanos() as f64 / 5.0);
    }
    let ns = median(samples);
    println!(
        "{name}: median {ns:.0} ns/op, {:.1} MB/s",
        bytes as f64 / ns * 1e3
    );
}

fn main() {
    let texts = corpus();
    let bytes: usize = texts.iter().map(|t| t.len()).sum();
    let plain = BuiltInTextEmbedder::new(384);
    bench("embedder 384, 120 texts (per pass)", bytes, || {
        for t in &texts {
            black_box(plain.embed_one(black_box(t)));
        }
    });
    let with_concepts = BuiltInTextEmbedder::with_concepts(384, |w| vec![w.len() as i32, 7]);
    bench(
        "embedder 384 + concepts, 120 texts (per pass)",
        bytes,
        || {
            for t in &texts {
                black_box(with_concepts.embed_one(black_box(t)));
            }
        },
    );
    let rows: Vec<(String, String)> = texts
        .iter()
        .enumerate()
        .map(|(i, t)| (format!("id{i}"), t.clone()))
        .collect();
    bench("minhash candidates, 120 texts (per call)", bytes, || {
        black_box(minhash::candidates(black_box(&rows)));
    });
}
