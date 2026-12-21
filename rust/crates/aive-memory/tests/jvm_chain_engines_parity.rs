//! The summarizer chain's model and centroid engines (`MemorySummaryChain.kt`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-engines-fixture.java`): 1500 requests, each with a canned model clerk (answers, throws or is absent) and a
//! canned embedder (vectors, throws, miscounts, returns an empty vector or is absent). Both sides replay the same canned answers, so what is
//! compared is the chain's own logic: the order of the engines, the abstractive retention rule with and without the judging words, the
//! centroid weights, the embedder going down for good, and the counts.

use std::collections::HashMap;
use std::sync::Arc;

use aive_memory::consolidate::summary_chain::{
    AbstractiveSummarizer, Judging, SummarizerChain, SummaryRequest,
};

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

struct Canned(Option<String>);

impl AbstractiveSummarizer for Canned {
    fn summarize(&self, _: &[String], _: usize, _: &str) -> Result<String, String> {
        self.0.clone().ok_or_else(|| "model down".to_string())
    }
}

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "MCH");
    let separator = if w[1] == "S" { " " } else { "\n\n" };
    let limit: usize = w[2].parse().unwrap();
    let paragraphs: Vec<String> = w[3].split(',').map(dec).collect();
    let salience = w[4]
        .split(',')
        .map(|b| f64::from_bits(b.parse::<i64>().unwrap() as u64))
        .collect();
    let forbid = w[5] == "1";
    let mut chain = SummarizerChain::new();
    match w[6] {
        "-" => {}
        "!" => chain = chain.with_model(Box::new(Canned(None))),
        t => chain = chain.with_model(Box::new(Canned(Some(dec(&t[1..]))))),
    }
    let emb = w[7];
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
    let mut request = SummaryRequest::new(paragraphs, limit, salience, separator);
    if forbid {
        request.forbidden = Some(Judging);
    }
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
        "{} {} {} {} {} {} {},{},{},{}",
        s.engine,
        s.last_resort,
        selected,
        hex(&s.text),
        s.model_calls,
        s.embedding_calls,
        m.model_calls,
        m.model_failures,
        m.embedding_calls,
        m.embedding_failures
    )
}

#[test]
fn the_model_and_centroid_engines_match_the_kotlin_jar() {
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
    assert_eq!(cases, 1500);
    for engine in ["model", "centroid", "lexrank", "luhn", "verbatim"] {
        assert!(
            engines.contains_key(engine),
            "no {engine} case in the fixture"
        );
    }
}

#[test]
fn judging_words_are_ascii_whole_words() {
    assert_eq!(
        Judging::find_all("the right way; incorrect; prefers; wins win winner; unright; should"),
        ["right", "incorrect", "prefers", "wins", "win", "should"]
    );
    assert!(Judging::find_all("café right").contains(&"right".to_string()));
}
