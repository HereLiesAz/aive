//! The lexical analyzer against the real Kotlin jar driven from Java (`scripts/gen-jvm-memory-lexical-features-fixture.java`): 600 texts'
//! features (kind, value, confidence within 2e-5, order), their terms (`memoryLexicalTerms`), and 1,500 pairs' strongest evidence
//! (`strongestMemoryLexicalPairEvidence`). Break tests: a changed text changes the evidence, and unrelated texts share none.

use aive_memory::consolidate::lexical::{
    lexical_features, lexical_terms, strongest_pair_evidence, FeatureKind, RuleBased,
};

const TOLERANCE: f32 = 2e-5;
const FIXTURE: &str = include_str!("data/jvm_memory_lexical_features_fixture.txt");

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

fn bits(s: &str) -> f32 {
    f32::from_bits(s.parse::<i32>().unwrap() as u32)
}

#[test]
fn texts_features_terms_and_pair_evidence_match_kotlin() {
    let (mut texts, mut pairs, mut some) = (0, 0, 0);
    for line in FIXTURE.lines() {
        let f: Vec<&str> = line.split(' ').collect();
        match f[0] {
            "T" => {
                let text = dec(f[1]);
                let want: Vec<(String, String, f32)> = if f[2] == "-" {
                    Vec::new()
                } else {
                    f[2].split(',')
                        .map(|x| {
                            let p: Vec<&str> = x.split(':').collect();
                            (p[0].to_string(), dec(p[1]), bits(p[2]))
                        })
                        .collect()
                };
                let got = lexical_features(&text);
                assert_eq!(got.len(), want.len(), "{text:?}");
                for (g, w) in got.iter().zip(&want) {
                    assert_eq!(format!("{:?}", g.kind), w.0, "{text:?}");
                    assert_eq!(g.value, w.1, "{text:?}");
                    assert!((g.confidence - w.2).abs() <= TOLERANCE, "{text:?}");
                }
                let terms: Vec<String> = if f[3] == "-" {
                    Vec::new()
                } else {
                    f[3].split(',').map(dec).collect()
                };
                assert_eq!(lexical_terms(&text), terms, "{text:?}");
                texts += 1;
            }
            "P" => {
                let (l, r) = (dec(f[1]), dec(f[2]));
                let got = strongest_pair_evidence(&l, &r, &RuleBased);
                if f[3] == "-" {
                    assert!(got.is_none(), "{l:?} / {r:?}: {got:?}");
                } else {
                    let p: Vec<&str> = f[3].split(':').collect();
                    let g = got.unwrap_or_else(|| panic!("{l:?} / {r:?}: expected evidence"));
                    assert_eq!(format!("{:?}", g.kind), p[0]);
                    assert_eq!(g.value, dec(p[1]));
                    assert!((g.weight - bits(p[2])).abs() <= TOLERANCE);
                    some += 1;
                }
                pairs += 1;
            }
            other => panic!("unknown line {other}"),
        }
    }
    assert_eq!((texts, pairs), (600, 1500));
    assert!(some > 100, "the fixture should exercise evidence ({some})");
}

#[test]
fn a_changed_text_changes_the_evidence() {
    let shared = strongest_pair_evidence(
        "the parser deploys the report",
        "a parser deploys the report",
        &RuleBased,
    )
    .unwrap();
    assert_eq!(shared.kind, FeatureKind::SubjectVerbObject);
    assert!(strongest_pair_evidence(
        "the parser deploys the report",
        "the cache is warm",
        &RuleBased
    )
    .is_none());
    assert!(strongest_pair_evidence("", "", &RuleBased).is_none());
}
