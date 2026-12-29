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
fn the_hashing_embedder_writes_the_recorded_vectors() {
    let fixture = include_str!("data/jvm_memory_embedder_fixture.txt");
    // A `# de-Java'd: was <kotlin>` line before a case marks a vector that is no longer bit-identical to the Kotlin jar's
    // (the words are added first-seen, not in `java.util.HashMap` order; `docs/RUST-DE-JAVA.md`). The expected line after it is
    // the new one, and every component must still sit within single-precision rounding of the Kotlin one.
    let mut lines = fixture.lines();
    let (mut count, mut nonzero, mut failures, mut rewritten) =
        (0usize, 0usize, Vec::new(), 0usize);
    let mut utf8_changed = 0usize;
    // A `# de-Java'd (UTF-8): was <old>` line marks a vector whose features are now hashed over UTF-8 bytes and cut into whole
    // characters (non-ASCII text only; ASCII is bit-identical): it has the old width and a different value. Other `#` lines are notes.
    let mut was: Option<&str> = None;
    let mut was_utf16: Option<&str> = None;
    while let Some(input) = lines.next() {
        if let Some(old) = input.strip_prefix("# de-Java'd (UTF-8): was ") {
            was_utf16 = Some(old);
            continue;
        }
        if input.starts_with("# de-Java'd (") {
            continue;
        }
        if let Some(old) = input.strip_prefix("# de-Java'd: was ") {
            was = Some(old);
            continue;
        }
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
        if let Some(old) = was_utf16.take() {
            utf8_changed += 1;
            assert_ne!(old, got, "case {count}: marked changed but identical");
            assert_eq!(
                old.split(',').count(),
                got.split(',').count(),
                "case {count}: width"
            );
        } else if let Some(old) = was.take() {
            rewritten += 1;
            let old: Vec<f32> = old
                .split(' ')
                .nth(2)
                .unwrap()
                .split(',')
                .map(|b| f32::from_bits(b.parse::<i32>().unwrap() as u32))
                .collect();
            assert_eq!(old.len(), v.len(), "case {count}");
            let worst = old
                .iter()
                .zip(&v)
                .map(|(a, b)| (a - b).abs())
                .fold(0f32, f32::max);
            assert!(
                worst < 1e-5,
                "case {count}: de-Java'd vector is {worst} from Kotlin's"
            );
        }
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
    assert_eq!((rewritten, utf8_changed), (20, 429));
    assert!(nonzero > 500);
    println!("{count} texts, {nonzero} non-empty, all as recorded; {rewritten} were rounded and {utf8_changed} changed since the Kotlin jar");
}
