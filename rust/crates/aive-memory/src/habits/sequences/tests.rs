//! Ported from `HabitSequencesTest`.

use super::*;
use crate::habits::formation::{self, HabitSettings};
use crate::habits::invocation::{propose_sequence, SequenceProposal};
use crate::habits::testkit::*;
use crate::habits::trace::*;

const A: &str = "github-action:ci.yml";
const B: &str = "deployment:production";
const C: &str = "repository:merge";

fn step(run: &str, at: i64, operation: &str, failed_step: bool) -> ProcedureTrace {
    with(receipt(run, at, operation), |t| {
        t.task_run_id = format!("tr-{run}-{operation}");
        t.task_definition_id = operation.into();
        if failed_step {
            t.outcome = ProcedureTraceOutcome::Failed;
        }
    })
}

fn run(name: &str, operations: &[&str], failed: &[&str]) -> Vec<ProcedureTrace> {
    operations
        .iter()
        .enumerate()
        .map(|(i, op)| step(name, 10 + i as i64, op, failed.contains(op)))
        .collect()
}

fn seqs(parts: Vec<Vec<ProcedureTrace>>) -> Vec<FormedSequence> {
    form(&parts.concat(), HabitSettings::default())
}

fn ops(s: &[FormedSequence]) -> Vec<Vec<&str>> {
    s.iter()
        .map(|x| x.operations.iter().map(String::as_str).collect())
        .collect()
}

#[test]
fn an_order_done_in_three_runs_is_a_sequence_and_two_runs_are_not() {
    let three = seqs(vec![
        run("r1", &[A, B], &[]),
        run("r2", &[A, B], &[]),
        run("r3", &[A, B], &[]),
    ]);
    assert_eq!(ops(&three), [[A, B]]);
    assert_eq!(three[0].runs, 3);
    assert!(three[0].offered);
    assert!(seqs(vec![run("r1", &[A, B], &[]), run("r2", &[A, B], &[])]).is_empty());
    // The same two steps in the other order are another order, seen only once.
    assert!(seqs(vec![
        run("r1", &[A, B], &[]),
        run("r2", &[A, B], &[]),
        run("r3", &[B, A], &[])
    ])
    .is_empty());
}

#[test]
fn a_shorter_sequence_inside_a_longer_one_seen_in_the_same_runs_is_left_out() {
    let s = seqs(vec![
        run("r1", &[A, B, C], &[]),
        run("r2", &[A, B, C], &[]),
        run("r3", &[A, B, C], &[]),
    ]);
    assert_eq!(ops(&s), [[A, B, C]]);
    // Seen in more runs than the longer one, the shorter one says something the longer does not.
    let more = seqs(vec![
        run("r1", &[A, B, C], &[]),
        run("r2", &[A, B, C], &[]),
        run("r3", &[A, B, C], &[]),
        run("r4", &[A, B], &[]),
    ]);
    assert_eq!(ops(&more), [vec![A, B], vec![A, B, C]]);
    assert_eq!(more.iter().map(|s| s.runs).collect::<Vec<_>>(), [4, 3]);
}

#[test]
fn steps_must_follow_each_other_and_a_stretch_with_tied_clocks_is_skipped() {
    let slack = "service:slack";
    let separated = seqs(vec![
        run("r1", &[A, slack, B], &[]),
        run("r2", &[A, slack, B], &[]),
        run("r3", &[A, slack, B], &[]),
    ]);
    assert!(separated.iter().all(|s| s.operations != [A, B]));
    assert!(separated.iter().any(|s| s.operations == [A, slack, B]));
    let tied = |name: &str| vec![step(name, 10, A, false), step(name, 10, B, false)];
    assert!(seqs(vec![tied("r1"), tied("r2"), tied("r3")]).is_empty());
}

#[test]
fn clean_runs_count_only_runs_where_no_step_failed_or_was_turned_back() {
    let s = seqs(vec![
        run("r1", &[A, B], &[]),
        run("r2", &[A, B], &[B]),
        run("r3", &[A, B], &[]),
    ]);
    assert_eq!((s[0].runs, s[0].clean_runs), (3, 2));
}

#[test]
fn a_reference_names_its_operations_in_order() {
    let r = ref_of(&[A.to_string(), B.to_string()]);
    assert_eq!(r, format!("seq:{A}>{B}"));
    assert_eq!(operations_of(&r).unwrap(), [A, B]);
    assert_eq!(operations_of("seq:one"), None);
    assert_eq!(operations_of("seq:a>"), None);
    assert_eq!(operations_of("proc:a@1"), None);
}

#[test]
fn a_sequence_becomes_chained_tasks_that_each_ask_for_approval() {
    let traces = [
        run("r1", &[A, B], &[]),
        run("r2", &[A, B], &[]),
        run("r3", &[A, B], &[]),
    ]
    .concat();
    let habits = formation::form(&traces, HabitSettings::default());
    let sequence = form(&traces, HabitSettings::default()).remove(0);
    let SequenceProposal::Proposed(tasks) = propose_sequence(&sequence, &habits, "seq") else {
        panic!("refused")
    };
    assert_eq!(
        tasks.iter().map(|t| t.id.as_str()).collect::<Vec<_>>(),
        ["seq-1", "seq-2"]
    );
    assert!(tasks[0].depends_on.is_empty());
    assert_eq!(tasks[1].depends_on, ["seq-1"]);
    assert!(matches!(
        propose_sequence(&sequence, &habits[..1], "seq"),
        SequenceProposal::Refused(_)
    ));
    assert!(matches!(
        propose_sequence(&sequence, &habits, " "),
        SequenceProposal::Refused(_)
    ));
    let mystery = FormedSequence {
        operations: vec![A.into(), "mystery:thing".into()],
        ..sequence
    };
    let mut with_mystery = habits.clone();
    let mut m = habits[0].clone();
    m.operation = "mystery:thing".into();
    with_mystery.push(m);
    assert!(matches!(
        propose_sequence(&mystery, &with_mystery, "seq"),
        SequenceProposal::Refused(_)
    ));
}

#[test]
fn a_slotted_sequence_is_the_same_frames_in_order_with_different_calls() {
    let frame = |operation: &str| {
        let kind = operation.split('-').next()?;
        Some(format!("frame-{kind}"))
    };
    let settings = HabitSettings::default();
    let calls = |ops: [[&str; 2]; 3]| -> Vec<_> {
        ops.iter()
            .enumerate()
            .flat_map(|(i, pair)| run(&format!("r{i}"), pair, &[]))
            .collect()
    };
    let list = |traces: &[ProcedureTrace]| formation::executions(traces);
    let varied = calls([["s-1", "c-1"], ["s-2", "c-2"], ["s-3", "c-3"]]);
    let formed = form_slotted(&list(&varied), &frame, settings);
    assert_eq!(formed.len(), 1);
    assert_eq!(formed[0].frames, ["frame-s", "frame-c"]);
    assert_eq!((formed[0].runs, formed[0].clean_runs), (3, 3));
    // Exactly repeated calls are an exact sequence, not a slotted one.
    let same = calls([["s-1", "c-1"], ["s-1", "c-1"], ["s-1", "c-1"]]);
    assert!(form_slotted(&list(&same), &frame, settings).is_empty());
    assert_eq!(form(&same, settings).len(), 1);
    // Two runs are not enough; a call with no known frame breaks the chain.
    assert!(form_slotted(&list(&varied[..4]), &frame, settings).is_empty());
    let unknown = |op: &str| frame(op).filter(|f| f != "frame-c");
    assert!(form_slotted(&list(&varied), &unknown, settings).is_empty());
}

#[test]
fn every_repeated_order_is_kept() {
    let traces: Vec<ProcedureTrace> = (0..20)
        .flat_map(|n| {
            let (first, second) = (format!("service:a{n}"), format!("service:b{n}"));
            (0..3)
                .flat_map(|r| run(&format!("r{n}-{r}"), &[&first, &second], &[]))
                .collect::<Vec<_>>()
        })
        .collect();
    assert_eq!(form(&traces, HabitSettings::default()).len(), 20);
}
