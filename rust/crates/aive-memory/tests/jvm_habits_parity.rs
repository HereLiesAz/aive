//! Parity of the habit and macro-maker logic with the Kotlin code, on inputs the JVM ran.
//!
//! `tests/data/jvm_habits_fixture.txt` is made by `scripts/gen-jvm-habits-fixture.java`: the Kotlin regex,
//! hashing and JSON behaviour the habits depend on, run on the JVM (Kotlin/JVM's `Regex` is
//! `java.util.regex`; the JSON parts use the real kotlinx.serialization). Every line is
//! `<kind>\t<hex input>\t<hex output>`; the Rust port must reproduce every output exactly.

use aive_memory::habits::action::{
    frame_text, secret_shaped, ActionBody, ActionGate, ActionRecord,
};
use aive_memory::habits::caution;
use aive_memory::habits::cues;
use aive_memory::habits::decisions;
use aive_memory::habits::json::Jv;
use aive_memory::habits::kotlin::string_hash;
use aive_memory::habits::redact::scrub;
use aive_memory::habits::replay::{
    criteria, generalizer, guards, sha256_hex, shape, ReplayContextItem, ReplayGeneralization,
    ReplayInputs, ReplaySlotType, ReplaySourceRun,
};

const FIXTURE: &str = include_str!("data/jvm_habits_fixture.txt");
/// The cases whose output de-Java'ing the regexes changed on purpose (docs/RUST-DE-JAVA.md): `kind`, input, new output, and a
/// comment saying what the JVM gave. Each replaces its line of the fixture.
const DE_JAVAD: &str = include_str!("data/jvm_habits_dejava.txt");

fn unhex(h: &str) -> String {
    let bytes: Vec<u8> = (0..h.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(&h[i..i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn parse_lines(text: &str) -> Vec<(String, String, String)> {
    text.lines()
        .filter(|l| !l.is_empty() && !l.starts_with('#'))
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

fn cases() -> Vec<(String, String, String)> {
    let changed = parse_lines(DE_JAVAD);
    let mut used = 0;
    let all: Vec<_> = parse_lines(FIXTURE)
        .into_iter()
        .map(|(kind, input, want)| {
            match changed.iter().find(|(k, i, _)| *k == kind && *i == input) {
                Some((_, _, new)) => {
                    assert_ne!(*new, want, "{kind} {input:?} is no longer a changed case");
                    used += 1;
                    (kind, input, new.clone())
                }
                None => (kind, input, want),
            }
        })
        .collect();
    assert_eq!(
        used,
        changed.len(),
        "a de-Java'd case is not in the fixture"
    );
    all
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
        "F" => match frame_text::parse(input) {
            Some(p) => format!(
                "{}\u{2}{}\u{2}{}\u{2}{}\u{2}{}\u{2}{}",
                p.operation,
                if p.is_error { "error" } else { "ok" },
                p.gate.name(),
                p.effect_hint,
                p.args,
                p.result_text
            ),
            None => "null".into(),
        },
        "FR" => {
            let mut parts = input.split('\u{2}');
            let (doc, result, gate) = (
                parts.next().unwrap(),
                parts.next().unwrap(),
                parts.next().unwrap(),
            );
            let record = ActionRecord::new(
                "mcp:srv/search_issues",
                Jv::parse(doc).unwrap(),
                result,
                result.encode_utf16().count() % 2 == 0,
                ActionGate::from_name(gate).unwrap(),
                gate.len() % 2 == 0,
                1,
                2,
            )
            .unwrap();
            frame_text::render(&record)
        }
        "M" => generalize(input),
        other => panic!("unknown fixture kind {other}"),
    }
}

/// The generalizer on the runs a fixture line encodes: `objective \u3 output \u3 context`, runs joined by `\u4`.
fn generalize(input: &str) -> String {
    let runs: Vec<ReplaySourceRun> = input
        .split('\u{4}')
        .enumerate()
        .map(|(i, run)| {
            let mut f = run.split('\u{3}');
            let (objective, output, context) =
                (f.next().unwrap(), f.next().unwrap(), f.next().unwrap());
            ReplaySourceRun {
                workflow_run_id: format!("w{i}"),
                task_run_id: format!("t{i}"),
                attempt: 1,
                role_id: "writer".into(),
                inputs: ReplayInputs {
                    objective: objective.into(),
                    criteria: vec!["Keep it under 40 words".into()],
                    context: vec![ReplayContextItem {
                        label: "Notes".into(),
                        text: context.into(),
                    }],
                },
                artifact_kind: "Research".into(),
                output: output.into(),
                prompt_tokens: 100 + i as i64 * 7,
                output_tokens: 40 + i as i64 * 3,
                at_epoch_millis: i as i64,
            }
        })
        .collect();
    match generalizer::generalize(&runs, 3, 0.40) {
        ReplayGeneralization::Made(t) => {
            let slots: Vec<String> = t
                .slots
                .iter()
                .map(|s| format!("{}:{}:{}", s.index, s.kind.name(), s.binder.kotlin_text()))
                .collect();
            format!(
                "made\u{2}{}\u{2}{}\u{2}{}\u{2}{}\u{2}{}\u{2}{}",
                t.digest,
                t.parts.join("\u{5}"),
                slots.join("\u{6}"),
                t.source_runs,
                t.avg_prompt_tokens,
                t.avg_output_tokens
            )
        }
        ReplayGeneralization::Rejected(reason, _) => format!("rej\u{2}{reason:?}"),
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
    assert!(all.len() > 15000, "the fixture is missing");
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
