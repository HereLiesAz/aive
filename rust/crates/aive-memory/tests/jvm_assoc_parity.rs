//! The association linker of `ProgrammaticMemoryClerks.kt` (`ProgrammaticAssociationLinker`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-assoc-fixture.java`), WordNet not loaded: tag links (sense, synonym, spelling), text links (tf-idf and trigrams),
//! MinHash/LSH candidate pairs for a large neighbourhood and the 96-edge budget, every edge's id, direction, `f32` bits and metadata.

use std::collections::BTreeMap;

use aive_memory::consolidate::clerks::{link_packet, Stage, WorkItem, WorkPacket};

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn hex(s: &str) -> String {
    format!(
        "h{}",
        s.bytes().map(|b| format!("{b:02x}")).collect::<String>()
    )
}

fn meta(s: &str) -> BTreeMap<String, String> {
    if s == "-" {
        return BTreeMap::new();
    }
    s.split(',')
        .map(|kv| {
            let (k, v) = kv.split_once('=').unwrap();
            (dec(k), dec(v))
        })
        .collect()
}

fn items(s: &str) -> Vec<WorkItem> {
    if s == "-" {
        return Vec::new();
    }
    s.split('|')
        .map(|item| {
            let f: Vec<&str> = item.split(';').collect();
            WorkItem {
                id: dec(f[0]),
                kind: dec(f[1]),
                text: dec(f[2]),
                metadata: meta(f[3]),
            }
        })
        .collect()
}

fn encode_meta(m: &BTreeMap<String, String>) -> String {
    if m.is_empty() {
        "-".into()
    } else {
        m.iter()
            .map(|(k, v)| format!("{}={}", hex(k), hex(v)))
            .collect::<Vec<_>>()
            .join(",")
    }
}

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "LINK");
    let packet = WorkPacket {
        queue_id: dec(w[1]),
        episode_id: dec(w[2]),
        stage: Stage::Associations,
        packet_key: dec(w[3]),
        items: items(w[5]),
        neighborhood: items(w[6]),
        instruction: "do it".into(),
    };
    let batch = match link_packet(&packet, w[4].parse().unwrap()) {
        Ok(b) => b,
        Err(_) => return "ERR".into(),
    };
    assert!(batch.nodes_to_add.is_empty() && batch.sections_to_add.is_empty());
    if batch.edges_to_add.is_empty() {
        return "-".into();
    }
    batch
        .edges_to_add
        .iter()
        .map(|e| {
            [
                hex(&e.id),
                hex(&e.from),
                hex(&e.to),
                format!("{:?}", e.relation),
                (e.weight.to_bits() as i32).to_string(),
                e.created_at.to_string(),
                encode_meta(&e.metadata),
            ]
            .join(";")
        })
        .collect::<Vec<_>>()
        .join("|")
}

#[test]
fn the_association_linker_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_assoc_fixture.txt");
    let mut lines = fixture.lines();
    let (mut count, mut linked, mut failures) = (0usize, 0usize, Vec::new());
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("I ").expect("an input line");
        let expected = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        count += 1;
        let got = run(input);
        if expected != "-" {
            linked += 1;
        }
        if got != expected {
            let at = got
                .bytes()
                .zip(expected.bytes())
                .position(|(a, b)| a != b)
                .unwrap_or(got.len().min(expected.len()));
            let view = |s: &str| {
                s.chars()
                    .skip(at.saturating_sub(80))
                    .take(240)
                    .collect::<String>()
            };
            failures.push(format!(
                "case {count} differs at byte {at}\n  kotlin: ...{}\n  rust:   ...{}",
                view(expected),
                view(&got)
            ));
        }
    }
    assert!(count >= 600, "the fixture has {count} cases");
    assert!(linked >= 300, "only {linked} cases link anything");
    assert!(
        failures.is_empty(),
        "{} of {count} cases differ from Kotlin; first:\n{}",
        failures.len(),
        failures
            .iter()
            .take(3)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
}
