//! A bench: the median time of the habit scanners that read text with regular expressions (redaction, caution
//! sentences, cue words, the replay guards, criteria). Run with
//! `cargo test --release -p aive-memory --test regex_bench -- --ignored --nocapture`; it prints median ns per call and MB/s.
//! What the scanners say of the same inputs is checked in every run ([`the_scanners_still_find_what_they_found`]).

use aive_memory::consolidate::{code_semantics, salience, sentences};
use aive_memory::habits::cues::{matches, words_of};
use aive_memory::habits::redact::scrub;
use aive_memory::habits::replay::criteria;
use aive_memory::habits::replay::guards;
use std::collections::HashSet;
use std::hint::black_box;
use std::time::Instant;

fn prose() -> String {
    let line = "The build failed unexpectedly on the second step, so we had to rerun the workflow; the deploy script then passed. \
                Careful: the test run is flaky and the output was missing. Authorization: Bearer abcdefgh12345678 was sent with \
                password=hunter22 and sk-abcdefghijklmnop1234 in the header.\n";
    line.repeat(16)
}

fn median_ns(mut f: impl FnMut()) -> f64 {
    for _ in 0..20 {
        f();
    }
    let mut runs: Vec<f64> = (0..15)
        .map(|_| {
            let t = Instant::now();
            for _ in 0..40 {
                f();
            }
            t.elapsed().as_nanos() as f64 / 40.0
        })
        .collect();
    runs.sort_by(|a, b| a.partial_cmp(b).unwrap());
    runs[runs.len() / 2]
}

fn report(name: &str, bytes: usize, ns: f64) {
    println!(
        "BENCH {name}: {ns:.0} ns/op, {:.1} MB/s over {bytes} bytes",
        bytes as f64 / ns * 1000.0
    );
}

struct Inputs {
    text: String,
    clean: String,
    cues: Vec<String>,
    cue_words: HashSet<String>,
    command_text: String,
    task_criteria: Vec<String>,
}

fn inputs() -> Inputs {
    let text = prose();
    let clean = "a normal sentence about a build and its output. ".repeat(64);
    let cues = vec!["build".to_string(), "workflow".to_string()];
    let cue_words: HashSet<String> = words_of("rerun the build workflow");
    let command_text = "run the report for the week\n$ git status\nthen summarise ".repeat(8);
    let task_criteria = vec![
        "at most 40 words".to_string(),
        "must not include \"foo\"".to_string(),
    ];
    Inputs {
        text,
        clean,
        cues,
        cue_words,
        command_text,
        task_criteria,
    }
}

/// What the scanners must still say of the bench's inputs, whatever their speed.
#[test]
fn the_scanners_still_find_what_they_found() {
    let Inputs {
        text,
        clean,
        cues,
        cue_words,
        command_text,
        ..
    } = inputs();
    let scrubbed = scrub(&text);
    assert!(scrubbed.contains("Bearer [redacted]") && scrubbed.contains("password=[redacted]"));
    assert!(!scrubbed.contains("hunter22") && !scrubbed.contains("sk-abcdefghijklmnop1234"));
    assert_eq!(scrub(&clean), clean);
    assert!(!aive_memory::habits::caution::recognize(&text, &cues).is_empty());
    assert!(guards::violation(&command_text, "").is_some());
    assert!(matches("rerun the build workflow now", &cue_words));
}

#[test]
#[ignore = "a bench; run it with --ignored --nocapture"]
fn habit_scanners() {
    let Inputs {
        text,
        clean,
        cues,
        cue_words,
        command_text,
        task_criteria,
    } = inputs();
    let mut sink = 0usize;
    report(
        "redact.scrub(secrets)",
        text.len(),
        median_ns(|| sink += black_box(scrub(black_box(&text))).len()),
    );
    report(
        "redact.scrub(clean)",
        clean.len(),
        median_ns(|| sink += black_box(scrub(black_box(&clean))).len()),
    );
    report(
        "caution.recognize",
        text.len(),
        median_ns(|| {
            sink += black_box(aive_memory::habits::caution::recognize(
                black_box(&text),
                &cues,
            ))
            .len()
        }),
    );
    report(
        "cues.matches",
        text.len(),
        median_ns(|| sink += usize::from(black_box(matches(black_box(&text), &cue_words)))),
    );
    report(
        "guards.violation(command)",
        command_text.len(),
        median_ns(|| {
            sink += black_box(guards::violation(black_box(&command_text), "")).is_some() as usize
        }),
    );
    report(
        "guards.violation(prose)",
        clean.len(),
        median_ns(|| {
            sink += black_box(guards::violation(black_box(&clean), "")).is_some() as usize
        }),
    );
    report(
        "criteria.check",
        clean.len(),
        median_ns(|| {
            sink += black_box(criteria::check(&task_criteria, black_box(&clean)))
                .failures
                .len()
        }),
    );
    let notes = "Decided to use the cache in src/main/Foo.kt:42 (see v1.4.2 and #123); e.g. the fooBar_baz helper failed with \
                 java.lang.IllegalStateException at 2026-05-01T10:11:12Z. Run `cargo test` then git commit abc1234. \
                 GET https://example.com/api/items returned 500. Next step: retry the deploy, TODO later.\n"
        .repeat(12);
    assert!(sentences::memory_sentences(&notes).len() > 12);
    assert!(salience::looks_strongly_technical(&notes));
    report(
        "sentences.memory_sentences",
        notes.len(),
        median_ns(|| sink += black_box(sentences::memory_sentences(black_box(&notes))).len()),
    );
    report(
        "salience.terms",
        notes.len(),
        median_ns(|| sink += black_box(salience::terms(black_box(&notes))).len()),
    );
    report(
        "salience.looks_strongly_technical",
        notes.len(),
        median_ns(|| {
            sink += usize::from(black_box(salience::looks_strongly_technical(black_box(
                &notes,
            ))))
        }),
    );
    report(
        "code_semantics.hints",
        notes.len(),
        median_ns(|| {
            sink += black_box(code_semantics::extract_code_semantic_hints(black_box(
                &notes,
            )))
            .noun_candidates
            .len()
        }),
    );
    black_box(sink);
}
