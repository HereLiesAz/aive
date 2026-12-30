//! `ModelTextEmbedder` (`memory/ModelTextEmbedder.kt`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-model-embedder-fixture.java`): 300 scenarios of two to seven embed calls over a scripted model (right width, wrong
//! count, a width that changes, an exception) with `BuiltInTextEmbedder(64)` behind it, and a retry of 0 ms or an hour. After every call: the space
//! (`id`, `version`, `dimension`), whether the model answers, how many times it was asked (blank texts are never sent) and every vector's bits.
//! Then the wrapper's clock: a failed model is tried again only after `retry_after`.

use std::collections::BTreeMap;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use aive_memory::recall::embedder::BuiltInTextEmbedder;
use aive_memory::recall::minilm::{normalize, pool_embeddings};
use aive_memory::recall::model_embedder::{Clock, EmbedModel, ModelTextEmbedder};
use aive_memory::recall::vectors::TextEmbedder;

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

/// Java's `String.hashCode`: the scripted model of the generator is made from it.
fn java_hash(text: &str) -> i32 {
    text.encode_utf16().fold(0i32, |hash, unit| {
        hash.wrapping_mul(31).wrapping_add(i32::from(unit))
    })
}

fn model_value(text: &str, j: usize) -> f32 {
    (((java_hash(text).wrapping_mul(31).wrapping_add(j as i32)) % 17) - 8) as f32 / 4.0
}

/// The generator's scripted model.
fn scripted(mode: Arc<Mutex<String>>, calls: Arc<AtomicUsize>) -> EmbedModel {
    let width_uses = Arc::new(AtomicUsize::new(0));
    Box::new(move |asked: &[String]| {
        calls.fetch_add(1, Ordering::SeqCst);
        let mode = mode.lock().unwrap().clone();
        if mode == "throw" {
            return Err("model down".into());
        }
        let mut d = mode.strip_prefix("ok").map_or(8, |w| w.parse().unwrap());
        if mode == "width" {
            d = 8 + width_uses.fetch_add(1, Ordering::SeqCst);
        }
        let count = if mode == "count" {
            asked.len().saturating_sub(1)
        } else {
            asked.len()
        };
        Ok((0..count)
            .map(|i| (0..d).map(|j| model_value(&asked[i], j)).collect())
            .collect())
    })
}

fn vectors_text(vectors: &[Vec<f32>]) -> String {
    if vectors.is_empty() {
        return "-".into();
    }
    vectors
        .iter()
        .map(|v| {
            if v.is_empty() {
                "e".to_string()
            } else {
                v.iter()
                    .map(|x| (x.to_bits() as i32).to_string())
                    .collect::<Vec<_>>()
                    .join(",")
            }
        })
        .collect::<Vec<_>>()
        .join("|")
}

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    let retry = w[1] == "R";
    let mode = Arc::new(Mutex::new("ok8".to_string()));
    let calls = Arc::new(AtomicUsize::new(0));
    let embedder = ModelTextEmbedder::with_clock(
        "m1",
        scripted(mode.clone(), calls.clone()),
        Arc::new(BuiltInTextEmbedder::new(64)),
        if retry {
            Duration::ZERO
        } else {
            Duration::from_secs(3600)
        },
        Arc::new(aive_memory::recall::model_embedder::MonotonicClock::new()),
    );
    let mut results = Vec::new();
    for step in w[2].split(';') {
        let (behaviour, texts) = step.split_once(':').unwrap();
        *mode.lock().unwrap() = behaviour.to_string();
        let texts: Vec<String> = if texts == "-" {
            Vec::new()
        } else {
            texts
                .split(',')
                .map(|t| if t == "h" { String::new() } else { dec(t) })
                .collect()
        };
        let before = calls.load(Ordering::SeqCst);
        let vectors = embedder.embed(&texts);
        let space = embedder.space();
        let (head, dim) = space.rsplit_once('/').unwrap();
        let (id, version) = head.rsplit_once('@').unwrap();
        assert_eq!(embedder.id(), id);
        results.push(format!(
            "{id}/{version}/{dim}/{}/{}/{}",
            embedder.using_model(),
            calls.load(Ordering::SeqCst) - before,
            vectors_text(&vectors)
        ));
    }
    results.join(";")
}

#[test]
fn the_model_embedder_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_model_embedder_fixture.txt");
    // A line starting with `#` is a note (`de-Java'd: was ...`), not data.
    let mut lines = fixture.lines().filter(|l| !l.starts_with('#'));
    let (mut count, mut fell_back, mut failures) = (0usize, 0usize, Vec::new());
    let mut spaces: BTreeMap<String, usize> = BTreeMap::new();
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("S ").expect("a scenario line");
        let input = format!("S {input}");
        let expected = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        count += 1;
        let got = run(&input);
        for part in got.split(';') {
            let id = part.split('/').next().unwrap();
            *spaces.entry(id.to_string()).or_default() += 1;
            if id.starts_with("builtin") {
                fell_back += 1;
            }
        }
        if got != expected {
            failures.push(format!("{input}\n  kotlin: {expected}\n  rust:   {got}"));
        }
    }
    assert_eq!(count, 300);
    assert!(fell_back > 100 && spaces.len() == 2, "{spaces:?}");
    assert!(
        failures.is_empty(),
        "{} of {count} scenarios differ from Kotlin; first:\n{}",
        failures.len(),
        failures
            .iter()
            .take(2)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
}

struct Manual(Mutex<Duration>);

impl Clock for Manual {
    fn elapsed(&self) -> Duration {
        *self.0.lock().unwrap()
    }
}

#[test]
fn a_failed_model_is_tried_again_only_after_the_retry_time() {
    let clock = Arc::new(Manual(Mutex::new(Duration::ZERO)));
    let mode = Arc::new(Mutex::new("throw".to_string()));
    let calls = Arc::new(AtomicUsize::new(0));
    let embedder = ModelTextEmbedder::with_clock(
        "m1",
        scripted(mode.clone(), calls.clone()),
        Arc::new(BuiltInTextEmbedder::new(64)),
        Duration::from_secs(300),
        clock.clone(),
    );
    let texts = vec!["the gradle build failed".to_string()];
    assert_eq!(embedder.embed(&texts)[0].len(), 64);
    assert_eq!(
        (calls.load(Ordering::SeqCst), embedder.using_model()),
        (1, false)
    );
    // The model is back, but the minutes have not passed.
    *mode.lock().unwrap() = "ok8".into();
    *clock.0.lock().unwrap() = Duration::from_secs(299);
    assert_eq!(embedder.embed(&texts)[0].len(), 64);
    assert_eq!(calls.load(Ordering::SeqCst), 1);
    // Now they have: one installed mid-session is picked up, and the space changes with it.
    let before = embedder.space();
    *clock.0.lock().unwrap() = Duration::from_secs(300);
    assert_eq!(embedder.embed(&texts)[0].len(), 8);
    assert!(embedder.using_model());
    assert_ne!(embedder.space(), before);
    assert_eq!(embedder.space(), "model:m1@1/8");
}

#[test]
fn pooling_averages_the_masked_tokens_then_normalizes() {
    // One row, three tokens of width two, the last masked out: the mean of (3,4) and (3,4) is (3,4), whose unit vector is (0.6, 0.8).
    let values = [3.0, 4.0, 3.0, 4.0, 100.0, 100.0];
    let pooled = pool_embeddings(&values, &[1, 3, 2], &[1, 1, 0], 1, 3).unwrap();
    assert_eq!(pooled, vec![vec![0.6, 0.8]]);
    // A 2-D output is each row normalized; a zero row stays zero.
    let rows = pool_embeddings(&[0.0, 5.0, 0.0, 0.0], &[2, 2], &[1, 1, 1, 1], 2, 2).unwrap();
    assert_eq!(rows, vec![vec![0.0, 1.0], vec![0.0, 0.0]]);
    assert_eq!(normalize(&[0.0, 0.0]), vec![0.0, 0.0]);
    // The Kotlin errors.
    assert!(pool_embeddings(&values, &[2, 3, 2], &[1, 1, 0], 1, 3).is_err());
    assert!(pool_embeddings(&values, &[1, 4, 2], &[1, 1, 0], 1, 3).is_err());
    assert!(pool_embeddings(&values, &[1, 3, 2], &[0, 0, 0], 1, 3).is_err());
    assert!(pool_embeddings(&values, &[1], &[1], 1, 3).is_err());
}
