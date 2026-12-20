//! Parity of the habit and macro-maker logic with the Kotlin code, on inputs the JVM ran.
//!
//! `tests/data/jvm_habits_fixture.txt` is made by `scripts/gen-jvm-habits-fixture.java`: the Kotlin regex,
//! hashing and JSON behaviour the habits depend on, run on the JVM (Kotlin/JVM's `Regex` is
//! `java.util.regex`; the JSON parts use the real kotlinx.serialization). Every line is
//! `<kind>\t<hex input>\t<hex output>`; the Rust port must reproduce every output exactly.

use aive_memory::habits::action::{secret_shaped, ActionBody, ActionGate};
use aive_memory::habits::caution;
use aive_memory::habits::cues;
use aive_memory::habits::decisions;
use aive_memory::habits::json::Jv;
use aive_memory::habits::kotlin::string_hash;
use aive_memory::habits::redact::scrub;
use aive_memory::habits::replay::{
    criteria, guards, sha256_hex, shape, ReplayInputs, ReplaySlotType,
};

const FIXTURE: &str = include_str!("data/jvm_habits_fixture.txt");

fn unhex(h: &str) -> String {
    let bytes: Vec<u8> = (0..h.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(&h[i..i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn cases() -> Vec<(String, String, String)> {
    FIXTURE
        .lines()
        .filter(|l| !l.is_empty())
        .map(|l| {
            let mut p = l.split('\t');
            (
                p.next().unwrap().to_string(),
                unhex(p.next().unwrap()),
                unhex(p.next().unwrap_or("")),
            )
        })
        .collect()
}

fn expected(kind: &str, input: &str) -> String {
    match kind {
        "S" => scrub(input),
        "P" => {
            let p = shape::parse(input);
            format!("{}\u{1}{}", p.shape, p.spans.join("\u{2}"))
        }
        "G" => violation(input, ""),
        "G2" => {
            let (text, task) = input.rsplit_once('\u{2}').unwrap();
            violation(text, task)
        }
        "K" | "K2" => {
            let (crit, text) = input.split_once('\u{3}').unwrap();
            let list: Vec<String> = crit.split('\u{2}').map(String::from).collect();
            let r = criteria::check(&list, text);
            if r.passed {
                "pass".into()
            } else {
                format!("fail:{}", r.failures.join(";"))
            }
        }
        "T" => ReplaySlotType::inferred(&[input.to_string()])
            .map_or("NONE", ReplaySlotType::name)
            .into(),
        "T2" => {
            let values: Vec<String> = input.split('\u{2}').map(String::from).collect();
            ReplaySlotType::inferred(&values)
                .map_or("NONE", ReplaySlotType::name)
                .into()
        }
        "W" => {
            let mut words: Vec<String> = cues::words_of(input).into_iter().collect();
            words.sort();
            words.join(",")
        }
        "I" => aive_memory::habits::action::looks_like_identifier(input).to_string(),
        "TK" => aive_memory::habits::action::tokens_of(input).join("\u{2}"),
        "R" => caution::recognize(input, &["ci".to_string(), "build".to_string()]).join("\u{2}"),
        "D" => decisions::parse(input)
            .into_iter()
            .map(|d| {
                format!(
                    "{}|{}|{}|{}|{}",
                    d.operation,
                    d.outcome.name(),
                    d.text,
                    d.alternative.unwrap_or_default(),
                    d.alternative_operation.unwrap_or_default()
                )
            })
            .collect::<Vec<_>>()
            .join("\u{2}"),
        "H" => string_hash(input).to_string(),
        "C" => {
            let list: Vec<String> = input.split('\u{2}').map(String::from).collect();
            shape::criteria_shape(&list)
        }
        "L" => {
            let inputs = ReplayInputs {
                objective: input.into(),
                criteria: vec!["Keep it under 40 words".into(), input.into()],
                context: vec![],
            };
            shape::class_id("writer", &inputs)
        }
        "Q" => sha256_hex(input.as_bytes()),
        "J" => match Jv::parse(input) {
            Some(v) => format!("ok\u{2}{v}\u{2}{}", v.canonical()),
            None => "err".into(),
        },
        "A" => {
            let body = ActionBody {
                operation: "mcp:srv/search_issues".into(),
                args: Jv::parse(input).unwrap(),
                gate: ActionGate::McpConsentRun,
                effect_hint: false,
            };
            format!("{}\u{2}{}", body.source(), body.address().unwrap())
        }
        other => panic!("unknown fixture kind {other}"),
    }
}

fn violation(text: &str, task: &str) -> String {
    match guards::violation(text, task) {
        Some((reason, detail)) => format!("{reason:?}|{detail}"),
        None => "-".into(),
    }
}

#[test]
fn every_fixture_line_is_reproduced_exactly() {
    let mut failures = Vec::new();
    let all = cases();
    assert!(all.len() > 25000, "the fixture is missing");
    for (kind, input, want) in &all {
        let got = expected(kind, input);
        if got != *want {
            failures.push(format!(
                "{kind} {input:?}\n   JVM : {want:?}\n   Rust: {got:?}"
            ));
        }
    }
    assert!(
        failures.is_empty(),
        "{} of {} differ:\n{}",
        failures.len(),
        all.len(),
        failures
            .iter()
            .take(12)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
}

#[test]
fn secret_shaped_agrees_with_the_redactor_on_every_string() {
    for (kind, input, _) in cases() {
        if kind == "S" {
            assert_eq!(
                secret_shaped(&Jv::Str(input.clone())),
                scrub(&input) != input,
                "{input:?}"
            );
        }
    }
}
