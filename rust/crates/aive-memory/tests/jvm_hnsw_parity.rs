//! The HNSW graph (`vector/HnswVectorIndex.kt`) against the real Kotlin jar driven from Java (`scripts/gen-jvm-memory-hnsw-fixture.java`): 400 indexes
//! (dimension, `m`, `efConstruction`, `efSearch`, seeds including a negative one) each run through upserts (new ids, replaced ids, near copies, zero
//! vectors), removals, filtered searches, compactions and `efSearch` changes; every search's ids and raw score bits, in order, and the size and dropped
//! count after each compaction and at the end. A different level draw, tie order or neighbour choice changes a link and so an answer.

use aive_memory::recall::hnsw::{HnswIndex, KotlinRandom};
use aive_memory::recall::vectors::VectorIndex;

fn bits(s: &str) -> f32 {
    f32::from_bits(s.parse::<i32>().unwrap() as u32)
}

fn vector(s: &str) -> Vec<f32> {
    s.split(',').map(bits).collect()
}

fn hits(found: Vec<aive_memory::recall::vectors::VectorHit>) -> String {
    if found.is_empty() {
        return "-".to_string();
    }
    found
        .iter()
        .map(|h| format!("{}:{}", h.id, h.score.to_bits() as i32))
        .collect::<Vec<_>>()
        .join(",")
}

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "HNSW");
    let dim: usize = w[1].parse().unwrap();
    let mut idx = HnswIndex::with_params(
        dim,
        w[2].parse().unwrap(),
        w[3].parse().unwrap(),
        w[4].parse().unwrap(),
        w[5].parse().unwrap(),
    );
    let mut outs = Vec::new();
    for op in w[6].split('/') {
        let p: Vec<&str> = op.split(':').collect();
        match p[0] {
            "U" => {
                idx.upsert(p[1], &vector(p[2]));
                outs.push("-".to_string());
            }
            "R" => outs.push(if idx.remove(p[1]) { "1" } else { "0" }.to_string()),
            "S" => {
                let k: usize = p[1].parse().unwrap();
                let every: i32 = p[2].parse().unwrap();
                let found = idx.search(&vector(p[3]), k, &|id| {
                    every == 0 || id[1..].parse::<i32>().unwrap() % every != 0
                });
                outs.push(hits(found));
            }
            "C" => {
                idx = idx.compact();
                outs.push(format!("{},{}", idx.size(), idx.deleted_count()));
            }
            "E" => {
                idx.ef_search = p[1].parse().unwrap();
                outs.push("-".to_string());
            }
            other => panic!("unknown op {other}"),
        }
    }
    format!(
        "{} ~ {},{}",
        outs.join("/"),
        idx.size(),
        idx.deleted_count()
    )
}

#[test]
fn the_hnsw_graph_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_hnsw_fixture.txt");
    let mut lines = fixture.lines();
    let (mut count, mut searched, mut failures) = (0usize, 0usize, Vec::new());
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("I ").expect("an input line");
        let expected = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        count += 1;
        searched += input.matches("/S:").count();
        let got = run(input);
        if got != expected {
            let at = got
                .bytes()
                .zip(expected.bytes())
                .position(|(a, b)| a != b)
                .unwrap_or(got.len().min(expected.len()));
            let view = |s: &str| {
                s.chars()
                    .skip(at.saturating_sub(100))
                    .take(300)
                    .collect::<String>()
            };
            failures.push(format!(
                "scenario {count} differs at byte {at}\n  kotlin: ...{}\n  rust:   ...{}",
                view(expected),
                view(&got)
            ));
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
    assert_eq!(count, 400);
    assert!(searched > 2_000, "only {searched} searches");
    println!("{count} indexes, {searched} searches, all identical");
}

#[test]
fn kotlin_random_draws_the_documented_xorwow_stream() {
    // Not a parity proof (the fixture is): a fixed seed is a fixed stream, in [0, 1).
    let mut a = KotlinRandom::new(42);
    let mut b = KotlinRandom::new(42);
    for _ in 0..1000 {
        let d = a.next_double();
        assert!((0.0..1.0).contains(&d));
        assert_eq!(d, b.next_double());
    }
}
