//! The hashing embedder (`BuiltInTextEmbedder`, `vector/TextEmbedder.kt`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-embedder-fixture.java`): 700 texts (camelCase, snake_case, paths, stop words, one-letter words, accents, final sigma,
//! Japanese, supplementary-plane letters and emoji that make trigrams split a surrogate pair, texts of up to 120 words so the `HashMap` that orders
//! the words has resized) at dimensions 32 to 431, with and without a concept function; the id, the version and every component's bits.

use aive_memory::recall::embedder::BuiltInTextEmbedder;
use aive_memory::recall::vectors::TextEmbedder;

fn dec(h: &str) -> String {
    if h == "-" {
        return String::new();
    }
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

/// The generator's concept function: a pure function of `String.hashCode()`.
fn concepts(word: &str) -> Vec<i32> {
    let mut hc: i32 = 0;
    for unit in word.encode_utf16() {
        hc = hc.wrapping_mul(31).wrapping_add(unit as i32);
    }
    let len = (hc & 3) as usize;
    (0..len)
        .map(|k| (((hc as u32) >> (3 + 5 * k)) as i32) % 50)
        .collect()
}

#[test]
fn the_hashing_embedder_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_embedder_fixture.txt");
    let mut lines = fixture.lines();
    let (mut count, mut nonzero, mut failures) = (0usize, 0usize, Vec::new());
    while let Some(input) = lines.next() {
        let w: Vec<&str> = input.strip_prefix("I EMB ").unwrap().split(' ').collect();
        let expected = lines.next().and_then(|l| l.strip_prefix("O ")).unwrap();
        count += 1;
        let dim: usize = w[0].parse().unwrap();
        let embedder = if w[1] == "1" {
            BuiltInTextEmbedder::with_concepts(dim, concepts)
        } else {
            BuiltInTextEmbedder::new(dim)
        };
        let v = embedder.embed_one(&dec(w[2]));
        assert_eq!(embedder.embed(&[dec(w[2])])[0], v);
        let got = format!(
            "{} {} {}",
            embedder.id(),
            embedder.version(),
            v.iter()
                .map(|f| (f.to_bits() as i32).to_string())
                .collect::<Vec<_>>()
                .join(",")
        );
        if v.iter().any(|f| *f != 0.0) {
            nonzero += 1;
        }
        if got != expected {
            let at = got
                .bytes()
                .zip(expected.bytes())
                .position(|(a, b)| a != b)
                .unwrap_or(0);
            failures.push(format!(
                "case {count} ({}) differs at byte {at}\n  kotlin: ...{}\n  rust:   ...{}",
                dec(w[2]).chars().take(60).collect::<String>(),
                expected
                    .chars()
                    .skip(at.saturating_sub(40))
                    .take(120)
                    .collect::<String>(),
                got.chars()
                    .skip(at.saturating_sub(40))
                    .take(120)
                    .collect::<String>()
            ));
        }
    }
    assert!(
        failures.is_empty(),
        "{} of {count} differ\n{}",
        failures.len(),
        failures
            .iter()
            .take(5)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
    assert_eq!(count, 700);
    assert!(nonzero > 500);
    println!("{count} texts, {nonzero} non-empty, all bit-identical");
}
