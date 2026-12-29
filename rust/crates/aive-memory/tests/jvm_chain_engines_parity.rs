//! The summarizer chain's centroid engine (`MemorySummaryChain.kt`) against frozen answers of the Kotlin chain: requests with a canned
//! embedder (vectors, throws, miscounts, returns an empty vector or is absent). What is compared is the chain's own logic: the order of the
//! engines, the centroid weights, the embedder going down for good, and the counts.

use std::collections::HashMap;
use std::sync::Arc;

use aive_memory::consolidate::summary_chain::{SummarizerChain, SummaryRequest};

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

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "CCH");
    let separator = if w[1] == "S" { " " } else { "\n\n" };
    let limit: usize = w[2].parse().unwrap();
    let paragraphs: Vec<String> = w[3].split(',').map(dec).collect();
    let salience = w[4]
        .split(',')
        .map(|b| f64::from_bits(b.parse::<i64>().unwrap() as u64))
        .collect();
    let mut chain = SummarizerChain::new();
    let emb = w[5];
    if emb != "-" {
        let by_text: HashMap<String, Vec<f32>> = match emb.strip_prefix('V') {
            Some(v) => paragraphs
                .iter()
                .cloned()
                .zip(v.split(';').map(|p| {
                    p.split(',')
                        .map(|b| f32::from_bits(b.parse::<i32>().unwrap() as u32))
                        .collect()
                }))
                .collect(),
            None => HashMap::new(),
        };
        let mode = emb.chars().next().unwrap();
        let by_text = Arc::new(by_text);
        chain = chain.with_embedder(Box::new(move |texts| match mode {
            '!' => Err("embedder down".to_string()),
            _ => {
                let mut res: Vec<Vec<f32>> = texts
                    .iter()
                    .map(|t| by_text.get(t).cloned().unwrap_or_else(|| vec![1.0]))
                    .collect();
                if mode == 'W' {
                    res.pop();
                }
                if mode == 'Z' {
                    res[0] = Vec::new();
                }
                Ok(res)
            }
        }));
    }
    let request = SummaryRequest::new(paragraphs, limit, salience, separator);
    let s = chain.summarize(&request);
    let m = chain.metrics();
    let selected = if s.selected.is_empty() {
        "-".to_string()
    } else {
        s.selected
            .iter()
            .map(|i| i.to_string())
            .collect::<Vec<_>>()
            .join(",")
    };
    format!(
        "{} {} {} {} {} {},{}",
        s.engine,
        s.last_resort,
        selected,
        hex(&s.text),
        s.embedding_calls,
        m.embedding_calls,
        m.embedding_failures
    )
}

#[test]
fn the_centroid_engine_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_engines_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    let mut engines: HashMap<String, usize> = HashMap::new();
    while let Some(input) = lines.next() {
        let expected = lines.next().expect("an output follows each input");
        let input = input.strip_prefix("I ").expect("an input line");
        let expected = expected.strip_prefix("O ").expect("an output line");
        let got = run(input);
        assert_eq!(got, expected, "case {cases}: {input}");
        *engines
            .entry(expected.split(' ').next().unwrap().to_string())
            .or_default() += 1;
        cases += 1;
    }
    assert_eq!(cases, 233);
    for engine in ["centroid", "lexrank", "luhn", "verbatim"] {
        assert!(
            engines.contains_key(engine),
            "no {engine} case in the fixture"
        );
    }
}
