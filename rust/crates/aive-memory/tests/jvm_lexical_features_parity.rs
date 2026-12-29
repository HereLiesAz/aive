//! 600 texts' features (kind, value, confidence within 2e-5, order) and their terms. The answers were the Kotlin analyzer's, which is gone;
//! 111 of them were changed on 2026-12-29, when "saved", "removes", "got" and "verify" stopped being answered with another verb.

use aive_memory::consolidate::lexical::{lexical_features, lexical_terms};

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
fn texts_features_and_terms_are_as_recorded() {
    let mut texts = 0;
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
            other => panic!("unknown line {other}"),
        }
    }
    assert_eq!(texts, 600);
}
