//! The summarizer chain (`MemorySummaryChain.kt`) and `MemoryPairSummaries.summaryFor` (`MemorySummaryTree.kt`) against the real Kotlin
//! jar driven from Java (`scripts/gen-jvm-memory-pair-fixture.java`): 500 chain requests (verbatim, LexRank, Luhn, the last-resort cut) and 500
//! links summarized (tiny pairs, contrast, two-part, divergence headers, or Kotlin's `IllegalArgumentException`). The chain has no model
//! clerk and no embedder on either side; WordNet is not loaded. The `summaryMillis` stopwatch is not compared.
//! Then recall: a link recalled before its pair summary exists gets one written to the own bank, counted as a violation.

use std::collections::BTreeMap;
use std::sync::Arc;

use aive_memory::bank::budget::BankBudget;
use aive_memory::bank::model::{
    MemoryEdge, MemoryEdgeId, MemoryNode, MemoryNodeId, MemoryNodeKind, MemoryRelationKind,
    MemoryStoreMutation,
};
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::consolidate::model::{Bank, Edge, Node, NodeKind, Relation};
use aive_memory::consolidate::pair_summary::{self, summary_for, SUMMARY_MILLIS};
use aive_memory::consolidate::summary_chain::{SummarizerChain, SummaryRequest};
use aive_memory::recall::engine::{GraphRecall, MemoryQuery, RecallBank};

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

fn hs(items: &[String]) -> String {
    if items.is_empty() {
        "-".into()
    } else {
        items.iter().map(|s| hex(s)).collect::<Vec<_>>().join(",")
    }
}

fn list(s: &str) -> Vec<String> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(dec).collect()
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

fn meta_text(m: &BTreeMap<String, String>) -> String {
    if m.is_empty() {
        "-".into()
    } else {
        m.iter()
            .map(|(k, v)| format!("{}={}", hex(k), hex(v)))
            .collect::<Vec<_>>()
            .join(",")
    }
}

fn fbits(s: &str) -> f32 {
    f32::from_bits(s.parse::<i32>().unwrap() as u32)
}

fn kind(name: &str) -> NodeKind {
    match name {
        "Context" => NodeKind::Context,
        "Phrase" => NodeKind::Phrase,
        "Summary" => NodeKind::Summary,
        other => panic!("unknown kind {other}"),
    }
}

fn relation(name: &str) -> Relation {
    match name {
        "SimilarTo" => Relation::SimilarTo,
        "AssociatedWith" => Relation::AssociatedWith,
        "Diverges" => Relation::Diverges,
        "CondensedFrom" => Relation::CondensedFrom,
        other => panic!("unknown relation {other}"),
    }
}

fn chain_case(chain: &SummarizerChain, input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "CHAIN");
    let separator = if w[1] == "S" { " " } else { "\n\n" };
    let limit: usize = w[2].parse().unwrap();
    let paragraphs = list(w[3]);
    let salience = w[4]
        .split(',')
        .map(|b| f64::from_bits(b.parse::<i64>().unwrap() as u64))
        .collect();
    let summary = chain.summarize(&SummaryRequest::new(paragraphs, limit, salience, separator));
    let selected = if summary.selected.is_empty() {
        "-".to_string()
    } else {
        summary
            .selected
            .iter()
            .map(|i| i.to_string())
            .collect::<Vec<_>>()
            .join(",")
    };
    format!(
        "{} {} {} {}",
        summary.engine,
        summary.last_resort,
        selected,
        hex(&summary.text)
    )
}

fn pair_case(chain: &SummarizerChain, input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "PAIR");
    let nodes = w[1]
        .split('|')
        .map(|n| {
            let p: Vec<&str> = n.split(':').collect();
            let created: i64 = p[4].parse().unwrap();
            let mut node = Node::new(&dec(p[0]), kind(p[1]), &dec(p[8]), created);
            node.salience = fbits(p[2]);
            node.confidence = fbits(p[3]);
            node.metadata = meta(p[5]);
            node.source_episode_ids = list(p[6]);
            node.source_section_ids = list(p[7]);
            node
        })
        .collect();
    let edges: Vec<Edge> = w[2]
        .split('|')
        .map(|e| {
            let p: Vec<&str> = e.split(':').collect();
            let mut edge = Edge::new(
                &dec(p[0]),
                &dec(p[1]),
                &dec(p[2]),
                relation(p[3]),
                fbits(p[4]),
                p[5].parse().unwrap(),
            );
            edge.metadata = meta(p[6]);
            edge
        })
        .collect();
    let bank = Bank {
        episodes: Vec::new(),
        nodes,
        edges,
    };
    let edge = bank.edges.iter().find(|e| e.id == w[3]).unwrap().clone();
    match summary_for(&bank, &edge, w[4].parse().unwrap(), chain, None) {
        Err(message) => format!("E{}", hex(&message)),
        Ok(node) => {
            let mut md = node.metadata.clone();
            md.remove(SUMMARY_MILLIS).expect("a stopwatch is written");
            [
                hex(&node.id),
                node.kind.name().to_string(),
                (node.salience.to_bits() as i32).to_string(),
                (node.confidence.to_bits() as i32).to_string(),
                node.created_at.to_string(),
                meta_text(&md),
                hs(&node.source_episode_ids),
                hs(&node.source_section_ids),
                hex(&node.text),
            ]
            .join(":")
        }
    }
}

#[test]
fn the_chain_and_the_pair_summaries_match_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_pair_fixture.txt");
    let chain = SummarizerChain::new();
    let mut lines = fixture.lines();
    let (mut chains, mut pairs, mut refused) = (0usize, 0usize, 0usize);
    let mut engines: BTreeMap<String, usize> = BTreeMap::new();
    let mut failures = Vec::new();
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("I ").expect("an input line");
        let expected = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        let got = if input.starts_with("CHAIN") {
            chains += 1;
            chain_case(&chain, input)
        } else {
            pairs += 1;
            let got = pair_case(&chain, input);
            if expected.starts_with('E') {
                refused += 1;
            }
            if let Some(md) = got.split(':').nth(5) {
                for kv in md.split(',') {
                    if let Some(v) = kv.strip_prefix(&format!("{}=", hex("summarizer"))) {
                        *engines.entry(dec(v)).or_default() += 1;
                    }
                }
            }
            got
        };
        if got != expected {
            failures.push(format!("{input}\n  kotlin: {expected}\n  rust:   {got}"));
        }
    }
    assert_eq!((chains, pairs), (500, 500));
    assert!(
        engines.len() >= 4,
        "the pair cases should reach several engine mixes: {engines:?}"
    );
    eprintln!("pair engines {engines:?}, {refused} refused");
    assert!(
        failures.is_empty(),
        "{} of 1000 cases differ from Kotlin; first:\n{}",
        failures.len(),
        failures
            .iter()
            .take(3)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
}

fn memory(id: &str, text: &str) -> MemoryNode {
    MemoryNode::new(id, MemoryNodeKind::Context, text, 10).unwrap()
}

#[test]
fn a_link_recalled_before_its_summary_gets_one_written_and_counted() {
    let store = Arc::new(SqlMemoryStore::in_memory(false).unwrap());
    let edge = MemoryEdge::new("e1", "a", "b", MemoryRelationKind::SimilarTo, 20).unwrap();
    assert!(store
        .commit(
            0,
            &MemoryStoreMutation {
                nodes_to_add: vec![
                    memory(
                        "a",
                        "The gradle build failed after the cache went stale on the runner."
                    ),
                    memory(
                        "b",
                        "The gradle build failed after the cache went stale on the CI host."
                    ),
                    memory("c", "Tea and weather are unrelated words."),
                    memory("d", "Kotlin compiles quickly with a warm daemon."),
                    memory("e", "The release notes were drafted on Friday."),
                ],
                edges_to_add: vec![edge],
                ..Default::default()
            }
        )
        .unwrap());
    let chain = Arc::new(SummarizerChain::new());
    let bank = || RecallBank {
        identity: "own".into(),
        store: store.clone(),
    };
    let recall = |with: bool| {
        let r = GraphRecall::new(vec![bank()], Arc::new(BankBudget::default()));
        if with {
            r.with_summarizer(chain.clone())
        } else {
            r
        }
    };
    let mut query = MemoryQuery::new("gradle build failed cache stale").unwrap();
    query.resolution = aive_memory::recall::engine::MemoryResolution::Context;

    // Without a summarizer the link is listed without one and nothing is written.
    let bare = recall(false).grip(&query).unwrap();
    let links: Vec<_> = bare.hits.iter().flat_map(|h| &h.pair_summaries).collect();
    assert!(!links.is_empty() && links.iter().all(|l| l.summary.is_none()));
    assert!(!store
        .read()
        .unwrap()
        .nodes
        .iter()
        .any(|n| n.id.value == "pair:e1"));

    // With one the summary is written to the own bank and handed back, and the violation is counted.
    let bundle = recall(true).grip(&query).unwrap();
    let links: Vec<_> = bundle.hits.iter().flat_map(|h| &h.pair_summaries).collect();
    assert!(links.iter().all(|l| l.summary.is_some()));
    let written = store
        .read()
        .unwrap()
        .nodes
        .iter()
        .find(|n| n.id == MemoryNodeId::new("pair:e1"))
        .cloned()
        .expect("the summary is in the bank");
    assert_eq!(written.kind, MemoryNodeKind::PairSummary);
    assert_eq!(chain.metrics().pair_summary_violations, 1);
    assert_eq!(chain.metrics().pair_summaries, 1);

    // A second recall finds it there: no new violation.
    let again = recall(true).grip(&query).unwrap();
    assert!(again
        .hits
        .iter()
        .flat_map(|h| &h.pair_summaries)
        .all(|l| l.summary.as_ref().is_some_and(|s| s.text == written.text)));
    assert_eq!(chain.metrics().pair_summary_violations, 1);
    let _ = MemoryEdgeId::new("e1");
    let _ = pair_summary::PAIR_SUMMARIES_PER_PASS;
}
