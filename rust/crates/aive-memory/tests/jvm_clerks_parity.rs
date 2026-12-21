//! The programmatic clerks of `ProgrammaticMemoryClerks.kt` (summary, category, condensation) and the `MemorySynthesis.kt` behind them,
//! against the real Kotlin jar driven from Java (`scripts/gen-jvm-memory-clerks-fixture.java`), WordNet not loaded. The extractive summary and
//! its trimming, the category lexicon (scores as `f64` bits, evidence in Java's `HashMap` order), the text similarity (`f32` bits), the
//! condensation, and the three clerks end to end (every node and edge, order and bits included, or Kotlin's `IllegalArgumentException`).

use std::collections::{BTreeMap, HashMap};

use aive_memory::consolidate::clerks::{
    classify_packet, condense_packet, summarize_packet, MutationBatch, Stage, WorkItem, WorkPacket,
};
use aive_memory::consolidate::kt::len16;
use aive_memory::consolidate::model::Node;
use aive_memory::consolidate::salience;
use aive_memory::consolidate::synthesis::{
    condense, summarize, text_similarity, trim_summary, CategoryLexicon, CondenseItem,
};

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn list(s: &str) -> Vec<String> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(dec).collect()
    }
}

fn plain(s: &str) -> Vec<String> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(str::to_string).collect()
    }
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

fn stage(name: &str) -> Stage {
    match name {
        "Summaries" => Stage::Summaries,
        "Categories" => Stage::Categories,
        "Condensation" => Stage::Condensation,
        other => panic!("unknown stage {other}"),
    }
}

fn f32_bits(s: &str) -> String {
    f32::from_bits(s.parse::<i32>().unwrap() as u32).to_string()
}

/// A batch in the fixture's own encoding, so a mismatch prints both sides.
fn encode(batch: &MutationBatch) -> String {
    fn bits(f: f32) -> String {
        (f.to_bits() as i32).to_string()
    }
    fn hex(s: &str) -> String {
        format!(
            "h{}",
            s.bytes().map(|b| format!("{b:02x}")).collect::<String>()
        )
    }
    fn hs(xs: &[String]) -> String {
        if xs.is_empty() {
            "-".into()
        } else {
            xs.iter().map(|x| hex(x)).collect::<Vec<_>>().join(",")
        }
    }
    fn meta(m: &BTreeMap<String, String>) -> String {
        if m.is_empty() {
            "-".into()
        } else {
            m.iter()
                .map(|(k, v)| format!("{}={}", hex(k), hex(v)))
                .collect::<Vec<_>>()
                .join(",")
        }
    }
    fn node(n: &Node) -> String {
        [
            hex(&n.id),
            n.kind.name().to_string(),
            hex(&n.text),
            hs(&n.source_episode_ids),
            hs(&n.source_section_ids),
            bits(n.salience),
            bits(n.confidence),
            n.created_at.to_string(),
            meta(&n.metadata),
        ]
        .join(";")
    }
    let nodes = if batch.nodes_to_add.is_empty() {
        "-".to_string()
    } else {
        batch
            .nodes_to_add
            .iter()
            .map(node)
            .collect::<Vec<_>>()
            .join("|")
    };
    let edges = if batch.edges_to_add.is_empty() {
        "-".to_string()
    } else {
        batch
            .edges_to_add
            .iter()
            .map(|e| {
                [
                    hex(&e.id),
                    hex(&e.from),
                    hex(&e.to),
                    format!("{:?}", e.relation),
                    bits(e.weight),
                    e.created_at.to_string(),
                    meta(&e.metadata),
                ]
                .join(";")
            })
            .collect::<Vec<_>>()
            .join("|")
    };
    format!("{nodes} {edges}")
}

fn run(case: &str, input: &str, expected: &str) -> Result<(), String> {
    let w: Vec<&str> = input.split(' ').collect();
    let got = match w[0] {
        "SUM" => {
            let max: usize = w[1].parse().unwrap();
            let sentences = list(w[2]);
            let support: HashMap<String, usize> = if w[3] == "-" {
                HashMap::new()
            } else {
                w[3].split(',')
                    .map(|p| {
                        let (s, n) = p.split_once(':').unwrap();
                        (dec(s), n.parse().unwrap())
                    })
                    .collect()
            };
            match summarize(&sentences, &support, max) {
                None => "N".to_string(),
                Some(e) => format!(
                    "{} {}",
                    encode_str(&e.text),
                    if e.sentences.is_empty() {
                        "-".into()
                    } else {
                        e.sentences
                            .iter()
                            .map(|s| encode_str(s))
                            .collect::<Vec<_>>()
                            .join(",")
                    }
                ),
            }
        }
        "TRIM" => encode_str(&trim_summary(&dec(w[2]), w[1].parse().unwrap())),
        "CAT" => {
            let hits = CategoryLexicon::new(None).classify(&dec(w[1]));
            if hits.is_empty() {
                "-".into()
            } else {
                hits.iter()
                    .map(|h| {
                        format!(
                            "{}:{}:{}",
                            encode_str(h.category),
                            h.score.to_bits() as i64,
                            if h.evidence.is_empty() {
                                "-".into()
                            } else {
                                h.evidence
                                    .iter()
                                    .map(|s| encode_str(s))
                                    .collect::<Vec<_>>()
                                    .join(",")
                            }
                        )
                    })
                    .collect::<Vec<_>>()
                    .join("|")
            }
        }
        "SIM" => {
            let idf = salience::idf(&list(w[3]));
            let f = text_similarity(&dec(w[1]), &dec(w[2]), &idf);
            (f.to_bits() as i32).to_string()
        }
        "COND" => {
            let members: Vec<(String, String)> = w[1]
                .split(',')
                .map(|p| {
                    let (k, t) = p.split_once(':').unwrap();
                    (dec(k), dec(t))
                })
                .collect();
            let r = condense(
                &members
                    .iter()
                    .map(|(k, t)| CondenseItem { kind: k, text: t })
                    .collect::<Vec<_>>(),
            );
            format!(
                "{} {} {}",
                encode_str(&r.text),
                r.representative,
                if r.appended_from.is_empty() {
                    "-".to_string()
                } else {
                    r.appended_from
                        .iter()
                        .map(usize::to_string)
                        .collect::<Vec<_>>()
                        .join(",")
                }
            )
        }
        "CLERK" => {
            let packet = WorkPacket {
                queue_id: dec(w[2]),
                episode_id: dec(w[3]),
                stage: stage(w[4]),
                packet_key: dec(w[5]),
                items: items(w[7]),
                neighborhood: items(w[8]),
                instruction: "do it".into(),
            };
            let now: i64 = w[6].parse().unwrap();
            let result = match w[1] {
                "SummarySynthesizer" => summarize_packet(&packet, now),
                "CategoryClassifier" => classify_packet(&packet, now, None),
                "CondensationRewriter" => condense_packet(&packet, now, None),
                other => panic!("unknown role {other}"),
            };
            match result {
                Ok(batch) => encode(&batch),
                Err(_) => "ERR".to_string(),
            }
        }
        other => panic!("unknown case {other}"),
    };
    // Compare floats as numbers in the failure message only.
    if got == expected {
        Ok(())
    } else {
        let _ = (plain, f32_bits, len16);
        let at = got
            .bytes()
            .zip(expected.bytes())
            .position(|(a, b)| a != b)
            .unwrap_or(got.len().min(expected.len()));
        let from = at.saturating_sub(120);
        let view = |s: &str| s.chars().skip(from).take(300).collect::<String>();
        Err(format!(
            "{case} ({}) differs at byte {at}\n  kotlin: ...{}\n  rust:   ...{}",
            w[0],
            view(expected),
            view(&got)
        ))
    }
}

fn encode_str(s: &str) -> String {
    format!(
        "h{}",
        s.bytes().map(|b| format!("{b:02x}")).collect::<String>()
    )
}

#[test]
fn the_clerks_match_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_clerks_fixture.txt");
    // A `# de-Java'd: was <old>` line before a case marks an output that intentionally differs from the Kotlin jar's
    // (`docs/RUST-DE-JAVA.md`): the expected line after it is the new one.
    let mut lines = fixture.lines().filter(|l| !l.starts_with('#'));
    let mut count = 0usize;
    let mut failures = Vec::new();
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("I ").expect("an input line");
        let output = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        count += 1;
        if let Err(message) = run(&format!("case {count}"), input, output) {
            failures.push(message);
        }
    }
    assert!(count > 800, "the fixture has {count} cases");
    assert!(
        failures.is_empty(),
        "{} of {count} cases differ from Kotlin; first:\n{}",
        failures.len(),
        failures
            .iter()
            .take(3)
            .map(|f| f.chars().take(2000).collect::<String>())
            .collect::<Vec<_>>()
            .join("\n")
    );
}
